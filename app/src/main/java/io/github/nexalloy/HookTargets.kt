package io.github.nexalloy

import java.lang.reflect.Constructor
import java.lang.reflect.Field
import java.lang.reflect.Member
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import org.luckypray.dexkit.util.InstanceUtil
import org.luckypray.dexkit.wrap.DexField
import org.luckypray.dexkit.wrap.DexMethod

internal open class HookTargetMismatch(expected: String, actual: String, cause: Throwable? = null) :
    IllegalArgumentException("Incompatible hook target. Expected $expected, found $actual", cause)

/**
 * Nothing in the running host matches what a fingerprint or lookup describes. The capability that
 * needs the target is unavailable on this host version, which is not a defect of the patch.
 */
internal class HookTargetNotFound(expected: String, actual: String = "no match", cause: Throwable? = null) :
    HookTargetMismatch(expected, actual, cause)

// Abstract members are valid discovery anchors. Reject them only at installation.
@PublishedApi
internal fun <T : Member> T.requireHookable(): T {
    if (this !is Constructor<*> && (this !is Method || Modifier.isAbstract(modifiers))) {
        throw HookTargetMismatch("a concrete method or constructor", toString())
    }
    return this
}

private fun Member.checkReceiver(receiver: Class<*>?, static: Boolean?) {
    val actualStatic = Modifier.isStatic(modifiers)
    if (static != null && static != actualStatic) {
        throw HookTargetMismatch(if (static) "static member" else "instance member", toString())
    }
    if (receiver != null && (actualStatic || !declaringClass.isAssignableFrom(receiver))) {
        throw HookTargetMismatch("instance member usable on ${receiver.name}", toString())
    }
}

private fun Member.checkParameters(actual: Array<Class<*>>, expected: Array<out Class<*>?>) {
    if (actual.size != expected.size || expected.indices.any { expected[it] != null && expected[it] != actual[it] }) {
        val signature = expected.joinToString(", ", "(", ")") { it?.name ?: "*" }
        throw HookTargetMismatch("${declaringClass.name}.$name$signature", toString())
    }
}

/** Exact arity and parameter order. Null accepts one host-specific type, never a missing argument. */
internal fun Method.requireSignature(
    vararg parameters: Class<*>?,
    returns: Class<*>? = null,
    static: Boolean? = null,
    receiver: Class<*>? = null,
): Method = apply {
    checkReceiver(receiver, static)
    checkParameters(parameterTypes, parameters)
    if (returns != null && returnType != returns) throw HookTargetMismatch("return ${returns.name}", toString())
}

internal fun Constructor<*>.requireSignature(vararg parameters: Class<*>?): Constructor<*> = apply {
    checkParameters(parameterTypes, parameters)
}

internal fun Field.requireField(
    type: Class<*>? = null,
    static: Boolean? = null,
    receiver: Class<*>? = null,
): Field = apply {
    checkReceiver(receiver, static)
    if (type != null && this.type != type) throw HookTargetMismatch("field of type ${type.name}", toString())
}

private inline fun <T> resolve(target: Any, lookup: () -> T): T = try {
    lookup()
} catch (e: ReflectiveOperationException) {
    throw HookTargetMismatch(target.toString(), e.message ?: e.javaClass.name, e)
}

private fun DexMethod.parameters(loader: ClassLoader) =
    Array(paramTypeNames.size) { InstanceUtil.getClassInstance(loader, paramTypeNames[it]) }

// DEX instruction references may use a subclass as the symbolic owner (e.g.
// FrameLayout.findViewById). Stop at the nearest declaration and validate it.
// Constructors are never inherited and must not use this lookup.
private inline fun <M : Member> Class<*>.lookupMember(declared: (Class<*>) -> M): M {
    var owner = this
    while (true) {
        val member = try {
            declared(owner)
        } catch (missing: ReflectiveOperationException) {
            if (missing !is NoSuchMethodException && missing !is NoSuchFieldException) throw missing
            owner = owner.superclass ?: throw missing
            continue
        }
        if (owner != this && Modifier.isPrivate(member.modifiers)) {
            throw HookTargetMismatch("member inherited by $name", member.toString())
        }
        return member
    }
}

internal fun DexMethod.resolveMethod(loader: ClassLoader): Method = resolve(this) {
    if (!isMethod) throw HookTargetMismatch("method", toString())
    val owner = loader.loadClass(className)
    val args = parameters(loader)
    val expected = InstanceUtil.getClassInstance(loader, returnTypeName)
    val candidate = owner.lookupMember { it.getDeclaredMethod(name, *args) }
    // Reflection ignores return types. A covariant bridge can share its arguments.
    val method = if (candidate.returnType == expected) candidate else {
        candidate.declaringClass.declaredMethods.singleOrNull {
            it.name == name && it.returnType == expected && it.parameterTypes.contentEquals(args)
        } ?: throw HookTargetMismatch(toString(), candidate.toString())
    }
    method.apply { isAccessible = true }
}

internal fun DexMethod.resolveConstructor(loader: ClassLoader): Constructor<*> = resolve(this) {
    if (!isConstructor || returnTypeName != "void") throw HookTargetMismatch("constructor returning void", toString())
    loader.loadClass(className).getDeclaredConstructor(*parameters(loader)).apply { isAccessible = true }
}

internal fun DexField.resolveField(loader: ClassLoader): Field = resolve(this) {
    loader.loadClass(className).lookupMember { it.getDeclaredField(name) }
        .requireField(InstanceUtil.getClassInstance(loader, typeName)).apply { isAccessible = true }
}

// Use assignability only for contracts that explicitly allow subclasses or interfaces.
internal fun Class<*>.requireSubtypeOf(base: Class<*>): Class<*> = apply {
    if (!base.isAssignableFrom(this)) throw HookTargetMismatch("subtype of ${base.name}", name)
}

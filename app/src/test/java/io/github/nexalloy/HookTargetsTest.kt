package io.github.nexalloy

import io.github.nexalloy.morphe.Fingerprint
import java.lang.reflect.Modifier
import kotlin.test.*
import org.luckypray.dexkit.wrap.DexField
import org.luckypray.dexkit.wrap.DexMethod

class HookTargetsTest {
    private abstract class Parent(val seed: Int) {
        abstract fun label(): CharSequence
        fun inherited() = seed
    }

    private class Host : Parent(1) {
        @JvmField var text = ""
        override fun label(): String = text
        fun read(input: String, indexes: IntArray): Boolean = input.length in indexes
    }

    private val host = Host::class.java
    private val loader = host.classLoader!!
    private val read = host.getDeclaredMethod("read", String::class.java, IntArray::class.java)
    private val text = host.getDeclaredField("text")
    private val descriptor = DexMethod(read).toString()

    @Test fun `rejects incompatible members before the hook backend runs`() {
        val abstract = Parent::class.java.getDeclaredMethod("label")
        assertFailsWith<HookTargetMismatch> { abstract.hookMethod {} }
        assertFailsWith<HookTargetMismatch> { text.hookMethod {} }
        assertSame(read, read.requireHookable())
        host.getDeclaredConstructor().requireHookable().requireSignature()
    }

    @Test fun `argument order arity staticness and primitive types are checked`() {
        read.requireSignature(String::class.java, null, returns = Boolean::class.javaPrimitiveType, static = false)
        assertFailsWith<HookTargetMismatch> { read.requireSignature(null, null, null) }
        assertFailsWith<HookTargetMismatch> { read.requireSignature(IntArray::class.java, String::class.java) }
        assertFailsWith<HookTargetMismatch> { read.requireSignature(null, null, returns = Boolean::class.javaObjectType) }
        assertFailsWith<HookTargetMismatch> { read.requireSignature(null, null, static = true) }
        assertFailsWith<HookTargetMismatch> { read.requireSignature(null, null, receiver = Parent::class.java) }
        assertFailsWith<HookTargetMismatch> { host.getDeclaredConstructor().requireSignature(String::class.java) }
    }

    @Test fun `receiver contracts allow a subclass but reject an unrelated instance`() {
        assertSame(host, host.requireSubtypeOf(Parent::class.java))
        Parent::class.java.getDeclaredMethod("inherited").requireSignature(receiver = host)
        assertFailsWith<HookTargetMismatch> { host.requireSubtypeOf(String::class.java) }
    }

    @Test fun `a failed group preflight leaves independent patches available`() {
        val recorder = PatchPlanRecorder()
        val incompatible = patch(name = "Incompatible") {}
        val independent = patch(name = "Independent") {}
        val installed = mutableListOf<String>()
        var failure: Throwable? = null
        recorder.runTopLevel(incompatible, onError = { failure = it }) {
            read.requireHookable().requireSignature(String::class.java, IntArray::class.java)
            text.requireField(Int::class.javaPrimitiveType)
            installed += it.name
        }
        recorder.runTopLevel(independent) { installed += it.name }
        assertIs<HookTargetMismatch>(failure)
        assertEquals(listOf(incompatible), recorder.failedPatches)
        assertEquals(listOf(independent.name), installed)
        assertEquals(setOf(independent), recorder.appliedPatches)
    }

    @Test fun `fields check owner type and staticness`() {
        assertEquals(text, DexField(text).resolveField(loader).requireField(String::class.java, receiver = host))
        assertFailsWith<HookTargetMismatch> { text.requireField(static = true) }
        assertFailsWith<HookTargetMismatch> { text.requireField(receiver = Parent::class.java) }
        assertFailsWith<HookTargetMismatch> {
            DexField(DexField(text).toString().substringBefore(':') + ":I").resolveField(loader)
        }
    }

    @Test fun `bridge methods retain the requested return type`() {
        val methods = host.declaredMethods.filter { it.name == "label" }
        assertEquals(2, methods.size)
        for (method in methods) assertEquals(method, DexMethod(method).resolveMethod(loader))
        assertEquals(read, DexMethod(descriptor).resolveMethod(loader))
        val failure = assertFailsWith<HookTargetMismatch> {
            DexMethod(descriptor.dropLast(1) + "V").resolveMethod(loader)
        }
        assertContains(failure.message.orEmpty(), "read")
        assertContains(failure.message.orEmpty(), "boolean")
    }

    @Test fun `never redirects missing declarations onto parent classes`() {
        val owner = descriptor.substringBefore("->")
        assertFailsWith<HookTargetMismatch> { DexMethod("$owner->inherited()I").resolveMethod(loader) }
        assertFailsWith<HookTargetMismatch> { DexMethod("$owner-><init>(I)V").resolveConstructor(loader) }
        assertFailsWith<HookTargetMismatch> { DexMethod("$owner-><init>()I").resolveConstructor(loader) }
        assertFailsWith<HookTargetMismatch> { DexMethod("$owner-><clinit>()V").resolveMethod(loader) }
        assertEquals(host.getDeclaredConstructor(), DexMethod("$owner-><init>()V").resolveConstructor(loader))
    }

    @Test fun `fixed fingerprint contracts survive warm cache and preserve prefix matching`() {
        val fp = Fingerprint(name = "read", isStatic = false, parameters = listOf("Ljava/lang/", "[I"), returnType = "Z")
        fp.validateDescriptor(DexMethod(descriptor))
        fp.validateModifiers(read.modifiers)
        assertFailsWith<HookTargetMismatch> { fp.validateModifiers(Modifier.STATIC) }
        for (wrong in listOf(descriptor.replace("read", "write"), descriptor.replace("[I", "[D"),
            descriptor.replace("[I", ""), descriptor.dropLast(1) + "I")) {
            assertFailsWith<HookTargetMismatch> { fp.validateDescriptor(DexMethod(wrong)) }
        }
    }

    @Test fun `warm validation never evaluates dynamic type suppliers`() {
        val fp = Fingerprint(parameters = { error("must not open DexKit") }, returnType = "Z")
        fp.validateDescriptor(DexMethod(descriptor))
        assertFailsWith<HookTargetMismatch> { fp.validateDescriptor(DexMethod(descriptor.dropLast(1) + "I")) }
    }
}

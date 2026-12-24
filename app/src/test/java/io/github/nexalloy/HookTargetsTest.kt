package io.github.nexalloy

import io.github.nexalloy.morphe.Fingerprint
import java.lang.reflect.Modifier
import kotlin.test.*
import org.luckypray.dexkit.wrap.DexField
import org.luckypray.dexkit.wrap.DexMethod

class HookTargetsTest {
    private abstract class Parent(val seed: Int) : Base() {
        abstract fun label(): CharSequence
        fun inherited() = seed
    }

    private open class Base {
        @JvmField var count = 0
        protected fun onNewIntent(value: String) { count = value.length }
        private fun hidden() = count
        companion object {
            @JvmStatic fun emptyListValue(): List<String> = emptyList()
        }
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

    @Test fun `warm targets preserve inherited fields and exact signatures and transfer once`() {
        val targets = WarmHookTargets(loader)
        val owner = "L" + host.name.replace('.', '/') + ";"
        val entries = linkedMapOf(
            "dkcb::m:s:user:bad" to "broken",
            "dkcb::m:s:user:mismatch" to "${owner}->inherited()Z",
            "dkcb::m:s:user:read" to descriptor,
            "dkcb::m:s:user:init" to "${owner}-><init>()V",
            "dkcb::f:s:user:count" to "${owner}->count:I",
        )
        targets.prepare(entries.keys, { true }, entries::get)
        assertNull(targets.take(DexMethod("${owner}->inherited()Z")))
        assertEquals(read, targets.take(targets.method(descriptor)))
        assertNull(targets.take(DexMethod(descriptor)))
        assertEquals(host.getDeclaredConstructor(), targets.take(DexMethod("${owner}-><init>()V")))
        assertEquals(Base::class.java.getDeclaredField("count"), targets.take(targets.field("${owner}->count:I")))
        assertEquals(3, targets.used.get())
    }

    @Test fun `warm targets resolve class descriptors and method or field lists`() {
        val targets = WarmHookTargets(loader)
        val owner = "L" + host.name.replace('.', '/') + ";"
        val initDesc = "${owner}-><init>()V"
        val countDesc = "${owner}->count:I"
        val textDesc = "${owner}->text:Ljava/lang/String;"
        val entries = linkedMapOf(
            "dkcb::c:s:user:host" to owner,
            "dkcb::m:l:user:methods" to "$descriptor|$initDesc",
            "dkcb::f:l:user:fields" to "$countDesc|$textDesc",
        )
        targets.prepare(entries.keys, { true }, entries::get)
        assertEquals(host, targets.clazz(host.name))
        assertEquals(host, targets.clazz(host.name)) // immutable Class can be reused
        assertEquals(read, targets.take(targets.method(descriptor)))
        assertEquals(host.getDeclaredConstructor(), targets.take(targets.method(initDesc)))
        assertEquals(Base::class.java.getDeclaredField("count"), targets.take(targets.field(countDesc)))
        assertEquals(text, targets.take(targets.field(textDesc)))
        assertEquals(6, targets.used.get())
    }

    @Test fun `warm target cancellation leaves synchronous lookup available`() {
        val targets = WarmHookTargets(loader)
        targets.prepare(listOf("dkcb::m:l:user:list", "dkcb::m:s:user:read"), { false }) { fail() }
        val dex = targets.method(descriptor)
        assertNull(targets.take(dex))
        assertEquals(read, dex.resolveMethod(loader))
    }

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

    @Test fun `DEX call sites can name a subclass of the declaring class`() {
        val owner = descriptor.substringBefore("->")
        assertEquals(Parent::class.java.getDeclaredMethod("inherited"), DexMethod("$owner->inherited()I").resolveMethod(loader))
        val intent = DexMethod("$owner->onNewIntent(Ljava/lang/String;)V").resolveMethod(loader)
        assertEquals(Base::class.java, intent.declaringClass)
        val receiver = Host()
        intent.invoke(receiver, "test")
        val count = DexField("$owner->count:I").resolveField(loader)
        assertEquals(Base::class.java, count.declaringClass)
        assertEquals(4, count.getInt(receiver))
        val factory = DexMethod("$owner->emptyListValue()Ljava/util/List;").resolveMethod(loader)
        assertEquals(Base::class.java, factory.requireSignature(static = true).declaringClass)
        assertEquals(emptyList<String>(), factory.invoke(null))
    }

    @Test fun `YouTube and Music framework references resolve to View on cold and cached paths`() {
        val view = android.view.View::class.java
        for (ref in listOf(
            "Landroid/widget/FrameLayout;->findViewById(I)Landroid/view/View;",
            "Landroid/view/ViewGroup;->findViewById(I)Landroid/view/View;",
            "Landroid/view/ViewGroup;->setPadding(IIII)V",
        )) {
            val dex = DexMethod(ref)
            val method = dex.resolveMethod(loader).requireHookable()
            assertEquals(view, method.declaringClass)
            assertEquals(method, DexMethod(dex.toString()).resolveMethod(loader))
        }
    }

    @Test fun `inherited members still require their complete signature`() {
        val owner = descriptor.substringBefore("->")
        assertFailsWith<HookTargetMismatch> { DexMethod("$owner->hidden()I").resolveMethod(loader) }
        assertFailsWith<HookTargetMismatch> { DexMethod("$owner->inherited()Z").resolveMethod(loader) }
        assertFailsWith<HookTargetMismatch> { DexMethod("$owner->onNewIntent(I)V").resolveMethod(loader) }
        assertFailsWith<HookTargetMismatch> { DexField("$owner->count:Z").resolveField(loader) }
    }

    @Test fun `constructors and initializers cannot be inherited`() {
        val owner = descriptor.substringBefore("->")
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

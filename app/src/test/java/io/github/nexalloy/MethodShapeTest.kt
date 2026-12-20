package io.github.nexalloy

import org.luckypray.dexkit.util.OpCodeUtil
import kotlin.test.*

class MethodShapeTest {

    private fun ins(
        name: String,
        vararg registers: Int,
        literal: Long? = null,
        string: Boolean = false,
        ctor: Boolean = false,
    ) = ShapeInstruction(
        opcode = OpCodeUtil.getOpCode(name),
        registers = registers.toList(),
        literal = literal,
        isStringConstant = string,
        invokeIsConstructor = ctor,
    )

    private fun analyze(vararg instructions: ShapeInstruction, flags: MethodFlags = MethodFlags()) =
        MethodShapeAnalyzer.analyze(instructions.toList(), flags)

    // region normalisation and digest

    @Test fun `identical instruction sequences produce the same digest`() {
        val a = analyze(ins("iget-object", 0, 1), ins("return-object", 0))
        val b = analyze(ins("iget-object", 0, 1), ins("return-object", 0))
        assertEquals(a.opcodeHash, b.opcodeHash)
        assertEquals(64, a.opcodeHash.length)
    }

    @Test fun `register numbering does not change the digest`() {
        val a = analyze(ins("move", 0, 1), ins("invoke-virtual", 2), ins("return", 0))
        val b = analyze(ins("move", 7, 9), ins("invoke-virtual", 4), ins("return", 7))
        assertEquals(a.opcodeHash, b.opcodeHash)
        assertEquals(a.instructionCount, b.instructionCount)
    }

    @Test fun `encoding width variants collapse to the same digest`() {
        val narrow = analyze(
            ins("move", 0, 1), ins("goto", 0), ins("const-string", 0, string = true),
            ins("invoke-virtual", 1), ins("const", 0, literal = 1),
        )
        val wide = analyze(
            ins("move/from16", 0, 1), ins("goto/32", 0), ins("const-string/jumbo", 0, string = true),
            ins("invoke-virtual/range", 1), ins("const/high16", 0, literal = 1),
        )
        assertEquals(narrow.opcodeHash, wide.opcodeHash)
    }

    @Test fun `semantically different opcodes stay distinct`() {
        val eq = analyze(ins("if-eq", 0, 1), ins("return-void"))
        val ne = analyze(ins("if-ne", 0, 1), ins("return-void"))
        assertNotEquals(eq.opcodeHash, ne.opcodeHash)

        val read = analyze(ins("iget", 0, 1), ins("return-void"))
        val write = analyze(ins("iput", 0, 1), ins("return-void"))
        assertNotEquals(read.opcodeHash, write.opcodeHash)

        val void = analyze(ins("return-void"))
        val objectReturn = analyze(ins("return-object", 0))
        assertNotEquals(void.opcodeHash, objectReturn.opcodeHash)

        val virtual = analyze(ins("invoke-virtual", 0), ins("return-void"))
        val static = analyze(ins("invoke-static", 0), ins("return-void"))
        assertNotEquals(virtual.opcodeHash, static.opcodeHash)
    }

    @Test fun `nop and payload pseudo instructions are ignored`() {
        val withPayload = analyze(
            ins("packed-switch", 0), ins("nop"), ins("nop"), ins("return-void"),
        )
        val without = analyze(ins("packed-switch", 0), ins("return-void"))
        assertEquals(without.opcodeHash, withPayload.opcodeHash)
        assertEquals(2, withPayload.instructionCount)
        assertEquals(1, withPayload.switchCount)
    }

    // endregion

    // region counters

    @Test fun `invoke count follows instructions not distinct targets`() {
        val shape = analyze(
            ins("invoke-virtual", 0), ins("invoke-virtual", 0), ins("invoke-static", 1),
            ins("invoke-interface/range", 2), ins("return-void"),
        )
        assertEquals(4, shape.invokeCount)
    }

    @Test fun `field access and branch counters are instruction based`() {
        val shape = analyze(
            ins("iget", 0, 1), ins("iget-object", 0, 2), ins("sget-wide", 3),
            ins("iput", 0, 1), ins("sput-object", 4),
            ins("if-eqz", 0), ins("if-ge", 1, 2), ins("if-lez", 3),
            ins("sparse-switch", 0), ins("packed-switch", 1),
            ins("return", 0), ins("return-object", 1), ins("throw", 2),
        )
        assertEquals(3, shape.fieldReadCount)
        assertEquals(2, shape.fieldWriteCount)
        assertEquals(3, shape.conditionalBranchCount)
        assertEquals(2, shape.switchCount)
        assertEquals(2, shape.returnCount)
        assertEquals(1, shape.throwCount)
        assertEquals(13, shape.instructionCount)
    }

    @Test fun `optional counters are collected`() {
        val shape = analyze(
            ins("new-instance", 0), ins("new-array", 1, 2), ins("goto", 0),
            ins("monitor-enter", 0), ins("monitor-exit", 0),
        )
        assertEquals(2, shape.allocationCount)
        assertEquals(1, shape.gotoCount)
        assertEquals(2, shape.monitorCount)
    }

    // endregion

    // region body classification

    @Test fun `a lone return-void is an empty body`() {
        assertEquals(BodyKind.EMPTY_RETURN, analyze(ins("return-void")).bodyKind)
        assertEquals(
            BodyKind.EMPTY_RETURN,
            analyze(ins("nop"), ins("return-void"), ins("nop")).bodyKind,
        )
    }

    @Test fun `a body with a side effect is not an empty body`() {
        assertEquals(BodyKind.NORMAL, analyze(ins("iput", 0, 1), ins("return-void")).bodyKind)
        assertEquals(
            BodyKind.NORMAL,
            analyze(ins("if-eqz", 0), ins("return-void")).bodyKind,
        )
        assertEquals(
            BodyKind.NORMAL,
            analyze(ins("invoke-static", 0), ins("return-void"), ins("return-void")).bodyKind,
        )
    }

    @Test fun `constant returns are recognised with their kind`() {
        val zero = analyze(ins("const/4", 0, literal = 0), ins("return", 0))
        assertEquals(BodyKind.CONSTANT_RETURN, zero.bodyKind)
        assertEquals(ConstantKind.ZERO, zero.constantKind)

        val one = analyze(ins("const/4", 0, literal = 1), ins("return", 0))
        assertEquals(ConstantKind.ONE, one.constantKind)

        val nullRef = analyze(ins("const/4", 0, literal = 0), ins("return-object", 0))
        assertEquals(BodyKind.CONSTANT_RETURN, nullRef.bodyKind)
        assertEquals(ConstantKind.NULL, nullRef.constantKind)

        val other = analyze(ins("const/16", 2, literal = 42), ins("return", 2))
        assertEquals(BodyKind.CONSTANT_RETURN, other.bodyKind)
        assertEquals(ConstantKind.OTHER_INTEGER, other.constantKind)

        val text = analyze(ins("const-string", 1, string = true), ins("return-object", 1))
        assertEquals(BodyKind.CONSTANT_RETURN, text.bodyKind)
        assertEquals(ConstantKind.STRING, text.constantKind)
    }

    @Test fun `a constant loaded into another register is not a constant return`() {
        val shape = analyze(ins("const/4", 0, literal = 1), ins("return", 1))
        assertEquals(BodyKind.NORMAL, shape.bodyKind)
        assertEquals(ConstantKind.NONE, shape.constantKind)
    }

    @Test fun `a boolean flip keeps the digest but changes the constant kind`() {
        val before = analyze(ins("const/4", 0, literal = 0), ins("return", 0))
        val after = analyze(ins("const/4", 0, literal = 1), ins("return", 0))
        assertEquals(before.opcodeHash, after.opcodeHash)
        assertNotEquals(before.constantKind, after.constantKind)
    }

    @Test fun `simple forwarders are recognised`() {
        val value = analyze(ins("invoke-static", 0), ins("move-result", 1), ins("return", 1))
        assertEquals(BodyKind.SIMPLE_FORWARDER, value.bodyKind)

        val void = analyze(ins("invoke-virtual", 0), ins("return-void"))
        assertEquals(BodyKind.SIMPLE_FORWARDER, void.bodyKind)
    }

    @Test fun `a forwarder that does not return the call result is not recognised`() {
        val shape = analyze(ins("invoke-static", 0), ins("move-result", 1), ins("return", 2))
        assertEquals(BodyKind.NORMAL, shape.bodyKind)
    }

    @Test fun `throw only bodies are recognised conservatively`() {
        assertEquals(BodyKind.THROW_ONLY, analyze(ins("throw", 0)).bodyKind)
        val constructed = analyze(
            ins("new-instance", 0),
            ins("invoke-direct", 0, ctor = true),
            ins("throw", 0),
        )
        assertEquals(BodyKind.THROW_ONLY, constructed.bodyKind)
    }

    @Test fun `a method that merely contains a throw is not throw only`() {
        val shape = analyze(
            ins("if-eqz", 0), ins("throw", 0), ins("return-void"),
        )
        assertEquals(BodyKind.NORMAL, shape.bodyKind)
    }

    @Test fun `ordinary short methods are not misclassified`() {
        val getter = analyze(ins("iget-object", 0, 1), ins("return-object", 0))
        assertEquals(BodyKind.NORMAL, getter.bodyKind)

        val setter = analyze(ins("iput-object", 0, 1), ins("return-void"))
        assertEquals(BodyKind.NORMAL, setter.bodyKind)

        val short = analyze(ins("invoke-virtual", 0), ins("move-result", 1), ins("if-eqz", 1), ins("return", 1))
        assertEquals(BodyKind.NORMAL, short.bodyKind)
    }

    @Test fun `constructors bridge and synthetic methods skip the degradation rules`() {
        val ctor = analyze(ins("return-void"), flags = MethodFlags(isConstructor = true))
        assertEquals(BodyKind.UNKNOWN, ctor.bodyKind)

        val clinit = analyze(ins("return-void"), flags = MethodFlags(isStaticInitializer = true))
        assertEquals(BodyKind.UNKNOWN, clinit.bodyKind)

        val bridge = analyze(ins("invoke-virtual", 0), ins("return-void"), flags = MethodFlags(isBridge = true))
        assertEquals(BodyKind.UNKNOWN, bridge.bodyKind)

        val synthetic = analyze(ins("const/4", 0, literal = 0), ins("return", 0), flags = MethodFlags(isSynthetic = true))
        assertEquals(BodyKind.UNKNOWN, synthetic.bodyKind)
        assertEquals(ConstantKind.NONE, synthetic.constantKind)
    }

    @Test fun `a method without code is never an empty implementation`() {
        val shape = analyze()
        assertEquals(BodyKind.NO_CODE, shape.bodyKind)
        assertEquals(0, shape.instructionCount)

        val abstract = MethodShape.unavailable(ShapeAvailability.ABSTRACT, MethodFlags())
        assertEquals(BodyKind.NO_CODE, abstract.bodyKind)
        assertEquals(ShapeAvailability.ABSTRACT, abstract.availability)
        assertNull(abstract.directCallerCount)

        val native = MethodShape.unavailable(ShapeAvailability.NATIVE, MethodFlags())
        assertEquals(BodyKind.NO_CODE, native.bodyKind)
    }

    // endregion

    // region direct callers

    @Test fun `direct callers are deduplicated by full descriptor`() {
        val target = "Lx/a;->b()V"
        val callers = MethodShapeCollector.countDirectCallers(
            target,
            listOf("Ly/c;->d()V", "Ly/c;->d()V", "Lz/e;->d()V", "Lw/f;->g(I)V"),
        )
        assertEquals(3, callers.count)
        assertFalse(callers.selfRecursive)
    }

    @Test fun `same name in different classes counts separately`() {
        val callers = MethodShapeCollector.countDirectCallers(
            "Lx/a;->b()V",
            listOf("Ly/c;->run()V", "Lz/d;->run()V"),
        )
        assertEquals(2, callers.count)
    }

    @Test fun `self recursion never counts as an external caller`() {
        val target = "Lx/a;->b()V"
        val onlySelf = MethodShapeCollector.countDirectCallers(target, listOf(target, target))
        assertEquals(0, onlySelf.count)
        assertTrue(onlySelf.selfRecursive)

        val withOthers = MethodShapeCollector.countDirectCallers(
            target,
            listOf(target, "Ly/c;->d()V"),
        )
        assertEquals(1, withOthers.count)
        assertTrue(withOthers.selfRecursive)
    }

    @Test fun `an empty caller list is a successful zero`() {
        val callers = MethodShapeCollector.countDirectCallers("Lx/a;->b()V", emptyList())
        assertEquals(0, callers.count)
        assertFalse(callers.selfRecursive)
    }

    // endregion

    // region per-APK cache

    @Test fun `a method shared by several fingerprints is measured once per APK`() {
        val apk = FingerprintTestReport.Apk("host_1.apk", "host", "1")
        var measured = 0
        val measure = {
            measured++
            MethodShape.unavailable(ShapeAvailability.AVAILABLE, MethodFlags())
        }
        apk.methodShape("Lx/a;->b()V", measure)
        apk.methodShape("Lx/a;->b()V", measure)
        apk.methodShape("Lx/a;->c()V", measure)
        assertEquals(2, measured)
        assertEquals(2, apk.methodShapes.size)
    }

    @Test fun `two APKs never share a method shape cache`() {
        val first = FingerprintTestReport.Apk("host_1.apk", "host", "1")
        val second = FingerprintTestReport.Apk("host_2.apk", "host", "2")
        var measured = 0
        val measure = {
            measured++
            MethodShape.unavailable(ShapeAvailability.AVAILABLE, MethodFlags())
        }
        first.methodShape("Lx/a;->b()V", measure)
        second.methodShape("Lx/a;->b()V", measure)
        assertEquals(2, measured)
    }

    // endregion
}

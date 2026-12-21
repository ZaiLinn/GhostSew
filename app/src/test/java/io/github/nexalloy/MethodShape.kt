package io.github.nexalloy

import org.luckypray.dexkit.DexAccessFlags
import org.luckypray.dexkit.result.MethodData
import org.luckypray.dexkit.util.OpCodeUtil
import java.security.MessageDigest

/**
 * Why a method body could or could not be measured.
 *
 * [AVAILABLE] is the only state whose numbers may be compared. Every other state means
 * "no structural data", never "the structure did not change".
 */
enum class ShapeAvailability { AVAILABLE, ABSTRACT, NATIVE, NO_CODE, UNAVAILABLE, NOT_APPLICABLE }

/** Conservative classification of a method body. */
enum class BodyKind {
    NORMAL, EMPTY_RETURN, CONSTANT_RETURN, SIMPLE_FORWARDER, THROW_ONLY, UNKNOWN, NO_CODE
}

/**
 * Kind of a reliably recognised returned constant. Only the kind is recorded, never the
 * value of a string or any other host data.
 */
enum class ConstantKind { NONE, ZERO, ONE, NULL, OTHER_INTEGER, STRING }

/** One DEX instruction reduced to what the shape analysis needs. */
data class ShapeInstruction(
    val opcode: Int,
    val registers: List<Int> = emptyList(),
    val literal: Long? = null,
    val isStringConstant: Boolean = false,
    val invokeIsConstructor: Boolean = false,
)

/** Method identity bits that decide whether degradation rules may apply. */
data class MethodFlags(
    val isConstructor: Boolean = false,
    val isStaticInitializer: Boolean = false,
    val isBridge: Boolean = false,
    val isSynthetic: Boolean = false,
)

/** Everything derived from the instruction stream alone. */
data class MethodShapeCore(
    val instructionCount: Int,
    val opcodeHash: String,
    val invokeCount: Int,
    val conditionalBranchCount: Int,
    val switchCount: Int,
    val fieldReadCount: Int,
    val fieldWriteCount: Int,
    val returnCount: Int,
    val throwCount: Int,
    val allocationCount: Int,
    val gotoCount: Int,
    val monitorCount: Int,
    val bodyKind: BodyKind,
    val constantKind: ConstantKind,
)

/** The serialised per-method entry written into the fingerprint scan report. */
data class MethodShape(
    val availability: ShapeAvailability,
    val instructionCount: Int,
    val opcodeHash: String,
    val invokeCount: Int,
    val conditionalBranchCount: Int,
    val switchCount: Int,
    val fieldReadCount: Int,
    val fieldWriteCount: Int,
    val returnCount: Int,
    val throwCount: Int,
    val allocationCount: Int,
    val gotoCount: Int,
    val monitorCount: Int,
    val directCallerCount: Int?,
    val selfRecursive: Boolean,
    val bodyKind: BodyKind,
    val constantKind: ConstantKind,
    val isConstructor: Boolean,
    val isStaticInitializer: Boolean,
    val isBridge: Boolean,
    val isSynthetic: Boolean,
) {
    companion object {
        /** Bump when the feature set or the normalisation changes; mismatched data is not comparable. */
        const val VERSION = 1

        fun unavailable(availability: ShapeAvailability, flags: MethodFlags) = MethodShape(
            availability = availability,
            instructionCount = 0,
            opcodeHash = "",
            invokeCount = 0,
            conditionalBranchCount = 0,
            switchCount = 0,
            fieldReadCount = 0,
            fieldWriteCount = 0,
            returnCount = 0,
            throwCount = 0,
            allocationCount = 0,
            gotoCount = 0,
            monitorCount = 0,
            directCallerCount = null,
            selfRecursive = false,
            bodyKind = BodyKind.NO_CODE,
            constantKind = ConstantKind.NONE,
            isConstructor = flags.isConstructor,
            isStaticInitializer = flags.isStaticInitializer,
            isBridge = flags.isBridge,
            isSynthetic = flags.isSynthetic,
        )
    }
}

/**
 * Pure analysis of a DEX instruction stream.
 *
 * Every rule here is deliberately conservative: when a shape cannot be recognised with
 * certainty the result falls back to [BodyKind.NORMAL] or [BodyKind.UNKNOWN] instead of
 * guessing a degradation.
 */
object MethodShapeAnalyzer {

    /**
     * Opcode 0x00 is both `nop` and the opcode byte of every DEX payload pseudo-instruction
     * (packed-switch, sparse-switch and fill-array-data payloads). Both are ignored, so
     * payload data never reaches [MethodShapeCore.instructionCount] or the digest.
     */
    fun isPayloadOrNop(opcode: Int): Boolean = opcode == 0

    fun name(opcode: Int): String = OpCodeUtil.getOpFormat(opcode)

    /** Canonical token for an opcode, collapsing encoding-width and quickened variants only. */
    fun canonical(name: String): String = when {
        name == "nop" -> "nop"
        name == "move-exception" -> "move-exception"
        name == "move-result" || name == "move-result-wide" || name == "move-result-object" -> name
        name.startsWith("move-wide") -> "move-wide"
        name.startsWith("move-object") -> "move-object"
        name.startsWith("move") -> "move"
        name.startsWith("goto") -> "goto"
        name.startsWith("const-method") -> name
        name.startsWith("const-string") -> "const-string"
        name.startsWith("const-wide") -> "const-wide"
        name.startsWith("const-class") -> "const-class"
        name.startsWith("const") -> "const"
        name.startsWith("invoke-") -> name
            .removeSuffix("/range-quick").removeSuffix("/range").removeSuffix("-quick")
        name.startsWith("iget") || name.startsWith("iput") ||
            name.startsWith("sget") || name.startsWith("sput") -> name.removeSuffix("-quick")
        name.startsWith("filled-new-array") -> "filled-new-array"
        name.endsWith("/2addr") || name.endsWith("/lit16") || name.endsWith("/lit8") ->
            name.substringBefore('/')
        name == "return-void-no-barrier" -> "return-void"
        else -> name
    }

    fun isInvoke(name: String) = name.startsWith("invoke-")
    fun isConditional(name: String) = name.startsWith("if-")
    fun isSwitch(name: String) = name == "packed-switch" || name == "sparse-switch"
    fun isFieldRead(name: String) = name.startsWith("iget") || name.startsWith("sget")
    fun isFieldWrite(name: String) = name.startsWith("iput") || name.startsWith("sput")
    fun isReturn(name: String) = name.startsWith("return")
    fun isThrow(name: String) = name == "throw"
    fun isAllocation(name: String) = name == "new-instance" || name == "new-array"
    fun isGoto(name: String) = name.startsWith("goto")
    fun isMonitor(name: String) = name.startsWith("monitor-")

    /** Stable digest of a normalised opcode sequence. */
    fun digest(tokens: List<String>): String {
        val md = MessageDigest.getInstance("SHA-256")
        for (token in tokens) {
            md.update(token.toByteArray(Charsets.UTF_8))
            md.update(0x1f)
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    fun analyze(instructions: List<ShapeInstruction>, flags: MethodFlags): MethodShapeCore {
        val effective = instructions.filterNot { isPayloadOrNop(it.opcode) }
        val names = effective.map { name(it.opcode) }
        val tokens = names.map { canonical(it) }
        var invoke = 0
        var conditional = 0
        var switch = 0
        var fieldRead = 0
        var fieldWrite = 0
        var returns = 0
        var throws = 0
        var allocations = 0
        var gotos = 0
        var monitors = 0
        for (opName in names) {
            if (isInvoke(opName)) invoke++
            if (isConditional(opName)) conditional++
            if (isSwitch(opName)) switch++
            if (isFieldRead(opName)) fieldRead++
            if (isFieldWrite(opName)) fieldWrite++
            if (isReturn(opName)) returns++
            if (isThrow(opName)) throws++
            if (isAllocation(opName)) allocations++
            if (isGoto(opName)) gotos++
            if (isMonitor(opName)) monitors++
        }
        val (kind, constant) = classify(effective, names, flags)
        return MethodShapeCore(
            instructionCount = effective.size,
            opcodeHash = digest(tokens),
            invokeCount = invoke,
            conditionalBranchCount = conditional,
            switchCount = switch,
            fieldReadCount = fieldRead,
            fieldWriteCount = fieldWrite,
            returnCount = returns,
            throwCount = throws,
            allocationCount = allocations,
            gotoCount = gotos,
            monitorCount = monitors,
            bodyKind = kind,
            constantKind = constant,
        )
    }

    private fun classify(
        instructions: List<ShapeInstruction>,
        names: List<String>,
        flags: MethodFlags,
    ): Pair<BodyKind, ConstantKind> {
        if (instructions.isEmpty()) return BodyKind.NO_CODE to ConstantKind.NONE
        // Constructors, static initialisers, bridge and synthetic methods are excluded from
        // the degradation rules; their bodies legitimately look trivial.
        if (flags.isConstructor || flags.isStaticInitializer || flags.isBridge || flags.isSynthetic) {
            return BodyKind.UNKNOWN to ConstantKind.NONE
        }
        val first = instructions[0]
        val firstName = names[0]
        when (instructions.size) {
            1 -> {
                if (firstName == "return-void" || firstName == "return-void-no-barrier") {
                    return BodyKind.EMPTY_RETURN to ConstantKind.NONE
                }
                if (isThrow(firstName)) return BodyKind.THROW_ONLY to ConstantKind.NONE
                return BodyKind.NORMAL to ConstantKind.NONE
            }
            2 -> {
                // const <reg> ; return <reg> — the written and read register must match.
                if (isConstLoad(firstName) && isValueReturn(names[1]) &&
                    sameRegister(first, instructions[1])
                ) {
                    return BodyKind.CONSTANT_RETURN to constantKindOf(first, names[1])
                }
                // invoke ; return-void — a void forwarder with no other effect.
                if (isInvoke(firstName) && (names[1] == "return-void" || names[1] == "return-void-no-barrier")) {
                    return BodyKind.SIMPLE_FORWARDER to ConstantKind.NONE
                }
                return BodyKind.NORMAL to ConstantKind.NONE
            }
            3 -> {
                // invoke ; move-result <reg> ; return <reg>
                if (isInvoke(firstName) && names[1].startsWith("move-result") &&
                    isValueReturn(names[2]) && sameRegister(instructions[1], instructions[2])
                ) {
                    return BodyKind.SIMPLE_FORWARDER to ConstantKind.NONE
                }
                // new-instance <reg> ; invoke-direct <init> ; throw <reg>
                if (firstName == "new-instance" && isInvoke(names[1]) && instructions[1].invokeIsConstructor &&
                    isThrow(names[2]) && sameRegister(first, instructions[2]) &&
                    instructions[1].registers.contains(first.registers.firstOrNull())
                ) {
                    return BodyKind.THROW_ONLY to ConstantKind.NONE
                }
                return BodyKind.NORMAL to ConstantKind.NONE
            }
        }
        return BodyKind.NORMAL to ConstantKind.NONE
    }

    private fun isConstLoad(name: String) = name.startsWith("const") && !name.startsWith("const-class") &&
        !name.startsWith("const-method")

    private fun isValueReturn(name: String) = name == "return" || name == "return-wide" ||
        name == "return-object"

    private fun sameRegister(writer: ShapeInstruction, reader: ShapeInstruction): Boolean {
        val written = writer.registers.firstOrNull() ?: return false
        val read = reader.registers.firstOrNull() ?: return false
        return written == read
    }

    private fun constantKindOf(constant: ShapeInstruction, returnName: String): ConstantKind {
        if (constant.isStringConstant) return ConstantKind.STRING
        val literal = constant.literal ?: return ConstantKind.NONE
        return when {
            literal == 0L && returnName == "return-object" -> ConstantKind.NULL
            literal == 0L -> ConstantKind.ZERO
            literal == 1L -> ConstantKind.ONE
            else -> ConstantKind.OTHER_INTEGER
        }
    }
}

/** Adapts DexKit [MethodData] to [MethodShape] and caches per APK. */
object MethodShapeCollector {

    /** Distinct external direct callers plus whether the method calls itself. */
    data class DirectCallers(val count: Int, val selfRecursive: Boolean)

    /**
     * Counts distinct callers by full method descriptor. A method that only calls itself
     * has zero external callers, so self-recursion cannot mask a vanished call site.
     */
    fun countDirectCallers(target: String, callerDescriptors: List<String>): DirectCallers {
        val distinct = callerDescriptors.distinct()
        return DirectCallers(
            count = distinct.count { it != target },
            selfRecursive = distinct.contains(target),
        )
    }

    fun flagsOf(method: MethodData) = MethodFlags(
        isConstructor = method.isConstructor,
        isStaticInitializer = method.isStaticInitializer,
        isBridge = method.accessFlags and DexAccessFlags.BRIDGE != 0,
        isSynthetic = method.accessFlags and DexAccessFlags.SYNTHETIC != 0,
    )

    fun availabilityOf(method: MethodData, rawInstructions: List<ShapeInstruction>): ShapeAvailability = when {
        method.accessFlags and DexAccessFlags.ABSTRACT != 0 -> ShapeAvailability.ABSTRACT
        method.accessFlags and DexAccessFlags.NATIVE != 0 -> ShapeAvailability.NATIVE
        rawInstructions.isEmpty() -> ShapeAvailability.NO_CODE
        rawInstructions.all { MethodShapeAnalyzer.isPayloadOrNop(it.opcode) } -> ShapeAvailability.NO_CODE
        else -> ShapeAvailability.AVAILABLE
    }

    fun toShapeInstruction(instruction: org.luckypray.dexkit.result.InstructionData) = ShapeInstruction(
        opcode = instruction.opcode,
        registers = instruction.registers.toList(),
        literal = instruction.literal,
        isStringConstant = instruction.string != null,
        invokeIsConstructor = instruction.methodRef?.isConstructor == true,
    )

    /**
     * Reads the method body and its direct callers while the bridge is open.
     * A failed caller lookup leaves the body usable, and vice versa.
     */
    fun extract(method: MethodData): MethodShape {
        val callers = try {
            countDirectCallers(method.descriptor, method.callers.map { it.descriptor })
        } catch (_: Exception) {
            null
        }
        return readBody(method).copy(
            directCallerCount = callers?.count,
            selfRecursive = callers?.selfRecursive ?: false,
        )
    }

    private fun readBody(method: MethodData): MethodShape {
        var flags = MethodFlags()
        return try {
            flags = flagsOf(method)
            // Operand inspection is only useful for the short, recognisable bodies.
            val raw = try {
                val code = method.instructions.filterNot { MethodShapeAnalyzer.isPayloadOrNop(it.opcode) }
                if (code.size <= 3) code.map(::toShapeInstruction) else code.map { ShapeInstruction(it.opcode) }
            } catch (failure: Exception) {
                // DexKit can fail to resolve an operand while still exposing the opcode stream.
                val codes = method.opCodes.filterNot(MethodShapeAnalyzer::isPayloadOrNop)
                if (codes.size <= 3) throw failure
                codes.map { ShapeInstruction(it) }
            }
            val availability = availabilityOf(method, raw)
            if (availability != ShapeAvailability.AVAILABLE) {
                return MethodShape.unavailable(availability, flags)
            }
            val core = MethodShapeAnalyzer.analyze(raw, flags)
            MethodShape(
                availability = availability,
                instructionCount = core.instructionCount,
                opcodeHash = core.opcodeHash,
                invokeCount = core.invokeCount,
                conditionalBranchCount = core.conditionalBranchCount,
                switchCount = core.switchCount,
                fieldReadCount = core.fieldReadCount,
                fieldWriteCount = core.fieldWriteCount,
                returnCount = core.returnCount,
                throwCount = core.throwCount,
                allocationCount = core.allocationCount,
                gotoCount = core.gotoCount,
                monitorCount = core.monitorCount,
                directCallerCount = null,
                selfRecursive = false,
                bodyKind = core.bodyKind,
                constantKind = core.constantKind,
                isConstructor = flags.isConstructor,
                isStaticInitializer = flags.isStaticInitializer,
                isBridge = flags.isBridge,
                isSynthetic = flags.isSynthetic,
            )
        } catch (failure: Exception) {
            System.err.println("Method shape unavailable for ${method.descriptor} (${failure.javaClass.simpleName})")
            MethodShape.unavailable(ShapeAvailability.UNAVAILABLE, flags)
        }
    }
}

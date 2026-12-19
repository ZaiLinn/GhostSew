package io.github.nexalloy.morphe.youtube.misc.litho.rendernext

import io.github.nexalloy.SkipTest
import io.github.nexalloy.morphe.Fingerprint
import io.github.nexalloy.morphe.InstructionLocation.MatchAfterImmediately
import io.github.nexalloy.morphe.InstructionLocation.MatchAfterWithin
import io.github.nexalloy.morphe.Opcode
import io.github.nexalloy.morphe.findMethodDirect
import io.github.nexalloy.morphe.findMethodListDirect
import io.github.nexalloy.morphe.methodCall
import io.github.nexalloy.morphe.opcode
import io.github.nexalloy.morphe.string

/**
 * Reads the enable_rendernext field of an Element proto, set by the server.
 * If true, the element is presented with an ElementsView instead of Litho.
 */
internal object RenderNextEnablementCheckFingerprint : Fingerprint(
    returnType = "Z",
    filters = listOf(
        string("Failed to read Element proto passed in to RenderNextEnablementCheck: ")
    )
)

/**
 * Callers of the enablement check, if it reads a proto reader. They create the reader
 * from the bytes of the element and pass it to the check.
 */
@SkipTest
internal object RenderNextEnablementCheckCallerFingerprint : Fingerprint(
    filters = listOf(
        opcode(Opcode.ARRAY_LENGTH),
        methodCall(
            opcode = Opcode.INVOKE_STATIC,
            parameters = listOf("[B", "I", "I", "Z"),
            location = MatchAfterWithin(1)
        ),
        opcode(Opcode.MOVE_RESULT_OBJECT, location = MatchAfterImmediately()),
        methodCall(
            reference = { RenderNextEnablementCheckFingerprint() },
            location = MatchAfterImmediately()
        )
    )
)

@get:SkipTest
internal val renderNextEnablementCheckCallers = findMethodListDirect {
    if (RenderNextEnablementCheckFingerprint().paramTypeNames.firstOrNull() == "byte[]") {
        emptyList()
    } else {
        RenderNextEnablementCheckCallerFingerprint.matchAllOrNull()?.map { it.method } ?: emptyList()
    }
}

@get:SkipTest
internal val renderNextProtoReaderMethod = findMethodDirect {
    RenderNextEnablementCheckCallerFingerprint.matchAll().first()
        .instructionMatches[1].instruction.methodRef!!
}

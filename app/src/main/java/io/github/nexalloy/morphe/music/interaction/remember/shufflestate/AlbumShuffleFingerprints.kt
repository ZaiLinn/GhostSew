/*
 * Adapted from Morphe, https://github.com/MorpheApp/morphe-patches/pull/6166
 * See the included NOTICE file for GPLv3 Section 7 terms.
 */
package io.github.nexalloy.morphe.music.interaction.remember.shufflestate

import io.github.nexalloy.AllowAbstract
import io.github.nexalloy.morphe.Fingerprint
import io.github.nexalloy.morphe.InstructionLocation.MatchAfterImmediately
import io.github.nexalloy.morphe.InstructionLocation.MatchAfterWithin
import io.github.nexalloy.morphe.Opcode
import io.github.nexalloy.morphe.checkCast
import io.github.nexalloy.morphe.fieldAccess
import io.github.nexalloy.morphe.findFieldDirect
import io.github.nexalloy.morphe.findMethodDirect
import io.github.nexalloy.morphe.methodCall
import io.github.nexalloy.morphe.music.misc.audiovideoswitch.queueDisplayFields
import io.github.nexalloy.morphe.music.misc.audiovideoswitch.queueLaneMoveMethod
import io.github.nexalloy.morphe.music.misc.audiovideoswitch.queueManagerClass

/**
 * Committing a drag moves the lane, notifies the native queue of the new neighbor,
 * then clears the pending move.
 */
internal object DisplayedQueueMoveFingerprint : Fingerprint(
    definingClass = { queueDisplayFields().first().type.descriptor },
    parameters = { listOf("I", "I") },
    returnType = { "V" },
    filters = listOf(
        methodCall(reference = { queueLaneMoveMethod() }),
        methodCall(parameters = listOf("L", "L"), returnType = "V"),
        fieldAccess(definingClass = "this", opcode = Opcode.IPUT_OBJECT),
    ),
)

/**
 * Resolves the native queue mutation notifier provider from the queue removal operation.
 */
internal object QueueRemovalMutationFingerprint : Fingerprint(
    definingClass = { queueManagerClass().descriptor },
    parameters = { listOf("L") },
    returnType = { "V" },
    filters = listOf(
        fieldAccess(
            definingClass = "this",
            type = { queueDisplayFields().first().type.descriptor },
            opcode = Opcode.IGET_OBJECT,
        ),
        fieldAccess(
            definingClass = "this",
            opcode = Opcode.IGET_OBJECT,
            location = MatchAfterWithin(5),
        ),
        methodCall(
            parameters = emptyList(),
            returnType = "Ljava/lang/Object;",
            location = MatchAfterImmediately(),
        ),
        checkCast("L", location = MatchAfterWithin(2)),
        methodCall(
            parameters = listOf("L", "Z"),
            returnType = "V",
            location = MatchAfterWithin(4),
        ),
    ),
)

@get:AllowAbstract
internal val albumShuffleMoveNotifierMethod = findMethodDirect {
    DisplayedQueueMoveFingerprint.instructionMatches[1].instruction.methodRef!!
}

internal val albumShuffleMutationProviderField = findFieldDirect {
    QueueRemovalMutationFingerprint.instructionMatches[1].instruction.fieldRef!!
}

@get:AllowAbstract
internal val albumShuffleMutationProviderMethod = findMethodDirect {
    QueueRemovalMutationFingerprint.instructionMatches[2].instruction.methodRef!!
}

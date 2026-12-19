package io.github.nexalloy.morphe.youtube.interaction.loop

import io.github.nexalloy.morphe.AccessFlags
import io.github.nexalloy.morphe.Fingerprint
import io.github.nexalloy.morphe.Opcode
import io.github.nexalloy.morphe.ResourceType
import io.github.nexalloy.morphe.methodCall
import io.github.nexalloy.morphe.opcode
import io.github.nexalloy.morphe.resourceLiteral

/**
 * Sleep-timer controller anchors shared with the (deferred) sleep-timer button.
 *
 * Upstream `LoopVideoPatch` patches the host sleep-timer class to expose whether the timer is set
 * to stop at the end of the video, and hands the extension a controller proxy from the timer
 * constructor. The runtime hook that installs that proxy is deferred with the sleep-timer button;
 * these fingerprints are kept so the controller wiring can reuse them without re-deriving the
 * host anchors. They are not hooked by [LoopVideoPatch] in this round.
 */
internal object SleepTimerCancelMethodFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf("Z"),
    filters = listOf(
        resourceLiteral(ResourceType.STRING, "sleeptimer_snackbar_canceled_text")
    )
)

internal object SleepTimerConstructorFingerprint : Fingerprint(
    classFingerprint = SleepTimerCancelMethodFingerprint,
    name = "<init>",
    filters = listOf(
        methodCall(opcode = Opcode.INVOKE_DIRECT, name = "<init>")
    )
)

internal object SleepTimerVideoEndedEventFingerprint : Fingerprint(
    classFingerprint = SleepTimerCancelMethodFingerprint,
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf("I", "Z"),
    filters = listOf(
        opcode(Opcode.IGET_OBJECT),
        opcode(Opcode.SGET_OBJECT)
    )
)

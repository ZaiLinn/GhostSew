/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5308
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package io.github.nexalloy.morphe.reddit.layout.playbackspeed

import io.github.nexalloy.morphe.Fingerprint
import io.github.nexalloy.morphe.InstructionLocation.MatchAfterImmediately
import io.github.nexalloy.morphe.InstructionLocation.MatchAfterWithin
import io.github.nexalloy.morphe.Opcode
import io.github.nexalloy.morphe.StrictQuery
import io.github.nexalloy.morphe.checkCast
import io.github.nexalloy.morphe.findMethodDirect
import io.github.nexalloy.morphe.methodCall
import io.github.nexalloy.morphe.opcode

internal const val VIDEO_PLAYBACK_SPEED_VARIANT_CLASS =
    "Lcom/reddit/features/VideoPlaybackSpeedVariant;"

@StrictQuery
internal object VideoPlaybackSpeedParserFingerprint : Fingerprint(
    returnType = "Ljava/lang/Object;",
    parameters = listOf("Ljava/lang/Object;"),
    filters = listOf(
        methodCall(
            definingClass = VIDEO_PLAYBACK_SPEED_VARIANT_CLASS,
            name = "getEntries",
        ),
        methodCall(
            definingClass = VIDEO_PLAYBACK_SPEED_VARIANT_CLASS,
            name = "getVariant",
        ),
        methodCall(
            definingClass = "Lkotlin/jvm/internal/Intrinsics;",
            name = "areEqual",
        ),
        checkCast(
            VIDEO_PLAYBACK_SPEED_VARIANT_CLASS,
            location = MatchAfterWithin(10),
        ),
        opcode(Opcode.RETURN_OBJECT, location = MatchAfterImmediately()),
    ),
)

internal val videoPlaybackSpeedGetEntriesMethod = findMethodDirect {
    VideoPlaybackSpeedParserFingerprint.instructionMatches[0].instruction.methodRef!!
}

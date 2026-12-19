/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5699
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package io.github.nexalloy.morphe.reddit.layout.videopip

import io.github.nexalloy.morphe.AccessFlags
import io.github.nexalloy.morphe.Fingerprint
import io.github.nexalloy.morphe.InstructionLocation.MatchAfterImmediately
import io.github.nexalloy.morphe.InstructionLocation.MatchAfterWithin
import io.github.nexalloy.morphe.Opcode
import io.github.nexalloy.morphe.StrictQuery
import io.github.nexalloy.morphe.anyInstruction
import io.github.nexalloy.morphe.fieldAccess
import io.github.nexalloy.morphe.findFieldDirect
import io.github.nexalloy.morphe.findMethodDirect
import io.github.nexalloy.morphe.methodCall
import io.github.nexalloy.morphe.opcode
import io.github.nexalloy.morphe.string

private const val FULL_BLEED_VIEW_MODEL_CLASS = "Lcom/reddit/fullbleedplayer/ui/FullBleedViewModel;"
private const val FULL_BLEED_CHROME_STATE_CLASS = "Lcom/reddit/fullbleedplayer/ui/FullBleedChromeState;"

/**
 * Base activity of the app, which the full screen video player activity extends.
 */
@StrictQuery
internal object UserLeaveHintFingerprint : Fingerprint(
    definingClass = "Lcom/reddit/legacyactivity/",
    name = "onUserLeaveHint",
    returnType = "V",
    parameters = listOf(),
    filters = listOf(
        methodCall(
            definingClass = "Ljava/lang/System;",
            name = "currentTimeMillis",
        ),
    ),
)

/**
 * AndroidX ComponentActivity, whose method is final and cannot be overridden by the player activity.
 */
@StrictQuery
internal object PictureInPictureModeChangedFingerprint : Fingerprint(
    definingClass = "Landroidx/activity/",
    name = "onPictureInPictureModeChanged",
    returnType = "V",
    parameters = listOf("Z", "Landroid/content/res/Configuration;"),
)

/**
 * Before 2026.45.0 the combined conditions are calculated by the callers,
 * and this method plays or pauses the player with the result.
 */
@StrictQuery
internal object LegacyFullBleedSetActiveFingerprint : Fingerprint(
    definingClass = FULL_BLEED_VIEW_MODEL_CLASS,
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf("Z"),
    filters = listOf(
        methodCall(definingClass = "Ljava/lang/Boolean;", name = "booleanValue"),
        fieldAccess(opcode = Opcode.IPUT_BOOLEAN, definingClass = "this"),
    ),
)

@StrictQuery
internal object ChromeStateModificationToStringFingerprint : Fingerprint(
    name = "toString",
    returnType = "Ljava/lang/String;",
    parameters = listOf(),
    filters = listOf(
        string("ChromeStateModification(modifier="),
    ),
)

/**
 * Handles a tap on the video, which shows or hides the buttons drawn over it.
 */
@StrictQuery
internal object ToggleChromeFingerprint : Fingerprint(
    filters = listOf(
        fieldAccess(
            opcode = Opcode.SGET_OBJECT,
            definingClass = "Lcom/reddit/screen/configurationchange/ScreenOrientation;",
            name = "LANDSCAPE",
        ),
        // ChromeStateModification.
        opcode(Opcode.NEW_INSTANCE),
        // Modifier lambda, which is a class shared by many lambdas and selected by a number.
        opcode(Opcode.NEW_INSTANCE, location = MatchAfterImmediately()),
        anyInstruction(
            opcode(Opcode.CONST_4),
            opcode(Opcode.CONST_16),
            location = MatchAfterImmediately(),
        ),
        methodCall(
            name = "<init>",
            parameters = listOf("I"),
            returnType = "V",
            location = MatchAfterImmediately(),
        ),
        methodCall(
            definingClass = { ChromeStateModificationToStringFingerprint().declaredClass!!.descriptor },
            name = "<init>",
            parameters = listOf("Lkotlin/jvm/functions/Function1;"),
            returnType = "V",
            location = MatchAfterImmediately(),
        ),
        // Applies the modification.
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            parameters = listOf("L"),
            returnType = "V",
            location = MatchAfterImmediately(),
        ),
    ),
)

internal val chromeStateModificationConstructor = findMethodDirect {
    ToggleChromeFingerprint.instructionMatches[5].instruction.methodRef!!
}

internal val chromeApplyModificationMethod = findMethodDirect {
    ToggleChromeFingerprint.instructionMatches.last().instruction.methodRef!!
}

@StrictQuery
internal object FullBleedCurrentPageFingerprint : Fingerprint(
    definingClass = FULL_BLEED_VIEW_MODEL_CLASS,
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "L",
    parameters = listOf(),
    filters = listOf(
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = "this",
            type = { ToggleChromeFingerprint.instructionMatches.last().instruction.methodRef!!.declaredClass!!.descriptor },
        ),
    ),
)

internal val fullBleedChromeProducerField = findFieldDirect {
    FullBleedCurrentPageFingerprint.instructionMatches.first().instruction.fieldRef!!
}

@StrictQuery
internal object VideoPageToStringFingerprint : Fingerprint(
    name = "toString",
    returnType = "Ljava/lang/String;",
    parameters = listOf(),
    filters = listOf(
        string("Video(viewId="),
        string(", videoMetadata="),
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = "this",
            location = MatchAfterWithin(3),
        ),
        string(", chrome="),
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = "this",
            type = FULL_BLEED_CHROME_STATE_CLASS,
            location = MatchAfterWithin(3),
        ),
    ),
)

internal val videoPageMetadataField = findFieldDirect {
    VideoPageToStringFingerprint.instructionMatches[2].instruction.fieldRef!!
}

internal val videoPageChromeField = findFieldDirect {
    VideoPageToStringFingerprint.instructionMatches[4].instruction.fieldRef!!
}

/**
 * Before 2026.45.0 the chrome state has no NSFW flag. The video page holds the analytics model
 * of the post instead, whose flag is set from the post.
 */
@StrictQuery
internal object LegacyVideoPagePostToStringFingerprint : Fingerprint(
    definingClass = { VideoPageToStringFingerprint().declaredClass!!.descriptor },
    name = "toString",
    returnType = "Ljava/lang/String;",
    parameters = listOf(),
    filters = listOf(
        string(", postAnalyticsModelPost="),
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = "this",
            location = MatchAfterWithin(5),
        ),
    ),
)

internal val legacyVideoPagePostField = findFieldDirect {
    LegacyVideoPagePostToStringFingerprint.instructionMatches.last().instruction.fieldRef!!
}

@StrictQuery
internal object LegacyPostNsfwToStringFingerprint : Fingerprint(
    definingClass = { LegacyVideoPagePostToStringFingerprint.instructionMatches.last().instruction.fieldRef!!.type.descriptor },
    name = "toString",
    returnType = "Ljava/lang/String;",
    parameters = listOf(),
    filters = listOf(
        string(", nsfw="),
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = "this",
            type = "Ljava/lang/Boolean;",
            location = MatchAfterWithin(5),
        ),
    ),
)

internal val legacyPostNsfwField = findFieldDirect {
    LegacyPostNsfwToStringFingerprint.instructionMatches.last().instruction.fieldRef!!
}

@StrictQuery
internal object VideoMetadataToStringFingerprint : Fingerprint(
    definingClass = { VideoPageToStringFingerprint.instructionMatches[2].instruction.fieldRef!!.type.descriptor },
    name = "toString",
    returnType = "Ljava/lang/String;",
    parameters = listOf(),
    filters = listOf(
        string(", dimensions="),
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = "this",
            location = MatchAfterWithin(5),
        ),
    ),
)

internal val videoMetadataDimensionsField = findFieldDirect {
    VideoMetadataToStringFingerprint.instructionMatches.last().instruction.fieldRef!!
}

@StrictQuery
internal object VideoDimensionsToStringFingerprint : Fingerprint(
    definingClass = { VideoMetadataToStringFingerprint.instructionMatches.last().instruction.fieldRef!!.type.descriptor },
    name = "toString",
    returnType = "Ljava/lang/String;",
    parameters = listOf(),
    filters = listOf(
        string("VideoDimensions(width="),
        // Width.
        fieldAccess(
            opcode = Opcode.IGET,
            definingClass = "this",
            type = "I",
            location = MatchAfterWithin(5),
        ),
        // Height.
        fieldAccess(
            opcode = Opcode.IGET,
            definingClass = "this",
            type = "I",
            location = MatchAfterWithin(5),
        ),
    ),
)

internal val videoDimensionsWidthField = findFieldDirect {
    VideoDimensionsToStringFingerprint.instructionMatches[1].instruction.fieldRef!!
}

internal val videoDimensionsHeightField = findFieldDirect {
    VideoDimensionsToStringFingerprint.instructionMatches[2].instruction.fieldRef!!
}

@StrictQuery
internal object VideoMediaStateToStringFingerprint : Fingerprint(
    name = "toString",
    returnType = "Ljava/lang/String;",
    parameters = listOf(),
    filters = listOf(
        string("VideoMediaState(key="),
        string(", playerState="),
    ),
)

@StrictQuery
internal object VideoMediaStateConstructorFingerprint : Fingerprint(
    classFingerprint = VideoMediaStateToStringFingerprint,
    name = "<init>",
    returnType = "V",
    parameters = listOf("L", "J", "Z", "L"),
)

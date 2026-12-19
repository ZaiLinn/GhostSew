/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/2616
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 *
 * Runtime port of the Morphe patcher fingerprints of the same names
 * (morphe-patches/patches/src/main/kotlin/app/morphe/patches/youtube/layout/player/fullscreen/Fingerprints.kt).
 * The PlayerViewConstructorFingerprint is not ported: the patcher patch adds an interface to
 * the host PlayerView class so the extension can read its video view field, which a runtime
 * hook cannot do. The extension falls back to the video aspect ratio recorded from the
 * adaptive formats instead.
 */

package io.github.nexalloy.morphe.youtube.layout.player.fullscreen

import io.github.nexalloy.RequireAppVersion
import io.github.nexalloy.morphe.AccessFlags
import io.github.nexalloy.morphe.Fingerprint
import io.github.nexalloy.morphe.InstructionLocation.MatchAfterImmediately
import io.github.nexalloy.morphe.InstructionLocation.MatchAfterWithin
import io.github.nexalloy.morphe.Opcode
import io.github.nexalloy.morphe.StrictQuery
import io.github.nexalloy.morphe.checkCast
import io.github.nexalloy.morphe.fieldAccess
import io.github.nexalloy.morphe.findMethodDirect
import io.github.nexalloy.morphe.findMethodListDirect
import io.github.nexalloy.morphe.literal
import io.github.nexalloy.morphe.methodCall
import io.github.nexalloy.morphe.opcode
import io.github.nexalloy.morphe.string

@StrictQuery
internal object YouTubePlayerOverlaysLayoutConstructorFingerprint : Fingerprint(
    definingClass = "Lcom/google/android/apps/youtube/app/common/player/overlay/YouTubePlayerOverlaysLayout;",
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.CONSTRUCTOR),
    returnType = "V",
    parameters = listOf("Landroid/content/Context;", "Landroid/util/AttributeSet;"),
    filters = listOf(
        opcode(Opcode.RETURN_VOID)
    )
)

@StrictQuery
internal object YouTubePlayerViewOnLayoutFingerprint : Fingerprint(
    definingClass = "Lcom/google/android/apps/youtube/app/player/YouTubePlayerViewNotForReflection;",
    name = "onLayout",
    accessFlags = listOf(AccessFlags.PROTECTED, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf("Z", "I", "I", "I", "I"),
    filters = listOf(
        opcode(Opcode.RETURN_VOID)
    )
)

/**
 * The constructors of the YouTubePlayerOverlaysLayout, which hold the player overlays.
 */
internal val youTubePlayerOverlaysLayoutConstructors = findMethodListDirect {
    YouTubePlayerOverlaysLayoutConstructorFingerprint.matchAll().map { it.method }
}

private const val NEXT_GEN_WATCH_LAYOUT_CLASS =
    "Lcom/google/android/apps/youtube/app/watch/nextgenwatch/ui/NextGenWatchLayout;"

/**
 * The method of the fullscreen controller that [AdPlayerFullscreenFingerprint] calls to exit
 * fullscreen.
 */
internal val exitFullscreenMethod = findMethodDirect {
    AdPlayerFullscreenFingerprint.instructionMatches.last().instruction.methodRef!!
}

/**
 * The controller method that [EnterFullscreenClickFingerprint] calls to enter fullscreen.
 */
internal val enterFullscreenMethod = findMethodDirect {
    EnterFullscreenClickFingerprint.instructionMatches[1].instruction.methodRef!!
}

internal object AdPlayerFullscreenFingerprint : Fingerprint(
    strings = listOf("Ad player fullscreen state entity is null in onSuccess on exit"),
    filters = listOf(
        methodCall(
            name = "getFullscreenForced", // Oddly only this method is not obfuscated.
            returnType = "Ljava/lang/Boolean;",
            parameters = listOf(),
        ),
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            parameters = listOf(),
            returnType = "V",
            location = MatchAfterWithin(10),
        ),
    ),
)

/**
 * Click handler that calls a method of the fullscreen controller of [AdPlayerFullscreenFingerprint]
 * to enter fullscreen, and its method to exit fullscreen.
 */
internal object EnterFullscreenClickFingerprint : Fingerprint(
    name = "onClick",
    returnType = "V",
    parameters = listOf("Landroid/view/View;"),
    filters = listOf(
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            type = { exitFullscreenMethod().declaredClass!!.descriptor },
        ),
        methodCall(
            definingClass = { exitFullscreenMethod().declaredClass!!.descriptor },
            returnType = "V",
            parameters = listOf(),
            location = MatchAfterWithin(3),
        ),
        methodCall(
            reference = { exitFullscreenMethod() },
            location = MatchAfterWithin(10),
        ),
    ),
)

/**
 * Constructor of the watch layout, which casts to the fullscreen controller of
 * [AdPlayerFullscreenFingerprint].
 */
internal object NextGenWatchLayoutConstructorFingerprint : Fingerprint(
    definingClass = NEXT_GEN_WATCH_LAYOUT_CLASS,
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.CONSTRUCTOR),
    filters = listOf(
        checkCast({ exitFullscreenMethod().declaredClass!!.descriptor }),
    ),
)

internal val playerDragGestureTypeMethod = findMethodDirect {
    PlayerDragGestureTypeFingerprint.run()
}

internal object PlayerDragGestureTypeFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PRIVATE, AccessFlags.STATIC),
    returnType = "Ljava/lang/String;",
    parameters = listOf("I"),
    strings = listOf(
        "FULLSCREEN_DRAGGED_DOWN",
        "MAXIMIZED_PULLED_UP",
    ),
)

@StrictQuery
internal object PlayerDragGestureInitFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "I",
    parameters = listOf("I", "I", "I", "I"),
    filters = listOf(
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            type = NEXT_GEN_WATCH_LAYOUT_CLASS,
        ),
    ),
)

/**
 * YouTube player pinch-to-zoom listener.
 *
 * Unique among other ScaleGestureDetector listeners (photo picker, creation, etc.):
 * it implements only OnScaleGestureListener and has both ScaleGestureDetector and
 * GestureDetector fields.
 */
internal object VideoZoomScaleBeginFingerprint : Fingerprint(
    interfaces = listOf("Landroid/view/ScaleGestureDetector\$OnScaleGestureListener;"),
    name = "onScaleBegin",
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "Z",
    parameters = listOf("Landroid/view/ScaleGestureDetector;"),
    custom = {
        declaredClass {
            interfaces {
                count = 1
                add("android.view.ScaleGestureDetector\$OnScaleGestureListener")
            }
            fields {
                add { type("android.view.ScaleGestureDetector") }
                add { type("android.view.GestureDetector") }
            }
        }
    },
)

/**
 * Touch events of the player, in the class of [VideoZoomScaleBeginFingerprint].
 */
internal object VideoZoomTouchFingerprint : Fingerprint(
    classFingerprint = VideoZoomScaleBeginFingerprint,
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "Z",
    parameters = listOf("Landroid/view/View;", "Landroid/view/MotionEvent;"),
)

/**
 * Pinch scale update in the class of [VideoZoomScaleBeginFingerprint].
 */
internal object VideoZoomScaleFingerprint : Fingerprint(
    classFingerprint = VideoZoomScaleBeginFingerprint,
    name = "onScale",
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "Z",
    parameters = listOf("Landroid/view/ScaleGestureDetector;"),
)

/**
 * Pinch scale end in the class of [VideoZoomScaleBeginFingerprint].
 */
internal object VideoZoomScaleEndFingerprint : Fingerprint(
    classFingerprint = VideoZoomScaleBeginFingerprint,
    name = "onScaleEnd",
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf("Landroid/view/ScaleGestureDetector;"),
)

/**
 * Shorts pinch-to-zoom flag, 21.28+.
 */
internal object ShortsPinchToZoomFeatureFlagFingerprint : Fingerprint(
    returnType = "Z",
    parameters = listOf(),
    filters = listOf(
        literal(45797801L),
    ),
)

/**
 * Shorts pinch-to-zoom flag, 20.51 - 21.29.
 */
@RequireAppVersion(minVersion = "20.51.0", maxVersion = "21.29.99")
internal object ShortsPinchToZoomLegacyFeatureFlagFingerprint : Fingerprint(
    returnType = "Z",
    parameters = listOf(),
    filters = listOf(
        literal(45729199L),
    ),
)

@StrictQuery
internal object FullscreenGestureZoomFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf(),
    filters = listOf(
        opcode(Opcode.IF_NEZ),
        opcode(Opcode.IF_EQZ, location = MatchAfterWithin(3)),
        opcode(Opcode.MOVE, location = MatchAfterImmediately()),
        opcode(Opcode.GOTO, location = MatchAfterImmediately()),
        opcode(Opcode.MOVE, location = MatchAfterImmediately()),
        opcode(Opcode.IPUT_BOOLEAN, location = MatchAfterImmediately()),
        opcode(Opcode.IGET_OBJECT, location = MatchAfterImmediately()),
        opcode(Opcode.IGET_OBJECT, location = MatchAfterImmediately()),
        methodCall(opcode = Opcode.INVOKE_VIRTUAL, returnType = "Z", location = MatchAfterImmediately()),
        opcode(Opcode.MOVE_RESULT, location = MatchAfterImmediately()),
        methodCall(opcode = Opcode.INVOKE_VIRTUAL, returnType = "Z", location = MatchAfterWithin(12)),
        // Visual element id of the logging at the end of the method.
        literal(267894L),
    ),
)

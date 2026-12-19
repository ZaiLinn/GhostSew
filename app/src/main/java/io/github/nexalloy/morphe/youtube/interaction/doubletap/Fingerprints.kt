package io.github.nexalloy.morphe.youtube.interaction.doubletap

import io.github.nexalloy.morphe.AccessFlags
import io.github.nexalloy.morphe.Fingerprint

/**
 * The two-finger / one-finger double tap info constructor. The last parameter is the
 * [j$.time.Duration] amount that the seek handler applies to the left or right side.
 *
 * Shared with the chapter skip patch, which only rewrites the chapter-seek flag at the
 * third argument; the two hooks do not interfere.
 */
internal object DoubleTapInfoCtorFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.CONSTRUCTOR),
    parameters = listOf(
        "Landroid/view/MotionEvent;",
        "I",
        "Z",
        "Lj$/time/Duration;"
    )
)

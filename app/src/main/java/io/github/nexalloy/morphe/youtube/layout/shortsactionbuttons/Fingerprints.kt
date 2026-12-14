/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5546
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package io.github.nexalloy.morphe.youtube.layout.shortsactionbuttons

import io.github.nexalloy.morphe.AccessFlags
import io.github.nexalloy.morphe.Fingerprint
import io.github.nexalloy.morphe.InstructionLocation.MatchAfterWithin
import io.github.nexalloy.morphe.Opcode
import io.github.nexalloy.morphe.fieldAccess
import io.github.nexalloy.morphe.findFieldDirect
import io.github.nexalloy.morphe.methodCall
import io.github.nexalloy.morphe.string

/**
 * The class of the Shorts watch fragment.
 */
internal object ReelWatchFragmentClassFingerprint : Fingerprint(
    name = "<clinit>",
    filters = listOf(
        string("\$ReelSequenceControllerStateKey")
    )
)

/**
 * Called when the view of the Shorts fragment is created.
 */
internal object ShortsFragmentViewCreatedFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf("Landroid/view/View;", "Landroid/os/Bundle;"),
    filters = listOf(
        string("r_pfvc")
    )
)

/** Each watch fragment returns the root containing its own player overlay. */
internal object ReelWatchFragmentCreateViewFingerprint : Fingerprint(
    classFingerprint = ReelWatchFragmentClassFingerprint,
    returnType = "Landroid/view/View;",
    parameters = listOf("Landroid/view/LayoutInflater;", "Landroid/view/ViewGroup;", "Landroid/os/Bundle;")
)

/**
 * The controller of the clear screen of the Shorts player,
 * which sets the clear screen state of the Litho components.
 */
internal object ClearScreenControllerFingerprint : Fingerprint(
    returnType = "V",
    filters = listOf(
        string("shorts_clear_mode_global_key")
    )
)

/**
 * The enum of the clear screen states. The field match is the state of the clear screen turned on.
 */
internal object ClearScreenStateEnumFingerprint : Fingerprint(
    name = "<clinit>",
    filters = listOf(
        string("REEL_CONTENT_CLEAR_MODE_STATE_ACTIVE"),
        fieldAccess(opcode = Opcode.SPUT_OBJECT, location = MatchAfterWithin(5))
    )
)

/**
 * Sets the clear screen state of the Shorts watch fragment.
 * The command of the clear screen item of the Shorts player menu calls it.
 */
internal object SetClearScreenStateFingerprint : Fingerprint(
    classFingerprint = ReelWatchFragmentClassFingerprint,
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = { listOf(ClearScreenStateEnumFingerprint().declaredClass!!.descriptor) },
    filters = listOf(
        fieldAccess(
            type = { ClearScreenControllerFingerprint().declaredClass!!.descriptor },
            opcode = Opcode.IGET_OBJECT
        ),
        methodCall(
            definingClass = { ClearScreenControllerFingerprint().declaredClass!!.descriptor },
            returnType = "V"
        )
    )
)

internal val clearScreenActiveStateField = findFieldDirect {
    ClearScreenStateEnumFingerprint.instructionMatches.last().instruction.fieldRef!!
}

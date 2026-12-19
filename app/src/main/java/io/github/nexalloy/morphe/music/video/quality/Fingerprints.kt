/*
 * Adapted from Morphe, https://github.com/MorpheApp/morphe-patches/pull/4757
 * See the included NOTICE file for GPLv3 Section 7 terms.
 */
package io.github.nexalloy.morphe.music.video.quality

import io.github.nexalloy.AllowAbstract
import io.github.nexalloy.morphe.AccessFlags
import io.github.nexalloy.morphe.Fingerprint
import io.github.nexalloy.morphe.InstructionLocation.MatchAfterImmediately
import io.github.nexalloy.morphe.InstructionLocation.MatchFirst
import io.github.nexalloy.morphe.Opcode
import io.github.nexalloy.morphe.fieldAccess
import io.github.nexalloy.morphe.findFieldDirect
import io.github.nexalloy.morphe.findFieldFromToString
import io.github.nexalloy.morphe.findMethodDirect
import io.github.nexalloy.morphe.findMethodListDirect
import io.github.nexalloy.morphe.methodCall
import io.github.nexalloy.morphe.string
import java.lang.reflect.Modifier

private const val FIXED_RESOLUTION_STRING = ", initialPlaybackVideoQualityFixedResolution="

/**
 * Matches the VideoQuality model constructor `(int, ..., String, boolean, ...)`.
 */
internal object MusicVideoQualityFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.CONSTRUCTOR),
    parameters = listOf(
        "I",
        "L",
        "Ljava/lang/String;",
        "Z",
        "L",
    ),
)

internal object MusicPlaybackStartParametersToStringFingerprint : Fingerprint(
    name = "toString",
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "Ljava/lang/String;",
    parameters = listOf(),
    filters = listOf(
        string(FIXED_RESOLUTION_STRING),
    ),
)

internal val musicInitialResolutionField = findFieldDirect {
    MusicPlaybackStartParametersToStringFingerprint().findFieldFromToString(FIXED_RESOLUTION_STRING)
}

internal object MusicPlaybackStartParametersInitFingerprint : Fingerprint(
    classFingerprint = MusicPlaybackStartParametersToStringFingerprint,
    name = "<init>",
    filters = listOf(
        fieldAccess(
            opcode = Opcode.IPUT_OBJECT,
            reference = { musicInitialResolutionField() },
        ),
    ),
)

/**
 * Sets the qualities of the quality menu and the index of the quality playing.
 * Called when the format of the video stream changes, with the 'Auto' quality first.
 */
internal object VideoQualityMenuSetQualitiesFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = { listOf("[${MusicVideoQualityFingerprint().declaredClass!!.descriptor}", "I", "Z") },
    filters = listOf(
        fieldAccess(
            opcode = Opcode.IPUT_OBJECT,
            definingClass = "this",
            type = { "[${MusicVideoQualityFingerprint().declaredClass!!.descriptor}" },
            location = MatchFirst(),
        ),
        fieldAccess(
            opcode = Opcode.IPUT,
            definingClass = "this",
            type = "I",
            location = MatchAfterImmediately(),
        ),
        fieldAccess(
            opcode = Opcode.IPUT_BOOLEAN,
            definingClass = "this",
            type = "Z",
            location = MatchAfterImmediately(),
        ),
    ),
)

/**
 * The item click listener of the quality menu,
 * which sets the resolution of the selected quality with the listener of the menu.
 */
internal object VideoQualityItemOnClickFingerprint : Fingerprint(
    name = "onItemClick",
    returnType = "V",
    parameters = listOf(
        "Landroid/widget/AdapterView;",
        "Landroid/view/View;",
        "I",
        "J",
    ),
    filters = listOf(
        fieldAccess(
            opcode = Opcode.IGET,
            definingClass = { MusicVideoQualityFingerprint().declaredClass!!.descriptor },
            type = "I",
        ),
        methodCall(
            opcode = Opcode.INVOKE_INTERFACE,
            parameters = listOf("I"),
            returnType = "V",
            location = MatchAfterImmediately(),
        ),
    ),
)

internal val videoQualityResolutionField = findFieldDirect {
    VideoQualityItemOnClickFingerprint.instructionMatches[0].instruction.fieldRef!!
}

@get:AllowAbstract
internal val videoQualitySetMethod = findMethodDirect {
    VideoQualityItemOnClickFingerprint.instructionMatches[1].instruction.methodRef!!
}

internal val videoQualityMenuListenerField = findFieldDirect {
    val listenerType = videoQualitySetMethod().declaredClass!!.descriptor
    VideoQualityMenuSetQualitiesFingerprint().declaredClass!!.fields.single { field ->
        field.type.descriptor == listenerType
    }
}

// The click invokes an interface. Keep it for reflection, but hook its concrete dispatch targets.
internal val videoQualitySetImplementations = findMethodListDirect {
    val setter = videoQualitySetMethod()
    val listener = setter.declaredClass!!
    findClass { matcher { addInterface(listener.name) } }
        .filter { cls -> cls.interfaces.any { it.descriptor == listener.descriptor } }
        .flatMap { it.methods }
        .filter { method ->
            method.name == setter.name && method.returnType?.descriptor == "V" &&
                method.paramTypes.map { it.descriptor } == listOf("I") &&
                !Modifier.isAbstract(method.modifiers) && !Modifier.isStatic(method.modifiers)
        }
        .also { check(it.isNotEmpty()) { "No concrete video quality listener" } }
}

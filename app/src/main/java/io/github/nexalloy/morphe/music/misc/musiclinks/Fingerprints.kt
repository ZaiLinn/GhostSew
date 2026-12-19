/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5978
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package io.github.nexalloy.morphe.music.misc.musiclinks

import io.github.nexalloy.morphe.Fingerprint
import io.github.nexalloy.morphe.Opcode
import io.github.nexalloy.morphe.fieldAccess
import io.github.nexalloy.morphe.findFieldDirect
import io.github.nexalloy.morphe.findMethodDirect
import io.github.nexalloy.morphe.music.misc.album.WatchEndpointCommandBuilderFingerprint
import java.lang.reflect.Modifier

/**
 * Resolves the queue add endpoint, which the long press 'Add to queue' menu item sends.
 */
internal object QueueAddEndpointCommandFingerprint : Fingerprint(
    returnType = "V",
    parameters = listOf("L", "Ljava/util/Map;"),
    filters = listOf(
        // Extension field of the queue add endpoint inside the command.
        fieldAccess(opcode = Opcode.SGET_OBJECT)
    ),
    strings = listOf("Move performed instead of add while casting.")
)

internal val queueAddEndpointExtensionField = findFieldDirect {
    QueueAddEndpointCommandFingerprint.instructionMatches.first().instruction.fieldRef!!
}

internal val queueAddEndpointDefaultInstanceField = findFieldDirect {
    val extField = queueAddEndpointExtensionField()
    val endpointClass = extField.declaredClass
    endpointClass.fields.single {
        Modifier.isStatic(it.modifiers) && it.type.descriptor == endpointClass.descriptor
    }
}

internal val commandCreateBuilderMethod = findMethodDirect {
    WatchEndpointCommandBuilderFingerprint.instructionMatches[1].instruction.methodRef!!
}

internal val commandSetExtensionMethod = findMethodDirect {
    WatchEndpointCommandBuilderFingerprint.instructionMatches[9].instruction.methodRef!!
}

/*
 * Adapted from Morphe, https://github.com/MorpheApp/morphe-patches/pull/3446
 * See the included NOTICE file for GPLv3 Section 7 terms.
 */
package io.github.nexalloy.morphe.music.interaction.playlisttracktap

import io.github.nexalloy.morphe.Fingerprint
import io.github.nexalloy.morphe.findFieldDirect
import io.github.nexalloy.morphe.music.misc.album.WatchEndpointCommandBuilderFingerprint
import io.github.nexalloy.morphe.music.misc.musiclinks.commandSetExtensionMethod

internal val watchEndpointDefaultInstanceField = findFieldDirect {
    WatchEndpointCommandBuilderFingerprint.instructionMatches[0].instruction.fieldRef!!
}

internal val watchEndpointPlaylistIdField = findFieldDirect {
    WatchEndpointCommandBuilderFingerprint.instructionMatches[3].instruction.fieldRef!!
}

internal val watchEndpointPresenceBitsField = findFieldDirect {
    WatchEndpointCommandBuilderFingerprint.instructionMatches[5].instruction.fieldRef!!
}

internal val watchEndpointPlaylistIndexField = findFieldDirect {
    WatchEndpointCommandBuilderFingerprint.instructionMatches[6].instruction.fieldRef!!
}

internal val watchEndpointExtensionField = findFieldDirect {
    WatchEndpointCommandBuilderFingerprint.instructionMatches[8].instruction.fieldRef!!
}

/**
 * Gets an extension of the command builder, such as the watch endpoint.
 */
internal object CommandBuilderGetExtensionFingerprint : Fingerprint(
    definingClass = { commandSetExtensionMethod().declaredClass!!.descriptor },
    returnType = { "Ljava/lang/Object;" },
    parameters = { listOf(commandSetExtensionMethod().paramTypes.first().descriptor) },
)

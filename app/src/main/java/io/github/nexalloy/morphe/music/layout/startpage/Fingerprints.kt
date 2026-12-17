package io.github.nexalloy.morphe.music.layout.startpage

import io.github.nexalloy.morphe.Fingerprint
import io.github.nexalloy.morphe.string

/**
 * Returns the browse id the app opens on a cold start.
 *
 * YT Music 9.46.51: jqq.g() — returns the browse id of the account settings or
 * "FEmusic_home", or "FEmusic_library_sideloaded_tracks" when the account has no home feed.
 */
internal object ColdStartUpFingerprint : Fingerprint(
    returnType = "Ljava/lang/String;",
    parameters = listOf(),
    filters = listOf(
        string("FEmusic_library_sideloaded_tracks"),
        string("FEmusic_home")
    )
)

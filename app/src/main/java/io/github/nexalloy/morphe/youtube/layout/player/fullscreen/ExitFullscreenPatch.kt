/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * Original hard forked code:
 * https://github.com/ReVanced/revanced-patches/commit/724e6d61b2ecd868c1a9a37d465a688e83a74799
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 *
 * Runtime port of the Morphe patcher patch of the same name
 * (morphe-patches/patches/src/main/kotlin/app/morphe/patches/youtube/layout/player/fullscreen/ExitFullscreenPatch.kt).
 */

package io.github.nexalloy.morphe.youtube.layout.player.fullscreen

import app.morphe.extension.youtube.patches.ExitFullscreenPatch
import io.github.nexalloy.morphe.shared.misc.settings.preference.ListPreference
import io.github.nexalloy.morphe.youtube.misc.playertype.PlayerTypeHook
import io.github.nexalloy.morphe.youtube.misc.settings.PreferenceScreen
import io.github.nexalloy.morphe.youtube.video.information.VideoInformationPatch
import io.github.nexalloy.morphe.youtube.video.information.playerStatusHook
import io.github.nexalloy.patch

val exitFullscreenPatch = patch(
    name = "Exit fullscreen mode",
    description = "Adds options to automatically exit fullscreen mode when a video reaches the end.",
) {
    dependsOn(openVideosFullscreenHookPatch, VideoInformationPatch, PlayerTypeHook)

    PreferenceScreen.PLAYER.addPreferences(
        ListPreference("morphe_exit_fullscreen"),
    )

    // Extension callback on the ENDED status; it routes through the bound fullscreen interface.
    playerStatusHook { ExitFullscreenPatch.endOfVideoReached(it) }
}

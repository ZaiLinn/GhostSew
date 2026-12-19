package io.github.nexalloy.morphe.youtube.interaction.loop

import app.morphe.extension.youtube.patches.LoopVideoPatch as ExtensionLoopVideoPatch
import io.github.nexalloy.morphe.setExtensionIsPatchIncluded
import io.github.nexalloy.morphe.shared.misc.settings.preference.SwitchPreference
import io.github.nexalloy.morphe.youtube.misc.settings.PreferenceScreen
import io.github.nexalloy.morphe.youtube.video.information.VideoInformationPatch
import io.github.nexalloy.morphe.youtube.video.information.playerStatusOverrideHook
import io.github.nexalloy.morphe.youtube.video.information.videoTimeHook
import io.github.nexalloy.patch

/**
 * Loops the current video (optionally a range) and persists the loop state.
 *
 * Ported from `app.morphe.patches.youtube.interaction.loop.LoopVideoPatch`. The upstream patch
 * rewrites the sleep-timer controller interface onto the host sleep timer class; that integration
 * is deferred with the sleep-timer button (see [Fingerprints.kt]). The core loop is driven by the
 * existing video-time and player-status override hooks:
 *
 * - [videoTimeHook] feeds the current video time to the extension so a configured range loops.
 * - [playerStatusOverrideHook] seeks back to the start when playback reaches ENDED.
 */
val LoopVideoPatch = patch(
    name = "Loop video",
    description = "Adds an option to loop videos and display loop video button in the video player.",
) {
    dependsOn(
        VideoInformationPatch,
        LoopVideoButtonPatch,
    )

    setExtensionIsPatchIncluded(ExtensionLoopVideoPatch::class.java)

    PreferenceScreen.PLAYER.addPreferences(
        SwitchPreference("morphe_loop_video"),
        SwitchPreference("morphe_do_not_remember_loop_video", summary = true),
    )

    videoTimeHook(ExtensionLoopVideoPatch::videoTimeChanged)
    playerStatusOverrideHook(ExtensionLoopVideoPatch::shouldLoopVideo)
}

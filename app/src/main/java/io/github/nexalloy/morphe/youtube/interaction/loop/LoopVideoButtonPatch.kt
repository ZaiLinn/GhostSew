package io.github.nexalloy.morphe.youtube.interaction.loop

import app.morphe.extension.youtube.videoplayer.LoopVideoButton
import io.github.nexalloy.R
import io.github.nexalloy.morphe.shared.misc.settings.preference.SwitchPreference
import io.github.nexalloy.morphe.youtube.layout.buttons.overlay.PlayerOverlayButtonsSettings
import io.github.nexalloy.morphe.youtube.layout.buttons.overlay.addPlayerOverlayPreferences
import io.github.nexalloy.morphe.youtube.layout.player.buttons.playerOverlayButtonsHook
import io.github.nexalloy.morphe.youtube.misc.playercontrols.ControlInitializer
import io.github.nexalloy.morphe.youtube.misc.playercontrols.LegacyPlayerControls
import io.github.nexalloy.morphe.youtube.misc.playercontrols.addTopControl
import io.github.nexalloy.morphe.youtube.misc.playercontrols.initializeTopControl
import io.github.nexalloy.morphe.youtube.shared.hookVideoStarted
import io.github.nexalloy.morphe.youtube.shared.startVideoInformerPatch
import io.github.nexalloy.morphe.youtube.video.information.VideoInformationPatch
import io.github.nexalloy.patch

/**
 * Shows the loop-video button in the player top controls.
 *
 * Ported from `app.morphe.patches.youtube.interaction.loop.LoopVideoButtonPatch`. The upstream
 * patch copies the player button icons into the patched APK; here the module packages the
 * vendored icon drawables and inflates its own top-control layout (see [addTopControl]).
 */
val LoopVideoButtonPatch = patch(
    name = "Loop video button",
    description = "Adds an option to display loop video button in the video player.",
) {
    dependsOn(
        LegacyPlayerControls,
        PlayerOverlayButtonsSettings,
        playerOverlayButtonsHook,
        startVideoInformerPatch,
        VideoInformationPatch,
    )

    addPlayerOverlayPreferences(
        SwitchPreference("morphe_loop_video_button")
    )

    addTopControl(
        R.layout.morphe_loop_video_button,
        R.id.morphe_loop_video_button,
        R.id.morphe_loop_video_button,
    )

    initializeTopControl(
        ControlInitializer(
            R.id.morphe_loop_video_button,
            LoopVideoButton::initializeLegacyButton,
        )
    )

    // Mute-style reset: the loop button state is refreshed when a new video starts.
    hookVideoStarted(LoopVideoButton::resetLoopButton)
}

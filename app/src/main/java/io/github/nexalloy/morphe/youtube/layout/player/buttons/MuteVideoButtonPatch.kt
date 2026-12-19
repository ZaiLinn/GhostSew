package io.github.nexalloy.morphe.youtube.layout.player.buttons

import app.morphe.extension.youtube.videoplayer.MuteVideoButton
import io.github.nexalloy.R
import io.github.nexalloy.morphe.shared.misc.settings.preference.SwitchPreference
import io.github.nexalloy.morphe.youtube.layout.buttons.overlay.PlayerOverlayButtonsSettings
import io.github.nexalloy.morphe.youtube.layout.buttons.overlay.addPlayerOverlayPreferences
import io.github.nexalloy.morphe.youtube.misc.playercontrols.ControlInitializer
import io.github.nexalloy.morphe.youtube.misc.playercontrols.LegacyPlayerControls
import io.github.nexalloy.morphe.youtube.misc.playercontrols.addLegacyBottomControl
import io.github.nexalloy.morphe.youtube.misc.playercontrols.initializeLegacyBottomControl
import io.github.nexalloy.morphe.youtube.shared.hookVideoStarted
import io.github.nexalloy.morphe.youtube.shared.startVideoInformerPatch
import io.github.nexalloy.morphe.youtube.video.information.VideoInformationPatch
import io.github.nexalloy.patch

/**
 * Shows the mute-audio button in the player controls.
 *
 * Ported from `app.morphe.patches.youtube.layout.player.buttons.MuteVideoButtonPatch`. The overlay
 * button is added through the bottom controls hook; the legacy old-player button is registered
 * alongside the other legacy bottom controls. Mute is per video, so the button state is reset
 * when a new video starts.
 */
val MuteVideoButtonPatch = patch(
    name = "Mute button",
    description = "Adds an option to show a player button that mutes the video audio.",
) {
    dependsOn(
        LegacyPlayerControls,
        PlayerOverlayButtonsSettings,
        playerOverlayButtonsHook,
        startVideoInformerPatch,
        VideoInformationPatch,
    )

    addPlayerOverlayPreferences(
        SwitchPreference("morphe_mute_video_button")
    )

    addPlayerBottomButton(MuteVideoButton::initializeButton)

    addLegacyBottomControl(R.layout.morphe_mute_video_button)
    initializeLegacyBottomControl(
        ControlInitializer(
            R.id.morphe_mute_video_button,
            MuteVideoButton::initializeLegacyButton,
        )
    )

    hookVideoStarted(MuteVideoButton::resetMuteButton)
}

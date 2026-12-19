package io.github.nexalloy.morphe.music.interaction.casting

import android.media.AudioManager
import android.media.AudioTrack
import android.view.View
import app.morphe.extension.music.patches.casting.CastingPatch
import io.github.nexalloy.morphe.music.interaction.audioducking.AudioFocusChangeFingerprint
import io.github.nexalloy.morphe.music.misc.mediasession.addSetMetadataWithSessionHook
import io.github.nexalloy.morphe.music.misc.mediasession.addSetPlaybackStateHook
import io.github.nexalloy.morphe.music.misc.mediasession.mediaSessionHookPatch
import io.github.nexalloy.morphe.music.misc.settings.PreferenceScreen
import io.github.nexalloy.morphe.shared.misc.settings.preference.SwitchPreference
import io.github.nexalloy.patch

/**
 * Runtime port of the music casting patch. The MDX Cast button click and the audio focus change
 * are intercepted at the method boundary and forwarded to the extension adapter, which keeps
 * the unmodified host behavior until the Sonos / UPnP speaker stack is vendored in.
 *
 * The upstream bytecode patch replaces inner `AudioTrack.write` / `AudioTrack.setVolume` call
 * instructions in the app's audio sink; those local registers are not reachable from a method
 * boundary hook, so the phone-volume routing and speaker audio copy are deferred with the
 * speaker stack itself.
 */
val castingPatch = patch(
    name = "Casting",
    description = "Adds an option to cast without ads to Cast devices, and to stream the audio to Sonos " +
            "and other UPnP speakers on the same Wi-Fi network, from the Cast button.",
) {
    dependsOn(mediaSessionHookPatch)

    PreferenceScreen.PLAYER.addPreferences(
        SwitchPreference(
            key = "morphe_music_casting",
            titleKey = "morphe_music_sonos_cast_title",
            summaryKey = "morphe_music_sonos_cast_summary",
        )
    )

    // Show the speaker sheet instead of the Cast dialog. The adapter falls back to the host
    // dialog until the speaker stack is wired up.
    MdxMediaRouteButtonPerformClickFingerprint.hookMethod {
        before {
            val castButton = it.thisObject as? View
            if (CastingPatch.onCastButtonClick(castButton)) {
                it.result = true
            }
        }
    }

    // Keep playing on the speaker when another app plays on the phone. The adapter returns
    // false (let the app handle the focus change) until the speaker stack is wired up.
    AudioFocusChangeFingerprint.hookMethod {
        before {
            val listener = it.thisObject as? AudioManager.OnAudioFocusChangeListener
            val focusChange = it.args.firstOrNull() as? Int ?: 0
            if (listener != null && CastingPatch.deferAudioFocusChange(listener, focusChange)) {
                it.result = null
            }
        }
    }

    addSetMetadataWithSessionHook(CastingPatch::onSetMetadata)
    addSetPlaybackStateHook(CastingPatch::onSetPlaybackState)
}

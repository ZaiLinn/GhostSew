package io.github.nexalloy.morphe.youtube.video.drc

import app.morphe.extension.shared.patches.DisableDRCAudioPatch
import io.github.nexalloy.morphe.shared.misc.settings.preference.SwitchPreference
import io.github.nexalloy.morphe.youtube.misc.playservice.VersionCheck
import io.github.nexalloy.morphe.youtube.misc.playservice.is_21_19_or_greater
import io.github.nexalloy.morphe.youtube.misc.settings.PreferenceScreen
import io.github.nexalloy.patch

// Both 21.45.82 and 21.49.128 return unnormalized volume when track metadata is absent.
// The second argument is configuration and the third is the player's input volume.
internal fun bypassYouTubeNormalization(args: Array<Any?>) {
    args[0] = null
}

val DisableDRCAudio = patch(
    name = "Disable DRC audio",
    description = "Adds options to disable DRC (Dynamic Range Compression) audio and loudness normalization."
) {
    dependsOn(VersionCheck)

    PreferenceScreen.VIDEO.addPreferences(
        SwitchPreference("morphe_disable_drc_audio_stream", summary = true),
    )

    // Audio formats can have a DRC version, which the player plays if DRC audio is enabled.
    // Media requests also include the preference. Both get it from the same method,
    // which all the places that create the request preferences call.
    // Upstream injects an early return of false at the start of the method.
    ::isDrcAudioEnabledMethod.hookMethod {
        before {
            if (DisableDRCAudioPatch.disableDrcAudio()) {
                it.result = false
            }
        }
    }

    if (is_21_19_or_greater) {
        ::volumeNormalizationConfigMethod.hookMethod {
            before {
                if (DisableDRCAudioPatch.disableLoudnessNormalization()) {
                    bypassYouTubeNormalization(it.args)
                }
            }
        }
        PreferenceScreen.VIDEO.addPreferences(
            SwitchPreference("morphe_disable_loudness_normalization", summary = true)
        )
    }
}

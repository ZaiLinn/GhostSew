/*
 * Adapted from Morphe, https://github.com/MorpheApp/morphe-patches/pull/3295
 * See the included NOTICE file for GPLv3 Section 7 terms.
 */
package io.github.nexalloy.morphe.music.video.speed

import app.morphe.extension.music.patches.PlaybackSpeedPatch
import app.morphe.extension.shared.Logger
import app.morphe.extension.shared.patches.ExoPlayerInterface
import app.morphe.extension.shared.settings.preference.SeekBarPreference
import io.github.nexalloy.createProxy
import io.github.nexalloy.hookMethod
import io.github.nexalloy.morphe.music.misc.settings.PreferenceScreen
import io.github.nexalloy.morphe.music.video.information.musicVideoInformationPatch
import io.github.nexalloy.morphe.music.video.information.musicVideoTimeHook
import io.github.nexalloy.morphe.shared.misc.settings.preference.NonInteractivePreference
import io.github.nexalloy.morphe.shared.misc.settings.preference.SwitchPreference
import io.github.nexalloy.morphe.shared.misc.videoinformation.PlaybackParametersSetterFingerprint
import io.github.nexalloy.new
import io.github.nexalloy.patch

/**
 * Runtime port of YouTube Music "Playback speed".
 *
 * Hooks Media3 ExoPlayer construction and playback parameter updates so speed and pitch
 * settings from the extension apply across tracks and crossfading players.
 */
val playbackSpeedPatch = patch(
    name = "Playback speed",
    description = "Adds options to change the playback speed and pitch of tracks.",
) {
    dependsOn(musicVideoInformationPatch)

    PreferenceScreen.PLAYER.addPreferences(
        NonInteractivePreference(
            key = "morphe_music_playback_speed",
            tag = SeekBarPreference::class.java,
            selectable = true,
        ),
        SwitchPreference("morphe_music_playback_speed_change_pitch"),
    )

    val exoPlayerClass =
        classLoader.loadClass(PlaybackParametersSetterFingerprint.dexMethod.className)
    val setPlaybackParametersMethod = PlaybackParametersSetterFingerprint.method
    val playbackParametersClass =
        classLoader.loadClass(PlaybackParametersSetterFingerprint.dexMethod.paramTypeNames[0])

    val floatFields = playbackParametersClass.declaredFields
        .filter { it.type == Float::class.java }
        .onEach { it.isAccessible = true }
    check(floatFields.size >= 2) {
        "PlaybackParameters class ${playbackParametersClass.name} has fewer than 2 float fields"
    }
    val speedField = floatFields[0]
    val pitchField = floatFields[1]

    PlaybackParametersSetterFingerprint.hookMethod {
        before { param ->
            val current = param.args[0] ?: return@before
            val speed = speedField.getFloat(current)
            val pitch = pitchField.getFloat(current)
            val newSpeed = PlaybackSpeedPatch.overridePlaybackSpeed(speed)
            val newPitch = PlaybackSpeedPatch.overridePlaybackPitch(speed, pitch)
            if (newSpeed != speed || newPitch != pitch) {
                param.args[0] = playbackParametersClass.new(newSpeed, newPitch)
            }
        }
    }

    exoPlayerClass.constructors.forEach { constructor ->
        constructor.hookMethod {
            after { param ->
                val player = param.thisObject ?: return@after
                PlaybackSpeedPatch.initializeExoPlayer(
                    player.createProxy { impl ->
                        ExoPlayerInterface { speed, pitch ->
                            val instance = impl.get() ?: return@ExoPlayerInterface
                            runCatching {
                                setPlaybackParametersMethod(
                                    instance,
                                    playbackParametersClass.new(speed, pitch),
                                )
                            }.onFailure { err ->
                                Logger.printException({ "Failed to apply playback parameters" }, err)
                            }
                        }
                    },
                )
            }
        }
    }

    musicVideoTimeHook(PlaybackSpeedPatch::setVideoTime)
}

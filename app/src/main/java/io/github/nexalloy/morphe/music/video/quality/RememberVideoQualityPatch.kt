/*
 * Adapted from Morphe, https://github.com/MorpheApp/morphe-patches/pull/4757
 * See the included NOTICE file for GPLv3 Section 7 terms.
 */
package io.github.nexalloy.morphe.music.video.quality

import app.morphe.extension.music.patches.RememberVideoQualityPatch
import app.morphe.extension.shared.Logger
import io.github.nexalloy.ScopedHook
import io.github.nexalloy.hookMethod
import io.github.nexalloy.morphe.music.misc.settings.PreferenceScreen
import io.github.nexalloy.morphe.music.video.information.musicVideoIdHook
import io.github.nexalloy.morphe.music.video.information.musicVideoInformationPatch
import io.github.nexalloy.morphe.shared.misc.settings.preference.BasePreference
import io.github.nexalloy.morphe.shared.misc.settings.preference.ListPreference
import io.github.nexalloy.morphe.shared.misc.settings.preference.SwitchPreference
import io.github.nexalloy.morphe.shared.misc.settings.preference.noTitleUnsortedPreferenceCategory
import io.github.nexalloy.patch
import `j$`.util.Optional

/**
 * Other video quality settings shown after the default video quality settings.
 */
internal val settingsMenuVideoQualityGroup = mutableSetOf<BasePreference>()

/**
 * Runtime port of YouTube Music "Remember video quality".
 *
 * Bridges initial playback quality, quality menu updates, and user quality selections
 * to [RememberVideoQualityPatch] without bytecode interface injection.
 */
val rememberVideoQualityPatch = patch(
    name = "Remember video quality",
    description = "Adds options to set default video qualities and remember the last selected video quality.",
) {
    dependsOn(
        musicVideoInformationPatch,
        prioritizeVideoQualityPatch,
    )

    val preferences = buildList<BasePreference> {
        add(
            ListPreference(
                key = "morphe_video_quality_default_mobile",
                entriesKey = "morphe_video_quality_default_entries",
                entryValuesKey = "morphe_video_quality_default_entry_values",
            ),
        )
        add(
            ListPreference(
                key = "morphe_video_quality_default_wifi",
                entriesKey = "morphe_video_quality_default_entries",
                entryValuesKey = "morphe_video_quality_default_entry_values",
            ),
        )
        add(SwitchPreference("morphe_remember_video_quality_last_selected", summary = true))
        add(SwitchPreference("morphe_remember_video_quality_last_selected_toast", summary = true))
        addAll(settingsMenuVideoQualityGroup)
    }

    PreferenceScreen.VIDEO.addPreferences(
        noTitleUnsortedPreferenceCategory(*preferences.toTypedArray()),
    )

    // Override initial playback video quality in PlaybackStartParameters.<init>.
    val initialResolutionField = ::musicInitialResolutionField.field.apply { isAccessible = true }
    MusicPlaybackStartParametersInitFingerprint.hookMethod {
        after { param ->
            @Suppress("UNCHECKED_CAST")
            val oldValue = initialResolutionField.get(param.thisObject) as? Optional<Int> ?: return@after
            val newValue = RememberVideoQualityPatch.getInitialVideoQuality(oldValue)
            if (newValue !== oldValue) {
                initialResolutionField.set(param.thisObject, newValue)
            }
        }
    }

    val resolutionField = ::videoQualityResolutionField.field.apply { isAccessible = true }
    val setQualityMethod = ::videoQualitySetMethod.method
    val listenerField = ::videoQualityMenuListenerField.field.apply { isAccessible = true }

    // Apply default quality when the menu receives the qualities for a new video.
    VideoQualityMenuSetQualitiesFingerprint.hookMethod {
        before { param ->
            val rawQualities = param.args[0] as? Array<*> ?: return@before
            val originalIndex = param.args[1] as? Int ?: return@before
            val menuObj = param.thisObject ?: return@before

            val qualityProxies = Array(rawQualities.size) { index ->
                val item = rawQualities[index]
                RememberVideoQualityPatch.VideoQualityInterface {
                    if (item == null) -2 else resolutionField.getInt(item)
                }
            }
            val menuProxy = RememberVideoQualityPatch.VideoQualityMenuInterface { resolution ->
                val listener = listenerField.get(menuObj) ?: return@VideoQualityMenuInterface
                runCatching {
                    setQualityMethod(listener, resolution)
                }.onFailure { err ->
                    Logger.printException({ "Failed to apply video quality" }, err)
                }
            }

            param.args[1] = RememberVideoQualityPatch.setVideoQuality(
                qualityProxies,
                menuProxy,
                originalIndex,
            )
        }
    }

    // Remember the quality selected by the user via the menu item click listener.
    val clickScope = ScopedHook()
    for (target in ::videoQualitySetImplementations.dexMethodList) {
        clickScope.hookInnerMethod(target.toMethod(), before = { param ->
            // A listener may delegate to another implementation in the same click.
            if (innerDepth == 0) {
                val resolution = param.args.firstOrNull() as? Int
                if (resolution != null) RememberVideoQualityPatch.userChangedQuality(resolution)
            }
        })
    }
    VideoQualityItemOnClickFingerprint.hookMethod(clickScope)

    musicVideoIdHook(RememberVideoQualityPatch::newVideoStarted)
}

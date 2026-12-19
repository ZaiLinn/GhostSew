/*
 * Adapted from Morphe, https://github.com/MorpheApp/morphe-patches
 * See the included NOTICE file for GPLv3 Section 7 terms.
 */
package io.github.nexalloy.morphe.music.video.quality

import app.morphe.extension.shared.patches.PrioritizeVideoQualityPatch
import io.github.nexalloy.morphe.music.video.format.hookAdaptiveFormatFilter
import io.github.nexalloy.morphe.music.video.format.videoFormatPatch
import io.github.nexalloy.morphe.shared.misc.settings.preference.SwitchPreference
import io.github.nexalloy.patch

internal val prioritizeVideoQualityPatch = patch(
    name = "<PrioritizeVideoQuality>",
    description = "Prioritizes the highest available video quality over codec efficiency.",
) {
    dependsOn(videoFormatPatch)

    settingsMenuVideoQualityGroup.add(
        SwitchPreference("morphe_prioritize_video_quality", summary = true),
    )

    hookAdaptiveFormatFilter(PrioritizeVideoQualityPatch::prioritizeVideoQuality)
}

/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5074
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package io.github.nexalloy.morphe.reddit.layout.videosforyou

import app.morphe.extension.reddit.patches.HideVideosForYouShelfPatch
import io.github.nexalloy.hookMethod
import io.github.nexalloy.morphe.reddit.misc.settings.SettingsHook
import io.github.nexalloy.morphe.reddit.misc.version.VersionCheck
import io.github.nexalloy.morphe.reddit.misc.version.is_2026_40_0_or_greater
import io.github.nexalloy.morphe.setExtensionIsPatchIncluded
import io.github.nexalloy.patch

/**
 * Port of Morphe's `Hide Videos for you shelf` patch (#5074).
 *
 * Upstream targets Reddit 2026.40.0+ (`video_carousel_section_`). Earlier builds do not contain
 * this shelf, so the patch skips cleanly on pre-2026.40.0 hosts.
 */
val RedditHideVideosForYouShelf = patch(
    name = "Hide Videos for you shelf",
    description = "Hides the 'Videos for you' shelf in the home feed (Reddit 2026.40.0+).",
) {
    dependsOn(SettingsHook, VersionCheck)
    if (!is_2026_40_0_or_greater) return@patch

    val installed = installOptionalCapability("videos for you shelf") {
        VideoCarouselSectionComposeMethodFingerprint.hookMethod {
            before {
                if (HideVideosForYouShelfPatch.hideVideosForYouShelf()) {
                    it.result = null
                }
            }
        }
    }

    if (installed) {
        setExtensionIsPatchIncluded(HideVideosForYouShelfPatch::class.java)
    }
}

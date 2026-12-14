// Adapted from arandomhooman/hoomans-morphe-patches (GPL-3.0):
// patches/src/main/kotlin/hooman/morphe/patches/tumblr/annoyances/screenshot/DisableScreenshotSharePatch.kt
package io.github.nexalloy.revanced.tumblr

import io.github.nexalloy.patch

// SCREENSHOT_INTERCEPTION ("Show share sheet when user takes a screenshot"): unchanged
// from 45.8. On 47.3.0.110 the detector (aji) reads the flag both when the capture
// listeners are registered and again inside the on-capture handler, so forcing it
// false suppresses the popup for both the API 34+ ScreenCaptureCallback path and the
// MediaStore observer path.
val TumblrDisableScreenshotShare = patch(
    name = "Disable screenshot sharing",
    description = "Stops the share sheet that pops up when you take a screenshot in the app. " +
        "Binds Tumblr $SUPPORTED_TUMBLR_VERSION.",
    supportedVersions = setOf(SUPPORTED_TUMBLR_VERSION),
) {
    forceTumblrFeatureFlag("Disable screenshot sharing", "screenshotInterception", false)
}

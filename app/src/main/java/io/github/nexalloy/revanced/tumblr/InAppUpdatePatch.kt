// Adapted from arandomhooman/hoomans-morphe-patches (GPL-3.0):
// patches/src/main/kotlin/hooman/morphe/patches/tumblr/annoyances/inappupdate/DisableInAppUpdatePatch.kt
package io.github.nexalloy.revanced.tumblr

import io.github.nexalloy.patch

// IN_APP_UPDATE ("Enables In-App updates"): unchanged from 45.8. On 47.3.0.110 the
// update manager (sxm) checks jo8.Companion.e(IN_APP_UPDATE) before every Play core
// AppUpdateManager flow, so forcing it false turns off both the check and the prompt.
val TumblrDisableInAppUpdate = patch(
    name = "Disable in-app update",
    description = "Turns off the in-app update check and the update prompt. " +
        "Binds Tumblr $SUPPORTED_TUMBLR_VERSION.",
    supportedVersions = setOf(SUPPORTED_TUMBLR_VERSION),
) {
    forceTumblrFeatureFlag("Disable in-app update", "inAppUpdate", false)
}

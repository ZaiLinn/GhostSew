// Adapted from arandomhooman/hoomans-morphe-patches (GPL-3.0):
// patches/src/main/kotlin/hooman/morphe/patches/tumblr/annoyances/tv/DisableTumblrTvPatch.kt
package io.github.nexalloy.revanced.tumblr

import io.github.nexalloy.patch

// TUMBLR_TV_MOBILE_NAV ("TumblrTV tab appears on the bottom nav bar"). Unchanged from
// 45.8; its 47.3.0.110 consumers are oxh and RootActivity, both reading the flag
// through the jo8 feature machinery. Forcing it false removes the TV tab.
val TumblrDisableTvTab = patch(
    name = "Disable Tumblr TV",
    description = "Removes the Tumblr TV tab from the bottom navigation bar. " +
        "Binds Tumblr $SUPPORTED_TUMBLR_VERSION.",
    supportedVersions = setOf(SUPPORTED_TUMBLR_VERSION),
) {
    forceTumblrFeatureFlag("Disable Tumblr TV", "tumblrTvMobileNav", false)
}

// Adapted from JoFSlash/morphe-patches (GPL-3.0): patches/imdb/braze/DisableBrazePatch.kt
package io.github.nexalloy.revanced.imdb.braze

import io.github.nexalloy.patch
import io.github.nexalloy.revanced.imdb.shared.IMDB_TARGET_VERSION
import io.github.nexalloy.revanced.imdb.shared.hookReturnEarly
import io.github.nexalloy.revanced.imdb.shared.imdbMethod

// Braze (Appboy) marketing/engagement. BrazeCoordinator.applyBrazeEligibility() starts Braze
// when UserPrivacy.isBrazeAllowed(), and otherwise runs the app's own disableBraze(): the SDK
// is turned off and Braze is marked not eligible, so nothing waits for it.
val ImdbDisableBraze = patch(
    name = "Disable Braze",
    description = "Stops the Braze (Appboy) marketing SDK from starting. This also turns off Braze " +
        "push notifications (with Block tracking on, IMDb then sends no push notifications at " +
        "all), content cards and in-app messages, so it is off by default; turn it on only if " +
        "you don't want Braze at all. Adapted for IMDb 9.3.7.109370600.",
    use = false,
    prewarmDexKit = false,
    supportedVersions = setOf(IMDB_TARGET_VERSION),
) {

    // Take the app's own "Braze not allowed" path, as when you decline it in the privacy choices.
    imdbMethod("com.imdb.mobile.user.privacy.UserPrivacy", "isBrazeAllowed")?.hookReturnEarly()
}

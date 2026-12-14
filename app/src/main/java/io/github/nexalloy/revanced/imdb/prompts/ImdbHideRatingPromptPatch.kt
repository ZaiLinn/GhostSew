// Adapted from JoFSlash/morphe-patches (GPL-3.0): patches/imdb/prompts/HideRatingPromptPatch.kt
package io.github.nexalloy.revanced.imdb.prompts

import io.github.nexalloy.patch
import io.github.nexalloy.revanced.imdb.shared.IMDB_TARGET_VERSION
import io.github.nexalloy.revanced.imdb.shared.hookReturnEarly
import io.github.nexalloy.revanced.imdb.shared.imdbMethod

// The "Like the IMDb app?" dialog (I love it! / I have some feedback / Dismiss) is one of the
// startup dialogs. show() displays it when shouldAlwaysShow() or wantToShow() returns true,
// and otherwise just calls onDismissed, which lets the next startup dialog run.
val ImdbHideRatingPrompt = patch(
    name = "Hide rating prompt",
    description = "Hides the \"Like the IMDb app?\" dialog that asks you to rate the app on Google " +
        "Play. Adapted for IMDb 9.3.7.109370600.",
    prewarmDexKit = false,
    supportedVersions = setOf(IMDB_TARGET_VERSION),
) {

    // Take show()'s own "not now" branch: it calls onDismissed and the startup carries on.
    imdbMethod("com.imdb.mobile.rateapp.RateAppDialog", "shouldAlwaysShow")?.hookReturnEarly()
    imdbMethod("com.imdb.mobile.rateapp.RateAppDialog", "wantToShow")?.hookReturnEarly()
}

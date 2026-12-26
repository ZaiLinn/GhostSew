// Adapted from JoFSlash/morphe-patches (GPL-3.0): patches/src/main/kotlin/app/jofslash/patches/wikipedia/prompts/HideFeaturePromptsPatch.kt
package io.github.nexalloy.revanced.wikipedia.prompts

import app.morphe.extension.shared.Logger
import io.github.nexalloy.patch
import io.github.nexalloy.hookMethod
import io.github.nexalloy.singletonOf
import io.github.nexalloy.revanced.wikipedia.WIKIPEDIA_50625
import io.github.nexalloy.revanced.wikipedia.shared.setPrefsTrueAtStart

/**
 * BaseActivity.maybeShowAnnouncement, inlined by R8 into onResume, starts this coroutine. It
 * opens at most one full-screen promotion over the home screen or an article: the Reading
 * Challenge widget onboarding, the Year in Review onboarding, or the "create an account"
 * screen. The build patch makes its invokeSuspend return Unit at once; the hook returns the
 * host app's own kotlin.Unit instance so the coroutine completes immediately.
 */
val HideFeaturePrompts = patch(
    name = "Hide feature prompts",
    description = "Stops the screens and dialogs that advertise app features by themselves: the Reading " +
        "Challenge, Year in Review and \"create an account\" screens that open over the home screen " +
        "or an article, the prompts to add the search and Reading Challenge widgets, and the " +
        "\"swipe to explore\" hint. The features stay where they are in the app.",
) {
    runCatching {
        val unit = classLoader.loadClass("kotlin.Unit").singletonOf()
        val invokeSuspend = classLoader.loadClass("org.wikipedia.activity.BaseActivity\$maybeShowAnnouncement\$2")
            .getDeclaredMethod("invokeSuspend", Any::class.java)
        invokeSuspend to unit
    }.onSuccess { (invokeSuspend, unit) ->
        invokeSuspend.hookMethod {
            before { param -> param.result = unit }
        }
    }.onFailure {
        Logger.printInfo { "GhostSew Wikipedia: announcement coroutine not found: $it" }
    }

    // The Explore feed update has a separate gate outside the announcement coroutine.
    if (installedVersionName == WIKIPEDIA_50625) {
        setPrefsTrueAtStart(listOf("exploreFeedUpdatePromptShown"))
    }
    // The other prompts are shown once and then remember it in a preference.
    setPrefsTrueAtStart(
        listOf(
            "homeSwipeToExplorePromptShown",
            "searchWidgetInstallPromptShown",
            "readingChallengeInstallPromptShown",
        )
    )
}

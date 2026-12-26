// Adapted from JoFSlash/morphe-patches (GPL-3.0): patches/src/main/kotlin/app/jofslash/patches/wikipedia/games/HideGamesPatch.kt
package io.github.nexalloy.revanced.wikipedia.games

import app.morphe.extension.shared.Logger
import io.github.nexalloy.hookMethod
import io.github.nexalloy.patch

/**
 * Every place that shows a game first asks whether the game exists in your language: the
 * menu row, the home feed module, the Activity tab, the Games hub and the long-press menu.
 * Saying no for every language makes the app hide them as it does on wikis without games.
 */
val HideGames = patch(
    name = "Hide Games",
    description = "Hides Wikipedia Games (the daily \"Which came first?\" game): the Games entry in the More " +
        "menu, the game card on the home screen and the games module in Activity.",
    use = false,
) {
    runCatching {
        val isLangSupported = classLoader.loadClass("org.wikipedia.games.WikiGames")
            .getDeclaredMethods().single { it.name == "isLangSupported" }
        check(isLangSupported.returnType == Boolean::class.javaPrimitiveType)
        isLangSupported
    }.onSuccess { isLangSupported ->
        isLangSupported.hookMethod {
            before { param -> param.result = false }
        }
    }.onFailure {
        Logger.printInfo { "GhostSew Wikipedia: WikiGames not found, skipping Hide Games: $it" }
    }
}

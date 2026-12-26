// Adapted from JoFSlash/morphe-patches (GPL-3.0): patches/src/main/kotlin/app/jofslash/patches/wikipedia/donations/HideDonateButtonsPatch.kt
package io.github.nexalloy.revanced.wikipedia.donations

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import app.morphe.extension.shared.Logger
import io.github.nexalloy.hookMethod
import io.github.nexalloy.patch

private const val DONATE_ROW_ID = "main_drawer_donate_container"

/** Hide the Donate row after the More menu inflates its own layout. */
val HideDonateButtons = patch(
    name = "Hide Donate buttons",
    description = "Hides the Donate entry in the More menu. Off by default: it is only there for when " +
        "you want to donate, and Hide donation requests already stops the prompts.",
    use = false,
) {
    runCatching {
        classLoader.loadClass("org.wikipedia.navtab.MenuNavTabDialog").getDeclaredMethod(
            "onCreateView", LayoutInflater::class.java, ViewGroup::class.java, Bundle::class.java,
        )
    }.onSuccess { onCreateView ->
        val id = appContext.resources.getIdentifier(DONATE_ROW_ID, "id", appContext.packageName)
        if (id == 0) {
            Logger.printInfo { "GhostSew Wikipedia: $DONATE_ROW_ID not found, nothing to hide" }
            return@patch
        }
        onCreateView.hookMethod {
            after { param ->
                val menu = param.result as? View ?: return@after
                menu.findViewById<View>(id)?.visibility = View.GONE
            }
        }
    }.onFailure {
        Logger.printInfo { "GhostSew Wikipedia: More menu binding not found, skipping Hide Donate buttons: $it" }
    }
}

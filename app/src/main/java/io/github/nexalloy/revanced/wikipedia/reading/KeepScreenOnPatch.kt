// Adapted from JoFSlash/morphe-patches (GPL-3.0): patches/src/main/kotlin/app/jofslash/patches/wikipedia/reading/KeepScreenOnPatch.kt
package io.github.nexalloy.revanced.wikipedia.reading

import android.app.Activity
import android.os.Bundle
import android.view.WindowManager
import app.morphe.extension.shared.Logger
import io.github.nexalloy.hookMethod
import io.github.nexalloy.patch

/**
 * Articles open in PageActivity. The keep-screen-on flag belongs to its window, so Android
 * drops it when the activity is left or closed; the rest of the app turns the screen off as
 * usual. The build patch injects the addFlags call at the start of onCreate; a hook after
 * onCreate has the same effect.
 */
val KeepScreenOn = patch(
    name = "Keep screen on while reading",
    description = "Keeps the screen from turning off while an article is open, so it doesn't go dark " +
        "while you read a long article. The screen turns off as usual elsewhere in the app.",
    use = false,
) {
    runCatching {
        classLoader.loadClass("org.wikipedia.page.PageActivity")
            .getDeclaredMethod("onCreate", Bundle::class.java)
    }.onSuccess { onCreate ->
        onCreate.hookMethod {
            after { param ->
                (param.thisObject as Activity).window
                    .addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
        }
    }.onFailure {
        Logger.printInfo { "GhostSew Wikipedia: PageActivity not found, skipping Keep screen on: $it" }
    }
}

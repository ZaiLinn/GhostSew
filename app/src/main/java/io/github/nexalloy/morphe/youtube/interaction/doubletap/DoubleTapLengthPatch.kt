package io.github.nexalloy.morphe.youtube.interaction.doubletap

import app.morphe.extension.youtube.settings.Settings
import io.github.nexalloy.hookMethod
import io.github.nexalloy.morphe.shared.misc.settings.preference.ListPreference
import io.github.nexalloy.morphe.youtube.misc.settings.PreferenceScreen
import io.github.nexalloy.patch

/**
 * Lets the user pick the double-tap seek amount in the module's player settings.
 *
 * Upstream rewrites the host `double_tap_length_entries` / `double_tap_length_values` arrays so
 * the extra lengths appear in YouTube's own menu. On an original signed host those arrays are
 * baked into the APK, so the lengths are offered through the module's injected menu instead, and
 * the chosen amount is substituted on the double-tap info object when the gesture is built.
 *
 * Coexists with the chapter skip patch, which hooks the same constructor and only rewrites the
 * chapter-seek flag at the third argument.
 */
val DoubleTapLengthPatch = patch(
    name = "Double tap to seek",
    description = "Adds additional seek lengths to the YouTube settings menu.",
) {
    PreferenceScreen.PLAYER.addPreferences(
        ListPreference("morphe_double_tap_length"),
    )

    val durationOfNanos = runCatching {
        classLoader.loadClass("j$.time.Duration")
            .getDeclaredMethod("ofNanos", Long::class.javaPrimitiveType)
            .apply { isAccessible = true }
    }.getOrNull() ?: return@patch

    DoubleTapInfoCtorFingerprint.constructor.hookMethod {
        before {
            val seconds = Settings.DOUBLE_TAP_LENGTH.get()
            if (seconds <= 0) return@before
            val duration = runCatching {
                durationOfNanos.invoke(null, seconds * 1_000_000_000L)
            }.getOrNull() ?: return@before
            if (it.args.size > 3) {
                it.args[3] = duration
            }
        }
    }
}

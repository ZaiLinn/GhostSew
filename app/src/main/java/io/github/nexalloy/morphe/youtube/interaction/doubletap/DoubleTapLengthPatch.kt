package io.github.nexalloy.morphe.youtube.interaction.doubletap

import app.morphe.extension.youtube.settings.Settings
import io.github.nexalloy.hookMethod
import io.github.nexalloy.morphe.shared.misc.settings.preference.ListPreference
import io.github.nexalloy.morphe.youtube.interaction.chapterskip.DoubleTapInfoCtorFingerprint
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
    val constructor = DoubleTapInfoCtorFingerprint.constructor
    // Resolve against the host parameter itself before exposing a working control.
    val durationType = constructor.parameterTypes[3]
    val factory = durationType.getDeclaredMethod("ofNanos", Long::class.javaPrimitiveType)
    check(java.lang.reflect.Modifier.isStatic(factory.modifiers) && factory.returnType == durationType)
    factory.isAccessible = true

    constructor.hookMethod {
        before { param ->
            replaceSeekDuration(param.args, Settings.DOUBLE_TAP_LENGTH.get()) { nanos ->
                factory.invoke(null, nanos)
            }
        }
    }

    PreferenceScreen.PLAYER.addPreferences(
        ListPreference("morphe_double_tap_length"),
    )
}

internal inline fun replaceSeekDuration(args: Array<Any?>, seconds: Int, create: (Long) -> Any?) {
    if (seconds <= 0 || args.size != 4) return
    val duration = try {
        create(seconds * 1_000_000_000L)
    } catch (_: ReflectiveOperationException) {
        return
    }
    if (duration != null) args[3] = duration
}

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
    val binding = SeekDurationBinding(constructor.parameterTypes[3])
    constructor.hookMethod {
        before { param ->
            binding.replace(param.args, Settings.DOUBLE_TAP_LENGTH.get())
        }
    }

    PreferenceScreen.PLAYER.addPreferences(
        ListPreference("morphe_double_tap_length"),
    )
}

// YouTube signs the duration before constructing the gesture. Its desugared
// Duration belongs to the host class loader, so bind both methods to that type.
internal class SeekDurationBinding(private val type: Class<*>) {
    private val millis = type.getDeclaredMethod("toMillis").apply {
        check(returnType == Long::class.javaPrimitiveType)
        isAccessible = true
    }
    private val factory = type.getDeclaredMethod("ofNanos", Long::class.javaPrimitiveType).apply {
        check(java.lang.reflect.Modifier.isStatic(modifiers) && returnType == type)
        isAccessible = true
    }

    fun replace(args: Array<Any?>, seconds: Int) {
        if (seconds <= 0 || args.size != 4 || !type.isInstance(args[3])) return
        try {
            val original = millis.invoke(args[3]) as Long
            if (original == 0L) return
            val nanos = seconds * 1_000_000_000L
            args[3] = factory.invoke(null, if (original < 0) -nanos else nanos) ?: return
        } catch (_: ReflectiveOperationException) {
            // Leave the original duration intact if host reflection fails.
        }
    }
}

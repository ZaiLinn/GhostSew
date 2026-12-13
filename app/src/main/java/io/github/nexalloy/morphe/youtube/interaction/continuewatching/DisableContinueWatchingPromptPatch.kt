package io.github.nexalloy.morphe.youtube.interaction.continuewatching

import app.morphe.extension.youtube.patches.DisableContinueWatchingPromptPatch
import io.github.nexalloy.hookMethod
import io.github.nexalloy.morphe.shared.misc.settings.preference.ListPreference
import io.github.nexalloy.morphe.youtube.misc.playservice.VersionCheck
import io.github.nexalloy.morphe.youtube.misc.playservice.is_21_30_or_greater
import io.github.nexalloy.morphe.youtube.misc.settings.PreferenceScreen
import io.github.nexalloy.patch
import io.github.nexalloy.ScopedHook
import io.github.nexalloy.scopedHook

/**
 * An inactivity limit that is practically never reached, used when the prompt is
 * disabled to keep autoplay going.
 */
private const val NEVER_REACHED_INACTIVITY_LIMIT_MS = 100L * 365 * 24 * 60 * 60 * 1000 // 100 years

val DisableContinueWatchingPrompt = patch(
    name = "Disable continue watching prompt",
    description = "Adds an option to keep autoplay going instead of pausing with a " +
            "\"Continue watching\" prompt after a period of inactivity, " +
            "or to always show the autoplay countdown at the end of the video.",
) {
    dependsOn(VersionCheck)

    PreferenceScreen.PLAYER.addPreferences(
        ListPreference("morphe_continue_watching_prompt")
    )

    val autoplayMethod = ::autoplayInactivityLimitMethod.method
    val inactivityMethod = ::inactivityLimitMethod.method

    val autoplayScope = ScopedHook()
    ::autoplayBlockedCheckMethods.dexMethodList.forEach { implementation ->
        autoplayScope.hookInnerMethod(implementation.toMember(), after = {
            if (!it.hasThrowable()) {
                it.result = DisableContinueWatchingPromptPatch.adjustAutoplayBlocked(it.result as Boolean)
            }
        })
    }
    autoplayMethod.hookMethod(autoplayScope)

    // Only the two inactivity comparisons need this override. Avoid collecting a stack
    // trace for unrelated TimeUnit conversions during feed rendering and playback.
    val toMillis = java.util.concurrent.TimeUnit::class.java
        .getDeclaredMethod("toMillis", Long::class.javaPrimitiveType)
    val inactivityScope = scopedHook(toMillis) {
        before {
            if (DisableContinueWatchingPromptPatch.disableConfirmDialog()) {
                it.result = NEVER_REACHED_INACTIVITY_LIMIT_MS
            }
        }
    }
    autoplayMethod.hookMethod(inactivityScope)
    inactivityMethod.hookMethod(inactivityScope)

    // The confirm dialog is never shown when the prompt is disabled.
    // Upstream injects an early return of false at the start of the method.
    (if (is_21_30_or_greater) AutoplayConfirmDialogEnabledFingerprint
    else AutoplayConfirmDialogEnabledLegacyFingerprint).hookMethod {
        before {
            if (DisableContinueWatchingPromptPatch.disableConfirmDialog()) {
                it.result = false
            }
        }
    }
}

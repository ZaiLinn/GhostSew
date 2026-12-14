/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5546
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package io.github.nexalloy.morphe.youtube.layout.shortsactionbuttons

import android.view.View
import java.lang.ref.WeakReference
import app.morphe.extension.youtube.patches.ShortsActionButtonsPatch
import de.robv.android.xposed.XC_MethodReplacement
import io.github.nexalloy.hookMethod
import io.github.nexalloy.morphe.shared.misc.settings.preference.SwitchPreference
import io.github.nexalloy.morphe.shared.misc.textcomponent.hookLithoSpannableString
import io.github.nexalloy.morphe.shared.misc.textcomponent.lithoSpannableStringPatch
import io.github.nexalloy.morphe.youtube.misc.playservice.VersionCheck
import io.github.nexalloy.morphe.youtube.misc.playservice.is_21_20_or_greater
import io.github.nexalloy.morphe.youtube.misc.settings.PreferenceScreen
import io.github.nexalloy.morphe.youtube.misc.settings.SettingsHook
import io.github.nexalloy.patch

val shortsActionButtonsPatch = patch(
    name = "Shorts action buttons",
    description = "Adds Clear Screen and Download buttons to the Shorts player. " +
            "The Clear Screen button works with YouTube 21.20 and newer.",
) {
    dependsOn(
        SettingsHook,
        VersionCheck,
        lithoSpannableStringPatch,
    )

    ShortsFragmentViewCreatedFingerprint.hookMethod {
        before {
            ShortsActionButtonsPatch.onShortsViewCreated(it.args[0] as View)
        }
    }

    // Hides the labels of the action buttons and moves the buttons closer together.
    hookLithoSpannableString(ShortsActionButtonsPatch::onLithoTextLoaded)

    // Older versions have no clear screen.
    if (is_21_20_or_greater) {
        PreferenceScreen.addShortsPlayerPreferences(
            SwitchPreference("morphe_shorts_clear_screen_button")
        )

        // The extension reports whether the clear screen exists, which the patcher
        // normally replaces with a constant while patching.
        ShortsActionButtonsPatch::class.java
            .getDeclaredMethod("isClearScreenIncluded")
            .hookMethod(XC_MethodReplacement.returnConstant(true))

        val setClearScreenStateMethod = SetClearScreenStateFingerprint.method
        val activeStateField = ::clearScreenActiveStateField.field.apply { isAccessible = true }

        ReelWatchFragmentCreateViewFingerprint.hookMethod {
            after {
                val root = it.result as? View ?: return@after
                val fragment = WeakReference(it.thisObject)
                ShortsActionButtonsPatch.bindClearScreen(root) {
                    fragment.get()?.let { owner ->
                        setClearScreenStateMethod.invoke(owner, activeStateField.get(null))
                    }
                }
            }
        }
    }

    PreferenceScreen.addShortsPlayerPreferences(
        SwitchPreference("morphe_shorts_download_action_button")
    )
}

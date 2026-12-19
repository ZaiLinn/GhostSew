/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5243
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package io.github.nexalloy.morphe.reddit.layout.hidepost

import app.morphe.extension.reddit.patches.AlwaysShowHidePatch
import io.github.nexalloy.HookDsl
import io.github.nexalloy.IScopedHookCallback
import io.github.nexalloy.hookMethod
import io.github.nexalloy.morphe.reddit.misc.settings.SettingsHook
import io.github.nexalloy.morphe.reddit.misc.version.VersionCheck
import io.github.nexalloy.morphe.reddit.misc.version.is_2026_42_0_or_greater
import io.github.nexalloy.morphe.setExtensionIsPatchIncluded
import io.github.nexalloy.patch
import io.github.nexalloy.scopedHook
import java.lang.reflect.Member

/**
 * Port of Morphe's `Always show Hide` patch (#5243).
 *
 * Overrides the experiment check(s) inside Reddit's signed-in post overflow menu builder
 * so Hide remains available even when Reddit replaces it with recommendation options.
 */
val RedditAlwaysShowHide = patch(
    name = "Always show Hide",
    description = "Always shows Hide in the menu of feed posts, even when Reddit replaces it with recommendation options.",
) {
    dependsOn(SettingsHook, VersionCheck)

    val installed = installOptionalCapability("always show hide") {
        val hookBehavior: HookDsl<IScopedHookCallback>.() -> Unit = {
            after {
                if (innerDepth == 0 && !it.hasThrowable()) {
                    it.result = AlwaysShowHidePatch.isHideReplaced(it.result as Boolean)
                }
            }
        }

        if (is_2026_42_0_or_greater) {
            val menuBuilder = PostMenuHideCheckFingerprint.method
            val checkMethod = ::postMenuHideCheckMethod.method
            menuBuilder.hookMethod(scopedHook(checkMethod, hookBehavior))
        } else {
            val menuBuilder = PostMenuHideCheckLegacyFingerprint.method
            val checkMethods = ::postMenuHideLegacyCheckMethods.dexMethodList.map { it.toMethod() }
            val scopedChecks = checkMethods.map { method -> (method as Member) to hookBehavior }.toTypedArray()
            menuBuilder.hookMethod(scopedHook(*scopedChecks))
        }
    }

    if (installed) {
        setExtensionIsPatchIncluded(AlwaysShowHidePatch::class.java)
    }
}

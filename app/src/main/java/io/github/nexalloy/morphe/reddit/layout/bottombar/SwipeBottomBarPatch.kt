/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5702
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package io.github.nexalloy.morphe.reddit.layout.bottombar

import android.view.View
import app.morphe.extension.reddit.patches.SwipeBottomBarPatch
import io.github.nexalloy.hookMethod
import io.github.nexalloy.morphe.reddit.layout.feed.NavBarStateChangeFingerprint
import io.github.nexalloy.morphe.reddit.layout.feed.autoscroll.ScreenAttachFingerprint
import io.github.nexalloy.morphe.reddit.layout.feed.disableBottomBarAutoHide
import io.github.nexalloy.morphe.reddit.misc.settings.SettingsHook
import io.github.nexalloy.morphe.reddit.redditAtLeast
import io.github.nexalloy.morphe.setExtensionIsPatchIncluded
import io.github.nexalloy.patch
import java.lang.ref.WeakReference

/**
 * Port of Morphe's `Swipe on bottom bar to hide or pin` patch (#5702).
 */
val RedditSwipeBottomBar = patch(
    name = "Swipe on bottom bar to hide or pin",
    description = "Swipe down on the bottom navigation bar to let it hide while scrolling, or swipe up to keep it visible.",
) {
    dependsOn(SettingsHook, disableBottomBarAutoHide)

    val navBarStateChange = NavBarStateChangeFingerprint.method.apply { isAccessible = true }
    val bottomNavScreenClass = navBarStateChange.declaringClass

    // Record the effective shown fraction after DisableBottomBarAutoHide's before-hook adjusts it.
    navBarStateChange.hookMethod {
        after {
            if (!it.hasThrowable()) {
                val fraction = it.args.firstOrNull() as? Float ?: return@after
                SwipeBottomBarPatch.onNavBarShownFraction(fraction)
            }
        }
    }

    // Attach the window swipe gesture when BottomNavScreen attaches to a view.
    ScreenAttachFingerprint.hookMethod {
        before { param ->
            val screen = param.thisObject ?: return@before
            if (!bottomNavScreenClass.isInstance(screen)) return@before
            val view = param.args.firstOrNull() as? View ?: return@before
            val screenRef = WeakReference(screen)
            val access = SwipeBottomBarPatch.BottomNavScreenAccess { fraction ->
                screenRef.get()?.let { target -> navBarStateChange.invoke(target, fraction) }
            }
            SwipeBottomBarPatch.onBottomNavScreenAttached(access, view)
        }
    }

    // Optional (Reddit 2026.47.0+): track whether the current screen displays the bottom bar.
    if (redditAtLeast(installedVersionName, 2026, 47)) runCatching {
        val stateCtor = NavScreenContentStateConstructorFingerprint.constructor
        val showIndex = stateCtor.parameterTypes.indexOfFirst { it == java.lang.Boolean.TYPE }
        if (showIndex >= 0) {
            stateCtor.hookMethod {
                before { param ->
                    (param.args[showIndex] as? Boolean)?.let { show ->
                        SwipeBottomBarPatch.setShowBottomNav(show)
                    }
                }
            }
        }
    }

    setExtensionIsPatchIncluded(SwipeBottomBarPatch::class.java)
}

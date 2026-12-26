package io.github.nexalloy.revanced.pixiv.search

import de.robv.android.xposed.XposedBridge
import io.github.nexalloy.hookMethod
import io.github.nexalloy.patch
import io.github.nexalloy.revanced.pixiv.ad.pixivAdGate

@Volatile
private var userStateInstance: Any? = null

val PixivUnlockPopularSort = patch(
    name = "Unlock popular search sort",
    description = "Open the premium-gated popular sort picker (popular / male-oriented / female-oriented) " +
        "from the search sort menu, so searches can be ordered by popularity without premium. " +
        "Adapted for Pixiv 6.205.0.",
) {
    val premiumFlag = ::pixivPremiumFlag.field.apply { isAccessible = true }
    val holderField = ::pixivUserStateHolder.field.apply { isAccessible = true }

    // The ad-gate holder keeps the single live user-state instance; capture it from
    // the gate consultations instead of walking the menu's synthetic lambda fields.
    // The ad patch short-circuits this method as well; both before-hooks observe it.
    ::pixivAdGate.method.hookMethod {
        before { param ->
            val holder = param.thisObject ?: return@before
            runCatching { holderField.get(holder) }.getOrNull()?.let { userStateInstance = it }
        }
    }

    // The gate reads the premium flag once, right before either returning silently or
    // opening the picker. Temporarily treating the account as premium around the call
    // only affects that branch; the picker itself applies the chosen order without
    // further premium checks.
    var savedPremium = false
    ::pixivSortMenuGate.method.hookMethod {
        before { param ->
            val instance = userStateInstance ?: return@before
            runCatching {
                savedPremium = premiumFlag.getBoolean(instance)
                premiumFlag.setBoolean(instance, true)
            }
        }
        after { param ->
            val instance = userStateInstance ?: return@after
            runCatching { premiumFlag.setBoolean(instance, savedPremium) }
        }
    }
    XposedBridge.log("GhostSew Pixiv: popular search sort unlocked")
}

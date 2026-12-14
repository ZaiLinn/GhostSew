/*
 * Ported from /tmp/port-review/Pixiv-Patched (Piracola, GPL-3.0):
 * patches/src/main/kotlin/app/morphe/patches/pixiv/popularsearch/PixivPopularSearchTrialPatch.kt
 *
 * The build-time patch replaced the pager's `7 - daysSinceFirstLaunch` computation
 * (RSUB_INT_LIT8 with literal 7) with `const/16 7`, pinning the trial countdown. At hook time
 * the equivalent is the age provider the pager subtracts: while the pager is on the stack the
 * provider is made to answer 0 days, so the countdown stays at its full 7 days forever.
 */

package io.github.nexalloy.revanced.pixiv

import app.morphe.extension.shared.Logger
import de.robv.android.xposed.XposedBridge
import io.github.nexalloy.hookMethod
import io.github.nexalloy.morphe.findMethodDirect
import io.github.nexalloy.patch

/**
 * The first-launch age the pager reads for the trial countdown: the only zero-argument method
 * returning long that the search pager adapter invokes (`e9b.q() -> J` on 6.205.0, days since
 * first launch, `(now - firstLaunchMillis) / 86400000`). Located through the pager's own
 * invocation list, so no other 86400000 user can match by accident.
 */
internal val pixivSearchPagerTrialDays = findMethodDirect {
    val invoked = (pixivSearchPagerAdapter().instructions
        ?: throw NoSuchElementException("search pager adapter has no body"))
        .mapNotNull { it.methodRef }
        .single { it.paramTypeNames.isEmpty() && it.returnTypeName == "long" }
    findMethod {
        matcher {
            declaredClass(invoked.declaredClassName)
            name(invoked.name)
        }
    }.single()
}

/** Marks the thread that is currently inside the search pager adapter. */
private val inSearchPager = ThreadLocal<Boolean>()

/**
 * Pins the 7-day popular-search trial countdown.
 *
 * The search pager computes `7 - daysSinceFirstLaunch` whenever it builds the popular tab for a
 * free account; while the value is positive the trial variant of the tab is built, once it
 * reaches zero the paywall/preview variant is used instead. While the pager is on the stack the
 * first-launch age provider is made to answer zero, so the countdown stays at 7 days and a trial
 * account keeps the trial version of the popular tab for good.
 *
 * Fixed defaults: pinned countdown is the full 7-day window (the source patch's constant).
 * Caveats carried over from the source: the whole branch sits behind the account's premium
 * flag, so this patch changes nothing for an account that never had the trial, and it is
 * superseded by PixivPopularSearchUnlock (once the flag is faked the trial branch is
 * unreachable). Fail-closed: on a host other than 6.205.0, or when any anchor is missing, the
 * patch logs and skips without hooking.
 */
val PixivPopularSearchTrial = patch(
    name = "Keep popular search trial",
    description = "Pin the 7-day popular-search trial countdown so a trial account keeps the " +
        "trial version of the Popular tab instead of the paywall/preview once the trial " +
        "expires. Does nothing for accounts without the trial. Adapted for Pixiv 6.205.0.",
    use = false,
    supportedVersions = setOf(PIXIV_POPULAR_SEARCH_SUPPORTED_VERSION),
) {
    val pagerMethod = runCatching { ::pixivSearchPagerAdapter.method }.getOrNull()
    if (pagerMethod == null) {
        Logger.printInfo { "NexAlloy Pixiv: search pager adapter not found, popular search trial skipped" }
        return@patch
    }
    val daysMethod = runCatching { ::pixivSearchPagerTrialDays.method }.getOrNull()
    if (daysMethod == null) {
        Logger.printInfo { "NexAlloy Pixiv: trial countdown provider not found, popular search trial skipped" }
        return@patch
    }

    // The pager calls the age provider exactly once, inside its trial-countdown computation.
    // The marker is thread-local, so the provider answers its real age everywhere else.
    pagerMethod.hookMethod {
        before { inSearchPager.set(true) }
        after { inSearchPager.set(false) }
    }
    daysMethod.hookMethod {
        before { param ->
            if (inSearchPager.get() == true) param.result = 0L
        }
    }
    XposedBridge.log("NexAlloy Pixiv: popular search trial countdown pinned to the full window")
}

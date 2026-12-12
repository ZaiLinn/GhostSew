/*
 * Ported from /tmp/port-review/Pixiv-Patched (Piracola, GPL-3.0):
 * - patches/src/main/kotlin/app/morphe/patches/pixiv/popularsearch/PixivPopularSearchPatch.kt
 * - patches/src/main/kotlin/app/morphe/patches/pixiv/shared/SearchPagerFingerprint.kt
 *   (inlined below as pixivSearchPagerAdapter; the shared/ directory does not exist here)
 *
 * The build-time patch replaced the pager's premium-flag read (an IGET_BOOLEAN preceded by an
 * IGET_OBJECT of the same class, i.e. `this.accountState.isPremium`) with `const/4 1`. This
 * runtime port hooks the same method and temporarily flags the account premium around it
 * instead, which leaves every other reader of the flag untouched.
 */

package io.github.nexalloy.revanced.pixiv

import app.morphe.extension.shared.Logger
import de.robv.android.xposed.XposedBridge
import io.github.nexalloy.PatchExecutor
import io.github.nexalloy.hookMethod
import io.github.nexalloy.morphe.findFieldDirect
import io.github.nexalloy.morphe.findMethodDirect
import io.github.nexalloy.patch
import io.github.nexalloy.revanced.pixiv.search.pixivPremiumFlag
import io.github.nexalloy.revanced.pixiv.search.pixivSortUserState

/** Host version this patch's obfuscated anchors were verified against. */
internal const val PIXIV_POPULAR_SEARCH_SUPPORTED_VERSION = "6.205.0"

/**
 * The search pager adapter method that builds one result tab: `(I)androidx.fragment.app.Fragment`
 * passing the `SEARCH_PARAMETER` bundle key to the fragment it creates (`rw8.a` on 6.205.0).
 * Its class name is obfuscated and changes every release, so it is identified by what it does:
 * it builds a fragment, takes the tab index, and hands the fragment the search parameter bundle.
 * Verified unique on 6.205.0: every other `SEARCH_PARAMETER` user reads it in a
 * `onCreateView(LayoutInflater, ViewGroup, Bundle)`-shaped method instead.
 */
internal val pixivSearchPagerAdapter = findMethodDirect {
    findMethod {
        matcher {
            returnType("androidx.fragment.app.Fragment")
            paramCount(1)
            usingStrings("SEARCH_PARAMETER")
        }
    }.single()
}

/**
 * The adapter's single user-state field (`rw8.j : Lgc7;` on 6.205.0): the object whose premium
 * flag the adapter reads at the top of the method. The user-state class is the one the ad gate
 * consults, located through the AccountManager keys it persists verbatim; reusing the existing
 * fingerprint keeps both patches anchored to the same class.
 */
internal val pixivSearchPagerUserState = findFieldDirect {
    pixivSearchPagerAdapter().declaredClass!!.fields.single {
        it.typeName == pixivSortUserState().name
    }
}

/** VersionName of the patched host package, or null when it cannot be read. */
internal val PatchExecutor.hostVersionName: String?
    get() = runCatching {
        installedVersionName
    }.getOrNull()

/**
 * Builds the Popular tab of illust/novel search without the pager's premium check.
 *
 * Pixiv gates the popular sort (`popular_desc`) behind the account's premium flag inside the
 * search pager adapter: for a free account the popular tab is replaced by a trial/paywall
 * variant. Flagging the account premium only while the adapter builds its tabs makes it build
 * the regular result fragments with the popular sort parameters. Pixiv still ranks on the
 * server and answers a free account with date order - PixivSearchRanking fills the tab with
 * the free popularity preview instead.
 *
 * Fixed defaults: none (pure switch). Fail-closed: on a host other than 6.205.0, or when any
 * anchor is missing, the patch logs and skips without hooking.
 */
val PixivPopularSearchUnlock = patch(
    name = "Unlock popular search",
    description = "Build the Popular tab of illust and novel search without the search pager's " +
        "premium check, so the app requests popular_desc ordering. Pixiv still answers a free " +
        "account with date order; enable Search ranking preview to fill the tab. " +
        "Adapted for Pixiv 6.205.0.",
    use = false,
) {
    val hostVersion = hostVersionName
    if (hostVersion != PIXIV_POPULAR_SEARCH_SUPPORTED_VERSION) {
        Logger.printInfo {
            "NexAlloy Pixiv: popular search unlock skipped, host is " +
                "${hostVersion ?: "unknown"}, expected $PIXIV_POPULAR_SEARCH_SUPPORTED_VERSION"
        }
        return@patch
    }
    val pagerMethod = runCatching { ::pixivSearchPagerAdapter.method }.getOrNull()
    if (pagerMethod == null) {
        Logger.printInfo { "NexAlloy Pixiv: search pager adapter not found, popular search unlock skipped" }
        return@patch
    }
    val holderField = runCatching { ::pixivSearchPagerUserState.field.apply { isAccessible = true } }.getOrNull()
    if (holderField == null) {
        Logger.printInfo { "NexAlloy Pixiv: search pager user-state field not found, popular search unlock skipped" }
        return@patch
    }
    val premiumField = runCatching { ::pixivPremiumFlag.field.apply { isAccessible = true } }.getOrNull()
    if (premiumField == null) {
        Logger.printInfo { "NexAlloy Pixiv: premium flag not found, popular search unlock skipped" }
        return@patch
    }

    // The adapter reads the flag once, at the top of the method, and either takes the
    // popular-tab shortcut or builds the regular fragments. Faking premium only around the
    // call therefore affects nothing but this branch; tab titles read the flag elsewhere and
    // keep their premium badge.
    var savedPremium = false
    var overrideActive = false
    pagerMethod.hookMethod {
        before { param ->
            val adapter = param.thisObject ?: return@before
            val state = runCatching { holderField.get(adapter) }.getOrNull() ?: return@before
            runCatching {
                savedPremium = premiumField.getBoolean(state)
                premiumField.setBoolean(state, true)
                overrideActive = true
            }
        }
        after {
            if (!overrideActive) return@after
            overrideActive = false
            val adapter = it.thisObject ?: return@after
            val state = runCatching { holderField.get(adapter) }.getOrNull() ?: return@after
            runCatching { premiumField.setBoolean(state, savedPremium) }
        }
    }
    XposedBridge.log("NexAlloy Pixiv: popular search tab premium check bypassed in the search pager")
}

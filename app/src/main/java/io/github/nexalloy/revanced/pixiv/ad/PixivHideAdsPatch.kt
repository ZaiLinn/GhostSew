package io.github.nexalloy.revanced.pixiv.ad

import android.app.Activity
import android.view.View
import de.robv.android.xposed.XposedBridge
import io.github.nexalloy.hookMethod
import io.github.nexalloy.patch
import io.github.nexalloy.revanced.pixiv.PixivAiWorkFlagger
import io.github.nexalloy.revanced.pixiv.PixivBrowseHistory
import io.github.nexalloy.revanced.pixiv.PixivDownloader
import io.github.nexalloy.revanced.pixiv.PixivEnhancedViewer
import io.github.nexalloy.revanced.pixiv.PixivNovelTextCopy
import io.github.nexalloy.revanced.pixiv.PixivOledTheme
import io.github.nexalloy.revanced.pixiv.PixivPopularSearchTrial
import io.github.nexalloy.revanced.pixiv.PixivPopularSearchUnlock
import io.github.nexalloy.revanced.pixiv.PixivPremiumUnlock
import io.github.nexalloy.revanced.pixiv.PixivSearchRanking
import io.github.nexalloy.revanced.pixiv.search.PixivUnlockPopularSort

val PixivHideAds = patch(
    name = "Hide ads",
    description = "Remove feed rectangle, manga/novel grid, related-works, bottom overlay banner " +
        "and interstitial ads, and keep the bottom bar flush at the screen bottom. " +
        "Adapted for Pixiv 6.205.0.",
) {
    // Returning false makes every ad surface behave as if the account were premium:
    // ad slots stop being inserted into lists and no ad view is created or attached.
    ::pixivAdGate.method.hookMethod {
        before { param -> param.result = false }
    }
    // The main layout places the bottom navigation above the overlay ad container.
    // Hiding the container keeps the bottom bar at the very bottom even if a
    // future build attaches something else to it.
    ::pixivMainOnCreate.method.hookMethod {
        after { param ->
            val activity = param.thisObject as Activity
            val id = activity.resources.getIdentifier("ad_container", "id", activity.packageName)
            if (id != 0) {
                (activity.findViewById(id) as? View)?.visibility = View.GONE
            }
        }
    }
    XposedBridge.log("GhostSew Pixiv: ad gate disabled (feed, grid, overlay, interstitial)")
}

val PixivPatches = arrayOf(
    PixivHideAds,
    PixivUnlockPopularSort,
    PixivAiWorkFlagger,
    PixivBrowseHistory,
    PixivDownloader,
    PixivEnhancedViewer,
    PixivNovelTextCopy,
    PixivOledTheme,
    PixivPopularSearchTrial,
    PixivPopularSearchUnlock,
    PixivPremiumUnlock,
    PixivSearchRanking,
)

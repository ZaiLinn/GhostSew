// Adapted from JoFSlash/morphe-patches (GPL-3.0): patches/imdb/ads/HideAdsPatch.kt
package io.github.nexalloy.revanced.imdb.ads

import app.morphe.extension.shared.Logger
import io.github.nexalloy.hookMethod
import io.github.nexalloy.patch
import io.github.nexalloy.revanced.imdb.shared.IMDB_TARGET_VERSION
import io.github.nexalloy.revanced.imdb.shared.hookReturnEarly
import io.github.nexalloy.revanced.imdb.shared.imdbMethod

val ImdbHideAds = patch(
    name = "Hide ads",
    description = "Hides IMDb's own \"Sponsored\" banners (home screen, title pages, search and the " +
        "video feed) and the video ads before trailers, and doesn't start the ad networks (Amazon " +
        "Publisher Services and Google Ad Manager). IMDb is free with no paid ad-removal tier, so " +
        "nothing you pay for is unlocked. Adapted for IMDb 9.3.7.109370600.",
    prewarmDexKit = false,
    supportedVersions = setOf(IMDB_TARGET_VERSION),
) {

    // init() (called from ConsumerSpecificApplicationInitializer.doNowOnThisThread) runs
    // AdRegistration.getInstance (Amazon Publisher Services) and the coroutine that calls
    // MobileAds.initialize (Google Mobile Ads). Returning at once starts neither SDK, so
    // nothing bids, loads or renders an ad.
    imdbMethod("com.imdb.advertising.AmazonAdInitter", "init")?.hookReturnEarly()

    // Render safety-net: updateThirdPartyAdsEligibility(Boolean) is the only writer of the
    // thirdPartyAdsEligible field, fed by the server's GraphQL ThirdPartyAdsEligibilityQuery.
    // Skipping it pins the field at its default false, so getGoogleAdFlow() takes the app's
    // own "ads not active" branch and returns null for every slot. MultiSourceAdRequest
    // already skips null flows, so no ad view is ever built - the code path the stock app
    // runs whenever the server disables ads.
    imdbMethod(
        "com.imdb.advertising.amazonpublisherservice.AmazonPublisherServiceCoordinator",
        "updateThirdPartyAdsEligibility",
    )?.hookReturnEarly()

    // IMDb's own ads come from the GraphQL DisplayAdsForApp query, not the ad networks. The
    // consumer data service runs it; answer it with the host's own empty flow, as the IMDbPro
    // one (ProIMDbAdsZukoDataService) does, so every page gets the "no ads" data it handles.
    val displayAdsForApp =
        imdbMethod("com.imdb.advertising.network.ConsumerIMDbAdsZukoDataService", "displayAdsForApp")
    if (displayAdsForApp != null) {
        val emptyFlow = runCatching {
            classLoader.loadClass("kotlinx.coroutines.flow.FlowKt").getDeclaredMethod("emptyFlow")
        }.getOrElse {
            Logger.printInfo({ "IMDb: FlowKt.emptyFlow not found, ads query stays unhooked" }, it as? Exception)
            null
        }
        if (emptyFlow != null) {
            displayAdsForApp.hookMethod {
                before { param -> param.result = emptyFlow.invoke(null) }
            }
        }
    }

    // Video ads before a trailer: ask for the video without its preroll. The build patch sets
    // register p3 to 0 before the body runs; for an instance method p0 is `this`, so p3 is the
    // third declared parameter, for a static method the fourth.
    val videoPlayback = imdbMethod("com.imdb.advertising.network.IMDbAdsDataService", "videoPlayback")
    if (videoPlayback != null) {
        val isStatic = java.lang.reflect.Modifier.isStatic(videoPlayback.modifiers)
        val flagIndex = if (isStatic) 3 else 2
        val flagType = videoPlayback.parameterTypes.getOrNull(flagIndex)
        when (flagType) {
            java.lang.Boolean.TYPE ->
                videoPlayback.hookMethod {
                    before { it.args[flagIndex] = false }
                }
            java.lang.Integer.TYPE ->
                videoPlayback.hookMethod {
                    before { it.args[flagIndex] = 0 }
                }
            else ->
                Logger.printInfo {
                    "IMDb: videoPlayback p3 is $flagType, preroll switch skipped"
                }
        }
    }
}

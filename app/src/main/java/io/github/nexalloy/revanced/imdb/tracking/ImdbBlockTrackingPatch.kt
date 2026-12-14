// Adapted from JoFSlash/morphe-patches (GPL-3.0): patches/imdb/tracking/BlockTrackingPatch.kt
package io.github.nexalloy.revanced.imdb.tracking

import io.github.nexalloy.patch
import io.github.nexalloy.revanced.imdb.shared.IMDB_TARGET_VERSION
import io.github.nexalloy.revanced.imdb.shared.hookReturnEarly
import io.github.nexalloy.revanced.imdb.shared.hookReturnUnit
import io.github.nexalloy.revanced.imdb.shared.imdbMethod

val ImdbBlockTracking = patch(
    name = "Block tracking",
    description = "Stops the third-party trackers: comScore audience measurement, Branch " +
        "attribution, the AWS Pinpoint analytics and endpoint SDK, the Amazon clickstream and the " +
        "Play install-referrer lookup. Push notifications still come through Braze. Browsing, " +
        "search and your watchlist aren't touched. Adapted for IMDb 9.3.7.109370600.",
    prewarmDexKit = false,
    supportedVersions = setOf(IMDB_TARGET_VERSION),
) {

    // comScore: nothing is registered or started.
    imdbMethod("com.imdb.mobile.metrics.Comscore", "notifyStart")?.hookReturnEarly()

    // Branch deep-link + install attribution: the suspend session-init completes with Unit at
    // once, so no Branch session starts.
    imdbMethod("com.imdb.mobile.metrics.BranchInjectable", "initSessionWhenSafe")
        ?.hookReturnUnit(classLoader)

    // AWS Pinpoint: isActive() -> false is the app's own "Pinpoint disabled" switch, so the
    // constructor coroutine skips awsMobileClient.get() and updatePinpointUserId (no
    // AWSMobileClient, no PinpointManager, no TargetingClient endpoint loop), and every public
    // Pinpoint method behind the same guard becomes a no-op. Push goes through Braze (over
    // FCM), which is separate and untouched.
    imdbMethod("com.imdb.mobile.notifications.PinpointCoordinator", "isActive")?.hookReturnEarly()

    // getDeviceToken() and getEndpointId() aren't behind isActive(); returning null from the
    // (private) getPinpointManager() stops those paths from building the SDK too. Every
    // internal caller already null-checks it.
    imdbMethod("com.imdb.mobile.notifications.PinpointCoordinator", "getPinpointManager")?.hookReturnEarly()

    // Belt-and-braces: the first-launch analytics event and the subscription-metrics report
    // (the latter via Amazon Pmet, independent of the Pinpoint SDK) are not sent either.
    imdbMethod("com.imdb.mobile.notifications.PinpointEventCoordinator", "firstLaunch")?.hookReturnEarly()
    imdbMethod("com.imdb.mobile.notifications.PinpointCoordinator", "reportSubscriptionMetrics")?.hookReturnEarly()

    // Amazon clickstream: nothing is added to the buffer (it would grow for as long as the
    // app runs, as nothing sends it), and the periodic send never starts.
    imdbMethod("com.imdb.mobile.metrics.ClickStreamBufferImpl", "add")?.hookReturnEarly()
    imdbMethod("com.imdb.mobile.imdbloggingsystem.tr.ClickstreamTimer", "start")?.hookReturnEarly()

    // Install referrer: the Play referrer is never read or sent to the clickstream.
    imdbMethod("com.imdb.mobile.metrics.InstallReferrerRetriever", "retrieve")?.hookReturnEarly()
}

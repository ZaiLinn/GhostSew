// Adapted from browzomje/browzomje-patches (GPL-3.0):
// patches/src/main/kotlin/app/browzomje/patches/easysudoku/privacy/tracking/DisableTrackingPatch.kt
package io.github.nexalloy.revanced.sudoku.privacy.tracking

import app.morphe.extension.shared.Logger
import de.robv.android.xposed.XC_MethodReplacement
import io.github.nexalloy.patch
import io.github.nexalloy.revanced.sudoku.shared.SUDOKU_TARGET_VERSION

val SudokuDisableTracking = patch(
    name = "Disable tracking",
    description = "Hands out an empty Google Advertising ID with \"limit ad tracking\" turned " +
        "on, and stops AppsFlyer from sending install attribution and events. The game keeps " +
        "working normally: nothing in it waits for attribution data. Adapted for Easy Sudoku " +
        "5.87.0.",
    supportedVersions = setOf(SUDOKU_TARGET_VERSION),
) {

    // Empty GAID + "limit ad tracking" on. Returning an empty string instead of null is
    // deliberate: plenty of SDKs call id.equals(...) without a null check and would crash —
    // the same trade-off as the namesake Pinterest patch.
    AdvertisingIdGetIdFingerprint.hookMethod(XC_MethodReplacement.returnConstant(""))
    Logger.printInfo { "Sudoku: advertising ID emptied" }

    AdvertisingIdLimitTrackingFingerprint.hookMethod(XC_MethodReplacement.returnConstant(true))
    Logger.printInfo { "Sudoku: limit ad tracking forced on" }

    // AppsFlyer: `start()` is stopped, not `init()`. `init()` only configures the object while
    // the SDK's base class keeps queueing events until the module reports ready — blocking the
    // init would leave that queue growing forever. Stopping `start()` keeps the SDK alive and
    // mute, which is what is needed. Upstream treats a miss as optional (methodOrNull): the
    // advertising ID is still neutralized, so log and continue instead of failing the patch.
    runCatching {
        AppsFlyerStartFingerprint.hookMethod(XC_MethodReplacement.DO_NOTHING)
        Logger.printInfo { "Sudoku: AppsFlyer never starts sending" }
    }.onFailure {
        Logger.printInfo({ "Sudoku: AppsFlyer start() not found; attribution and event tracking stay active, the advertising ID is still neutralized" }, it as? Exception)
    }
}

// Adapted from browzomje/browzomje-patches (GPL-3.0):
// patches/src/main/kotlin/app/browzomje/patches/easysudoku/ads/remove_ads/RemoveAdsPatch.kt
package io.github.nexalloy.revanced.sudoku.ads.removeads

import app.morphe.extension.shared.Logger
import de.robv.android.xposed.XC_MethodReplacement
import io.github.nexalloy.patch
import io.github.nexalloy.revanced.sudoku.shared.SUDOKU_TARGET_VERSION

/**
 * Runtime translation of the build-time stubs: every "replace the method body with `return
 * const`" becomes a constant-returning method replacement — no signature changes, so the ~45
 * callers keep working without knowing anything changed, exactly like the upstream bytecode
 * patch.
 */
val SudokuRemoveAds = patch(
    name = "Remove ads",
    description = "Turns off every ad Easy Sudoku shows: the home banner, the interstitials " +
        "between puzzles, the app-open ad and all the background preloading. It works by telling " +
        "the game its own \"ads removed\" purchase is already active, which also unlocks the Fun, " +
        "Ice and Killer Sudoku modes that are otherwise gated behind watching ads. Keep " +
        "\"Instant rewards\" enabled too, or the \"watch an ad for a hint\" buttons stop giving " +
        "anything. Adapted for Easy Sudoku 5.87.0.",
    supportedVersions = setOf(SUDOKU_TARGET_VERSION),
) {

    // 1) The main switch: "ads already removed". Banner, interstitials, app-open ad,
    //    preloading and the extra-mode unlocks all pass through here.
    AdFreeStateFingerprint.hookMethod(XC_MethodReplacement.returnConstant(true))
    Logger.printInfo { "Sudoku: IapHelper ad-free state forced to true" }

    // 2) The same state read through the service locator (covers the startup window before
    //    the IapHelper is registered, when the app-open ad path runs).
    AdUtilIsAdFreeFingerprint.hookMethod(XC_MethodReplacement.returnConstant(true))
    Logger.printInfo { "Sudoku: AdUtil ad-free state forced to true" }

    // 3) Safety net for interstitials: unconditional "no". Callers already treat false as
    //    "nothing to show" and continue with the game — the same branch the app takes with no
    //    network. Upstream treats this one as optional (methodOrNull), so a miss is logged and
    //    skipped instead of failing the patch.
    runCatching {
        AdUtilShouldShowInterstitialFingerprint.hookMethod(XC_MethodReplacement.returnConstant(false))
    }.onFailure {
        Logger.printInfo({ "Sudoku: interstitial gate not found; interstitials are still blocked by the ad-free state" }, it as? Exception)
    }

    // 4) The game-screen banner loader. Already covered by the ad-free state; stubbing it keeps
    //    the container from being touched at all. The freed strip is reclaimed by
    //    "Reclaim ad banner space".
    runCatching {
        AdUtilShowBannerFingerprint.hookMethod(XC_MethodReplacement.DO_NOTHING)
    }.onFailure {
        Logger.printInfo({ "Sudoku: banner loader not found; the banner is still blocked by the ad-free state" }, it as? Exception)
    }
}

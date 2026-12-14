// Adapted from browzomje/browzomje-patches (GPL-3.0):
// patches/src/main/kotlin/app/browzomje/patches/easysudoku/ads/disable_ad_sdk/DisableAdSdkPatch.kt
package io.github.nexalloy.revanced.sudoku.ads.disableadsdk

import app.morphe.extension.shared.Logger
import de.robv.android.xposed.XC_MethodReplacement
import io.github.nexalloy.patch
import io.github.nexalloy.revanced.sudoku.shared.SUDOKU_TARGET_VERSION

/**
 * Build-time: the method body is replaced with `return-void`. Runtime equivalent: the method
 * is replaced with DO_NOTHING, so it returns at once and the mediation stack never
 * initialises. A deliberate side effect (kept from upstream): the "ad init success" callback
 * never fires, so no start-up preloading starts either.
 */
val SudokuDisableAdSdk = patch(
    name = "Disable ad SDK",
    description = "Skips the game's AppLovin MAX mediation initialization and the ad preloading " +
        "it triggers. Use with \"Remove ads\" to suppress the game's regular ad placements. " +
        "Adapted for Easy Sudoku 5.87.0.",
    supportedVersions = setOf(SUDOKU_TARGET_VERSION),
) {

    AdModuleInitFingerprint.hookMethod(XC_MethodReplacement.DO_NOTHING)
    Logger.printInfo { "Sudoku: ad mediation stack never initialises" }
}

// Adapted from browzomje/browzomje-patches (GPL-3.0):
// patches/src/main/kotlin/app/browzomje/patches/easysudoku/ads/instant_rewards/InstantRewardsPatch.kt
// and extensions/extension/src/main/java/app/browzomje/extension/easysudoku/EasySudokuRewards.java
package io.github.nexalloy.revanced.sudoku.ads.instantrewards

import android.os.Handler
import android.os.Looper
import app.morphe.extension.shared.Logger
import io.github.nexalloy.patch
import io.github.nexalloy.revanced.sudoku.shared.SUDOKU_TARGET_VERSION
import java.lang.reflect.Method

/**
 * "Watch an ad for a reward" buttons: the hooked method would show a rewarded video and the
 * reward arrives through the listener callbacks. With "Remove ads" forcing the ad-free state,
 * the original method returns false ("no video available") and nothing is ever granted — that
 * is why this patch must stay enabled alongside it.
 *
 * Runtime translation of the upstream injection (`grantRewardInstantly(placement, listener)`
 * + `return true` at the head of the method): a before-hook replays, on the listener, the same
 * callback sequence a fully watched video would produce and forces the boolean result to
 * `true` ("the ad started"), so the caller never shows the "no video available" dialog.
 *
 * The callback names are obfuscated and drifted 5.70 -> 5.87: vc.k had d (onAdShow),
 * f (onRewarded), b (onAdClose); jd.l has e, g, b. The 5.87 sequence below is not a guess — it
 * is exactly what the app's own DebugAdBlockMode "debug ad" path of this very method calls
 * (`lVar.e("debug"); lVar.g("debug"); lVar.b("debug");`), i.e. the app's built-in
 * grant-the-reward-instantly implementation. A name that cannot be found is logged as a
 * warning (the symptom of another obfuscation drift) and the remaining callbacks still run.
 */
private val CALLBACK_SEQUENCE = arrayOf("e", "g", "b")

/**
 * The callbacks touch dialogs and views, so they must run on the UI thread, and they are
 * delayed so the hooked method returns `true` before "the ad finished" arrives — delivering
 * synchronously would grant the reward before the game has registered that an ad started.
 * Both values are fixed defaults taken from the upstream extension (no user-selectable
 * options; this port has no patch UI).
 */
private const val CALLBACK_DELAY_MS = 120L

private val mainHandler = Handler(Looper.getMainLooper())

private fun grantRewardInstantly(placement: String?, listener: Any?) {
    if (listener == null) {
        // Not an error: the reload path calls the show method with nobody to notify.
        Logger.printInfo { "Sudoku: no listener for placement '$placement': nothing to grant" }
        return
    }
    Logger.printInfo { "Sudoku: granting '$placement' via ${listener.javaClass.name}" }
    mainHandler.postDelayed({ fireCallbacks(placement, listener) }, CALLBACK_DELAY_MS)
}

private fun fireCallbacks(placement: String?, listener: Any) {
    for (name in CALLBACK_SEQUENCE) {
        val method: Method = try {
            listener.javaClass.getMethod(name, String::class.java)
        } catch (e: NoSuchMethodException) {
            Logger.printInfo({ "Sudoku: callback '$name(String)' not found on ${listener.javaClass.name} — obfuscated names changed again?" }, e)
            continue
        }
        try {
            // The concrete listener is often a package-private anonymous class: without this
            // the invoke would fail with IllegalAccessException even for public methods.
            method.isAccessible = true
            method.invoke(listener, placement)
        } catch (t: Throwable) {
            Logger.printException({ "Sudoku: callback '$name' failed for placement '$placement'" }, t)
        }
    }
}

val SudokuInstantRewards = patch(
    name = "Instant rewards",
    description = "Grants the reward of every \"watch an ad\" button — hints, streak repairs, " +
        "extra puzzles — immediately, without playing a video. This is what keeps those buttons " +
        "working once \"Remove ads\" is enabled: without it the game believes no video is " +
        "available and hands out nothing. Adapted for Easy Sudoku 5.87.0.",
    supportedVersions = setOf(SUDOKU_TARGET_VERSION),
) {

    RewardedAdShowFingerprint.hookMethod {
        before { param ->
            // (Context context, String placement, String from, String scene, jd.l listener)
            grantRewardInstantly(param.args[1] as? String, param.args[4])
            // `true` = "the ad started": the answer the caller (RewardAdHelper) expects not to
            // show the "no video available" dialog. Setting the result skips the original body.
            param.result = true
        }
    }
    Logger.printInfo { "Sudoku: rewarded ad short-circuited, reward granted directly" }
}

/*
 * Ported from /tmp/port-review/Pixiv-Patched (Piracola, GPL-3.0):
 *   patches/src/main/kotlin/app/morphe/patches/pixiv/premium/PixivPremiumPatch.kt
 *
 * The original build-time patch overwrote the isPremium getters and mute limits with
 * smali constants; this runtime port hooks the same members and forces the return
 * values (or the constructor argument). Pure toggle, no settings UI.
 *
 * Verified against the Pixiv 6.205.0 jadx dump (the source patch targeted 6.202/6.203):
 *  - jp.pxv.android.domain.auth.entity.OAuthUser.m0()Z        -> isPremium getter
 *  - jp.pxv.android.data.userstate.remote.dto.ProfileApiModel.f()Z -> isPremium getter
 *  - jp.pxv.android.domain.commonentity.PixivProfile.<init>   -> 22 parameters, the
 *    20th (args[19]) is isPremium and the 21st (args[20]) the custom-profile-image
 *    flag, just like the 6.203.0 constructor tail the source patch patched (p20).
 *  - jp.pxv.android.data.mute.remote.dto.MuteSettingResponse.a()I -> mute limit count
 *  - jp.pxv.android.data.mute.remote.dto.MuteLimitForTextApiModel.a()I / b()I
 *    -> mute limit if no premium / if premium
 */

package io.github.nexalloy.revanced.pixiv

import app.morphe.extension.shared.Logger
import de.robv.android.xposed.XposedBridge
import io.github.nexalloy.hookMethod
import io.github.nexalloy.patch

private const val PIXIV_PREMIUM_TARGET_VERSION = "6.205.0"

/** The source patch raised every mute limit to 0x270f (9999). */
private const val MUTE_LIMIT = 0x270f

private fun premiumLogFailure(tag: String, t: Throwable) {
    Logger.printException({ "NexAlloy Pixiv: premium unlock $tag" }, (t as? Exception) ?: Exception(t))
}

val PixivPremiumUnlock = patch(
    name = "Premium unlock",
    description = "Emulates client-side Pixiv Premium membership (OAuth user, profile API " +
        "model and profile entity) and raises the mute list limits to 9999. Server-side " +
        "premium features are not unlocked. Adapted for Pixiv 6.205.0.",
    use = false,
    prewarmDexKit = false,
) {
    val versionName = runCatching {
        installedVersionName
    }.getOrNull()
    if (versionName != PIXIV_PREMIUM_TARGET_VERSION) {
        Logger.printInfo {
            "NexAlloy Pixiv: premium unlock binds 6.205.0 anchors only, " +
                "skipping (installed ${versionName ?: "unknown"})"
        }
        return@patch
    }

    // OAuthUser.isPremium (m0 on 6.205.0).
    runCatching {
        val method = classLoader.loadClass("jp.pxv.android.domain.auth.entity.OAuthUser")
            .getDeclaredMethod("m0")
        check(method.returnType == java.lang.Boolean.TYPE) { "m0 is not a boolean getter" }
        method.hookMethod {
            before { param -> param.result = true }
        }
    }.onFailure { premiumLogFailure("OAuthUser.m0 hook failed", it) }

    // ProfileApiModel.isPremium (f on 6.205.0).
    runCatching {
        val method = classLoader.loadClass("jp.pxv.android.data.userstate.remote.dto.ProfileApiModel")
            .getDeclaredMethod("f")
        check(method.returnType == java.lang.Boolean.TYPE) { "f is not a boolean getter" }
        method.hookMethod {
            before { param -> param.result = true }
        }
    }.onFailure { premiumLogFailure("ProfileApiModel.f hook failed", it) }

    // PixivProfile constructor: the source patch wrote const/16 p20, 0x1 into the
    // 22-parameter constructor tail; here the same argument is forced before the
    // original body runs.
    runCatching {
        val constructor = classLoader.loadClass("jp.pxv.android.domain.commonentity.PixivProfile")
            .constructors.singleOrNull { it.parameterTypes.size == 22 }
        check(constructor != null) { "22-parameter constructor not found" }
        check(constructor.parameterTypes[19] == java.lang.Boolean.TYPE) { "arg 19 is not boolean" }
        check(constructor.parameterTypes[20] == java.lang.Boolean.TYPE) { "arg 20 is not boolean" }
        check(constructor.parameterTypes[21].name.endsWith("Badge")) { "arg 21 is not Badge" }
        constructor.hookMethod {
            before { param -> param.args[19] = java.lang.Boolean.TRUE }
        }
    }.onFailure { premiumLogFailure("PixivProfile constructor hook failed", it) }

    // MuteSettingResponse.muteLimitCount (a on 6.205.0).
    runCatching {
        val method = classLoader.loadClass("jp.pxv.android.data.mute.remote.dto.MuteSettingResponse")
            .getDeclaredMethod("a")
        check(method.returnType == Integer.TYPE) { "a is not an int getter" }
        method.hookMethod {
            before { param -> param.result = MUTE_LIMIT }
        }
    }.onFailure { premiumLogFailure("MuteSettingResponse.a hook failed", it) }

    // MuteLimitForTextApiModel: both the non-premium and premium text limits (a/b on 6.205.0).
    runCatching {
        val cls = classLoader.loadClass("jp.pxv.android.data.mute.remote.dto.MuteLimitForTextApiModel")
        for (name in listOf("a", "b")) {
            val method = cls.getDeclaredMethod(name)
            check(method.returnType == Integer.TYPE) { "$name is not an int getter" }
            method.hookMethod {
                before { param -> param.result = MUTE_LIMIT }
            }
        }
    }.onFailure { premiumLogFailure("MuteLimitForTextApiModel hook failed", it) }

    XposedBridge.log("NexAlloy Pixiv: premium unlock enabled (client-side premium, mute limit 9999)")
}

// Adapted from arandomhooman/hoomans-morphe-patches (GPL-3.0):
// patches/src/main/kotlin/hooman/morphe/patches/tumblr/premium/EnablePremiumUiPatch.kt
package io.github.nexalloy.revanced.tumblr

import de.robv.android.xposed.XC_MethodReplacement.returnConstant
import de.robv.android.xposed.XposedBridge
import io.github.nexalloy.morphe.Fingerprint
import io.github.nexalloy.patch

// com.tumblr.UserInfo.G(): the static no-arg ()Z reading the cached
// "pref_is_premium_user" pref that gates the premium badge and the premium settings
// entry on 47.3.0.110 (45.8 equivalent: UserInfo.C()). The class is unobfuscated; pin
// the method by shape plus the pref string it reads, like upstream. Forcing it true
// only fakes the client-side look; nothing on Tumblr's servers changes.
internal object TumblrPremiumUserPref : Fingerprint(
    definingClass = "Lcom/tumblr/UserInfo;",
    isStatic = true,
    returnType = "Z",
    parameters = emptyList(),
    strings = listOf("pref_is_premium_user"),
)

val TumblrEnablePremiumUi = patch(
    name = "Enable premium UI",
    use = false,
    description = "Turns on the cosmetic Tumblr Premium look: the premium badge and the " +
        "premium settings entry. This only changes how the app looks on your device. " +
        "It does not buy or unlock anything on Tumblr's side, so ad-free, the badge on " +
        "your blog, and anything the server checks still need a real subscription. " +
        "Use \"Hide ads\" for an actually ad-free feed. Binds Tumblr $SUPPORTED_TUMBLR_VERSION.",
    supportedVersions = setOf(SUPPORTED_TUMBLR_VERSION),
) {
    runCatching {
        TumblrPremiumUserPref.hookMethod(returnConstant(true))
        XposedBridge.log("NexAlloy Tumblr: premium UI enabled (cosmetic only)")
    }.onFailure {
        XposedBridge.log(
            "NexAlloy Tumblr: Enable premium UI skipped " +
                "(${it.javaClass.simpleName}: ${it.message})"
        )
    }
}

// Adapted from arandomhooman/hoomans-morphe-patches (GPL-3.0):
// patches/src/main/kotlin/hooman/morphe/patches/tumblr/annoyances/adfree/DisableAdFreeBannerPatch.kt
// Shared feature-flag machinery adapted from patches/src/main/kotlin/hooman/morphe/patches/tumblr/featureflags/OverrideFeatureFlagsPatch.kt
package io.github.nexalloy.revanced.tumblr

import app.morphe.extension.shared.Logger
import de.robv.android.xposed.XposedBridge
import io.github.nexalloy.PatchExecutor
import io.github.nexalloy.morphe.AccessFlags
import io.github.nexalloy.morphe.Fingerprint
import io.github.nexalloy.patch
import java.util.concurrent.atomic.AtomicBoolean

/** Tumblr release the obfuscated bindings in these patches were verified against. */
internal const val SUPPORTED_TUMBLR_VERSION = "47.3.0.110"

/**
 * nm5.c(jo8, boolean): the raw feature-flag value getter of 47.3.0.110 (45.8 equivalent:
 * wz.b.d(Feature, boolean)). Every boolean A/B read funnels through this method
 * (jo8.b.e/d/f/g -> nm5.d -> c), so one hook serves every flag-based patch. The
 * returned value is the "true"/"false" config string the caller compares against the
 * feature's default bucket, mirroring the upstream build-time override values.
 */
internal object TumblrFeatureValueGetter : Fingerprint(
    definingClass = "Lnm5;",
    name = "c",
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "Ljava/lang/String;",
    parameters = listOf("Ljo8;", "Z"),
)

/**
 * Skips a patch when the host is not the release its obfuscated bindings were derived
 * from, instead of resolving fingerprints against drifted names.
 */
internal fun PatchExecutor.isSupportedTumblrVersion(patchLabel: String): Boolean {
    val versionName = installedVersionName
    if (versionName == SUPPORTED_TUMBLR_VERSION) return true
    Logger.printInfo {
        "NexAlloy Tumblr: $patchLabel binds $SUPPORTED_TUMBLR_VERSION only, skipping (installed $versionName)"
    }
    return false
}

/**
 * Forces a Tumblr A/B feature flag. [flag] is the lowerCamelCase `Feature.toString()`
 * form (e.g. "adFreeCtaBanner" for AD_FREE_CTA_BANNER). Each flag patch installs its
 * own callback on the shared getter, so enabling one patch never forces another's flag.
 */
internal fun PatchExecutor.forceTumblrFeatureFlag(patchLabel: String, flag: String, enabled: Boolean) {
    runCatching {
        val forced = AtomicBoolean()
        TumblrFeatureValueGetter.hookMethod {
            before { param ->
                if ((param.args[0] as? Enum<*>)?.toString() != flag) return@before
                param.result = if (enabled) "true" else "false"
                if (forced.compareAndSet(false, true)) {
                    XposedBridge.log("NexAlloy Tumblr: $patchLabel forces feature flag $flag=$enabled")
                }
            }
        }
    }.onFailure {
        XposedBridge.log(
            "NexAlloy Tumblr: $patchLabel skipped (${it.javaClass.simpleName}: ${it.message})"
        )
    }
}

// AD_FREE_CTA_BANNER ("Whether or not to show ad free prompt"): the frog banner that
// prompts the user to buy Tumblr Ad-Free. The flag name is unchanged from 45.8; its
// 47.3.0.110 consumer is TabbedDashboardHostFragment via jo8.Companion.d.
val TumblrDisableAdFreeBanner = patch(
    name = "Disable ad-free banner",
    description = "Hides the banner with the frog that prompts you to buy Tumblr Ad-Free. " +
        "Binds Tumblr $SUPPORTED_TUMBLR_VERSION.",
) {
    if (isSupportedTumblrVersion("Disable ad-free banner")) {
        forceTumblrFeatureFlag("Disable ad-free banner", "adFreeCtaBanner", false)
    }
}

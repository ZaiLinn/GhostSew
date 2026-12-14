// Adapted from arandomhooman/hoomans-morphe-patches (GPL-3.0):
// patches/src/main/kotlin/hooman/morphe/patches/tumblr/annoyances/popups/DisableGiftMessagePopupPatch.kt
// and its Fingerprints.kt (itself ported from ReVanced's Tumblr patches).
package io.github.nexalloy.revanced.tumblr

import de.robv.android.xposed.XposedBridge
import io.github.nexalloy.morphe.AccessFlags
import io.github.nexalloy.morphe.Fingerprint
import io.github.nexalloy.patch

// ut9.h(Activity, View, float, OnClickListener): builds and shows the gift-message
// popup that suggests buying a TumblrMart item for someone on 47.3.0.110 (45.8
// equivalent: vh0.k4.h). Of the three null-check strings upstream pinned, only
// "textMessage" survives; the exact parameter shape plus the string pins the method.
internal object TumblrGiftMessagePopup : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf(
        "Landroid/app/Activity;",
        "Landroid/view/View;",
        "F",
        "Landroid/view/View\$OnClickListener;",
    ),
    strings = listOf("textMessage"),
)

val TumblrDisableGiftPopup = patch(
    name = "Disable gift message popup",
    description = "Stops the popup that suggests buying TumblrMart items for other people. " +
        "Binds Tumblr $SUPPORTED_TUMBLR_VERSION.",
    supportedVersions = setOf(SUPPORTED_TUMBLR_VERSION),
) {
    runCatching {
        // The method is void, so an early return (null result) suppresses the popup
        // before it is inflated or shown, mirroring the upstream return-void injection.
        TumblrGiftMessagePopup.hookMethod { before { it.result = null } }
        XposedBridge.log("NexAlloy Tumblr: gift message popup disabled")
    }.onFailure {
        XposedBridge.log(
            "NexAlloy Tumblr: Disable gift message popup skipped " +
                "(${it.javaClass.simpleName}: ${it.message})"
        )
    }
}

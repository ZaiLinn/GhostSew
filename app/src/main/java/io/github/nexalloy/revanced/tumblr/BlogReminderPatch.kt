// Adapted from arandomhooman/hoomans-morphe-patches (GPL-3.0):
// patches/src/main/kotlin/hooman/morphe/patches/tumblr/annoyances/notifications/DisableBlogNotificationReminderPatch.kt
// and its Fingerprints.kt (itself ported from ReVanced's Tumblr patches).
package io.github.nexalloy.revanced.tumblr

import de.robv.android.xposed.XC_MethodReplacement.returnConstant
import de.robv.android.xposed.XposedBridge
import io.github.nexalloy.morphe.Fingerprint
import io.github.nexalloy.patch

// hu2.l(): the BlogNotifyCtaDialog "isEnabled" check on 47.3.0.110 (45.8 equivalent:
// vh0.z0.l()). The dialog asks whether you want to enable notifications for a blog and
// reappears on later visits. Forcing this false keeps it from ever showing; pin by the
// two log/pref strings unique to the check.
internal object TumblrBlogNotifyEnabled : Fingerprint(
    isStatic = true,
    returnType = "Z",
    parameters = emptyList(),
    strings = listOf("isEnabled --> ", "blog_notify_enabled"),
)

val TumblrDisableBlogReminder = patch(
    name = "Disable blog notification reminder",
    description = "Stops the reminder asking you to enable notifications for blogs you visit. " +
        "Binds Tumblr $SUPPORTED_TUMBLR_VERSION.",
    supportedVersions = setOf(SUPPORTED_TUMBLR_VERSION),
) {
    runCatching {
        // The method is a plain boolean check, so a constant false disables the dialog
        // without touching its counters or preferences.
        TumblrBlogNotifyEnabled.hookMethod(returnConstant(false))
        XposedBridge.log("NexAlloy Tumblr: blog notification reminder disabled")
    }.onFailure {
        XposedBridge.log(
            "NexAlloy Tumblr: Disable blog notification reminder skipped " +
                "(${it.javaClass.simpleName}: ${it.message})"
        )
    }
}

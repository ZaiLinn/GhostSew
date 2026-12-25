// Adapted from SysAdminDoc/HushGram (GPL-3.0): patches/.../instagram/misc/externalbrowser/OpenLinksExternallyPatch.kt
// and extensions/.../misc/ExternalBrowser.java (fork of Andrew Liang's morphe-patches, GPL-3.0).
// Runtime-hook port: the build-time smali branch after the super call becomes after-hooks on the
// browser activity's own onCreate/onNewIntent.
package io.github.nexalloy.revanced.instagram

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import app.morphe.extension.shared.Logger
import de.robv.android.xposed.XposedHelpers
import io.github.nexalloy.PatchExecutor
import io.github.nexalloy.hookMethod
import io.github.nexalloy.patch
import java.util.Locale

/**
 * Opens web links tapped in Instagram in the system browser instead of Instagram's in-app one,
 * without Instagram's l.instagram.com click tracker. Ads and Meta's own sites (Instagram,
 * Facebook, Messenger, Threads) still open in the app, and a link no other app can open still
 * opens in the in-app browser.
 *
 * The build-time patch injected a branch right after each lifecycle method's super call, before
 * the browser was built. A runtime hook cannot branch mid-method, so this port hooks the browser
 * activity's own onCreate(Bundle) and onNewIntent(Intent) *after* they run and redirects then,
 * finishing the activity: onCreate's finish happens before onStart/onResume, so the in-app browser
 * never becomes visible on the way in; onNewIntent's finishes the copy that was showing.
 *
 * The activity class name is kept by Instagram's manifest (not obfuscated); both lifecycle
 * methods are declared by the class itself on 457.0.0.55.73 (verified). A build that renames the
 * class or drops the declarations skips the patch, logged, and keeps the in-app browser.
 */
val InstagramOpenLinksExternally = patch(
    name = "Open links in external browser",
    description = "Opens web links you tap in your usual browser instead of Instagram's built-in " +
        "one, without Instagram's click tracker. Ads and Meta's own sites still open in the app.",
    use = true,
    prewarmDexKit = false,
) {
    val browserClass = runCatching { classLoader.loadClass(IN_APP_BROWSER_ACTIVITY) }.getOrNull()
        ?: return@patch Logger.printInfo {
            "NexAlloy IG external browser: $IN_APP_BROWSER_ACTIVITY not found, keeping the in-app browser"
        }

    val onCreate = XposedHelpers.findMethodExactIfExists(browserClass, "onCreate", Bundle::class.java)
        ?: return@patch Logger.printInfo {
            "NexAlloy IG external browser: onCreate(Bundle) not declared, keeping the in-app browser"
        }
    // The URL is the data of the launch intent; getIntent() answers it once the activity exists.
    onCreate.hookMethod {
        after { param ->
            val activity = param.thisObject as Activity
            redirect(activity, activity.intent)
        }
    }

    // The new URL comes in as the parameter; getIntent() would answer the previous link's intent.
    val onNewIntent = XposedHelpers.findMethodExactIfExists(browserClass, "onNewIntent", Intent::class.java)
    if (onNewIntent != null) {
        onNewIntent.hookMethod {
            after { param ->
                val activity = param.thisObject as Activity
                val intent = param.args[0] as? Intent ?: return@after
                redirect(activity, intent)
            }
        }
    } else {
        Logger.printInfo {
            "NexAlloy IG external browser: onNewIntent(Intent) not declared, only redirecting the first link"
        }
    }
}

/** Instagram's in-app browser activity, a name the manifest declares and Redex keeps. */
private const val IN_APP_BROWSER_ACTIVITY = "com.instagram.inappbrowser.fragments.BrowserLiteInMainProcessIGActivity"

/** The hosts that stay in the in-app browser: login, account linking, checkout and Meta's own pages need its JavaScript bridges. */
private val INTERNAL_HOSTS = arrayOf(
    "instagram.com", "instagr.am", "ig.me",
    "facebook.com", "fb.com", "fb.me", "fb.watch",
    "messenger.com", "meta.com", "threads.net", "threads.com",
)

/** The extra Instagram's browser launchers put the link's context in, and the ad launcher's context class. */
private const val IAB_CONTEXT_EXTRA = "EXTRA_IAB_CONTEXT"
private const val ADS_CONTEXT_CLASS = "com.facebook.browser.iabcontext.IABAdsContext"

/**
 * Gives the URL of [intent] to the system browser and closes the in-app browser. Answers true when
 * the link went out; false when it must stay in the app (no URL, no web scheme, an ad's link, a
 * Meta site, or no browser took it). Never throws to the host.
 */
private fun redirect(activity: Activity, intent: Intent?): Boolean {
    if (intent == null) return false
    return try {
        val uri = intent.data ?: return false
        if (!LinkSanitizeLinkCleaner.isWebScheme(uri.scheme) || isAdLink(activity, intent)) return false

        // A link in a bio or a caption comes wrapped in Instagram's click tracker; the page goes
        // out and the tracker doesn't, so the browser makes one request and not two.
        val target = LinkSanitizeLinkCleaner.unwrapShims(uri)
        if (isInternal(target.host)) return false
        // Same cleaning pipeline SanitizeSharingLinks uses: unwrap shims and drop fbclid/utm keys.
        val cleanedUrl = LinkSanitizeLinkCleaner.externalBrowserTarget(target.toString()) ?: return false
        val cleaned = Uri.parse(cleanedUrl)
        if (!LinkSanitizeLinkCleaner.isWebScheme(cleaned.scheme)) return false

        val view = Intent(Intent.ACTION_VIEW, cleaned)
        // Only an app that declares it opens web links takes it, as for any link from an app.
        view.addCategory(Intent.CATEGORY_BROWSABLE)
        // The in-app browser closes, thus the link needs a task of its own to live in.
        view.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            activity.startActivity(view)
        } catch (t: Throwable) {
            // ActivityNotFoundException (no browser) or SecurityException (target refused): leave
            // the link to Instagram and do not lose it.
            Logger.printException({ "NexAlloy IG external browser: no browser took the link" }, t)
            return false
        }
        activity.finish()
        true
    } catch (t: Throwable) {
        Logger.printException({ "NexAlloy IG external browser: redirect failed" }, t)
        false
    }
}

/**
 * Whether Instagram opened the link for an ad, which stays in the app. A link with no context of
 * its own takes the context of the page it was followed from, so the browser's own intent is
 * checked too. Extras that can't be read count as an ad, so the link stays where Instagram put it.
 */
@Suppress("DEPRECATION")
private fun isAdLink(activity: Activity, intent: Intent): Boolean {
    return try {
        val fromIntent: android.os.Parcelable? = intent.getParcelableExtra(IAB_CONTEXT_EXTRA)
        val context: android.os.Parcelable? =
            fromIntent ?: activity.intent?.getParcelableExtra(IAB_CONTEXT_EXTRA)
        if (context == null) return false
        var type: Class<*>? = context.javaClass
        while (type != null) {
            if (type.name == ADS_CONTEXT_CLASS) return true
            type = type.superclass
        }
        false
    } catch (t: Throwable) {
        Logger.printException({ "NexAlloy IG external browser: link context read failed" }, t)
        true
    }
}

/** Whether [host] is one of [INTERNAL_HOSTS], or a subdomain of one. */
private fun isInternal(host: String?): Boolean {
    if (host == null) return false
    val lower = host.lowercase(Locale.ROOT)
    val trimmed = if (lower.endsWith(".")) lower.substring(0, lower.length - 1) else lower
    return INTERNAL_HOSTS.any { trimmed == it || trimmed.endsWith(".$it") }
}

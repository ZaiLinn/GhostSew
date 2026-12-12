// Adapted from SysAdminDoc/HushThreads (GPL-3.0):
// patches/src/main/kotlin/app/morphe/patches/threads/misc/externalbrowser/OpenLinksExternallyPatch.kt
// + DirectBrowserCallers.kt
// + extensions/threads/src/main/java/app/morphe/extension/hushthreads/misc/ExternalBrowser.java
// and LinkCleaner.java (forks of Hushfacebook, GPL-3.0, and Andrew Liang's morphe-patches).
// (runtime-hook port: the extension call injected first thing in Threads' browser launcher becomes
// a before-hook that skips the launcher when the link went out; the two ad sites the build patch
// reached with register-level smali edits are covered by redirecting the in-app browser activity
// itself, the same way the Instagram port of the same feature does.)
package io.github.nexalloy.revanced.threads

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import app.morphe.extension.shared.Logger
import de.robv.android.xposed.XposedHelpers
import io.github.nexalloy.FindMethodFunc
import io.github.nexalloy.hookMethod
import io.github.nexalloy.morphe.findMethodDirect
import io.github.nexalloy.morphe.returns
import io.github.nexalloy.morphe.strings
import io.github.nexalloy.patch
import org.luckypray.dexkit.DexAccessFlags
import java.net.URLDecoder
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger

/**
 * Opens the web links you tap in the phone's browser.
 *
 * Threads opens a tapped web link through one launcher (the static method that logs the
 * ThreadsBrowserLauncher line), which decides whether the link shows in Threads' browser
 * activity, in a sheet over the feed or in the immersive browser screen — post links, link cards
 * and profile links all come through it. The launcher is asked first, so one hook covers all
 * three: when the link goes out, the launcher returns before it picks anything.
 *
 * The link that arrives is often Threads' click tracker rather than the link that was tapped
 * (`https://l.threads.com/?u=<the link>&e=<token>`); the destination goes out, so the browser
 * makes one request and Threads doesn't learn the link was opened, and the tracking keys
 * (fbclid and Threads' own xmt/slof/igsh family) are taken out of the destination first. Meta's
 * own sites stay in Threads' browser — sign-in, challenge and Accounts Center pages need the
 * in-app browser's bridges — and a link nothing else can open stays with Threads.
 *
 * The build-time patch also reached two places that make the browser's Intent without the
 * launcher: the ad browser a call to action opens and the media viewer's swipe up on an ad. Those
 * edits sit at chosen instructions inside their methods and cannot be made by a runtime hook, so
 * this port covers them from the other end: the in-app browser activity
 * (com.instagram.barcelona.inappbrowser.fragments.ThreadsBrowserLiteActivity, a name Threads'
 * manifest keeps) is redirected right after it opens, and finishes before it draws. A link the
 * launcher already sent out never starts the activity, so nothing is opened twice. What stays in
 * Threads is the media viewer's sheet, which shows the ad's browser as a fragment of its own
 * rather than the activity; that one path keeps Threads' browser.
 *
 * Verified on 450.0.0.51.78: the launcher is the one static method logging the
 * ThreadsBrowserLauncher line (X.9qN->A00, taking (Context, ad, UserSession, origin, three
 * strings, the link, callback); the link is its eighth parameter), and the activity declares
 * its own onCreate(Bundle) and onNewIntent(Intent).
 */
val ThreadsOpenLinksExternally = patch(
    name = "Open links in browser",
    description = "Opens links you tap in your regular browser instead of inside Threads, and " +
        "skips Threads' link tracking. Threads, Instagram and other Meta pages still open in " +
        "Threads. Threads $THREADS_SUPPORTED_VERSION.",
    use = false,
) {
    val versionName = installedVersionName
    if (versionName != THREADS_SUPPORTED_VERSION) {
        Logger.printInfo {
            "NexAlloy Threads external browser: unsupported Threads version $versionName, skipping"
        }
        return@patch
    }

    // The launcher: asked first, before it picks how to show the link.
    val launcher = ::threadsExternalBrowserLauncher.memberOrNull
    if (launcher == null) {
        Logger.printException {
            "NexAlloy Threads external browser: browser launcher not found or changed shape, tapped links keep opening as Threads decides"
        }
    } else {
        val sent = AtomicInteger()
        launcher.hookMethod {
            before { param ->
                val context = param.args[0] as? Context ?: return@before
                val link = param.args[THREADS_EXTERNAL_BROWSER_LAUNCHER_LINK_PARAMETER] as? String ?: return@before
                if (threadsSendToBrowser(context, link)) {
                    param.result = null
                    if (sent.incrementAndGet() <= 5) {
                        Logger.printInfo { "NexAlloy Threads external browser: link sent out from the launcher ($link)" }
                    }
                }
            }
        }
        Logger.printInfo { "NexAlloy Threads external browser: launcher held" }
    }

    // The in-app browser activity: the paths that reach it without the launcher (the ad browser's
    // call to action among them) are redirected as the activity opens, instead of the build-time
    // patch's edits inside their own methods.
    runCatching {
        val browserClass = classLoader.loadClass(THREADS_EXTERNAL_BROWSER_ACTIVITY)
        val redirected = AtomicInteger()
        val onCreate = XposedHelpers.findMethodExactIfExists(browserClass, "onCreate", Bundle::class.java)
            ?: error("the in-app browser activity no longer declares onCreate(Bundle)")
        onCreate.hookMethod {
            after { param ->
                val activity = param.thisObject as Activity
                if (threadsRedirectBrowser(activity, activity.intent)) {
                    if (redirected.incrementAndGet() <= 5) {
                        Logger.printInfo { "NexAlloy Threads external browser: browser activity redirected on open" }
                    }
                }
            }
        }
        val onNewIntent = XposedHelpers.findMethodExactIfExists(browserClass, "onNewIntent", Intent::class.java)
        if (onNewIntent != null) {
            onNewIntent.hookMethod {
                after { param ->
                    val activity = param.thisObject as Activity
                    val intent = param.args[0] as? Intent ?: return@after
                    if (threadsRedirectBrowser(activity, intent)) {
                        if (redirected.incrementAndGet() <= 5) {
                            Logger.printInfo { "NexAlloy Threads external browser: browser activity redirected on a new link" }
                        }
                    }
                }
            }
        } else {
            Logger.printInfo {
                "NexAlloy Threads external browser: onNewIntent(Intent) not declared, only redirecting the first link"
            }
        }
        Logger.printInfo { "NexAlloy Threads external browser: browser activity fallback installed" }
    }.onFailure {
        Logger.printException {
            "NexAlloy Threads external browser: browser activity fallback not installed, links that skip the launcher keep Threads' browser"
        }
    }
}

/**
 * Gives the URL of the browser activity's launch intent to the system browser and closes the
 * in-app browser. Answers true when the link went out; false when it must stay in the app (no
 * URL, no web scheme, a Meta site, or no browser took it).
 */
private fun threadsRedirectBrowser(activity: Activity, intent: Intent?): Boolean {
    if (intent == null) return false
    return try {
        val uri = intent.data ?: return false
        val target = threadsExternalTarget(uri) ?: return false
        val view = Intent(Intent.ACTION_VIEW, target.normalizeScheme())
        view.addCategory(Intent.CATEGORY_BROWSABLE)
        // The in-app browser closes, so the link needs a task of its own to live in.
        view.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        activity.startActivity(view)
        activity.finish()
        true
    } catch (t: Throwable) {
        // ActivityNotFoundException (no browser) or SecurityException (target refused): the link
        // stays with Threads and is not lost.
        false
    }
}

/**
 * Sends [url] to the phone's browser from [context]. Answers true when the link went out and the
 * caller must skip its own browser; false when the caller must go on as before. Never throws.
 */
private fun threadsSendToBrowser(context: Context, url: String): Boolean {
    return try {
        val uri = Uri.parse(url)
        val target = threadsExternalTarget(uri) ?: return false
        val view = Intent(Intent.ACTION_VIEW, target.normalizeScheme())
        view.addCategory(Intent.CATEGORY_BROWSABLE)
        // A context that isn't an activity has no task for the browser to start in.
        if (context !is Activity) view.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(view)
        true
    } catch (t: Throwable) {
        // A link Android can't take apart or no app could open stays with Threads.
        false
    }
}

/**
 * The address that goes to the browser for [uri], or null when the link has to stay in Threads: a
 * non-web link, a Meta site, or a link no browser could parse. The click trackers are unwrapped
 * and the tracking keys are taken out.
 */
private fun threadsExternalTarget(uri: Uri): Uri? {
    if (!threadsIsWebUrl(uri)) return null
    val target = threadsUnwrapLinkShims(uri)
    if (threadsIsOn(target.host, THREADS_EXTERNAL_INTERNAL_HOSTS)) return null
    // The destination keeps everything but the tracking keys, fbclid among them.
    val cleaned = Uri.parse(threadsCleanLink(target.toString()))
    return if (threadsIsWebUrl(cleaned)) cleaned else null
}

/** Whether the scheme is http or https, in any case: a scheme is case-insensitive (RFC 3986). */
private fun threadsIsWebUrl(uri: Uri): Boolean {
    val scheme = uri.scheme ?: return false
    return scheme.equals("http", ignoreCase = true) || scheme.equals("https", ignoreCase = true)
}

/**
 * The true destination of a Threads click-tracker URL, or [uri] when it isn't one. A tracker
 * inside a tracker unwraps to the end.
 */
private fun threadsUnwrapLinkShims(uri: Uri): Uri {
    var target = uri
    for (depth in 0 until THREADS_EXTERNAL_MAX_SHIMS) {
        val inner = threadsShimDestination(target) ?: break
        target = inner
    }
    return target
}

/**
 * The destination [uri] wraps, or null when it's no click tracker or wraps no web link: any path
 * on l.threads.com, l.threads.net or l.instagram.com; /linkshim over https on Threads' or
 * Instagram's own sites; /l.php on facebook.com, its subdomains or fb.me.
 */
private fun threadsShimDestination(uri: Uri): Uri? {
    if (uri.isOpaque) return null
    val host = uri.host?.lowercase(Locale.ROOT) ?: return null
    val path = uri.path
    val shim = when {
        threadsIsExactly(host, THREADS_EXTERNAL_SHIM_HOSTS) -> true
        path != null && (path == "/linkshim" || path.startsWith("/linkshim/")) ->
            "https".equals(uri.scheme, ignoreCase = true) && threadsIsOn(host, THREADS_EXTERNAL_LINKSHIM_SITES)
        "/l.php" == path ->
            (host == "facebook.com" || host.endsWith(".facebook.com") || host == "fb.me") &&
                !host.startsWith("our.intern.")
        else -> false
    }
    if (!shim) return null
    val wrapped = uri.getQueryParameter("u") ?: return null
    // A destination that isn't an absolute web URL belongs to some other page; keep the URL as is.
    val target = Uri.parse(wrapped)
    val targetHost = target.host
    return if (threadsIsWebUrl(target) && !targetHost.isNullOrEmpty()) target else null
}

/** Whether [host] is one of [hosts], in any case. */
private fun threadsIsExactly(host: String, hosts: Array<String>): Boolean {
    for (candidate in hosts) {
        if (host.equals(candidate, ignoreCase = true)) return true
    }
    return false
}

/** Whether [host] is one of [domains], or a subdomain of one. */
private fun threadsIsOn(host: String?, domains: Array<String>): Boolean {
    if (host == null) return false
    val lower = host.lowercase(Locale.ROOT)
    for (domain in domains) {
        // The dot keeps "notthreads.com" from a match with "threads.com".
        if (lower == domain || lower.endsWith(".$domain")) return true
    }
    return false
}

/**
 * Takes Threads' tracking keys out of [url], offline. Only the query changes, and only by losing
 * whole key=value pairs; everything else stays as it was written.
 */
private fun threadsCleanLink(url: String): String {
    return try {
        threadsCleanedLink(url)
    } catch (t: Throwable) {
        // A link this can't take apart goes out as it came.
        url
    }
}

private fun threadsCleanedLink(url: String): String {
    val colon = url.indexOf(':')
    if (colon <= 0) return url
    val scheme = url.substring(0, colon).lowercase(Locale.ROOT)
    if (scheme != "http" && scheme != "https") return url
    // The fragment starts at the first '#', and a '?' after it is part of the fragment.
    val fragment = url.indexOf('#')
    val end = if (fragment < 0) url.length else fragment
    val query = url.indexOf('?')
    if (query < 0 || query > end) return url
    val meta = threadsIsOn(threadsLinkHost(url, colon + 1, query), THREADS_EXTERNAL_META_HOSTS)
    val kept = mutableListOf<String>()
    var removed = false
    for (pair in url.substring(query + 1, end).split("&")) {
        if (threadsIsTrackingKey(threadsKeyOf(pair), meta)) {
            removed = true
        } else {
            kept.add(pair)
        }
    }
    if (!removed) return url
    val rest = kept.joinToString("&")
    return url.substring(0, if (rest.isEmpty()) query else query + 1) + rest + url.substring(end)
}

/** The key of a key=value pair, decoded, or as written when it doesn't decode. */
private fun threadsKeyOf(pair: String): String {
    val equals = pair.indexOf('=')
    val key = if (equals < 0) pair else pair.substring(0, equals)
    if (!key.contains('%')) return key
    return try {
        URLDecoder.decode(key.replace("+", "%2B"), "UTF-8")
    } catch (e: Exception) {
        key
    }
}

/** The tracking keys taken out: Meta's apps add them to links that leave them. */
private val THREADS_EXTERNAL_EVERY_HOST_KEYS = hashSetOf("fbclid", "igsh", "igshid", "igsi")

/** Taken out of Threads' and Instagram's own links only. */
private val THREADS_EXTERNAL_META_ONLY_KEYS = hashSetOf("xmt", "slof")

private fun threadsIsTrackingKey(key: String, metaHost: Boolean): Boolean {
    return key in THREADS_EXTERNAL_EVERY_HOST_KEYS || (metaHost && key in THREADS_EXTERNAL_META_ONLY_KEYS)
}

/** The host between // and the path, the query or the port, lower-cased, or null without authority. */
private fun threadsLinkHost(url: String, from: Int, query: Int): String? {
    if (!url.startsWith("//", from)) return null
    val start = from + 2
    var stop = query
    val slash = url.indexOf('/', start)
    if (slash in 0 until stop) stop = slash
    var host = url.substring(start, stop)
    host = host.substring(host.lastIndexOf('@') + 1)
    host = if (host.startsWith("[")) {
        val close = host.indexOf(']')
        if (close < 0) host else host.substring(0, close + 1)
    } else {
        val port = host.indexOf(':')
        if (port >= 0) host.substring(0, port) else host
    }
    if (host.endsWith(".")) host = host.substring(0, host.length - 1)
    return host.lowercase(Locale.ROOT)
}

/**
 * Threads' browser launcher: the one static void method logging the launcher's cookie-injection
 * line. X.9qN->A00 on 450, taking the context, the ad the link belongs to, the session, where the
 * tap came from, three strings, the link and a callback.
 */
private val threadsExternalBrowserLauncher: FindMethodFunc = findMethodDirect {
    findMethod {
        matcher {
            strings(THREADS_EXTERNAL_LAUNCHER_MESSAGE)
            returns("V")
        }
    }.filter { method ->
        (method.accessFlags and DexAccessFlags.STATIC) != 0 &&
            method.paramTypes.map { it.descriptor }.let { types ->
                types.size == THREADS_EXTERNAL_BROWSER_LAUNCHER_PARAMETERS &&
                    types[0] == "Landroid/content/Context;" &&
                    types[THREADS_EXTERNAL_BROWSER_LAUNCHER_LINK_PARAMETER] == "Ljava/lang/String;"
            }
    }.singleOrNull()
        ?: error("expected one static launcher method holding the ThreadsBrowserLauncher line")
}

/** Threads version the anchors below were verified against. */
private const val THREADS_SUPPORTED_VERSION = "450.0.0.51.78"

/** What the launcher logs when it can't hand the browser Threads' session. Only the launcher says it. */
private const val THREADS_EXTERNAL_LAUNCHER_MESSAGE =
    "ThreadsBrowserLauncher: cookie injection failed; system WebView unavailable"

/** The launcher's parameters on 450: context, ad, session, origin, three strings, the link, callback. */
private const val THREADS_EXTERNAL_BROWSER_LAUNCHER_PARAMETERS = 9

/** Which of the launcher's parameters is the link: the last String, right before the callback. */
private const val THREADS_EXTERNAL_BROWSER_LAUNCHER_LINK_PARAMETER = 7

/** Threads' in-app browser activity, a name the manifest declares and Redex keeps. */
private const val THREADS_EXTERNAL_BROWSER_ACTIVITY =
    "com.instagram.barcelona.inappbrowser.fragments.ThreadsBrowserLiteActivity"

/**
 * The sites that stay in Threads' browser, with every subdomain: Threads hands the browser its
 * session cookie for threads.com, and sign-in, challenge and Accounts Center pages on any of
 * these need the in-app browser's bridges.
 */
private val THREADS_EXTERNAL_INTERNAL_HOSTS = arrayOf(
    "threads.com", "threads.net", "instagram.com", "facebook.com", "fb.com", "fb.me",
    "fb.watch", "meta.com", "meta.ai", "messenger.com", "m.me",
)

/** Threads' click trackers, read from u= whatever their path. */
private val THREADS_EXTERNAL_SHIM_HOSTS = arrayOf("l.threads.com", "l.threads.net", "l.instagram.com")

/** The sites whose /linkshim pages are click trackers over https. */
private val THREADS_EXTERNAL_LINKSHIM_SITES = arrayOf("threads.com", "threads.net", "instagram.com")

/** Threads' and Instagram's hosts, each with its subdomains, for the Meta-only tracking keys. */
private val THREADS_EXTERNAL_META_HOSTS = arrayOf("threads.com", "threads.net", "instagram.com")

/** How many trackers deep a link is followed. */
private const val THREADS_EXTERNAL_MAX_SHIMS = 8

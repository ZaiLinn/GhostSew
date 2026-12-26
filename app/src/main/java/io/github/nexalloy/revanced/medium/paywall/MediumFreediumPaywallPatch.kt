package io.github.nexalloy.revanced.medium.paywall

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import app.morphe.extension.shared.Utils
import de.robv.android.xposed.XposedBridge
import io.github.nexalloy.hookMethod
import io.github.nexalloy.patch
import io.github.nexalloy.revanced.medium.mediumExternalWebViewActivityClass
import io.github.nexalloy.revanced.medium.mediumFullPostContentField
import io.github.nexalloy.revanced.medium.mediumFullPostDataField
import io.github.nexalloy.revanced.medium.mediumFullPostIsLockedPreviewOnlyField
import io.github.nexalloy.revanced.medium.mediumFullPostMetaDataField
import io.github.nexalloy.revanced.medium.mediumFullPostQueryPostField
import io.github.nexalloy.revanced.medium.mediumNavigateToPostMethod
import io.github.nexalloy.revanced.medium.mediumPostMetaDataConstructor
import io.github.nexalloy.revanced.medium.mediumPostMetaIdField
import io.github.nexalloy.revanced.medium.mediumPostMetaIsLockedField
import io.github.nexalloy.revanced.medium.mediumPostMetaUrlField
import io.github.nexalloy.revanced.medium.mediumPostViewModelOnFullPostData
import java.net.HttpURLConnection
import java.net.URL
import java.util.WeakHashMap
import java.util.concurrent.Executors

internal object MediumFreediumRedirector {
    internal val MIRRORS = listOf(
        "https://freedium-mirror.cfd/",
        "https://freedium.cfd/",
        "https://freedium.net/",
    )

    private const val MAX_CACHED_POSTS = 512
    private const val MIRROR_CACHE_TTL_MS = 5 * 60_000L
    private const val PROBE_TIMEOUT_MS = 1_500

    private data class CachedPostInfo(
        val postUrl: String,
        val isLocked: Boolean,
    )

    private val postCache = object : LinkedHashMap<String, CachedPostInfo>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, CachedPostInfo>?): Boolean =
            size > MAX_CACHED_POSTS
    }

    /** Tracks which post keys a given Post ViewModel instance has already redirected, so Back never re-triggers. */
    private val redirectedViewModels = WeakHashMap<Any, MutableSet<String>>()

    private val executor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "GhostSew-MediumFreedium").apply { isDaemon = true }
    }
    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile
    private var cachedMirror: String? = null

    @Volatile
    private var cachedMirrorAtMs: Long = 0L

    internal fun buildFreediumUrl(mirrorPrefix: String, postUrl: String): String {
        val normalizedPrefix = if (mirrorPrefix.endsWith('/')) mirrorPrefix else "$mirrorPrefix/"
        val trimmedUrl = postUrl.trim()
        if (MIRRORS.any { trimmedUrl.startsWith(it, ignoreCase = true) }) {
            return trimmedUrl
        }
        return normalizedPrefix + trimmedUrl
    }

    internal fun resolvePostUrl(mediumUrl: String?, postId: String?): String? {
        val cleanUrl = mediumUrl?.trim()?.takeIf {
            it.startsWith("http://", ignoreCase = true) || it.startsWith("https://", ignoreCase = true)
        }
        if (cleanUrl != null) return cleanUrl
        val cleanId = postId?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return "https://medium.com/p/$cleanId"
    }

    internal fun rememberPostMeta(postId: String?, mediumUrl: String?, isLocked: Boolean?) {
        val id = postId?.trim()?.takeIf { it.isNotEmpty() } ?: return
        val url = resolvePostUrl(mediumUrl, id) ?: return
        val locked = isLocked == true
        synchronized(postCache) {
            postCache[id] = CachedPostInfo(url, locked)
        }
    }

    internal fun getLockedPostUrl(postId: String?): String? {
        val id = postId?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        synchronized(postCache) {
            val info = postCache[id] ?: return null
            return if (info.isLocked) info.postUrl else null
        }
    }

    /** Returns true if this (viewModel, postKey) pair has not been redirected yet and marks it as redirected. */
    internal fun markViewModelRedirected(viewModel: Any, postKey: String): Boolean {
        synchronized(redirectedViewModels) {
            val keys = redirectedViewModels.getOrPut(viewModel) { HashSet() }
            return keys.add(postKey)
        }
    }

    fun openInFreediumWebView(
        context: Context?,
        postUrl: String,
        webViewActivityClass: Class<*>,
    ) {
        executor.execute {
            val mirror = pickAvailableMirror()
            val targetUrl = buildFreediumUrl(mirror, postUrl)
            mainHandler.post {
                runCatching {
                    val launchContext = context ?: Utils.getContext() ?: return@runCatching
                    val intent = Intent(launchContext, webViewActivityClass)
                        .setData(Uri.parse(targetUrl))
                        .putExtra("referrer_source", "paywall_freedium")
                    if (launchContext !is android.app.Activity) {
                        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    launchContext.startActivity(intent)
                    XposedBridge.log("GhostSew Medium: opened paywalled post in Freedium WebView: $targetUrl")
                }.onFailure { err ->
                    XposedBridge.log("GhostSew Medium: failed opening Freedium WebView: $err")
                }
            }
        }
    }

    private fun pickAvailableMirror(): String {
        val now = System.currentTimeMillis()
        val cached = cachedMirror
        if (cached != null && now - cachedMirrorAtMs < MIRROR_CACHE_TTL_MS) {
            return cached
        }
        for (mirror in MIRRORS) {
            if (isMirrorReachable(mirror)) {
                cachedMirror = mirror
                cachedMirrorAtMs = now
                return mirror
            }
        }
        return MIRRORS.first()
    }

    private fun isMirrorReachable(mirror: String): Boolean = runCatching {
        val conn = (URL(mirror).openConnection() as HttpURLConnection).apply {
            requestMethod = "HEAD"
            connectTimeout = PROBE_TIMEOUT_MS
            readTimeout = PROBE_TIMEOUT_MS
            instanceFollowRedirects = false
        }
        try {
            // Treat 2xx/3xx/4xx (including 403/405 from Cloudflare or HEAD rejection) as reachable;
            // skip mirrors that time out, fail DNS/TLS, or return 5xx server errors.
            conn.responseCode in 100..499
        } finally {
            conn.disconnect()
        }
    }.getOrDefault(false)
}

val MediumFreediumPaywallRedirect = patch(
    name = "Redirect paywalled posts to Freedium",
    description = "Automatically opens paywalled Medium posts directly in Medium's built-in WebView via Freedium mirrors with automatic fallback.",
) {
    val postMetaCtor = ::mediumPostMetaDataConstructor.constructor
    val navigateToPost = ::mediumNavigateToPostMethod.method
    val onFullPostData = ::mediumPostViewModelOnFullPostData.method
    val queryPostField = ::mediumFullPostQueryPostField.field.apply { isAccessible = true }
    val fullPostDataField = ::mediumFullPostDataField.field.apply { isAccessible = true }
    val contentField = ::mediumFullPostContentField.field.apply { isAccessible = true }
    val isLockedPreviewOnlyField = ::mediumFullPostIsLockedPreviewOnlyField.field.apply { isAccessible = true }
    val metaDataField = ::mediumFullPostMetaDataField.field.apply { isAccessible = true }
    val mediumUrlField = ::mediumPostMetaUrlField.field.apply { isAccessible = true }
    val postIdField = ::mediumPostMetaIdField.field.apply { isAccessible = true }
    val isLockedField = ::mediumPostMetaIsLockedField.field.apply { isAccessible = true }
    val webViewActivityClass = ::mediumExternalWebViewActivityClass.clazz

    // 1. Cache (postId -> mediumUrl, isLocked) as PostMetaData objects load in feeds/lists.
    postMetaCtor.hookMethod {
        after { param ->
            val meta = param.thisObject ?: return@after
            val id = postIdField.get(meta) as? String
            val url = mediumUrlField.get(meta) as? String
            val isLocked = isLockedField.get(meta) as? Boolean
            MediumFreediumRedirector.rememberPostMeta(id, url, isLocked)
        }
    }

    // 2. Intercept post navigation BEFORE PostPageFragment opens: if the post is known to be locked
    //    from the feed cache, skip the native post page completely and open Freedium WebView directly.
    navigateToPost.hookMethod {
        before { param ->
            val context = param.args[1] as? Context
            val postId = param.args[2] as? String ?: return@before
            val lockedUrl = MediumFreediumRedirector.getLockedPostUrl(postId) ?: return@before
            param.result = null
            MediumFreediumRedirector.openInFreediumWebView(context, lockedUrl, webViewActivityClass)
        }
    }

    // 3. Fallback for posts opened via deep links / notifications (not yet in the feed cache):
    //    redirect strictly once per Post ViewModel instance so pressing Back never re-triggers.
    onFullPostData.hookMethod {
        before { param ->
            val viewModel = param.thisObject ?: return@before
            val data = param.args[0] ?: return@before
            val post = queryPostField.get(data) ?: return@before
            val fullPostData = fullPostDataField.get(post) ?: return@before
            val content = contentField.get(fullPostData) ?: return@before
            val isLockedPreviewOnly = isLockedPreviewOnlyField.getBoolean(content)
            if (!isLockedPreviewOnly) return@before

            val metaData = metaDataField.get(fullPostData) ?: return@before
            val mediumUrl = mediumUrlField.get(metaData) as? String
            val postId = postIdField.get(metaData) as? String
            val postUrl = MediumFreediumRedirector.resolvePostUrl(mediumUrl, postId) ?: return@before
            val postKey = postId?.takeIf { it.isNotEmpty() } ?: postUrl

            if (MediumFreediumRedirector.markViewModelRedirected(viewModel, postKey)) {
                MediumFreediumRedirector.openInFreediumWebView(null, postUrl, webViewActivityClass)
            }
        }
    }

    XposedBridge.log("GhostSew Medium: Freedium direct paywall redirect hooks installed")
}

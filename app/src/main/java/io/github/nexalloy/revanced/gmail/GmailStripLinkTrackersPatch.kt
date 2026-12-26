package io.github.nexalloy.revanced.gmail

import android.net.Uri
import de.robv.android.xposed.XposedBridge
import io.github.nexalloy.hookMethod
import io.github.nexalloy.patch
import java.util.Locale

internal object GmailLinkCleaner {
    private const val GMAIL_LINK_PREFIX = "gmail-link:"

    private val TRACKERS = setOf(
        "fbclid", "gclid", "dclid", "gbraid", "wbraid", "msclkid", "yclid", "igshid", "ttclid",
        "mc_cid", "mc_eid", "_hsenc", "_hsmi", "mkt_tok",
    )

    fun clean(url: String?): String? {
        if (url == null) return null
        return try {
            if (url.startsWith(GMAIL_LINK_PREFIX)) cleanGmailLink(url) else cleanWeb(url)
        } catch (_: Throwable) {
            url
        }
    }

    private fun cleanGmailLink(url: String): String {
        val at = url.indexOf('?')
        if (at < 0) return url
        val pairs = url.substring(at + 1).split('&')
        val hasWarning = pairs.any { it.startsWith("safeRedirectReason=") }
        val out = StringBuilder(url.substring(0, at + 1))
        var first = true
        for (rawPair in pairs) {
            if (rawPair.isEmpty()) continue
            if (!hasWarning && rawPair.startsWith("safeRedirectUrl=")) continue
            val pair = if (rawPair.startsWith("url=")) {
                "url=" + Uri.encode(cleanWeb(Uri.decode(rawPair.substring(4))))
            } else {
                rawPair
            }
            if (!first) out.append('&')
            out.append(pair)
            first = false
        }
        return out.toString()
    }

    private fun cleanWeb(url: String?): String? {
        if (url == null) return null
        return try {
            var current: String = url
            repeat(3) {
                val inner = unwrap(current) ?: return@repeat
                current = inner
            }
            strip(current)
        } catch (_: Throwable) {
            url
        }
    }

    private fun unwrap(url: String): String? {
        val uri = Uri.parse(url)
        val scheme = uri.scheme?.lowercase(Locale.ROOT) ?: return null
        val host = uri.host?.lowercase(Locale.ROOT) ?: return null
        if (scheme != "http" && scheme != "https") return null
        if (host != "google.com" && host != "www.google.com") return null
        if (uri.path != "/url") return null
        val target = uri.getQueryParameter("q")?.takeIf { it.isNotEmpty() }
            ?: uri.getQueryParameter("url")
            ?: return null
        val lower = target.lowercase(Locale.ROOT)
        return if (lower.startsWith("http://") || lower.startsWith("https://")) target else null
    }

    private fun strip(url: String): String {
        val uri = Uri.parse(url)
        val scheme = uri.scheme?.lowercase(Locale.ROOT) ?: return url
        if (scheme != "http" && scheme != "https") return url
        val query = uri.encodedQuery
        if (query.isNullOrEmpty()) return url
        val kept = StringBuilder()
        var dropped = false
        for (pair in query.split('&')) {
            if (pair.isEmpty()) continue
            val eq = pair.indexOf('=')
            val name = Uri.decode(if (eq < 0) pair else pair.substring(0, eq)).lowercase(Locale.ROOT)
            if (isTracker(name)) {
                dropped = true
                continue
            }
            if (kept.isNotEmpty()) kept.append('&')
            kept.append(pair)
        }
        if (!dropped) return url
        return uri.buildUpon()
            .encodedQuery(if (kept.isEmpty()) null else kept.toString())
            .build()
            .toString()
    }

    private fun isTracker(name: String): Boolean = name.startsWith("utm_") || name in TRACKERS
}

val GmailStripLinkTrackers = patch(
    name = "Strip link trackers",
    description = "Opens links without Google's redirect and without utm and click-tracking parameters.",
) {
    ::gmailConversationWebViewShouldOverrideUrl.method.hookMethod {
        before { param ->
            val url = param.args[1] as? String ?: return@before
            param.args[1] = GmailLinkCleaner.clean(url)
        }
    }

    XposedBridge.log("GhostSew Gmail: Strip link trackers hook installed")
}

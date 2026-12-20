package io.github.nexalloy.revanced.twitter.links

import java.net.URI

internal const val X_SHARE_DOMAIN = "x_share_domain"

private val hostPattern = Regex("""(?:[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\.)+[a-z]{2,63}""")
private val postPath = Regex("""/(?:[A-Za-z0-9_]+/status|i/web/status)/[0-9]+(?:/.*)?""")
private val official = setOf("x.com", "twitter.com", "www.x.com", "www.twitter.com", "mobile.twitter.com")
private val tracking = setOf("a", "s", "t")

private fun webUrl(raw: String): URI? = runCatching { URI(raw) }.getOrNull()?.takeIf {
    it.scheme?.lowercase() in setOf("https", "http") && it.host != null && it.rawUserInfo == null
}

internal fun validDomain(domain: String) = domain.length <= 253 && hostPattern.matches(domain.lowercase())

internal class ShareLinks(private val clean: Boolean, customDomain: String) {
    private val domain = customDomain.trim().lowercase().takeIf { validDomain(it) }

    fun rewrite(raw: String): String {
        val url = webUrl(raw) ?: return raw
        val host = url.host.lowercase()
        if (url.port != -1 || (host !in official && host != domain) || !postPath.matches(url.rawPath)) return raw
        val query = url.rawQuery?.let { original ->
            if (!clean) original else original.split('&').filterNot {
                it.substringBefore('=') in tracking
            }.joinToString("&").ifEmpty { null }
        }
        return buildString {
            append(url.scheme).append("://").append(domain ?: url.rawAuthority).append(url.rawPath)
            if (query != null) append('?').append(query)
            url.rawFragment?.let { append('#').append(it) }
        }
    }
}

internal fun expandedTarget(short: String, expanded: String): String? {
    if (!webUrl(short)?.host.equals("t.co", ignoreCase = true)) return null
    val destination = webUrl(expanded) ?: return null
    return expanded.takeUnless { destination.host.equals("t.co", ignoreCase = true) }
}

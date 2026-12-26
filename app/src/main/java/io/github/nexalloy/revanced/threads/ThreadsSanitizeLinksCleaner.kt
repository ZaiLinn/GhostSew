// Adapted from SysAdminDoc/HushThreads (GPL-3.0):
// extensions/threads/src/main/java/app/morphe/extension/hushthreads/misc/LinkCleaner.java
// (Sanitize sharing links runtime helper, inlined for the GhostSew runtime-hook port).
//
// The build-time patch injects LinkCleaner.sanitizeShared where Threads reads a post link it hands
// out; this port hooks the framework exits (clipboard, chooser, activity start) and the permalink
// parser instead, so the cleaning logic here is the same minus the settings checks (a GhostSew
// patch is only installed when its toggle is on) and minus the short /share/ link rebuild, which
// the runtime port drops (it needs build-time register analysis across share coroutines).
package io.github.nexalloy.revanced.threads

import android.content.ClipData
import android.content.Intent
import java.net.URLDecoder
import java.util.Locale
import java.util.regex.Pattern

/**
 * Takes Threads' tracking keys out of a link, offline. Only the query changes, and only by losing
 * whole `key=value` pairs whose key is on one of the lists below. Everything else stays as it was
 * written: the other pairs in their order, a key given twice, how each value is encoded, and the
 * fragment. A link that carries no tracking key comes back as the same string, and a link that
 * isn't http/https, or that can't be read, comes back as it came. Nothing here goes online.
 */
internal object ThreadsSanitizeLinksCleaner {

    /** Taken out on any host: Meta's apps add them to links that leave them. */
    private val EVERY_HOST = keys("fbclid", "igsh", "igshid", "igsi")

    /** Taken out of Threads' and Instagram's own links only (xmt ties a share to you, slof rides with it). */
    private val META_ONLY = keys("xmt", "slof")

    /** Threads' and Instagram's hosts, each with its subdomains. */
    private val META_HOSTS = arrayOf("threads.com", "threads.net", "instagram.com")

    /** A web link in running text, stopping before trailing punctuation. */
    private val WEB_LINK = Pattern.compile("(?i)https?://[^\\s<>\"']*[^\\s<>\"'.,!?;:]")

    /** The schemes a text message opens with, and the extra its text travels in. */
    private val MESSAGE_SCHEMES = keys("sms", "smsto", "mms", "mmsto")
    private const val SMS_BODY = "sms_body"

    /**
     * The link the permalink parser read from the server, without its tracking keys. Never throws:
     * a link this can't take apart goes out as it came.
     */
    fun sanitizeShared(url: String?): String? = clean(url)

    /** [clip] with the Threads links in its text items and URI-only items cleaned, or as it came. */
    fun sanitizedClip(clip: ClipData?): ClipData? {
        if (clip == null) return clip
        return try {
            val count = clip.itemCount
            val items = ArrayList<ClipData.Item>(count)
            var changed = false
            for (i in 0 until count) {
                val item = clip.getItemAt(i)
                val cleaned = cleanedItem(item)
                items.add(cleaned ?: item)
                if (cleaned != null) changed = true
            }
            if (!changed || items.isEmpty()) return clip
            val copy = ClipData(clip.description, items[0])
            for (i in 1 until items.size) copy.addItem(items[i])
            copy
        } catch (t: Throwable) {
            clip
        }
    }

    /** [text] with its Threads links cleaned, or itself when there's nothing to clean. */
    fun sanitizedText(text: CharSequence?): CharSequence? {
        if (text == null) return text
        return try {
            val cleaned = cleanText(text.toString())
            if (cleaned.contentEquals(text)) text else cleaned
        } catch (t: Throwable) {
            text
        }
    }

    /** [target], its shared text cleaned, in place; used by the chooser and direct-share exits. */
    fun sanitizedShare(target: Intent?): Intent? {
        if (target == null) return target
        return try {
            val text = target.getCharSequenceExtra(Intent.EXTRA_TEXT) ?: return target
            val cleaned = cleanText(text.toString())
            if (!cleaned.contentEquals(text)) target.putExtra(Intent.EXTRA_TEXT, cleaned)
            target
        } catch (t: Throwable) {
            target
        }
    }

    /** [intent], cleaned in place when it's a share or a text message. */
    fun sanitizedStart(intent: Intent?): Intent? {
        if (intent == null) return intent
        return try {
            when {
                Intent.ACTION_SEND == intent.action -> sanitizedShare(intent)
                isMessage(intent) -> sanitizedMessage(intent)
                else -> intent
            }
        } catch (t: Throwable) {
            intent
        }
    }

    /** Whether [intent] opens a text message: an sms: scheme with the link in its body extra. */
    private fun isMessage(intent: Intent): Boolean {
        val scheme = intent.data?.scheme ?: return false
        return scheme.lowercase(Locale.ROOT) in MESSAGE_SCHEMES
    }

    /** [intent] with the Threads links in its message text cleaned. */
    private fun sanitizedMessage(intent: Intent): Intent? {
        return try {
            val text = intent.getCharSequenceExtra(SMS_BODY) ?: return intent
            val cleaned = cleanText(text.toString())
            if (!cleaned.contentEquals(text)) intent.putExtra(SMS_BODY, cleaned)
            intent
        } catch (t: Throwable) {
            intent
        }
    }

    /**
     * A new item holding [item]'s text or URI cleaned, or null when it has nothing to clean or
     * holds more than one of text, a URI, an intent and HTML. Items with an intent or HTML are
     * left as they came.
     */
    private fun cleanedItem(item: ClipData.Item): ClipData.Item? {
        if (item.intent != null || item.htmlText != null) return null
        val text = item.text
        val uri = item.uri
        if (text != null && uri == null) {
            val cleaned = cleanText(text.toString())
            return if (cleaned.contentEquals(text)) null else ClipData.Item(cleaned)
        }
        if (uri != null && text == null) {
            val link = uri.toString()
            val cleaned = clean(link)
            return if (cleaned == link) null else ClipData.Item(android.net.Uri.parse(cleaned))
        }
        return null
    }

    /** [text] with every Threads link in it cleaned. The rest of the text stays as it was. */
    private fun cleanText(text: String): String {
        if (!text.contains("://")) return text
        val links = WEB_LINK.matcher(text)
        var out: StringBuilder? = null
        var last = 0
        while (links.find()) {
            val link = links.group()
            val cleaned = clean(link) ?: continue
            if (cleaned == link) continue
            if (out == null) out = StringBuilder(text.length)
            out.append(text, last, links.start()).append(cleaned)
            last = links.end()
        }
        if (out == null) return text
        return out.append(text, last, text.length).toString()
    }

    /**
     * [url] without the tracking keys, or [url] itself when it has none, isn't a web link, or
     * can't be read. Never throws.
     */
    fun clean(url: String?): String? {
        if (url == null) return null
        return try {
            cleaned(url)
        } catch (t: Throwable) {
            url
        }
    }

    private fun cleaned(url: String): String {
        val colon = url.indexOf(':')
        if (colon <= 0) return url
        val scheme = url.substring(0, colon).lowercase(Locale.ROOT)
        if (scheme != "http" && scheme != "https") return url

        // The fragment starts at the first '#', and a '?' after it is part of the fragment.
        val fragment = url.indexOf('#')
        val end = if (fragment < 0) url.length else fragment
        val query = url.indexOf('?')
        if (query < 0 || query > end) return url
        val meta = isMetaHost(host(url, colon + 1, query))

        val kept = ArrayList<String>()
        var removed = false
        for (pair in url.substring(query + 1, end).split("&")) {
            if (isTracking(keyOf(pair), meta)) {
                removed = true
            } else {
                kept.add(pair)
            }
        }
        if (!removed) return url

        val rest = kept.joinToString("&")
        return url.substring(0, if (rest.isEmpty()) query else query + 1) + rest + url.substring(end)
    }

    private fun isTracking(key: String, meta: Boolean): Boolean =
        EVERY_HOST.contains(key) || (meta && META_ONLY.contains(key))

    /** The key of a `key=value` pair, decoded, or as written when it doesn't decode. */
    private fun keyOf(pair: String): String {
        val equals = pair.indexOf('=')
        var key = if (equals < 0) pair else pair.substring(0, equals)
        if (key.contains('%')) {
            try {
                key = URLDecoder.decode(key.replace("+", "%2B"), "UTF-8")
            } catch (malformed: Exception) {
                // Kept as written.
            }
        }
        return key.lowercase(Locale.ROOT)
    }

    /**
     * The host between `//` and the path, the query or the port, lower-cased, or null when there's
     * no authority.
     */
    private fun host(url: String, from: Int, query: Int): String? {
        if (!url.startsWith("//", from)) return null
        val start = from + 2
        var stop = query
        val slash = url.indexOf('/', start)
        if (slash >= 0 && slash < stop) stop = slash
        val authority = url.substring(start, stop)
        var hostName = authority.substring(authority.lastIndexOf('@') + 1)
        if (hostName.startsWith("[")) {
            val close = hostName.indexOf(']')
            hostName = if (close < 0) hostName else hostName.substring(0, close + 1)
        } else {
            val port = hostName.indexOf(':')
            if (port >= 0) hostName = hostName.substring(0, port)
        }
        if (hostName.endsWith(".")) hostName = hostName.substring(0, hostName.length - 1)
        return hostName.lowercase(Locale.ROOT)
    }

    private fun isMetaHost(host: String?): Boolean {
        if (host == null) return false
        for (domain in META_HOSTS) {
            // The dot keeps "notthreads.com" from matching "threads.com".
            if (host == domain || host.endsWith(".$domain")) return true
        }
        return false
    }

    private fun keys(vararg keys: String): Set<String> = keys.toSet()
}

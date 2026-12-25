// Adapted from SysAdminDoc/HushGram (GPL-3.0): extensions/instagram/src/main/java/app/hushgram/extension/instagram/misc/LinkCleaner.java
// (Sanitize sharing links runtime helper, inlined for the NexAlloy runtime-hook port.)
package io.github.nexalloy.revanced.instagram

import android.content.ClipData
import android.content.Intent
import android.net.Uri
import java.net.URLDecoder
import java.util.Base64
import java.util.Locale
import java.util.regex.Pattern

/**
 * Takes Instagram's tracking keys out of its own links, offline. Only the query changes, and only
 * by losing whole `key=value` pairs whose key is on the list below, on an Instagram host. The
 * fragment, pair order and value encoding stay as written, so cleaning a clean link changes
 * nothing.
 *
 * Runtime port notes: the build-time patch rerouted Instagram's own call sites to stand-ins in an
 * injected extension. This port hooks the framework exits (clipboard, chooser, activity start)
 * instead, so the logic here is the same; the per-call settings checks are gone because a
 * NexAlloy patch is only installed when its toggle is on, and failures hand the original value
 * back instead of reporting to the extension diagnostics.
 */
internal object LinkSanitizeLinkCleaner {

    /** igsh/igshid/igsi are the share-tracking keys Instagram lists itself, stkn the newer per-share id, fbclid Meta's click id, utm_* the click labels. */
    private val TRACKING = keys(
        "igsh", "igshid", "igsi", "stkn", "fbclid",
        "utm_source", "utm_medium", "utm_campaign", "utm_content", "utm_term", "utm_id",
    )

    /** Real four-letter keys Instagram or its pages use; the value test below is the main guard. */
    private val REAL_FOUR_LETTER_KEYS = keys(
        "next", "lang", "page", "from", "type", "mode", "text", "code", "name", "user", "view",
    )

    /** Meta's click id alone, which a link to another site loses on its way out of the in-app browser. */
    private val CLICK_ID = keys("fbclid")

    /** The link shims Instagram reads a destination out of, by exact host. */
    private val SHIM_HOSTS = keys(
        "l.instagram.com", "l.facebook.com", "l.alpha.facebook.com", "lm.alpha.facebook.com",
    )

    /** The schemes a text message opens with, and the extra its text travels in. */
    private val MESSAGE_SCHEMES = keys("sms", "smsto", "mms", "mmsto")
    private const val SMS_BODY = "sms_body"

    /** How many shims deep a link is followed before it's opened as it is. */
    private const val MAX_SHIMS = 4

    /** Instagram's hosts, each with its subdomains. */
    private val INSTAGRAM_HOSTS = arrayOf("instagram.com", "instagr.am", "ig.me")

    /** A web link in running text, stopping before trailing punctuation and unmatched closing brackets. */
    private val WEB_LINK = Pattern.compile("(?i)https?://[^\\s<>\"']*[^\\s<>\"'.,!?;:)\\]}]")

    /** Whether a key is Meta's click id or a utm_ label, which the in-app browser's menu link loses. */
    private fun isAdKey(key: String) = key == "fbclid" || key.startsWith("utm_")

    /**
     * The link the share-link parser read from the server, without its tracking keys. Never throws:
     * a link this can't take apart goes out as it came.
     */
    fun sanitizeShared(url: String?): String? = clean(url)

    /**
     * The address the in-app browser's Share and Copy link take: Meta's click id and the utm_ keys
     * off any site, and Instagram's tracking keys off an Instagram link too. Never throws.
     */
    fun browserLink(url: String?): String? {
        if (url == null) return url
        return try {
            withoutKeys(cleaned(url), { isAdKey(keyOf(it)) }, instagramOnly = false)
        } catch (t: Throwable) {
            url
        }
    }

    /**
     * The single cleaning pipeline for links handed to an external app: unwrap any nested
     * l.instagram.com shims, then strip Instagram tracking keys plus fbclid and utm_* labels.
     * Both OpenLinksExternally and the shim unwrap in SanitizeSharingLinks go through here so
     * fbclid handling never diverges between two call sites again.
     */
    fun externalBrowserTarget(url: String?): String? {
        if (url == null) return null
        return try {
            val unwrapped = unwrapShimStrings(url)
            browserLink(unwrapped)
        } catch (t: Throwable) {
            null
        }
    }

    /** Pure-Java counterpart of unwrapShims for pipeline callers and JVM unit tests. */
    private fun unwrapShimStrings(start: String): String {
        var current = start
        for (depth in 0 until MAX_SHIMS) {
            val uri = runCatching { java.net.URI(current) }.getOrNull() ?: break
            if (uri.scheme?.lowercase(Locale.ROOT) !in listOf("http", "https")) break
            if (uri.host?.lowercase(Locale.ROOT) !in SHIM_HOSTS) break
            val rawQuery = uri.rawQuery ?: break
            val pair = rawQuery.split('&').firstOrNull { keyOf(it) == "u" } ?: break
            val eq = pair.indexOf('=')
            if (eq < 0) break
            val decoded = runCatching { java.net.URLDecoder.decode(pair.substring(eq + 1), "UTF-8") }.getOrNull() ?: break
            val targetUri = runCatching { java.net.URI(decoded) }.getOrNull() ?: break
            if (targetUri.scheme?.lowercase(Locale.ROOT) !in listOf("http", "https") || targetUri.host.isNullOrEmpty()) break
            current = decoded
        }
        return current
    }

    /** [clip] with the Instagram links in its text items and URI-only items cleaned, or as it came. */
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

    /** [text] with its Instagram links cleaned, or itself when there's nothing to clean. */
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

    /** [intent], cleaned in place when it's a share, a text message or opens a link shim. */
    fun sanitizedStart(intent: Intent?): Intent? {
        if (intent == null) return intent
        return try {
            when {
                Intent.ACTION_SEND == intent.action -> sanitizedShare(intent)
                isMessage(intent) -> sanitizedMessage(intent)
                else -> unwrappedShim(intent)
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

    /** [intent] with the Instagram links in its message text cleaned. */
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

    /** [intent] with the shim address it opens swapped for the page the shim forwards to, or as it came. */
    private fun unwrappedShim(intent: Intent): Intent? {
        return try {
            val data = intent.data ?: return intent
            if (shimDestination(data) == null) return intent
            val cleaned = externalBrowserTarget(unwrapShims(data).toString()) ?: return intent
            intent.setDataAndType(Uri.parse(cleaned), intent.type)
            intent
        } catch (t: Throwable) {
            intent
        }
    }

    /**
     * The page [uri] forwards to through every link shim it's wrapped in, or [uri] itself when it's
     * no shim. Whatever the patch's switches say: the external-browser redirect asks too.
     */
    fun unwrapShims(uri: Uri): Uri {
        var target = uri
        for (depth in 0 until MAX_SHIMS) {
            val inner = shimDestination(target) ?: break
            target = inner
        }
        return target
    }

    /**
     * The page [uri] forwards to when it's one of the shim hosts, read from its "u" the way
     * Instagram reads it, or null when it's no shim or forwards to anything but a web page.
     */
    private fun shimDestination(uri: Uri): Uri? {
        if (uri.isOpaque || !isWebScheme(uri.scheme)) return null
        val host = uri.host?.lowercase(Locale.ROOT) ?: return null
        if (host !in SHIM_HOSTS) return null
        val wrapped = runCatching { uri.getQueryParameter("u") }.getOrNull() ?: return null
        val target = Uri.parse(wrapped)
        return if (isWebScheme(target.scheme) && !target.host.isNullOrEmpty()) target else null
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
            return if (cleaned == link) null else ClipData.Item(Uri.parse(cleaned))
        }
        return null
    }

    /** [text] with every Instagram link in it cleaned. The rest of the text stays as it was. */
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
     * [url] without the tracking keys, or [url] itself when it has none, isn't an Instagram web
     * link, or can't be read. Never throws.
     */
    fun clean(url: String?): String? {
        if (url == null) return null
        return try {
            cleaned(url)
        } catch (t: Throwable) {
            url
        }
    }

    /** [url] without Meta's click id, fbclid, on any host, or itself when it has none. Never throws. */
    fun withoutClickId(url: String?): String? {
        if (url == null) return null
        return try {
            withoutKeys(url, { keyOf(it) in CLICK_ID }, instagramOnly = false)
        } catch (t: Throwable) {
            url
        }
    }

    private fun cleaned(url: String): String =
        withoutKeys(url, { TRACKING.contains(keyOf(it)) || isRotatingShareId(it) }, instagramOnly = true)

    /**
     * Whether [pair] is the per-share id Instagram 450+ adds under a rotating key: a key of exactly
     * four lowercase ASCII letters that isn't a real key, and a value that is base64 of 8 to 24
     * characters of [a-z0-9]. Both halves have to fit, and the pair goes only off an Instagram link.
     */
    private fun isRotatingShareId(pair: String): Boolean {
        val equals = pair.indexOf('=')
        if (equals != 4) return false
        for (i in 0 until 4) {
            val c = pair[i]
            if (c < 'a' || c > 'z') return false
        }
        if (pair.substring(0, 4) in REAL_FOUR_LETTER_KEYS) return false
        val value = percentDecoded(pair.substring(5))
        if (!value.matches(Regex("[A-Za-z0-9+/]{8,40}={0,2}"))) return false
        return try {
            val decoded = Base64.getDecoder().decode(value)
            if (decoded.size < 8 || decoded.size > 24) return false
            decoded.all { b -> b in 'a'.code.toByte()..'z'.code.toByte() || b in '0'.code.toByte()..'9'.code.toByte() }
        } catch (notBase64: IllegalArgumentException) {
            false
        }
    }

    /** [value] with each valid %XX turned into its character, so a base64 id reads the same escaped or not. */
    private fun percentDecoded(value: String): String {
        if (!value.contains('%')) return value
        val out = StringBuilder(value.length)
        var i = 0
        while (i < value.length) {
            val c = value[i]
            if (c == '%' && i + 2 < value.length &&
                Character.digit(value[i + 1], 16) >= 0 && Character.digit(value[i + 2], 16) >= 0
            ) {
                out.append(Integer.parseInt(value.substring(i + 1, i + 3), 16).toChar())
                i += 2
            } else {
                out.append(c)
            }
            i++
        }
        return out.toString()
    }

    /**
     * [url] without the pairs [drop] picks (given a pair as written), on an Instagram host alone
     * when [instagramOnly].
     */
    private fun withoutKeys(
        url: String,
        drop: (String) -> Boolean,
        instagramOnly: Boolean,
    ): String {
        val colon = url.indexOf(':')
        if (colon <= 0) return url
        val scheme = url.substring(0, colon).lowercase(Locale.ROOT)
        if (scheme != "http" && scheme != "https") return url

        // The fragment starts at the first '#', and a '?' after it is part of the fragment.
        val fragment = url.indexOf('#')
        val end = if (fragment < 0) url.length else fragment
        val query = url.indexOf('?')
        if (query < 0 || query > end) return url
        if (instagramOnly && !isInstagramHost(host(url, colon + 1, query))) return url

        val kept = ArrayList<String>()
        var removed = false
        for (pair in url.substring(query + 1, end).split("&")) {
            if (drop(pair)) {
                removed = true
            } else {
                kept.add(pair)
            }
        }
        if (!removed) return url

        val rest = kept.joinToString("&")
        return url.substring(0, if (rest.isEmpty()) query else query + 1) + rest + url.substring(end)
    }

    /** The key of a `key=value` pair, decoded and lower-cased, or as written when it doesn't decode. */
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

    /** The host between `//` and the path, query or port, lower-cased, or null when there's no authority. */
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

    private fun isInstagramHost(host: String?): Boolean {
        if (host == null) return false
        for (domain in INSTAGRAM_HOSTS) {
            // The dot keeps "notinstagram.com" from matching "instagram.com".
            if (host == domain || host.endsWith(".$domain")) return true
        }
        return false
    }

    /** Whether [scheme] is http or https, ignoring case. */
    fun isWebScheme(scheme: String?): Boolean =
        scheme.equals("http", true) || scheme.equals("https", true)

    private fun keys(vararg keys: String): Set<String> = keys.toSet()
}

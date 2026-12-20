package io.github.nexalloy.revanced.twitter.downloads

import java.net.URI

internal data class MediaVariant(val url: String?, val bitrate: Int?, val mime: String?)

/** HLS playlists are never renamed to MP4. Select the best complete CDN file. */
internal fun bestMp4(variants: Iterable<MediaVariant>): URI? = variants
    .filter { it.mime.equals("video/mp4", ignoreCase = true) }
    .mapNotNull { variant -> videoCdnUri(variant.url)?.let { it to (variant.bitrate ?: 0).coerceAtLeast(0) } }
    .maxByOrNull { it.second }?.first

internal fun videoCdnUri(value: String?): URI? = runCatching {
    val uri = URI(value ?: return null)
    uri.takeIf {
        it.scheme.equals("https", true) && it.host.equals("video.twimg.com", true) &&
            it.userInfo == null && it.fragment == null && (it.port == -1 || it.port == 443) &&
            !it.path.isNullOrBlank() && it.path.length > 1
    }
}.getOrNull()

internal fun downloadFileName(mediaId: String?, time: Long): String {
    val safeId = mediaId.orEmpty().replace(Regex("[^a-zA-Z0-9_-]"), "_").take(80).ifEmpty { "media" }
    return "X_${safeId}_$time.mp4"
}

/** A truncated response must not be published as a completed video. */
internal fun copyMedia(input: java.io.InputStream, output: java.io.OutputStream, expected: Long): Long {
    val buffer = ByteArray(64 * 1024)
    var written = 0L
    while (true) {
        val count = input.read(buffer)
        if (count < 0) break
        output.write(buffer, 0, count)
        written += count
    }
    if (written == 0L || (expected >= 0 && written != expected)) {
        throw java.io.IOException("Incomplete media response")
    }
    return written
}

private val photoPath = Regex("/media/[A-Za-z0-9_-]+(?:\\.[A-Za-z0-9]+)?")

internal fun photoCdnUri(value: String?): URI? = runCatching {
    val uri = URI(value ?: return null)
    uri.takeIf {
        it.scheme.equals("https", true) && it.host.equals("pbs.twimg.com", true) &&
            it.userInfo == null && it.fragment == null && (it.port == -1 || it.port == 443) &&
            photoPath.matches(it.rawPath)
    }
}.getOrNull()

internal fun imageExtension(mime: String?) = when (mime?.substringBefore(';')?.trim()?.lowercase()) {
    "image/jpeg" -> "jpg"
    "image/png" -> "png"
    "image/webp" -> "webp"
    "image/gif" -> "gif"
    "image/avif" -> "avif"
    else -> null
}

internal fun gallerySources(items: List<*>, resolve: (Any) -> URI?): List<URI> =
    items.filterNotNull().mapNotNull { runCatching { resolve(it) }.getOrNull() }.distinct()

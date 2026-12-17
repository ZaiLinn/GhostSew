package io.github.nexalloy.revanced.twitch

import android.content.ContentValues
import android.content.Context
import android.graphics.BitmapFactory
import android.provider.MediaStore
import java.io.DataInputStream
import java.io.EOFException
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

internal const val EMOTE_DIRECTORY = "Pictures/Twitch/Emotes"

internal fun emoteFilename(name: String, mime: String): String {
    val ext = when (mime) {
        "image/png" -> "png"
        "image/gif" -> "gif"
        "image/webp" -> "webp"
        "image/jpeg" -> "jpg"
        else -> error("Unsupported emote format")
    }
    val safe = name.filter { it.isLetterOrDigit() || it == '-' || it == '_' }.take(60)
    return "${safe.ifEmpty { "emote" }}.$ext"
}

// Chat playback deliberately uses small assets. Exports prefer a full-size GIF for
// gallery compatibility, then another encoding at the same scale before downsizing.
internal fun ChatEmote.downloadUrls(): List<String> {
    val base = animated.substringBeforeLast('/')
    return when (provider) {
        EmoteProvider.SEVEN -> (4 downTo 1).flatMap { scale ->
            if (isAnimated) listOf("$base/${scale}x.gif", "$base/${scale}x.webp")
            else listOf("$base/${scale}x.webp")
        }
        EmoteProvider.BTTV -> (3 downTo 1).flatMap { scale ->
            if (isAnimated) listOf("$base/${scale}x", "$base/${scale}x.webp")
            else listOf("$base/${scale}x.png")
        }
        EmoteProvider.FFZ -> listOf(4, 2, 1).flatMap { scale ->
            if (isAnimated) listOf("$base/$scale.gif", "$base/$scale") else listOf("$base/$scale")
        }
    }
}

// Count frame blocks, not magic bytes inside compressed image data. BitmapFactory
// reports image/gif for single-frame posters too.
internal fun hasMultipleEmoteFrames(file: File, mime: String): Boolean = try {
    DataInputStream(file.inputStream().buffered()).use { input ->
        when (mime) {
            "image/gif" -> input.multiFrameGif()
            "image/webp" -> input.multiFrameWebP(file.length())
            else -> false
        }
    }
} catch (_: EOFException) {
    false
}

private fun DataInputStream.skipFully(count: Int) {
    if (count < 0 || skipBytes(count) != count) throw EOFException()
}

private fun DataInputStream.multiFrameGif(): Boolean {
    fun skipPalette(flags: Int) {
        if (flags and 0x80 != 0) skipFully(3 shl ((flags and 7) + 1))
    }
    skipFully(10) // Signature and canvas dimensions already checked by BitmapFactory.
    val flags = readUnsignedByte()
    skipFully(2)
    skipPalette(flags)
    var frames = 0
    while (true) {
        when (readUnsignedByte()) {
            0x3b -> return frames > 1
            0x21 -> readUnsignedByte() // Extension label.
            0x2c -> {
                skipFully(8)
                skipPalette(readUnsignedByte())
                readUnsignedByte() // LZW minimum code size.
                frames++
            }
            else -> return false
        }
        while (true) {
            val size = readUnsignedByte()
            if (size == 0) break
            skipFully(size)
        }
    }
}

private fun DataInputStream.multiFrameWebP(length: Long): Boolean {
    if (readInt() != 0x52494646 || Integer.reverseBytes(readInt()).toLong() != length - 8 ||
        readInt() != 0x57454250) return false // RIFF ... WEBP
    var remaining = length - 12
    var frames = 0
    while (remaining >= 8) {
        val type = readInt()
        val size = Integer.reverseBytes(readInt())
        if (size < 0 || size > remaining - 8) return false
        if (type == 0x414E4D46 && size > 16) frames++ // ANMF header plus frame data.
        val padded = size + (size and 1)
        skipFully(padded)
        remaining -= 8 + padded
    }
    return remaining == 0L && frames > 1
}

private const val MAX_DOWNLOAD_BYTES = 32 * 1024 * 1024

// Keep large originals out of the thumbnail cache and avoid decoding or re-encoding frames.
private fun fetchEmote(url: String, file: File): String? {
    val connection = URL(url).openConnection() as HttpURLConnection
    try {
        connection.connectTimeout = 4000
        connection.readTimeout = 6000
        connection.instanceFollowRedirects = false
        if (connection.responseCode != 200 || connection.contentLengthLong > MAX_DOWNLOAD_BYTES) return null
        connection.inputStream.use { input ->
            file.outputStream().buffered().use { output ->
                val buffer = ByteArray(16384)
                var total = 0
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    total += count
                    if (total > MAX_DOWNLOAD_BYTES) return null
                    output.write(buffer, 0, count)
                }
                if (connection.contentLengthLong >= 0 && total.toLong() != connection.contentLengthLong) return null
            }
        }
    } finally {
        connection.disconnect()
    }
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.path, bounds)
    if (bounds.outWidth !in 1..4096 || bounds.outHeight !in 1..4096) return null
    return bounds.outMimeType
}

internal fun ChatEmote.fetchDownload(file: File, fetch: (String, File) -> String?): String? {
    for (url in downloadUrls()) {
        try {
            val type = fetch(url, file) ?: continue
            if (isAnimated && !hasMultipleEmoteFrames(file, type)) continue
            return type
        } catch (_: IOException) {
            // Try another rendition if the CDN interrupted this one.
        }
    }
    return null
}

internal fun downloadEmote(context: Context, emote: ChatEmote): Boolean {
    val file = File.createTempFile("nexalloy-emote-", ".tmp", context.cacheDir)
    try {
        val mime = emote.fetchDownload(file, ::fetchEmote) ?: return false
        saveEmote(context, emote.name, file, mime)
        return true
    } finally {
        file.delete()
    }
}

private fun saveEmote(context: Context, name: String, file: File, mime: String) {
    val resolver = context.contentResolver
    val values = ContentValues().apply {
        put(MediaStore.MediaColumns.DISPLAY_NAME, emoteFilename(name, mime))
        put(MediaStore.MediaColumns.MIME_TYPE, mime)
        put(MediaStore.MediaColumns.RELATIVE_PATH, EMOTE_DIRECTORY)
        put(MediaStore.MediaColumns.IS_PENDING, 1)
    }
    val uri = checkNotNull(resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values))
    try {
        checkNotNull(resolver.openOutputStream(uri)).use { output ->
            file.inputStream().use { it.copyTo(output) }
        }
        values.clear()
        values.put(MediaStore.MediaColumns.IS_PENDING, 0)
        check(resolver.update(uri, values, null, null) > 0)
    } catch (failure: Exception) {
        resolver.delete(uri, null, null)
        throw failure
    }
}

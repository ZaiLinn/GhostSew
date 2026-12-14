package io.github.nexalloy.revanced.twitch

import android.content.ContentValues
import android.content.Context
import android.provider.MediaStore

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

internal fun saveEmote(context: Context, name: String, data: ByteArray, mime: String) {
    val resolver = context.contentResolver
    val values = ContentValues().apply {
        put(MediaStore.MediaColumns.DISPLAY_NAME, emoteFilename(name, mime))
        put(MediaStore.MediaColumns.MIME_TYPE, mime)
        put(MediaStore.MediaColumns.RELATIVE_PATH, EMOTE_DIRECTORY)
        put(MediaStore.MediaColumns.IS_PENDING, 1)
    }
    val uri = checkNotNull(resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values))
    try {
        checkNotNull(resolver.openOutputStream(uri)).use { it.write(data) }
        values.clear()
        values.put(MediaStore.MediaColumns.IS_PENDING, 0)
        check(resolver.update(uri, values, null, null) > 0)
    } catch (failure: Exception) {
        resolver.delete(uri, null, null)
        throw failure
    }
}

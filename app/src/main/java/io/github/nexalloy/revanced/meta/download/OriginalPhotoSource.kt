package io.github.nexalloy.revanced.meta.download

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.io.IOException
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URI

internal data class OriginalPhoto(val uri: URI, val width: Int, val height: Int) {
    val area: Long get() = width.toLong() * height
}

internal fun originalPhotoFromResponse(json: String, mediaId: String, minimumArea: Long): OriginalPhoto? {
    val parsed = runCatching { JsonParser.parseString(json) }.getOrNull()?.takeIf { it.isJsonObject } ?: return null
    val root = parsed.asJsonObject
    fun find(media: JsonObject): JsonObject? {
        val id = (media.get("pk")?.takeIf { !it.isJsonNull && it.isJsonPrimitive }
            ?: media.get("id")?.takeIf { !it.isJsonNull && it.isJsonPrimitive })
            ?.let { runCatching { it.asString.substringBefore('_') }.getOrNull() }
        if (id == mediaId) return media
        val carousel = media.get("carousel_media")?.takeIf { it.isJsonArray }?.asJsonArray ?: return null
        for (child in carousel) {
            if (child.isJsonObject) find(child.asJsonObject)?.let { return it }
        }
        return null
    }
    val items = root.get("items")?.takeIf { it.isJsonArray }?.asJsonArray ?: return null
    val media = items.firstNotNullOfOrNull {
        if (it.isJsonObject) find(it.asJsonObject) else null
    } ?: return null
    return media.get("image_versions2")?.takeIf { it.isJsonObject }?.asJsonObject?.get("candidates")?.takeIf { it.isJsonArray }?.asJsonArray
        ?.mapNotNull { item ->
            runCatching {
                val candidate = item.asJsonObject
                val width = candidate.get("width").asInt
                val height = candidate.get("height").asInt
                val uri = URI(candidate.get("url").asString)
                if (width <= 0 || height <= 0 || !IgxMediaSaver.isAllowedMediaUri(uri)) null
                else OriginalPhoto(uri, width, height)
            }.getOrNull()
        }?.filter { it.area > minimumArea }?.maxByOrNull { it.area }
}

/** Only the fixed Instagram API receives the in-process session header; CDN requests never do. */
internal fun requestOriginalPhoto(mediaId: String, minimumArea: Long, authorization: String): OriginalPhoto? {
    if (!mediaId.matches(Regex("[0-9]+"))) return null
    val connection = URI("https://i.instagram.com/api/v1/media/$mediaId/info/").toURL().openConnection() as HttpURLConnection
    connection.instanceFollowRedirects = false
    connection.connectTimeout = 15_000
    connection.readTimeout = 20_000
    connection.setRequestProperty("Authorization", authorization)
    // The tablet media-info route exposes larger signed candidates than Android feed models.
    connection.setRequestProperty("User-Agent", "Instagram 361.0.0.35.82 (iPad13,8; iOS 18_0; en_US; en-US; scale=2.00; 2048x2732; 674117118) AppleWebKit/420+")
    connection.setRequestProperty("X-IG-App-ID", "124024574287414")
    connection.setRequestProperty("X-IG-Capabilities", "36r/F/8=")
    connection.setRequestProperty("Accept", "application/json")
    connection.setRequestProperty("Accept-Encoding", "identity")
    try {
        if (connection.responseCode != 200) throw IOException("Media info HTTP ${connection.responseCode}")
        val body = connection.inputStream.use { stream ->
            val output = ByteArrayOutputStream()
            val buffer = ByteArray(16 * 1024)
            while (true) {
                val count = stream.read(buffer)
                if (count < 0) break
                if (output.size() + count > 4 * 1024 * 1024) throw IOException("Media info too large")
                output.write(buffer, 0, count)
            }
            output.toString("UTF-8")
        }
        return originalPhotoFromResponse(body, mediaId, minimumArea)
    } finally {
        connection.disconnect()
    }
}

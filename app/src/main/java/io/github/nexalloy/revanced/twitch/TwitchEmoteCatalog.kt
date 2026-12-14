package io.github.nexalloy.revanced.twitch

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import java.io.Reader
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

internal data class ChatEmote(
    val id: String, val still: String, val animated: String = still,
    val name: String = "", val originalName: String? = null, val owner: String? = null,
    val global: Boolean = false, val aspect: Float = 1f, val zeroWidth: Boolean = false,
) {
    val identity = EmoteKey(id, name, global)
    val isAnimated get() = animated != still

    // Try another animated encoding or a smaller animation before retrying.
    // Never substitute a static poster for a provider-declared animation.
    fun playbackUrls(): List<String> {
        if (!isAnimated) return listOf(still)
        return when (provider) {
            EmoteProvider.SEVEN -> {
                val base = animated.substringBeforeLast('/')
                listOf("$base/2x.webp", animated, "$base/1x.webp", "$base/1x.gif")
            }
            EmoteProvider.BTTV -> listOf(animated, animated.removeSuffix("2x") + "1x")
            EmoteProvider.FFZ -> listOf(animated, animated.substringBeforeLast('/') + "/1").distinct()
        }
    }

    // BTTV does not always provide dimensions. Keep decoded values out of equality/hashCode.
    @Volatile private var measured = 0f
    val ratio get() = if (measured > 0f) measured else aspect
    fun measure(width: Int, height: Int): Boolean {
        if (width <= 0 || height <= 0) return false
        val value = (width.toFloat() / height).coerceIn(0.25f, 4f)
        if (ratio == value) return false
        measured = value
        return true
    }

    val provider get() = when (id.substringBefore('_')) {
        "nx7" -> EmoteProvider.SEVEN
        "nxb" -> EmoteProvider.BTTV
        else -> EmoteProvider.FFZ
    }
    val platform get() = when (id.substringBefore('_')) {
        "nx7" -> "7TV"
        "nxb" -> "BetterTTV"
        "nxf" -> "FrankerFaceZ"
        else -> null
    }
}

private val assetId = Regex("[A-Za-z0-9_-]{1,64}")
private fun JsonObject.string(key: String) = get(key)?.takeIf { it.isJsonPrimitive }?.asString

internal enum class EmoteProvider(val global: String, val channel: String) {
    SEVEN("https://7tv.io/v3/emote-sets/global", "https://7tv.io/v3/users/twitch/"),
    BTTV("https://api.betterttv.net/3/cached/emotes/global", "https://api.betterttv.net/3/cached/users/twitch/"),
    FFZ("https://api.frankerfacez.com/v1/set/global", "https://api.frankerfacez.com/v1/room/id/");

    val preferenceKey get() = "twitch_emotes_" + name.lowercase()
    val title get() = if (this == SEVEN) "7TV" else name

    fun parse(reader: Reader, globalSet: Boolean): Map<String, ChatEmote> = buildMap {
        fun add(item: JsonObject) {
            val name = item.string(if (this@EmoteProvider == BTTV) "code" else "name") ?: return
            if (name.length !in 1..100 || name.any(Char::isWhitespace)) return
            val id = item.string("id")?.takeIf(assetId::matches) ?: return
            fun aspect(size: JsonObject): Float {
                val w = size.string("width")?.toIntOrNull() ?: return 1f
                val h = size.string("height")?.toIntOrNull() ?: return 1f
                return if (w > 0 && h > 0) (w.toFloat() / h).coerceIn(0.25f, 4f) else 1f
            }
            val emote = when (this@EmoteProvider) {
                SEVEN -> {
                    val data = item.getAsJsonObject("data") ?: return
                    // Aliases and merged emotes can refer to a different CDN asset.
                    val host = data.getAsJsonObject("host") ?: return
                    val key = host.string("url")?.substringAfterLast('/')?.takeIf(assetId::matches) ?: return
                    val base = "https://cdn.7tv.app/emote/$key/2x"
                    val animated = data.string("animated") == "true" || host.get("files")
                        ?.takeIf { it.isJsonArray }?.asJsonArray?.any {
                            it.isJsonObject && (it.asJsonObject.string("frame_count")?.toIntOrNull() ?: 0) > 1
                        } == true
                    val still = if (animated) "${base}_static.webp" else "$base.webp"
                    val size = host.get("files")?.takeIf { it.isJsonArray }?.asJsonArray
                        ?.asSequence()
                        ?.filter { it.isJsonObject }
                        ?.map { it.asJsonObject }
                        ?.firstOrNull {
                            (it.string("width")?.toIntOrNull() ?: 0) > 0 &&
                                (it.string("height")?.toIntOrNull() ?: 0) > 0
                        }
                    ChatEmote("nx7_$key", still, if (animated) "$base.gif" else still,
                        aspect = size?.let(::aspect) ?: 1f,
                        zeroWidth = (data.string("flags")?.toIntOrNull() ?: 0) and 256 != 0 ||
                            (item.string("flags")?.toIntOrNull() ?: 0) and 1 != 0)
                }
                BTTV -> {
                    val base = "https://cdn.betterttv.net/emote/$id/2x"
                    val animated = item.string("animated") == "true" || item.string("imageType") == "gif"
                    ChatEmote("nxb_$id", "$base.png", if (animated) base else "$base.png",
                        aspect = aspect(item), zeroWidth = item.string("modifier") == "true")
                }
                FFZ -> {
                    fun image(field: String): String? {
                        val urls = item.get(field)?.takeIf { it.isJsonObject }?.asJsonObject ?: return null
                        val url = urls.string("2") ?: urls.string("1") ?: return null
                        val path = url.removePrefix("https:").removePrefix("//cdn.frankerfacez.com/emote/$id/")
                        if (path !in setOf("1", "2", "animated/1", "animated/2")) return null
                        return "https://cdn.frankerfacez.com/emote/$id/$path"
                    }
                    val still = image("urls") ?: return
                    ChatEmote("nxf_$id", still, image("animated") ?: still, aspect = aspect(item))
                }
            }
            val metadata = item.get("data")?.takeIf { it.isJsonObject }?.asJsonObject ?: item
            val owner = (metadata.get("owner") ?: metadata.get("user"))?.takeIf { it.isJsonObject }?.asJsonObject
            put(name, emote.copy(
                name = name,
                originalName = metadata.string("name")?.takeUnless { it == name },
                owner = owner?.string("display_name") ?: owner?.string("displayName") ?: owner?.string("username")
                    ?: owner?.string("name"),
                global = globalSet,
            ))
        }

        when (this@EmoteProvider) {
            SEVEN -> {
                // Stream the large channel response instead of retaining every owner and image variant.
                fun readSet(input: JsonReader, nested: Boolean) {
                    input.beginObject()
                    while (input.hasNext()) {
                        val field = input.nextName()
                        when {
                            nested && field == "emote_set" && input.peek() == JsonToken.BEGIN_OBJECT ->
                                readSet(input, false)
                            !nested && field == "emotes" -> {
                                input.beginArray()
                                while (input.hasNext()) add(JsonParser.parseReader(input).asJsonObject)
                                input.endArray()
                            }
                            else -> input.skipValue()
                        }
                    }
                    input.endObject()
                }
                readSet(JsonReader(reader), !globalSet)
            }
            BTTV -> {
                val root = JsonParser.parseReader(reader)
                if (globalSet) root.asJsonArray.forEach { add(it.asJsonObject) }
                else for (key in listOf("sharedEmotes", "channelEmotes")) {
                    root.asJsonObject.getAsJsonArray(key)?.forEach { add(it.asJsonObject) }
                }
            }
            FFZ -> {
                val root = JsonParser.parseReader(reader).asJsonObject
                val sets = root.getAsJsonObject("sets")
                val ids = if (globalSet) root.getAsJsonArray("default_sets").map { it.asString }
                else listOfNotNull(root.getAsJsonObject("room").string("set"))
                for (id in ids) sets.getAsJsonObject(id)?.getAsJsonArray("emoticons")?.forEach { add(it.asJsonObject) }
            }
        }
    }

    fun fetch(room: String): Map<String, ChatEmote> {
        val connection = URL(if (room.isEmpty()) global else channel + room).openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 5000
            connection.readTimeout = 8000
            connection.instanceFollowRedirects = false
            if (connection.responseCode == 404) return emptyMap()
            check(connection.responseCode == 200)
            return connection.inputStream.bufferedReader().use { parse(it, room.isEmpty()) }
        } finally {
            connection.disconnect()
        }
    }
}

internal class TwitchEmoteCatalog(
    private val cache: EmoteSetCache? = null,
    val enabled: Set<EmoteProvider> = EmoteProvider.entries.toSet(),
    private val fetch: (EmoteProvider, String) -> Map<String, ChatEmote> = { provider, room -> provider.fetch(room) },
) {
    @Volatile var revision = 0L
        private set
    var onUpdate: ((String, EmoteProvider) -> Unit)? = null

    private class Room {
        val sources = mutableMapOf<EmoteProvider, Map<String, ChatEmote>>()
        var refreshAt = 0L
        var loading = 0
        var failed = false
        var codes: Map<String, ChatEmote> = emptyMap()
    }

    private val rooms = LinkedHashMap<String, Room>(16, 0.75f, true)
    private val workers = ThreadPoolExecutor(6, 6, 30, TimeUnit.SECONDS, ArrayBlockingQueue(36)).apply {
        allowCoreThreadTimeOut(true)
    }

    // Only immutable snapshots leave the lock. Never block the WebSocket thread on HTTP.
    @Synchronized
    fun lookup(room: String): Map<String, ChatEmote> {
        if (enabled.isEmpty()) return emptyMap()
        val entry = rooms.getOrPut(room) { Room() }
        if (rooms.size > 12) {
            rooms.remove(rooms.keys.first())
            revision++
        }
        if (entry.loading == 0 && System.nanoTime() >= entry.refreshAt) {
            entry.loading = enabled.size
            entry.failed = false
            for (provider in enabled) {
                try {
                    workers.execute {
                        val result = try {
                            cache?.obtain(provider, room) { stale ->
                                if (publishCached(entry, provider, stale)) onUpdate?.invoke(room, provider)
                            } ?: fetch(provider, room)
                        } catch (_: Exception) { null }
                        complete(entry, provider, result)
                        onUpdate?.invoke(room, provider)
                    }
                } catch (_: java.util.concurrent.RejectedExecutionException) {
                    complete(entry, provider, null)
                }
            }
        }
        return entry.codes
    }

    @Synchronized
    fun source(room: String, provider: EmoteProvider): Map<String, ChatEmote> {
        if (provider !in enabled) return emptyMap()
        lookup(room)
        return rooms[room]?.sources?.get(provider).orEmpty()
    }

    @Synchronized
    fun loading(room: String) = (rooms[room]?.loading ?: 0) > 0

    @Synchronized
    private fun publishCached(entry: Room, provider: EmoteProvider, stale: Map<String, ChatEmote>): Boolean {
        if (provider in entry.sources) return false
        publish(entry, provider, stale)
        return true
    }

    private fun publish(entry: Room, provider: EmoteProvider, result: Map<String, ChatEmote>) {
        entry.sources[provider] = result
        entry.codes = buildMap {
            // Stable priority regardless of network completion order.
            for (source in EmoteProvider.entries.reversed()) entry.sources[source]?.let { putAll(it) }
        }
        revision++
    }

    @Synchronized
    private fun complete(entry: Room, provider: EmoteProvider, result: Map<String, ChatEmote>?) {
        if (result == null) entry.failed = true else publish(entry, provider, result)
        if (--entry.loading == 0) {
            entry.refreshAt = System.nanoTime() + TimeUnit.MINUTES.toNanos(if (entry.failed) 2 else 30)
        }
    }
}

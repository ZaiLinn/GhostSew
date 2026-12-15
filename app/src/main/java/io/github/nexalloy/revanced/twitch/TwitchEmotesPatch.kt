package io.github.nexalloy.revanced.twitch

import io.github.nexalloy.requireSignature
import io.github.nexalloy.patch
import io.github.nexalloy.hookMethod

internal val TwitchThirdPartyEmotes = patch(
    "Third-party emotes",
    "Show 7TV, BetterTTV and FrankerFaceZ emotes in chat. Tap the input grid to browse or type a prefix. Fetches public sets by channel ID.",
    use = false, prewarmDexKit = false,
) {
    val enabled = EmoteProvider.entries.filterTo(linkedSetOf()) { getPatchString(it.preferenceKey, "on") != "off" }
    if (enabled.isEmpty()) return@patch
    val incoming = chatMessageTarget()
    val image = ::twitchImageSourceConstructor.constructor.requireSignature(
        android.content.Context::class.java, String::class.java, Double::class.javaPrimitiveType, Double::class.javaPrimitiveType, null,
    )
    val limit = chatAnimationLimit(getPatchString(TWITCH_PREF_ANIMATION_LIMIT, TWITCH_ANIMATION_DEFAULT))
    val thumbs = EmoteThumbnails(appContext.cacheDir, limit)
    val sets = EmoteSetCache(appContext.cacheDir)
    val catalog = TwitchEmoteCatalog(cache = sets, enabled = enabled)
    val recentStore = RecentEmoteStore(java.io.File(appContext.filesDir, "nexalloy-recent-emotes-v1"))
    twitchEmoteHeightScale = getPatchString(TWITCH_PREF_EMOTE_SCALE, "1.85").toFloatOrNull()
        ?.coerceIn(1.2f, 2.5f) ?: 1.85f
    val favoriteStore = RecentEmoteStore(java.io.File(appContext.filesDir, "nexalloy-favorite-emotes-v1"))
    val emotes = TwitchEmotes(catalog, recentStore, favoriteStore, catalog::lookup)
    val update = installEmoteInput(classLoader, emotes, thumbs)
    // Fabric uses obfuscated text layout and update classes. Other versions can still
    // display the static provider image through the normal Twitch IRC image path.
    val refreshChat = if (installedVersionName == TWITCH_322) {
        installInlineEmotes(classLoader, emotes, thumbs)
    } else null
    catalog.onUpdate = { room, provider ->
        update()
        refreshChat?.invoke(room)
        if (provider == EmoteProvider.SEVEN && room.isNotEmpty() && room == emotes.inputRoom) {
            thumbs.warm(emotes.picker(provider, "").take(32).map { it.value.playbackUrls().first() })
        }
    }
    runCatching { installEmoteDetails(emotes, thumbs) }.onFailure {
        de.robv.android.xposed.XposedBridge.log("NexAlloy Twitch: emote details unavailable ($it)")
    }
    // React Native ImageSource. Only resolve IDs that we inserted into received messages.
    image.hookMethod {
        before { param ->
            val uri = param.args[1] as? String ?: return@before
            emotes.image(uri, staticOnly = refreshChat == null)?.let { param.args[1] = it }
        }
    }
    // WebSocketModule's incoming text callback, before parsePrivmsgLine sees the IRC tags.
    incoming.hookMethod {
        before { param ->
            val frame = param.args[1] as? String ?: return@before
            param.args[1] = emotes.receive(frame)
        }
    }
}

private const val EMOTE_URL = "https://static-cdn.jtvnw.net/emoticons/v2/"
private val roomId = Regex("[1-9][0-9]{0,19}")
internal val emoteWords = Regex("\\S+")
private val nativeRange = Regex("(?:[:,])([0-9]+)-([0-9]+)")

internal class TwitchEmotes(
    private val catalog: TwitchEmoteCatalog? = null,
    private val recentStore: RecentEmoteStore? = null,
    private val favoriteStore: RecentEmoteStore? = null,
    private val lookup: (String) -> Map<String, ChatEmote>,
) {
    val providers = catalog?.enabled ?: EmoteProvider.entries.toSet()
    private val images = LinkedHashMap<String, ChatEmote>(128, 0.75f, true)

    @Volatile var inputRoom: String? = null
        private set

    private val recent = recentStore?.load()?.toMutableList() ?: mutableListOf()

    private val favorites = favoriteStore?.load()?.associateByTo(linkedMapOf()) { it.identity } ?: linkedMapOf()
    private var index: EmoteSearch? = null

    @Synchronized fun isFavorite(emote: ChatEmote) = emote.identity in favorites

    @Synchronized fun toggleFavorite(emote: ChatEmote) {
        val key = emote.identity
        if (favorites.remove(key) == null) favorites[key] = emote
        favoriteStore?.save(favorites.values.toList())
        index = null
    }

    @Synchronized fun remember(emote: ChatEmote) {
        if (recent.firstOrNull() == emote) return
        index = null
        recent.removeAll { it.name == emote.name && it.platform == emote.platform && it.global == emote.global }
        recent.add(0, emote)
        if (recent.size > 100) recent.removeAt(recent.lastIndex)
        recentStore?.save(recent.toList())
    }

    @Synchronized fun clearRecent() {
        index = null
        recent.clear()
        recentStore?.save(emptyList())
    }

    private fun source(room: String, provider: EmoteProvider): Map<String, ChatEmote> =
        catalog?.source(room, provider) ?: lookup(room).filterValues { it.provider == provider }

    private fun available(old: ChatEmote): ChatEmote? {
        val room = if (old.global) "" else inputRoom ?: return null
        return source(room, old.provider)[old.name]?.takeIf { it.id == old.id }
    }

    @Synchronized fun recentEmotes() = savedItems(recent)
    @Synchronized fun favoriteEmotes() = savedItems(favorites.values.reversed())

    private fun savedItems(items: List<ChatEmote>) = items.filter { it.provider in providers }.map { old ->
        val current = available(old)
        PickerItem(current ?: old, current != null)
    }

    // Twitch transmits names only. Keep the selected source local to this room.
    private val choices = mutableMapOf<String, ChatEmote>()
    private var choiceRoom: String? = null
    @Synchronized fun choose(emote: ChatEmote) {
        if (choiceRoom != inputRoom) choices.clear()
        choiceRoom = inputRoom
        choices[emote.name] = emote
    }

    @Synchronized private fun chosen(name: String): ChatEmote? =
        if (choiceRoom == inputRoom) choices[name]?.let(::available) else null

    fun picker(provider: EmoteProvider, search: String): List<Map.Entry<String, ChatEmote>> {
        val channel = inputRoom?.let { source(it, provider) }.orEmpty()
        val global = source("", provider)
        return (channel.entries.sortedBy { it.key } + global.entries.sortedBy { it.key })
            .filter { it.key.contains(search, ignoreCase = true) }
    }

    @Synchronized fun search(query: String): List<EmoteEntry> {
        val room = inputRoom
        val revision = catalog?.revision ?: 0L
        val cached = index
        if (cached != null && cached.room == room && cached.revision == revision) return cached.find(query)
        val entries = if (catalog == null) {
            (room?.let { lookup(it).entries }.orEmpty() + lookup("").entries).distinctBy { it.key }
        } else providers.flatMap { provider ->
            room?.let { source(it, provider).entries }.orEmpty().toList() + source("", provider).entries
        }
        val ranked = EmoteSearch(room, revision, entries, favorites.keys,
            recent.mapIndexed { i, item -> item.identity to i }.toMap())
        index = ranked
        return ranked.find(query)
    }

    fun suggestions(query: String): List<EmoteEntry> =
        if (inputRoom == null || query.isBlank()) emptyList() else search(query).take(40)

    fun image(uri: String, staticOnly: Boolean = false): String? {
        if (!uri.startsWith("${EMOTE_URL}nx")) return null
        val end = uri.indexOf('/', EMOTE_URL.length)
        if (end < 0) return null
        val id = uri.substring(EMOTE_URL.length, end)
        val emote = synchronized(images) { images[id] } ?: return null
        // A host request for /static/ must not downgrade a third-party animation.
        return if (staticOnly) emote.still else emote.animated
    }

    fun details(uri: String): ChatEmote? {
        val key = when {
            uri.startsWith("https://cdn.7tv.app/emote/") -> "nx7_"
            uri.startsWith("https://cdn.betterttv.net/emote/") -> "nxb_"
            uri.startsWith("https://cdn.frankerfacez.com/emote/") -> "nxf_"
            else -> return null
        } + uri.substringAfter("/emote/").substringBefore('/')
        return synchronized(images) { images[key] }?.takeIf { it.still == uri || it.animated == uri }
    }

    val inline = InlineEmotes { room, name -> lookup(room)[name] ?: lookup("")[name] }
    fun loading(room: String) = catalog?.let { it.loading(room) || it.loading("") } == true
    @Volatile var inlineEnabled = false

    fun outgoing(frame: String) {
        if (frame.length > 4096) return
        val command = if (frame.startsWith('@')) frame.substringAfter(' ') else frame
        if (!command.startsWith("PRIVMSG #")) return
        val body = command.substringAfter(" :", "").trimEnd()
        for (emote in draftEmotes(body).values) remember(emote)
    }

    fun draftEmotes(body: String): Map<String, ChatEmote> {
        val room = inputRoom ?: return emptyMap()
        if (body.isBlank() || body.startsWith('/') || body.length > 2048) return emptyMap()
        val matches = mutableMapOf<String, ChatEmote>()
        val channel = lookup(room)
        val global = lookup("")
        if (loading(room)) inline.pending(room, body)
        for (word in emoteWords.findAll(body)) {
            val emote = chosen(word.value) ?: channel[word.value] ?: global[word.value] ?: continue
            matches[word.value] = emote
            inline.register(room, body, emote)
        }
        return matches
    }

    fun receive(frame: String): String {
        if ("room-id=" !in frame || frame.length > 256 * 1024) return frame
        if ('\n' !in frame) return line(frame)
        // Preserve the original CRLF delimiters, including the final empty line.
        return frame.split('\n').joinToString("\n") { line(it) }
    }

    private fun line(raw: String): String {
        if (!raw.startsWith('@') || raw.length > 16384) return raw
        val end = raw.indexOf(' ')
        if (end < 0 || !raw.startsWith(" :", end)) return raw
        val command = raw.indexOf(' ', end + 2)
        if (command < 0) return raw
        val state = raw.startsWith(" ROOMSTATE #", command)
        if (!state && !raw.startsWith(" PRIVMSG #", command)) return raw
        val tags = raw.substring(1, end).split(';')
        fun tag(key: String) = tags.firstOrNull { it.startsWith(key) }?.substring(key.length)
        val room = tag("room-id=")?.takeIf(roomId::matches) ?: return raw
        // The composer belongs to the joined room, even for messages from shared channels.
        inputRoom = room
        val source = tag("source-room-id=")?.takeIf(roomId::matches) ?: room
        val global = lookup("")
        val channel = lookup(source)
        if (state) return raw
        val separator = raw.indexOf(" :", command)
        if (separator < 0) return raw
        val body = raw.substring(separator + 2).removeSuffix("\r")
        if (body.startsWith('\u0001') || body.length > 2048) return raw

        // Twitch's end offset is inclusive. Use Unicode code points, not UTF-16 indices.
        val native = tag("emotes=")
        val occupied = nativeRange.findAll(native.orEmpty()).map {
            val start = it.groupValues[1].toIntOrNull() ?: -1
            val last = it.groupValues[2].toIntOrNull() ?: -1
            start..last
        }.toList()
        if (occupied.any { it.first < 0 || it.isEmpty() }) return raw
        val local = inlineEnabled && room == inputRoom
        if (local && loading(source)) inline.pending(room, body, source)
        if (channel.isEmpty() && global.isEmpty()) return raw
        val stack = local && emoteWords.findAll(body).any {
            (channel[it.value] ?: global[it.value])?.zeroWidth == true
        }
        val extra = linkedMapOf<ChatEmote, MutableList<String>>()
        var previous = 0
        var offset = 0
        for (word in emoteWords.findAll(body)) {
            val emote = channel[word.value] ?: global[word.value] ?: continue
            val first = offset + body.codePointCount(previous, word.range.first)
            previous = word.range.last + 1
            offset = first + body.codePointCount(word.range.first, previous)
            if (occupied.any { it.first < offset && it.last >= first }) continue
            if (local && (emote.isAnimated || stack || emote.ratio > 1.25f || emote.provider == EmoteProvider.BTTV)) {
                inline.register(room, body, emote)
                continue
            }
            extra.getOrPut(emote) { mutableListOf() }.add("$first-${offset - 1}")
        }
        if (extra.isEmpty()) return raw
        val added = extra.entries.joinToString("/") { (e, ranges) -> "${e.id}:${ranges.joinToString(",")}" }
        synchronized(images) {
            for (e in extra.keys) images[e.id] = e
            while (images.size > 8192) images.remove(images.keys.first())
        }
        val value = if (native.isNullOrEmpty()) added else "$native/$added"
        val existing = raw.substring(1, end)
        val updated = if (native == null) "$existing;emotes=$value"
        else tags.joinToString(";") { if (it.startsWith("emotes=")) "emotes=$value" else it }
        return "@$updated" + raw.substring(end)
    }
}

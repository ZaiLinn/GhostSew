package io.github.nexalloy.revanced.twitch

import android.view.View
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import org.junit.jupiter.api.Assumptions.assumeTrue
import kotlin.test.*

class TwitchEmotesTest {
    @Test fun `official tray remains the only reservation during repeated switches`() {
        repeat(50) {
            assertEquals(0, pickerMargin(771, 0, sharing = true))
            assertEquals(0, pickerMargin(771, 771, sharing = true))
        }
    }

    @Test fun `official and third party picker switches preserve the opening tap`() {
        val gesture = PickerGesture<Any>()
        val picker = Any()
        gesture.begin(null, false)
        assertFalse(gesture.finish(picker, false))
        gesture.begin(picker, false)
        assertFalse(gesture.consume)
        assertTrue(gesture.finish(picker, false))
        gesture.begin(picker, true)
        assertTrue(gesture.consume)
        assertTrue(gesture.finish(picker, false))
        assertFalse(gesture.consume)
        gesture.begin(picker, true)
        assertFalse(gesture.finish(picker, true))
        gesture.begin(picker, false)
        assertFalse(gesture.finish(Any(), false))
    }

    @Test fun `one back sequence closes only the original standalone picker`() {
        val back = PickerGesture<Any>()
        val panel = Any()
        back.begin(panel, true)
        assertTrue(back.consume)
        assertTrue(back.finish(panel, false))
        assertFalse(back.consume)
        assertFalse(back.finish(panel, false))
        back.begin(null, true)
        assertFalse(back.consume)
        back.begin(panel, true)
        assertFalse(back.finish(Any(), false))
        back.begin(panel, true)
        assertFalse(back.finish(panel, true))
    }

    @Test fun `monotonic margin reserve never oscillates under lagged layout gaps`() {
        val reserve = MarginReserve(772)
        // Acquiring while IME closes: glitches upward in nativeGap never pull margin back down.
        val acquiringGaps = listOf(772, 600, 772, 400, 650, 200, 0, 772, 0)
        var prev = 0
        for (gap in acquiringGaps) {
            val next = reserve.update(gap, sharing = false)
            assertTrue(next >= prev, "Acquiring margin regressed from $prev to $next on gap $gap")
            assertTrue(next in 0..772)
            prev = next
        }
        assertEquals(772, reserve.applied)

        // Releasing while IME opens: glitches downward in nativeGap never push margin back up.
        reserve.beginRelease()
        val releasingGaps = listOf(0, 200, 0, 450, 100, 772, 0)
        for (gap in releasingGaps) {
            val next = reserve.update(gap, sharing = false)
            assertTrue(next <= prev, "Releasing margin regressed from $prev to $next on gap $gap")
            assertTrue(next in 0..772)
            prev = next
        }
        assertEquals(0, reserve.applied)
    }

    @Test fun `sharing takeover hands off from native tray to keyboard without dropping chat`() {
        val reserve = MarginReserve(772)
        assertEquals(0, reserve.update(0, sharing = true))
        // Native tray unmounts before keyboard appears: take over full height immediately, then release monotonically.
        assertEquals(772, reserve.takeOver(nativeGap = 0))
        assertEquals(572, reserve.update(nativeGap = 200, sharing = false))
        assertEquals(572, reserve.update(nativeGap = 50, sharing = false))
        assertEquals(0, reserve.update(nativeGap = 772, sharing = false))
    }

    @Test fun `ime arrival waits for animation window before handing off to keyboard`() {
        val full = ImeArrival(772, start = 0, minDelayMs = 260)
        assertFalse(full.ready(0, 50))
        assertFalse(full.ready(772, 16))
        assertFalse(full.ready(772, 259))
        assertTrue(full.ready(772, 260))

        val shorter = ImeArrival(850, start = 0, minDelayMs = 260)
        assertFalse(shorter.ready(680, 16))
        assertFalse(shorter.ready(680, 259))
        assertTrue(shorter.ready(680, 260))
    }

    @Test fun `only unchanged landscape docks outside portrait bounds need recalculation`() {
        for (left in listOf(797, 825, 879)) {
            val dock = MiniDock(left, 685, 419, 235)
            assertTrue(dock.needsRedock(1080, 2296, dock))
            assertFalse(dock.needsRedock(2376, 1080, dock))
            assertFalse(dock.needsRedock(2039, 1337, dock))
            assertFalse(dock.needsRedock(1080, 2296, dock.copy(left = 639)))
            assertFalse(dock.needsRedock(1080, 2296, dock.copy(top = 700)))
            assertFalse(dock.needsRedock(1080, 2296, dock.copy(width = -1, height = -1)))
        }
        val inside = MiniDock(661, 685, 419, 235)
        assertFalse(inside.needsRedock(1080, 2296, inside))
    }

    @Test fun `tray reservations exclude minimized and rotating theatre layouts`() {
        // The status bar offset belongs to the container, not the draggable.
        assertTrue(isExpandedTheatre(1080, 1080, 1080, 0, 0))
        assertTrue(isExpandedTheatre(2376, 2376, 2376, 0, 0))
        assertFalse(isExpandedTheatre(1080, 2039, 2039, 0, 0))
        assertFalse(isExpandedTheatre(1080, 1080, 1080, 0, 1))
        assertFalse(isExpandedTheatre(1080, 1080, 419, 0, 0))
        for (left in listOf(797, 825, 879)) {
            assertFalse(isExpandedTheatre(1080, 1080, 419, left, 685))
        }
    }

    @Test fun `keyboard handoff reserves exactly one panel in either direction`() {
        for (gap in listOf(772, 650, 400, 200, 0, 0, 200, 650, 772)) {
            assertEquals(772, gap + pickerMargin(772, gap, sharing = false))
        }
        assertEquals(0, pickerMargin(772, 850, false))
        assertEquals(772, pickerMargin(772, -10, false))
    }

    @Test fun `composer redraws animated overlays and restores only its own layer changes`() {
        val layers = ComposerLayers<Any>()
        val first = Any()
        val second = Any()
        val still = ChatEmote("nx7_base", "poster")
        val overlay = ChatEmote("nx7_overlay", "still", "motion", zeroWidth = true)
        val staticDraft = listOf(EmoteRun(0, 4, listOf(still)))
        val animated = listOf(EmoteRun(0, 12, listOf(still, overlay)))
        assertNull(layers.update(first, View.LAYER_TYPE_NONE, staticDraft))
        assertEquals(View.LAYER_TYPE_SOFTWARE, layers.update(first, View.LAYER_TYPE_NONE, animated))
        assertNull(layers.update(first, View.LAYER_TYPE_SOFTWARE, animated))
        assertEquals(View.LAYER_TYPE_SOFTWARE, layers.update(second, View.LAYER_TYPE_HARDWARE, animated))
        assertEquals(View.LAYER_TYPE_NONE, layers.update(first, View.LAYER_TYPE_SOFTWARE, staticDraft))
        assertEquals(View.LAYER_TYPE_HARDWARE, layers.update(second, View.LAYER_TYPE_SOFTWARE, emptyList()))
        assertNull(layers.update(first, View.LAYER_TYPE_SOFTWARE, animated))
        assertNull(layers.update(first, View.LAYER_TYPE_SOFTWARE, emptyList()))
    }

    @Test fun `om has a smaller input footprint without changing chat or other emotes`() {
        for (scale in listOf(1.5f, 1.85f, 2.1f)) {
            assertEquals(1.2f, emoteHeightScale(EmoteSurface.INPUT, "om", scale))
            assertEquals(scale, emoteHeightScale(EmoteSurface.CHAT, "om", scale))
            assertEquals(scale, emoteHeightScale(EmoteSurface.INPUT, "Wave", scale))
            assertEquals(scale, emoteHeightScale(EmoteSurface.INPUT, "omg", scale))
        }
    }

    @Test fun `failed animation bypasses stale memory and disk but shares a fresh download`() {
        for (fromDisk in listOf(true, false)) {
            val failed = EmoteAssetVersion(fromDisk)
            assertTrue(failed.needsRefresh(failed))
            assertTrue(failed.needsRefresh(null))
            assertTrue(failed.needsRefresh(EmoteAssetVersion(fromDisk = true)))
            val replacement = EmoteAssetVersion(fromDisk = false)
            assertFalse(failed.needsRefresh(replacement))
            assertTrue(replacement.needsRefresh(replacement))
        }
    }

    @Test fun `default chat plays every layer even beyond the largest manual limit`() {
        val budget = AnimationBudget<Any>(chatAnimationLimit(TWITCH_ANIMATION_DEFAULT))
        val layers = List(64) { Any() }
        for (layer in layers) assertTrue(budget.beginDecode(EmoteSurface.CHAT))
        for (layer in layers) {
            budget.endDecode(EmoteSurface.CHAT)
            assertTrue(budget.acquire(layer, EmoteSurface.CHAT))
        }
        for (limit in listOf(0, 4, 8, 16, 32)) assertEquals(limit, chatAnimationLimit(limit.toString()))
    }

    @Test fun `composer animations bypass both chat limits even when chat is static or full`() {
        for (limit in listOf(0, 1, 8)) {
            val budget = AnimationBudget<Any>(limit)
            val chat = List(limit) { Any() }
            for (image in chat) assertTrue(budget.acquire(image, EmoteSurface.CHAT))
            for (surface in listOf(EmoteSurface.INPUT, EmoteSurface.PANEL)) {
                repeat(40) {
                    assertTrue(budget.beginDecode(surface))
                    budget.endDecode(surface)
                    assertTrue(budget.acquire(Any(), surface))
                }
            }
            assertFalse(budget.beginDecode(EmoteSurface.CHAT))
            assertFalse(budget.acquire(Any(), EmoteSurface.CHAT))
            chat.forEach { budget.release(it) }
            if (limit > 0) assertTrue(budget.beginDecode(EmoteSurface.CHAT))
        }
    }

    @Test fun `animation slots are bounded and reusable after detach`() {
        val budget = AnimationBudget<Any>(1)
        val first = Any()
        val second = Any()
        assertTrue(budget.beginDecode(EmoteSurface.CHAT))
        assertFalse(budget.beginDecode(EmoteSurface.CHAT))
        budget.endDecode(EmoteSurface.CHAT)
        assertTrue(budget.acquire(first, EmoteSurface.CHAT))
        assertTrue(budget.acquire(first, EmoteSurface.CHAT))
        assertFalse(budget.acquire(second, EmoteSurface.CHAT))
        assertFalse(budget.beginDecode(EmoteSurface.CHAT))
        budget.release(first)
        assertTrue(budget.acquire(second, EmoteSurface.CHAT))
        assertFalse(AnimationBudget<Any>(0).beginDecode(EmoteSurface.CHAT))
        assertFalse(AnimationBudget<Any>(0).acquire(first, EmoteSurface.CHAT))
    }

    @Test fun `emote download uses decoded format and a safe filename`() {
        assertEquals("Pictures/Twitch/Emotes", EMOTE_DIRECTORY)
        assertEquals("Wave.gif", emoteFilename("../Wave", "image/gif"))
        assertEquals("emote.webp", emoteFilename("/..", "image/webp"))
        assertEquals("猫.png", emoteFilename("猫", "image/png"))
        assertFails { emoteFilename("Wave", "text/html") }
    }

    @Test fun `favorites survive restart and query cache tracks ranking and room`() {
        val file = kotlin.io.path.createTempDirectory().toFile()
        try {
            val store = RecentEmoteStore(File(file, "favorites"), async = false)
            val items = (1..55).associate { "Wave$it" to seven.copy(id = "nx7_$it", name = "Wave$it") }
            fun parser() = TwitchEmotes(favoriteStore = store) { if (it == "42") items else emptyMap() }
            val chat = parser()
            chat.receive("@room-id=42 :tmi.twitch.tv ROOMSTATE #room")
            val all = chat.search("Wa")
            assertSame(all, chat.search("Wa"))
            assertEquals(55, chat.search("Wav").size)
            assertEquals(40, chat.suggestions("Wa").size)
            chat.remember(items.getValue("Wave53"))
            assertEquals("Wave53", chat.search("Wa").first().key)
            chat.toggleFavorite(items.getValue("Wave54"))
            assertEquals("Wave54", chat.search("Wa").first().key)
            assertEquals("Wave5", chat.search("Wave5").first().key)
            val restarted = parser()
            assertTrue(restarted.isFavorite(items.getValue("Wave54")))
            restarted.receive("@room-id=42 :tmi.twitch.tv ROOMSTATE #room")
            assertEquals("Wave54", restarted.suggestions("Wa").first().key)
            restarted.toggleFavorite(items.getValue("Wave54"))
            assertFalse(parser().isFavorite(items.getValue("Wave54")))
            chat.receive("@room-id=43 :tmi.twitch.tv ROOMSTATE #other")
            assertTrue(chat.search("Wa").isEmpty())
        } finally {
            file.deleteRecursively()
        }
    }

    @Test fun `disabled providers never fetch or hold up loading`() {
        val requested = java.util.concurrent.ConcurrentLinkedQueue<EmoteProvider>()
        val done = CountDownLatch(2)
        val catalog = TwitchEmoteCatalog(enabled = setOf(EmoteProvider.BTTV)) { provider, _ ->
            requested.add(provider)
            emptyMap()
        }
        catalog.onUpdate = { _, _ -> done.countDown() }
        catalog.lookup("")
        catalog.lookup("42")
        assertTrue(done.await(3, TimeUnit.SECONDS))
        assertFalse(catalog.loading("42"))
        assertEquals(listOf(EmoteProvider.BTTV, EmoteProvider.BTTV), requested.toList())
        val off = TwitchEmoteCatalog(enabled = emptySet()) { _, _ -> error("Unexpected fetch") }
        assertTrue(off.lookup("42").isEmpty())
        assertFalse(off.loading("42"))
    }

    private val seven = ChatEmote("nx7_abc", "still", "animated")
    private val bttv = ChatEmote("nxb_xyz", "png", "gif")
    private val chat = TwitchEmotes { room ->
        when (room) {
            "" -> mapOf("Hi" to bttv, "Wave" to bttv)
            "42" -> mapOf("Wave" to seven, "Kappa" to seven)
            else -> emptyMap()
        }
    }
    private val prefix = "@room-id=42;emotes="
    private val message = " :alice!alice@alice.tmi.twitch.tv PRIVMSG #test :"
    private val cdn = "https://static-cdn.jtvnw.net/emoticons/v2/"

    @Test fun `native ranges win and Unicode positions remain intact`() {
        val text = message + "😃 中 Wave Kappa Wave Hi Wave!"
        assertEquals(prefix + "25:9-13/nx7_abc:4-7,15-18/nxb_xyz:20-21" + text, chat.receive(prefix + "25:9-13" + text))
        assertEquals("animated", chat.image(cdn + "nx7_abc/default/dark/3.0"))
        assertEquals("still", chat.image(cdn + "nx7_abc/default/dark/3.0", staticOnly = true))
        assertEquals("animated", chat.image(cdn + "nx7_abc/static/light/1.0"))
        assertNull(chat.image(cdn + "25/default/dark/2.0"))
        assertNull(chat.image("https://example.org/nx7_abc/default/dark/2.0"))
    }

    @Test fun `shared chat uses the source room without leaking codes between messages`() {
        val other = "@room-id=42;source-room-id=83"
        val input = other + message + "Wave\r\n" + prefix + message + "Wave\r\n"
        assertEquals(other + ";emotes=nxb_xyz:0-3" + message + "Wave\r\n" +
            prefix + "nx7_abc:0-3" + message + "Wave\r\n", chat.receive(input))
    }

    @Test fun `non chat frames actions unknown words and invalid IDs pass through`() {
        for (frame in listOf("PING :tmi.twitch.tv", prefix + message + "wave Wave! HiHi", prefix + message +
            "\u0001ACTION Wave\u0001", "@room-id=../1" + message + "Wave", prefix + " :alice NOTICE #test :Wave")) {
            assertEquals(frame, chat.receive(frame))
        }
        assertNull(chat.image(cdn + "nx7_abc/default/dark/1.0"))
    }

    @Test fun `only registered third party assets open a local card with name and owner`() {
        val json = """{"emotes":[{"id":"old","name":"Wave","data":{"name":"Hello","animated":true,
            "owner":{"display_name":"Artist"},"host":{"url":"//cdn.7tv.app/emote/abc"}}}]}"""
        val codes = EmoteProvider.SEVEN.parse(json.reader(), true)
        val parser = TwitchEmotes { codes }
        val url = codes.getValue("Wave").animated
        assertNull(parser.details(url))
        parser.receive(prefix + message + "Wave")
        val card = assertNotNull(parser.details(url))
        assertEquals("7TV", card.platform)
        assertEquals("Wave", card.name)
        assertEquals("Hello", card.originalName)
        assertEquals("Artist", card.owner)
        assertTrue(card.global)
        assertEquals(card, parser.details(card.still))
        assertNull(parser.details(cdn + "25/default/dark/1.0"))
        assertNull(parser.details(url + "?other"))
    }

    @Test fun `7TV follows aliases and uses separate animated and still assets`() {
        val json = """{"emote_set":{"emotes":[{"id":"old","name":"Wave","data":{"animated":true,
            "host":{"url":"//cdn.7tv.app/emote/abc"}}}]}}"""
        val e = EmoteProvider.SEVEN.parse(json.reader(), false).getValue("Wave")
        assertEquals("https://cdn.7tv.app/emote/abc/2x.gif", e.animated)
        assertEquals("https://cdn.7tv.app/emote/abc/2x_static.webp", e.still)
    }

    @Test fun `BTTV includes shared and owned emotes and FFZ selects only the room set`() {
        val b = """{"channelEmotes":[{"code":"Hey","id":"a"}],"sharedEmotes":[{"code":"Yo","id":"b"}]}"""
        val codes = EmoteProvider.BTTV.parse(b.reader(), false)
        assertEquals(setOf("Yo", "Hey"), codes.keys)
        assertEquals("https://cdn.betterttv.net/emote/b/2x.png", codes.getValue("Yo").still)
        val f = """{"room":{"set":7},"sets":{"7":{"emoticons":[{"name":"Yes","id":42,
          "urls":{"1":"//cdn.frankerfacez.com/emote/42/1"}},{"name":"Bad","id":3,
          "urls":{"1":"https://example.org/3"}}]}}}"""
        assertEquals("https://cdn.frankerfacez.com/emote/42/1", EmoteProvider.FFZ.parse(f.reader(), false).values.single().still)
    }

    @Test fun `picker shows recent followed only by enabled providers`() {
        assertEquals(listOf("Recent", "7TV", "BTTV", "FFZ"),
            pickerPages(EmoteProvider.entries.toSet()).map { it.title })
        assertEquals(listOf("Recent", "FFZ"), pickerPages(setOf(EmoteProvider.FFZ)).map { it.title })
        assertEquals(listOf("Recent"), pickerPages(emptySet()).map { it.title })
    }

    @Test fun `picker separates providers and includes channel and global names`() {
        val picker = TwitchEmotes { room ->
            if (room == "42") mapOf("Wave" to seven)
            else mapOf("Wave" to bttv, "Hi" to bttv, "Hello" to ChatEmote("nxf_1", "image"))
        }
        picker.receive("@room-id=42 :tmi.twitch.tv ROOMSTATE #room")
        assertEquals("Wave", picker.picker(EmoteProvider.SEVEN).single().key)
        assertEquals(listOf("Hi", "Wave"), picker.picker(EmoteProvider.BTTV).map { it.key })
        assertEquals("Hello", picker.picker(EmoteProvider.FFZ).single().key)
    }

    @Test fun `suggestions match substrings and prioritize exact prefix and channel emotes`() {
        val parser = TwitchEmotes { room ->
            when (room) {
                "42" -> mapOf(
                    "minaclap" to seven.copy(name = "minaclap", global = false),
                    "ClapLoud" to seven.copy(name = "ClapLoud", global = false),
                )
                "" -> mapOf(
                    "Clap" to bttv.copy(name = "Clap", global = true),
                    "megaClap" to bttv.copy(name = "megaClap", global = true),
                    "ClapGlobal" to bttv.copy(name = "ClapGlobal", global = true),
                )
                else -> emptyMap()
            }
        }
        parser.receive("@room-id=42 :tmi.twitch.tv ROOMSTATE #room")
        assertEquals(
            listOf("Clap", "ClapLoud", "ClapGlobal", "minaclap", "megaClap"),
            parser.suggestions("clap").map { it.key },
        )
    }

    @Test fun `7TV measure and file dimension selection handle missing sizes`() {
        val json = """{"emote_set":{"emotes":[{"name":"Wide7","id":"w","data":{"host":{
            "url":"//cdn.7tv.app/emote/w","files":[{"name":"1x.avif"},{"width":96,"height":32}]}}}]}}"""
        val emote = EmoteProvider.SEVEN.parse(json.reader(), false).getValue("Wide7")
        assertEquals(3f, emote.ratio)
        assertTrue(emote.measure(128, 32))
        assertEquals(4f, emote.ratio)
    }

    @Test fun `zero-width emotes overlay preceding native emotes and match long prefixes`() {
        val hat = ChatEmote("nx7_hat", "still", name = "Hat", zeroWidth = true)
        val body = "0 Hat"
        val runs = mutableListOf<EmoteRun>()
        runs.appendEmote(body, 2, 5, hat, overlayPrevious = true)
        assertEquals(listOf(EmoteRun(1, 5, listOf(hat), overlayPrevious = true)), runs)

        val wave = seven.copy(name = "Wave")
        val parser = TwitchEmotes { mapOf("Wave" to wave) }
        parser.inlineEnabled = true
        parser.receive("@room-id=99" + message + "Wave")
        assertEquals("99", parser.inputRoom)
        val longPrefix = "a".repeat(220) + ": "
        val matched = mutableListOf<String>()
        parser.inline.match("99", longPrefix + "Wave") { s, e, _ -> matched.add((longPrefix + "Wave").substring(s, e)) }
        assertEquals(listOf("Wave"), matched)
    }

    @Test fun `recent emotes persist across restarts and record outgoing messages`() {
        val dir = java.nio.file.Files.createTempDirectory("recent-emotes-test").toFile()
        try {
            val file = File(dir, "recent-v1")
            val wave = seven.copy(name = "Wave", global = false)
            val hi = bttv.copy(name = "Hi", global = true)
            val lookup: (String) -> Map<String, ChatEmote> = { room ->
                if (room == "42") mapOf("Wave" to wave) else mapOf("Hi" to hi)
            }
            val first = TwitchEmotes(recentStore = RecentEmoteStore(file, async = false), lookup = lookup)
            first.receive("@room-id=42 :tmi.twitch.tv ROOMSTATE #test")
            first.outgoing("PRIVMSG #test :Hi Wave")
            assertEquals(listOf("Wave", "Hi"), first.recentEmotes().map { it.emote.name })

            val restarted = TwitchEmotes(recentStore = RecentEmoteStore(file, async = false), lookup = lookup)
            restarted.receive("@room-id=42 :tmi.twitch.tv ROOMSTATE #test")
            assertEquals(listOf("Wave", "Hi"), restarted.recentEmotes().map { it.emote.name })
            assertTrue(restarted.recentEmotes().all { it.available })

            restarted.clearRecent()
            val afterClear = TwitchEmotes(recentStore = RecentEmoteStore(file, async = false), lookup = lookup)
            assertTrue(afterClear.recentEmotes().isEmpty())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun `draft and outgoing echoes use exact tokens and stay in their channel`() {
        val wave = seven.copy(name = "Wave")
        val parser = TwitchEmotes { room -> if (room == "42") mapOf("Wave" to wave) else emptyMap() }
        parser.receive("@room-id=42 :tmi.twitch.tv ROOMSTATE #test")
        assertEquals(mapOf("Wave" to wave), parser.draftEmotes("Wave Wave! wave "))
        assertTrue(parser.draftEmotes("/ban Wave").isEmpty())
        parser.outgoing("@client-nonce=abc PRIVMSG #test :😃 Wave Wave\r\n")
        fun ranges(line: String) = buildList {
            parser.inline.match(parser.inputRoom, line) { from, end, e ->
                assertEquals(wave, e)
                add(from until end)
            }
        }
        assertEquals(listOf(7..10, 12..15), ranges("me: 😃 Wave Wave"))
        assertEquals(listOf(3..6, 8..11), ranges("😃 Wave Wave"))
        assertTrue(ranges("Title: unrelated Wave").isEmpty())
        parser.receive("@room-id=83 :tmi.twitch.tv ROOMSTATE #other")
        assertTrue(ranges("me: 😃 Wave Wave").isEmpty())
    }

    @Test fun `wide images reserve several cells and native tags remain intact`() {
        val json = """{"emote_set":{"emotes":[{"name":"Wide","id":"w","data":{"host":{
            "url":"//cdn.7tv.app/emote/w","files":[{"width":96,"height":32}]}}}]}}"""
        val codes = EmoteProvider.SEVEN.parse(json.reader(), false)
        val wide = codes.getValue("Wide")
        assertEquals(3f, wide.aspect)
        val items = List(3) { PickerItem(wide) }
        assertEquals(listOf(2, 1), pickerRows(items, 8).map { it.size })
        val parser = TwitchEmotes { codes }
        parser.inlineEnabled = true
        val raw = prefix + "25:0-4" + message + "Kappa Wide"
        assertEquals(raw, parser.receive(raw))
        val spans = mutableListOf<ChatEmote>()
        parser.inline.match("42", "alice: 0 Wide", attachments = true) { _, _, e -> spans.add(e) }
        assertEquals(listOf(wide), spans)
    }

    @Test fun `stack consecutive modifiers without swallowing ordinary words`() {
        val json = """{"emotes":[{"id":"hat","name":"Hat","data":{"flags":256,
            "host":{"url":"//cdn.7tv.app/emote/hat"}}}]}"""
        val hat = EmoteProvider.SEVEN.parse(json.reader(), true).getValue("Hat")
        assertTrue(hat.zeroWidth)
        val wave = seven.copy(name = "Wave")
        val parser = TwitchEmotes { mapOf("Wave" to wave, "Hat" to hat) }
        parser.inlineEnabled = true
        val body = "Wave Hat Hat text Hat"
        val raw = prefix + message + body
        assertEquals(raw, parser.receive(raw))
        val runs = mutableListOf<EmoteRun>()
        parser.inline.match("42", body) { start, end, e -> runs.appendEmote(body, start, end, e) }
        assertEquals(listOf(EmoteRun(0, 12, listOf(wave, hat, hat)), EmoteRun(18, 21, listOf(hat))), runs)
    }

    @Test fun `echo recognition tolerates timestamps colons and mixed native attachments`() {
        val wave = seven.copy(name = "Wave")
        val parser = TwitchEmotes { mapOf("Wave" to wave) }
        parser.receive("@room-id=42 :tmi.twitch.tv ROOMSTATE #test")
        parser.outgoing("PRIVMSG #test :note: Wave")
        parser.outgoing("PRIVMSG #test :Kappa Wave")
        fun matches(text: String, native: Boolean = false) = buildList {
            parser.inline.match("42", text, native) { start, end, _ -> add(text.substring(start, end)) }
        }
        assertEquals(listOf("Wave"), matches("note: Wave"))
        assertEquals(listOf("Wave"), matches("12:34: me: note: Wave"))
        assertEquals(listOf("Wave"), matches("0 Wave", true))
        assertTrue(matches("UI: Different Wave", true).isEmpty())
    }

    @Test fun `Twitch wraps sender and echoed message in separate directional isolates`() {
        val wave = seven.copy(name = "Wave")
        val parser = TwitchEmotes { mapOf("Wave" to wave) }
        parser.receive("@room-id=42 :tmi.twitch.tv ROOMSTATE #test")
        // The actual Android row includes LRM, NBSP, inline badges, FSI/PDI and a trailing space.
        val header = "\u200e10:40\u00a0\ufffc\ufffc\u2068me\u2069: \u2068"
        fun checkEcho(body: String, rendered: String, offsets: List<Int>, native: Boolean = false) {
            parser.outgoing("@client-nonce=abc PRIVMSG #test :$body\r\n")
            val row = header + rendered + "\u2069 "
            val actual = mutableListOf<Int>()
            parser.inline.match("42", row, native) { start, end, e ->
                assertEquals(wave, e)
                assertEquals("Wave", row.substring(start, end))
                actual.add(start - header.length)
            }
            assertEquals(offsets, actual)
        }
        checkEcho("Wave ", "Wave", listOf(0))
        checkEcho("Wave 😃 Wave", "Wave 😃 Wave", listOf(0, 8))
        checkEcho("Kappa Wave", "\ufffc Wave", listOf(2), native = true)
        checkEcho("Wave Kappa", "Wave 0", listOf(0), native = true)
        checkEcho("Wave!", "Wave!", emptyList())
    }

    @Test fun `late catalog only fills known messages from the same room`() {
        val wave = seven.copy(name = "Wave")
        val codes = mutableMapOf<String, ChatEmote>()
        val index = InlineEmotes { _, code -> codes[code] }
        index.pending("42", "a Wave")
        val matches = mutableListOf<ChatEmote>()
        assertTrue(index.match("42", "bob: a Wave") { _, _, e -> matches.add(e) })
        assertTrue(matches.isEmpty())
        codes["Wave"] = wave
        assertFalse(index.match("43", "bob: a Wave") { _, _, e -> matches.add(e) })
        assertTrue(index.match("42", "bob: a Wave") { _, _, e -> matches.add(e) })
        assertEquals(listOf(wave), matches)
    }

    @Test fun `interleaved messages from previous room do not wipe active room inline emotes`() {
        val room42Emote = seven.copy(id = "nx7_42", name = "Wave")
        val room83Emote = bttv.copy(id = "nxb_83", name = "Pog")
        val index = InlineEmotes { _, _ -> null }

        index.register("42", "old Wave", room42Emote)
        index.register("83", "new Pog", room83Emote)
        index.register("42", "stray Wave", room42Emote)

        val matched83 = mutableListOf<ChatEmote>()
        index.match("83", "bob: new Pog") { _, _, e -> matched83.add(e) }
        assertEquals(listOf(room83Emote), matched83)

        val crossRoom = mutableListOf<ChatEmote>()
        assertFalse(index.match("83", "bob: old Wave") { _, _, e -> crossRoom.add(e) })
        assertFalse(index.match("83", "bob: stray Wave") { _, _, e -> crossRoom.add(e) })
        assertTrue(crossRoom.isEmpty())
    }

    @Test fun `emote details hit-testing blocks click-through only on picker surface or opaque clickable views`() {
        assertTrue(isOccludingTouchTarget(clickable = false, viewAlpha = 1f, backgroundAlpha = 0, isPickerSurface = true))
        assertTrue(isOccludingTouchTarget(clickable = true, viewAlpha = 1f, backgroundAlpha = 255, isPickerSurface = true))
        assertTrue(isOccludingTouchTarget(clickable = true, viewAlpha = 1f, backgroundAlpha = 255, isPickerSurface = false))
        assertTrue(isOccludingTouchTarget(clickable = true, viewAlpha = 0.95f, backgroundAlpha = 255, isPickerSurface = false))
        assertFalse(isOccludingTouchTarget(clickable = true, viewAlpha = 1f, backgroundAlpha = 0, isPickerSurface = false))
        assertFalse(isOccludingTouchTarget(clickable = true, viewAlpha = 1f, backgroundAlpha = 180, isPickerSurface = false))
        assertFalse(isOccludingTouchTarget(clickable = true, viewAlpha = 0.5f, backgroundAlpha = 255, isPickerSurface = false))
        assertFalse(isOccludingTouchTarget(clickable = false, viewAlpha = 1f, backgroundAlpha = 255, isPickerSurface = false))
    }

    @Test fun `BTTV uses measured dimensions and modifiers while preserving hash keys`() {
        val json = """[{"id":"b","code":"Wide","modifier":true,"animated":true}]"""
        val entry = EmoteProvider.BTTV.parse(json.reader(), true).getValue("Wide")
        val originalHash = entry.hashCode()
        assertTrue(entry.zeroWidth)
        assertNotEquals(entry.still, entry.animated)
        assertFalse(entry.measure(90, 0))
        assertTrue(entry.measure(90, 30))
        assertEquals(3, PickerItem(entry).columns)
        assertEquals(originalHash, entry.hashCode())
    }

    @Test fun `same room and global code from different providers can be selected independently`() {
        val ready = CountDownLatch(6)
        val catalog = TwitchEmoteCatalog { provider, room ->
            when (provider) {
                EmoteProvider.SEVEN -> mapOf("Wave" to seven.copy(name = "Wave", global = room.isEmpty()))
                EmoteProvider.BTTV -> mapOf("Wave" to bttv.copy(name = "Wave", global = room.isEmpty()))
                else -> emptyMap()
            }
        }
        catalog.onUpdate = { _, _ -> ready.countDown() }
        val parser = TwitchEmotes(catalog, lookup = catalog::lookup)
        parser.receive("@room-id=42 :tmi.twitch.tv ROOMSTATE #test")
        assertTrue(ready.await(5, TimeUnit.SECONDS))
        assertEquals(4, parser.suggestions("Wave").size)
        val items = parser.picker(EmoteProvider.BTTV).map { it.value }
        assertEquals(listOf(false, true), items.map { it.global })
        assertEquals(seven.id, parser.draftEmotes("Wave").getValue("Wave").id)
        parser.choose(items.last())
        assertEquals(items.last(), parser.draftEmotes("Wave").getValue("Wave"))
        parser.remember(items.last())
        assertTrue(parser.recentEmotes().single().available)
    }

    @Test fun `every animated occurrence bypasses the host static renderer including shared chat`() {
        val wave = seven.copy(name = "Wave", global = true)
        val parser = TwitchEmotes { mapOf("Wave" to wave) }
        parser.inlineEnabled = true
        val body = "Wave Wave"
        for (tags in listOf(prefix, "@room-id=42;source-room-id=83")) {
            assertEquals(tags + message + body, parser.receive(tags + message + body))
            repeat(2) {
                val row = "user$it: \u2068$body\u2069 "
                val runs = mutableListOf<EmoteRun>()
                parser.inline.match("42", row) { start, end, e -> runs.appendEmote(row, start, end, e) }
                assertEquals(2, runs.size)
                assertNotSame(runs.first(), runs.last())
                assertTrue(runs.all { it.layers.single().isAnimated })
            }
        }
        assertNull(parser.image(cdn + "nx7_abc/static/light/1.0"))
    }

    @Test fun `animation candidates never include posters and original static art stays static`() {
        val json = """{"emotes":[{"name":"Wave","id":"w","data":{"host":{
            "url":"//cdn.7tv.app/emote/w","files":[{"frame_count":12}]}}}]}"""
        val wave = EmoteProvider.SEVEN.parse(json.reader(), true).getValue("Wave")
        assertEquals(listOf("2x.webp", "2x.gif", "1x.webp", "1x.gif"),
            wave.playbackUrls().map { it.substringAfterLast('/') })
        val gif = ChatEmote("nxb_x", "x/2x.png", "x/2x")
        val ffz = ChatEmote("nxf_1", "1/2", "1/animated/2")
        for (e in listOf(wave, gif, ffz)) {
            assertTrue(e.isAnimated)
            assertTrue(e.animated in e.playbackUrls())
            assertFalse(e.still in e.playbackUrls())
        }
        assertEquals(listOf("image"), ChatEmote("nx7_x", "image").playbackUrls())
    }

    @Test fun `late shared animation resolves in its original room`() {
        val wave = seven.copy(name = "Wave")
        val index = InlineEmotes { room, name -> wave.takeIf { room == "83" && name == "Wave" } }
        index.pending("42", "Wave", "83")
        val matches = mutableListOf<ChatEmote>()
        assertTrue(index.match("42", "me: Wave", onPending = { assertEquals("83", it) }) { _, _, e -> matches.add(e) })
        assertEquals(listOf(wave), matches)
    }

    @Test fun `fresh sets bypass HTTP and stale sets render before refresh`() {
        val dir = kotlin.io.path.createTempDirectory().toFile()
        try {
            val wave = seven.copy(name = "Wave", aspect = 2.5f, zeroWidth = true)
            val events = mutableListOf<String>()
            val cache = EmoteSetCache(dir) { _, _ ->
                events.add("fetch")
                mapOf("Wave" to wave)
            }
            repeat(2) { assertEquals(wave, cache.obtain(EmoteProvider.SEVEN, "42")["Wave"]) }
            assertEquals(listOf("fetch"), events)
            val file = dir.walk().single { it.isFile }
            assertTrue(file.setLastModified(System.currentTimeMillis() - TimeUnit.HOURS.toMillis(1)))
            cache.obtain(EmoteProvider.SEVEN, "42") {
                assertEquals(wave, it["Wave"])
                events.add("cached")
            }
            assertEquals(listOf("fetch", "cached", "fetch"), events)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun `recent emotes deduplicate and disable unavailable codes`() {
        val wave = seven.copy(name = "Wave")
        val parser = TwitchEmotes { room -> if (room == "42") mapOf("Wave" to wave) else emptyMap() }
        parser.receive("@room-id=42 :tmi.twitch.tv ROOMSTATE #test")
        repeat(2) { parser.remember(wave) }
        assertTrue(parser.recentEmotes().single().available)
        parser.receive("@room-id=83 :tmi.twitch.tv ROOMSTATE #other")
        assertFalse(parser.recentEmotes().single().available)
        parser.clearRecent()
        assertTrue(parser.recentEmotes().isEmpty())
    }

    @Test fun `picker inserts at cursor or selection with word boundaries`() {
        assertEquals("Wave ", pickerInsertion("", 0, 0, "Wave"))
        assertEquals(" Wave ", pickerInsertion("ab", 1, 1, "Wave"))
        assertEquals("Wave", pickerInsertion("a xx b", 2, 4, "Wave"))
    }

    @Test fun `suggestions match substrings ignore case and channel aliases win`() {
        chat.receive("@room-id=42 :tmi.twitch.tv ROOMSTATE #test")
        assertEquals("Wave", chat.suggestions("wa").single().key)
        assertEquals(seven, chat.suggestions("W").single().value)
        assertEquals(bttv, chat.suggestions("hi").single().value)
        assertEquals("Wave", chat.suggestions("ave").single().key)
        assertTrue(chat.suggestions("zzz").isEmpty())
        assertTrue(chat.suggestions("").isEmpty())
    }

    @Test fun `choosing a suggestion changes only the active token and adds one space`() {
        fun choose(text: String, cursor: Int): String {
            val query = requireNotNull(emoteQuery(text, cursor))
            return text.replaceRange(query.start, query.end, query.replacement("Wave", text.length))
        }
        assertEquals("😃 Wave ", choose("😃 Wa", 5))
        assertEquals("Hi Wave there", choose("Hi Wav there", 5))
        for (text in listOf("/ban Wa", "@Wa", ":Wa", "Hi ", "")) assertNull(emoteQuery(text, text.length))
    }

    @Test fun `shared messages do not change the composer room but joining another channel does`() {
        fun preview() = chat.suggestions("Wa").single().value.still
        chat.receive("@room-id=42;source-room-id=83" + message + "Wave")
        assertEquals("still", preview())
        chat.receive("@room-id=83 :tmi.twitch.tv ROOMSTATE #other")
        assertEquals("png", preview())
    }

    @Test fun `room state warms both catalogs without changing the frame`() {
        val requests = mutableListOf<String>()
        val parser = TwitchEmotes { requests.add(it); emptyMap() }
        val state = "@room-id=42 :tmi.twitch.tv ROOMSTATE #test\r\n"
        assertEquals(state, parser.receive(state))
        assertEquals(listOf("", "42"), requests)
        assertEquals(prefix + message + "Wave", parser.receive(prefix + message + "Wave"))
    }

    @Test fun `one provider failure leaves other codes cached and repeated messages share requests`() {
        val calls = AtomicInteger()
        val gate = CountDownLatch(1)
        val catalog = TwitchEmoteCatalog { provider, _ ->
            calls.incrementAndGet()
            gate.await(3, TimeUnit.SECONDS)
            when (provider) {
                EmoteProvider.SEVEN -> mapOf("Wave" to seven)
                EmoteProvider.BTTV -> mapOf("Wave" to bttv, "Hi" to bttv)
                EmoteProvider.FFZ -> error("offline")
            }
        }
        repeat(10) { assertTrue(catalog.lookup("42").isEmpty()) }
        gate.countDown()
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
        while (System.nanoTime() < deadline && (catalog.lookup("42").size < 2 || calls.get() < 3)) Thread.sleep(10)
        assertEquals(mapOf("Wave" to seven, "Hi" to bttv), catalog.lookup("42"))
        assertEquals(3, calls.get())
    }

    @Test fun `captured provider responses parse with the production catalog`() {
        val directory = File(System.getenv("TWITCH_EMOTE_FIXTURES") ?: "../testing/twitch-emotes")
        fun captured(provider: EmoteProvider, key: String) =
            File(directory, provider.global.substringAfter("https://").substringBefore('/') + "-" + key)
        val missing = EmoteProvider.entries.flatMap { provider ->
            listOf("global", "71092938").map { key -> captured(provider, key) }
        }.filterNot { it.isFile }
        assumeTrue(
            missing.isEmpty(),
            "Stage captured emote provider responses in testing/twitch-emotes/ or point TWITCH_EMOTE_FIXTURES at them " +
                "(missing: ${missing.joinToString { it.name }})",
        )
        for (provider in EmoteProvider.entries) {
            for (key in listOf("global", "71092938")) {
                val result = captured(provider, key).bufferedReader().use { provider.parse(it, key == "global") }
                if (key == "global" || provider == EmoteProvider.SEVEN) assertTrue(result.isNotEmpty())
                if (provider == EmoteProvider.SEVEN) {
                    val entry = result.entries.first { it.value.animated.endsWith(".gif") }
                    val parser = TwitchEmotes { result }
                    val rendered = parser.receive(prefix + message + entry.key)
                    assertTrue(rendered.startsWith(prefix + entry.value.id + ":0-"))
                    assertEquals(entry.value.animated, parser.image(cdn + entry.value.id + "/default/dark/2.0"))
                }
            }
        }
    }
}

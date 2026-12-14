package io.github.nexalloy.revanced.twitch

import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import java.util.zip.ZipFile
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test

class TwitchHermesPatchTest {
    @Test fun `an unknown host can only attempt the independent Twitch hooks`() {
        assertTrue(TwitchPatches.all { it.supportsVersion("32.2.0") })
        val portable = setOf(TwitchHideDisplayAds, TwitchBlockVideoAds, TwitchFilterChatSpam, TwitchHideChatBadges,
            TwitchLockHighestQuality, TwitchDisableLowLatency, TwitchStartOnFollowing, TwitchThirdPartyEmotes,
            TwitchHideLandscapeChannelInfo)
        assertEquals(portable, TwitchPatches.filter { it.supportsVersion("32.3.0") }.toSet())
        assertFalse(TwitchHermesSupport.supportsVersion(null))
    }

    @Test fun `bundle mismatch blocks every feature even with intact edit sites`() {
        val bytes = ByteArray(TWITCH_HERMES_SIZE)
        for (edit in twitchHermesEdits) edit.original.hexToByteArray().copyInto(bytes, edit.offset)
        val check = inspectHermesBytes(bytes, "32.2.0")
        assertEquals("failed", check.first().status)
        assertEquals(TwitchHermesFeature.entries.size, check.count { it.status == "unvalidated" })
        val edit = twitchHermesEdits.first()
        bytes[edit.offset]++
        val changed = inspectHermesBytes(bytes, "32.2.0").drop(1)
        assertEquals(edit.feature.name, changed.single { it.status == "failed" }.fingerprint)
        assertTrue(inspectHermesBytes(ByteArray(0), "32.2.0").all { it.status == "failed" })
    }

    @Test
    fun `selected edits keep disabled features and update the Hermes footer`() {
        verifyBundle(setOf(TwitchHermesFeature.CLIPS, TwitchHermesFeature.BITS, TwitchHermesFeature.AUTOPLAY))
    }

    @Test
    fun `display ads cover the feed, Headliner and stream layouts independently`() {
        val edits = twitchHermesEdits.filter { it.feature == TwitchHermesFeature.DISPLAY_ADS }
        assertEquals(7, edits.size)
        for (offset in listOf(22182850, 22552418, 23958510)) {
            val edit = edits.single { it.offset == offset }
            val register = edit.original.substring(2, 4)
            assertEquals("96$register".repeat(3), edit.replacement)
        }
        verifyBundle(setOf(TwitchHermesFeature.DISPLAY_ADS))
    }

    @Test
    fun `hide extensions changes only showExtensionsEntry and preserves shared chat`() {
        val toggle = TwitchPatches.single { it.name == "Hide extensions" }
        assertTrue(toggle.isToggleable && !toggle.use)
        val edit = twitchHermesEdits.single { it.feature == TwitchHermesFeature.EXTENSIONS }
        assertEquals("4567215d7a80", edit.original)
        assertEquals("966796679667", edit.replacement)
        verifyBundle(setOf(TwitchHermesFeature.EXTENSIONS))
    }

    @Test
    fun `existing new and updated pins use a local one minute limit`() {
        val toggle = TwitchPatches.single { it.name == "Auto-hide pinned chat messages" }
        assertTrue(toggle.isToggleable && toggle.use)
        val edits = twitchHermesEdits.filter { it.feature == TwitchHermesFeature.CHAT_PIN }
        assertEquals(listOf(22675112, 27287941, 27288861), edits.map { it.offset })
        for ((index, edit) in edits.withIndex()) {
            val code = edit.replacement.hexToByteArray()
            val deadline = listOf(10, 14, 12)[index]
            val delay = deadline + 1
            val load = if (index == 2) 3 else 2
            val ready = if (index == 0) 37 else 38
            // LoadConstInt delay, 60000. JmpFalse skips Date.now for indefinite pins.
            assertEquals("8c0${delay.toString(16)}60ea0000", code.toHexString(load, load + 6))
            assertEquals(0xb2.toByte(), code[load + 6])
            assertEquals(ready, load + 6 + code[load + 7])
            assertEquals(deadline, code[load + 8].toInt())
            // Sub remaining, deadline, now. JLessEqual skips the Mov when already capped.
            val cap = byteArrayOf(0x26, deadline.toByte(), deadline.toByte(), 2,
                0xbf.toByte(), 7, delay.toByte(), deadline.toByte(), 0x10, delay.toByte(), deadline.toByte())
            assertContentEquals(cap, code.copyOfRange(ready - cap.size, ready))
        }
        verifyBundle(setOf(TwitchHermesFeature.CHAT_PIN))
    }

    @Test fun `detailed moderation and timestamps coexist on the stock bundle`() {
        verifyBundle(setOf(TwitchHermesFeature.DELETED_MESSAGES, TwitchHermesFeature.TIMESTAMPS))
    }

    private fun verifyBundle(features: Set<TwitchHermesFeature>) {
        val apk = File(System.getenv("TWITCH_TEST_APK") ?: "binaries/tv.twitch.android.app_32.2.0.apk")
        assumeTrue(apk.isFile, "Supply Twitch 32.2.0 base APK through TWITCH_TEST_APK")
        ZipFile(apk).use { zip ->
            val entry = zip.getEntry("assets/index.android.bundle")
            var cursor = 0
            for (edit in twitchHermesEdits) {
                val expected = edit.original.hexToByteArray()
                assertTrue(edit.offset >= cursor)
                assertEquals(expected.size, edit.replacement.hexToByteArray().size)
                cursor = edit.offset + expected.size
            }

            val output = ByteArrayOutputStream(TWITCH_HERMES_SIZE)
            zip.getInputStream(entry).use { stock ->
                applyTwitchHermesEdits(stock, output, twitchHermesEdits.filter { it.feature in features })
            }

            val bytes = output.toByteArray()
            assertEquals(entry.size, bytes.size.toLong())
            for (edit in twitchHermesEdits) {
                val hex = if (edit.feature in features) edit.replacement else edit.original
                val expected = hex.hexToByteArray()
                assertContentEquals(expected, bytes.copyOfRange(edit.offset, edit.offset + expected.size))
            }
            if (TwitchHermesFeature.DISPLAY_ADS in features) {
                assertEquals("96017601", bytes.toHexString(23933264, 23933268))
                assertEquals("080000007600", bytes.toHexString(24944592, 24944598))
                assertEquals("950c950c950c", bytes.toHexString(25242146, 25242152))
                // FeedAd equality must land on LoadConstFalse + Ret, not the normal visibility path.
                val branch = 24561929 + 72
                assertEquals("9107ea4c0100d31b0b07", bytes.toHexString(branch - 6, branch + 4))
                val target = branch + bytes[branch + 1]
                assertEquals("96007600", bytes.toHexString(target, target + 4))
            }
            if (TwitchHermesFeature.EXTENSIONS in features) {
                // TheatreContent.isSharedChatActive and its ChatColumnHeader reference.
                assertEquals("45a0a0ff8ceb", bytes.toHexString(21007234, 21007240))
                assertEquals("45f9a0ff6793", bytes.toHexString(21007324, 21007330))
            }
            val hash = MessageDigest.getInstance("SHA-1")
            hash.update(bytes, 0, bytes.size - 20)
            assertContentEquals(hash.digest(), bytes.takeLast(20).toByteArray())
        }
    }

    @Test
    fun `only the selected Twitch patches are toggleable`() {
        assertEquals(29, TwitchPatches.count { it.isToggleable })
        assertEquals(1, TwitchPatches.count { it.name == "Auto-claim channel points" })
        assertTrue(TwitchPatches.single { it.name == "Download clips" }.isToggleable)
    }
}

package io.github.nexalloy.morphe.reddit

import app.morphe.extension.reddit.patches.AllowVideoDownloadsPatch
import app.morphe.extension.reddit.patches.ShowPostTextInFeedPatch
import app.morphe.extension.reddit.patches.VolumeKeyNavigationPatch
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class RedditNewPatchesTest {
    @Test
    fun `older hosts avoid speculative accent and bottom bar queries`() {
        for (week in listOf(40, 47)) {
            assertFalse(redditAtLeast(null, 2026, week))
            assertFalse(redditAtLeast("2026.39.1", 2026, week))
            assertFalse(redditAtLeast("2026.${week - 1}.9", 2026, week))
            assertTrue(redditAtLeast("2026.$week.0", 2026, week))
            assertTrue(redditAtLeast("2027.01.0", 2026, week))
        }
    }

    @Test
    fun `all five ported Reddit patches are registered in RedditPatches`() {
        val names = RedditPatches.map { it.name }.toSet()
        assertTrue("Collapsed page headers" in names)
        assertTrue("Volume key navigation" in names)
        assertTrue("Snap feed scrolling" in names)
        assertTrue("Show post text in feed" in names)
        assertTrue("Allow video downloads" in names)
    }

    @Test
    fun `modern Reddit version includes all five ported patches`() {
        val names = redditPatchesForVersion("2026.39.1").map { it.name }.toSet()
        assertTrue("Collapsed page headers" in names)
        assertTrue("Volume key navigation" in names)
        assertTrue("Snap feed scrolling" in names)
        assertTrue("Show post text in feed" in names)
        assertTrue("Allow video downloads" in names)
    }

    @Test
    fun `ShowPostTextInFeedPatch converts Markdown to clean single-line plain text`() {
        assertEquals("", ShowPostTextInFeedPatch.toPlainText(null))
        assertEquals("", ShowPostTextInFeedPatch.toPlainText(""))
        assertEquals(
            "Hello world",
            ShowPostTextInFeedPatch.toPlainText("# **Hello** _world_"),
        )
        assertEquals(
            "Check Morphe here",
            ShowPostTextInFeedPatch.toPlainText("Check [Morphe](https://example.com) here"),
        )
        assertEquals(
            "Spoiler: ████",
            ShowPostTextInFeedPatch.toPlainText("Spoiler: >!secret text!<"),
        )
        assertEquals(
            "*literal* & <tag>",
            ShowPostTextInFeedPatch.toPlainText("\\*literal\\* &amp; &lt;tag&gt;"),
        )
        assertEquals(
            "Item one Item two",
            ShowPostTextInFeedPatch.toPlainText("- Item one\n- Item two"),
        )
    }

    @Test
    fun `AllowVideoDownloadsPatch identifies mp4 video URLs`() {
        assertFalse(AllowVideoDownloadsPatch.isVideoFile(null))
        assertFalse(AllowVideoDownloadsPatch.isVideoFile("https://v.redd.it/abc/DASHPlaylist.mpd"))
        assertFalse(AllowVideoDownloadsPatch.isVideoFile("https://v.redd.it/abc/HLSPlaylist.m3u8"))
        assertTrue(AllowVideoDownloadsPatch.isVideoFile("https://packaged-media.redd.it/abc/pb/m2-res_720p.mp4?token=1"))
        assertTrue(AllowVideoDownloadsPatch.isVideoFile("https://packaged-media.redd.it/abc/video.MP4"))
    }

    @Test
    fun `VolumeKeyNavigationPatch getRootCandidates returns idsAfter when no previous request is active`() {
        val allIds = listOf("c1", "c2", "c3")
        val idsAfter = listOf("c3")
        assertEquals(idsAfter, VolumeKeyNavigationPatch.getRootCandidates(allIds, idsAfter))
        assertEquals(2, VolumeKeyNavigationPatch.getPosition(2))
    }
}

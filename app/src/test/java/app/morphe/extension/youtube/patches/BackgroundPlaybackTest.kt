package app.morphe.extension.youtube.patches

import app.morphe.extension.youtube.patches.FixMediaSessionStopPatch.BackgroundPlayback
import io.github.nexalloy.morphe.music.YTMusicPatches
import io.github.nexalloy.morphe.music.misc.backgroundplayback.BackgroundPlayback as musicPlayback
import io.github.nexalloy.morphe.youtube.YouTubePatches
import io.github.nexalloy.morphe.youtube.misc.backgroundplayback.BackgroundPlayback as youtubePlayback
import io.github.nexalloy.morphe.youtube.misc.fix.mediasessionstop.fixMediaSessionStopPatch
import kotlin.test.*

class BackgroundPlaybackTest {
    @Test fun mediaSessionFixIsIndependentOfBothHostToggles() {
        val key = "Remove background playback restrictions"
        assertSame(youtubePlayback, YouTubePatches.single { it.name == key })
        assertSame(musicPlayback, YTMusicPatches.single { it.name == key })
        assertTrue(youtubePlayback.isToggleable && musicPlayback.isToggleable)
        assertFalse(fixMediaSessionStopPatch.isToggleable)
        assertEquals(1, YouTubePatches.count { it === fixMediaSessionStopPatch })
        assertFalse(YTMusicPatches.contains(fixMediaSessionStopPatch))
    }

    private class Player : BackgroundPlayback {
        var playing = true
        var idle = true
        var calls = 0
        var fail = false
        override fun patch_isPlaying() = playing
        override fun patch_isIdle() = idle
        override fun patch_stop() = Unit
        override fun patch_prepare() { calls++ }
        override fun patch_moveToForeground() {
            assertTrue(FixMediaSessionStopPatch.isAppInBackground(false))
            if (fail) error("service stopped")
        }
    }

    @Test fun repeatedPausePreparesAgainWithoutDuplicatingCleanup() {
        val player = Player()
        val pending = mutableListOf<BackgroundPlayback>()
        fun pause() = FixMediaSessionStopPatch.prepareTransitions(listOf(player), pending)
        assertTrue(pause())
        assertTrue(pause())
        player.idle = false
        assertFalse(pause())
        player.idle = true
        player.playing = false
        assertFalse(pause())
        assertEquals(2, player.calls)
        assertSame(player, pending.single())
    }

    @Test fun serviceFailureRestoresTheBackgroundFlag() {
        val player = Player().apply { fail = true }
        val pending = mutableListOf<BackgroundPlayback>()
        assertFailsWith<IllegalStateException> {
            FixMediaSessionStopPatch.prepareTransitions(listOf(player), pending)
        }
        assertFalse(FixMediaSessionStopPatch.isAppInBackground(false))
        assertTrue(pending.isEmpty())
    }
}

package io.github.nexalloy.morphe.youtube

import io.github.nexalloy.morphe.youtube.interaction.playlist.playlistGesturesPatch
import io.github.nexalloy.morphe.youtube.misc.feedcards.feedVideoActionsPatch
import io.github.nexalloy.morphe.youtube.misc.settings.SettingsHook
import io.github.nexalloy.morphe.youtube.misc.settings.finalizeYouTubeSettings
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

class YouTubeSettingsTest {
    @Test
    fun feedAndPlaylistGesturesHaveIndependentTogglesBeforeFinalization() {
        for ((key, patch) in listOf(
            "Feed video actions" to feedVideoActionsPatch,
            "Playlist drag handles" to playlistGesturesPatch,
        )) {
            assertTrue(patch.isToggleable)
            assertSame(patch, YouTubePatches.single { it.name == key })
            assertTrue(YouTubePatches.indexOf(patch) < YouTubePatches.indexOf(finalizeYouTubeSettings))
        }
    }

    @Test
    fun settingsAreFinalizedOnceAfterAllFeaturesEvenWhenSettingsHookRunsEarly() {
        assertEquals(1, YouTubePatches.count { it === SettingsHook })
        assertEquals(1, YouTubePatches.count { it === finalizeYouTubeSettings })
        assertSame(finalizeYouTubeSettings, YouTubePatches.last())
        assertFalse(finalizeYouTubeSettings.isToggleable)
    }
}

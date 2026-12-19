package io.github.nexalloy.morphe.youtube.interaction.commentsearch

import io.github.nexalloy.morphe.youtube.YouTubePatches
import io.github.nexalloy.morphe.youtube.interaction.playlistsearch.playlistSearchPatch
import io.github.nexalloy.morphe.youtube.misc.settings.SettingsHook
import io.github.nexalloy.morphe.youtube.misc.settings.finalizeYouTubeSettings
import io.github.nexalloy.morphe.youtube.misc.toolbar.actionBarMenuHookPatch
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

class CommentAndPlaylistSearchPatchTest {

    @Test
    fun `comment and playlist search patches are registered before settings hook`() {
        val settingsHookIndex = YouTubePatches.indexOf(SettingsHook)
        val finalizeIndex = YouTubePatches.indexOf(finalizeYouTubeSettings)
        assertTrue(settingsHookIndex >= 0 && finalizeIndex > settingsHookIndex)

        for ((name, patch) in listOf(
            "Comment search" to commentSearchPatch,
            "Playlist search" to playlistSearchPatch,
        )) {
            assertTrue(patch.isToggleable, "$name must be toggleable")
            assertSame(patch, YouTubePatches.single { it === patch })
            assertSame(patch, YouTubePatches.single { it.name == name })
            assertTrue(YouTubePatches.indexOf(patch) < settingsHookIndex)
        }
    }

    @Test
    fun `action bar menu hook is internal plumbing only`() {
        assertFalse(actionBarMenuHookPatch.isToggleable)
        assertEquals(0, YouTubePatches.count { it === actionBarMenuHookPatch })
    }
}

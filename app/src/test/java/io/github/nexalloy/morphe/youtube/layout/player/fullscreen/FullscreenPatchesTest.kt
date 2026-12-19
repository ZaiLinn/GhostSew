package io.github.nexalloy.morphe.youtube.layout.player.fullscreen

import io.github.nexalloy.morphe.youtube.YouTubePatches
import io.github.nexalloy.morphe.youtube.misc.settings.SettingsHook
import io.github.nexalloy.morphe.youtube.misc.settings.finalizeYouTubeSettings
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * Registry coverage for the runtime fullscreen patches.
 *
 * Preference keys covered here:
 * - morphe_disable_fullscreen_gestures (morphe_disable_fullscreen_pulled_up_gesture,
 *   morphe_disable_fullscreen_dragged_down_gesture, morphe_disable_fullscreen_sliding_down_gesture,
 *   morphe_disable_fullscreen_zoom_gesture, morphe_restore_pinch_to_zoom)
 * - morphe_exit_fullscreen
 * - morphe_open_videos_fullscreen
 * - morphe_force_fullscreen_landscape
 */
class FullscreenPatchesTest {

    private val toggleablePatches = listOf(
        "Disable fullscreen gestures" to disableFullscreenGesturesPatch,
        "Exit fullscreen mode" to exitFullscreenPatch,
        "Open videos fullscreen" to openVideosFullscreenPatch,
        "Force fullscreen landscape" to forceFullscreenLandscapePatch,
    )

    @Test
    fun `all fullscreen patches are registered and toggleable`() {
        for ((name, patch) in toggleablePatches) {
            assertTrue(patch.isToggleable, "$name must be toggleable")
            assertSame(patch, YouTubePatches.single { it === patch })
            assertSame(patch, YouTubePatches.single { it.name == name })
        }
    }

    @Test
    fun `fullscreen preferences are registered before the settings hook and finalization`() {
        val settingsHookIndex = YouTubePatches.indexOf(SettingsHook)
        val finalizeIndex = YouTubePatches.indexOf(finalizeYouTubeSettings)
        assertFalse(settingsHookIndex < 0)
        assertFalse(finalizeIndex < 0)
        for ((_, patch) in toggleablePatches) {
            assertTrue(YouTubePatches.indexOf(patch) < settingsHookIndex)
            assertTrue(YouTubePatches.indexOf(patch) < finalizeIndex)
        }
    }

    @Test
    fun `internal fullscreen interface plumbing patch is not user toggleable`() {
        assertNotNull(openVideosFullscreenHookPatch)
        assertFalse(openVideosFullscreenHookPatch.isToggleable)
        assertEquals(0, YouTubePatches.count { it === openVideosFullscreenHookPatch })
    }
}

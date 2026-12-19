package io.github.nexalloy.morphe.youtube.layout.player.buttons

import io.github.nexalloy.morphe.youtube.YouTubePatches
import io.github.nexalloy.morphe.youtube.misc.settings.SettingsHook
import kotlin.test.Test
import kotlin.test.assertSame
import kotlin.test.assertTrue

class MuteVideoButtonPatchTest {
    @Test
    fun muteButtonPatchIsToggleableAndRegisteredBeforeSettingsHook() {
        assertTrue(MuteVideoButtonPatch.isToggleable)
        assertSame(MuteVideoButtonPatch, YouTubePatches.single { it === MuteVideoButtonPatch })
        assertTrue(YouTubePatches.indexOf(MuteVideoButtonPatch) < YouTubePatches.indexOf(SettingsHook))
    }
}

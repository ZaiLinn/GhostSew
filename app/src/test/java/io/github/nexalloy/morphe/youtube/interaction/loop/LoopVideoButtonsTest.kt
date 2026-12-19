package io.github.nexalloy.morphe.youtube.interaction.loop

import io.github.nexalloy.morphe.youtube.YouTubePatches
import io.github.nexalloy.morphe.youtube.misc.settings.SettingsHook
import kotlin.test.Test
import kotlin.test.assertSame
import kotlin.test.assertTrue

class LoopVideoButtonsTest {
    @Test
    fun loopVideoButtonAndPatchAreToggleableAndRegisteredBeforeSettingsHook() {
        for (patch in listOf(LoopVideoButtonPatch, LoopVideoPatch)) {
            assertTrue(patch.isToggleable)
            assertSame(patch, YouTubePatches.single { it === patch })
            assertTrue(YouTubePatches.indexOf(patch) < YouTubePatches.indexOf(SettingsHook))
        }
    }
}

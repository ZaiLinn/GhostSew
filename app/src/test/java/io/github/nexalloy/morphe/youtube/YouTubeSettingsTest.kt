package io.github.nexalloy.morphe.youtube

import io.github.nexalloy.morphe.youtube.misc.settings.SettingsHook
import io.github.nexalloy.morphe.youtube.misc.settings.finalizeYouTubeSettings
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertSame

class YouTubeSettingsTest {
    @Test
    fun settingsAreFinalizedOnceAfterAllFeaturesEvenWhenSettingsHookRunsEarly() {
        assertEquals(1, YouTubePatches.count { it === SettingsHook })
        assertEquals(1, YouTubePatches.count { it === finalizeYouTubeSettings })
        assertSame(finalizeYouTubeSettings, YouTubePatches.last())
        assertFalse(finalizeYouTubeSettings.isToggleable)
    }
}

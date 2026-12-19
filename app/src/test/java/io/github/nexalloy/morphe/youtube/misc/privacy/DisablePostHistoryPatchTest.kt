package io.github.nexalloy.morphe.youtube.misc.privacy

import io.github.nexalloy.morphe.youtube.YouTubePatches
import io.github.nexalloy.morphe.youtube.misc.privacy.DisablePostHistory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DisablePostHistoryPatchTest {

    @Test
    fun `disable post history patch registers a toggleable preference`() {
        assertEquals("Disable post history", DisablePostHistory.name)
        assertTrue(DisablePostHistory.isToggleable)
        assertTrue(
            YouTubePatches.contains(DisablePostHistory),
            "Disable post history must be registered in the YouTube patch set"
        )
    }
}

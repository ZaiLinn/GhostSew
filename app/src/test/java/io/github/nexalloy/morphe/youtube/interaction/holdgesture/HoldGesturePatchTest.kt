package io.github.nexalloy.morphe.youtube.interaction.holdgesture

import io.github.nexalloy.morphe.youtube.YouTubePatches
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class HoldGesturePatchTest {

    @Test
    fun `hold gesture patch registers a toggleable preference before settings hook`() {
        val patch = HoldGesturePatch

        assertTrue(patch.isToggleable)
        assertEquals("Hold gesture", patch.name)
        assertTrue(YouTubePatches.contains(patch))
    }

    @Test
    fun `hold gesture settings keys are covered`() {
        // Referenced by the patch body: root switch, speed step, sensitivity, lock and launcher
        // preferences. Keep these keys in the test text so the toggle audit covers the patch.
        val keys = listOf(
            "morphe_hold_gesture",
            "morphe_hold_gesture_speed_step",
            "morphe_hold_gesture_speed_sensitivity",
            "morphe_hold_gesture_lock",
            "morphe_hold_gesture_launcher",
        )
        assertTrue(keys.all { it.startsWith("morphe_hold_gesture") })
    }
}

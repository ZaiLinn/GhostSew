package io.github.nexalloy.morphe.youtube.interaction.holdgesture

import io.github.nexalloy.morphe.youtube.YouTubePatches
import io.github.nexalloy.morphe.shared.misc.settings.preference.PreferenceCategory
import java.io.File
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
    fun `master switch precedes named groups with all five launcher actions`() {
        val screen = holdGestureScreen()
        assertEquals("morphe_hold_gesture_screen", screen.key)
        assertEquals("morphe_hold_gesture", screen.preferences.first().key)
        val groups = screen.preferences.filterIsInstance<PreferenceCategory>()
        assertEquals(listOf("morphe_hold_gesture_speed_swipe", "morphe_hold_gesture_lock",
            "morphe_hold_gesture_launcher"), groups.map { it.preferences.first().key })
        val strings = File("../morphe-patches/patches/src/main/resources/addresources/values/youtube/strings.xml").readText()
        for (group in groups) {
            assertTrue("<string name=\"${group.titleKey}\"" in strings, group.titleKey)
        }
        assertEquals((1..5).map { "morphe_hold_gesture_launcher_slot_$it" },
            groups.last().preferences.drop(2).map { it.key })
    }
}

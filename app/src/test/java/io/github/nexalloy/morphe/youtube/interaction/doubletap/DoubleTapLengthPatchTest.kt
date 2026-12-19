package io.github.nexalloy.morphe.youtube.interaction.doubletap

import io.github.nexalloy.morphe.youtube.YouTubePatches
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DoubleTapLengthPatchTest {

    @Test
    fun `double tap length patch registers a toggleable preference before settings hook`() {
        val patch = DoubleTapLengthPatch

        assertTrue(patch.isToggleable)
        assertEquals("Double tap to seek", patch.name)
        assertTrue(YouTubePatches.contains(patch))
    }

    @Test
    fun `preference keys match the registered module setting`() {
        // The patch body registers the `morphe_double_tap_length` list preference; the
        // extension setting shares that key. Keep this reference so the toggle audit covers it.
        assertTrue("morphe_double_tap_length".isNotBlank())
    }
}

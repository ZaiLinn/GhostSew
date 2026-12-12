package io.github.nexalloy.morphe.youtube

import io.github.nexalloy.morphe.youtube.misc.playercontrols.ControlStub
import io.github.nexalloy.morphe.youtube.shared.ResourceClassifier
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class YouTubeResourceHookTest {
    @Test
    fun cachesUnrelatedResourcesAsWellAsMatches() {
        var lookups = 0
        val search = ResourceClassifier { id ->
            lookups++
            id == 0x7f0e0032
        }
        repeat(10000) {
            assertFalse(search.resolve(0x7f0e09ad))
            assertTrue(search.resolve(0x7f0e0032))
        }
        assertEquals(2, lookups)
    }

    @Test
    fun preservesPlayerStubVariants() {
        assertEquals(ControlStub.BOTTOM, ControlStub.fromName("bottom_ui_container_stub"))
        assertEquals(ControlStub.BOTTOM, ControlStub.fromName("video_exploder_bottom_ui_container_stub"))
        assertEquals(ControlStub.TOP, ControlStub.fromName("controls_layout_stub"))
        assertEquals(ControlStub.TOP, ControlStub.fromName("elevated_controls_layout_stub"))
        assertEquals(ControlStub.OTHER, ControlStub.fromName("controls_layout_stub_secondary"))
        assertEquals(ControlStub.OTHER, ControlStub.fromName(""))
    }
}

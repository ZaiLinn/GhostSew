package io.github.nexalloy.revanced.twitch

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TwitchPlayerLayoutTest {
    @Test fun `recognizes a proportional corner frame at different densities`() {
        assertTrue(staleCornerFrame(1080, 608, 0f, 0f, 598, 336))
        assertTrue(staleCornerFrame(720, 405, 0f, 0f, 399, 224))
    }

    @Test fun `keeps centered fit crop letterbox and other aspect ratios`() {
        assertFalse(staleCornerFrame(1080, 608, 241f, 136f, 598, 336))
        assertFalse(staleCornerFrame(1080, 608, 0f, 0f, 1080, 608))
        assertFalse(staleCornerFrame(1080, 608, 0f, 0f, 1080, 455))
        assertFalse(staleCornerFrame(1080, 608, 0f, 0f, 598, 608))
        assertFalse(staleCornerFrame(1080, 608, 0f, 0f, 598, 420))
        assertFalse(staleCornerFrame(608, 1080, 0f, 0f, 336, 598))
        assertFalse(staleCornerFrame(0, 0, 0f, 0f, 0, 0))
    }
}

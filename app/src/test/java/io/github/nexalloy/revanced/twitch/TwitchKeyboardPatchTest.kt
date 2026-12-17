package io.github.nexalloy.revanced.twitch

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TwitchKeyboardPatchTest {
    @Test fun `covers the captured portrait transition until theatre catches up`() {
        val gap = TheatreGap()
        assertTrue(gap.update(true, true, true, 2376 - 1604))
        assertFalse(gap.needsTimeout)
        assertTrue(gap.update(true, false, true, 2376 - 1604))
        assertTrue(gap.needsTimeout)
        assertTrue(gap.update(true, false, false, 2376 - 1727))
        assertFalse(gap.update(true, false, false, 0))
        assertFalse(gap.needsTimeout)
        assertFalse(gap.update(true, false, false, 200))
    }

    @Test fun `requires a chat keyboard and releases for mini player or rotation`() {
        val gap = TheatreGap()
        assertFalse(gap.update(true, false, true, 772))
        assertFalse(gap.update(true, true, false, 772))
        assertFalse(gap.update(true, true, true, 0))
        assertTrue(gap.update(true, true, true, 772))
        assertFalse(gap.update(false, true, true, 772))
        assertFalse(gap.update(true, false, false, 300))
    }

    @Test fun `reopening cancels expiry and detach disarms even if input keeps focus`() {
        val gap = TheatreGap()
        assertTrue(gap.update(true, true, true, 772))
        assertTrue(gap.update(true, true, false, 650))
        assertTrue(gap.needsTimeout)
        assertTrue(gap.update(true, true, true, 772))
        assertFalse(gap.needsTimeout)
        gap.clear()
        assertFalse(gap.update(true, true, false, 772))
    }
}

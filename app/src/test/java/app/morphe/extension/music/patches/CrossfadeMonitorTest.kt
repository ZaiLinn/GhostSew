package app.morphe.extension.music.patches

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class CrossfadeMonitorTest {
    @Test
    fun `monitor slows far from the fade and preserves timing near the trigger`() {
        assertEquals(1000L, CrossfadePatch.MonitorTiming.delayMs(120_000))
        assertEquals(500L, CrossfadePatch.MonitorTiming.delayMs(2000))
        assertEquals(100L, CrossfadePatch.MonitorTiming.delayMs(400))
        assertEquals(100L, CrossfadePatch.MonitorTiming.delayMs(-200))
    }

    @Test
    fun `normal playback reaches the fade on time with fewer polls`() {
        var remaining = 180_000L
        var polls = 0
        while (remaining > 0 && polls < 1800) {
            remaining -= CrossfadePatch.MonitorTiming.delayMs(remaining)
            polls++
        }
        assertTrue(remaining in -99L..0L)
        assertTrue(polls < 210)
    }
}

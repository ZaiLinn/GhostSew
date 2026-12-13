package app.morphe.extension.music.patches

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CrossfadeMonitorTest {
    @Test
    fun `pausing or seeking into the fade window requires fresh playback progress`() {
        val monitor = CrossfadePatch.MonitorPosition()
        assertFalse(monitor.advanced(60_000, true))
        assertTrue(monitor.advanced(60_100, true))
        monitor.reset() // Pause between two samples.
        assertFalse(monitor.advanced(60_160, false))
        monitor.reset() // Seek to two seconds before the end of a three-minute track.
        assertFalse(monitor.advanced(178_000, false))
        repeat(10) { assertFalse(monitor.advanced(178_000, false)) }
        assertTrue(monitor.advanced(178_100, true))
        monitor.reset()
        assertFalse(monitor.advanced(60_160, false)) // Still waiting for the native seek.
        assertFalse(monitor.advanced(178_000, false))
        assertFalse(monitor.advanced(178_000, false))
        // Lock-screen playback may resume without playVideo.
        assertFalse(monitor.advanced(178_100, false))
        assertTrue(monitor.advanced(178_200, false))
    }

    @Test
    fun `monitor slows far from the fade and preserves timing near the trigger`() {
        assertEquals(5000L, CrossfadePatch.MonitorTiming.delayMs(120_000))
        assertEquals(500L, CrossfadePatch.MonitorTiming.delayMs(2000))
        assertEquals(100L, CrossfadePatch.MonitorTiming.delayMs(400))
        assertEquals(100L, CrossfadePatch.MonitorTiming.delayMs(-200))
    }

    @Test
    fun `fast playback keeps the same final sampling precision`() {
        for (speed in 1..4) {
            var remaining = 181_357L
            var samples = 0
            while (remaining > 0 && samples++ < 100) {
                remaining -= speed * CrossfadePatch.MonitorTiming.delayMs(remaining)
            }
            assertTrue(remaining in (1L - 100L * speed)..0L)
        }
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
        assertTrue(polls < 60)
    }
}

package app.morphe.extension.youtube.patches.components

import kotlin.test.*

class FeedRangeFilterTest {
    @Test fun viewLimitsAreInclusiveAndZeroDisablesEachEnd() {
        assertFalse(ViewCountFilter.isOutsideRange(0, 0, 0))
        assertTrue(ViewCountFilter.isOutsideRange(999, 1000, 0))
        assertTrue(ViewCountFilter.isOutsideRange(1001, 0, 1000))
        assertFalse(ViewCountFilter.isOutsideRange(1000, 1000, 1000))
        assertFalse(ViewCountFilter.isOutsideRange(500, 1000, 100))
    }

    @Test fun durationsUseLocalizedDigitsAndRejectUnknownBadges() {
        assertEquals(3723L, VideoDurationFilter.parseDurationSeconds("1:02:03"))
        assertEquals(249L, VideoDurationFilter.parseDurationSeconds("٤.٠٩"))
        for (text in listOf("LIVE", "4K", "1:60", "1:", "1:2:3:4", "99999999999999999999:00")) {
            assertEquals(0L, VideoDurationFilter.parseDurationSeconds(text))
        }
    }

    @Test fun minutesAreComparedToSecondsWithoutOverflow() {
        assertFalse(VideoDurationFilter.isOutsideRange(0, 1, 2))
        assertFalse(VideoDurationFilter.isOutsideRange(60, 1, 1))
        assertTrue(VideoDurationFilter.isOutsideRange(61, 0, 1))
        assertTrue(VideoDurationFilter.isOutsideRange(59, 1, 0))
        assertFalse(VideoDurationFilter.isOutsideRange(59, 5, 2))
        assertFalse(VideoDurationFilter.isOutsideRange(59, 0, Long.MAX_VALUE))
    }
}

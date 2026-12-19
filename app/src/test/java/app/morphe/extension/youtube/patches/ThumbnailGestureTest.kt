package app.morphe.extension.youtube.patches

import app.morphe.extension.youtube.patches.FeedThumbnailStoryboard.MoveDecision
import kotlin.test.*

class ThumbnailGestureTest {
    @Test fun onlyStationaryCardsWithAnArmedHorizontalDragScrub() {
        fun move(armed: Boolean, x: Float, y: Float, moved: Boolean = false) =
            FeedThumbnailStoryboard.evaluateMove(armed, x, y, x, y, 8f, moved)
        assertEquals(MoveDecision.WAIT, move(false, 2f, 2f))
        assertEquals(MoveDecision.DISARM_PASS_THROUGH, move(false, 20f, 1f))
        assertEquals(MoveDecision.DISARM_PASS_THROUGH, move(true, 1f, 20f))
        assertEquals(MoveDecision.DISARM_PASS_THROUGH, move(true, 20f, 1f, true))
        assertEquals(MoveDecision.START_SCRUB, move(true, -20f, 1f))
    }

    @Test fun releaseCannotOpenBeyondTheLastSecond() {
        assertEquals(59, FeedThumbnailStoryboard.computeOpenStartSeconds(60, 60))
        assertEquals(0, FeedThumbnailStoryboard.computeOpenStartSeconds(-1, 60))
    }
}

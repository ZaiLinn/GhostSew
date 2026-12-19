package io.github.nexalloy.morphe.youtube.layout.feedviews

import io.github.nexalloy.morphe.youtube.YouTubePatches
import io.github.nexalloy.morphe.youtube.layout.feedviews.feedViewCountPatch
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class FeedViewCountPatchTest {

    @Test
    fun `feed view count patch registers a toggleable preference`() {
        assertEquals("Feed view count", feedViewCountPatch.name)
        assertTrue(feedViewCountPatch.isToggleable)
        assertTrue(
            YouTubePatches.contains(feedViewCountPatch),
            "Feed view count must be registered in the YouTube patch set"
        )
    }
}

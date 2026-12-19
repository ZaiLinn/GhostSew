package app.morphe.extension.youtube.patches.components

import app.morphe.extension.youtube.innertube.WatchProgress.*
import app.morphe.extension.youtube.patches.components.WatchedVideoFilter.Screen
import kotlin.test.*

class WatchedVideoFilterTest {
    @Test fun screensRespectChannelAndSubscriptionOverrides() {
        assertEquals(Screen.HOME, WatchedVideoFilter.resolveScreen("FEwhat_to_watch", false, false))
        assertEquals(Screen.SUBSCRIPTIONS, WatchedVideoFilter.resolveScreen("FEwhat_to_watch", false, true))
        assertEquals(Screen.SEARCH, WatchedVideoFilter.resolveScreen("", true, false))
        assertEquals(Screen.CHANNEL, WatchedVideoFilter.resolveScreen("UC" + "a".repeat(22), true, false))
        assertNull(WatchedVideoFilter.resolveScreen("FElibrary", false, false))
    }

    @Test fun percentageIsInclusiveAndUnknownProgressStaysVisible() {
        assertTrue(WatchedVideoFilter.isWatched(.9f, 90))
        for (progress in listOf(.89f, 0f, Float.NaN, 1.1f)) {
            assertFalse(WatchedVideoFilter.isWatched(progress, 90))
        }
    }

    @Test fun collectionsDoNotInheritVideoProgress() {
        fun progress(playlist: Boolean, mix: Boolean): Float {
            val thumb = VideoThumbnail.newBuilder().setProgress(.95f).setIsPlaylist(playlist).setIsMix(mix)
            val grid = GridVideoModel.newBuilder().setData(GridVideoData.newBuilder().setThumbnail(thumb))
            val component = ComponentType.newBuilder().setModel(ElementModel.newBuilder().setGridVideoModel(grid))
            val element = Element.newBuilder().setType(ElementType.newBuilder().setComponentType(component)).build()
            return WatchedVideoFilter.getProgress(Element.parseFrom(element.toByteArray()))
        }
        assertEquals(.95f, progress(false, false))
        assertEquals(0f, progress(true, false))
        assertEquals(0f, progress(false, true))
    }
}

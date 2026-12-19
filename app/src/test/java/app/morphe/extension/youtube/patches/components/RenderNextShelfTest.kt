package app.morphe.extension.youtube.patches.components

import app.morphe.extension.youtube.patches.utils.ProtoNode
import kotlin.test.*

class RenderNextShelfTest {
    private fun field(tag: Int, bytes: ByteArray) = ProtoNode.encode { it.writeByteArray(tag, bytes) }

    private fun video(count: String, live: Boolean = false): ByteArray {
        val metadata = field(218178449, field(2, field(1, field(1, count.toByteArray()))))
        return if (live) metadata + field(7, "yt_fill_live_24".toByteArray()) else metadata
    }

    private fun shelf(item: Int, vararg videos: ByteArray): ByteArray {
        val data = videos.fold(field(3, "header".toByteArray())) { result, video -> result + field(item, video) }
        return field(1, field(168777401, field(5, field(312131490, field(20, data)))))
    }

    @Test fun feedAndSearchKeepLiveUnknownAndInRangeItemsInOrder() {
        for (tag in listOf(9, 17)) {
            val live = video("10", true)
            val unknown = video("unknown")
            val input = shelf(tag, video("12"), live, video("300"), unknown, video("999"))
            assertContentEquals(shelf(tag, live, video("300"), unknown),
                ViewCountFilter.removeHiddenShelfVideos(input, 100, 500))
            assertSame(input, ViewCountFilter.removeHiddenShelfVideos(input, 0, 0))
            assertSame(input, ViewCountFilter.removeHiddenShelfVideos(input, 500, 100))
            assertTrue(ViewCountFilter.removeHiddenShelfVideos(shelf(tag, video("12")), 100, 0).isEmpty())
        }
    }

    @Test fun unrelatedAndTruncatedMessagesPassThrough() {
        val input = shelf(9, video("12"))
        for (bytes in listOf(input.copyOf(input.size - 1), video("12"), shelf(8, video("12")))) {
            assertSame(bytes, ViewCountFilter.removeHiddenShelfVideos(bytes, 100, 0))
        }
    }
}

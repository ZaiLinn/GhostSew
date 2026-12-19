package app.morphe.extension.youtube.patches.utils

import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.*
import kotlin.test.*

class FlyoutVideoParserTest {
    private val id = "abc12345678"

    private fun element(model: ElementModel.Builder) = Element.newBuilder().setType(
        ElementType.newBuilder().setComponentType(ComponentType.newBuilder().setModel(model))
    ).build().toByteArray()

    private fun lockup(type: Int, content: String) = element(ElementModel.newBuilder().setLockupModel(
        LockupModel.newBuilder().setViewModel(LockupViewModelHolder.newBuilder().setLockupViewModel(
            LockupViewModel.newBuilder().setContentType(type).setContentId(content)
        ))
    ))

    @Test fun directCardNeedsNoAccessibilityLabel() {
        assertEquals(id, FlyoutVideoParser.parse(lockup(1, id)).videoId())
        val short = FlyoutVideoParser.parse(lockup(3, id))
        assertTrue(short.isShort)
        assertEquals(id, short.videoId())
        assertTrue(FlyoutVideoParser.parse(lockup(2, id)).isNotVideo)
        assertTrue(FlyoutVideoParser.parse(lockup(1, "PL_invalid")).isNotVideo)
    }

    @Test fun shelfAndInvalidBuffersDoNotSelectFirstThumbnail() {
        val shelf = element(ElementModel.newBuilder().setHorizontalShelfModel(HorizontalShelfModel.getDefaultInstance()))
        val thumb = ProtoNode.encodeString(15, "https://i.ytimg.com/vi/$id/default.jpg")
        for (data in listOf(null, byteArrayOf(0), shelf + thumb, thumb)) {
            assertEquals("", FlyoutVideoParser.parse(data).videoId())
        }
    }

    @Test fun titleDisambiguatesSeriesWithSharedPrefix() {
        val bytes = ("旅行 日记 第 一集 https://i.ytimg.com/vi/abcdefghijk/ " +
            "旅行 日记 第 二集 https://i.ytimg.com/vi_webp/$id/").toByteArray()
        assertEquals(id, FlyoutVideoParser.findVideoIdOfTitle(bytes, "旅行 • 日记 第 二集"))
        assertEquals("", FlyoutVideoParser.findVideoIdOfText(bytes, "旅行 日记 第 三集"))
        assertEquals("", FlyoutVideoParser.findVideoIdOfText(bytes, "…"))
    }
}

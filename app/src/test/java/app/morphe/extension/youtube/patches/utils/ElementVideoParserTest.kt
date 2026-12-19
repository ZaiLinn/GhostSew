package app.morphe.extension.youtube.patches.utils

import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.*
import com.google.protobuf.CodedOutputStream
import java.io.ByteArrayOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ElementVideoParserTest {
    private val id = "a_B-c123456"
    private val thumbnail = "https://i.ytimg.com/vi_webp/$id/hqdefault.webp"

    private fun card(vararg texts: String, model: ElementModel = ElementModel.getDefaultInstance()): ByteArray {
        val output = ByteArrayOutputStream()
        Element.newBuilder().setType(ElementType.newBuilder().setComponentType(
            ComponentType.newBuilder().setModel(model)
        )).build().writeTo(output)
        val writer = CodedOutputStream.newInstance(output)
        texts.forEach { writer.writeString(15, it) }
        writer.flush()
        return output.toByteArray()
    }

    @Test
    fun durationRequirementExcludesLiveStreamsAndShorts() {
        val regular = card("video_lockup.eml", thumbnail, "1:02:03")
        assertEquals(id, ElementVideoParser.findVideoId(regular, true))
        val live = card(thumbnail, "4:05", "yt_outline_experimental_live_black_24")
        assertEquals(id, ElementVideoParser.findVideoId(live, false))
        assertNull(ElementVideoParser.findVideoId(live, true))
        val short = card(thumbnail, "0:15", model = ElementModel.newBuilder()
            .setShortsVideoCellModel(ShortsVideoCellModel.getDefaultInstance()).build())
        assertNull(ElementVideoParser.findVideoId(short, true))
    }

    @Test
    fun singleThumbnailDoesNotTurnCollectionsIntoVideos() {
        val playlist = ElementModel.newBuilder()
            .setCompactPlaylistModel(CompactPlaylistModel.getDefaultInstance()).build()
        val shelf = ElementModel.newBuilder()
            .setHorizontalShelfModel(HorizontalShelfModel.getDefaultInstance()).build()
        for (collection in listOf(playlist, shelf)) {
            assertNull(ElementVideoParser.findVideoId(card(thumbnail, model = collection), false))
        }
    }

    @Test
    fun attachedThumbnailIsOnlyResolvedOnSingleVideoTemplates() {
        val second = "/vi/12345678901/default.jpg"
        val otherSize = "/vi/$id/default.jpg"
        assertEquals(id, ElementVideoParser.findVideoId(
            card("video_lockup_with_attachment.eml", second, thumbnail, otherSize), false))
        assertNull(ElementVideoParser.findVideoId(
            card("video_lockup_shelf.eml", second, thumbnail, otherSize), false))
    }
}

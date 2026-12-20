package io.github.nexalloy.revanced.twitter.downloads

import org.junit.jupiter.api.Test
import kotlin.test.*

class MediaSourceTest {
    @Test fun `selects highest bitrate complete MP4 and excludes HLS`() {
        val low = "https://video.twimg.com/ext_tw_video/a/vid/320x180/a.mp4"
        val high = "https://video.twimg.com/ext_tw_video/a/vid/1280x720/a.mp4?tag=12"
        assertEquals(high, bestMp4(listOf(
            MediaVariant(low, 256000, "video/mp4"),
            MediaVariant("https://video.twimg.com/a/playlist.m3u8", 9999999, "application/x-mpegURL"),
            MediaVariant(high, 2176000, "video/mp4"),
        )).toString())
    }

    @Test fun `GIF MP4 with no bitrate remains downloadable`() {
        val url = "https://video.twimg.com/tweet_video/animation.mp4"
        assertEquals(url, bestMp4(listOf(MediaVariant(url, null, "video/mp4"))).toString())
    }

    @Test fun `retains CDN query parameters and accepts uppercase MIME`() {
        val url = "https://video.twimg.com/a.mp4?token=a%2Bb&tag=12"
        assertEquals(url, bestMp4(listOf(MediaVariant(url, 1, "VIDEO/MP4"))).toString())
    }

    @Test fun `rejects unsupported origins and malformed source URIs`() {
        for (url in listOf("http://video.twimg.com/a.mp4", "https://video.twimg.com.evil.test/a.mp4",
            "https://user@video.twimg.com/a.mp4", "https://video.twimg.com:8443/a.mp4",
            "https://video.twimg.com/a.mp4#fragment", "https://video.twimg.com/", "not a URI")) {
            assertNull(videoCdnUri(url), url)
        }
    }

    @Test fun `missing playable variants produce no download`() {
        assertNull(bestMp4(emptyList()))
        assertNull(bestMp4(listOf(MediaVariant("https://video.twimg.com/a.m3u8", null, "application/x-mpegURL"))))
    }

    @Test fun `filenames cannot escape the download folder`() {
        assertEquals("X_media_123.mp4", downloadFileName(null, 123))
        val name = downloadFileName("../../a/b?secret", 123)
        assertFalse(name.contains('/'))
        assertFalse(name.contains(".."))
        assertTrue(name.endsWith("_123.mp4"))
    }
    @Test fun `rejects empty and truncated responses before publication`() {
        assertFailsWith<java.io.IOException> { copyMedia(byteArrayOf().inputStream(), java.io.ByteArrayOutputStream(), -1) }
        assertFailsWith<java.io.IOException> { copyMedia(byteArrayOf(1, 2).inputStream(), java.io.ByteArrayOutputStream(), 3) }
    }

    @Test fun `streams a complete response without buffering the whole media`() {
        val bytes = ByteArray(150_000) { (it % 251).toByte() }
        val output = java.io.ByteArrayOutputStream()
        assertEquals(bytes.size.toLong(), copyMedia(bytes.inputStream(), output, bytes.size.toLong()))
        assertContentEquals(bytes, output.toByteArray())
    }


    @Test fun mixedGalleryContinuesAfterFailureAndDeduplicates() {
        val image = photoCdnUri("https://pbs.twimg.com/media/id?format=jpg&name=orig")!!
        val video = videoCdnUri("https://video.twimg.com/file.mp4")!!
        val result = gallerySources(listOf(image, null, "bad", video, image)) {
            it as java.net.URI
        }
        assertEquals(listOf(image, video), result)
    }

    @Test fun imagesRequireSupportedResponseTypes() {
        assertEquals("jpg", imageExtension("image/jpeg; charset=binary"))
        assertEquals("webp", imageExtension("IMAGE/WEBP"))
        assertNull(imageExtension("text/html"))
        assertNull(imageExtension("application/octet-stream"))
        assertNull(imageExtension(null))
    }
}

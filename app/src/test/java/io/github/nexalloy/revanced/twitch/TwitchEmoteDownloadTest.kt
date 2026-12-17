package io.github.nexalloy.revanced.twitch

import java.io.File
import java.io.IOException
import kotlin.test.*

class TwitchEmoteDownloadTest {
    private val seven = ChatEmote("nx7_a", "a/2x_static.webp", "a/2x.gif")
    private val bttv = ChatEmote("nxb_b", "b/2x.png", "b/2x")
    private val ffz = ChatEmote("nxf_c", "c/2", "c/animated/2")

    @Test fun `downloads start at maximum scale independently of chat previews`() {
        assertEquals(listOf("a/4x.gif", "a/4x.webp", "a/3x.gif"), seven.downloadUrls().take(3))
        assertEquals(listOf("b/3x", "b/3x.webp"), bttv.downloadUrls().take(2))
        assertEquals(listOf("c/animated/4.gif", "c/animated/4"), ffz.downloadUrls().take(2))
        assertEquals("a/2x.webp", seven.playbackUrls().first())
        assertEquals("a/4x.webp", ChatEmote("nx7_a", "a/2x.webp").downloadUrls().first())
        assertEquals("b/3x.png", ChatEmote("nxb_b", "b/2x.png").downloadUrls().first())
        assertEquals("c/4", ChatEmote("nxf_c", "c/1").downloadUrls().first())
    }

    private fun withFile(test: (File) -> Unit) {
        val file = kotlin.io.path.createTempFile().toFile()
        try { test(file) } finally { file.delete() }
    }

    private fun gif(count: Int): ByteArray {
        val header = "GIF89a".toByteArray() + byteArrayOf(1,0,1,0,-128,0,0,0,0,0,-1,-1,-1)
        val frame = byteArrayOf(0x2c,0,0,0,0,1,0,1,0,0,2,2,0x44,1,0)
        // A comment containing a frame marker must not count as an image.
        var bytes = header + byteArrayOf(0x21,-2,1,0x2c,0)
        repeat(count) { bytes += frame }
        return bytes + 0x3b.toByte()
    }

    @Test fun `a poster or interrupted request cannot replace an animation`() = withFile { file ->
        val attempts = mutableListOf<String>()
        val mime = seven.fetchDownload(file) { url, output ->
            attempts.add(url)
            if (attempts.size == 2) throw IOException()
            output.writeBytes(gif(if (attempts.size == 1) 1 else 2))
            "image/gif"
        }
        assertEquals(seven.downloadUrls().take(3), attempts)
        assertEquals("image/gif", mime)
        assertContentEquals(gif(2), file.readBytes())
        assertNull(seven.fetchDownload(file) { _, output ->
            output.writeBytes(gif(2).dropLast(1).toByteArray())
            "image/gif"
        })
        assertNull(ffz.fetchDownload(file) { _, _ -> "image/png" })
    }

    @Test fun `WebP requires multiple whole frame chunks including padding`() = withFile { file ->
        fun chunk(tag: String) = tag.toByteArray() + byteArrayOf(19,0,0,0) + ByteArray(20)
        fun webp(last: String): ByteArray {
            val body = "WEBP".toByteArray() + chunk("ANMF") + chunk(last)
            return "RIFF".toByteArray() + byteArrayOf(body.size.toByte(),0,0,0) + body
        }
        file.writeBytes(webp("EXIF"))
        assertFalse(hasMultipleEmoteFrames(file, "image/webp"))
        file.writeBytes(webp("ANMF"))
        assertTrue(hasMultipleEmoteFrames(file, "image/webp"))
        file.writeBytes(file.readBytes().dropLast(1).toByteArray())
        assertFalse(hasMultipleEmoteFrames(file, "image/webp"))
    }
}

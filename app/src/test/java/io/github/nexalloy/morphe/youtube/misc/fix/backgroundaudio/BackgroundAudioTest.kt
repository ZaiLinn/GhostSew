package io.github.nexalloy.morphe.youtube.misc.fix.backgroundaudio

import io.github.nexalloy.morphe.youtube.YouTubePatches
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.luckypray.dexkit.DexKitBridge
import java.io.File
import kotlin.test.*

class BackgroundAudioTest {
    private class Output : AutoCloseable {
        var closes = 0
        override fun close() { closes++ }
    }

    @Test fun pairedDetachReusesOutputUntilReattachOrRelease() {
        val state = OutputHandoff<Output>()
        val first = Any()
        val second = Any()
        val a = Output()
        val b = Output()
        assertTrue(state.detach(first, { true }, { a }) { assertSame(a, it) })
        assertTrue(state.detach(first, { error("second detach") }, { error("duplicate") }) { error("duplicate") })
        assertTrue(state.detach(second, { true }, { b }) {})
        state.finish(first)
        state.finish(first)
        assertEquals(1, a.closes)
        assertEquals(0, b.closes)
        assertFalse(state.detach(first, { false }, { error("inactive") }) {})
        state.finish(second)
        assertEquals(1, b.closes)
    }

    @Test fun failedAttachmentReleasesOutputAndKeepsOriginalPathAvailable() {
        val state = OutputHandoff<Output>()
        val key = Any()
        val output = Output()
        assertFailsWith<IllegalStateException> {
            state.detach(key, { true }, { output }) { error("surface rejected") }
        }
        assertEquals(1, output.closes)
        assertFalse(state.detach(key, { false }, { error("inactive") }) {})
        state.finish(key)
        assertEquals(1, output.closes)
    }

    @Test fun youtubeFrameworkAdapterForwardsBothDetachCallsAndRelease() {
        assertTrue(keepBackgroundAudio.isToggleable)
        assertEquals(1, YouTubePatches.count { it === keepBackgroundAudio })
        val apk = File("binaries/com.google.android.youtube_21.45.82.apk")
        assumeTrue(apk.isFile, "YouTube 21.45.82 APK missing")
        System.loadLibrary("dexkit")
        DexKitBridge.create(apk.absolutePath).use { bridge ->
            val targets = frameworkVideoOutputs(bridge)
            assertEquals(3, targets.size)
            val owner = targets.map { it.declaredClassName }.distinct().single()
            assertEquals("apfc", owner)
            assertEquals(setOf("setSurface", "setDisplay", "release"), targets.flatMap { method ->
                method.invokes.filter { it.declaredClassName == "android.media.MediaPlayer" }.map { it.name }
            }.toSet())
            val handler = bridge.getClassData("apfy")!!.methods.single { it.name == "handleMessage" }
            val setters = handler.invokes.filter { it.declaredClassName == "apff" }
            for (method in targets.filter { it.paramCount == 1 }) {
                assertTrue(setters.any { it.descriptor.substringAfter("->") == method.descriptor.substringAfter("->") })
            }
        }
    }
}

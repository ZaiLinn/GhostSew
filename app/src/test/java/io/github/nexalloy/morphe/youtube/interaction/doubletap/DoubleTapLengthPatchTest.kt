package io.github.nexalloy.morphe.youtube.interaction.doubletap

import io.github.nexalloy.morphe.youtube.interaction.chapterskip.DoubleTapInfoCtorFingerprint
import io.github.nexalloy.morphe.youtube.YouTubePatches
import io.github.nexalloy.morphe.youtube.misc.settings.finalizeYouTubeSettings
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.luckypray.dexkit.DexKitBridge
import java.io.File
import java.lang.reflect.Modifier
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DoubleTapLengthPatchTest {

    @Test
    fun `double tap length patch registers a toggleable preference before settings hook`() {
        val patch = DoubleTapLengthPatch

        assertTrue(patch.isToggleable)
        assertEquals("Double tap to seek", patch.name)
        val patches = YouTubePatches.toList()
        assertTrue(patches.indexOf(patch) in 0 until patches.indexOf(finalizeYouTubeSettings))
    }

    @Test
    fun `seek replaces only the duration and preserves chapter skip and host fallback`() {
        val event = Any()
        val args = arrayOf<Any?>(event, 1, true, "original")
        replaceSeekDuration(args, 0) { error("disabled") }
        replaceSeekDuration(args, 10) { throw IllegalAccessException() }
        replaceSeekDuration(args, 10) { null }
        assertEquals("original", args[3])
        for (seconds in listOf(3, 10, 240)) {
            replaceSeekDuration(args, seconds) { it }
            assertEquals(listOf(event, 1, true, seconds * 1_000_000_000L), args.toList())
        }
    }

    @Test
    fun `YouTube 21 45 82 provides the host duration factory used by double tap`() {
        val apk = File("binaries/com.google.android.youtube_21.45.82.apk")
        assumeTrue(apk.isFile, "YouTube APK missing")
        System.loadLibrary("dexkit")
        DexKitBridge.create(apk.absolutePath).use { bridge ->
            with(bridge) {
                val type = DoubleTapInfoCtorFingerprint().paramTypes[3]
                assertEquals("Lj$/time/Duration;", type.descriptor)
                assertTrue(type.methods.any {
                    it.name == "ofNanos" && Modifier.isStatic(it.modifiers) &&
                        it.paramTypes.map { p -> p.descriptor } == listOf("J") &&
                        it.returnType?.descriptor == type.descriptor
                })
            }
        }
    }
}

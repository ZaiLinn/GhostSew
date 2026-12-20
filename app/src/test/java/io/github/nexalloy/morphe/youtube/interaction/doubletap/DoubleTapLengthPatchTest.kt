package io.github.nexalloy.morphe.youtube.interaction.doubletap

import io.github.nexalloy.morphe.youtube.interaction.chapterskip.DoubleTapInfoCtorFingerprint
import io.github.nexalloy.morphe.youtube.YouTubePatches
import io.github.nexalloy.morphe.youtube.misc.settings.finalizeYouTubeSettings
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.luckypray.dexkit.DexKitBridge
import java.io.File
import java.time.Duration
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
    fun `configured seconds preserve host direction and chapter flag`() {
        val binding = SeekDurationBinding(Duration::class.java)
        val event = Any()
        for (seconds in listOf(3, 10, 240)) for (direction in listOf(-1L, 1L)) {
            val side = if (direction < 0) 2 else 1
            for (chapter in listOf(false, true)) {
                val args = arrayOf<Any?>(event, side, chapter, Duration.ofSeconds(5 * direction))
                binding.replace(args, seconds)
                assertEquals(listOf(event, side, chapter, Duration.ofSeconds(seconds * direction)), args.toList())
            }
        }
    }

    @Test
    fun `disabled malformed or zero seeks preserve original value`() {
        val binding = SeekDurationBinding(Duration::class.java)
        for (original in listOf(null, "unknown", Duration.ZERO, Duration.ofSeconds(-5))) {
            val args = arrayOf<Any?>(Any(), 2, false, original)
            binding.replace(args, if (original == Duration.ofSeconds(-5)) 0 else 10)
            assertEquals(original, args[3])
        }
        binding.replace(emptyArray(), 10)
        val overflow = Duration.ofSeconds(Long.MAX_VALUE)
        val args = arrayOf<Any?>(Any(), 1, false, overflow)
        binding.replace(args, 10)
        assertEquals(overflow, args[3])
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
                    it.name == "toMillis" && it.paramTypes.isEmpty() && it.returnType?.descriptor == "J"
                })
                assertTrue(type.methods.any {
                    it.name == "ofNanos" && Modifier.isStatic(it.modifiers) &&
                        it.paramTypes.map { p -> p.descriptor } == listOf("J") &&
                        it.returnType?.descriptor == type.descriptor
                })
            }
        }
    }
}

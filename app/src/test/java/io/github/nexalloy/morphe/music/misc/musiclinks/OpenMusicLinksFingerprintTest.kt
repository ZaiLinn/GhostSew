package io.github.nexalloy.morphe.music.misc.musiclinks

import app.morphe.extension.music.shared.QueueAddEndpoints
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import org.luckypray.dexkit.DexKitBridge
import java.io.File
import kotlin.test.assertContentEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class OpenMusicLinksFingerprintTest {
    @Test
    fun `queue add endpoint protobuf encoding matches expected wire format`() {
        val videoBytes = QueueAddEndpoints.videoAtEnd("dQw4w9WgXcQ")
        // field 1 (QueueTarget): length 13 -> field 1 (videoId): length 11 + "dQw4w9WgXcQ",
        // field 2 (insertPosition): varint 2 (INSERT_AT_END)
        val expectedVideo = byteArrayOf(0x0A, 0x0D, 0x0A, 0x0B) +
            "dQw4w9WgXcQ".toByteArray(Charsets.UTF_8) +
            byteArrayOf(0x10, 0x02)
        assertContentEquals(expectedVideo, videoBytes)

        val playlistBytes = QueueAddEndpoints.playlistAtEnd("PL123")
        // field 1 (QueueTarget): length 7 -> field 2 (playlistId): length 5 + "PL123",
        // field 2 (insertPosition): varint 2 (INSERT_AT_END)
        val expectedPlaylist = byteArrayOf(0x0A, 0x07, 0x12, 0x05) +
            "PL123".toByteArray(Charsets.UTF_8) +
            byteArrayOf(0x10, 0x02)
        assertContentEquals(expectedPlaylist, playlistBytes)
    }

    @Test
    fun `music 94651 queue add command fingerprints resolve uniquely`() {
        val apk = System.getenv("MUSIC_TEST_APK")?.let(::File)
            ?: File("binaries/com.google.android.apps.youtube.music_9.46.51.apk")
        assumeTrue(apk.isFile, "Supply Music 9.46.51 base APK with MUSIC_TEST_APK")
        System.loadLibrary("dexkit")
        DexKitBridge.create(apk.absolutePath).use { bridge ->
            with(bridge) {
                val resolver = QueueAddEndpointCommandFingerprint()
                assertNotNull(resolver)
                val extField = queueAddEndpointExtensionField()
                assertNotNull(extField)
                val defaultField = queueAddEndpointDefaultInstanceField()
                assertNotNull(defaultField)
                assertEqualsDescriptor(extField.declaredClass.descriptor, defaultField.type.descriptor)
                assertTrue(commandCreateBuilderMethod().name == "createBuilder")
                assertNotNull(commandSetExtensionMethod())
            }
        }
    }

    private fun assertEqualsDescriptor(expected: String, actual: String) {
        assertTrue(expected == actual, "Expected $expected but got $actual")
    }
}

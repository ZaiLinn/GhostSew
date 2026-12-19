package app.morphe.extension.shared.spoof.requests

import app.morphe.extension.shared.innertube.PlayerResponseOuterClass.PlayerConfig
import com.google.protobuf.CodedOutputStream
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.ByteArrayOutputStream

class StreamingDataRequestTest {
    companion object {
        private const val PLAYBACK_START_CONFIG_FIELD = 60102073
        private const val AUDIO_CONFIG_FIELD = 55405814
    }

    private fun playerConfigWithStartConfig(startConfigBytes: ByteArray?): ByteArray {
        val out = ByteArrayOutputStream()
        val coded = CodedOutputStream.newInstance(out)
        if (startConfigBytes != null) {
            coded.writeByteArray(PLAYBACK_START_CONFIG_FIELD, startConfigBytes)
        }
        coded.flush()
        return out.toByteArray()
    }

    private fun samplePlaybackStartConfig(startMs: Long): ByteArray {
        // Minimal nested PlaybackStartPolicy-shaped message (field 6 -> field 1 = startMs).
        val inner = ByteArrayOutputStream()
        val innerCoded = CodedOutputStream.newInstance(inner)
        innerCoded.writeInt64(1, startMs)
        innerCoded.flush()

        val outer = ByteArrayOutputStream()
        val outerCoded = CodedOutputStream.newInstance(outer)
        outerCoded.writeByteArray(6, inner.toByteArray())
        outerCoded.flush()
        return outer.toByteArray()
    }

    @Test
    fun preservesPlaybackStartConfigFromAppPlayerConfig() {
        val expectedStartConfig = samplePlaybackStartConfig(123_000L)
        val appPlayerConfig = playerConfigWithStartConfig(expectedStartConfig)

        // Spoofed client config without playbackStartConfig, carrying another field.
        val spoofedOut = ByteArrayOutputStream()
        val spoofedCoded = CodedOutputStream.newInstance(spoofedOut)
        val audioOut = ByteArrayOutputStream()
        val audioCoded = CodedOutputStream.newInstance(audioOut)
        audioCoded.writeBool(4, false)
        audioCoded.flush()
        spoofedCoded.writeByteArray(AUDIO_CONFIG_FIELD, audioOut.toByteArray())
        spoofedCoded.flush()

        val merged = StreamingDataRequest.addAppPlayerConfig(
            spoofedOut.toByteArray(),
            appPlayerConfig,
        )
        val parsed = PlayerConfig.parseFrom(merged)

        assertTrue(parsed.hasPlaybackStartConfig())
        assertArrayEquals(expectedStartConfig, parsed.playbackStartConfig.toByteArray())
        assertTrue(parsed.hasAudioConfig())
    }

    @Test
    fun clearsPlaybackStartConfigWhenAbsentInAppPlayerConfig() {
        val spoofedWithStaleStart = playerConfigWithStartConfig(samplePlaybackStartConfig(45_000L))
        val emptyAppConfig = playerConfigWithStartConfig(null)

        val merged = StreamingDataRequest.addAppPlayerConfig(
            spoofedWithStaleStart,
            emptyAppConfig,
        )
        val parsed = PlayerConfig.parseFrom(merged)

        assertFalse(parsed.hasPlaybackStartConfig())
    }
}

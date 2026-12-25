package io.github.nexalloy.revanced.instagram

import java.util.function.Consumer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * The call recorder reads every frame through reflection, so these tests drive a frame through
 * [CallRecordEngine.frame] with a real [java.lang.reflect.Method] call: a zero-argument method
 * handed a stray argument (an empty array passed as one argument) throws on invoke, and the track
 * then never sees a frame — the silence timeout ends the recording about five seconds in.
 */
class CallRecordFrameReflectionTest {
    /** A stand-in for the engine's frame proxy: the zero-arg getters the recorder reads. */
    private class FakeFrame(
        private val rate: Int,
        private val channels: Int,
        private val samples: Int,
    ) {
        private val data = FakeAudioData(ShortArray(samples * channels) { 1_000 })
        fun getMetadata(): Any = this
        fun getSampleRate(): Int = rate
        fun getNumberOfChannels(): Int = channels
        fun getNumberOfSamples(): Int = samples
        fun getIsMuted(): Boolean = false
        fun getAudioData(): Any = data
    }

    /** The engine's audio data buffer: its short payload comes back by sample count. */
    private class FakeAudioData(private val pcm: ShortArray) {
        fun getAudioData(count: Int): ShortArray = pcm.copyOfRange(0, minOf(count, pcm.size))
    }

    /** The recording sink the engine gets: holds the frame consumer the tracker pushed into it. */
    private class FakeSink(val consumer: Consumer<Any>)

    /** The engine's audio API: addSink/removeSink with the shapes the patch binds. */
    private class FakeApi {
        var sink: FakeSink? = null

        fun addSink(id: String, stream: Int, sink: FakeSink) {
            this.sink = sink
        }

        fun removeSink(id: String, stream: Int, sink: FakeSink) {
            if (this.sink === sink) this.sink = null
        }
    }

    private fun bindings() = CallRecordSinkBindings(
        FakeSink::class.java.getConstructor(Consumer::class.java),
        FakeApi::class.java.getMethod(
            "addSink",
            String::class.java,
            Int::class.javaPrimitiveType,
            FakeSink::class.java,
        ),
        FakeApi::class.java.getMethod(
            "removeSink",
            String::class.java,
            Int::class.javaPrimitiveType,
            FakeSink::class.java,
        ),
    )

    @Test
    fun readsFramesThroughRealReflection() {
        val api = FakeApi()
        val bindings = bindings()
        val track = CallRecordTrack("self", bindings)
        bindings.add.invoke(api, "self", CallRecordEngine.DEFAULT_STREAM, track.sink)
        val sink = assertNotNull(api.sink, "the engine took the recording sink")

        val frame = FakeFrame(48_000, 1, 480)
        repeat(7) { sink.consumer.accept(frame) }

        assertEquals(7L, track.frames, "each frame reaches the track through the zero-arg getters")
        assertTrue(track.ready(), "7 frames of 10 ms fill the prime")

        val mix = FloatArray(480)
        track.take(mix, 480)
        assertTrue(mix.any { it != 0f }, "the frame's samples reach the mix")
    }

    @Test
    fun readsFramesOfAnotherRateThroughTheSameGetters() {
        val api = FakeApi()
        val bindings = bindings()
        val track = CallRecordTrack("them", bindings)
        bindings.add.invoke(api, "them", CallRecordEngine.DEFAULT_STREAM, track.sink)
        val sink = assertNotNull(api.sink)

        // 44.1 kHz stereo, the count per channel for a 10 ms frame.
        val frame = FakeFrame(44_100, 2, 441)
        repeat(7) { sink.consumer.accept(frame) }

        assertEquals(7L, track.frames)
        assertTrue(track.ready(), "7 stereo frames resample to more than the prime")
    }
}
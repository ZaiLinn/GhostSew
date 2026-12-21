package io.github.nexalloy.morphe.youtube.video.skipsilence

import io.github.nexalloy.morphe.shared.misc.audio.AdaptiveSilenceThreshold
import kotlin.test.Test
import kotlin.test.assertEquals

class SkipSilenceThresholdTest {
    @Test fun preservesBaseThresholdAcrossFlushAndRecovery() {
        val state = AdaptiveSilenceThreshold<Any>()
        val processor = Any()
        var field: Short = 512
        var writes = 0

        state.recordBase(processor, field)

        // Flush lowers adaptive threshold to 64.
        state.apply(processor, { field }, { base -> minOf(base, 64) }, { field = it; writes++ })
        assertEquals(64.toShort(), field)
        assertEquals(1, writes)

        // Repeated buffer with the same adapted threshold skips redundant writes.
        state.apply(processor, { field }, { base -> minOf(base, 64) }, { field = it; writes++ })
        assertEquals(64.toShort(), field)
        assertEquals(1, writes)

        // Later loud audio recovers toward the original base threshold (512), not the latched 64.
        state.apply(processor, { field }, { base -> minOf(base, 400) }, { field = it; writes++ })
        assertEquals(400.toShort(), field)
        assertEquals(2, writes)

        state.apply(processor, { field }, { base -> minOf(base, 1024) }, { field = it; writes++ })
        assertEquals(512.toShort(), field)
        assertEquals(3, writes)
    }

    @Test fun tracksSeparateProcessorInstancesIndependently() {
        val state = AdaptiveSilenceThreshold<Any>()
        val first = Any()
        val second = Any()
        var firstField: Short = 512
        var secondField: Short = 256

        state.recordBase(first, firstField)
        state.recordBase(second, secondField)

        state.apply(first, { firstField }, { base -> minOf(base, 300) }, { firstField = it })
        state.apply(second, { secondField }, { base -> minOf(base, 300) }, { secondField = it })

        assertEquals(300.toShort(), firstField)
        assertEquals(256.toShort(), secondField)
    }
}

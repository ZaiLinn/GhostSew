package io.github.nexalloy.morphe.shared.misc.audio

import java.util.Collections
import java.util.WeakHashMap

/**
 * Tracks each SilenceSkippingAudioProcessor instance's original threshold so adaptive updates
 * applied per buffer/flush can recover after a flush resets the adaptive threshold to its minimum.
 */
internal class AdaptiveSilenceThreshold<K : Any> {
    private val baseThresholds = Collections.synchronizedMap(WeakHashMap<K, Short>())

    fun recordBase(key: K, value: Short) {
        baseThresholds[key] = value
    }

    fun apply(
        key: K,
        current: () -> Short,
        adapt: (Short) -> Short,
        write: (Short) -> Unit,
    ) {
        val currentValue = current()
        val base = baseThresholds[key] ?: currentValue.also { baseThresholds[key] = it }
        val adapted = adapt(base)
        if (adapted != currentValue) write(adapted)
    }
}

package io.github.nexalloy.revanced.twitch

import java.util.WeakHashMap

// Main thread only. Each mounted layer owns its retry, so overflow cannot keep
// recycled rows or their compressed images alive.
internal class EmoteDecodeSlot {
    var retry: (() -> Unit)? = null
    @Volatile var generation = 0
        private set

    fun cancel() {
        generation++
        retry = null
    }
}

internal class EmoteDecodeQueue {
    companion object {
        const val WORKERS = 2
        const val CAPACITY = 32
    }

    private class Request(val visible: () -> Boolean, val start: () -> Boolean)
    private val ready = ArrayDeque<Request>()
    private val deferred = WeakHashMap<EmoteDecodeSlot, Unit>()
    private var running = 0
    private var draining = false

    // start returns true only when a worker was dispatched. That worker must
    // call complete on the main thread, including on failure or stale results.
    fun submit(slot: EmoteDecodeSlot, visible: () -> Boolean, retry: () -> Unit, start: () -> Boolean) {
        if (ready.size == CAPACITY) ready.removeAll { !it.visible() }
        if (ready.size == CAPACITY) {
            slot.retry = retry
            deferred[slot] = Unit
            return
        }
        ready.addLast(Request(visible, start))
        drain()
    }

    fun complete() {
        running--
        drain()
    }

    private fun drain() {
        if (draining) return
        draining = true
        try {
            while (true) {
                if (running < WORKERS && ready.isNotEmpty()) {
                    val request = ready.removeFirst()
                    if (request.visible() && request.start()) running++
                } else if (ready.size < CAPACITY && deferred.isNotEmpty()) {
                    val slot = deferred.keys.firstOrNull() ?: break
                    deferred.remove(slot)
                    val retry = slot.retry
                    slot.retry = null
                    retry?.invoke()
                } else break
            }
        } finally {
            draining = false
        }
    }
}

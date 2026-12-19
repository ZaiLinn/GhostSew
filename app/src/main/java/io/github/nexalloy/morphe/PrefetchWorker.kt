package io.github.nexalloy.morphe

/** A single ordered batch. A late index must never start work after cache cleanup. */
internal class PrefetchWorker {
    @Volatile
    var stopped = false
        private set
    private var worker: Thread? = null

    @Synchronized
    fun start(batch: () -> Unit) {
        if (stopped || worker != null) return
        worker = Thread(batch, "NexAlloy-Prefetch").apply {
            isDaemon = true
            start()
        }
    }

    fun stopAndJoin() {
        val thread = synchronized(this) {
            stopped = true
            worker
        } ?: return
        thread.interrupt()
        // An in-flight native call can ignore interruption. Never close its bridge early.
        var interrupted = false
        while (thread.isAlive) {
            try {
                thread.join()
            } catch (_: InterruptedException) {
                interrupted = true
            }
        }
        if (interrupted) Thread.currentThread().interrupt()
    }
}

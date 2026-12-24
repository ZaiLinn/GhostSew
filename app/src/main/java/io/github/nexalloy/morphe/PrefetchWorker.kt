package io.github.nexalloy.morphe

/** A single ordered batch of worker threads. A late index must never start work after cache cleanup. */
internal class PrefetchWorker {
    @Volatile
    var stopped = false
        private set
    private val workers = mutableListOf<Thread>()

    @Synchronized
    fun start(concurrency: Int = 1, batch: () -> Unit) {
        require(concurrency >= 1) { "concurrency must be >= 1" }
        if (stopped || workers.isNotEmpty()) return
        for (i in 0 until concurrency) {
            val name = if (concurrency == 1) "NexAlloy-Prefetch" else "NexAlloy-Prefetch-$i"
            workers += Thread(batch, name).apply {
                isDaemon = true
                start()
            }
        }
    }

    fun stopAndJoin() {
        val active = synchronized(this) {
            stopped = true
            workers.toList()
        }
        if (active.isEmpty()) return
        active.forEach { it.interrupt() }
        // An in-flight native call can ignore interruption. Never close its bridge early.
        var interrupted = false
        for (thread in active) {
            while (thread.isAlive) {
                try {
                    thread.join()
                } catch (_: InterruptedException) {
                    interrupted = true
                }
            }
        }
        if (interrupted) Thread.currentThread().interrupt()
    }
}

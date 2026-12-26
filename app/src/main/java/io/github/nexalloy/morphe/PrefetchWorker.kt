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
            val name = if (concurrency == 1) "GhostSew-Prefetch" else "GhostSew-Prefetch-$i"
            workers += Thread(batch, name).apply {
                isDaemon = true
                start()
            }
        }
    }

    /** Stop admitting work immediately. Native calls may outlive the interrupt. */
    fun stop(): Boolean {
        val active = synchronized(this) {
            stopped = true
            workers.toList()
        }
        active.forEach { it.interrupt() }
        return active.none { it.isAlive }
    }

    fun stopAndJoin() {
        if (stop()) return
        val active = synchronized(this) { workers.toList() }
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

    /** Called after stop(). Keep the bridge alive through planning and every native query. */
    fun finishAsync(preparation: java.util.concurrent.CompletableFuture<Unit>?, finish: () -> Unit) {
        check(stopped)
        Thread({
            try {
                preparation?.join()
            } finally {
                stopAndJoin()
                finish()
            }
        }, "GhostSew-DexCleanup").apply {
            isDaemon = true
            start()
        }
    }
}

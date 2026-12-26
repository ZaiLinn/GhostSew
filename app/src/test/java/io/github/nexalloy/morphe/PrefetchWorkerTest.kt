package io.github.nexalloy.morphe

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PrefetchWorkerTest {
    @Test
    fun `cleanup prevents a late index from starting work`() {
        val worker = PrefetchWorker()
        val calls = AtomicInteger()
        worker.stopAndJoin()
        worker.start { calls.incrementAndGet() }
        worker.stopAndJoin()
        assertEquals(0, calls.get())
    }

    @Test
    fun `cleanup drains the only batch and preserves caller interruption`() {
        val worker = PrefetchWorker()
        val started = CountDownLatch(1)
        val calls = AtomicInteger()
        worker.start {
            started.countDown()
            try {
                CountDownLatch(1).await(5, TimeUnit.SECONDS)
            } catch (_: InterruptedException) {
                calls.incrementAndGet()
            }
        }
        assertTrue(started.await(5, TimeUnit.SECONDS))
        worker.start { calls.incrementAndGet() }
        Thread.currentThread().interrupt()
        try {
            worker.stopAndJoin()
            assertTrue(Thread.currentThread().isInterrupted)
            assertEquals(1, calls.get())
        } finally {
            Thread.interrupted()
        }
    }

    @Test
    fun `multi-worker batch runs concurrently and stopAndJoin drains every worker`() {
        val worker = PrefetchWorker()
        val allRunning = CountDownLatch(3)
        val interruptedCount = AtomicInteger()
        worker.start(concurrency = 3) {
            allRunning.countDown()
            try {
                CountDownLatch(1).await(5, TimeUnit.SECONDS)
            } catch (_: InterruptedException) {
                interruptedCount.incrementAndGet()
            }
        }
        assertTrue(allRunning.await(5, TimeUnit.SECONDS))
        worker.stopAndJoin()
        assertEquals(3, interruptedCount.get())
    }

    @Test
    fun `cleanup waits for both planning and a worker ignoring interruption off the caller`() {
        val worker = PrefetchWorker()
        val preparation = java.util.concurrent.CompletableFuture<Unit>()
        val release = CountDownLatch(1)
        val started = CountDownLatch(1)
        val finished = CountDownLatch(1)
        worker.start {
            started.countDown()
            release.awaitUninterruptibly()
        }
        try {
            assertTrue(started.await(5, TimeUnit.SECONDS))
            worker.stop()
            worker.finishAsync(preparation) { finished.countDown() }
            assertEquals(1L, finished.count)
            preparation.complete(Unit)
            kotlin.test.assertFalse(finished.await(100, TimeUnit.MILLISECONDS))
        } finally {
            release.countDown()
        }
        assertTrue(finished.await(5, TimeUnit.SECONDS))
    }

    @Test
    fun `cleanup keeps bridge open for late batch seeding even without workers`() {
        val worker = PrefetchWorker()
        val preparation = java.util.concurrent.CompletableFuture<Unit>()
        val finished = CountDownLatch(1)
        worker.stop()
        worker.finishAsync(preparation) { finished.countDown() }
        kotlin.test.assertFalse(finished.await(100, TimeUnit.MILLISECONDS))
        preparation.complete(Unit)
        assertTrue(finished.await(5, TimeUnit.SECONDS))
    }

    private fun CountDownLatch.awaitUninterruptibly() {
        while (true) {
            try {
                await(5, TimeUnit.SECONDS)
                return
            } catch (_: InterruptedException) {
                // Model a native query that returns only when released.
            }
        }
    }
}

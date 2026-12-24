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
}

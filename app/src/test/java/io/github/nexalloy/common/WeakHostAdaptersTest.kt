package io.github.nexalloy.common

import java.lang.ref.WeakReference
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotSame
import kotlin.test.assertNull
import kotlin.test.assertSame

class WeakHostAdaptersTest {
    @Test
    fun `concurrent callbacks share one adapter per live host`() {
        val created = AtomicInteger()
        val adapters = WeakHostAdapters { ref -> created.incrementAndGet(); ref }
        val host = Any()
        val start = CountDownLatch(1)
        val pool = Executors.newFixedThreadPool(4)
        try {
            val results = List(16) {
                pool.submit<WeakReference<Any>> { start.await(); adapters[host] }
            }
            start.countDown()
            val first = adapters[host]
            results.forEach { assertSame(first, it.get(5, TimeUnit.SECONDS)) }
            assertSame(host, first.get())
            assertEquals(1, created.get())
            assertNotSame(first, adapters[Any()])
        } finally {
            pool.shutdownNow()
        }
    }

    @Test
    fun `a retained callback can observe host release without a GC timing dependency`() {
        lateinit var ref: WeakReference<Any>
        val adapters = WeakHostAdapters { owner ->
            ref = owner
            owner::get
        }
        val host = Any()
        val callback = adapters[host]
        assertSame(host, callback())
        ref.clear()
        assertNull(callback())
    }
}

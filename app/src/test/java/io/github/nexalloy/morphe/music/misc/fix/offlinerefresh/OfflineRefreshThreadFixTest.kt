package io.github.nexalloy.morphe.music.misc.fix.offlinerefresh

import org.junit.jupiter.api.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutorService
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

class OfflineRefreshThreadFixTest {
    interface Provider {
        fun get(): Any
        fun description(): String
    }

    @Test
    fun `only one resolved offline handler is rerouted and unrelated jobs retain native execution`() {
        val offline = Any()
        val other = Any()
        val handlers = mapOf("offline" to offline, "other" to other)
        fun route(vararg tags: String) = isOnlyOfflineRefreshTask(
            tags.asIterable(), "Worker", handlers::get, { it === offline },
        )
        assertTrue(route("Worker", "offline"))
        assertFalse(route("Worker"))
        assertFalse(route("Worker", "other"))
        assertFalse(route("Worker", "offline", "other"))
        assertFalse(route("unknown"))
    }

    @Test
    fun `provider replacement is lazy delegates unrelated methods and preserves task cancellation`() {
        val originalValue = Any()
        val original = object : Provider {
            override fun get() = originalValue
            override fun description() = "native-provider"
        }
        val marked = ThreadLocal<Boolean>()
        val callerName = Thread.currentThread().name
        var created = 0
        val pool by lazy {
            created++
            createOfflineRefreshExecutor(markBlockable = { marked.set(true) })
        }
        val replacement = offlineExecutorProvider(original, Provider::class.java, "get") { pool } as Provider
        assertEquals(0, created)
        assertEquals("native-provider", replacement.description())
        assertSame(originalValue, original.get())
        val executor = replacement.get() as ExecutorService
        assertEquals(1, created)
        assertSame(executor, replacement.get())
        try {
            val result = executor.submit<Boolean> {
                marked.get() == true && Thread.currentThread().isDaemon &&
                        Thread.currentThread().name.startsWith("GhostSew-OfflineRefresh-") &&
                        Thread.currentThread().name != callerName
            }.get(5, TimeUnit.SECONDS)
            assertTrue(result)
            assertFalse(marked.get() == true, "The caller's thread policy must stay untouched")
            val started = CountDownLatch(1)
            val interrupted = CountDownLatch(1)
            val pending = executor.submit {
                started.countDown()
                try {
                    CountDownLatch(1).await()
                } catch (_: InterruptedException) {
                    interrupted.countDown()
                }
            }
            assertTrue(started.await(5, TimeUnit.SECONDS))
            assertTrue(pending.cancel(true))
            assertTrue(pending.isCancelled)
            assertTrue(interrupted.await(5, TimeUnit.SECONDS))
        } finally {
            executor.shutdownNow()
        }
    }

    @Test
    fun `policy marker failure does not leave submitted jobs permanently pending`() {
        val failed = CountDownLatch(1)
        val pool = createOfflineRefreshExecutor(
            markBlockable = { error("marker failed") },
            onPolicyFailure = { failed.countDown() },
        )
        try {
            assertEquals(42, pool.submit<Int> { 42 }.get(5, TimeUnit.SECONDS))
            assertTrue(failed.await(5, TimeUnit.SECONDS))
        } finally {
            pool.shutdownNow()
        }
    }
}

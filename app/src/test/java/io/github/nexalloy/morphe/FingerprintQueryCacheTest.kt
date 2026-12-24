package io.github.nexalloy.morphe

import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.luckypray.dexkit.DexKitBridge
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class FingerprintQueryCacheTest {
    companion object {
        private lateinit var bridge: DexKitBridge

        @BeforeAll @JvmStatic
        fun openBridge() {
            val apk = File("binaries").listFiles()?.filter { it.extension == "apk" }?.sortedBy { it.name }?.firstOrNull()
            assumeTrue(apk != null, "Put a host APK in app/binaries to test the native bridge")
            System.loadLibrary("dexkit")
            bridge = DexKitBridge.create(apk!!.absolutePath)
        }

        @AfterAll @JvmStatic
        fun closeBridge() { if (::bridge.isInitialized) bridge.close() }
    }

    @Test
    fun `concurrent callers share a query and metrics include waiting and cache hits`() {
        val cache = FingerprintQueryCache()
        val fingerprint = Fingerprint(name = "test")
        val querying = CountDownLatch(1)
        val release = CountDownLatch(1)
        val secondReady = CountDownLatch(1)
        val calls = AtomicInteger()
        val workers = Executors.newFixedThreadPool(2)
        try {
            val first = workers.submit {
                cache.getOrQuery(bridge, fingerprint) {
                    calls.incrementAndGet()
                    querying.countDown()
                    check(release.await(5, TimeUnit.SECONDS))
                    emptyList()
                }
            }
            assertTrue(querying.await(5, TimeUnit.SECONDS))
            val second = workers.submit {
                secondReady.countDown()
                cache.getOrQuery(bridge, fingerprint) { error("The first caller must populate the result") }
            }
            assertTrue(secondReady.await(5, TimeUnit.SECONDS))
            assertFalse(second.isDone)
            release.countDown()
            first.get(5, TimeUnit.SECONDS)
            second.get(5, TimeUnit.SECONDS)
            val stats = cache.stats(bridge)
            assertEquals(1, calls.get())
            assertEquals(1, stats.misses)
            assertEquals(1, stats.hits)
            assertTrue(stats.waitNs > 0)
            assertTrue(stats.queryNs > 0)
        } finally {
            release.countDown()
            workers.shutdownNow()
        }
    }

    @Test
    fun `parent fingerprint queries remain reentrant and eviction is observable`() {
        val cache = FingerprintQueryCache(capacity = 1)
        val parent = Fingerprint(name = "parent")
        val child = Fingerprint(name = "child")
        cache.getOrQuery(bridge, child) {
            cache.getOrQuery(bridge, parent) { emptyList() }
        }
        assertEquals(2, cache.stats(bridge).misses)
        assertEquals(1, cache.stats(bridge).evictions)
        cache.getOrQuery(bridge, child) { error("Child must remain cached") }
        assertEquals(1, cache.stats(bridge).hits)
    }

    @Test
    fun `failed queries are timed but retried rather than retained`() {
        val cache = FingerprintQueryCache()
        val fingerprint = Fingerprint(name = "retry")
        assertFailsWith<IllegalStateException> {
            cache.getOrQuery(bridge, fingerprint) { error("first attempt") }
        }
        cache.getOrQuery(bridge, fingerprint) { emptyList() }
        assertEquals(2, cache.stats(bridge).misses)
        assertEquals(0, cache.stats(bridge).hits)
    }

    @Test
    fun `a YouTube sized query pass retains early parents beyond the old 512 entry limit`() {
        val cache = FingerprintQueryCache()
        val fingerprints = (0 until 650).map { Fingerprint(name = "method$it") }
        fingerprints.forEach { fingerprint -> cache.getOrQuery(bridge, fingerprint) { emptyList() } }
        cache.getOrQuery(bridge, fingerprints.first()) { error("Early parent was needlessly evicted") }
        assertEquals(0, cache.stats(bridge).evictions)
        assertEquals(1, cache.stats(bridge).hits)
    }

    @Test
    fun `distinct fingerprints execute concurrently on the same bridge`() {
        val cache = FingerprintQueryCache()
        val firstFp = Fingerprint(name = "parallelFirst")
        val secondFp = Fingerprint(name = "parallelSecond")
        val bothInside = CountDownLatch(2)
        val workers = Executors.newFixedThreadPool(2)
        try {
            val first = workers.submit {
                cache.getOrQuery(bridge, firstFp) {
                    bothInside.countDown()
                    assertTrue(bothInside.await(5, TimeUnit.SECONDS), "Distinct fingerprints must not serialize")
                    emptyList()
                }
            }
            val second = workers.submit {
                cache.getOrQuery(bridge, secondFp) {
                    bothInside.countDown()
                    assertTrue(bothInside.await(5, TimeUnit.SECONDS), "Distinct fingerprints must not serialize")
                    emptyList()
                }
            }
            first.get(5, TimeUnit.SECONDS)
            second.get(5, TimeUnit.SECONDS)
            assertEquals(2, cache.stats(bridge).misses)
        } finally {
            workers.shutdownNow()
        }
    }

    @Test
    fun `thread demand observer captures nested fingerprint queries and anonymous fingerprints stay unregistered`() {
        val cache = FingerprintQueryCache()
        val parent = Fingerprint(name = "observedParent")
        val child = Fingerprint(name = "observedChild")
        val anonymous = object : Fingerprint(name = "anonymousChild") {}
        val observed = mutableListOf<Fingerprint>()
        cache.setThreadDemandObserver { fp ->
            assertFalse(FingerprintRegistry.isRegistered(fp))
            observed += fp
        }
        try {
            cache.getOrQuery(bridge, child) {
                cache.getOrQuery(bridge, parent) {
                    cache.getOrQuery(bridge, anonymous) { emptyList() }
                }
            }
        } finally {
            cache.setThreadDemandObserver(null)
        }
        assertEquals(listOf(child, parent, anonymous), observed)
    }

    @Test
    fun `batch candidates are stored per bridge and retrieved by fingerprint identity`() {
        val cache = FingerprintQueryCache()
        val fp = Fingerprint(name = "batched", strings = listOf("hello"))
        assertEquals(null, cache.getBatchCandidates(bridge, fp))
        cache.putBatchCandidates(bridge, mapOf(fp to emptyList()))
        assertEquals(emptyList(), cache.getBatchCandidates(bridge, fp))
    }
}

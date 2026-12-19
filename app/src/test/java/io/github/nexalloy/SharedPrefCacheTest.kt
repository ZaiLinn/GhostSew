package io.github.nexalloy

import android.content.SharedPreferences
import io.github.nexalloy.morphe.FingerprintPrefetchPlan
import io.github.nexalloy.morphe.IncrementalQueryCache
import org.junit.jupiter.api.Test
import java.lang.reflect.Proxy
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SharedPrefCacheTest {
    @Test
    fun `invalidation preserves only current learned plans in original order`() {
        val storage = Storage()
        val key = FingerprintPrefetchPlan.PREFIX + "patch"
        storage.disk.putAll(mapOf("id" to "old", "dkcb::m:s:user:one" to "stale",
            "prefetch-plan:v0:patch" to "obsolete", key to "First|Second"))
        val cache = SharedPrefCache(storage.preferences)
        cache.retainPrefetchPlans()
        cache.saveCache()
        assertEquals(mapOf(key to "First|Second"), storage.disk.toMap())
        assertEquals(listOf("First", "Second"), cache.getStringList(key, null))
        cache.retainPrefetchPlans()
        cache.saveCache()
        assertEquals(1, storage.commits.get())
    }

    @Test
    fun `removing a missing key leaves the cache clean`() {
        val storage = Storage()
        val cache = SharedPrefCache(storage.preferences)
        cache.remove("missing")
        cache.saveCache()
        assertEquals(0, storage.commits.get())
    }

    @Test
    fun `only stale and removed results are dropped before DexKit can reuse them`() {
        val storage = Storage()
        val a = "a".repeat(32)
        val b = "b".repeat(32)
        val unchanged = "dkcb::m:s:user:fingerprint%3AParent"
        val changed = "dkcb::m:l:user:finder%3AFinderKt#methods"
        val removed = "dkcb::c:s:user:fingerprint%3ADeleted"
        val metadata = "aux:finder:FinderKt#methods"
        val parameter = "dkcb::f:s:user:parameterized%3AChild#A%3AB"
        val plan = FingerprintPrefetchPlan.PREFIX + "example"
        val first = SharedPrefCache(storage.preferences)
        val cold = IncrementalQueryCache(first) {
            mapOf("Parent" to a, "FinderKt#methods" to a, "Deleted" to a, "Child" to a)
        }
        assertTrue(cold.prepare(false, "r1", "host-engine"))
        for (key in listOf(unchanged, changed, removed, metadata, parameter, plan, "unknown")) {
            first.putString(key, "old")
        }
        cold.finish(true)

        val second = SharedPrefCache(storage.preferences)
        val upgrade = IncrementalQueryCache(second) {
            mapOf("Parent" to a, "FinderKt#methods" to b, "Child" to a, "New" to a)
        }
        assertFalse(upgrade.prepare(false, "r2", "host-engine"))
        for (key in listOf(unchanged, parameter, plan)) assertEquals("old", second.getString(key, null))
        for (key in listOf(changed, removed, metadata, "unknown")) assertNull(second.getString(key, null))
        assertEquals(2, upgrade.invalidated)
        second.putStringList(changed, listOf("new", "result"))
        upgrade.finish(true)

        val third = SharedPrefCache(storage.preferences)
        val restart = IncrementalQueryCache(third) { error("warm startup must not open the module APK") }
        assertFalse(restart.prepare(false, "r2", "host-engine"))
        restart.finish(false)
        assertEquals(listOf("new", "result"), third.getStringList(changed, null))
        assertEquals(2, storage.commits.get())
    }

    @Test
    fun `callback changes keep all results but host engine debug or unreadable asset forces cold lookup`() {
        val key = "dkcb::m:s:user:fingerprint%3AExample"
        for (scenario in listOf("callback", "engine", "debug", "asset", "snapshot", "legacy")) {
            val storage = Storage()
            val first = SharedPrefCache(storage.preferences)
            val index = mapOf("Example" to "1".repeat(32))
            val cold = IncrementalQueryCache(first) { index }
            cold.prepare(false, "original", "host-engine")
            first.putString(key, "descriptor")
            cold.finish(true)
            if (scenario == "snapshot") storage.disk["query-stamps"] = "broken"
            if (scenario == "legacy") storage.disk.remove("query-engine")
            val next = SharedPrefCache(storage.preferences)
            val upgrade = IncrementalQueryCache(next) {
                if (scenario == "asset") throw java.io.IOException()
                index
            }
            val changed = upgrade.prepare(scenario == "debug", "new",
                if (scenario == "engine") "other-host-engine" else "host-engine")
            assertEquals(scenario != "callback", changed, scenario)
            assertEquals(if (changed) null else "descriptor", next.getString(key, null), scenario)
        }
    }

    private class Storage {
        val disk = ConcurrentHashMap<String, String>()
        val commits = AtomicInteger()
        var onCommit: () -> Boolean = { true }

        @Suppress("UNCHECKED_CAST")
        private inline fun <reified T> proxy(crossinline call: (String, Array<out Any?>?) -> Any?): T =
            Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, method, args ->
                call(method.name, args)
            } as T

        val preferences: SharedPreferences = proxy { method, _ ->
            when (method) {
                "getAll" -> disk.toMap()
                "edit" -> {
                    val pending = mutableMapOf<String, String>()
                    lateinit var editor: SharedPreferences.Editor
                    editor = proxy { operation, args ->
                        when (operation) {
                            "clear" -> editor.also { pending.clear() }
                            "putString" -> editor.also { pending[args!![0] as String] = args[1] as String }
                            "commit" -> {
                                commits.incrementAndGet()
                                onCommit().also { success ->
                                    if (success) {
                                        disk.clear()
                                        disk.putAll(pending)
                                    }
                                }
                            }
                            else -> error("Unexpected editor call: $operation")
                        }
                    }
                    editor
                }
                else -> error("Unexpected preferences call: $method")
            }
        }
    }

    @Test
    fun `write during commit remains dirty and is saved by the next commit`() {
        val storage = Storage()
        val cache = SharedPrefCache(storage.preferences)
        val committing = CountDownLatch(1)
        val releaseCommit = CountDownLatch(1)
        val executor = Executors.newSingleThreadExecutor()
        storage.onCommit = {
            committing.countDown()
            check(releaseCommit.await(5, TimeUnit.SECONDS))
            true
        }
        try {
            cache.putString("first", "one")
            val save = executor.submit { cache.saveCache() }
            assertTrue(committing.await(5, TimeUnit.SECONDS))
            cache.putString("second", "two")
            releaseCommit.countDown()
            save.get(5, TimeUnit.SECONDS)
            assertEquals(mapOf("first" to "one"), storage.disk)

            cache.saveCache()
            assertEquals(mapOf("first" to "one", "second" to "two"), storage.disk)
            cache.saveCache()
            assertEquals(2, storage.commits.get(), "Unchanged warm cache must not be rewritten")
        } finally {
            releaseCommit.countDown()
            executor.shutdownNow()
        }
    }

    @Test
    fun `failed commit is retried and removals survive reload`() {
        val storage = Storage()
        storage.disk["obsolete"] = "value"
        val cache = SharedPrefCache(storage.preferences)
        cache.remove("obsolete")
        cache.putString("new", "value")
        storage.onCommit = { false }
        cache.saveCache()
        assertEquals(mapOf("obsolete" to "value"), storage.disk)
        storage.onCommit = { true }
        cache.saveCache()
        val reloaded = SharedPrefCache(storage.preferences)
        assertNull(reloaded.getString("obsolete", null))
        assertEquals("value", reloaded.getString("new", null))
        assertEquals(2, storage.commits.get())
    }

    @Test
    fun `cached empty result is distinct from a cache miss`() {
        val storage = Storage()
        val cache = SharedPrefCache(storage.preferences)
        assertNull(cache.getStringList("empty", null))
        cache.putStringList("empty", emptyList())
        cache.saveCache()
        assertEquals(emptyList(), SharedPrefCache(storage.preferences).getStringList("empty", null))
    }

    @Test
    fun `unchanged learned plans do not rewrite a warm cache`() {
        val storage = Storage()
        val cache = SharedPrefCache(storage.preferences)
        val names = listOf("app.FirstFingerprint", "app.SecondFingerprint")
        cache.putStringList("plan", names)
        cache.saveCache()
        cache.putStringList("plan", names)
        cache.saveCache()
        assertEquals(1, storage.commits.get())
    }
}

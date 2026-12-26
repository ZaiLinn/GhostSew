package io.github.nexalloy

import io.github.nexalloy.morphe.FingerprintQueryCache
import org.json.JSONObject
import org.json.JSONArray
import java.util.concurrent.CancellationException
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

internal class StartupMetrics {
    var cacheLoadMs = 0L
    @Volatile var indexMs = 0L
    @Volatile var prefetchInitMs = 0L
    var patchCpuMs = 0L
    var warmTargetsUsed = 0
    var patchesMs = 0L
    var prewarmWaitMs = 0L
    var drainMs = 0L
    // Absent when no cleanup was scheduled. An unfinished save has no duration yet.
    var cacheSave: CompletableFuture<Long?>? = null
    val saveMs: Long?
        get() {
            val pending = cacheSave ?: return 0L
            return try {
                pending.getNow(null)
            } catch (_: CompletionException) {
                null
            } catch (_: CancellationException) {
                null
            }
        }
    var retained = 0
    var invalidated = 0
    var cacheHits = 0L
    var cacheMisses = 0L
    val missKeys = linkedSetOf<String>()
    @Volatile var planned = 0
    val started = AtomicInteger()
    val completed = ConcurrentHashMap.newKeySet<String>()
    val used = ConcurrentHashMap.newKeySet<String>()

    fun json(packageName: String, cold: Boolean, totalMs: Long, nativeLoaded: Boolean,
             query: FingerprintQueryCache.Stats?): String = JSONObject().apply {
        put("schema", 1)
        put("package", packageName)
        put("mode", if (cold) "cold" else "warm")
        put("total_ms", totalMs)
        put("cache_load_ms", cacheLoadMs)
        put("index_ms", indexMs)
        put("prefetch_init_ms", prefetchInitMs)
        put("patches_ms", patchesMs)
        put("patch_cpu_ms", patchCpuMs)
        put("warm_targets_used", warmTargetsUsed)
        put("prewarm_wait_ms", prewarmWaitMs)
        put("drain_ms", drainMs)
        put("save_ms", saveMs ?: JSONObject.NULL)
        put("cache_retained", retained)
        put("cache_invalidated", invalidated)
        put("cache_hits", cacheHits)
        put("cache_misses", cacheMisses)
        put("cache_miss_keys", JSONArray(missKeys.toList()))
        put("native_loaded", nativeLoaded)
        put("prefetch_planned", planned)
        put("prefetch_started", started.get())
        put("prefetch_completed", completed.size)
        put("prefetch_used", used.size)
        query?.let {
            put("query_cache_hits", it.hits)
            put("query_cache_misses", it.misses)
            put("query_lock_wait_ms", it.waitNs / 1_000_000.0)
            // Inclusive query times: nested parent-fingerprint work is counted in both calls.
            put("query_work_inclusive_ms", it.queryNs / 1_000_000.0)
            put("query_cache_evictions", it.evictions)
        }
    }.toString()
}

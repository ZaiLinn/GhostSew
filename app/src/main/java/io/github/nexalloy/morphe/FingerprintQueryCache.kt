package io.github.nexalloy.morphe

import org.luckypray.dexkit.DexKitBridge
import org.luckypray.dexkit.result.MethodData
import java.util.Collections
import java.util.IdentityHashMap
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ExecutionException

/**
 * Query results belong to a bridge, even when another bridge opens the same APK.
 * Fingerprint conditions must remain stable while that bridge is open.
 *
 * Different fingerprints execute concurrently on the same bridge while concurrent
 * callers for the same fingerprint coalesce onto a single in-flight future.
 */
internal class FingerprintQueryCache(private val capacity: Int = 1024) {
    init {
        require(capacity >= 0)
    }

    private class Key(val fingerprint: Fingerprint) {
        override fun equals(other: Any?) = other is Key && fingerprint === other.fingerprint
        override fun hashCode() = System.identityHashCode(fingerprint)
    }

    private class InFlight(val ownerThread: Thread) {
        val future = CompletableFuture<List<MethodData>>()
    }

    private class MatchKey(val fingerprint: Fingerprint, val methodDescriptor: String) {
        override fun equals(other: Any?) =
            other is MatchKey && fingerprint === other.fingerprint && methodDescriptor == other.methodDescriptor
        override fun hashCode() = 31 * System.identityHashCode(fingerprint) + methodDescriptor.hashCode()
    }

    private class Queries(private val capacity: Int) :
        LinkedHashMap<Key, List<MethodData>>(16, 0.75f, true) {
        val inFlight = HashMap<Key, InFlight>()
        val batchCandidates = HashMap<Key, List<MethodData>>()
        val matches = HashMap<MatchKey, Any>()
        var hits = 0L
        var misses = 0L
        var waitNs = 0L
        var queryNs = 0L
        var evictions = 0L
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Key, List<MethodData>>) =
            (size > capacity).also { if (it) evictions++ }
    }

    data class Stats(val hits: Long, val misses: Long, val waitNs: Long, val queryNs: Long, val evictions: Long)

    private val bridges = IdentityHashMap<DexKitBridge, Queries>()
    private val demandObserver = ThreadLocal<((Fingerprint) -> Unit)?>()

    fun setThreadDemandObserver(observer: ((Fingerprint) -> Unit)?) {
        if (observer == null) demandObserver.remove() else demandObserver.set(observer)
    }

    fun getOrQuery(
        bridge: DexKitBridge,
        fingerprint: Fingerprint,
        query: () -> List<MethodData>,
    ): List<MethodData> {
        demandObserver.get()?.invoke(fingerprint)
        if (capacity == 0) return query()

        val queries = synchronized(bridges) {
            // Also discard bridges released by DexKitCacheBridge's idle timeout.
            bridges.keys.removeAll { !it.isValid }
            check(bridge.isValid) { "DexKitBridge is closed" }
            bridges.getOrPut(bridge) { Queries(capacity) }
        }

        val key = Key(fingerprint)
        var existingFlight: InFlight? = null
        var myFlight: InFlight? = null

        val lockWaitStart = System.nanoTime()
        synchronized(queries) {
            queries.waitNs += System.nanoTime() - lockWaitStart
            check(bridge.isValid) { "DexKitBridge is closed" }
            queries[key]?.let { cached ->
                queries.hits++
                return cached
            }
            val pending = queries.inFlight[key]
            if (pending != null) {
                check(pending.ownerThread !== Thread.currentThread()) {
                    "Cyclic fingerprint query detected: ${fingerprint.javaClass.name}"
                }
                existingFlight = pending
            } else {
                queries.misses++
                myFlight = InFlight(Thread.currentThread()).also { queries.inFlight[key] = it }
            }
        }

        val flightToAwait = existingFlight
        if (flightToAwait != null) {
            val waiting = System.nanoTime()
            return try {
                val result = try {
                    flightToAwait.future.get()
                } catch (e: ExecutionException) {
                    throw e.cause ?: e
                }
                synchronized(queries) {
                    queries.waitNs += System.nanoTime() - waiting
                    queries.hits++
                }
                result
            } catch (t: Throwable) {
                synchronized(queries) {
                    queries.waitNs += System.nanoTime() - waiting
                }
                throw t
            }
        }

        val ownedFlight = checkNotNull(myFlight)
        val started = System.nanoTime()
        try {
            val result = Collections.unmodifiableList(ArrayList(query()))
            val elapsed = System.nanoTime() - started
            synchronized(queries) {
                queries.queryNs += elapsed
                queries[key] = result
                queries.inFlight.remove(key, ownedFlight)
            }
            ownedFlight.future.complete(result)
            return result
        } catch (t: Throwable) {
            val elapsed = System.nanoTime() - started
            synchronized(queries) {
                queries.queryNs += elapsed
                queries.inFlight.remove(key, ownedFlight)
            }
            ownedFlight.future.completeExceptionally(t)
            throw t
        }
    }

    fun putBatchCandidates(bridge: DexKitBridge, candidates: Map<Fingerprint, List<MethodData>>) {
        if (candidates.isEmpty()) return
        val queries = synchronized(bridges) {
            bridges.keys.removeAll { !it.isValid }
            if (!bridge.isValid) return
            bridges.getOrPut(bridge) { Queries(capacity) }
        }
        synchronized(queries) {
            for ((fp, methods) in candidates) {
                queries.batchCandidates[Key(fp)] = methods
            }
        }
    }

    fun getOrMatch(
        bridge: DexKitBridge,
        fingerprint: Fingerprint,
        methodDescriptor: String,
        compute: () -> Match?,
    ): Match? {
        if (capacity == 0) return compute()
        val queries = synchronized(bridges) {
            bridges.keys.removeAll { !it.isValid }
            if (!bridge.isValid) return compute()
            bridges.getOrPut(bridge) { Queries(capacity) }
        }
        val key = MatchKey(fingerprint, methodDescriptor)
        synchronized(queries) {
            val cached = queries.matches[key]
            if (cached != null) return if (cached === NULL_MATCH) null else cached as Match
        }
        val computed = compute()
        synchronized(queries) {
            if (queries.matches.size < capacity * 4) {
                queries.matches[key] = computed ?: NULL_MATCH
            }
        }
        return computed
    }

    fun getBatchCandidates(bridge: DexKitBridge, fingerprint: Fingerprint): List<MethodData>? {
        val queries = synchronized(bridges) { bridges[bridge] } ?: return null
        return synchronized(queries) {
            queries.batchCandidates[Key(fingerprint)]
        }
    }

    fun stats(bridge: DexKitBridge): Stats {
        val queries = synchronized(bridges) { bridges[bridge] } ?: return Stats(0, 0, 0, 0, 0)
        return synchronized(queries) {
            Stats(queries.hits, queries.misses, queries.waitNs, queries.queryNs, queries.evictions)
        }
    }

    fun clearClosedBridges() {
        synchronized(bridges) {
            bridges.keys.removeAll { !it.isValid }
        }
    }

    companion object {
        private val NULL_MATCH = Any()
        val shared = FingerprintQueryCache()
    }
}

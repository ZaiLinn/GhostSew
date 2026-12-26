@file:OptIn(DexKitExperimentalApi::class)

package io.github.nexalloy

import android.app.Application
import android.content.Context.MODE_PRIVATE
import android.content.SharedPreferences
import io.github.nexalloy.morphe.FingerprintPrefetchPlan
import org.luckypray.dexkit.DexKitCacheBridge
import org.luckypray.dexkit.annotations.DexKitExperimentalApi
import java.util.concurrent.ConcurrentHashMap

@Suppress("UNCHECKED_CAST")
class SharedPrefCache internal constructor(val pref: SharedPreferences) : DexKitCacheBridge.Cache {
    constructor(app: Application, name: String = "xpmorphe") : this(app.getSharedPreferences(name, MODE_PRIVATE)!!)

    // Pool threads resolve fingerprints in parallel with the main-thread patch pass,
    // so the cache must be safe for concurrent reads and writes.
    private val map = ConcurrentHashMap<String, String>().apply {
        for ((k, v) in pref.all) {
            if (k != null && v is String) {
                put(k, v)
            }
        }
    }
    private val mutationLock = Any()
    private val saveLock = Any()
    private var mutationVersion = 0L
    private var savedVersion = 0L

    // Invalidate descriptors without decoding and re-encoding every learned plan.
    internal fun retainPrefetchPlans() {
        synchronized(mutationLock) {
            if (map.keys.removeAll { !it.startsWith(FingerprintPrefetchPlan.PREFIX) }) mutationVersion++
        }
    }

    override fun clearAll() {
        synchronized(mutationLock) {
            map.clear()
            mutationVersion++
        }
    }

    override fun getString(key: String, default: String?): String? = map.getOrDefault(key, default)

    override fun getAllKeys(): Collection<String> = map.keys

    override fun getStringList(
        key: String, default: List<String>?
    ): List<String>? =
        map[key]?.let { if (it.isEmpty()) emptyList() else it.split('|') } ?: default

    override fun putString(key: String, value: String) {
        synchronized(mutationLock) {
            if (map[key] == value) return
            map[key] = value
            mutationVersion++
        }
    }

    override fun putStringList(key: String, value: List<String>) {
        putString(key, value.joinToString("|"))
    }

    override fun remove(key: String) {
        synchronized(mutationLock) {
            if (map.remove(key) != null) mutationVersion++
        }
    }

    fun saveCache() {
        // Warm starts resolve every fingerprint from the cache and write nothing;
        // skip the full synchronous rewrite instead of re-committing an unchanged map.
        synchronized(saveLock) {
            val (snapshot, version) = synchronized(mutationLock) {
                if (mutationVersion == savedVersion) return
                map.toMap() to mutationVersion
            }
            val edit = pref.edit()
            edit.clear()
            snapshot.forEach { (k, v) ->
                edit.putString(k, v)
            }
            if (edit.commit()) {
                synchronized(mutationLock) { savedVersion = version }
            }
        }
    }

    internal fun hasPendingChanges() = synchronized(mutationLock) { mutationVersion != savedVersion }
}

package io.github.nexalloy.morphe

import io.github.nexalloy.SharedPrefCache
import java.util.zip.ZipFile

private const val ENGINE = "query-engine"
private const val SNAPSHOT = "query-stamps"
private const val ASSET = "assets/nexalloy-query-stamps.txt"

// Mirror the user-key namespace of DexKitCacheBridge. Arguments stay part of the
// storage key, but all instances of a parameterized query share its code stamp.
internal fun queryOwner(key: String): String? {
    if (key.startsWith("aux:finder:")) return key.removePrefix("aux:finder:")
    if (!key.startsWith("dkcb::")) return null
    val raw = key.substringAfter(":user:", "")
    return when {
        raw.startsWith("fingerprint%3A") -> raw.removePrefix("fingerprint%3A")
        raw.startsWith("finder%3A") -> raw.removePrefix("finder%3A")
        raw.startsWith("parameterized%3A") -> raw.removePrefix("parameterized%3A").substringBefore('#')
        else -> null
    }
}

internal fun readQueryStamps(apk: String): Map<String, String> =
    ZipFile(apk).use { zip ->
        val entry = requireNotNull(zip.getEntry(ASSET))
        zip.getInputStream(entry).bufferedReader().useLines { parseStamps(it) }
    }

private fun parseStamps(lines: Sequence<String>): Map<String, String> = buildMap {
    for (line in lines) {
        val name = line.substringBefore('\t')
        val stamp = line.substringAfter('\t', "")
        require(name.isNotBlank() && stamp.length == 32 && stamp.all { it in "0123456789abcdef" })
        require(put(name, stamp) == null)
    }
}

/** Only reads the APK on a revision change or when new descriptors need stamping. */
internal class IncrementalQueryCache(
    private val cache: SharedPrefCache,
    private val read: () -> Map<String, String>,
) {
    private var stamps: Map<String, String>? = null
    private var refresh = false
    var retained = 0
        private set
    var invalidated = 0
        private set

    private fun current(): Map<String, String> = stamps ?: try {
        read()
    } catch (_: Exception) {
        // A missing or damaged asset must never authorize cross-build reuse.
        emptyMap()
    }.also { stamps = it }

    /** True requests full cold indexing. Partial changes resolve lazily on demand. */
    fun prepare(debug: Boolean, revision: String, engine: String?): Boolean {
        val previous = cache.getString("id", null)
        if (canReuseFingerprintCache(debug, previous, revision)) return false

        if (debug) {
            cache.clearAll()
        } else if (previous != null && engine != null && cache.getString(ENGINE, null) == engine) {
            val old = try {
                parseStamps(cache.getString(SNAPSHOT, null).orEmpty().lineSequence())
            } catch (_: IllegalArgumentException) {
                emptyMap()
            }
            val next = current()
            for (key in cache.getAllKeys().toList()) {
                if (key.startsWith(FingerprintPrefetchPlan.PREFIX)) continue
                val owner = queryOwner(key)
                val stamp = owner?.let(next::get)
                if (stamp != null && old[owner] == stamp) {
                    if (key.startsWith("dkcb::")) retained++
                } else {
                    if (key.startsWith("dkcb::")) invalidated++
                    cache.remove(key)
                }
            }
        } else {
            cache.retainPrefetchPlans()
        }
        cache.putString("id", revision)
        if (!debug && engine != null) {
            cache.putString(ENGINE, engine)
            refresh = true
        }
        return retained == 0
    }

    /** Save only queries used by this host, in the same preferences commit as the results. */
    fun finish(resolved: Boolean) {
        if ((refresh || resolved) && cache.getString(ENGINE, null) != null) {
            val index = current()
            val snapshot = cache.getAllKeys().mapNotNull(::queryOwner).toSortedSet()
                .mapNotNull { name -> index[name]?.let { "$name\t$it" } }
            cache.putString(SNAPSHOT, snapshot.joinToString("\n"))
        }
        stamps = null
        cache.saveCache()
    }
}

package io.github.nexalloy.morphe

/** Contains query identities only, never descriptors from a previous host/module APK. */
internal object FingerprintPrefetchPlan {
    const val PREFIX = "prefetch-plan:v1:"
    const val FINDER_PREFIX = "finder:"
    const val MAX_QUERIES = 1536
    const val BUDGET_MS = 15_000L

    /** Extracts the JVM owner class name from either a Fingerprint class entry or a direct-finder entry. */
    fun ownerClassName(entry: String): String =
        if (entry.startsWith(FINDER_PREFIX)) {
            entry.substringAfterLast(':').substringBefore('#')
        } else {
            entry
        }

    fun formatDirectFinder(type: Char, result: Char, finderKey: String): String =
        "$FINDER_PREFIX$type:$result:${finderKey.removePrefix(FINDER_PREFIX)}"

    // A warm hit skips the finder body, so it cannot disprove cold-only dependencies.
    // Plans use SharedPrefCache's pipe-separated list format. Compare the common
    // unchanged case before allocating a list and a deduplication set per patch.
    // Null means there is nothing new to persist.
    fun merge(previous: String?, observed: Set<String>): String? {
        if (observed.isEmpty()) return null
        val encoded = observed.joinToString("|")
        if (previous.isNullOrEmpty()) return encoded
        if (encoded == previous) return null
        val names = previous.splitToSequence('|').toMutableSet()
        return if (names.addAll(observed)) names.joinToString("|") else null
    }

    fun select(
        packageName: String,
        enabledPatches: List<String>,
        readPlan: (String) -> String?,
    ): List<String> {
        val scope = FingerprintPrefetchScope.forPackage(packageName) ?: return emptyList()
        return enabledPatches.asSequence()
            .mapNotNull(readPlan)
            .flatMap { it.splitToSequence('|') }
            .filter { scope.includes(ownerClassName(it)) }
            .distinct()
            .take(MAX_QUERIES)
            .toList()
    }
}

internal class PrefetchBudget(
    private val clock: () -> Long = System::nanoTime,
    durationMs: Long = FingerprintPrefetchPlan.BUDGET_MS,
) {
    private val started = clock()
    private val durationNs = durationMs * 1_000_000

    fun hasTime(): Boolean = clock() - started < durationNs
}

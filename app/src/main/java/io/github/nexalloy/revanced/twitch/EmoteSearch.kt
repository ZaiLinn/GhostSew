package io.github.nexalloy.revanced.twitch

internal typealias EmoteEntry = Map.Entry<String, ChatEmote>

internal data class EmoteKey(val id: String, val name: String, val global: Boolean)

// Rebuild only when the active room, published sets or user preferences change.
internal class EmoteSearch(
    val room: String?,
    val revision: Long,
    entries: List<EmoteEntry>,
    favorites: Set<EmoteKey>,
    recent: Map<EmoteKey, Int>,
) {
    private val ranked = entries.sortedWith(compareBy(
        { it.value.identity !in favorites },
        { recent[it.value.identity] ?: Int.MAX_VALUE },
        { it.value.global },
        { it.key.length },
        { it.key },
    ))
    private class Matches(val candidates: List<EmoteEntry>, val results: List<EmoteEntry>)
    private val queries = LinkedHashMap<String, Matches>(16, 0.75f, true)

    fun find(query: String): List<EmoteEntry> {
        if (query.isEmpty()) return ranked
        queries[query]?.let { return it.results }
        // Keep the base order when narrowing so an earlier prefix cannot bias a later match.
        val base = queries[query.dropLast(1)]?.candidates ?: ranked
        val candidates = ArrayList<EmoteEntry>()
        val groups = List(4) { ArrayList<EmoteEntry>() }
        for (item in base) {
            val pos = item.key.indexOf(query, ignoreCase = true)
            if (pos < 0) continue
            candidates.add(item)
            val group = when {
                pos > 0 -> 3
                item.key.length == query.length -> 0
                item.key.startsWith(query) -> 1
                else -> 2
            }
            groups[group].add(item)
        }
        val results = groups.flatten()
        queries[query] = Matches(candidates, results)
        if (queries.size > 12) queries.remove(queries.keys.first())
        return results
    }
}

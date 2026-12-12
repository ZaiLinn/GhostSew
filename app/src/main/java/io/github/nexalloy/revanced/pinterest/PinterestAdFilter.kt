package io.github.nexalloy.revanced.pinterest

/** Keep row IDs in lockstep with models; leave unknown container layouts untouched. */
internal fun filterPinterestRows(
    items: List<*>, ids: List<*>, isAd: (Any?) -> Boolean,
): Pair<List<*>, List<*>> {
    if (items.size != ids.size) return items to ids
    val first = items.indexOfFirst(isAd)
    if (first < 0) return items to ids
    val rows = ArrayList<Any?>(items.size - 1)
    val keys = ArrayList<Any?>(items.size - 1)
    val keyIterator = ids.iterator()
    items.forEachIndexed { index, row ->
        val key = keyIterator.next()
        if (index < first || (index > first && !isAd(row))) {
            rows.add(row)
            keys.add(key)
        }
    }
    return rows to keys
}

internal fun filterPinterestPins(items: List<*>, isAd: (Any?) -> Boolean): List<*> {
    val first = items.indexOfFirst(isAd)
    if (first < 0) return items
    val kept = ArrayList<Any?>(items.size - 1)
    items.forEachIndexed { index, row ->
        if (index < first || (index > first && !isAd(row))) kept.add(row)
    }
    return kept
}

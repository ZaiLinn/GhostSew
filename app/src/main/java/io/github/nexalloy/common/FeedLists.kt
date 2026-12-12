package io.github.nexalloy.common

/**
 * Returns null for an unchanged feed. A null transform result drops a non-null item.
 * Keep null placeholders and compare by identity because host equality may omit metadata.
 */
internal inline fun List<*>.changedFeedOrNull(transform: (Any) -> Any?): ArrayList<Any?>? {
    var output: ArrayList<Any?>? = null
    var index = 0
    for (item in this) {
        val next = item?.let(transform)
        if (output == null && next !== item) {
            output = ArrayList(size)
            // Copy the untouched prefix without rerunning reflection or predicates.
            if (this is RandomAccess) {
                for (i in 0 until index) output.add(get(i))
            } else if (index > 0) {
                val prefix = iterator()
                for (i in 0 until index) output.add(prefix.next())
            }
        }
        if (next != null || item == null) output?.add(next)
        index++
    }
    return output
}

package io.github.nexalloy

import io.github.nexalloy.FingerprintTestReport.Apk
import io.github.nexalloy.FingerprintTestReport.Result

private fun Apk.resultsByName(): Map<String, Result> = buildMap {
    for (group in groups) {
        val prefix = group.package_name.removePrefix("io.github.nexalloy.")
        for (result in group.results) put("$prefix.${result.fingerprint}", result)
        if (!group.completed || group.error != null) {
            put("$prefix.discovery", Result("discovery", "failed", error = group.error ?: "Incomplete group"))
        }
    }
    if (isEmpty()) put("discovery", Result("discovery", "failed", error = "No checks recorded"))
}

private fun compareVersions(a: Apk, b: Apk): Int {
    val left = a.version.orEmpty().split('.')
    val right = b.version.orEmpty().split('.')
    for (i in 0 until maxOf(left.size, right.size)) {
        val order = (left.getOrNull(i)?.toLongOrNull() ?: 0L).compareTo(right.getOrNull(i)?.toLongOrNull() ?: 0L)
        if (order != 0) return order
    }
    return a.apk.compareTo(b.apk)
}

internal fun compatibilitySummary(apks: Collection<Apk>): String = buildString {
    appendLine("# APK compatibility checks")
    appendLine()
    appendLine("Static checks only. Runtime version gates and UI behavior still need verification.")
    for ((app, versions) in apks.groupBy { it.app }.toSortedMap()) {
        appendLine()
        appendLine("## $app")
        appendLine()
        appendLine("| APK | Matched | Failed | Skipped | Unvalidated | Lost matches | Changed descriptors |")
        appendLine("|---|---:|---:|---:|---:|---:|---:|")
        var previous = emptyMap<String, Result>()
        val notes = mutableListOf<String>()
        for (apk in versions.sortedWith(::compareVersions)) {
            val current = apk.resultsByName()
            val file = java.io.File(apk.apk).name
            val counts = current.values.groupingBy { it.status }.eachCount()
            val lost = previous.filter { (key, old) ->
                old.status == "matched" && current[key]?.status != "matched" && current[key]?.reason != "version"
            }
            val changed = previous.count { (key, old) ->
                val new = current[key]
                old.status == "matched" && new?.status == "matched" && old.matches.sorted() != new.matches.sorted()
            }
            val totals = listOf("matched", "failed", "skipped", "unvalidated").joinToString(" | ") { (counts[it] ?: 0).toString() }
            appendLine("| $file | $totals | ${lost.size} | $changed |")
            for ((key, check) in current) {
                if (check.status != "failed" && check.status != "unvalidated" && key !in lost) continue
                val detail = check.error?.lineSequence()?.firstOrNull() ?: check.reason ?: check.status
                notes.add("- $file — $key (${if (key in lost) "lost match" else check.status}) $detail")
            }
            for (key in lost.keys - current.keys) notes.add("- $file — $key missing from scan")
            previous = current
        }
        appendLine()
        notes.forEach { appendLine(it) }
    }
}

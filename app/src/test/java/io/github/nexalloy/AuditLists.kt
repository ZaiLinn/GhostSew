package io.github.nexalloy

/** One loop or lambda variable and what it iterates over. */
internal data class LoopSource(
    val expressions: List<String> = emptyList(),
    val members: List<AuditMember> = emptyList(),
)

/** Recognize flat listOf loops and lambda traversals. Keep paired arguments in the same row and
 * never discard an unresolved item. Leave nested expressions and arbitrary iterables alone. */
internal object AuditLists {
    private val mapping = Regex("""\.\s*(?:map|mapNotNull|mapIndexed|forEach|flatMap)\s*$""")
    private val loop = Regex("""\bfor\s*\(\s*(\w+)\s+in\s+(.+?)\s*\)\s*$""")
    private val parameters = Regex("""\s*(\w+|\(\s*\w+\s*,\s*\w+\s*\))(?:\s*:\s*[\w.<>*?]+)?\s*->""")
    private val dexList = Regex("""(::)?(\w+)\.dexMethodList$""")
    private val listCall = Regex("""(?:listOf|sequenceOf|setOf|arrayOf)\s*\(""")

    /** The parameters a lambda opening at [open] declares, or the implicit `it`. */
    fun lambdaParameters(code: String, open: Int): List<String> {
        val args = parameters.matchAt(code, open + 1)?.groupValues?.get(1) ?: "it"
        return args.removeSurrounding("(", ")").split(',').map { it.trim() }.filter { it.isNotEmpty() }
    }

    fun items(source: String, code: String, start: Int): List<String>? {
        val open = code.indexOf('(', start)
        if (open < 0) return null
        if (!listCall.matches(code.substring(start, open + 1).trimStart())) return null
        val result = mutableListOf<String>()
        var depth = 0
        var from = open + 1
        for (i in open until code.length) {
            when (code[i]) {
                '(', '[', '{' -> depth++
                ')', ']', '}' -> {
                    depth--
                    if (depth == 0) {
                        source.substring(from, i).trim().takeIf { it.isNotEmpty() }?.let(result::add)
                        return result.takeIf { it.isNotEmpty() }
                    }
                }
                ',' -> if (depth == 1) {
                    result += source.substring(from, i).trim()
                    from = i + 1
                }
            }
        }
        return null
    }

    /** The index closing the `listOf(...)` call that starts at [start], or -1. */
    private fun listEnd(code: String, start: Int): Int {
        val open = code.indexOf('(', start)
        if (open < 0) return -1
        var depth = 0
        for (i in open until code.length) {
            when (code[i]) {
                '(', '[', '{' -> depth++
                ')', ']', '}' -> if (--depth == 0) return i
            }
        }
        return -1
    }

    /**
     * Loop and lambda variables introduced right before the block opening at [open].
     * [named] supplies the raw items of a bound list variable, [dexMembers] the methods of a
     * `dexMethodList` fingerprint. An unrecognized iterable yields an empty source, which keeps
     * every use of the variable unknown instead of guessing.
     */
    fun variables(
        source: String,
        code: String,
        open: Int,
        named: (String) -> List<String>?,
        dexMembers: (String, Boolean) -> List<AuditMember>?,
        condition: (String) -> Boolean? = { null },
    ): Map<String, LoopSource> {
        val prefix = code.substring(maxOf(0, open - 1024), open)
        val base = open - prefix.length
        loop.find(prefix)?.let { match ->
            val group = match.groups[2]!!.range
            val range = (base + group.first)..(base + group.last)
            return mapOf(match.groupValues[1] to iterable(source, code, range, named, dexMembers, condition))
        }
        val map = mapping.find(prefix) ?: return emptyMap()
        val keys = lambdaParameters(code, open)
        val range = trailingIterable(code, base, map.range.first)
            ?: return keys.associateWith { LoopSource() }
        val found = iterable(source, code, range, named, dexMembers, condition)
        if (keys.size == 1) return mapOf(keys.single() to found)
        val pairs = found.expressions.map { it.split(" to ") }
        return keys.mapIndexed { index, key ->
            key to LoopSource(
                expressions = if (pairs.all { it.size == 2 }) pairs.map { it[index].trim() } else emptyList(),
            )
        }.toMap()
    }

    /** The predicate and the two branches of a leading `if (...) A else B`, or null. */
    private fun branches(text: String): Triple<String, String, String>? {
        if (!text.startsWith("if")) return null
        val open = text.indexOf('(')
        if (open < 0) return null
        var depth = 0
        var close = -1
        for (i in open until text.length) {
            when (text[i]) {
                '(' -> depth++
                ')' -> if (--depth == 0) {
                    close = i
                }
            }
            if (close >= 0) break
        }
        if (close < 0) return null
        val rest = text.substring(close + 1).trim()
        val split = rest.indexOf(" else ")
        if (split < 0) return null
        return Triple(
            text.substring(open + 1, close).trim(),
            rest.substring(0, split).trim(),
            rest.substring(split + 6).trim(),
        )
    }

    /** The range of the expression a trailing `.map` applies to, or null when there is none. */
    private fun trailingIterable(code: String, base: Int, end: Int): IntRange? {
        val before = code.substring(base, base + end).trimEnd()
        if (before.isEmpty()) return null
        val last = base + before.length - 1
        if (code[last] == ')') {
            var depth = 0
            for (i in last downTo base) {
                when (code[i]) {
                    ')' -> depth++
                    '(' -> if (--depth == 0) {
                        var from = i
                        while (from > base && (code[from - 1].isJavaIdentifierPart() || code[from - 1] == '.' || code[from - 1] == ':')) from--
                        return from..last
                    }
                }
            }
            return null
        }
        var from = last
        while (from > base && (code[from - 1].isJavaIdentifierPart() || code[from - 1] == '.' || code[from - 1] == ':')) from--
        return from..last
    }

    private fun iterable(
        source: String,
        code: String,
        range: IntRange,
        named: (String) -> List<String>?,
        dexMembers: (String, Boolean) -> List<AuditMember>?,
        condition: (String) -> Boolean?,
    ): LoopSource {
        if (range.first < 0 || range.last >= code.length) return LoopSource()
        val raw = code.substring(range.first, range.last + 1)
        val text = raw.trim()
        if (text.isEmpty()) return LoopSource()
        val start = range.first + raw.indexOf(text)
        val end = start + text.length - 1
        branches(text)?.let { (predicate, first, second) ->
            // Only a branch this APK decides may supply items; otherwise the loop stays unknown.
            val branch = when (condition(predicate)) {
                true -> first
                false -> second
                null -> return LoopSource()
            }
            val at = code.indexOf(branch, start)
            if (at < 0 || at > end) return LoopSource()
            return iterable(source, code, at..(at + branch.length - 1), named, dexMembers, condition)
        }
        dexList.matchEntire(text)?.let {
            return LoopSource(members = dexMembers(it.groupValues[2], it.groupValues[1].isNotEmpty()).orEmpty())
        }
        if (listCall.find(text)?.range?.first == 0) {
            if (listEnd(code, start) != end) return LoopSource()
            return LoopSource(expressions = items(source, code, start).orEmpty())
        }
        if (text.any { !it.isJavaIdentifierPart() }) return LoopSource()
        return LoopSource(expressions = named(text).orEmpty())
    }
}

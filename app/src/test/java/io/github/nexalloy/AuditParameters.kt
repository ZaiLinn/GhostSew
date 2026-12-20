package io.github.nexalloy

/** What the observed call sites say about one parameter.
 *
 * [owners] are the classes the parameter was called with; [complete] is false when at least one
 * call site could not be resolved, so the known candidates are verified but the site stays visible. */
internal data class ParameterBinding(val owners: List<String>, val complete: Boolean)

/** The parameters of one declaration, and the source range they are in scope for. */
internal data class ParameterScope(val from: Int, val to: Int, val params: Map<String, ParameterBinding>)

/** Parameter propagation across simple declarations and primary constructors.
 *
 * A parameter carries a class only when every observed call resolves; a parameter that is passed
 * several different classes becomes a candidate list that each call site is verified against.
 * Values are collected to a fixpoint so a chain of calls can carry a class through several hops. */
internal class AuditParameters(sources: Map<String, String>) {
    private data class Parameter(val index: Int, val name: String, val values: MutableSet<String?> = mutableSetOf())
    private data class Target(val path: String, val from: Int, val to: Int, val args: List<Parameter>)

    private val targets = run {
        val found = mutableListOf<Triple<String, Target, Boolean>>()
        for ((path, code) in sources) {
            if ("Class<" !in code) continue
            val pkg = packageName.find(code)?.groupValues?.get(1) ?: continue
            for (match in declaration.findAll(code)) {
                val args = match.groupValues[3].split(',').mapIndexedNotNull { index, raw ->
                    classParameter.matchEntire(raw.trim())?.let { Parameter(index, it.groupValues[1]) }
                }
                val indent = match.groupValues[1]
                val to = if (match.groupValues[4] == "{") {
                    // A block body ends where its braces balance.
                    braceEnd(code, match.range.last) ?: continue
                } else {
                    extentEnd(code, match.range.last + 1, indent.length)
                }
                found += Triple(
                    "$pkg.${match.groupValues[2]}",
                    Target(path, match.range.first, to, args),
                    indent.isNotEmpty(),
                )
            }
        }
        // A nested declaration is only reachable by an unqualified call when nothing else in the
        // whole source set shares its name, so an unrelated `receiver.name(...)` cannot be mistaken
        // for it.
        val names = found.groupingBy { it.first.substringAfterLast('.') }.eachCount()
        found.groupBy({ it.first }, { it.second to it.third })
            .mapNotNull { (name, definitions) ->
                val (target, local) = definitions.singleOrNull() ?: return@mapNotNull null
                if (target.args.isEmpty()) return@mapNotNull null
                if (local && names.getValue(name.substringAfterLast('.')) > 1) return@mapNotNull null
                name to target
            }
            .toMap()
    }

    private val simpleNames = targets.keys.map { it.substringAfterLast('.') }.distinct()

    val calls = if (targets.isEmpty()) null else Regex(
        """\b(""" + simpleNames.joinToString("|") + """)\s*\("""
    )

    /** `receiver?.let(::target)` passes the receiver as the single argument. */
    val references = if (targets.isEmpty()) null else Regex(
        """([\w.]+)\??\.\s*let\(\s*::(""" + simpleNames.joinToString("|") + """)\s*\)"""
    )

    /**
     * Record what one call site passes. [type] resolves a single class; [candidates] keeps a
     * value that stands for several classes, and reports an unknown source as a null entry so
     * the parameter stays incomplete.
     */
    fun collect(
        qualified: String,
        args: List<String>?,
        type: (String) -> String?,
        candidates: (String) -> List<String?>? = { null },
    ) {
        val target = targets[qualified] ?: return
        for (param in target.args) {
            // Unknown or named arguments must not be silently dropped from consensus.
            val expr = args?.getOrNull(param.index) ?: run {
                param.values += null
                continue
            }
            val values = candidates(expr) ?: listOf(type(expr))
            param.values += values
        }
    }

    /** Forget the previous round so an early unknown cannot outvote a later resolved call. */
    fun reset() = targets.values.forEach { target -> target.args.forEach { it.values.clear() } }

    /** Everything collected so far, so a repeated round can stop once nothing moved. */
    fun signature(): String = targets.entries.sortedBy { it.key }.joinToString(";") { (name, target) ->
        name + target.args.joinToString(",") { it.values.sortedBy { value -> value ?: "" }.joinToString("|") }
    }

    /** Per declaration, the classes each parameter is called with. */
    fun bindings(path: String): List<ParameterScope> =
        targets.values.filter { it.path == path }.map { target ->
            ParameterScope(target.from, target.to, target.args.associate { param ->
                val known = param.values.filterNotNull().sorted()
                param.name to ParameterBinding(known, known.isNotEmpty() && param.values.none { it == null })
            })
        }

    companion object {
        private val packageName = Regex("""(?m)^package\s+([\w.]+)""")
        private val declaration = Regex(
            """(?m)^([ \t]*)(?:(?:private|internal|public|inline|open|override|suspend) )*""" +
                """(?:class |fun (?:\w+\.)?)(\w+)\s*\(([^()]*)\)""" +
                """\s*(?::\s*[\w.<>*?, ]+)?\s*(\{|=)"""
        )
        private val classParameter = Regex("""(?:(?:private|val)\s+)*(\w+)\s*:\s*Class<\*>""")

        /** The offset just past the `}` closing the block that opens at [open], or null. */
        private fun braceEnd(code: String, open: Int): Int? {
            var depth = 0
            for (i in open until code.length) {
                when (code[i]) {
                    '{' -> depth++
                    '}' -> if (--depth == 0) return i + 1
                }
            }
            return null
        }

        /**
         * Where an expression body's parameters stop being in scope: the first following line that
         * starts a statement at the declaration's own indentation or further out. An expression
         * body has no closing brace, so a line that only continues the expression - or that closes
         * a bracket the expression itself opened - keeps the scope open.
         */
        private fun extentEnd(code: String, from: Int, indent: Int): Int {
            var depth = 0

            fun track(line: String, base: Int): Int? {
                for (i in line.indices) {
                    when (line[i]) {
                        '(', '[', '{' -> depth++
                        ')', ']', '}' -> if (depth > 0) depth--
                    }
                    if (line[i] == ';' && depth <= 0) return base + i + 1
                }
                return null
            }

            val firstBreak = code.indexOf('\n', from).let { if (it < 0) code.length else it }
            track(code.substring(from, firstBreak), from)?.let { return it }
            var index = firstBreak + 1
            while (index < code.length) {
                val end = code.indexOf('\n', index).let { if (it < 0) code.length else it }
                val line = code.substring(index, end)
                if (line.isNotBlank() && depth <= 0 &&
                    line.takeWhile { it == ' ' || it == '\t' }.length <= indent
                ) return index
                track(line, index)?.let { return it }
                index = end + 1
            }
            return code.length
        }
    }
}

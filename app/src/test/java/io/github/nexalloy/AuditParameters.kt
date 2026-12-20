package io.github.nexalloy

/** One hop across simple top-level functions and primary constructors. A parameter can
 * carry a class only if every observed call agrees, including calls in other source files. */
internal class AuditParameters(sources: Map<String, String>) {
    private data class Parameter(val index: Int, val name: String, val values: MutableSet<String?> = mutableSetOf())
    private data class Target(val path: String, val body: Int, val args: List<Parameter>)

    private val targets = buildList {
        for ((path, code) in sources) {
            if ("Class<" !in code) continue
            val pkg = packageName.find(code)?.groupValues?.get(1) ?: continue
            for (match in declaration.findAll(code)) {
                val args = match.groupValues[2].split(',').mapIndexedNotNull { index, raw ->
                    classParameter.matchEntire(raw.trim())?.let { Parameter(index, it.groupValues[1]) }
                }
                add("$pkg.${match.groupValues[1]}" to Target(path, match.range.last, args))
            }
        }
    }.groupBy({ it.first }, { it.second }).mapNotNull { (name, definitions) ->
        definitions.singleOrNull()?.takeIf { it.args.isNotEmpty() }?.let { name to it }
    }.toMap()

    val calls = if (targets.isEmpty()) null else Regex(
        """\b(""" + targets.keys.map { it.substringAfterLast('.') }.distinct().joinToString("|") + """)\s*\("""
    )

    fun collect(qualified: String, args: List<String>?, type: (String) -> String?) {
        val target = targets[qualified] ?: return
        for (param in target.args) {
            // Unknown or named arguments must not be silently dropped from consensus.
            val expr = args?.getOrNull(param.index)
            param.values += expr?.let(type)
        }
    }

    fun bindings(path: String): Map<Int, Map<String, String?>> =
        targets.values.filter { it.path == path }.associate { target ->
            target.body to target.args.associate { it.name to it.values.singleOrNull() }
        }

    companion object {
        private val packageName = Regex("""(?m)^package\s+([\w.]+)""")
        private val declaration = Regex(
            """(?m)^(?:(?:private|internal|public) )?(?:class |fun (?:\w+\.)?)(\w+)\s*\(([^()]*)\)\s*\{"""
        )
        private val classParameter = Regex("""(?:(?:private|val)\s+)*(\w+)\s*:\s*Class<\*>""")
    }
}

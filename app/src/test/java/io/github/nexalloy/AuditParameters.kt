package io.github.nexalloy

/** Parameter propagation across simple top-level functions and primary constructors.
 *
 * A parameter carries a class only when every observed call resolves; a parameter that is passed
 * several different classes becomes a candidate list that each call site is verified against.
 * Values are collected to a fixpoint so a chain of calls can carry a class through several hops. */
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

    /** Forget the previous round so an early unknown cannot outvote a later resolved call. */
    fun reset() = targets.values.forEach { target -> target.args.forEach { it.values.clear() } }

    /** Everything collected so far, so a repeated round can stop once nothing moved. */
    fun signature(): String = targets.entries.sortedBy { it.key }.joinToString(";") { (name, target) ->
        name + target.args.joinToString(",") { it.values.sortedBy { value -> value ?: "" }.joinToString("|") }
    }

    /** Per declaration, the classes each parameter is called with; null keeps the parameter unknown. */
    fun bindings(path: String): Map<Int, Map<String, List<String>?>> =
        targets.values.filter { it.path == path }.associate { target ->
            target.body to target.args.associate { param ->
                param.name to if (param.values.any { it == null }) null
                else param.values.filterNotNull().sorted().takeIf { it.isNotEmpty() }
            }
        }

    companion object {
        private val packageName = Regex("""(?m)^package\s+([\w.]+)""")
        private val declaration = Regex(
            """(?m)^(?:(?:private|internal|public) )?(?:class |fun (?:\w+\.)?)(\w+)\s*\(([^()]*)\)""" +
                """\s*(?::\s*[\w.<>*?]+)?\s*\{"""
        )
        private val classParameter = Regex("""(?:(?:private|val)\s+)*(\w+)\s*:\s*Class<\*>""")
    }
}

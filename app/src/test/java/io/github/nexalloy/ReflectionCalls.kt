package io.github.nexalloy

/** JVM names as returned by DexKit. Null parameter entries retain arity without guessing a type. */
internal data class AuditMember(
    val owner: String,
    val result: String,
    val parameters: List<String> = emptyList(),
    val public: Boolean = true,
    val descriptor: String = "",
)

internal data class AuditCall(
    val origin: String,
    val receiver: String,
    val owner: String?,
    val kind: String,
    val name: String?,
    val parameters: List<String?>?,
    val optional: Boolean,
) {
    fun accepts(member: AuditMember): Boolean {
        if (kind == "imdbMethod") return true
        if (!kind.startsWith("getDeclared") && !member.public) return false
        if (parameters == null) return true
        return parameters.size == member.parameters.size &&
            parameters.indices.all { parameters[it] == null || parameters[it] == member.parameters[it] }
    }
}

/** Small Kotlin source scanner. Only propagate simple immutable bindings in the current block.
 * The lookup callback supplies the actual field or return type from this APK for subsequent calls.
 */
internal class ReflectionCalls(
    private val sharedConstants: Map<String, String> = emptyMap(),
    private val superclass: (String) -> String? = { null },
    private val fingerprint: (String, String, Boolean) -> AuditMember?,
    private val lookup: (AuditCall) -> AuditMember?,
) {
    private data class Binding(
        val type: String? = null,
        val member: Lazy<AuditMember?>? = null,
        val derived: Lazy<String?>? = null,
        val spread: List<String?>? = null,
    )

    fun scan(path: String, source: String) {
        // Mask comments and strings without shifting offsets. Read literals from the original text.
        val code = tokens.replace(source) { it.value.replace(nonNewline, " ") }
        val pkg = packageName.find(code)?.groupValues?.get(1).orEmpty()
        val imports = importName.findAll(code).associate {
            val full = it.groupValues[1]
            it.groupValues[2].ifEmpty { full.substringAfterLast('.') } to full
        }
        val constants = constant.findAll(source).filter { code.startsWith("const", it.range.first) }
            .associate { it.groupValues[1] to literal(it.groupValues[2]) }
        fun string(expr: String) = quoted.matchEntire(expr)?.let { literal(it.groupValues[1]) }
            ?: constants[expr] ?: sharedConstants[imports[expr] ?: "$pkg.$expr"]
        val scope = ArrayDeque<MutableMap<String, Binding>>()
        scope.addLast(mutableMapOf())
        fun binding(key: String) = scope.asReversed().firstNotNullOfOrNull { it[key] }
        fun projection(bound: Binding, suffix: String): String? {
            val member = bound.member?.value ?: return null
            return when (suffix) {
                "declaringClass" -> member.owner
                "type", "returnType" -> member.result
                else -> parameter.matchEntire(suffix)?.groupValues?.get(1)?.toIntOrNull()
                    ?.let { member.parameters.getOrNull(it) }
            }
        }

        fun queryBinding(query: MatchResult): Binding {
            val name = query.groupValues[2]
            val direct = query.groupValues[1].isNotEmpty()
            val qualified = imports[name] ?: "$pkg.$name"
            return Binding(member = lazy { fingerprint(qualified, query.groupValues[3], direct) })
        }

        fun type(expr: String): String? {
            val value = expr.trim().removeSuffix("!!")
            primitives[value]?.let { return it }
            load.matchEntire(value)?.let { return string(it.groupValues[1].trim()) }
            classToken.matchEntire(value)?.let {
                val name = it.groupValues[1]
                val outer = name.substringBefore('.')
                val imported = imports[outer]?.let { it + name.removePrefix(outer).replace('.', '$') }
                return when {
                    imported != null -> imported
                    name in builtins -> builtins[name]
                    '.' in name && name.first().isLowerCase() -> name
                    else -> null
                }
            }
            val suffix = value.substringAfterLast('.', "")
            if (projectionSuffix.matches(suffix)) {
                finder.matchEntire(value.substringBeforeLast('.'))?.let { return projection(queryBinding(it), suffix) }
            }
            val root = value.substringBefore('.')
            val bound = binding(root) ?: return null
            if (value == root) return bound.type ?: bound.derived?.value
            if (value != "$root.$suffix") return null
            if (suffix == "superclass") return (bound.type ?: bound.derived?.value)?.let(superclass)
            return if (projectionSuffix.matches(suffix)) projection(bound, suffix) else null
        }

        for (event in events.findAll(code)) {
            val start = event.range.first
            val end = event.range.last + 1
            when (event.value) {
                "{" -> { scope.addLast(mutableMapOf()); continue }
                "}" -> { if (scope.size > 1) scope.removeLast(); continue }
            }
            val key = event.groupValues[1]
            if (key.isNotEmpty()) {
                val rhs = source.substring(end, source.indexOf('\n', end).let { if (it < 0) source.length else it }).trim()
                val query = finder.matchEntire(rhs.substringBefore(".apply").trim())
                val parent = binding(rhs.substringBefore('.'))
                val suffix = rhs.substringAfter('.', "")
                val array = simpleArray.matchEntire(rhs)
                scope.last()[key] = when {
                    event.value.startsWith("var") -> Binding()
                    array != null -> Binding(spread = array.groupValues[1].split(',').filter { it.isNotBlank() }.map(::type))
                    parent != null && projectionSuffix.matches(suffix) ->
                        Binding(derived = lazy { projection(parent, suffix) })
                    query != null -> queryBinding(query)
                    else -> binding(rhs) ?: Binding(type(rhs))
                }
                continue
            }
            val operation = event.groupValues[2]
            val helper = operation.endsWith(".clazz")
            val kind = if (helper) "forName" else operation
            val origin = "$path:${source.take(start).count { it == '\n' } + 1}"
            val args = arguments(source, code, end)?.drop(if (helper) 1 else 0)
            val constructor = kind.endsWith("Constructor")
            if (kind == "imdbMethod") {
                // The helper requires exactly one declared method by name, irrespective of arity.
                if (code.substring(0, start).endsWith("fun PatchExecutor.")) continue
                val cls = args?.getOrNull(0)?.let(::string)
                val method = args?.getOrNull(1)?.let(::string)
                val target = lookup(AuditCall(origin, cls.orEmpty(), cls, kind, method, null, false))
                assignment.find(source.substring(0, start))?.let {
                    scope.last()[it.groupValues[1]] = Binding(member = lazyOf(target))
                }
                continue
            }
            val name = if (constructor) "<init>" else args?.firstOrNull()?.let(::string)
            val before = source.substring(maxOf(0, start - 1024), start).trimEnd()
            val classCall = kind in loaders
            val match = if (classCall) null else receiverAtEnd.find(before)
            val receiver = match?.groupValues?.get(1).orEmpty()
            val prefix = before.dropLast(match?.value?.length ?: 0)
            val assigned = assignment.find(prefix)?.groupValues?.get(1)
            val arguments = args?.drop(if (constructor) 0 else 1)
            val params = when {
                arguments == null -> null
                arguments.none { it.startsWith("*") } -> arguments.map(::type)
                else -> arguments.singleOrNull()?.removePrefix("*")?.let { binding(it)?.spread }
            }
            val owner = if (classCall) name else type(receiver)
            val optional = optionalPrefix.containsMatchIn(prefix)
            val result = lookup(AuditCall(origin, receiver, owner, kind, name, params, optional))
            if (assigned != null) {
                scope.last()[assigned] = if (classCall) Binding(name) else Binding(member = lazyOf(result))
            }
        }
    }

    private fun arguments(source: String, code: String, start: Int): List<String>? {
        val args = mutableListOf<String>()
        var depth = 0
        var from = start
        for (i in start until code.length) {
            when (code[i]) {
                '(', '[', '{' -> depth++
                ')', ']', '}' -> if (depth > 0) depth-- else {
                    source.substring(from, i).trim().takeIf { it.isNotEmpty() }?.let(args::add)
                    return args
                }
                ',' -> if (depth == 0) {
                    args += source.substring(from, i).trim()
                    from = i + 1
                }
            }
        }
        return null
    }

    companion object {
        // Only top-level, non-private literal constants can be shared across source files.
        fun constants(files: Collection<String>): Map<String, String> = buildMap {
            for (source in files) {
                val pkg = packageName.find(source)?.groupValues?.get(1) ?: continue
                for (match in sharedConstant.findAll(source)) {
                    val value = literal(match.groupValues[2]) ?: continue
                    put("$pkg.${match.groupValues[1]}", value)
                }
            }
        }

        val loaders = setOf("loadClass", "forName", "findClass")
        private val builtins = mapOf(
            "String" to "java.lang.String", "Any" to "java.lang.Object", "Class" to "java.lang.Class",
            "CharSequence" to "java.lang.CharSequence", "Iterable" to "java.lang.Iterable",
            "List" to "java.util.List", "Map" to "java.util.Map", "Set" to "java.util.Set",
            "ByteArray" to "byte[]", "IntArray" to "int[]", "LongArray" to "long[]",
            "Int" to "int", "Long" to "long", "Boolean" to "boolean", "Float" to "float",
            "Double" to "double", "Byte" to "byte", "Short" to "short", "Char" to "char",
        )
        private val primitives = mapOf(
            "Integer.TYPE" to "int", "Long.TYPE" to "long", "Boolean.TYPE" to "boolean",
            "Double.TYPE" to "double", "Byte.TYPE" to "byte", "Character.TYPE" to "char",
            "Short.TYPE" to "short", "Float.TYPE" to "float",
        )
        private val simpleArray = Regex("""arrayOf\(([^()]*)\)""")
        private val projectionSuffix = Regex("""declaringClass|returnType|type|parameterTypes\[\d+]""")
        private val tokens = Regex("""//[^\n]*|/\*[\s\S]*?\*/|""" +
            "\"\"\"[\\s\\S]*?\"\"\"|" + """"(?:\\.|[^"\\\n])*"|'(?:\\.|[^'\\\n])'""")
        private val quoted = Regex(""""((?:\\.|[^"\\])*)" """.trim())
        private val nonNewline = Regex("[^\n]")
        private val packageName = Regex("""(?m)^package\s+([\w.]+)""")
        private val importName = Regex("""(?m)^import\s+([\w.]+)(?: +as +(\w+))?""")
        private val sharedConstant = Regex("""(?m)^(?:internal |public )?const val (\w+)\s*=\s*"([^"\n]+)" """.trim())
        private val constant = Regex("""\bconst val (\w+)\s*=\s*"([^"\n]+)" """.trim())
        private val events = Regex("""[{}]|\b(?:val|var)\s+(\w+)[ \t]*=[ \t]*|\b(imdbMethod|loadClass|forName|findClass|(?:IgxReflect|ThreadsReflect)\.clazz|getMethod|getField|getDeclaredMethod|getDeclaredField|getConstructor|getDeclaredConstructor)\s*\(""")
        private val load = Regex("""(?:\w+\.)?(?:loadClass|forName|findClass)\s*\(([^()]*)\)""")
        private val classToken = Regex("""([\w.]+)::class\.java(?:PrimitiveType)?""")
        private val parameter = Regex("""parameterTypes\[(\d+)]""")
        private val finder = Regex("""(::)?(\w+)\.(method|constructor|field)""")
        private val receiverAtEnd = Regex("""((?:::)?\w+\.(?:method|constructor|field)\.(?:returnType|declaringClass|type)|(?:\w+\.)?(?:loadClass|forName|findClass)\s*\([^()]*\)|[\w.]+::class\.java|\w+(?:\.(?:returnType|declaringClass|type|parameterTypes\[\d+]))?)\s*\?*\.$""")
        private val assignment = Regex("""\bval\s+(\w+)\s*=\s*(?:\w+\.)?$""")
        private val optionalPrefix = Regex("""runCatching\s*\{[^{}]*$""")
        private fun literal(raw: String): String? =
            if (TEMPLATE.containsMatchIn(raw)) null else raw.unescape()

        private fun String.unescape(): String {
            // Inside buildString, `length` is the builder's, so keep the source in a local.
            val source = this
            return buildString {
                var i = 0
                while (i < source.length) {
                    val c = source[i]
                    if (c != '\\' || i == source.length - 1) {
                        append(c)
                        i++
                        continue
                    }
                    when (val escaped = source[i + 1]) {
                        '$', '\\', '"', '\'' -> {
                            append(escaped)
                            i += 2
                        }

                        'n' -> {
                            append('\n')
                            i += 2
                        }

                        't' -> {
                            append('\t')
                            i += 2
                        }

                        'r' -> {
                            append('\r')
                            i += 2
                        }

                        'u' -> if (i + 5 < source.length) {
                            append(source.substring(i + 2, i + 6).toInt(16).toChar())
                            i += 6
                        } else {
                            append(c)
                            i++
                        }

                        else -> {
                            append(c)
                            i++
                        }
                    }
                }
            }
        }
        private val TEMPLATE = Regex("""(?<!\\)\$[A-Za-z_{]""")
    }
}

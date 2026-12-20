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

/** Kotlin source scanner for immutable bindings and agreed class arguments from direct callers.
 * The lookup callback supplies the actual field or return type from this APK for subsequent calls.
 */
internal class ReflectionCalls(
    private val sharedConstants: Map<String, String> = emptyMap(),
    private val superclass: (String) -> String? = { null },
    private val fingerprint: (String, String, Boolean) -> AuditMember?,
    private val version: String? = null,
    private val instagram459: () -> Boolean? = { null },
    private val hostStrings: Map<String, String> = emptyMap(),
    private val byArity: (String, Int) -> AuditMember? = { _, _ -> null },
    private val lookup: (AuditCall) -> AuditMember?,
) {
    private data class Binding(
        val type: String? = null,
        val member: Lazy<AuditMember?>? = null,
        val derived: Lazy<String?>? = null,
        val spread: List<String?>? = null,
        val flag: Boolean? = null,
    )

    fun scanAll(files: Map<String, String>) {
        val code = files.mapValues { (_, text) -> mask(text) }
        val parameters = AuditParameters(code)
        val calls = parameters.calls
        if (calls != null) {
            val collectEvents = Regex(events.pattern + "|" + calls.pattern)
            for ((path, text) in code) {
                if (calls.containsMatchIn(text)) {
                    scan(path, files.getValue(path), text, collectEvents, collect = parameters)
                }
            }
        }
        for ((path, text) in code) {
            if (reflectionCall.containsMatchIn(text)) {
                scan(path, files.getValue(path), text, events, parameters.bindings(path))
            }
        }
    }

    fun scan(path: String, source: String) = scan(path, source, mask(source), events)

    private fun scan(
        path: String,
        source: String,
        code: String,
        pattern: Regex,
        parameters: Map<Int, Map<String, String?>> = emptyMap(),
        collect: AuditParameters? = null,
    ) {
        val pkg = packageName.find(code)?.groupValues?.get(1).orEmpty()
        val imports = importName.findAll(code).associate {
            val full = it.groupValues[1]
            it.groupValues[2].ifEmpty { full.substringAfterLast('.') } to full
        }
        val constants = constant.findAll(source).filter { code.startsWith("const", it.range.first) }
            .associate { it.groupValues[1] to literal(it.groupValues[2]) }
        fun constantValue(expr: String) = quoted.matchEntire(expr)?.let { literal(it.groupValues[1]) }
            ?: constants[expr] ?: hostStrings[expr] ?: sharedConstants[imports[expr] ?: "$pkg.$expr"]
        val scope = ArrayDeque<MutableMap<String, Binding>>()
        scope.addLast(mutableMapOf())
        fun binding(key: String) = scope.asReversed().firstNotNullOfOrNull { it[key] }
        fun condition(expr: String): Boolean? {
            if (instagramProbe.matches(expr)) return instagram459()
            versionCheck.matchEntire(expr)?.let {
                val expected = constantValue(it.groupValues[1]) ?: return null
                return version?.let { actual -> expected == actual }
            }
            return binding(expr)?.flag
        }

        fun string(expr: String): String? {
            val branch = conditional.matchEntire(expr) ?: return constantValue(expr)
            val useFirst = condition(branch.groupValues[1]) ?: return null
            return constantValue(branch.groupValues[if (useFirst) 2 else 3])
        }

        fun projection(bound: Binding, suffix: String): String? {
            val member = bound.member?.value ?: return null
            if (member === excluded) return excluded.owner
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
            checkedClass.matchEntire(value)?.let { return type(it.groupValues[1]) }
            if (value.endsWith(".parameterTypes.single()")) {
                val target = binding(value.substringBefore('.'))?.member?.value ?: return null
                return if (target === excluded) excluded.owner else target.parameters.singleOrNull()
            }
            if (value.endsWith(".superclass")) {
                val original = type(value.removeSuffix(".superclass")) ?: return null
                return if (original == excluded.owner) original else superclass(original)
            }
            classFinder.matchEntire(value)?.let {
                val id = it.groupValues[2]
                val direct = it.groupValues[1].isNotEmpty()
                val member = fingerprint(imports[id] ?: "$pkg.$id", it.groupValues[3], direct) ?: return null
                val index = it.groupValues[4].toIntOrNull()
                return if (index == null || member === excluded) member.owner else member.parameters.getOrNull(index)
            }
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
            return if (projectionSuffix.matches(suffix)) projection(bound, suffix) else null
        }

        // Restrict reachability to known version predicates. Only a direct, unconditional
        // return at the top of a taken branch can rule out the rest of its enclosing block.
        data class Block(val open: Int, val taken: Boolean?, var excluded: Boolean)
        val blocks = ArrayDeque<Block>().apply { addLast(Block(0, null, false)) }
        var previousBranch: Pair<Int, Boolean>? = null
        for (event in pattern.findAll(code)) {
            val start = event.range.first
            val end = event.range.last + 1
            when (event.value) {
                "{" -> {
                    val prefix = code.substring(maxOf(0, start - 200), start)
                    val predicate = ifBlock.find(prefix)?.groupValues?.get(1)
                    val taken = if (predicate != null) condition(predicate.trim()) else previousBranch?.let { (end, active) ->
                        if (code.substring(end, start).trim() == "else") !active else null
                    }
                    val locals = parameters[start].orEmpty().mapValues { Binding(it.value) }.toMutableMap()
                    if (!blocks.last().excluded) {
                        letReceiver.find(prefix)?.let {
                            locals["it"] = Binding(type(it.groupValues[1].replace("?.", ".")))
                        }
                    }
                    blocks.addLast(Block(end, taken, blocks.last().excluded || taken == false))
                    scope.addLast(locals)
                    continue
                }
                "}" -> {
                    if (scope.size > 1) {
                        scope.removeLast()
                        val block = blocks.removeLast()
                        previousBranch = block.taken?.let { end to it }
                        if (block.taken == true && directReturn.containsMatchIn(code.substring(block.open, start))) {
                            blocks.last().excluded = true
                        }
                    }
                    continue
                }
            }
            if (blocks.last().excluded) {
                val kind = event.groupValues[2]
                if (collect == null && kind.isNotEmpty()) {
                    val line = source.take(start).count { it == '\n' } + 1
                    lookup(AuditCall("$path:$line", "", excluded.owner, kind, null, null, false))
                }
                continue
            }
            val key = event.groupValues[1]
            if (key.isNotEmpty()) {
                val rhs = source.substring(end, source.indexOf('\n', end).let { if (it < 0) source.length else it }).trim()
                val query = finder.matchEntire(rhs.substringBefore(".apply").trim())
                val ctor = if (classFinder.matches(rhs)) {
                    constructorSelection.matchAt(code, end + rhs.length)
                } else null
                val parent = binding(rhs.substringBefore('.'))
                val suffix = rhs.substringAfter('.', "")
                val array = simpleArray.matchEntire(rhs)
                scope.last()[key] = when {
                    event.value.startsWith("var") -> Binding()
                    instagramProbe.matches(rhs) || versionCheck.matches(rhs) -> Binding(flag = condition(rhs))
                    array != null -> Binding(spread = array.groupValues[1].split(',').filter { it.isNotBlank() }.map(::type))
                    parent != null && projectionSuffix.matches(suffix) ->
                        Binding(derived = lazy { projection(parent, suffix) })
                    query != null -> queryBinding(query)
                    ctor != null -> Binding(member = lazy {
                        type(rhs)?.let { owner ->
                            if (owner == excluded.owner) excluded else byArity(owner, ctor.groupValues[1].toInt())
                        }
                    })
                    classFinder.matches(rhs) -> Binding(derived = lazy { type(rhs) })
                    else -> binding(rhs) ?: Binding(type(rhs))
                }
                continue
            }
            if (collect != null && event.groups[3] != null) {
                val caller = event.groupValues[3]
                val prefix = code.substring(maxOf(0, start - 100), start)
                if (!declarationPrefix.containsMatchIn(prefix)) {
                    collect.collect(imports[caller] ?: "$pkg.$caller", arguments(source, code, end), ::type)
                }
                continue
            }
            val operation = event.groupValues[2]
            if (collect != null && operation !in loaders) continue
            val wrapped = operation.contains('.')
            val kind = when (operation.substringAfterLast('.')) {
                "clazz" -> "forName"
                "field" -> "getDeclaredField"
                "method" -> "getDeclaredMethod"
                else -> operation
            }
            val origin = "$path:${source.take(start).count { it == '\n' } + 1}"
            val raw = arguments(source, code, end)
            val args = if (wrapped) raw?.drop(1) else raw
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
            val classCall = kind in loaders
            val first = args?.firstOrNull()
            val name = when {
                constructor -> "<init>"
                kind == "loadClass" && first != null && classFinder.matches(first) -> type(first)
                kind == "findClass" && first == "classLoader" ->
                    quotedReceiver.find(source.substring(0, start))?.groupValues?.get(1)?.let(::string)
                first != null && first.endsWith(".name") && !classCall ->
                    binding(first.removeSuffix(".name"))?.member?.value?.descriptor
                        ?.substringAfter("->", "")?.substringBefore('(')?.substringBefore(':')?.ifEmpty { null }
                else -> first?.let(::string)
            }
            val before = source.substring(maxOf(0, start - 1024), start).trimEnd()
            val match = if (classCall) null else receiverAtEnd.find(before)
            val receiver = if (wrapped && !classCall) raw?.firstOrNull().orEmpty() else match?.groupValues?.get(1).orEmpty()
            val prefix = if (kind == "findClass" && first == "classLoader") {
                before.dropLast(quotedReceiver.find(before)?.value?.length ?: 0)
            } else before.dropLast(match?.value?.length ?: 0)
            val assigned = assignment.find(prefix)?.groupValues?.get(1)
            val arguments = args?.drop(if (constructor) 0 else 1)
            val params = when {
                arguments == null -> null
                arguments.none { it.startsWith("*") } -> arguments.map(::type)
                else -> arguments.singleOrNull()?.removePrefix("*")?.let {
                    if (it.endsWith(".parameterTypes")) binding(it.removeSuffix(".parameterTypes"))?.member?.value?.parameters
                    else binding(it)?.spread
                }
            }
            val owner = if (classCall) name else type(receiver)
            val optional = optionalPrefix.containsMatchIn(prefix)
            val result = if (collect != null) null else lookup(AuditCall(origin, receiver, owner, kind, name, params, optional))
            val caught = caughtAssignment.find(prefix)?.groupValues?.get(1)
            if (assigned != null) {
                scope.last()[assigned] = if (classCall) Binding(name) else Binding(member = lazyOf(result))
            } else if (caught != null && scope.size >= 2 && catchResult.containsMatchIn(source.substring(end, minOf(end + 260, source.length)))) {
                scope[scope.lastIndex - 1][caught] = if (classCall) Binding(name) else Binding(member = lazyOf(result))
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

        private fun mask(source: String) = tokens.replace(source) { it.value.replace(nonNewline, " ") }
        private val declarationPrefix = Regex("""\b(?:class|fun)\s+(?:\w+\.)?$""")
        private val reflectionCall = Regex("""\b(?:imdbMethod|loadClass|findClass|forName|clazz|IgxReflect\.(?:field|method)|ThreadsReflect\.field|get(?:Declared)?(?:Method|Field|Constructor))\s*\(""")
        val loaders = setOf("loadClass", "forName", "findClass")
        private val builtins = mapOf(
            "ClassLoader" to "java.lang.ClassLoader", "Throwable" to "java.lang.Throwable",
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
        private val events = Regex("""[{}]|\b(?:val|var)\s+(\w+)(?:\s*:\s*(?:Constructor<\*>|Field|Method))?[ \t]*=[ \t]*|\b(imdbMethod|loadClass|forName|findClass|(?:IgxReflect|ThreadsReflect)\.(?:clazz|field|method)|getMethod|getField|getDeclaredMethod|getDeclaredField|getConstructor|getDeclaredConstructor)\s*\(""")
        private val load = Regex("""(?:\w+\.)?(?:loadClass|forName|findClass)\s*\(([^()]*)\)""")
        private val classToken = Regex("""([\w.]+)::class\.java(?:PrimitiveType)?""")
        private val parameter = Regex("""parameterTypes\[(\d+)]""")
        // A version-gated query cannot supply a receiver on this APK. Keep it distinct from an unknown type.
        val excluded = AuditMember("<version-excluded>", "<version-excluded>")
        private val ifBlock = Regex("""\bif\s*\(([^()]+)\)\s*$""")
        private val directReturn = Regex("""^(?:\s*val\s+\w+\s*=\s*[^{};\n]+\n)*\s*return\s+""")
        private val constructorSelection = Regex(
            """\s*\.declaredConstructors\.(?:first|single)\s*\{\s*it\.parameterCount\s*==\s*(\d+)\s*}"""
        )
        private val checkedClass = Regex("""(?:checkNotNull|requireNotNull)\(([\w.]+)\)""")
        private val caughtAssignment = Regex("""\bval\s+(\w+)\s*=\s*runCatching\s*\{\s*$""")
        private val catchResult = Regex("""^[^{};\n]*?\)\s*}\s*\.getOrNull\(\)""")
        private val letReceiver = Regex("""\b(\w+\??\.(?:returnType|type|declaringClass))\??\.let\s*$""")
        private val instagramProbe = Regex("""(?:\w+\.)?isInstagram459""")
        private val versionCheck = Regex("""installedVersionName\s*==\s*(\w+|"[^"]+")""")
        private val conditional = Regex("""if\s*\(([^()]+)\)\s*(\w+|"[^"]+")\s+else\s+(\w+|"[^"]+")""")
        private val quotedReceiver = Regex("""("[^"\n]+")\s*\.$""")
        private val classFinder = Regex(
            """(::)?(\w+)\.(clazz|declaredClass|dexMethod\.(?:className|declaredClassName|paramTypeNames\[(\d+)]))"""
        )
        private val finder = Regex("""(::)?(\w+)\.(method|constructor|field|dexMethodList\.single\(\)\.toMethod\(\))""")
        private val receiverAtEnd = Regex(
            """((?:checkNotNull|requireNotNull)\([\w.]+\)|""" +
                """\w+\.parameterTypes\.single\(\)|\w+(?:\.declaringClass)?\.superclass!!|""" +
                """(?:::)?\w+\.(?:method|constructor|field)\.(?:returnType|declaringClass|type)|""" +
                """(?:\w+\.)?(?:loadClass|forName|findClass)\s*\([^()]*\)|[\w.]+::class\.java|""" +
                """\w+(?:\.(?:returnType|declaringClass|declaredClass|type|superclass|parameterTypes\[\d+]))?)\s*\??\.$"""
        )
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

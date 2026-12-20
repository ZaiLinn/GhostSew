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
    val reason: String? = null,
) {
    fun accepts(member: AuditMember): Boolean {
        if (kind == "imdbMethod") return true
        if (!kind.startsWith("getDeclared") && !member.public) return false
        if (parameters == null) return true
        return parameters.size == member.parameters.size &&
            parameters.indices.all { parameters[it] == null || parameters[it] == member.parameters[it] }
    }
}

/** A constructor picked out of a class by a source predicate, never by a guessed name. */
internal data class AuditConstructor(
    val owner: String,
    val selector: String,
    val count: Int? = null,
    val notSynthetic: Boolean = false,
    val paramTypes: Map<Int, String> = emptyMap(),
) {
    fun describe(): String = listOfNotNull(
        count?.let { "parameterCount == $it" },
        notSynthetic.takeIf { it }?.let { "!isSynthetic" },
        paramTypes.takeIf { it.isNotEmpty() }?.entries?.joinToString { (index, type) -> "parameterTypes[$index] == $type" },
    ).joinToString(" && ").ifEmpty { "any" }
}

/** Kotlin source scanner for immutable bindings and agreed class arguments from direct callers.
 * The lookup callback supplies the actual field or return type from this APK for subsequent calls.
 */
internal class ReflectionCalls(
    private val sharedConstants: Map<String, String> = emptyMap(),
    private val superclass: (String) -> String? = { null },
    private val fingerprint: (String, String, Boolean) -> AuditMember? = { _, _, _ -> null },
    private val version: String? = null,
    private val instagram459: () -> Boolean? = { null },
    private val hostStrings: Map<String, String> = emptyMap(),
    private val constructor: (AuditConstructor) -> AuditMember? = { null },
    private val dexMembers: (String, Boolean) -> List<AuditMember>? = { _, _ -> null },
    /** Verifies a call without recording it, used while collecting parameter arguments. */
    private val resolve: ((AuditCall) -> AuditMember?)? = null,
    private val lookup: (AuditCall) -> AuditMember?,
) {
    /** Types declared anywhere in the scanned source set, so a qualified call can be attributed. */
    private var sourceTypes: Set<String> = emptySet()
    /** One block scope, and where it starts, so a nearer scope can shadow an outer binding. */
    private class Frame(val start: Int, val entries: MutableMap<String, Binding> = mutableMapOf())

    private data class Binding(
        val type: String? = null,
        val member: Lazy<AuditMember?>? = null,
        val derived: Lazy<String?>? = null,
        val spread: List<String?>? = null,
        val flag: Boolean? = null,
        val items: List<String>? = null,
        val names: List<String>? = null,
        val owners: List<String>? = null,
        val members: List<AuditMember>? = null,
        val source: String? = null,
        val partial: Boolean = false,
    )

    fun scanAll(files: Map<String, String>) {
        val code = files.mapValues { (_, text) -> mask(text) }
        sourceTypes = code.values.flatMap { text -> typeDeclaration.findAll(text).map { it.groupValues[1] } }.toSet()
        val parameters = AuditParameters(code)
        val calls = parameters.calls
        if (calls != null) {
            val collectEvents = Regex(events.pattern + "|" + calls.pattern)
            // Collecting again with the previous round's parameters lets a class travel through
            // several hops; stop as soon as a round changes nothing.
            for (round in 1..MAX_PROPAGATION_ROUNDS) {
                val before = parameters.signature()
                val seeds = code.keys.associateWith { parameters.bindings(it) }
                parameters.reset()
                for ((path, text) in code) {
                    if (calls.containsMatchIn(text) || parameters.references?.containsMatchIn(text) == true) {
                        scan(path, files.getValue(path), text, collectEvents, seeds.getValue(path), collect = parameters)
                    }
                }
                if (parameters.signature() == before) break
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
        parameters: List<ParameterScope> = emptyList(),
        collect: AuditParameters? = null,
    ) {
        val pkg = packageName.find(code)?.groupValues?.get(1).orEmpty()
        val imports = importName.findAll(code).associate {
            val full = it.groupValues[1]
            it.groupValues[2].ifEmpty { full.substringAfterLast('.') } to full
        }
        val constants = constant.findAll(source).filter { code.startsWith("const", it.range.first) }
            .associate { it.groupValues[1] to literal(it.groupValues[2]) }
        val declaredParameters = declaredParameterNames(code)
        val declaredTypes = sourceTypes + typeDeclaration.findAll(code).map { it.groupValues[1] }
        fun constantValue(expr: String) = quoted.matchEntire(expr)?.let { literal(it.groupValues[1]) }
            ?: constants[expr] ?: hostStrings[expr] ?: sharedConstants[imports[expr] ?: "$pkg.$expr"]
        val scope = ArrayDeque<Frame>()
        scope.addLast(Frame(0))
        // Collecting parameters must never record an audit call, so a round without a resolver
        // resolves nothing instead of falling back to the recording lookup.
        fun emit(call: AuditCall): AuditMember? = when {
            collect == null -> lookup(call)
            resolve != null -> resolve.invoke(call)
            else -> null
        }
        /** Where the scanner currently is, so a parameter of the enclosing declaration resolves. */
        var offset = 0
        /**
         * The binding that is lexically closest to the current offset. A block opened inside a
         * declaration's scope shadows its parameters, a nested declaration's parameters shadow the
         * enclosing scope, and a parameter that resolved to nothing still hides an outer binding
         * of the same name instead of falling back to it.
         */
        fun binding(key: String): Binding? {
            var best: Binding? = null
            var bestAt = Int.MIN_VALUE
            for (frame in scope) {
                val bound = frame.entries[key] ?: continue
                if (frame.start >= bestAt) {
                    bestAt = frame.start
                    best = bound
                }
            }
            for (params in parameters) {
                if (offset < params.from || offset >= params.to) continue
                val bound = params.params[key] ?: continue
                if (params.from > bestAt) {
                    bestAt = params.from
                    best = when {
                        bound.owners.isEmpty() -> Binding()
                        bound.owners.size == 1 && bound.complete -> Binding(bound.owners.single())
                        else -> Binding(owners = bound.owners, partial = !bound.complete)
                    }
                }
            }
            return best
        }
        // Assigned once [type] exists, so a condition may compare a resolved declaring class.
        var typeOf: (String) -> String? = { null }
        fun condition(expr: String): Boolean? {
            if (instagramProbe.matches(expr)) return instagram459()
            versionCheck.matchEntire(expr)?.let {
                val expected = constantValue(it.groupValues[1]) ?: return null
                return version?.let { actual -> expected == actual }
            }
            // `someMethod.declaringClass.name == CONST` decides on this APK once the member resolves.
            classNameCheck.matchEntire(expr)?.let {
                val owner = typeOf(it.groupValues[1]) ?: return null
                val expected = constantValue(it.groupValues[2]) ?: return null
                return owner == expected
            }
            return binding(expr)?.flag
        }

        /** The declaring classes of a variable that holds one or more dex members. */
        fun memberOwners(expr: String): List<String>? {
            val member = memberProjection.matchEntire(expr.trim()) ?: return null
            val bound = binding(member.groupValues[1]) ?: return null
            bound.members?.let { return it.map(AuditMember::owner) }
            return bound.member?.value?.let { listOf(it.owner) }
        }

        fun string(expr: String): String? {
            descriptorChain.matchEntire(expr.trim())?.let { inner ->
                return string(inner.groupValues[1])?.removePrefix("L")?.removeSuffix(";")?.replace('/', '.')
            }
            memberOwners(expr)?.singleOrNull()?.let { return it }
            val branch = conditional.matchEntire(expr) ?: return constantValue(expr)
            val useFirst = condition(branch.groupValues[1]) ?: return null
            return constantValue(branch.groupValues[if (useFirst) 2 else 3])
        }

        fun names(expr: String): List<String>? {
            string(expr)?.let { return listOf(it) }
            binding(expr)?.let { return it.names }
            memberOwners(expr)?.let { return it }
            // A version condition this APK cannot decide still offers both branches to verify.
            val template = quoted.matchEntire(expr)?.groupValues?.get(1) ?: return null
            val slot = TEMPLATE.findAll(template).singleOrNull() ?: return null
            val key = slot.value.drop(1).removeSurrounding("{", "}")
            val values = binding(key)?.names ?: constantValue(key)?.let(::listOf) ?: return null
            return values.map { template.substring(0, slot.range.first).unescape() + it +
                template.substring(slot.range.last + 1).unescape() }
        }

        fun projection(bound: Binding, suffix: String): String? {
            val member = bound.member?.value ?: return null
            if (member.owner in sentinels) return member.owner
            return when (suffix) {
                "declaringClass", "className", "declaredClassName" -> member.owner
                "type", "returnType" -> member.result
                else -> parameterProjection.matchEntire(suffix)?.let { match ->
                    val index = match.groupValues[1].toIntOrNull()
                    when {
                        index != null -> member.parameters.getOrNull(index)
                        match.groupValues[2] == "first" -> member.parameters.firstOrNull()
                        match.groupValues[2] == "last" -> member.parameters.lastOrNull()
                        else -> member.parameters.singleOrNull()
                    }
                }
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
            if (value.endsWith(".superclass")) {
                val original = type(value.removeSuffix(".superclass")) ?: return null
                return if (original in sentinels) original else superclass(original)
            }
            classFinder.matchEntire(value)?.let {
                val id = it.groupValues[2]
                val direct = it.groupValues[1].isNotEmpty()
                val member = fingerprint(imports[id] ?: "$pkg.$id", it.groupValues[3], direct) ?: return null
                val index = it.groupValues[4].toIntOrNull()
                return if (index == null || member.owner in sentinels) member.owner else member.parameters.getOrNull(index)
            }
            wrappedClass.matchEntire(value)?.let { return string(it.groupValues[1].trim()) }
            load.matchEntire(value)?.let { return string(it.groupValues[1].trim()) }
            classToken.matchEntire(value)?.let {
                val name = it.groupValues[1]
                val outer = name.substringBefore('.')
                val imported = imports[outer]?.let { it + name.removePrefix(outer).replace('.', '$') }
                return when {
                    imported != null -> imported
                    name in builtins && name !in declaredTypes -> builtins[name]
                    '.' in name && name.first().isLowerCase() -> name
                    else -> null
                }
            }
            val suffix = value.substringAfterLast('.', "")
            if (projectionSuffix.matches(suffix)) {
                finder.matchEntire(value.substringBeforeLast('.'))?.let { return projection(queryBinding(it), suffix) }
            }
            valueProjection.matchEntire(value)?.let { match ->
                val base = match.groupValues[1]
                val bound = binding(base) ?: finder.matchEntire(base)?.let(::queryBinding) ?: return null
                return projection(bound, match.groupValues[2])
            }
            val root = value.substringBefore('.')
            val bound = binding(root) ?: return null
            if (value == root) return bound.type ?: bound.derived?.value
            if (value != "$root.$suffix") return null
            return if (projectionSuffix.matches(suffix)) projection(bound, suffix) else null
        }
        typeOf = ::type
        // A value that stands for several classes, or for classes plus call sites this scan
        // cannot resolve, keeps both when it is handed to another declaration's parameter.
        val candidatesOf: (String) -> List<String?>? = { expr ->
            val name = expr.trim().removeSuffix("!!")
            if (!simpleName.matches(name)) null
            else binding(name)?.let { bound ->
                val owners = bound.owners ?: return@let null
                when {
                    owners.isEmpty() -> listOf(null)
                    bound.partial -> owners + null
                    else -> owners
                }
            }
        }

        // `receiver?.let(::target)` hands the receiver to the target's first parameter. The
        // receiver is only known once its own assignment has been scanned, so these wait for the
        // scanner to reach them.
        val pendingReferences = if (collect == null) emptyList() else {
            collect.references?.findAll(code)?.map { Triple(it.range.first, it.groupValues[1], it.groupValues[2]) }
                ?.toList().orEmpty()
        }
        var referenceIndex = 0
        fun collectReferences(until: Int) {
            while (referenceIndex < pendingReferences.size && pendingReferences[referenceIndex].first <= until) {
                val (at, receiver, caller) = pendingReferences[referenceIndex++]
                offset = at
                collect?.collect(imports[caller] ?: "$pkg.$caller", listOf(receiver), ::type, candidatesOf)
            }
        }

        /** Translate a constructor predicate into a query, or null when it uses an unsupported shape. */
        fun constructorQuery(owner: String, selector: String, predicate: String): AuditConstructor? {
            var count: Int? = null
            var notSynthetic = false
            val paramTypes = mutableMapOf<Int, String>()
            for (raw in predicate.split("&&")) {
                val part = raw.trim()
                val index = parameterCount.matchEntire(part)?.let { it.groupValues[1].toInt() }
                val typed = if (index == null) parameterType.matchEntire(part) else null
                when {
                    part == "!it.isSynthetic" -> notSynthetic = true
                    index != null -> count = index
                    typed != null -> {
                        val at = typed.groupValues[1].ifEmpty { typed.groupValues[2] }.toInt()
                        paramTypes[at] = type(typed.groupValues[3]) ?: return null
                    }
                    else -> return null
                }
            }
            return AuditConstructor(owner, selector, count, notSynthetic, paramTypes)
        }

        fun reason(vararg exprs: String?): String? {
            for (raw in exprs) {
                val expr = raw?.trim() ?: continue
                if (expr == "javaClass" || expr.endsWith(".javaClass")) return "runtime-class"
                val origin = binding(expr.substringBefore('.'))?.source
                if (origin != null && (origin == "javaClass" || origin.endsWith(".javaClass"))) return "runtime-class"
                val root = expr.substringBefore('.')
                if (root in declaredParameters) {
                    val bound = binding(root)
                    return when {
                        bound?.owners.isNullOrEmpty() -> "unresolved-parameter"
                        bound?.partial == true -> "partial-parameter"
                        else -> null
                    }
                }
            }
            return null
        }

        // Restrict reachability to known version predicates. Only a direct, unconditional
        // return at the top of a taken branch can rule out the rest of its enclosing block.
        data class Block(val open: Int, val taken: Boolean?, var excluded: Boolean)
        val blocks = ArrayDeque<Block>().apply { addLast(Block(0, null, false)) }
        var previousBranch: Pair<Int, Boolean>? = null
        for (event in pattern.findAll(code)) {
            val start = event.range.first
            val end = event.range.last + 1
            offset = start
            collectReferences(start)
            when (event.value) {
                "{" -> {
                    val prefix = code.substring(maxOf(0, start - 200), start)
                    val predicate = ifBlock.find(prefix)?.groupValues?.get(1)
                    val taken = if (predicate != null) condition(predicate.trim()) else previousBranch?.let { (end, active) ->
                        if (code.substring(end, start).trim() == "else") !active else null
                    }
                    val locals = mutableMapOf<String, Binding>()
                    if (!blocks.last().excluded) {
                        val loops = AuditLists.variables(
                            source, code, start,
                            { binding(it)?.items },
                            { id, direct -> dexMembers(imports[id] ?: "$pkg.$id", direct) },
                            ::condition,
                        )
                        for ((key, loop) in loops) {
                            val strings = loop.expressions.mapNotNull { names(it)?.singleOrNull() }
                            val classes = loop.expressions.mapNotNull(::type)
                            locals[key] = Binding(
                                names = strings.takeIf { it.isNotEmpty() && it.size == loop.expressions.size },
                                owners = classes.takeIf { it.isNotEmpty() && it.size == loop.expressions.size },
                                members = loop.members.takeIf { it.isNotEmpty() },
                            )
                        }
                        letReceiver.find(prefix)?.let { match ->
                            val resolved = Binding(type(match.groupValues[1].replace("?.", ".")))
                            AuditLists.lambdaParameters(code, start).forEach { locals[it] = resolved }
                        }
                        dexLetReceiver.find(prefix)?.let { match ->
                            val id = match.groupValues[2]
                            val direct = match.groupValues[1].isNotEmpty()
                            val resolved = Binding(member = lazy {
                                fingerprint(imports[id] ?: "$pkg.$id", "dexMethod", direct)
                            })
                            AuditLists.lambdaParameters(code, start).forEach { locals[it] = resolved }
                        }
                    }
                    blocks.addLast(Block(end, taken, blocks.last().excluded || taken == false))
                    scope.addLast(Frame(start, locals))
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
                val query = finder.matchEntire(rhs.substringBefore(".apply").substringBefore(".also")
                    .substringBefore(".requireHookable()").trim())
                val inline = constructorSelection.find(rhs)
                val selection = inline ?: constructorSelection.matchAt(code, end + rhs.length)
                val head = if (inline != null) rhs.substring(0, inline.range.first).trim() else rhs
                val brace = if (inline != null) end + inline.range.last else selection?.range?.last ?: -1
                val parent = binding(rhs.substringBefore('.'))
                val suffix = rhs.substringAfter('.', "").substringBefore(".requireSubtypeOf(")
                val array = simpleArray.matchEntire(rhs)
                scope.last().entries[key] = when {
                    event.value.startsWith("var") -> Binding()
                    instagramProbe.matches(rhs) || versionCheck.matches(rhs) -> Binding(flag = condition(rhs))
                    array != null -> Binding(spread = array.groupValues[1].split(',').filter { it.isNotBlank() }.map(::type))
                    listCall.matches(rhs.substringBefore('(') + "(") ->
                        Binding(items = AuditLists.items(source, code, end))
                    parent != null && projectionSuffix.matches(suffix) ->
                        Binding(derived = lazy { projection(parent, suffix) }, partial = parent.partial)
                    conditional.matchEntire(rhs) != null -> Binding(names = names(rhs))
                    query != null -> queryBinding(query)
                    selection != null -> Binding(member = lazy {
                        val owner = type(head) ?: return@lazy null
                        if (owner in sentinels) return@lazy sentinel(owner)
                        val predicate = balancedBlock(code, brace) ?: return@lazy null
                        constructorQuery(owner, selection.groupValues[1], predicate)
                            ?.let { constructor(it) }
                    })
                    classFinder.matches(rhs) -> Binding(derived = lazy { type(rhs) })
                    else -> binding(rhs) ?: Binding(type(rhs), source = rhs)
                }
                continue
            }
            if (collect != null && event.groups[3] != null) {
                val caller = event.groupValues[3]
                val prefix = code.substring(maxOf(0, start - 100), start)
                // Only an unqualified call, or one qualified by a type this source set declares,
                // names the declaration; `value.name(...)` may belong to an unrelated receiver.
                val qualifier = qualifierOf(code, start)
                if ((qualifier == null || qualifier in declaredTypes) &&
                    !declarationPrefix.containsMatchIn(prefix)
                ) {
                    collect.collect(imports[caller] ?: "$pkg.$caller", arguments(source, code, end), ::type, candidatesOf)
                }
                continue
            }
            val operation = event.groupValues[2]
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
            val isConstructor = kind.endsWith("Constructor")
            if (kind == "imdbMethod") {
                // The helper requires exactly one declared method by name, irrespective of arity.
                if (code.substring(0, start).endsWith("fun PatchExecutor.")) continue
                val cls = args?.getOrNull(0)?.let(::string)
                val method = args?.getOrNull(1)?.let(::string)
                val target = emit(AuditCall(origin, cls.orEmpty(), cls, kind, method, null, false))
                assignment.find(source.substring(0, start))?.let {
                    scope.last().entries[it.groupValues[1]] = Binding(member = lazyOf(target))
                }
                continue
            }
            val classCall = kind in loaders
            val first = args?.firstOrNull()
            val name = when {
                isConstructor -> "<init>"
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
            val arguments = args?.drop(if (isConstructor) 0 else 1)
            val params = when {
                arguments == null -> null
                arguments.none { it.startsWith("*") } -> arguments.map(::type)
                else -> arguments.singleOrNull()?.removePrefix("*")?.let {
                    if (it.endsWith(".parameterTypes")) binding(it.removeSuffix(".parameterTypes"))?.member?.value?.parameters
                    else binding(it)?.spread
                }
            }
            val owner = if (classCall) name else type(receiver)
            val alternatives = if (name == null && first != null) names(first) else null
            val owners = when {
                classCall -> alternatives
                owner != null -> null
                else -> binding(receiver)?.owners ?: load.matchEntire(receiver)?.let { names(it.groupValues[1].trim()) }
            }
            val optional = optionalPrefix.containsMatchIn(prefix)
            val unresolved = if (name == null || owner == null) {
                reason(if (owner == null) receiver else null, if (name == null) first else null)
            } else null
            val call = AuditCall(origin, receiver, owner, kind, name, params, optional, unresolved)
            // True when the receiver or the first argument came from a parameter that still has
            // call sites this scan could not resolve.
            val partialSource = collect == null && listOfNotNull(
                receiver.takeIf { it.isNotEmpty() },
                first,
            ).any { binding(it.substringBefore('.'))?.partial == true }
            var recorded = false
            val result = when {
                collect != null -> if (classCall) null else emit(call)
                classCall && alternatives != null -> {
                    alternatives.forEach { emit(call.copy(owner = it, name = it, reason = null)) }
                    null
                }
                owners != null && name != null ->
                    owners.map { emit(call.copy(owner = it, reason = null)) }.singleOrNull()
                alternatives != null && owner != null -> alternatives.map { emit(call.copy(name = it, reason = null)) }.singleOrNull()
                else -> {
                    recorded = true
                    emit(call)
                }
            }
            // A parameter with unresolved call sites stays visible next to its verified candidates,
            // however the owner or the name was resolved.
            if (partialSource && !(recorded && call.reason == "partial-parameter")) {
                emit(call.copy(owner = null, reason = "partial-parameter"))
            }
            val caught = caughtAssignment.find(prefix)?.groupValues?.get(1)
            // A val that already carries a precise member or projection must not be replaced by
            // the type of the inner call that produced it.
            val precise = assigned?.let { scope.last().entries[it] }?.let { it.member != null || it.derived != null || it.members != null }
            if (assigned != null && precise != true) {
                scope.last().entries[assigned] = if (classCall) Binding(name ?: alternatives?.singleOrNull(), owners = alternatives)
                else Binding(member = lazyOf(result), partial = partialSource)
            } else if (caught != null && scope.size >= 2 && catchResult.containsMatchIn(source.substring(end, minOf(end + 260, source.length)))) {
                scope[scope.lastIndex - 1].entries[caught] = if (classCall) Binding(name ?: alternatives?.singleOrNull(), owners = alternatives)
                else Binding(member = lazyOf(result), partial = partialSource)
            }
        }
        collectReferences(code.length)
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
        private const val MAX_PROPAGATION_ROUNDS = 4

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

        /** Sentinels that stand for a member the audit deliberately does not verify. */
        val excluded = AuditMember("<version-excluded>", "<version-excluded>")
        val appExcluded = AuditMember("<app-excluded>", "<app-excluded>")
        val skipped = AuditMember("<skip-test>", "<skip-test>")
        val sentinels = setOf(excluded.owner, appExcluded.owner, skipped.owner)
        fun sentinel(owner: String) = when (owner) {
            appExcluded.owner -> appExcluded
            skipped.owner -> skipped
            else -> excluded
        }

        private fun mask(source: String) = tokens.replace(source) { it.value.replace(nonNewline, " ") }
        private val declarationPrefix = Regex("""\b(?:class|fun)\s+(?:\w+\.)?$""")
        private val simpleName = Regex("""\w+""")

        /** The receiver written before the call at [start], or null for an unqualified call. */
        private fun qualifierOf(code: String, start: Int): String? {
            if (start <= 0) return null
            var end = start
            if (code[start - 1] == ':') end = start - 1
            if (end <= 0 || code[end - 1] != '.') return if (end == start) null else ""
            var index = end - 2
            while (index >= 0 && (code[index].isJavaIdentifierPart() || code[index] == '.')) index--
            return code.substring(index + 1, end - 1).substringAfterLast('.')
        }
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
            "Collection" to "java.util.Collection", "Iterator" to "java.util.Iterator",
            "ArrayList" to "java.util.ArrayList", "LinkedList" to "java.util.LinkedList",
            "HashMap" to "java.util.HashMap", "HashSet" to "java.util.HashSet",
            "LinkedHashMap" to "java.util.LinkedHashMap", "LinkedHashSet" to "java.util.LinkedHashSet",
            "TreeMap" to "java.util.TreeMap", "TreeSet" to "java.util.TreeSet",
            "Collections" to "java.util.Collections", "Arrays" to "java.util.Arrays",
            "Objects" to "java.util.Objects", "Optional" to "java.util.Optional",
            "StringBuilder" to "java.lang.StringBuilder", "StringBuffer" to "java.lang.StringBuffer",
            "Thread" to "java.lang.Thread", "Runnable" to "java.lang.Runnable",
            "Number" to "java.lang.Number", "Comparable" to "java.lang.Comparable",
            "Exception" to "java.lang.Exception", "RuntimeException" to "java.lang.RuntimeException",
        )
        // A type this file declares itself always wins over a platform default of the same name.
        private val typeDeclaration = Regex(
            """(?m)^[ \t]*(?:(?:private|internal|public|open|abstract|sealed|data|inner|value|expect|actual) )*""" +
                """(?:class|interface|object|typealias)\s+(\w+)"""
        )
        private val primitives = mapOf(
            "Integer.TYPE" to "int", "Long.TYPE" to "long", "Boolean.TYPE" to "boolean",
            "Double.TYPE" to "double", "Byte.TYPE" to "byte", "Character.TYPE" to "char",
            "Short.TYPE" to "short", "Float.TYPE" to "float",
        )
        private val listCall = Regex("""(?:listOf|sequenceOf|setOf|arrayOf)\s*\(""")
        private val simpleArray = Regex("""arrayOf\(([^()]*)\)""")
        private val parameterProjection = Regex("""parameterTypes(?:\[(\d+)]|\.(first|last|single)\(\))""")
        private val projectionSuffix = Regex("""declaringClass|returnType|type|className|declaredClassName|parameterTypes(?:\[(\d+)]|\.(?:first|last|single)\(\))""")
        private val memberProjection = Regex("""(\w+)\.(?:declaredClassName|className|declaringClass)""")
        private val descriptorChain = Regex("""(.+)\.removePrefix\("L"\)\.removeSuffix\(";"\)\.replace\('/', '\.'\)""")
        private val parameterCount = Regex("""it\.parameterCount\s*==\s*(\d+)""")
        private val parameterType = Regex("""it\.parameterTypes(?:\.getOrNull\((\d+)\)|\[(\d+)])\s*==\s*(.+)""")
        private val tokens = Regex("""//[^\n]*|/\*[\s\S]*?\*/|""" +
            "\"\"\"[\\s\\S]*?\"\"\"|" + """"(?:\\.|[^"\\\n])*"|'(?:\\.|[^'\\\n])'""")
        private val quoted = Regex(""""((?:\\.|[^"\\])*)" """.trim())
        private val nonNewline = Regex("[^\n]")
        private val packageName = Regex("""(?m)^package\s+([\w.]+)""")
        private val importName = Regex("""(?m)^import\s+([\w.]+)(?: +as +(\w+))?""")
        private val sharedConstant = Regex("""(?m)^(?:internal |public )?const val (\w+)\s*=\s*"([^"\n]+)" """.trim())
        private val constant = Regex("""\bconst val (\w+)\s*=\s*"([^"\n]+)" """.trim())
        private val events = Regex("""[{}]|\b(?:val|var)\s+(\w+)(?:\s*:\s*(?:Constructor<\*>|Field|Method))?[ \t]*=[ \t]*|\b(imdbMethod|loadClass|forName|findClass|(?:IgxReflect|ThreadsReflect)\.(?:clazz|field|method)|getMethod|getField|getDeclaredMethod|getDeclaredField|getConstructor|getDeclaredConstructor)\s*\(""")
        private val wrappedClass = Regex("""(?:Igx|Threads)Reflect\.(?:clazz|classOrNull)\(\w+,\s*(.+)\)""")
        private val load = Regex("""(?:\w+\.)?(?:loadClass|forName|findClass)\s*\(([^()]*)\)""")
        private val classToken = Regex("""([\w.]+)::class\.java(?:PrimitiveType)?""")
        private val valueProjection = Regex("""(.+)\.(parameterTypes(?:\[(\d+)]|\.(?:first|last|single)\(\)))""")
        // A version-gated query cannot supply a receiver on this APK. Keep it distinct from an unknown type.
        private val ifBlock = Regex("""\bif\s*\(([^()]+)\)\s*$""")
        private val directReturn = Regex("""^(?:\s*val\s+\w+\s*=\s*[^{};\n]+\n)*\s*return\s+""")
        private val constructorSelection = Regex("""\s*\.declaredConstructors\.(single|singleOrNull|first)\s*\{""")
        private val checkedClass = Regex("""(?:checkNotNull|requireNotNull)\(([\w.]+)\)""")
        private val caughtAssignment = Regex("""\bval\s+(\w+)\s*=\s*runCatching\s*\{\s*(?:\w+\.)*$""")
        private val catchResult = Regex("""^[^{};\n]*?\)\s*}\s*\.(?:getOrNull\(\)|getOrElse\s*\{)""")
        private val letReceiver = Regex("""\b(\w+\??\.(?:returnType|type|declaringClass))\??\.let\s*$""")
        private val dexLetReceiver = Regex("""(::)?(\w+)\.dexMethod\??\.let\s*$""")
        private val instagramProbe = Regex("""(?:\w+\.)?isInstagram459""")
        private val versionCheck = Regex("""installedVersionName\s*==\s*(\w+|"[^"]+")""")
        private val classNameCheck = Regex("""([\w.]+)\.name\s*==\s*(\w+|"[^"]+")""")
        private val conditional = Regex("""if\s*\(([^()]+)\)\s*(\w+|"[^"]+")\s+else\s+(\w+|"[^"]+")""")
        private val quotedReceiver = Regex("""("[^"\n]+")\s*\.$""")
        private val classFinder = Regex(
            """(::)?(\w+)\.(clazz|declaredClass|dexMethod\.(?:className|declaredClassName|paramTypeNames\[(\d+)]))"""
        )
        private val finder = Regex(
            """(::)?(\w+)\.(method|constructor|field|dexMethod|dexField|memberOrNull|""" +
                """dexMethodList\.(?:single|singleOrNull)\(\)(?:\.toMethod\(\))?)"""
        )
        private val receiverAtEnd = Regex(
            """((?:checkNotNull|requireNotNull)\([\w.]+\)|""" +
                """\w+\.parameterTypes(?:\[\d+]|\.(?:first|last|single)\(\))|\w+(?:\.declaringClass)?\.superclass!!|""" +
                """(?:::)?\w+\.(?:method|constructor|field|dexMethod|dexField|memberOrNull)\.(?:returnType|declaringClass|type)|""" +
                """(?:Igx|Threads)Reflect\.clazz\(\w+,\s*(?:if\s*\(\w+\))?[^()]*\)|""" +
                """(?:\w+\.)?(?:loadClass|forName|findClass)\s*\([^()]*\)|[\w.]+::class\.java|""" +
                """\w+(?:\.(?:returnType|declaringClass|declaredClass|type|superclass|parameterTypes\[\d+]))?)\s*\??\.$"""
        )
        private val assignment = Regex("""\bval\s+(\w+)\s*=\s*(?:\w+\.)?$""")
        private val optionalPrefix = Regex("""runCatching\s*\{[^{}]*$""")
        private val declaredParameter = Regex("""(?m)^\s*(?:(?:private|internal|public|protected|open|override|abstract|final|suspend|inline|operator|infix|const|lateinit)\s+)*(?:fun|class)\s+(?:[\w.<>*?]+\.)?\w+\s*\(([^()]*)\)""")
        private val parameterName = Regex("""(\w+)\s*:""")

        private fun declaredParameterNames(code: String): Set<String> =
            declaredParameter.findAll(code).flatMap { match ->
                parameterName.findAll(match.groupValues[1]).map { it.groupValues[1] }
            }.toSet()

        /** The text of the `{ ... }` block whose opening brace sits at [open]. */
        private fun balancedBlock(code: String, open: Int): String? {
            if (open >= code.length || code[open] != '{') return null
            var depth = 0
            for (i in open until code.length) {
                when (code[i]) {
                    '{' -> depth++
                    '}' -> if (--depth == 0) return code.substring(open + 1, i).trim()
                }
            }
            return null
        }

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
        private val TEMPLATE = Regex("""(?<!\\)\$(?:[A-Za-z_]\w*|\{)""")
    }
}

package io.github.nexalloy

import org.junit.jupiter.api.Test
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Guards every `Proxy.newProxyInstance` call in production Kotlin sources against missing
 * `Object` method handling (`equals` / `hashCode`).
 *
 * Returning `null` for `equals(Object): boolean` or `hashCode(): int` from an `InvocationHandler`
 * crashes ART/JVM with `NullPointerException` during primitive unboxing (for example, on the first
 * Compose recomposition via `Intrinsics.areEqual(proxy, proxy)`).
 *
 * See `docs/REGRESSION_PLAYBOOK.md` ("Dynamic Proxy and Compose Hook Regression Checks").
 */
class ProxyHandlerAuditTest {

    @Test
    fun `every production Proxy_newProxyInstance handles equals and hashCode or delegates`() {
        val mainSrc = listOf(File("src/main/java"), File("app/src/main/java"))
            .firstOrNull { it.isDirectory }
            ?: error("Could not locate app/src/main/java from ${File("").absolutePath}")

        val files = mainSrc.walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .sortedBy { it.path }
            .toList()

        val violations = mutableListOf<String>()
        var checkedSites = 0

        for (file in files) {
            val source = file.readText()
            if (!source.contains("newProxyInstance")) continue
            val relative = file.relativeTo(mainSrc).path
            val sites = auditProxyHandlers(source, relative)
            checkedSites += sites.checkedCount
            violations += sites.violations
        }

        assertTrue(checkedSites > 0, "Expected at least one Proxy.newProxyInstance call in $mainSrc")
        assertEquals(
            emptyList(),
            violations,
            buildFailureReport(violations),
        )
    }

    @Test
    fun `scanner rejects handlers that omit equals, hashCode, or toString`() {
        val broken = """
            fun broken(loader: ClassLoader, iface: Class<*>) = Proxy.newProxyInstance(
                loader,
                arrayOf(iface),
            ) { _, method, _ ->
                if (method.name == "invoke") {
                    doWork()
                }
                null
            }

            fun missingToString(loader: ClassLoader, iface: Class<*>) = Proxy.newProxyInstance(
                loader,
                arrayOf(iface),
            ) { proxy, method, args ->
                when (method.name) {
                    "equals" -> proxy === args?.firstOrNull()
                    "hashCode" -> System.identityHashCode(proxy)
                    else -> null
                }
            }
        """.trimIndent()

        val result = auditProxyHandlers(broken, "Broken.kt")
        assertEquals(2, result.checkedCount)
        assertEquals(2, result.violations.size, "Expected both broken proxies to be flagged: $result")
        assertTrue(
            result.violations[0].contains("missing: equals, hashCode, toString"),
            "Expected exact missing methods in first violation: ${result.violations[0]}",
        )
        assertTrue(
            result.violations[1].contains("missing: toString"),
            "Expected exact missing toString in second violation: ${result.violations[1]}",
        )
        val report = buildFailureReport(result.violations)
        assertTrue(report.contains("docs/REGRESSION_PLAYBOOK.md"))
        assertTrue(report.contains("singletonOf()"))
        assertTrue(report.contains("default methods"))
    }

    @Test
    fun `scanner accepts explicit equals+hashCode, delegating wrappers, and named InvocationHandler`() {
        val good = """
            fun explicit(loader: ClassLoader, iface: Class<*>) = Proxy.newProxyInstance(
                loader,
                arrayOf(iface),
            ) { proxy, method, args ->
                when (method.name) {
                    "invoke" -> null
                    "equals" -> proxy === args?.firstOrNull()
                    "hashCode" -> System.identityHashCode(proxy)
                    "toString" -> "GoodProxy"
                    else -> null
                }
            }

            fun delegating(loader: ClassLoader, iface: Class<*>, target: Any) = Proxy.newProxyInstance(
                loader,
                arrayOf(iface),
            ) { _, method, args ->
                method.invoke(target, *args.orEmpty())
            }

            fun named(type: Class<*>): Any {
                val handler = InvocationHandler { proxy, method, args ->
                    when (method.name) {
                        "equals" -> proxy === args?.getOrNull(0)
                        "hashCode" -> System.identityHashCode(proxy)
                        "toString" -> "Named"
                        else -> false
                    }
                }
                return Proxy.newProxyInstance(type.classLoader, arrayOf(type), handler)
            }

            fun helperForwarded(loader: ClassLoader, iface: Class<*>) = Proxy.newProxyInstance(
                loader,
                arrayOf(iface),
            ) { proxy, method, args -> handleCallback(proxy, method, args) }

            private fun handleCallback(proxy: Any, method: Method, args: Array<Any?>?): Any? {
                if (method.declaringClass == Any::class.java) {
                    return when (method.name) {
                        "equals" -> proxy === args?.firstOrNull()
                        "hashCode" -> System.identityHashCode(proxy)
                        "toString" -> "HelperProxy"
                        else -> null
                    }
                }
                return null
            }
        """.trimIndent()

        val result = auditProxyHandlers(good, "Good.kt")
        assertEquals(4, result.checkedCount)
        assertEquals(emptyList(), result.violations)
    }

    internal data class AuditResult(
        val checkedCount: Int,
        val violations: List<String>,
    )

    internal fun auditProxyHandlers(source: String, label: String): AuditResult {
        val violations = mutableListOf<String>()
        var checked = 0
        val token = "newProxyInstance"
        var searchFrom = 0

        while (true) {
            val idx = source.indexOf(token, searchFrom)
            if (idx < 0) break
            searchFrom = idx + token.length

            if (isInsideCommentOrString(source, idx)) continue
            val openParen = skipWhitespace(source, idx + token.length)
            if (openParen >= source.length || source[openParen] != '(') continue

            val closeParen = findMatchingDelimiter(source, openParen, '(', ')') ?: continue
            checked++
            val line = source.substring(0, idx).count { it == '\n' } + 1

            val handlerBody = extractHandlerBody(source, openParen, closeParen)
            if (handlerBody == null) {
                violations += "$label:$line: could not resolve InvocationHandler body for newProxyInstance"
                continue
            }

            val missing = missingObjectMethods(handlerBody, source)
            if (missing.isNotEmpty()) {
                violations += "$label:$line: handler missing: ${missing.joinToString(", ")} " +
                    "(and does not delegate unmatched calls)"
            }
        }

        return AuditResult(checked, violations)
    }

    private fun buildFailureReport(violations: List<String>): String = buildString {
        appendLine("Proxy.newProxyInstance handlers must handle all Object methods (equals, hashCode, toString) or delegate unmatched calls:")
        for (violation in violations) {
            appendLine("  - $violation")
        }
        appendLine()
        appendLine("Recommended handler template:")
        appendLine("  \"equals\" -> proxy === args?.firstOrNull()")
        appendLine("  \"hashCode\" -> System.identityHashCode(proxy)")
        appendLine("  \"toString\" -> \"<DescriptiveProxyName>\"")
        appendLine()
        appendLine("Checklist:")
        appendLine("  1. Return host kotlin.Unit via classLoader.loadClass(\"kotlin.Unit\").singletonOf() for Function0/1/2<Unit>.")
        appendLine("  2. Check proxied host interfaces for Kotlin default methods (e.g. Compose Arrangement.Horizontal ()F spacing).")
        appendLine("  3. See docs/REGRESSION_PLAYBOOK.md (\"Dynamic Proxy and Compose Hook Regression Checks\").")
    }

    private fun extractHandlerBody(source: String, openParen: Int, closeParen: Int): String? {
        // 1. Trailing lambda: Proxy.newProxyInstance(loader, arrayOf(...)) { ... }
        val afterParen = skipWhitespace(source, closeParen + 1)
        if (afterParen < source.length && source[afterParen] == '{') {
            val closeBrace = findMatchingDelimiter(source, afterParen, '{', '}') ?: return null
            return source.substring(afterParen, closeBrace + 1)
        }

        // 2. Third argument inside parentheses: inline lambda, named val, or InvocationHandler class.
        val args = splitTopLevelArgs(source.substring(openParen + 1, closeParen))
        if (args.size < 3) return null
        val thirdArg = args[2].trim()
        if (thirdArg.startsWith("{") && thirdArg.endsWith("}")) {
            return thirdArg
        }

        // Class instantiation: FooHandler(...)
        val className = Regex("""^([A-Z][A-Za-z0-9_]*)\s*\(""").find(thirdArg)?.groupValues?.get(1)
        if (className != null) {
            val classDecl = Regex("""\bclass\s+$className\b""").find(source)
            if (classDecl != null) {
                val braceStart = source.indexOf('{', classDecl.range.last)
                if (braceStart >= 0) {
                    val braceEnd = findMatchingDelimiter(source, braceStart, '{', '}') ?: return null
                    return source.substring(braceStart, braceEnd + 1)
                }
            }
        }

        // Named handler variable: val handler = InvocationHandler { ... }
        val varName = Regex("""^([a-zA-Z_][A-Za-z0-9_]*)$""").find(thirdArg)?.groupValues?.get(1)
        if (varName != null) {
            val declPattern = Regex("""\b(?:val|var)\s+$varName\b[^=\n]*=\s*(?:InvocationHandler\s*)?""")
            val matches = declPattern.findAll(source.substring(0, openParen)).toList()
            val decl = matches.lastOrNull()
            if (decl != null) {
                val bodyStart = skipWhitespace(source, decl.range.last + 1)
                if (bodyStart < source.length && source[bodyStart] == '{') {
                    val bodyEnd = findMatchingDelimiter(source, bodyStart, '{', '}') ?: return null
                    return source.substring(bodyStart, bodyEnd + 1)
                }
            }
        }

        return null
    }

    private fun missingObjectMethods(handlerBody: String, source: String, depth: Int = 0): List<String> {
        // Delegating wrappers (e.g. `method.invoke(target, ...)` or `invokeHost(method, target, ...)`)
        // forward Object methods directly to the wrapped host object.
        if (Regex("""\b(?:method|emit)\.invoke\s*\(|\binvokeHost\s*\(\s*(?:method|emit)\b""")
                .containsMatchIn(handlerBody)
        ) {
            return emptyList()
        }

        val hasEquals = handlerBody.contains("\"equals\"")
        val hasHashCode = handlerBody.contains("\"hashCode\"")
        val hasToString = handlerBody.contains("\"toString\"") ||
            Regex("""\belse\s*->\s*"""").containsMatchIn(handlerBody)
        val missing = buildList {
            if (!hasEquals) add("equals")
            if (!hasHashCode) add("hashCode")
            if (!hasToString) add("toString")
        }
        if (missing.isEmpty()) return emptyList()

        // Single-call forwarding lambda: `{ proxy, method, args -> handleCallback(proxy, method, args) }`
        if (depth == 0) {
            val forwardedName = Regex("""->\s*([a-zA-Z_][A-Za-z0-9_]*)\s*\(""")
                .find(handlerBody)
                ?.groupValues
                ?.get(1)
            if (forwardedName != null) {
                val helperBody = extractFunctionBody(source, forwardedName)
                if (helperBody != null) {
                    return missingObjectMethods(helperBody, source, depth + 1)
                }
            }
        }
        return missing
    }

    private fun extractFunctionBody(source: String, functionName: String): String? {
        val decl = Regex("""\bfun\s+$functionName\s*\(""").find(source) ?: return null
        val paramEnd = findMatchingDelimiter(source, decl.range.last, '(', ')') ?: return null
        val braceStart = source.indexOf('{', paramEnd + 1)
        if (braceStart < 0) return null
        val braceEnd = findMatchingDelimiter(source, braceStart, '{', '}') ?: return null
        return source.substring(braceStart, braceEnd + 1)
    }

    private fun splitTopLevelArgs(argList: String): List<String> {
        val result = mutableListOf<String>()
        var parenDepth = 0
        var braceDepth = 0
        var bracketDepth = 0
        var start = 0
        var i = 0
        while (i < argList.length) {
            val c = argList[i]
            when {
                c == '"' -> i = skipString(argList, i)
                c == '/' && i + 1 < argList.length && argList[i + 1] == '/' -> i = skipLineComment(argList, i)
                c == '/' && i + 1 < argList.length && argList[i + 1] == '*' -> i = skipBlockComment(argList, i)
                c == '(' -> parenDepth++
                c == ')' -> parenDepth--
                c == '{' -> braceDepth++
                c == '}' -> braceDepth--
                c == '[' -> bracketDepth++
                c == ']' -> bracketDepth--
                c == ',' && parenDepth == 0 && braceDepth == 0 && bracketDepth == 0 -> {
                    result += argList.substring(start, i)
                    start = i + 1
                }
            }
            i++
        }
        val tail = argList.substring(start).trim()
        if (tail.isNotEmpty()) result += tail
        return result
    }

    private fun findMatchingDelimiter(source: String, openIndex: Int, open: Char, close: Char): Int? {
        var depth = 0
        var i = openIndex
        while (i < source.length) {
            val c = source[i]
            when {
                c == '"' -> i = skipString(source, i)
                c == '/' && i + 1 < source.length && source[i + 1] == '/' -> i = skipLineComment(source, i)
                c == '/' && i + 1 < source.length && source[i + 1] == '*' -> i = skipBlockComment(source, i)
                c == open -> depth++
                c == close -> {
                    depth--
                    if (depth == 0) return i
                }
            }
            i++
        }
        return null
    }

    private fun isInsideCommentOrString(source: String, targetIndex: Int): Boolean {
        var i = 0
        while (i < targetIndex && i < source.length) {
            val c = source[i]
            when {
                c == '"' -> {
                    val end = skipString(source, i)
                    if (targetIndex <= end) return true
                    i = end
                }
                c == '/' && i + 1 < source.length && source[i + 1] == '/' -> {
                    val end = skipLineComment(source, i)
                    if (targetIndex <= end) return true
                    i = end
                }
                c == '/' && i + 1 < source.length && source[i + 1] == '*' -> {
                    val end = skipBlockComment(source, i)
                    if (targetIndex <= end) return true
                    i = end
                }
            }
            i++
        }
        return false
    }

    private fun skipWhitespace(source: String, start: Int): Int {
        var i = start
        while (i < source.length && source[i].isWhitespace()) i++
        return i
    }

    private fun skipString(source: String, quoteIndex: Int): Int {
        if (source.startsWith("\"\"\"", quoteIndex)) {
            val end = source.indexOf("\"\"\"", quoteIndex + 3)
            return if (end >= 0) end + 2 else source.length - 1
        }
        var i = quoteIndex + 1
        while (i < source.length) {
            if (source[i] == '\\') {
                i += 2
                continue
            }
            if (source[i] == '"') return i
            i++
        }
        return source.length - 1
    }

    private fun skipLineComment(source: String, start: Int): Int {
        val nl = source.indexOf('\n', start + 2)
        return if (nl >= 0) nl else source.length - 1
    }

    private fun skipBlockComment(source: String, start: Int): Int {
        val end = source.indexOf("*/", start + 2)
        return if (end >= 0) end + 1 else source.length - 1
    }
}

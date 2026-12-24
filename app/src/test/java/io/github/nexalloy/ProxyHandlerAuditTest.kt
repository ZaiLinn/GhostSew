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
            "Proxy.newProxyInstance handlers missing Object equals/hashCode handling:\n" +
                violations.joinToString("\n"),
        )
    }

    @Test
    fun `scanner rejects handlers that omit equals or hashCode`() {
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
        """.trimIndent()

        val result = auditProxyHandlers(broken, "Broken.kt")
        assertEquals(1, result.checkedCount)
        assertEquals(1, result.violations.size, "Expected broken proxy to be flagged: $result")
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

            if (!handlesObjectMethods(handlerBody, source)) {
                violations += "$label:$line: handler does not handle equals/hashCode or delegate unmatched calls"
            }
        }

        return AuditResult(checked, violations)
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

    private fun handlesObjectMethods(handlerBody: String, source: String, depth: Int = 0): Boolean {
        val hasExplicitEqualsAndHashCode =
            handlerBody.contains("\"equals\"") && handlerBody.contains("\"hashCode\"")
        if (hasExplicitEqualsAndHashCode) return true

        // Delegating wrappers (e.g. `method.invoke(target, ...)` or `invokeHost(method, target, ...)`)
        // forward Object methods directly to the wrapped host object.
        if (Regex("""\b(?:method|emit)\.invoke\s*\(|\binvokeHost\s*\(\s*(?:method|emit)\b""")
                .containsMatchIn(handlerBody)
        ) {
            return true
        }

        // Single-call forwarding lambda: `{ proxy, method, args -> handleCallback(proxy, method, args) }`
        if (depth == 0) {
            val forwardedName = Regex("""->\s*([a-zA-Z_][A-Za-z0-9_]*)\s*\(""")
                .find(handlerBody)
                ?.groupValues
                ?.get(1)
            if (forwardedName != null) {
                val helperBody = extractFunctionBody(source, forwardedName)
                if (helperBody != null && handlesObjectMethods(helperBody, source, depth + 1)) {
                    return true
                }
            }
        }
        return false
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

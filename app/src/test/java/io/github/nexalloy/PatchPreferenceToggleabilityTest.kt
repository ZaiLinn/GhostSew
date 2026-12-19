package io.github.nexalloy

import org.junit.jupiter.api.Test
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.Path
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Guards the contract between a patch that registers a preference and the patch toggle.
 *
 * `PatchExecutor` decides whether to run a patch body with
 * `if (patch.isToggleable) patchPreferences.getBoolean(patch.name, patch.use) else patch.use`,
 * and `isToggleable` is false for a blank name or an `<...>` name. `SettingsSchema` also drops
 * non-toggleable patches from the patch list. A top-level patch that registers a user-facing
 * preference but is not toggleable therefore runs unconditionally and is invisible in the
 * patch list, even though its switch is still shown in the settings screen.
 *
 * This test reads the patch sources and enforces:
 *
 * > A top-level `patch(...) { ... }` whose body registers a preference must pass a non-blank
 * > name that does not start with `<`.
 *
 * "Top-level" means the patch identifier appears in one of the `*Patches` registries that
 * `appPatchConfigurations` exposes. Dependency helpers are deliberately exempt: they are
 * pulled in by a named parent through `dependsOn`, they add their preferences to the parent's
 * settings screen, and naming them would put a duplicate entry in the patch list. The handful
 * of top-level patches that legitimately keep an `<...>` name while registering a preference
 * are listed in [INFRASTRUCTURE_PATCHES_WITH_PREFERENCES].
 *
 * The second test is a shrinking inventory of preference-registering patches with no test.
 */
class PatchPreferenceToggleabilityTest {

    private val sourceRoot = Path("src/main/java/io/github/nexalloy")
    private val testRoot = Path("src/test/java")

    @Test
    fun `top-level patches that register a preference are toggleable`() {
        val calls = scanPatches()
        val registry = registryIdentifiers()
        assertTrue(
            registry.isNotEmpty(),
            "No `*Patches` registries were found under src/main/java/io/github/nexalloy; " +
                "the scanner is broken, so this gate would pass without checking anything."
        )

        val violations = calls.filter { call ->
            call.identifier != null &&
                call.identifier in registry &&
                call.registersPreference &&
                !call.isToggleable &&
                call.identifier !in INFRASTRUCTURE_PATCHES_WITH_PREFERENCES
        }

        // A broken preference marker list would make every patch look preference-free.
        assertTrue(
            calls.any { it.identifier in registry && it.registersPreference },
            "No top-level patch was seen registering a preference; the marker list is broken."
        )

        assertTrue(
            violations.isEmpty(),
            buildString {
                appendLine(
                    "${violations.size} top-level patch(es) register a user-facing preference " +
                        "but are not toggleable:"
                )
                violations.sortedBy { it.origin }.forEach { call ->
                    appendLine()
                    appendLine("  ${call.origin}  ${call.identifier}")
                    if (call.name == null) {
                        appendLine(
                            "      has no name argument, so PatchExecutor ignores the stored " +
                                "preference and always runs it, and SettingsSchema hides it."
                        )
                        appendLine(
                            "      Fix: pass a user-facing name, " +
                                "e.g. patch(name = \"...\", description = \"...\") { ... }."
                        )
                    } else {
                        appendLine(
                            "      uses the infrastructure name \"${call.name}\", which makes " +
                                "it always-on and keeps it out of the patch list."
                        )
                        appendLine(
                            "      Fix: give it a user-facing name, or, if the preference is " +
                                "genuinely infrastructure, add the patch to " +
                                "INFRASTRUCTURE_PATCHES_WITH_PREFERENCES in this test."
                        )
                    }
                }
            }
        )
    }

    /**
     * Counts preference-registering patches that no test mentions, and ratchets the number.
     *
     * "Covered" is deliberately cheap: a patch counts if some other file under
     * `src/test/java` mentions one of the `morphe_...` settings keys its body registers, or
     * its Kotlin `val` name. That is not behavioural coverage, but it is an honest, stable
     * signal that somebody thought about the patch, and it shrinks as real tests are added.
     *
     * The ratchet is scoped to patches that register a preference: the full registered set
     * would put the constant in the hundreds (most patches are pure hook wiring), which is a
     * number nobody would ever drive down. The preference subset is the behaviour a user can
     * actually observe, so it is the meaningful set to shrink.
     */
    @Test
    fun `preference-registering patches without a test stay at the ratchet`() {
        val calls = scanPatches()
        val byName = calls.filter { it.name != null }.groupBy { it.name!! }
        val testText = testSources()
        val registered = appPatchConfigurations.flatMap { info ->
            info.patches.map { info.appName to it }
        }

        // Guards the scanner: if the registry regex stops matching a registry, the ratchet
        // would silently shrink instead of failing.
        assertEquals(
            registered.size,
            registryEntries().size,
            "The static registry scan and appPatchConfigurations disagree; the scanner is " +
                "missing a `*Patches` registry."
        )

        fun isCovered(name: String): Boolean =
            byName[name].orEmpty().any { call ->
                call.preferenceKeys.any { it in testText } ||
                    (call.identifier != null && containsWord(testText, call.identifier))
            }

        val preferencePatches = registered.filter { (_, patch) ->
            byName[patch.name].orEmpty().any { it.registersPreference }
        }
        val uncovered = preferencePatches.filter { (_, patch) -> !isCovered(patch.name) }

        println(
            "patch audit: ${calls.size} patch( calls; ${registered.size} registered, " +
                "${preferencePatches.size} register a preference, " +
                "${uncovered.size} of those have no test"
        )
        if (uncovered.isNotEmpty()) {
            println(
                "patch audit: no test mentions: " +
                    uncovered.joinToString { (app, patch) -> "$app/${patch.name}" }
            )
        }

        assertEquals(
            UNCOVERED_PREFERENCE_PATCHES,
            uncovered.size,
            buildString {
                appendLine(
                    "Preference-registering patches without a test changed from " +
                        "$UNCOVERED_PREFERENCE_PATCHES to ${uncovered.size}."
                )
                appendLine(
                    "This ratchet may only go down. If you added a patch, add a test under " +
                        "app/src/test/java that mentions its \"morphe_...\" settings key or its " +
                        "Kotlin val name. If you removed one, or added a test, lower " +
                        "UNCOVERED_PREFERENCE_PATCHES to ${uncovered.size}."
                )
                if (uncovered.isNotEmpty()) {
                    appendLine("Uncovered:")
                    uncovered.sortedBy { (_, patch) -> patch.name }.forEach { (app, patch) ->
                        appendLine("  $app/${patch.name}")
                    }
                }
            }
        )
    }

    // region Scanning

    private data class PatchCall(
        val origin: String,
        val identifier: String?,
        val name: String?,
        val registersPreference: Boolean,
        val preferenceKeys: Set<String>,
    ) {
        /** Mirrors [Patch.isToggleable]. */
        val isToggleable: Boolean
            get() = !name.isNullOrBlank() && !name.startsWith("<")
    }

    private fun productionFiles(): List<Path> =
        listOf("morphe", "revanced").flatMap { subdirectory ->
            Files.walk(sourceRoot.resolve(subdirectory)).use { stream ->
                stream.filter { Files.isRegularFile(it) && it.fileName.toString().endsWith(".kt") }
                    .toList()
            }
        }.sortedBy { it.toString() }

    private fun scanPatches(): List<PatchCall> {
        val calls = mutableListOf<PatchCall>()
        for (path in productionFiles()) {
            val text = Files.readString(path)
            val relative = path.toString().removePrefix("$sourceRoot/")
            val masked = mask(text, blankStrings = true)
            // Comments blanked but string literals kept: the name and the settings keys are
            // literals, and a commented-out `name = "..."` must not count as a real name.
            val commentFree = mask(text, blankStrings = false)
            for (match in PATCH_CALL.findAll(masked)) {
                val open = match.range.last
                val close = matchingDelimiter(masked, open) ?: continue
                var bodyStart = close + 1
                while (bodyStart < masked.length && masked[bodyStart].isWhitespace()) bodyStart++
                if (bodyStart >= masked.length || masked[bodyStart] != '{') continue
                val bodyEnd = matchingDelimiter(masked, bodyStart) ?: continue

                val args = commentFree.substring(open + 1, close)
                // Strings are blanked here so a preference name inside a JS snippet or a log
                // message cannot be mistaken for a registration.
                val body = masked.substring(bodyStart, bodyEnd + 1)
                val rawBody = commentFree.substring(bodyStart, bodyEnd + 1)

                calls += PatchCall(
                    origin = "$relative:${lineOf(text, match.range.first)}",
                    identifier = declarationName(masked, match.range.first),
                    name = patchName(args),
                    registersPreference = PREFERENCE_MARKERS.any { it in body },
                    preferenceKeys = PREFERENCE_KEY.findAll(rawBody).map { it.groupValues[1] }.toSet(),
                )
            }
        }
        return calls
    }

    /**
     * The registry is what `appPatchConfigurations` passes to `PatchExecutor`, so membership
     * is what "top-level patch" means here. `RedditPatches` is `existingRedditPatches +
     * redditVersionPatches`; both halves are `*Patches` arrays of their own, so they are
     * picked up without evaluating the concatenation.
     */
    private fun registryIdentifiers(): Set<String> = registryEntries().toSet()

    /** Registry entries in source order, including the same patch registered by two hosts. */
    private fun registryEntries(): List<String> {
        val entries = mutableListOf<String>()
        for (path in productionFiles()) {
            val masked = mask(Files.readString(path), blankStrings = true)
            for (match in REGISTRY.findAll(masked)) {
                if (match.groups["registry"]?.value in UNREGISTERED_REGISTRIES) continue
                val open = match.range.last
                val close = matchingDelimiter(masked, open) ?: continue
                entries += IDENTIFIER.findAll(masked.substring(open + 1, close))
                    .map { it.value }
                    .toList()
            }
        }
        return entries
    }

    /**
     * The `val`/`fun` name a `patch(...)` call is assigned to, if it is a direct declaration.
     *
     * Factory calls (`val X = somePatchFactory(...)`) have no identifier here; their names are
     * required parameters of the factory, so they cannot be blank by construction.
     */
    private fun declarationName(masked: String, patchIndex: Int): String? {
        val before = masked.substring(maxOf(0, patchIndex - 800), patchIndex)
        VAL_DECLARATION.find(before)?.let { return it.groupValues[1] }
        FUN_DECLARATION.find(before)?.let { return it.groupValues[1] }
        return null
    }

    /**
     * The patch name, whether passed as `name = "..."` or as the first positional argument.
     *
     * Returns null when there is no literal name. A dynamic `name =` expression is also
     * reported as null because it cannot be proven non-blank; keep patch names as literals so
     * this gate can see them.
     */
    private fun patchName(args: String): String? {
        NAMED_NAME.find(args)?.let { return it.groupValues[1] }
        val trimmed = args.trimStart()
        if (!trimmed.startsWith("\"")) return null
        val end = skipQuoted(trimmed, 0)
        return if (end in 2..trimmed.length) trimmed.substring(1, end - 1) else null
    }

    /** Test sources with comments blanked, but string literals intact: keys live in strings. */
    private fun testSources(): String =
        Files.walk(testRoot).use { stream ->
            stream.filter { Files.isRegularFile(it) && it.fileName.toString().endsWith(".kt") }
                // This audit names patches in its exemption list; it is not a behavioural test.
                .filter { it.fileName.toString() != THIS_FILE }
                .sorted()
                .map { mask(Files.readString(it), blankStrings = false) }
                .toList()
        }.joinToString("\n")

    private fun containsWord(text: String, word: String): Boolean =
        Regex("""\b${Regex.escape(word)}\b""").containsMatchIn(text)

    private fun lineOf(text: String, index: Int): Int =
        text.take(index).count { it == '\n' } + 1

    // endregion

    // region Lexing

    /**
     * Blanks comments (and optionally string literals) while keeping every newline, so offsets
     * and line numbers still line up with the original source.
     *
     * Patch bodies are full of Kotlin, JavaScript in raw strings, and URLs in descriptions, so
     * a naive `//[^\n]*` would truncate `"https://..."` and desynchronise the brace scan.
     * Quotes and templates are skipped by the same scanner that finds their end.
     */
    private fun mask(text: String, blankStrings: Boolean): String {
        val out = StringBuilder(text)
        var i = 0
        while (i < text.length) {
            when {
                text.startsWith("//", i) -> {
                    while (i < text.length && text[i] != '\n') {
                        out.setCharAt(i, ' ')
                        i++
                    }
                }

                text.startsWith("/*", i) -> {
                    var depth = 1
                    out.setCharAt(i, ' ')
                    out.setCharAt(i + 1, ' ')
                    i += 2
                    while (i < text.length && depth > 0) {
                        when {
                            text.startsWith("/*", i) -> {
                                depth++
                                out.setCharAt(i, ' ')
                                out.setCharAt(i + 1, ' ')
                                i += 2
                            }

                            text.startsWith("*/", i) -> {
                                depth--
                                out.setCharAt(i, ' ')
                                out.setCharAt(i + 1, ' ')
                                i += 2
                            }

                            else -> {
                                if (text[i] != '\n') out.setCharAt(i, ' ')
                                i++
                            }
                        }
                    }
                }

                text[i] == '"' -> {
                    val end = skipQuoted(text, i)
                    if (blankStrings) blank(out, text, i, end)
                    i = end
                }

                text[i] == '\'' -> {
                    val end = skipChar(text, i)
                    if (blankStrings) blank(out, text, i, end)
                    i = end
                }

                else -> i++
            }
        }
        return out.toString()
    }

    private fun blank(out: StringBuilder, text: String, from: Int, until: Int) {
        for (j in from until minOf(until, text.length)) {
            if (text[j] != '\n') out.setCharAt(j, ' ')
        }
    }

    /** Index just past the closing quote of the literal starting at [start]. */
    private fun skipQuoted(text: String, start: Int): Int {
        if (text.startsWith("\"\"\"", start)) {
            var i = start + 3
            while (i < text.length) {
                if (text.startsWith("\"\"\"", i)) return i + 3
                i++
            }
            return text.length
        }
        var i = start + 1
        while (i < text.length) {
            when (text[i]) {
                '\\' -> i += 2
                '"' -> return i + 1
                '$' -> i = if (i + 1 < text.length && text[i + 1] == '{') {
                    skipTemplate(text, i + 2)
                } else {
                    i + 1
                }

                else -> i++
            }
        }
        return text.length
    }

    /** Index just past the `}` closing a `${...}` template whose body starts at [start]. */
    private fun skipTemplate(text: String, start: Int): Int {
        var depth = 1
        var i = start
        while (i < text.length) {
            when (text[i]) {
                '{' -> {
                    depth++
                    i++
                }

                '}' -> {
                    depth--
                    i++
                    if (depth == 0) return i
                }

                '"' -> i = skipQuoted(text, i)
                '\'' -> i = skipChar(text, i)
                else -> i++
            }
        }
        return text.length
    }

    /** Index just past the closing quote of the character literal starting at [start]. */
    private fun skipChar(text: String, start: Int): Int {
        var i = start + 1
        while (i < text.length) {
            when (text[i]) {
                '\\' -> i += 2
                '\'' -> return i + 1
                '\n' -> return i
                else -> i++
            }
        }
        return text.length
    }

    /** Index of the delimiter matching the one at [openIndex], on already-masked text. */
    private fun matchingDelimiter(masked: String, openIndex: Int): Int? {
        val open = masked[openIndex]
        val close = when (open) {
            '(' -> ')'
            '{' -> '}'
            else -> return null
        }
        var depth = 0
        for (i in openIndex until masked.length) {
            when (masked[i]) {
                open -> depth++
                close -> {
                    depth--
                    if (depth == 0) return i
                }
            }
        }
        return null
    }

    // endregion

    private companion object {
        const val THIS_FILE = "PatchPreferenceToggleabilityTest.kt"

        /**
         * The number of preference-registering patches that no test mentions. May only go
         * down: raise it in the same commit that adds a patch, and lower it when a test is
         * added. Scoped to the preference subset (see the test docs) because the full set is
         * in the hundreds and would never shrink.
         */
        const val UNCOVERED_PREFERENCE_PATCHES = 132

        /**
         * Registries whose source is kept but which are deliberately absent from
         * appPatchConfigurations. They are not "top-level patches" by this file's
         * definition, so their entries must not be counted as registered.
         */
        val UNREGISTERED_REGISTRIES = emptySet<String>()

        /**
         * Top-level patches that legitimately keep an `<...>` name while registering a
         * preference. `<...>` is the project's "infrastructure / always-on" marker, so each
         * entry must be a patch whose preferences are the settings screen itself or an option
         * of a fix that must always run. Do not add a feature toggle here.
         */
        val INFRASTRUCTURE_PATCHES_WITH_PREFERENCES = setOf(
            // Builds the in-app settings screen and the preferences every other patch adds to it.
            "SettingsHook",
            // Always-on swipe-back fix; its switch is a sub-option of the fix, not the patch.
            "fixBackToExitGesturePatch",
        )

        /**
         * Every preference type in io.github.nexalloy.morphe.shared.misc.settings.preference
         * plus the screen method patches use to add them.
         */
        val PREFERENCE_MARKERS = listOf(
            "addPreferences(",
            "SwitchPreference(",
            "ListPreference(",
            "TextPreference(",
            "NonInteractivePreference(",
            "PreferenceScreenPreference(",
            "PreferenceCategory(",
            "IntentPreference(",
        )

        val PREFERENCE_KEY = Regex(""""(morphe_[A-Za-z0-9_]+)"""")

        val PATCH_CALL = Regex("""(?<![\w.])patch\s*\(""")

        val REGISTRY = Regex(
            """\bval\s+(?<registry>\w*Patches)\s*(?::[^=\n]+)?=\s*(?:arrayOf|listOf)\s*\("""
        )

        val IDENTIFIER = Regex("""\b[A-Za-z_]\w*\b""")

        val NAMED_NAME = Regex("""\bname\s*=\s*"([^"]*)"""")

        val VAL_DECLARATION = Regex("""\bval\s+([A-Za-z_]\w*)\s*(?::[^=\n]*)?=\s*\z""")

        val FUN_DECLARATION = Regex(
            """\bfun\s+([A-Za-z_]\w*)\s*\([^)]*\)\s*(?::[^=\n]*)?=\s*\z"""
        )
    }
}

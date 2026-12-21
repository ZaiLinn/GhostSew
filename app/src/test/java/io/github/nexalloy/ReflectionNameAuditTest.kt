package io.github.nexalloy

import io.github.nexalloy.morphe.Fingerprint
import io.github.nexalloy.revanced.facebook.download.facebookDownloadVersions
import io.github.nexalloy.revanced.facebook.download.facebookMenuBindings
import io.github.nexalloy.revanced.instagram.isInstagram459
import java.io.File
import java.lang.reflect.Modifier
import java.nio.file.Files
import java.util.zip.ZipFile
import kotlin.io.path.Path
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.luckypray.dexkit.result.ClassData
import org.luckypray.dexkit.result.FieldData
import org.luckypray.dexkit.result.MethodData

/** Audit every staged version, using this APK's live queries for fingerprint-derived members.
 * Only base DEX is visible. Report dynamic and platform references separately from actual misses.
 */
class ReflectionNameAuditTest {

    private val sourceRoot = Path("src/main/java/io/github/nexalloy")

    /**
     * A host app and where its patch code lives.
     *
     * @param apkPrefixes filename prefixes identifying this host's archive in `binaries/`.
     *   Bundles are named after the app rather than the package, so a host may need more than
     *   one prefix.
     */
    internal data class Host(
        val packageName: String,
        val alias: String,
        val sources: List<String>,
        val apkPrefixes: List<String>,
    )

    internal val hosts = listOf(
        Host(
            "com.google.android.youtube",
            "youtube",
            listOf("morphe/youtube", "morphe/shared"),
            listOf("com.google.android.youtube"),
        ),
        Host(
            "com.google.android.apps.youtube.music",
            "music",
            listOf("morphe/music", "morphe/shared"),
            listOf("com.google.android.apps.youtube.music"),
        ),
        Host(
            "com.reddit.frontpage",
            "reddit",
            listOf("morphe/reddit", "morphe/shared"),
            listOf("com.reddit.frontpage"),
        ),
        Host("com.twitter.android", "twitter", listOf("revanced/twitter"), listOf("com.twitter.android", "X_")),
        Host("tv.twitch.android.app", "twitch", listOf("revanced/twitch"), listOf("tv.twitch.android.app", "Twitch_")),
        Host("com.quora.android", "quora", listOf("revanced/quora"), listOf("com.quora.android", "Quora_")),
        Host("com.tumblr", "tumblr", listOf("revanced/tumblr"), listOf("com.tumblr", "Tumblr_")),
        Host("jp.pxv.android", "pixiv", listOf("revanced/pixiv"), listOf("jp.pxv.android", "Pixiv_")),
        // revanced/meta is shared with Instagram and refers to Instagram classes that happen to
        // collide with Facebook's obfuscated names, so it is not verified against the Facebook
        // dex. Instagram is where those names actually live.
        Host("com.facebook.katana", "facebook", listOf("revanced/facebook"), listOf("com.facebook.katana", "Facebook_")),
        Host("com.linkedin.android", "linkedin", listOf("revanced/linkedin"), listOf("com.linkedin", "LinkedIn_")),
        Host(
            "com.instagram.android",
            "instagram",
            listOf("revanced/meta", "revanced/instagram"),
            listOf("com.instagram.android", "Instagram_"),
        ),
        Host(
            "com.instagram.barcelona",
            "threads",
            listOf("revanced/threads", "revanced/meta/filter"),
            listOf("com.instagram.barcelona", "Threads_"),
        ),
        Host(
            "ca.vsong.scpreader",
            "scpreader",
            listOf("revanced/scpreader"),
            listOf("ca.vsong.scpreader", "Reader for SCP Wiki_"),
        ),
        Host("org.wikipedia", "wikipedia", listOf("revanced/wikipedia"), listOf("org.wikipedia", "Wikipedia_")),
        Host(
            "easy.sudoku.puzzle.solver.free",
            "sudoku",
            listOf("revanced/sudoku"),
            listOf("easy.sudoku.puzzle.solver.free", "Sudoku_"),
        ),
        Host("com.google.android.gm", "gmail", listOf("revanced/gmail"), listOf("com.google.android.gm", "Gmail_")),
        Host("com.medium.reader", "medium", listOf("revanced/medium"), listOf("com.medium.reader", "Medium_")),
        Host("com.imdb.mobile", "imdb", listOf("revanced/imdb"), listOf("com.imdb.mobile", "IMDb_")),
        Host(
            "com.google.android.apps.photos",
            "googlephotos",
            listOf("revanced/googlephotos"),
            listOf("com.google.android.apps.photos", "Google Photos_"),
        ),
    )

    /** Package prefixes that only ever come from the Android platform, never the app dex. */
    private val platformPrefixes = listOf("android.", "java.", "javax.", "dalvik.")

    /** Statuses a host upgrade has to look at by hand; everything else resolved on this APK. */
    private val reviewStatuses = setOf(
        "unknown-owner", "dynamic-name", "runtime-class", "unresolved-parameter",
        "query-empty", "ambiguous-constructor", "partial", "partial-parameter",
    )

    private companion object {
        /** ACC_SYNTHETIC, which the unit-test classpath does not expose through Modifier. */
        const val SYNTHETIC = 0x1000
    }

    private fun selectedHosts(): List<Host> {
        val requested = System.getProperty("reflection.audit.apps").orEmpty()
            .split(',')
            .map { it.trim().lowercase() }
            .filter { it.isNotEmpty() }
            .toSet()
        val unknown = requested - hosts.flatMap { listOf(it.alias, it.packageName) }.toSet() - "all"
        require(unknown.isEmpty()) { "Unknown audit targets: $unknown" }
        if (requested.isEmpty() || "all" in requested) return hosts
        return hosts.filter { it.alias in requested || it.packageName in requested }
    }

    @Test
    fun reflectionNamesResolveAgainstHostDex() {
        val targets = selectedHosts()
        val explicit = System.getProperty("reflection.audit.apk").orEmpty().trim()
        val archives = if (explicit.isNotEmpty()) {
            require(targets.size == 1) { "Select one host for an explicit APK" }
            val file = Path("binaries").resolve(explicit)
            require(Files.isRegularFile(file)) { "Missing APK: $explicit" }
            listOf(file)
        } else Files.walk(Path("binaries")).use { stream ->
            stream.filter { Files.isRegularFile(it) && it.toString().substringAfterLast('.') in
                setOf("apk", "apks", "apkm") }.sorted().toList()
        }
        require(archives.isNotEmpty()) { "No host APKs in binaries/" }
        val problems = mutableListOf<String>()
        val report = File("build/reports/reflection/audit.txt")
        report.parentFile!!.mkdirs()
        val review = sortedMapOf<String, MutableSet<String>>()
        report.printWriter().use { out ->
            for (host in targets) {
                if (host.alias == "googlephotos" && targets.size == hosts.size) {
                    out.println("googlephotos: excluded from bulk reflection audits")
                    continue
                }
                val selected = if (explicit.isNotEmpty()) archives else archives.filter { file ->
                    host.apkPrefixes.any { file.fileName.toString().startsWith(it) }
                }
                if (selected.isEmpty()) {
                    val message = "${host.packageName}: missing APK, not verified"
                    out.println(message)
                    println("audit: $message")
                    if (System.getProperty("reflection.audit.apps").orEmpty().isNotBlank()) problems += message
                    continue
                }
                // The Meta filter package only installs on Threads.
                val files = host.sources.flatMap { dir ->
                    sourceRoot.resolve(dir).toFile().walkTopDown()
                        .onEnter { host.alias != "instagram" || !it.path.endsWith("revanced/meta/filter") }
                        .filter { it.extension == "kt" }.toList()
                }.sortedBy { it.path }.associateWith { it.readText() }
                val constants = ReflectionCalls.constants(files.values)
                // Direct finders can live in any file of the package, not only *Fingerprints.kt.
                val facades = files.keys.groupBy(
                    { "io.github.nexalloy." + it.parentFile!!.relativeTo(sourceRoot.toFile()).invariantSeparatorsPath.replace('/', '.') },
                    { it.nameWithoutExtension + "Kt" },
                )
                val sources = files.mapKeys { it.key.invariantSeparatorsPath.substringAfter("src/main/java/") }
                for (archive in selected) {
                    val label = archive.fileName.toString()
                    out.println("\n[$label]")
                    val (apk, temporary) = extractBaseApk(archive)
                    try {
                        ApkContext(apk.absolutePath).use { context ->
                            val manifest = jadx.core.utils.android.AndroidManifestParser
                                .getAndroidManifest(context.jadx.resources)!!.loadContent().text.codeStr
                            require(Regex("""\bpackage="${Regex.escape(host.packageName)}" """.trim()).containsMatchIn(manifest)) {
                                "$label: expected package ${host.packageName}"
                            }
                            context.setupCurrentThread()
                            val audit = Audit(context, host.alias, facades)
                            val scanner = ReflectionCalls(
                                constants, audit::superclass, audit::fingerprint, context.versionName,
                                instagram459 = { audit.instagram459 }, lookup = audit::lookup,
                                hostStrings = audit.hostStrings, constructor = audit::constructor,
                                dexMembers = audit::dexMembers, resolve = audit::quiet,
                            )
                            scanner.scanAll(sources)
                            audit.details.forEach { line ->
                                out.println(line)
                                val status = line.substringBefore(' ')
                                if (status in reviewStatuses) {
                                    review.getOrPut(line) { sortedSetOf() }.add("${host.alias} ${context.versionName}")
                                }
                            }
                            val summary = "$label ${context.versionName}: ${audit.counts}"
                            out.println(summary)
                            println("audit: $summary")
                            problems += audit.errors.map { "$label: $it" }
                        }
                    } finally {
                        ApkContext.jadxResourceReader.remove()
                        if (temporary) apk.delete()
                    }
                }
            }
            out.println("\nReview by source reference (grouped across versions)")
            for ((line, versions) in review) out.println("  $line  [${versions.joinToString()}]")
        }
        assertTrue(problems.isEmpty(), "${problems.size} reflection problems, see $report\n" + problems.joinToString("\n"))
    }

    private inner class Audit(val context: ApkContext, val app: String, val facades: Map<String, List<String>>) {
        val details = mutableListOf<String>()
        val counts = sortedMapOf<String, Int>()
        val errors = mutableListOf<String>()
        private val classes = mutableMapOf<String, ClassData?>()
        val hostStrings = if (app == "facebook" && context.versionName in facebookDownloadVersions) {
            val menu = facebookMenuBindings(context.versionName)
            mapOf("bindings.imageGetter" to menu.imageGetter, "bindings.sheetMenu" to menu.sheetMenu)
        } else emptyMap()
        val instagram459 by lazy { if (app == "instagram") context.dexkit.isInstagram459 else null }
        private val queries = mutableMapOf<String, AuditMember?>()

        /** Suppresses recording while a call is only resolved to feed parameter propagation. */
        private var quiet = false

        private fun record(status: String, message: String, error: Boolean = false) {
            if (quiet) return
            counts[status] = counts.getOrDefault(status, 0) + 1
            details += "$status $message"
            if (error) errors += message
        }

        /** Resolves a call without recording it; the final pass records every call again. */
        fun quiet(call: AuditCall): AuditMember? {
            val previous = quiet
            quiet = true
            return try {
                lookup(call)
            } finally {
                quiet = previous
            }
        }

        fun fingerprint(qualified: String, kind: String, direct: Boolean): AuditMember? =
            queries.getOrPut("$qualified.$kind") {
                val loader = requireNotNull(javaClass.classLoader)
                try {
                    val pkg = qualified.substringBeforeLast('.')
                    val owner = if (direct) null else loader.loadClass(qualified)
                    val getter = if (!direct) null else {
                        val name = "get" + qualified.substringAfterLast('.').replaceFirstChar(Char::uppercaseChar)
                        facades[pkg].orEmpty().flatMap { facadeGetters(loader, "$pkg.$it") }
                            .singleOrNull { it.name == name && it.parameterCount == 0 &&
                            Function1::class.java.isAssignableFrom(it.returnType) } ?: return@getOrPut null
                    }
                    val annotations = getter?.annotations ?: requireNotNull(owner).annotations
                    if (annotations.any { it is SkipTest }) return@getOrPut ReflectionCalls.skipped
                    if (annotations.any { it is TargetApp && it.app != app }) return@getOrPut ReflectionCalls.appExcluded
                    for (gate in annotations.filterIsInstance<RequireAppVersion>()) {
                        match(context.appVersion, gate.minVersion, gate.maxVersion)
                    }
                    val target = if (getter != null) {
                        (getter.invoke(null) as? Function1<*, *>)?.let {
                            @Suppress("UNCHECKED_CAST")
                            (it as FindFunc).invoke(context.dexkit)
                        }
                    } else {
                        if (owner == null || !Fingerprint::class.java.isAssignableFrom(owner)) return@getOrPut null
                        val query = owner.kotlin.objectInstance as? Fingerprint ?: return@getOrPut null
                        with(context.dexkit) { query.run() }
                    }
                    when (target) {
                        is ClassData -> AuditMember(target.name, target.name, descriptor = target.descriptor)
                        is List<*> -> {
                            val single = target.singleOrNull()
                            if (single == null) {
                                if (kind.contains("singleOrNull")) null
                                else {
                                    record("query-empty", "$qualified matched ${target.size} members")
                                    null
                                }
                            } else (single as MethodData).asMember()
                        }
                        is MethodData -> target.asMember()
                        is FieldData -> target.asMember()
                        else -> null
                    }?.also { record("fingerprint", "$qualified -> ${it.descriptor}") }
                } catch (_: ClassNotFoundException) {
                    null
                } catch (_: VersionConstraintFailedException) {
                    ReflectionCalls.excluded
                } catch (e: Exception) {
                    record("query-error", "$qualified: ${e.javaClass.simpleName}", true)
                    null
                }
            }

        /** Every method of a `dexMethodList` query, so each loop iteration is verified on its own. */
        fun dexMembers(qualified: String, direct: Boolean): List<AuditMember>? {
            val loader = requireNotNull(javaClass.classLoader)
            return try {
                val pkg = qualified.substringBeforeLast('.')
                val getter = if (!direct) null else {
                    val name = "get" + qualified.substringAfterLast('.').replaceFirstChar(Char::uppercaseChar)
                    facades[pkg].orEmpty().flatMap { facadeGetters(loader, "$pkg.$it") }
                        .singleOrNull { it.name == name && it.parameterCount == 0 &&
                        Function1::class.java.isAssignableFrom(it.returnType) } ?: return null
                }
                val annotations = getter?.annotations ?: loader.loadClass(qualified).annotations
                if (annotations.any { it is SkipTest }) return listOf(ReflectionCalls.skipped)
                if (annotations.any { it is TargetApp && it.app != app }) return listOf(ReflectionCalls.appExcluded)
                for (gate in annotations.filterIsInstance<RequireAppVersion>()) {
                    match(context.appVersion, gate.minVersion, gate.maxVersion)
                }
                val target = if (getter != null) {
                    (getter.invoke(null) as? Function1<*, *>)?.let {
                        @Suppress("UNCHECKED_CAST")
                        (it as FindFunc).invoke(context.dexkit)
                    }
                } else {
                    val owner = loader.loadClass(qualified)
                    if (!Fingerprint::class.java.isAssignableFrom(owner)) return null
                    val query = owner.kotlin.objectInstance as? Fingerprint ?: return null
                    with(context.dexkit) { query.run() }
                }
                val members = (target as? List<*>)?.filterIsInstance<MethodData>()?.map { it.asMember() }
                if (members.isNullOrEmpty()) {
                    record("query-empty", "$qualified matched no method")
                    null
                } else {
                    members.forEach { record("fingerprint", "$qualified -> ${it.descriptor}") }
                    members
                }
            } catch (_: ClassNotFoundException) {
                null
            } catch (_: VersionConstraintFailedException) {
                listOf(ReflectionCalls.excluded)
            } catch (e: Exception) {
                record("query-error", "$qualified: ${e.javaClass.simpleName}", true)
                null
            }
        }

        // The host DEX stops at the SDK boundary. Follow original superclass names from
        // DexKit and consult only public methods of the SDK stub.
        private fun inheritedPlatformMethod(owner: ClassData, name: String, call: AuditCall): AuditMember? {
            val seen = mutableSetOf<String>()
            var current = owner
            while (seen.add(current.name)) {
                current = current.superClass ?: return null
                if (platformPrefixes.none(current.name::startsWith)) continue
                val type = try {
                    Class.forName(current.name, false, javaClass.classLoader)
                } catch (_: ClassNotFoundException) {
                    return null
                }
                return type.methods.filter { it.name == name && !Modifier.isStatic(it.modifiers) }.map {
                    AuditMember(it.declaringClass.name, it.returnType.typeName, it.parameterTypes.map { p -> p.typeName },
                        descriptor = it.toString())
                }.singleOrNull(call::accepts)
            }
            return null
        }

        private fun findClass(owner: String): ClassData? = classes.getOrPut(owner) {
            context.dexkit.findClass { matcher { className(owner) } }.firstOrNull()
        }

        /** A Kotlin file without top-level declarations has no facade class at all. */
        private fun facadeGetters(loader: ClassLoader, facade: String): List<java.lang.reflect.Method> =
            runCatching { loader.loadClass(facade).methods.toList() }.getOrElse { emptyList() }

        fun constructor(query: AuditConstructor): AuditMember? {
            val cls = findClass(query.owner) ?: return null
            val candidates = cls.methods.filter { method ->
                method.name == "<init>" &&
                    (query.count == null || method.paramCount == query.count) &&
                    (!query.notSynthetic || method.modifiers and SYNTHETIC == 0) &&
                    query.paramTypes.all { (index, type) -> method.paramTypeNames.getOrNull(index) == type }
            }
            if (candidates.size != 1) {
                val site = "${query.owner} constructor ${query.selector} { ${query.describe()} }"
                if (query.selector == "first" && candidates.isNotEmpty()) {
                    record("ambiguous-constructor", "$site matched ${candidates.size} constructors")
                } else {
                    record("mismatch", "$site matched ${candidates.size} constructors", true)
                }
                return null
            }
            return candidates.single().asMember()
        }

        fun superclass(owner: String): String? = findClass(owner)?.superClass?.name

        fun lookup(call: AuditCall): AuditMember? {
            val receiver = call.receiver.takeIf { it.isNotBlank() }?.plus(".").orEmpty()
            val site = "${call.origin} $receiver${call.kind}(${call.name ?: "?"})"
            val name = call.name
            val owner = call.owner
            val isClass = call.kind in ReflectionCalls.loaders
            if (owner != null && owner in ReflectionCalls.sentinels) {
                record(
                    when (owner) {
                        ReflectionCalls.excluded.owner -> "version-excluded"
                        ReflectionCalls.appExcluded.owner -> "app-excluded"
                        else -> "skip-test"
                    },
                    site,
                )
                return ReflectionCalls.sentinel(owner)
            }
            if (name == null || owner == null) {
                record(call.reason ?: if (owner == null) "unknown-owner" else "dynamic-name", site)
                return null
            }
            val gated = call.parameters?.firstOrNull { it != null && it in ReflectionCalls.sentinels }
            if (gated != null) {
                record(if (gated == ReflectionCalls.excluded.owner) "version-excluded" else "app-excluded", site)
                return ReflectionCalls.sentinel(gated)
            }
            if (platformPrefixes.any(owner::startsWith) || owner.startsWith("app.morphe.") || owner.startsWith("io.github.nexalloy.")) {
                record("external", "$site on $owner")
                return null
            }
            val cls = findClass(owner)
            if (cls == null) {
                record(if (call.optional) "optional" else "missing-class", "$site on $owner", !call.optional)
                return null
            }
            if (isClass) {
                record("class", "$site on $owner")
                return null
            }
            val candidates = cls.findMembers(call.kind, name)
            val matches = candidates.filter(call::accepts)
            if (call.kind == "imdbMethod") {
                val target = matches.singleOrNull()
                if (target == null) record("mismatch", "$site on $owner expected one declared method, found ${matches.size}", true)
                else record("member", "$site -> ${target.descriptor}")
                return target
            }
            if (matches.isEmpty() && call.kind == "getMethod") {
                inheritedPlatformMethod(cls, name, call)?.let {
                    record("inherited-sdk", "$site -> ${it.descriptor}")
                    return it
                }
            }
            if (matches.isEmpty()) {
                val detail = candidates.joinToString { it.descriptor + if (it.public) "" else " (non-public)" }
                record(if (call.optional) "optional" else "mismatch",
                    "$site on $owner expected ${call.parameters}, found ${detail.ifEmpty { "no candidate" }}", !call.optional)
                return null
            }
            val exact = call.parameters?.none { it == null } == true
            record(if (exact) "member" else "partial", "$site -> ${matches.joinToString { it.descriptor }}")
            // Inherited overrides with the same signature still have a known result type.
            return matches.distinctBy { it.result to it.parameters }.singleOrNull()
        }
    }

    private fun MethodData.asMember() = AuditMember(declaredClassName, returnTypeName, paramTypeNames,
        Modifier.isPublic(modifiers), descriptor)
    private fun FieldData.asMember() = AuditMember(declaredClassName, typeName, emptyList(),
        Modifier.isPublic(modifiers), descriptor)

    private fun ClassData.findMembers(kind: String, name: String): List<AuditMember> {
        val scope = if (kind == "imdbMethod" || kind.startsWith("getDeclared") || kind.endsWith("Constructor")) listOf(this) else selfAndAncestors()
        return scope.flatMap { cls ->
            if (kind.endsWith("Field")) cls.fields.filter { it.name == name }.map { it.asMember() }
            else cls.methods.filter { it.name == name }.map { it.asMember() }
        }
    }

    private fun extractBaseApk(archive: java.nio.file.Path): Pair<File, Boolean> {
        if (archive.fileName.toString().endsWith(".apk")) {
            return archive.toFile() to false
        }
        val temp = Files.createTempFile("nexalloy-audit", ".apk").toFile()
        try {
            ZipFile(archive.toFile()).use { zip ->
                val entry = zip.getEntry("base.apk")
                    ?: error("${archive.fileName} has no base.apk entry")
                zip.getInputStream(entry).use { input ->
                    temp.outputStream().use { output -> input.copyTo(output) }
                }
            }
        } catch (error: Throwable) {
            temp.delete()
            throw error
        }
        return temp to true
    }
    private fun ClassData.selfAndAncestors(): List<ClassData> {
        val out = ArrayList<ClassData>()
        val seen = HashSet<String>()
        val queue = ArrayDeque<ClassData>()
        queue += this
        while (queue.isNotEmpty()) {
            val current = queue.removeFirst()
            if (!seen.add(current.descriptor)) continue
            out += current
            current.superClass?.let { queue += it }
            current.interfaces.forEach { queue += it }
        }
        return out
    }
}

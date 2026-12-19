package io.github.nexalloy

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * APK-free guard keeping the app registry, manifest queries, Xposed scope, build stamps,
 * reflection audit coverage, and the 2-version sliding compatibility window aligned.
 */
class AppRegistryConsistencyTest {
    private val unregisteredSourceOnly = setOf("com.pinterest")
    private val maxSlidingWindowVersions = 2

    private val registeredPackages: Set<String>
        get() = appPatchConfigurations.map { it.packageName }.toSet()

    @Test
    fun manifestQueriesAndXposedScopeMatchAppRegistry() {
        val manifest = File("src/main/AndroidManifest.xml")
        assertTrue(manifest.isFile, "Expected ${manifest.path}")
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(manifest)
        val queriesNodes = doc.getElementsByTagName("queries")
        assertEquals(1, queriesNodes.length, "Expected a single <queries> block in AndroidManifest.xml")
        val queryPackages = buildSet {
            val children = queriesNodes.item(0).childNodes
            for (i in 0 until children.length) {
                val node = children.item(i)
                if (node.nodeName == "package") {
                    val name = node.attributes?.getNamedItem("android:name")?.nodeValue
                    if (!name.isNullOrBlank()) add(name)
                }
            }
        }
        assertEquals(
            registeredPackages,
            queryPackages,
            "AndroidManifest.xml <queries> drifted from AppPatchInfo.kt",
        )

        val scopeFile = File("src/main/resources/META-INF/xposed/scope.list")
        assertTrue(scopeFile.isFile, "Expected ${scopeFile.path}")
        val scopePackages = scopeFile.readLines()
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("#") }
            .toSet()
        assertEquals(
            registeredPackages,
            scopePackages,
            "META-INF/xposed/scope.list drifted from AppPatchInfo.kt",
        )
    }

    @Test
    fun buildCodeStampsAndReflectionAuditCoverEveryRegisteredHost() {
        val gradle = File("build.gradle.kts").readText()
        val stampBlock = Regex("""val appPatchSourceDirs = mapOf\((.*?)\n\s*val sourceRoot =""", RegexOption.DOT_MATCHES_ALL)
            .find(gradle)?.groupValues?.get(1)
            ?: error("Could not locate appPatchSourceDirs in app/build.gradle.kts")
        val stampedPackages = Regex(""""([a-z0-9._]+)"\s+to\s+listOf\(""")
            .findAll(stampBlock)
            .map { it.groupValues[1] }
            .toSet()
        assertEquals(
            registeredPackages + unregisteredSourceOnly,
            stampedPackages,
            "appPatchSourceDirs in app/build.gradle.kts drifted from AppPatchInfo.kt",
        )

        val auditSource = File("src/test/java/io/github/nexalloy/ReflectionNameAuditTest.kt").readText()
        val auditHostsBlock = Regex("""private val hosts = listOf\((.*?)private val platformPrefixes""", RegexOption.DOT_MATCHES_ALL)
            .find(auditSource)?.groupValues?.get(1)
            ?: error("Could not locate hosts list in ReflectionNameAuditTest.kt")
        val auditedPackages = Regex("""Host\(\s*"([a-z0-9._]+)"""")
            .findAll(auditHostsBlock)
            .map { it.groupValues[1] }
            .toSet()
        assertEquals(
            registeredPackages + unregisteredSourceOnly,
            auditedPackages,
            "ReflectionNameAuditTest.hosts drifted from AppPatchInfo.kt",
        )
    }

    @Test
    fun slidingWindowLimitsActiveVersionsPerHost() {
        val violations = mutableListOf<String>()
        for (info in appPatchConfigurations) {
            for (patch in info.patches) {
                val pinned = patch.supportedVersions ?: continue
                if (pinned.size > maxSlidingWindowVersions) {
                    violations += "${info.appName}/${patch.name} pins ${pinned.size} versions ($pinned); " +
                        "max sliding window is $maxSlidingWindowVersions"
                }
            }
        }

        val baselinesRoot = File("../testing/fingerprint-baselines")
        assertTrue(baselinesRoot.isDirectory, "Expected ${baselinesRoot.path}")
        baselinesRoot.listFiles()?.filter { it.isDirectory }?.sortedBy { it.name }?.forEach { appDir ->
            val snapshots = appDir.listFiles()?.filter { it.isFile && it.extension == "json" }.orEmpty()
            if (snapshots.size > maxSlidingWindowVersions) {
                violations += "testing/fingerprint-baselines/${appDir.name} keeps ${snapshots.size} snapshots " +
                    "(${snapshots.map { it.name }.sorted()}); max sliding window is $maxSlidingWindowVersions"
            }
        }

        assertTrue(
            violations.isEmpty(),
            "Sliding window policy (at most $maxSlidingWindowVersions active versions per host) exceeded:\n" +
                violations.joinToString("\n") { "  $it" },
        )
    }
}

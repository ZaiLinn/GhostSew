package io.github.nexalloy

import android.content.SharedPreferences
import io.github.nexalloy.morphe.reddit.RedditPatches
import io.github.nexalloy.morphe.reddit.isModernRedditVersion
import io.github.nexalloy.morphe.reddit.redditPatchesForVersion
import org.junit.jupiter.api.Test
import java.lang.reflect.Proxy
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PatchPlanAndRegistryTest {
    @Test
    fun `package lookup defers patch creation until first use`() {
        var loads = 0
        val info = AppPatchInfo("Example", "example.app") {
            loads++
            emptyArray()
        }
        assertEquals("example.app", info.packageName)
        assertEquals(0, loads)
        repeat(2) { assertTrue(info.patches.isEmpty()) }
        assertEquals(1, loads)
        assertEquals(appPatchConfigurations.size, configurationsByPackage.size)
        for (entry in appPatchConfigurations) {
            assertEquals(entry, configurationsByPackage[entry.packageName])
        }
    }


    @Test
    fun `every registered top-level patch has a non-blank unique name per host app`() {
        for (config in appPatchConfigurations) {
            val seen = mutableSetOf<String>()
            for (patch in config.patches) {
                assertTrue(
                    patch.name.isNotBlank(),
                    "${config.appName} contains an unnamed top-level patch"
                )
                assertTrue(
                    seen.add(patch.name),
                    "${config.appName} contains duplicate top-level patch name '${patch.name}'"
                )
            }
        }
    }

    @Test
    fun `isToggleable distinguishes user-facing patches from internal infrastructure patches`() {
        assertTrue(patch(name = "SponsorBlock") {}.isToggleable)
        assertFalse(patch {}.isToggleable)
        assertFalse(patch(name = "<ExtensionResourceHook>") {}.isToggleable)
        assertFalse(patch(name = "<SettingsHook>") {}.isToggleable)
    }

    @Test
    fun `shared and transitive dependencies propagate fingerprints to every caller without empty-key writes`() {
        val persisted = linkedMapOf<String, Set<String>>()
        val recorder = PatchPlanRecorder { name, plan ->
            persisted[name] = plan.toSet()
        }
        var leafRuns = 0
        var sharedRuns = 0

        val unnamedLeaf = patch {}
        val unnamedShared = patch {}
        val firstFeature = patch(name = "First Feature") {}
        val secondFeature = patch(name = "Second Feature") {}

        lateinit var executors: Map<Patch, () -> Unit>
        executors = mapOf(
            unnamedLeaf to {
                leafRuns++
                recorder.recordDemand("fp.Leaf")
            },
            unnamedShared to {
                sharedRuns++
                recorder.runDependency(unnamedLeaf) { executors.getValue(it).invoke() }
                recorder.recordDemand("fp.Shared")
            },
            firstFeature to {
                recorder.runDependency(unnamedShared) { executors.getValue(it).invoke() }
                recorder.recordDemand("fp.First")
            },
            secondFeature to {
                recorder.runDependency(unnamedShared) { executors.getValue(it).invoke() }
                recorder.recordDemand("fp.Second")
            },
        )

        recorder.runTopLevel(firstFeature) { executors.getValue(it).invoke() }
        recorder.runTopLevel(secondFeature) { executors.getValue(it).invoke() }

        assertEquals(1, leafRuns, "Transitive dependency must execute only once")
        assertEquals(1, sharedRuns, "Shared dependency must execute only once")
        assertFalse("" in persisted, "Unnamed helper patches must never persist an empty plan key")
        assertEquals(setOf("fp.Leaf", "fp.Shared", "fp.First"), persisted["First Feature"])
        assertEquals(
            setOf("fp.Leaf", "fp.Shared", "fp.Second"),
            persisted["Second Feature"],
            "Subsequent callers of an already-applied dependency must still inherit its fingerprints"
        )
    }

    @Test
    fun `failed dependency aborts caller without persisting partial plan`() {
        val persisted = mutableMapOf<String, Set<String>>()
        val recorder = PatchPlanRecorder { name, plan -> persisted[name] = plan }

        val brokenDep = patch(name = "<BrokenDep>") {}
        val caller = patch(name = "Caller") {}

        recorder.runTopLevel(caller) {
            recorder.recordDemand("fp.BeforeFailure")
            recorder.runDependency(brokenDep) {
                recorder.recordDemand("fp.Broken")
                throw IllegalStateException("fingerprint missing")
            }
        }

        assertEquals(listOf(caller), recorder.failedPatches)
        assertTrue(recorder.appliedPatches.isEmpty())
        assertTrue(persisted.isEmpty(), "Failed patches must not persist partial plans")
        assertFailsWith<DependedHookFailedException> {
            recorder.runDependency(brokenDep) {
                throw IllegalStateException("still broken")
            }
        }
    }

    @Test
    fun `current patch name follows the running frame`() {
        val recorder = PatchPlanRecorder()
        assertEquals("", recorder.currentPatchName())

        val dependency = patch(name = "<Dependency>") {}
        val topLevel = patch(name = "Top Level") {}
        val seen = mutableListOf<String>()

        recorder.runTopLevel(topLevel) {
            seen.add(recorder.currentPatchName())
            recorder.runDependency(dependency) { seen.add(recorder.currentPatchName()) }
            seen.add(recorder.currentPatchName())
        }

        assertEquals(listOf("Top Level", "<Dependency>", "Top Level"), seen)
        assertEquals("", recorder.currentPatchName())
    }

    @Test
    fun `SharedPrefCache ignores non-string entries in backing preferences`() {
        val raw = mapOf<String, Any?>(
            "valid" to "ok",
            "corrupt_int" to 42,
            "corrupt_bool" to true,
            "corrupt_null" to null,
        )
        val prefs = Proxy.newProxyInstance(
            SharedPreferences::class.java.classLoader,
            arrayOf(SharedPreferences::class.java)
        ) { _, method, _ ->
            when (method.name) {
                "getAll" -> raw
                else -> error("Unexpected call: ${method.name}")
            }
        } as SharedPreferences

        val cache = SharedPrefCache(prefs)
        assertEquals("ok", cache.getString("valid", null))
        assertNull(cache.getString("corrupt_int", null))
        assertEquals(setOf("valid"), cache.getAllKeys().toSet())
    }

    @Test
    fun `reddit version gate keeps full patch set across 2026_30+ updates and falls back on unverifiable builds`() {
        assertTrue(isModernRedditVersion("2026.39.1"))
        assertTrue(isModernRedditVersion("2026.39.2"))
        assertTrue(isModernRedditVersion("2026.40.0-beta.1"))
        assertTrue(isModernRedditVersion("2027.1.0"))
        // An unreadable version is not proven modern: only the core patch set applies.
        assertFalse(isModernRedditVersion(null))
        assertFalse(isModernRedditVersion("  "))
        assertFalse(isModernRedditVersion("unknown"))
        assertFalse(isModernRedditVersion("2026.29.4"))
        assertFalse(isModernRedditVersion("2025.50.0"))

        assertEquals(RedditPatches.size, redditPatchesForVersion("2026.39.2").size)
        assertTrue(redditPatchesForVersion("2025.50.0").size < RedditPatches.size)
        assertEquals(
            redditPatchesForVersion("2025.50.0").size,
            redditPatchesForVersion(null).size
        )
        assertEquals(
            RedditPatches.size,
            redditPatchesForVersion(null, forceAllPatches = true).size
        )
        assertEquals(
            RedditPatches.size,
            redditPatchesForVersion("2025.50.0", forceAllPatches = true).size
        )
    }
}

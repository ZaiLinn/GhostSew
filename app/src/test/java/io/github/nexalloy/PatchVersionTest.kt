package io.github.nexalloy

import io.github.nexalloy.activity.defaultSettingsState
import io.github.nexalloy.activity.forHostVersion
import kotlin.test.*

class PatchVersionTest {
    @Test fun `known releases keep every setting and unsupported host settings omit only pinned patches`() {
        val releases = mapOf(
            "Twitch" to "32.2.0", "Instagram" to "457.0.0.55.73", "Threads" to "450.0.0.51.78",
            "Facebook" to "588.0.0.42.55", "Pixiv" to "6.205.0", "Tumblr" to "47.3.0.110",
            "IMDb" to "9.3.7.109370600", "Easy Sudoku" to "5.87.0", "Wikipedia" to "50625-r-2026-12-14",
        )
        for ((app, release) in releases) {
            val info = appPatchConfigurations.single { it.appName == app }
            assertEquals(defaultSettingsState(info), defaultSettingsState(info.forHostVersion(release)), app)
            val pinned = info.patches.filter { it.isToggleable && it.supportedVersions != null }
            assertTrue(pinned.isNotEmpty(), app)
            val unknown = defaultSettingsState(info.forHostVersion(null))
            assertEquals(defaultSettingsState(info).booleans.keys - pinned.map { it.name }.toSet(), unknown.booleans.keys, app)
        }
    }

    @Test fun `each patch owns its exact host versions and preferences stay stable`() {
        val allowed = mutableSetOf("1.2", "1.3")
        val pinned = patch("Pinned", supportedVersions = allowed) {}
        val portable = patch("Portable") {}
        allowed.clear()
        assertTrue(pinned.supportsVersion("1.2"))
        assertTrue(pinned.supportsVersion("1.3"))
        assertFalse(pinned.supportsVersion("1.3-beta"))
        assertFalse(pinned.supportsVersion(null))
        assertTrue(portable.supportsVersion(null))
        assertEquals(listOf("Portable"), listOf(pinned, portable).filter { it.supportsVersion("1.4") }.map { it.name })
        assertEquals("Pinned", pinned.name)
    }
}

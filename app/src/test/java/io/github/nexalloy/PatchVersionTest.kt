package io.github.nexalloy

import kotlin.test.*

class PatchVersionTest {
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

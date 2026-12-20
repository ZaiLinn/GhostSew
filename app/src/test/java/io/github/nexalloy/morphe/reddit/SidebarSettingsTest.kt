package io.github.nexalloy.morphe.reddit

import io.github.nexalloy.morphe.reddit.layout.hide.isSettingsClick

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SidebarSettingsTest {
    @Test fun `only the injected row at the current adapter position opens settings`() {
        val row = listOf(1)
        val rows = listOf(listOf(1), row, null)
        assertTrue(isSettingsClick(rows, 1, row))
        assertFalse(isSettingsClick(rows, 0, row))
        assertFalse(isSettingsClick(rows, 2, null))
        assertFalse(isSettingsClick(rows, -1, row))
        assertFalse(isSettingsClick(rows, rows.size, row))
        assertFalse(isSettingsClick(emptyList<Any>(), 0, row))
    }
}

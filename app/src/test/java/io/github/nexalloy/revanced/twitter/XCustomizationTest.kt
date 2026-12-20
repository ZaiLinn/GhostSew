package io.github.nexalloy.revanced.twitter

import io.github.nexalloy.revanced.twitter.custom.*
import io.github.nexalloy.revanced.twitter.downloads.photoCdnUri
import org.junit.jupiter.api.Test
import kotlin.test.*

class XCustomizationTest {
    private enum class Tab { HOME, EXPLORE, DM, GROK, NOTIFICATIONS }

    @Test fun orderedTabs() {
        val tabs = Tab.entries.toList()
        val order = labels("dm， explore, dm")
        val expected = listOf(Tab.HOME, Tab.DM, Tab.EXPLORE)
        assertTrue(validTabOrder(order))
        assertFalse(validTabOrder(labels("home,unknown")))
        assertEquals(expected, visibleTabs(tabs, Tab.HOME, order))
        assertEquals(expected + Tab.GROK, visibleTabs(tabs, Tab.GROK, order))
        assertSame(tabs, visibleTabs(tabs, Tab.HOME, labels("home,unknown")))
        assertSame(tabs, visibleTabs(tabs, Tab.HOME, emptyList()))
    }

    @Test fun savedTabsApplyToTheClassicFiveTabLayout() {
        val original = listOf(Tab.HOME, Tab.EXPLORE, Tab.GROK, Tab.NOTIFICATIONS, Tab.DM)
        val order = labels("HOME,EXPLORE,DM,COMMUNITIES,SPACES")
        assertEquals(listOf(Tab.HOME, Tab.EXPLORE, Tab.DM), visibleTabs(original, null, order))
        assertSame(original, visibleTabs(original, null, labels("HOME,COMMUNITIES,SPACES")))
    }

    @Test fun hiddenTabsStayAvailableAfterAFilteredRebuild() {
        val full = mergeTabs(emptyList(), listOf("HOME", "EXPLORE", "GROK", "NOTIFICATIONS", "DM"))
        // X rebuilt the landing screen from the map this module already filtered.
        val afterRebuild = mergeTabs(full, listOf("HOME", "DM", "EXPLORE"))
        assertEquals(listOf("HOME", "EXPLORE", "GROK", "NOTIFICATIONS", "DM"), afterRebuild)
        assertEquals(listOf("HOME", "DM", "NEW_TAB"), mergeTabs(listOf("DM", "NEW_TAB"), listOf("HOME")))
    }

    @Test fun localizedTitles() {
        val hidden = labels("书签，Premium, settings and privacy, 设置, Morphe").toSet()
        assertTrue(hideDrawerTitle("书签", hidden))
        assertTrue(hideDrawerTitle("PREMIUM", hidden))
        assertFalse(hideDrawerTitle("Premium+", hidden))
        assertFalse(hideDrawerTitle("Settings and privacy", hidden))
        assertFalse(hideDrawerTitle("设置", hidden))
        assertFalse(hideDrawerTitle("Morphe", hidden))
    }

    @Test fun onlyPostPhotos() {
        assertNotNull(photoCdnUri("https://pbs.twimg.com/media/Ab_1-a.jpg"))
        assertNotNull(photoCdnUri("https://pbs.twimg.com/media/Ab?format=png&name=small"))
        for (url in listOf("http://pbs.twimg.com/media/id", "https://pbs.twimg.com/profile_images/id",
            "https://pbs.twimg.com.evil/media/id", "https://user@pbs.twimg.com/media/id",
            "https://pbs.twimg.com/media/%2e%2e", "https://pbs.twimg.com:123/media/id")) {
            assertNull(photoCdnUri(url))
        }
    }
}

package io.github.nexalloy.morphe.shared.version

import io.github.nexalloy.morphe.shared.YouTubeVersion
import kotlin.test.*

class YouTubeVersionTest {
    @Test
    fun currentHostsUseNumericThresholds() {
        val youtube = YouTubeVersion("21.45.82")
        assertTrue(youtube.atLeast(21, 43))
        assertTrue(youtube.atLeast(21, 45, 82))
        assertFalse(youtube.atLeast(21, 45, 100))
        assertFalse(youtube.atLeast(21, 46))
        assertTrue(YouTubeVersion("9.46.51").atLeast(9, 45))
    }

    @Test
    fun skippedReleasesDoNotRequireIntermediateVersions() {
        assertTrue(YouTubeVersion("10.01.00").atLeast(9, 45))
        assertTrue(YouTubeVersion("22.01.000-beta").atLeast(21, 49))
        assertTrue(YouTubeVersion("21.100.1").atLeast(21, 99))
        assertFalse(YouTubeVersion("21.9.100").atLeast(21, 13))
        assertTrue(YouTubeVersion("21.43").atLeast(21, 43))
        assertFailsWith<IllegalArgumentException> { YouTubeVersion("unknown") }
    }
}

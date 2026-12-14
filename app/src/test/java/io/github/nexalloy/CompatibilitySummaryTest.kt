package io.github.nexalloy

import io.github.nexalloy.FingerprintTestReport.Apk
import io.github.nexalloy.FingerprintTestReport.Group
import io.github.nexalloy.FingerprintTestReport.Result
import java.nio.file.Path
import kotlin.test.*

class CompatibilitySummaryTest {
    @Test fun `target selection rejects missing apps and package prefix collisions`() {
        val base = Path.of("tv.twitch.android.app_32.2.0.apk")
        val other = Path.of("tv.twitch.android.app.beta_32.2.0.apk")
        assertEquals(listOf(base), FingerprintTestReport.select(listOf(base, other), "twitch"))
        assertFails { FingerprintTestReport.select(listOf(base), "twitch,threads") }
    }

    @Test fun `numeric ordering distinguishes renames from lost matches and version skips`() {
        fun scan(version: String, vararg results: Result) =
            Apk("host_$version.apk", "host", version, mutableListOf(Group("host", results.toMutableList(), true)))
        val old = scan("1.9", Result("Moved", "matched", listOf("A")), Result("Lost", "matched"),
            Result("Legacy", "matched"), Result("Removed", "matched"))
        val new = scan("1.10", Result("Moved", "matched", listOf("B")), Result("Lost", "failed"),
            Result("Legacy", "skipped", reason = "version"))
        val summary = compatibilitySummary(listOf(new, old))
        assertContains(summary, "| host_1.10.apk | 1 | 1 | 1 | 0 | 2 | 1 |")
        assertContains(summary, "host.Lost (lost match)")
        assertContains(summary, "host.Removed missing")
    }
}

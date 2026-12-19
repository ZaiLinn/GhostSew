package io.github.nexalloy.common

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PatchDiagnosticsTest {
    @Test
    fun roundTripsJsonAndSanitizesSensitiveTokens() {
        val original = PatchLoadDiagnostics(
            packageName = "org.wikipedia",
            hostVersion = "50625-r-2026-12-14",
            moduleVersion = "2.1.156",
            coldStart = false,
            totalMs = 19,
            appliedCount = 10,
            failedPatches = listOf(
                PatchFailureSummary(
                    patchName = "Don't send install ID",
                    error = "Header failed X-WMF-UUID=abc-secret-123\nAuthorization: Bearer topsecret",
                ),
            ),
            slowestPatches = listOf(PatchTimingSummary("Block tracking", 7)),
            timestampMs = 1797656400000L,
        )

        val decoded = PatchLoadDiagnostics.fromJson(original.toJson())
        assertNotNull(decoded)
        assertEquals("org.wikipedia", decoded.packageName)
        assertEquals("50625-r-2026-12-14", decoded.hostVersion)
        assertEquals(10, decoded.appliedCount)
        assertEquals(1, decoded.failedPatches.size)
        val err = decoded.failedPatches.single().error
        assertTrue("X-WMF-UUID=<redacted>" in err)
        assertFalse("abc-secret-123" in err)
        assertFalse("\n" in err)

        val report = decoded.toCopyableReport()
        assertTrue("Package: org.wikipedia" in report)
        assertTrue("Start mode: warm (19ms)" in report)
        assertTrue("Patches: 10 applied, 1 failed" in report)
        assertTrue("Block tracking: 7ms" in report)
    }

    @Test
    fun rejectsMalformedBlankAndOversizedPayloads() {
        assertNull(PatchLoadDiagnostics.fromJson(null))
        assertNull(PatchLoadDiagnostics.fromJson(""))
        assertNull(PatchLoadDiagnostics.fromJson("{not json"))
        assertNull(PatchLoadDiagnostics.fromJson("""{"packageName":""}"""))
        assertNull(PatchLoadDiagnostics.fromJson("x".repeat(9000)))
    }

    @Test
    fun truncatesLongErrorMessages() {
        val longMsg = "a".repeat(300)
        val sanitized = sanitizeDiagnosticMessage(longMsg, maxLength = 40)
        assertEquals(40, sanitized.length)
        assertTrue(sanitized.endsWith("…"))
    }
}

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
            skippedCapabilities = listOf(
                SkippedCapabilitySummary(
                    patchName = "RenderNext support",
                    feature = "RenderNext paint",
                    reason = "Incompatible hook target. Expected fingerprint PaintUnitDraw, found no match\nCookie: abc-secret-123",
                ),
            ),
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

        val skipped = decoded.skippedCapabilities.single()
        assertEquals("RenderNext support", skipped.patchName)
        assertEquals("RenderNext paint", skipped.feature)
        assertTrue("found no match" in skipped.reason)
        assertFalse("abc-secret-123" in skipped.reason)
        assertFalse("\n" in skipped.reason)

        val report = decoded.toCopyableReport()
        assertTrue("Package: org.wikipedia" in report)
        assertTrue("Start mode: warm (19ms)" in report)
        assertTrue("Patches: 10 applied, 1 failed" in report)
        assertTrue("Block tracking: 7ms" in report)
        assertTrue("Unavailable on this host version:" in report)
        assertTrue("RenderNext support › RenderNext paint" in report)
    }

    @Test
    fun `reads records written before optional list fields existed`() {
        val legacy = """
            {"packageName":"org.wikipedia","hostVersion":"50625","moduleVersion":"2.1.163",
             "coldStart":true,"totalMs":12,"appliedCount":3,"timestampMs":1797656400000}
        """.trimIndent()
        val decoded = PatchLoadDiagnostics.fromJson(legacy)
        assertNotNull(decoded)
        assertTrue(decoded.failedPatches.isEmpty())
        assertTrue(decoded.slowestPatches.isEmpty())
        assertTrue(decoded.skippedCapabilities.isEmpty())
    }

    @Test
    fun rejectsMalformedBlankAndOversizedPayloads() {
        assertNull(PatchLoadDiagnostics.fromJson(null))
        assertNull(PatchLoadDiagnostics.fromJson(""))
        assertNull(PatchLoadDiagnostics.fromJson("{not json"))
        assertNull(PatchLoadDiagnostics.fromJson("{}"))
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

    @Test
    fun `extractModuleCrashSummary captures module and proxy stack frames and sanitizes tokens`() {
        val crash = NullPointerException("Attempt to unbox null with Cookie=secret-cookie-99")
        crash.stackTrace = arrayOf(
            StackTraceElement("java.lang.Boolean", "booleanValue", "Boolean.java", 10),
            StackTraceElement("\$Proxy42", "equals", null, -1),
            StackTraceElement("q10", "equals", "ActionBarAction.kt", 12),
            StackTraceElement(
                "io.github.nexalloy.morphe.reddit.layout.collapseall.CollapseAllCommentsPatchKt",
                "invoke",
                "CollapseAllCommentsPatch.kt",
                319,
            ),
            StackTraceElement("android.os.Looper", "loop", "Looper.java", 288),
        )

        val summary = extractModuleCrashSummary(
            throwable = crash,
            packageName = "com.reddit.frontpage",
            hostVersion = "2026.39.1",
            moduleVersion = "2.1.208",
            threadName = "main",
            timestampMs = 1797656400000L,
        )

        assertNotNull(summary)
        assertEquals("java.lang.NullPointerException", summary.exceptionType)
        assertEquals("NullPointerException", summary.shortLabel())
        assertTrue("Cookie=<redacted>" in summary.message)
        assertFalse("secret-cookie-99" in summary.message)
        assertEquals("main", summary.threadName)
        assertTrue(summary.frames.any { it.contains("java.lang.Boolean.booleanValue") })
        assertTrue(summary.frames.any { it.contains("CollapseAllCommentsPatchKt.invoke") })
        assertFalse(summary.frames.any { it.contains("android.os.Looper") })

        val roundTripped = RuntimeCrashSummary.fromJson(summary.toJson())
        assertEquals(summary, roundTripped)

        val report = PatchLoadDiagnostics(
            packageName = "com.reddit.frontpage",
            hostVersion = "2026.39.1",
            moduleVersion = "2.1.208",
            coldStart = false,
            totalMs = 15,
            appliedCount = 40,
            lastCrash = roundTripped,
        ).toCopyableReport()
        assertTrue("Last module crash:" in report)
        assertTrue("java.lang.NullPointerException:" in report)
        assertTrue("at io.github.nexalloy.morphe.reddit.layout.collapseall.CollapseAllCommentsPatchKt.invoke" in report)
    }

    @Test
    fun `extractModuleCrashSummary captures Morphe extension crashes and ignores host-only crashes`() {
        val extensionCrash = IllegalStateException("extension failure")
        extensionCrash.stackTrace = arrayOf(
            StackTraceElement("app.morphe.extension.reddit.patches.CollapseAllCommentsPatch", "onClick", "CollapseAllCommentsPatch.java", 42),
        )
        assertNotNull(
            extractModuleCrashSummary(
                throwable = extensionCrash,
                packageName = "com.reddit.frontpage",
                hostVersion = "2026.39.1",
                moduleVersion = "2.1.208",
                threadName = "main",
            ),
        )

        val hostOnlyCrash = RuntimeException("unrelated host bug")
        hostOnlyCrash.stackTrace = arrayOf(
            StackTraceElement("com.reddit.frontpage.HomeActivity", "onCreate", "HomeActivity.kt", 50),
            StackTraceElement("android.app.Activity", "performCreate", "Activity.java", 8000),
        )
        assertNull(
            extractModuleCrashSummary(
                throwable = hostOnlyCrash,
                packageName = "com.reddit.frontpage",
                hostVersion = "2026.39.1",
                moduleVersion = "2.1.208",
                threadName = "main",
            ),
        )
    }

    @Test
    fun `RuntimeCrashReporter records module crashes and always forwards to previous handler`() {
        val recorded = mutableListOf<RuntimeCrashSummary>()
        val forwarded = mutableListOf<Throwable>()
        val previous = Thread.UncaughtExceptionHandler { _, ex -> forwarded += ex }

        val moduleCrash = IllegalStateException("proxy boom")
        moduleCrash.stackTrace = arrayOf(
            StackTraceElement("io.github.nexalloy.morphe.reddit.TestPatch", "hook", "TestPatch.kt", 12),
        )
        RuntimeCrashReporter.handleUncaught(
            thread = Thread.currentThread(),
            throwable = moduleCrash,
            packageName = "com.reddit.frontpage",
            hostVersion = "2026.39.1",
            moduleVersion = "2.1.208",
            previous = previous,
            record = {
                recorded += it
                error("simulate IPC failure")
            },
        )
        assertEquals(1, recorded.size)
        assertEquals(listOf<Throwable>(moduleCrash), forwarded)

        val unrelatedCrash = IllegalArgumentException("host only")
        unrelatedCrash.stackTrace = arrayOf(
            StackTraceElement("com.reddit.frontpage.Main", "run", "Main.kt", 1),
        )
        RuntimeCrashReporter.handleUncaught(
            thread = Thread.currentThread(),
            throwable = unrelatedCrash,
            packageName = "com.reddit.frontpage",
            hostVersion = "2026.39.1",
            moduleVersion = "2.1.208",
            previous = previous,
            record = { recorded += it },
        )
        assertEquals(1, recorded.size)
        assertEquals(listOf<Throwable>(moduleCrash, unrelatedCrash), forwarded)
    }

    @Test
    fun `RuntimeCrashSummary rejects malformed and oversized payloads`() {
        assertNull(RuntimeCrashSummary.fromJson(null))
        assertNull(RuntimeCrashSummary.fromJson(""))
        assertNull(RuntimeCrashSummary.fromJson("{}"))
        assertNull(RuntimeCrashSummary.fromJson("""{"packageName":"com.reddit.frontpage"}"""))
        assertNull(RuntimeCrashSummary.fromJson("x".repeat(9000)))
    }
}

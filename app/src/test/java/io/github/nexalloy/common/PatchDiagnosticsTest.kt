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
        assertTrue("Index cache: hit (module init 19ms)" in report)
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
        assertTrue(decoded.runtimeErrors.isEmpty())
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

    @Test
    fun `extractHookErrorSummary unwraps cause prefers module frame and sanitizes tokens`() {
        val root = IllegalStateException("Bad response Authorization: Bearer super-secret-token")
        root.stackTrace = arrayOf(
            StackTraceElement("java.util.Objects", "requireNonNull", "Objects.java", 233),
            StackTraceElement(
                "io.github.nexalloy.morphe.reddit.layout.CustomizePostLayoutPatch",
                "afterInvoke",
                "CustomizePostLayoutPatch.kt",
                88,
            ),
        )
        val wrapper = RuntimeException("outer wrapper", root)
        wrapper.stackTrace = arrayOf(
            StackTraceElement("de.robv.android.xposed.XC_MethodHook", "callAfterHookedMethod", "XC_MethodHook.java", 60),
        )

        val summary = extractHookErrorSummary(wrapper, timestampMs = 1797656400000L)
        assertEquals("java.lang.IllegalStateException", summary.exceptionType)
        assertEquals("IllegalStateException", summary.shortLabel())
        assertTrue("Authorization=<redacted>" in summary.message)
        assertFalse("super-secret-token" in summary.message)
        assertTrue(summary.frame.contains("CustomizePostLayoutPatch.afterInvoke"))
        assertEquals(1, summary.count)
    }

    @Test
    fun `RuntimeHookErrorRecorder deduplicates throttles milestones caps entries and isolates flush failures`() {
        val flushed = mutableListOf<RuntimeHookErrorsPayload>()
        var failFlush = false
        val recorder = RuntimeHookErrorRecorder(
            packageName = "com.reddit.frontpage",
            hostVersion = "2026.39.1",
            moduleVersion = "2.1.210",
            loadStartedAtMs = 900L,
            maxEntries = 2,
        ) { payload ->
            flushed += payload
            if (failFlush) error("IPC unavailable")
        }

        fun makeError(type: String, line: Int): Throwable {
            val ex = if (type == "npe") NullPointerException("boom $line") else IllegalStateException("boom $line")
            ex.stackTrace = arrayOf(
                StackTraceElement("io.github.nexalloy.TestPatch", "hook", "TestPatch.kt", line),
            )
            return ex
        }

        // Same signature hit 12 times: flushes only on 1, 2, 10.
        repeat(12) { idx ->
            val didFlush = recorder.record(makeError("npe", 42), timestampMs = 1000L + idx)
            val expected = idx + 1 in setOf(1, 2, 10)
            assertEquals(expected, didFlush, "flush mismatch at attempt ${idx + 1}")
        }
        assertEquals(3, flushed.size)
        assertTrue(flushed.all { it.errors.single().loadStartedAtMs == 900L })
        assertEquals(listOf(1, 2, 10), flushed.map { it.errors.single().count })

        // Distinct error #2 flushes even if onFlush throws; error #3 is dropped once maxEntries=2 is reached.
        failFlush = true
        assertTrue(recorder.record(makeError("ise", 99), timestampMs = 2000L))
        assertEquals(4, flushed.size)
        assertEquals(2, flushed.last().errors.size)

        assertFalse(recorder.record(makeError("ise", 100), timestampMs = 3000L))
        assertEquals(4, flushed.size)
    }

    @Test
    fun `RuntimeHookErrorsPayload round-trips sanitizes rejects invalid and renders in diagnostics report`() {
        val payload = RuntimeHookErrorsPayload(
            packageName = "com.reddit.frontpage",
            hostVersion = "2026.39.1",
            moduleVersion = "2.1.210",
            errors = listOf(
                RuntimeHookErrorSummary(
                    exceptionType = "java.lang.ClassCastException",
                    message = "Cast failed Cookie=secret-999",
                    frame = "io.github.nexalloy.TestPatch.hook(TestPatch.kt:42)",
                    count = 10,
                    timestampMs = 1797656400000L,
                ),
            ),
            timestampMs = 1797656400000L,
        )

        val decoded = RuntimeHookErrorsPayload.fromJson(payload.toJson())
        assertNotNull(decoded)
        assertEquals(1, decoded.errors.size)
        val err = decoded.errors.single()
        assertTrue("Cookie=<redacted>" in err.message)
        assertFalse("secret-999" in err.message)
        assertEquals(10, err.count)

        assertNull(RuntimeHookErrorsPayload.fromJson(null))
        assertNull(RuntimeHookErrorsPayload.fromJson(""))
        assertNull(RuntimeHookErrorsPayload.fromJson("""{"packageName":"com.reddit.frontpage","errors":[]}"""))
        assertNull(RuntimeHookErrorsPayload.fromJson("x".repeat(9000)))

        val diagnostics = PatchLoadDiagnostics(
            packageName = "com.reddit.frontpage",
            hostVersion = "2026.39.1",
            moduleVersion = "2.1.210",
            coldStart = false,
            totalMs = 14,
            appliedCount = 40,
            runtimeErrors = decoded.errors,
        )
        assertTrue(diagnostics.hasErrors)
        val report = diagnostics.toCopyableReport()
        assertTrue("Runtime hook errors:" in report)
        assertTrue("java.lang.ClassCastException:" in report)
        assertTrue("(×10)" in report)
        assertTrue("at io.github.nexalloy.TestPatch.hook(TestPatch.kt:42)" in report)
    }

    @Test
    fun `severity separates historical records from current load errors and warnings`() {
        val base = PatchLoadDiagnostics(
            packageName = "com.reddit.frontpage",
            hostVersion = "2026.39.1",
            moduleVersion = "2.1.220",
            coldStart = true,
            totalMs = 120,
            appliedCount = 10,
            timestampMs = 2100L,
            loadStartedAtMs = 2000L,
        )
        assertTrue(base.hasLoadSnapshot)
        assertEquals(DiagnosticSeverity.Healthy, base.severity)

        val oldCrash = RuntimeCrashSummary(
            packageName = base.packageName,
            hostVersion = base.hostVersion,
            moduleVersion = base.moduleVersion,
            exceptionType = "java.lang.NullPointerException",
            message = "old",
            threadName = "main",
            timestampMs = 1500L,
        )
        val oldError = RuntimeHookErrorSummary(
            exceptionType = "java.lang.IllegalStateException",
            message = "old hook",
            frame = "io.github.nexalloy.Test.hook(Test.kt:1)",
            count = 5,
            timestampMs = 1600L,
        )
        val withHistory = base.copy(lastCrash = oldCrash, runtimeErrors = listOf(oldError))
        assertNull(withHistory.currentCrash)
        assertEquals(oldCrash, withHistory.historicalCrash)
        assertTrue(withHistory.activeRuntimeErrors.isEmpty())
        assertEquals(DiagnosticSeverity.Healthy, withHistory.severity)

        val currentCrash = oldCrash.copy(timestampMs = 2050L)
        assertEquals(DiagnosticSeverity.Error, base.copy(lastCrash = currentCrash).severity)
        assertEquals(
            DiagnosticSeverity.Warning,
            base.copy(runtimeErrors = listOf(oldError.copy(timestampMs = 2020L))).severity,
        )
        assertEquals(
            DiagnosticSeverity.Warning,
            base.copy(
                skippedCapabilities = listOf(
                    SkippedCapabilitySummary("Patch", "feature", "NPE", SKIPPED_KIND_OPTIONAL_ERROR)
                )
            ).severity,
        )
        assertEquals(
            DiagnosticSeverity.Healthy,
            base.copy(
                skippedCapabilities = listOf(SkippedCapabilitySummary("Patch", "feature", "missing"))
            ).severity,
        )
    }

    @Test
    fun `fromJson defaults missing new fields and round trips extended diagnostics`() {
        val legacy = """
            {"packageName":"org.wikipedia","hostVersion":"50625","moduleVersion":"2.1.163",
             "coldStart":true,"totalMs":12,"appliedCount":3,"timestampMs":1797656400000,
             "skippedCapabilities":[{"patchName":"P","feature":"F","reason":"R"}]}
        """.trimIndent()
        val decodedLegacy = PatchLoadDiagnostics.fromJson(legacy)!!
        assertTrue(decodedLegacy.hasLoadSnapshot)
        assertTrue(decodedLegacy.skippedCapabilities.single().isExpectedUnavailable)
        assertEquals(0, decodedLegacy.failedCount)
        assertTrue(decodedLegacy.unsupportedPatches.isEmpty())
        assertNull(decodedLegacy.performance)

        val original = PatchLoadDiagnostics(
            packageName = "org.wikipedia",
            hostVersion = "50625",
            moduleVersion = "2.2.0",
            coldStart = false,
            totalMs = 30,
            appliedCount = 4,
            loadSnapshotMissing = true,
            failedTotal = 23,
            unsupportedPatches = listOf(
                UnsupportedPatchSummary("Gated patch", listOf("1.0", "2.0"), ""),
            ),
            performance = StartupBreakdownSummary(indexMs = 12, patchesMs = 20, cacheHits = 8, cacheMisses = 2),
            skippedCapabilities = listOf(
                SkippedCapabilitySummary("P", "opt", "boom", SKIPPED_KIND_OPTIONAL_ERROR),
            ),
        )
        val decoded = PatchLoadDiagnostics.fromJson(original.toJson())!!
        assertEquals(original, decoded)
        assertFalse(decoded.hasLoadSnapshot)
        assertEquals(23, decoded.failedCount)
    }

    @Test
    fun `async cache save reports actual completion time or unavailable without changing startup totals`() {
        val metrics = io.github.nexalloy.StartupMetrics()
        assertEquals(0L, metrics.saveMs)
        val pending = java.util.concurrent.CompletableFuture<Long?>()
        metrics.cacheSave = pending
        assertNull(metrics.saveMs)
        val load = PatchLoadDiagnostics("p", "1", "1", true, 12L, 1,
            performance = StartupBreakdownSummary(saveMs = metrics.saveMs))
        val timedOut = load.withCacheSaveTime(pending, timeoutMs = 0L)
        assertTrue("cache save: unavailable" in PatchLoadDiagnostics.fromJson(timedOut.toJson())!!.toCopyableReport())
        assertFalse(pending.isCancelled)
        pending.complete(87L)
        assertEquals(87L, metrics.saveMs)
        val saved = PatchLoadDiagnostics.fromJson(load.withCacheSaveTime(pending).toJson())!!
        assertEquals(12L, saved.totalMs)
        assertEquals(87L, saved.performance?.saveMs)
        assertTrue("cache save: 87ms" in saved.toCopyableReport())
        assertNull(load.withCacheSaveTime(java.util.concurrent.CompletableFuture.completedFuture(null)).performance?.saveMs)
        val failed = java.util.concurrent.CompletableFuture<Long?>().apply { completeExceptionally(RuntimeException("boom")) }
        val cancelled = java.util.concurrent.CompletableFuture<Long?>().apply { cancel(false) }
        assertNull(load.withCacheSaveTime(failed).performance?.saveMs)
        assertNull(load.withCacheSaveTime(cancelled).performance?.saveMs)
        metrics.cacheSave = failed
        assertNull(metrics.saveMs)
        metrics.cacheSave = cancelled
        assertNull(metrics.saveMs)
    }

    @Test
    fun `large failure payload above old 8k limit still parses with capped list and true count`() {
        val failures = (1..25).map { idx ->
            PatchFailureSummary(
                patchName = "Patch $idx " + "n".repeat(100),
                error = "e".repeat(300),
            )
        }
        val original = PatchLoadDiagnostics(
            packageName = "com.google.android.youtube",
            hostVersion = "21.45.82",
            moduleVersion = "2.2.0",
            coldStart = true,
            totalMs = 50,
            appliedCount = 5,
            failedPatches = failures,
        )
        val json = original.toJson()
        assertTrue(json.length > 8192, "expected payload above legacy 8KB cap, was ${json.length}")
        assertTrue(json.length < PatchLoadDiagnostics.MAX_JSON_LENGTH)

        val decoded = PatchLoadDiagnostics.fromJson(json)!!
        assertEquals(20, decoded.failedPatches.size)
        assertEquals(25, decoded.failedTotal)
        assertEquals(25, decoded.failedCount)
        assertTrue("and 5 more" in decoded.toCopyableReport())
    }

    @Test
    fun `write freshness guards reject out-of-order load and crash records`() {
        val existingLoad = PatchLoadDiagnostics("p", "1", "1", false, 10, 5, timestampMs = 200L)
        val staleLoad = existingLoad.copy(appliedCount = 2, timestampMs = 199L)
        val equalLoad = existingLoad.copy(timestampMs = 200L)
        val newerLoad = existingLoad.copy(timestampMs = 201L)
        assertTrue(shouldWriteLoadRecord(null, staleLoad))
        assertFalse(shouldWriteLoadRecord(existingLoad, staleLoad))
        assertTrue(shouldWriteLoadRecord(existingLoad, equalLoad))
        assertTrue(shouldWriteLoadRecord(existingLoad, newerLoad))

        val existingCrash = RuntimeCrashSummary("p", "1", "1", "E", "m", "main", timestampMs = 300L)
        assertFalse(shouldWriteCrash(existingCrash, existingCrash.copy(timestampMs = 299L)))
        assertTrue(shouldWriteCrash(existingCrash, existingCrash.copy(timestampMs = 301L)))
    }

    @Test
    fun `same signature resets across launches even if older IPC arrives last`() {
        val past = RuntimeHookErrorSummary("E", "past", "f", 50, 1100L, 1000L)
        val current = past.copy(message = "current", count = 1, timestampMs = 2100L, loadStartedAtMs = 2000L)
        fun payload(error: RuntimeHookErrorSummary) = RuntimeHookErrorsPayload.fromJson(
            RuntimeHookErrorsPayload("p", "1", "1", listOf(error), error.timestampMs).toJson(),
        )!!
        for (old in listOf(past, past.copy(loadStartedAtMs = null))) {
            for ((a, b) in listOf(old to current, current to old)) {
                val merged = mergeHookErrors(payload(a), payload(b), 0L)!!
                assertEquals(listOf(current), merged.errors)
            }
        }
        val repeated = current.copy(count = 10, timestampMs = 2200L)
        assertEquals(listOf(repeated), mergeHookErrors(payload(repeated), payload(current), 0L)!!.errors)
    }

    @Test
    fun `current launch owns available slots before history even with delayed old writes`() {
        val limit = RuntimeHookErrorsPayload.MAX_ERRORS
        val history = (1..limit).map { RuntimeHookErrorSummary("Old", "past", "f$it", 50, 3000L + it, 1000L) }
        val current = (1..limit).map { RuntimeHookErrorSummary("New", "now", "f$it", 1, 2100L + it, 2000L) }
        val old = RuntimeHookErrorsPayload("p", "1", "1", history)
        for (size in listOf(1, limit)) {
            val fresh = old.copy(errors = current.take(size))
            for ((a, b) in listOf(old to fresh, fresh to old)) {
                val errors = mergeHookErrors(a, b, 0L)!!.errors
                assertEquals(limit, errors.size)
                assertEquals(current.take(size).toSet(), errors.take(size).toSet())
                val load = PatchLoadDiagnostics("p", "1", "1", false, 0L, 1,
                    runtimeErrors = errors, loadStartedAtMs = 2000L)
                val decoded = PatchLoadDiagnostics.fromJson(load.toJson())!!
                assertEquals(size, decoded.activeRuntimeErrorCount)
                assertEquals(size, decoded.activeRuntimeErrors.size)
            }
        }
    }

    @Test
    fun `mergeHookErrors honors clear watermark and never regresses counts`() {
        val errorA1 = RuntimeHookErrorSummary("E.A", "a1", "f1", count = 10, timestampMs = 1000L)
        val errorB = RuntimeHookErrorSummary("E.B", "b", "f2", count = 2, timestampMs = 1500L)
        val existing = RuntimeHookErrorsPayload("p", "1", "1", listOf(errorA1, errorB), timestampMs = 1500L)

        val staleIncoming = RuntimeHookErrorsPayload(
            "p", "1", "1",
            listOf(errorA1.copy(count = 10, timestampMs = 1100L)),
            timestampMs = 1100L,
        )
        val merged = mergeHookErrors(existing, staleIncoming, clearedAtMs = 1200L)!!
        assertEquals(listOf("E.B"), merged.errors.map { it.exceptionType })

        val outOfOrder = RuntimeHookErrorsPayload(
            "p", "1", "1",
            listOf(RuntimeHookErrorSummary("E.A", "a-new", "f1", count = 2, timestampMs = 1600L)),
            timestampMs = 1600L,
        )
        val merged2 = mergeHookErrors(existing, outOfOrder, clearedAtMs = 0L)!!
        val entryA = merged2.errors.first { it.frame == "f1" }
        assertEquals(10, entryA.count)
        assertEquals(1600L, entryA.timestampMs)

        val allCleared = mergeHookErrors(existing, existing, clearedAtMs = 2000L)
        assertNull(allCleared)
    }

    @Test
    fun `synthetic runtime-only summary omits load semantics and report includes timestamps`() {
        val synthetic = PatchLoadDiagnostics(
            packageName = "p",
            hostVersion = "1",
            moduleVersion = "2",
            coldStart = false,
            totalMs = 0L,
            appliedCount = 0,
            timestampMs = 5000L,
            loadSnapshotMissing = true,
            runtimeErrors = listOf(
                RuntimeHookErrorSummary("E", "m", "f", count = 4, timestampMs = 4900L),
                RuntimeHookErrorSummary("E2", "m2", "f2", count = 3, timestampMs = 4950L),
            ),
        )
        assertFalse(synthetic.hasLoadSnapshot)
        assertEquals(7, synthetic.totalRuntimeErrorCount)
        assertEquals(7, synthetic.activeRuntimeErrorCount)
        val report = synthetic.toCopyableReport()
        assertTrue("Load snapshot: unavailable (runtime record only)" in report)
        assertTrue("Total: 7 occurrence(s) across 2 signature(s)" in report)
        assertTrue("Last seen: 1970-01-01T" in report)
    }

    @Test
    fun `sanitizer redacts standalone bearer tokens and refresh tokens`() {
        val sanitized = sanitizeDiagnosticMessage(
            "auth failed Bearer abcdef1234567890 token, refresh_token=my-secret-refresh-value",
            maxLength = 200,
        )
        assertFalse("abcdef1234567890" in sanitized)
        assertFalse("my-secret-refresh-value" in sanitized)
        assertTrue("Bearer <redacted>" in sanitized)
        assertTrue("refresh_token=<redacted>" in sanitized)
    }
}

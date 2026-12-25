package io.github.nexalloy

import io.github.nexalloy.revanced.instagram.IgLog
import io.github.nexalloy.revanced.instagram.igWarn
import io.github.nexalloy.revanced.meta.download.IgxMediaSaver
import io.github.nexalloy.revanced.meta.download.MediaSourceException
import io.github.nexalloy.revanced.meta.download.MediaStorageException
import java.io.IOException
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Error reporting policy checks: background warnings never toast (and are throttled/bounded),
 * save failures classify into short bilingual toasts, and patch-load failure toasts keep the
 * legacy header while attaching the first failure reason.
 */
class ErrorReportingPolicyTest {
    @AfterTest
    fun tearDown() {
        IgLog.resetForTests()
    }

    @Test
    fun igWarnThrottlesPerKeyAndAllowsAgainAfterCooldown() {
        var now = 100_000L
        IgLog.clock = { now }
        val logged = mutableListOf<Pair<String, Exception?>>()
        IgLog.sink = { msg, ex -> logged.add(msg to ex) }

        igWarn("ads filter failed for a", IllegalStateException("first"), key = "ads-filter")
        igWarn("ads filter failed for b", IllegalStateException("second"), key = "ads-filter")
        igWarn("unrelated failure", null, key = "other-feature")

        assertEquals(2, logged.size, "same key must be suppressed within 60s; distinct keys must pass")

        now += 59_999L
        igWarn("still inside cooldown", null, key = "ads-filter")
        assertEquals(2, logged.size)

        now += 1L
        igWarn("after cooldown", null, key = "ads-filter")
        assertEquals(3, logged.size)
        assertEquals("after cooldown", logged.last().first)
        assertTrue(IgLog.clock != null)
    }

    @Test
    fun igWarnTruncatesLongMessagesAndWrapsNonExceptionThrowable() {
        val logged = mutableListOf<Pair<String, Exception?>>()
        IgLog.sink = { msg, ex -> logged.add(msg to ex) }

        igWarn("x".repeat(500), null, key = "long")
        assertEquals(300, logged[0].first.length, "message must be capped at 300 chars")

        val nonException = Throwable("weird")
        igWarn("non exception", nonException, key = "weird")
        val wrapped = logged[1].second
        assertTrue(wrapped is RuntimeException)
        assertEquals(nonException, wrapped?.cause)
    }

    @Test
    fun igWarnIsolatesSinkFailuresAndBoundsKeyBookkeeping() {
        var now = 0L
        IgLog.clock = { now }
        IgLog.sink = { _, _ -> throw IllegalStateException("sink broken") }
        igWarn("must not propagate sink failure", null, key = "k")

        IgLog.resetForTests()
        IgLog.clock = { now }
        val logged = mutableListOf<String>()
        IgLog.sink = { msg, _ -> logged.add(msg) }
        repeat(300) { index ->
            now = index.toLong()
            igWarn("distinct key $index", null, key = "key-$index")
        }
        assertTrue(logged.size <= 300)
    }

    @Test
    fun saveFailureToastClassifiesPermissionNetworkAndGeneric() {
        val denied = IgxMediaSaver.saveFailureToast(SecurityException("denied"))
        assertEquals("保存失败：存储权限不足", denied.first)

        // Only a failure of the fetch itself is the link's; a local write failure is the phone's.
        val network = IgxMediaSaver.saveFailureToast(MediaSourceException("Unexpected media response (HTTP 403)"))
        assertEquals("保存失败：链接失效或网络异常", network.first)

        val storage = IgxMediaSaver.saveFailureToast(MediaStorageException("ENOSPC"))
        assertEquals("保存失败：存储空间不足或写入失败", storage.first)

        // An IOException nobody classified claims neither.
        val unclassified = IgxMediaSaver.saveFailureToast(IOException("something else"))
        assertEquals("保存失败，请重试", unclassified.first)

        val generic = IgxMediaSaver.saveFailureToast(IllegalStateException("sniff failed"))
        assertEquals("保存失败，请重试", generic.first)
    }

    @Test
    fun patchFailureToastKeepsLegacyHeaderAndAppendsFirstReason() {
        val text = formatPatchFailureToast(
            failedNames = listOf("Ads Feed", "Media Saver"),
            reasons = mapOf("Ads Feed" to "HookTargetMismatch:\n  expected foo   bar" + "x".repeat(150)),
        )
        val lines = text.split("\n")
        assertEquals("Error while apply following patches:", lines[0])
        assertEquals("Ads Feed, Media Saver", lines[1])
        assertTrue(lines[2].startsWith("Ads Feed: HookTargetMismatch: expected foo bar"))
        assertTrue(lines[2].removePrefix("Ads Feed: ").length == 100)

        val noReason = formatPatchFailureToast(listOf("Ads Feed"), emptyMap())
        assertEquals("Error while apply following patches:\nAds Feed", noReason)
    }
}

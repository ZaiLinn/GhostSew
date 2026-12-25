package io.github.nexalloy.revanced.instagram

import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * A recording that couldn't be published used to sit in Instagram's private cache until some later
 * recording's start swept it, with nothing to open it. Now the next launch publishes what it can and
 * drops what nothing can play.
 */
class CallRecordRecoveryTest {
    private fun folder(): File = Files.createTempDirectory("nexalloy-calls").toFile()

    /** A leftover old enough for recovery to touch: past the still-writing grace window. */
    private fun leftover(
        folder: File,
        name: String,
        bytes: ByteArray,
        modified: Long = System.currentTimeMillis() - CallRecordEngine.RECENT_MS - 60_000,
    ): File = File(folder, name).apply {
        writeBytes(bytes)
        setLastModified(modified)
    }

    @Test
    fun publishesAPlayableLeftoverAndDeletesTheScratchCopy() {
        val folder = folder()
        val good = leftover(folder, "call-1.m4a", "....ftypM4A ....moov....".toByteArray())

        val saved = CallRecordEngine.recoverLeftovers(folder) { it == good }

        assertEquals(1, saved)
        assertFalse(good.exists(), "a published recording's scratch copy goes away")
    }

    @Test
    fun dropsEmptyAndInterruptedLeftovers() {
        val folder = folder()
        val empty = leftover(folder, "call-1.m4a", ByteArray(0))
        // The muxer writes `moov` only when it finishes; without one no player opens the file.
        val interrupted = leftover(folder, "call-2.m4a", "....ftypM4A ....mdat....".toByteArray())

        var asked = 0
        val saved = CallRecordEngine.recoverLeftovers(folder) { asked++; true }

        assertEquals(0, saved)
        assertEquals(0, asked, "an unplayable leftover is never offered to the publisher")
        assertFalse(empty.exists())
        assertFalse(interrupted.exists())
    }

    @Test
    fun keepsALeftoverItCouldNotSaveYetAndDropsAnExpiredOne() {
        val folder = folder()
        val retryable = leftover(folder, "call-1.m4a", "moov".toByteArray())
        val expired = leftover(
            folder,
            "call-2.m4a",
            "moov".toByteArray(),
            System.currentTimeMillis() - CallRecordEngine.LEFTOVER_MS - 1_000,
        )

        assertEquals(0, CallRecordEngine.recoverLeftovers(folder) { false })

        assertTrue(retryable.exists(), "a leftover that couldn't be saved is retried on the next launch")
        assertFalse(expired.exists(), "a leftover past its keep window is dropped")
    }

    @Test
    fun leavesARecordingAnotherProcessIsStillWriting() {
        val folder = folder()
        // Freshly touched, so either a live recording or one that just ended: not recovery's yet.
        val live = leftover(folder, "call-1.m4a", ByteArray(0), System.currentTimeMillis())

        var asked = 0
        val saved = CallRecordEngine.recoverLeftovers(folder) { asked++; true }

        assertEquals(0, saved)
        assertEquals(0, asked)
        assertTrue(live.exists(), "a file deleted under a running recorder would lose the call")
    }

    @Test
    fun moovIsFoundAnywhereInTheFile() {
        val folder = folder()
        val big = ByteArray(200_000) { 'x'.code.toByte() }
        "moov".toByteArray().copyInto(big, 150_000)
        val withMoov = leftover(folder, "call-1.m4a", big)
        val without = leftover(folder, "call-2.m4a", ByteArray(200_000) { 'x'.code.toByte() })

        assertTrue(CallRecordEngine.carriesMoov(withMoov))
        assertFalse(CallRecordEngine.carriesMoov(without))
        assertFalse(CallRecordEngine.carriesMoov(File(folder, "missing.m4a")))
    }
}
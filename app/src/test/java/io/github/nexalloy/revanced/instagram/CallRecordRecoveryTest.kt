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

    private fun leftover(folder: File, name: String, bytes: ByteArray, modified: Long = System.currentTimeMillis()): File =
        File(folder, name).apply {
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
    fun keepsAFreshLeftoverItCouldNotSaveAndDropsAnOldOne() {
        val folder = folder()
        val fresh = leftover(folder, "call-1.m4a", "moov".toByteArray())
        val old = leftover(
            folder,
            "call-2.m4a",
            "moov".toByteArray(),
            System.currentTimeMillis() - CallRecordEngine.LEFTOVER_MS - 1_000,
        )

        assertEquals(0, CallRecordEngine.recoverLeftovers(folder) { false })

        assertTrue(fresh.exists(), "a leftover that couldn't be saved is retried on the next launch")
        assertFalse(old.exists(), "a leftover past its keep window is dropped")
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
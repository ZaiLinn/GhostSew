package io.github.nexalloy.revanced.instagram

import java.io.File
import java.nio.ByteBuffer
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * A recording that couldn't be published used to sit in Instagram's private cache until some later
 * recording's start swept it, with nothing to open it. Now the next launch publishes what it can and
 * drops what nothing can play — once, no matter how many processes run recovery, and never a file a
 * recorder is still writing.
 */
class CallRecordRecoveryTest {
    private fun folder(): File = Files.createTempDirectory("nexalloy-calls").toFile()

    private fun box(type: String, payload: ByteArray = ByteArray(0)): ByteArray =
        ByteBuffer.allocate(8 + payload.size)
            .putInt(8 + payload.size)
            .put(type.toByteArray(Charsets.US_ASCII))
            .put(payload)
            .array()

    /** A finished MP4 as the muxer writes one: ftyp, the sound, then moov. */
    private fun finishedRecording(): ByteArray =
        box("ftyp", "M4A isom".toByteArray()) + box("mdat", ByteArray(256)) + box("moov", ByteArray(64))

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
        val good = leftover(folder, "call-1.m4a", finishedRecording())

        val saved = CallRecordEngine.recoverLeftovers(folder) { it == good }

        assertEquals(1, saved)
        assertFalse(good.exists(), "a published recording's scratch copy goes away")
        assertFalse(
            File(folder, "call-1.m4a" + CallRecordEngine.SCRATCH_LOCK_SUFFIX).exists(),
            "the claim goes with the file",
        )
    }

    @Test
    fun dropsAnInterruptedLeftoverWithoutAMoovBox() {
        val folder = folder()
        val interrupted = leftover(
            folder,
            "call-1.m4a",
            box("ftyp", "M4A isom".toByteArray()) + box("mdat", ByteArray(256)),
        )

        var asked = 0
        val saved = CallRecordEngine.recoverLeftovers(folder) { asked++; true }

        assertEquals(0, saved)
        assertEquals(0, asked, "an unplayable leftover is never offered to the publisher")
        assertFalse(interrupted.exists())
    }

    @Test
    fun moovLettersInsideMediaDataAreNotAFinishedFile() {
        val folder = folder()
        // The bytes an mdat payload can hold by accident: the four letters, not the box.
        val decoy = leftover(
            folder,
            "call-1.m4a",
            box("ftyp", "M4A isom".toByteArray()) + box("mdat", "....moov....".toByteArray()),
        )

        assertEquals(Mp4Check.CORRUPT, CallRecordEngine.mp4Check(decoy))
        var asked = 0
        CallRecordEngine.recoverLeftovers(folder) { asked++; true }
        assertEquals(0, asked)
        assertFalse(decoy.exists())
    }

    @Test
    fun aBrokenBoxStructureIsCorruptNotAPlayableFile() {
        val folder = folder()
        val ftyp = box("ftyp", "M4A isom".toByteArray())
        // A box claiming far more bytes than the file holds.
        val overrun = ByteBuffer.allocate(8).putInt(1_000_000).put("moov".toByteArray()).array()
        val broken = leftover(folder, "call-1.m4a", ftyp + overrun)

        assertEquals(Mp4Check.CORRUPT, CallRecordEngine.mp4Check(broken))
        assertEquals(Mp4Check.PLAYABLE, CallRecordEngine.mp4Check(leftover(folder, "call-2.m4a", finishedRecording())))
    }

    @Test
    fun aFileThatCannotBeReadIsUnreadableNotCorrupt() {
        val folder = folder()
        assertEquals(Mp4Check.UNREADABLE, CallRecordEngine.mp4Check(File(folder, "missing.m4a")))
    }

    @Test
    fun anUnreadableLeftoverIsKept() {
        val folder = folder()
        val unreadable = leftover(folder, "call-1.m4a", finishedRecording())
        assertTrue(unreadable.setReadable(false), "the test needs a file the process can't read")
        try {
            if (unreadable.canRead()) return // running as root: every file is readable
            var asked = 0
            CallRecordEngine.recoverLeftovers(folder) { asked++; true }
            assertEquals(0, asked)
            assertTrue(unreadable.exists(), "a read failure must never cost a recording")
        } finally {
            unreadable.setReadable(true)
        }
    }

    @Test
    fun keepsALeftoverItCouldNotSaveYetAndDropsAnExpiredOne() {
        val folder = folder()
        val retryable = leftover(folder, "call-1.m4a", finishedRecording())
        val expired = leftover(
            folder,
            "call-2.m4a",
            finishedRecording(),
            System.currentTimeMillis() - CallRecordEngine.LEFTOVER_MS - 1_000,
        )

        assertEquals(0, CallRecordEngine.recoverLeftovers(folder) { false })

        assertTrue(retryable.exists(), "a leftover that couldn't be saved is retried on the next launch")
        assertFalse(expired.exists(), "a leftover past its keep window is dropped")
    }

    @Test
    fun leavesARecordingJustTouchedAlone() {
        val folder = folder()
        val live = leftover(folder, "call-1.m4a", ByteArray(0), System.currentTimeMillis())

        var asked = 0
        assertEquals(0, CallRecordEngine.recoverLeftovers(folder) { asked++; true })
        assertEquals(0, asked)
        assertTrue(live.exists())
    }

    @Test
    fun leavesARecordingAnotherProcessHoldsTheClaimOnAlone() {
        val folder = folder()
        // Bytes that don't change during a quiet stretch of a call: freshness alone can't protect it.
        val held = leftover(folder, "call-1.m4a", ByteArray(0))
        val claim = assertNotNull(CallRecordEngine.lockForWriting(held))
        try {
            var asked = 0
            assertEquals(0, CallRecordEngine.recoverLeftovers(folder) { asked++; true })
            assertEquals(0, asked, "a locked recording is never read or published")
            assertTrue(held.exists())
        } finally {
            claim.close()
        }
    }

    @Test
    fun onlyOneProcessPublishesTheSameRecording() {
        val folder = folder()
        leftover(folder, "call-1.m4a", finishedRecording())
        var published = 0
        var secondProcessSaved = -1

        val firstProcessSaved = CallRecordEngine.recoverLeftovers(folder) {
            published++
            // A second Instagram process starts its recovery while this one is publishing.
            secondProcessSaved = CallRecordEngine.recoverLeftovers(folder) {
                published++
                true
            }
            true
        }

        assertEquals(1, published, "the same recording must not be published twice")
        assertEquals(1, firstProcessSaved)
        assertEquals(0, secondProcessSaved)
    }

    @Test
    fun anEmptyFolderIsANoOp() {
        val folder = folder()
        var asked = 0
        assertEquals(0, CallRecordEngine.recoverLeftovers(folder) { asked++; true })
        assertEquals(0, asked)
        assertTrue(folder.listFiles().isNullOrEmpty())
    }

    @Test
    fun aClaimLeftWithoutItsRecordingIsCleared() {
        val folder = folder()
        val orphan = leftover(folder, "call-1.m4a" + CallRecordEngine.SCRATCH_LOCK_SUFFIX, ByteArray(0))

        assertEquals(0, CallRecordEngine.recoverLeftovers(folder) { true })

        assertFalse(orphan.exists())
    }
}
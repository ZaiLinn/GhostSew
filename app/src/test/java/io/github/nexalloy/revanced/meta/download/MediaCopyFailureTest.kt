package io.github.nexalloy.revanced.meta.download

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/**
 * `copyVerified` both reads the response and writes the phone's file. A network error while reading
 * used to be reported as a storage failure (and the other way round), so the two halves are told
 * apart where the read and the write actually happen.
 */
class MediaCopyFailureTest {
    @Test
    fun aReadFailureBelongsToTheSource() {
        val input = object : InputStream() {
            override fun read(): Int = throw IOException("connection reset")
        }
        val failure = assertFailsWith<MediaSourceException> {
            IgxMediaSaver.copyVerified(input, ByteArrayOutputStream(), -1)
        }
        assertEquals("connection reset", failure.cause?.message)
    }

    @Test
    fun aWriteFailureBelongsToTheStorage() {
        val input = ByteArrayInputStream(ByteArray(4_096))
        val output = object : OutputStream() {
            override fun write(b: Int) = throw IOException("No space left on device")
        }
        val failure = assertFailsWith<MediaStorageException> {
            IgxMediaSaver.copyVerified(input, output, 4_096)
        }
        assertEquals("No space left on device", failure.cause?.message)
    }

    @Test
    fun aShortResponseBelongsToTheSource() {
        val input = ByteArrayInputStream(ByteArray(10))
        assertFailsWith<MediaSourceException> {
            IgxMediaSaver.copyVerified(input, ByteArrayOutputStream(), 100)
        }
    }

    @Test
    fun anEmptyResponseBelongsToTheSource() {
        assertFailsWith<MediaSourceException> {
            IgxMediaSaver.copyVerified(ByteArrayInputStream(ByteArray(0)), ByteArrayOutputStream(), 0)
        }
    }

    @Test
    fun aCompleteCopyAnswersItsLengthAndWritesEveryByte() {
        val bytes = ByteArray(70_000) { (it % 251).toByte() }
        val output = ByteArrayOutputStream()
        assertEquals(70_000L, IgxMediaSaver.copyVerified(ByteArrayInputStream(bytes), output, 70_000))
        assertEquals(70_000, output.size())
    }

    @Test
    fun anUnknownLengthIsCopiedWithoutCheckingTheLength() {
        val output = ByteArrayOutputStream()
        assertEquals(3L, IgxMediaSaver.copyVerified(ByteArrayInputStream(byteArrayOf(1, 2, 3)), output, -1))
    }
}
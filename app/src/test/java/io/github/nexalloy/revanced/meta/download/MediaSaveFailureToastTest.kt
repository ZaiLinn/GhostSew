package io.github.nexalloy.revanced.meta.download

import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/**
 * A failed save has to say what actually failed: a phone with no room left, a MediaStore row the
 * system refused, and an expired CDN link all used to read "link expired or network error".
 */
class MediaSaveFailureToastTest {
    @Test
    fun storageFailuresAreNotReportedAsExpiredLinks() {
        val storage = IgxMediaSaver.saveFailureToast(MediaStorageException("no space left"))
        val source = IgxMediaSaver.saveFailureToast(MediaSourceException("HTTP 410"))

        assertNotEquals(source, storage)
        assertTrue(storage.first.contains("存储"), "storage failures name the phone's storage: ${storage.first}")
        assertTrue(storage.second.contains("storage"), "storage failures name the phone's storage: ${storage.second}")
        assertTrue(source.first.contains("链接"), "source failures name the link: ${source.first}")
        assertTrue(source.second.contains("link"), "source failures name the link: ${source.second}")
    }

    @Test
    fun theRemainingKindsKeepTheirOwnMessages() {
        assertEquals(
            "保存失败：存储权限不足",
            IgxMediaSaver.saveFailureToast(SecurityException("denied")).first,
        )
        assertEquals(
            "保存失败，请重试",
            IgxMediaSaver.saveFailureToast(IOException("unclassified")).first,
            "a plain IOException must not claim the link expired",
        )
        assertEquals(
            "保存失败，请重试",
            IgxMediaSaver.saveFailureToast(IllegalStateException("odd")).first,
        )
    }

    @Test
    fun theTypedFailuresStillReadAsIOFailures() {
        // Callers that keep the old `is IOException` handling must keep working.
        assertTrue(IOException::class.java.isAssignableFrom(MediaStorageException::class.java))
        assertTrue(IOException::class.java.isAssignableFrom(MediaSourceException::class.java))
    }
}
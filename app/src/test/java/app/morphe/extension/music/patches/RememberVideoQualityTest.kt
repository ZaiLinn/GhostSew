package app.morphe.extension.music.patches

import app.morphe.extension.music.patches.RememberVideoQualityPatch.VideoQualityInterface
import app.morphe.extension.music.patches.RememberVideoQualityPatch.applyDefaultQuality
import app.morphe.extension.music.patches.RememberVideoQualityPatch.newVideoStarted
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class RememberVideoQualityTest {
    private val qualities = arrayOf(-2, 1080, 360, 720).map { value ->
        VideoQualityInterface { value }
    }.toTypedArray()

    @Test
    fun `failed selection retries once without reentering or overriding later choices`() {
        newVideoStarted("retry")
        assertFailsWith<IllegalStateException> {
            applyDefaultQuality(qualities, { error("listener unavailable") }, 0, 900)
        }
        val applied = mutableListOf<Int>()
        val index = applyDefaultQuality(qualities, {
            applied.add(it)
            assertEquals(0, applyDefaultQuality(qualities, { error("recursive") }, 0, 900))
        }, 0, 900)
        assertEquals(3, index)
        assertEquals(listOf(720), applied)
        newVideoStarted("retry")
        assertEquals(1, applyDefaultQuality(qualities, { error("duplicate") }, 1, 900))
    }

    @Test
    fun `empty menu defers selection and automatic keeps the host choice`() {
        newVideoStarted("low")
        assertEquals(0, applyDefaultQuality(emptyArray(), { error("empty") }, 0, 144))
        assertEquals(2, applyDefaultQuality(qualities, { assertEquals(360, it) }, 0, 144))
        newVideoStarted("auto")
        assertEquals(1, applyDefaultQuality(qualities, { error("auto") }, 1, -2))
        assertEquals(1, applyDefaultQuality(qualities, { error("already handled") }, 1, 720))
    }
}

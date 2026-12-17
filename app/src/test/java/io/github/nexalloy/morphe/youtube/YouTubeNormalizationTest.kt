package io.github.nexalloy.morphe.youtube

import io.github.nexalloy.morphe.youtube.video.drc.bypassYouTubeNormalization
import kotlin.test.Test
import kotlin.test.assertContentEquals

class YouTubeNormalizationTest {
    @Test
    fun bypassOnlyClearsTrackMetadata() {
        val config = Any()
        for (volume in listOf(0f, 0.35f, 1f)) {
            for (force in listOf(false, true)) {
                val args = arrayOf<Any?>(Any(), config, volume, force)
                bypassYouTubeNormalization(args)
                assertContentEquals(arrayOf<Any?>(null, config, volume, force), args)
            }
        }
    }
}

package io.github.nexalloy.morphe.music

import io.github.nexalloy.morphe.music.video.drc.useUnnormalizedMusicVolume

import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Test

class MusicNormalizationTest {
    @Test
    fun bypassPreservesMuteFadeAndFullVolume() {
        val config = Any()
        for (volume in listOf(0f, 0.35f, 1f)) {
            for (force in listOf(false, true)) {
                val args = arrayOf<Any?>(Any(), config, volume, force)
                useUnnormalizedMusicVolume(args)
                assertArrayEquals(arrayOf<Any?>(null, config, volume, force), args)
            }
        }
    }
}

package io.github.nexalloy.morphe.music.interaction.casting

import org.junit.jupiter.api.Test
import java.nio.file.Files
import kotlin.test.assertTrue

/**
 * Source-level guard for the music casting patch. The MDX Cast button click and the audio
 * focus change are intercepted at the method boundary and forwarded to the extension adapter;
 * this test pins the patch identifier and the casting preference key so the preference toggle
 * audit stays covered. The Sonos / UPnP speaker stack is a deferred integration step.
 */
class CastingPatchTest {
    private val source = Files.readString(
        java.nio.file.Path.of("src/main/java/io/github/nexalloy/morphe/music/interaction/casting/CastingPatch.kt")
    )

    @Test
    fun `casting patch registers the Casting preference`() {
        assertTrue(source.contains("val castingPatch"), "patch identifier missing")
        assertTrue(source.contains("morphe_music_casting"), "casting switch missing")
    }

    @Test
    fun `casting adapter entry points are forwarded from the patch`() {
        assertTrue(source.contains("CastingPatch.onCastButtonClick"), "Cast button click hook not wired")
        assertTrue(source.contains("CastingPatch.deferAudioFocusChange"), "focus change hook not wired")
        assertTrue(source.contains("CastingPatch::onSetMetadata"), "metadata hook not wired")
        assertTrue(source.contains("CastingPatch::onSetPlaybackState"), "playback state hook not wired")
    }
}

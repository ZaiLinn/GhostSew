package io.github.nexalloy.morphe.music.interaction.scrobbling

import org.junit.jupiter.api.Test
import java.nio.file.Files
import kotlin.test.assertTrue

/**
 * Source-level guard for the music scrobbling patch. The runtime hooks are exercised through
 * the media session hooks and the shared like/dislike endpoint parser; this test pins the
 * patch identifier and the preference keys the patch registers so the preference toggle
 * audit stays covered.
 */
class ScrobblingPatchTest {
    private val source = Files.readString(
        java.nio.file.Path.of("src/main/java/io/github/nexalloy/morphe/music/interaction/scrobbling/ScrobblingPatch.kt")
    )

    @Test
    fun `scrobbling patch registers ListenBrainz and Lastfm preferences`() {
        assertTrue(source.contains("val scrobblingPatch"), "patch identifier missing")
        assertTrue(source.contains("morphe_music_listenbrainz_enabled"), "ListenBrainz switch missing")
        assertTrue(source.contains("morphe_music_lastfm_enabled"), "Last.fm switch missing")
        assertTrue(source.contains("morphe_music_lastfm_love_on_like"), "love-on-like switch missing")
        assertTrue(source.contains("morphe_music_scrobbling_metadata_cleanup"), "metadata cleanup switch missing")
        assertTrue(source.contains("morphe_music_scrobbling_custom_regex"), "custom regex preference missing")
    }

    @Test
    fun `scrobbling extension entry points are forwarded from the patch`() {
        assertTrue(source.contains("ScrobblePatch::onSetMetadata"), "metadata hook not wired")
        assertTrue(source.contains("ScrobblePatch::onSetPlaybackState"), "playback state hook not wired")
        assertTrue(source.contains("ScrobblePatch.onLikeClicked"), "like click hook not wired")
    }
}

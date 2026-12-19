package io.github.nexalloy.revanced.instagram

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PlaybackQualityTest {
    private val manifest = """
        <MPD xmlns="urn:mpeg:dash:schema:mpd:2011"><Period>
          <AdaptationSet mimeType="video/mp4">
            <Representation width="720" height="1280" bandwidth="500" id="small"/>
            <Representation width="1080" height="1920" bandwidth="200" id="low"/>
            <Representation width="1080" height="1920" bandwidth="300" id="best">
              <BaseURL>https://example.org/a?x=1&amp;y=2</BaseURL>
            </Representation>
            <Representation codecs="vp09" width="720" height="1280" id="alternate"/>
          </AdaptationSet>
          <AdaptationSet mimeType="audio/mp4"><Representation id="audio"/></AdaptationSet>
        </Period></MPD>
    """.trimIndent()

    @Test fun keepsBestVideoAndAudio() {
        val result = highestVideoManifest(manifest)
        for (id in listOf("small", "low")) assertFalse("id=\"$id\"" in result)
        for (id in listOf("best", "alternate", "audio")) assertTrue("id=\"$id\"" in result)
        assertTrue("x=1&amp;y=2" in result)
        assertEquals(result, highestVideoManifest(result))
    }

    @Test fun preservesUnsupportedInputs() {
        for (input in listOf("url", "<MPD>", "<!DOCTYPE MPD>$manifest",
            manifest.replace("<MPD ", "<MPD type=\"dynamic\" "), manifest.replace("width=", "unknown="))) {
            assertEquals(input, highestVideoManifest(input))
        }
    }

    @Test fun restrictsPlaybackOrigins() {
        for (name in listOf("clips_viewer_clips_tab", "REELS", "explore_grid", "explore_viewer")) {
            assertTrue(isReelsOrExplore(name))
        }
        for (name in listOf(null, "feed_timeline", "reel_viewer", "direct", "explorer")) {
            assertFalse(isReelsOrExplore(name))
        }
    }
}

package app.morphe.extension.youtube.patches

import app.morphe.extension.shared.innertube.PlayerResponseOuterClass.StreamTag
import app.morphe.extension.shared.innertube.PlayerResponseOuterClass.StreamTags
import app.morphe.extension.youtube.patches.utils.requests.CaptionTrackRequest.Line
import java.util.Base64
import kotlin.test.*

class TranscriptAndAudioTest {
    @Test fun searchKeepsPlaybackTimeAndIgnoresCase() {
        val lines = listOf(Line(10, 400, "第一行"), Line(500, 50, "Hello 世界"))
        assertEquals(lines, TranscriptSearchPatch.matches(lines, ""))
        assertEquals(500L, TranscriptSearchPatch.matches(lines, " HELLO 世 ").single().startMs())
        assertTrue(TranscriptSearchPatch.matches(lines, "missing").isEmpty())
    }

    @Test fun downloadLanguageHonorsRegionAndScript() {
        val tags = StreamTags.newBuilder().addTags(StreamTag.newBuilder().setKey("lang").setValue("zh-Hant"))
        val audio = AudioTrackTags.parse(Base64.getUrlEncoder().encodeToString(tags.build().toByteArray()))
        assertTrue(audio.isLanguage("zh"))
        assertTrue(audio.isLanguage("zh_Hant"))
        assertFalse(audio.isLanguage("zh-Hans"))
        assertFalse(AudioTrackTags.parse(null).isLanguage("en"))
    }
}

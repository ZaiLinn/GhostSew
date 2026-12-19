/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6593
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics.requests;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import org.junit.jupiter.api.Test;

import app.morphe.extension.music.patches.lyrics.model.Lyrics;

class LyricsProviderEntitiesTest {
    @Test
    void simpMusicDecodesOnce() {

        Lyrics parsed = SimpMusicProvider.parseLrc(
                "[00:00.00] <00:00.00>It&apos;s <00:00.50>&amp;apos;\n", "vid");
        assertNotNull(parsed);
        assertEquals("It's &apos;", parsed.lines().get(0).text());
    }

    @Test
    public void parseDecodedPayloadsDoesNotDoubleDecodeXmlWrappedEntities() {
        String xmlWrappedQrc = "<QrcInfos><LyricInfo>"
                + "<Lyric_1 LyricType=\"1\" LyricContent=\"[1000,1000]It&apos;s (1000,500)&amp;apos;(1500,500)\"/>"
                + "</LyricInfo></QrcInfos>";
        Lyrics qrcLyrics = QQProvider.parseDecodedPayloads(
                xmlWrappedQrc, null, null, null, false);
        assertNotNull(qrcLyrics);
        assertEquals("It's &apos;", qrcLyrics.lines().get(0).text());

        String xmlWrappedLrc = "<QrcInfos><LyricInfo>"
                + "<Lyric_1 LyricType=\"1\" LyricContent=\"[00:01.00]It&apos;s &amp;apos;\"/>"
                + "</LyricInfo></QrcInfos>";
        Lyrics lrcLyrics = QQProvider.parseDecodedPayloads(
                xmlWrappedLrc, null, null, null, false);
        assertNotNull(lrcLyrics);
        assertEquals("It's &apos;", lrcLyrics.lines().get(0).text());
    }
}

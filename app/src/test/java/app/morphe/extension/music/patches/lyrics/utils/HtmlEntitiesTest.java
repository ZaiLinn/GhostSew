/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6593
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics.utils;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

import org.junit.jupiter.api.Test;
import java.util.List;
import app.morphe.extension.music.patches.lyrics.parsers.KRCParser;
import app.morphe.extension.music.patches.lyrics.parsers.LRCParser;
import app.morphe.extension.music.patches.lyrics.model.LyricsLine;

public class HtmlEntitiesTest {

    @Test
    public void decodeReturnsNullAndSamePlainStringUnchanged() {
        assertNull(HtmlEntities.decode(null));
        assertEquals("", HtmlEntities.decode(""));
        String plain = "It's true";
        assertSame(plain, HtmlEntities.decode(plain));
        String unknown = "Tom & Jerry; &unknown;";
        assertSame(unknown, HtmlEntities.decode(unknown));
    }

    @Test
    public void decodeHandlesNamedNumericAndHexEntities() {
        assertEquals("It's \"true\" & <loud>\u00A0’‘”“–—…",
                HtmlEntities.decode(
                        "It&apos;s &quot;true&quot; &amp; &lt;loud&gt;&nbsp;"
                                + "&rsquo;&lsquo;&rdquo;&ldquo;&ndash;&mdash;&hellip;"));
        assertEquals("I'm here 😀", HtmlEntities.decode("I&#39;m here &#x1F600;"));
        assertEquals("It's", HtmlEntities.decode("It&#x27;s"));
        assertEquals("It's", HtmlEntities.decode("It&APOS;s"));
    }

    @Test
    public void decodeDoesNotDoubleUnescapeAmpersandSequences() {
        assertEquals("&apos;", HtmlEntities.decode("&amp;apos;"));
        assertEquals("Tom & It's", HtmlEntities.decode("Tom & It&apos;s"));
        assertEquals("&#+39; &#-1; &#55296;", HtmlEntities.decode("&#+39; &#-1; &#55296;"));
    }

    @Test
    public void decodeHandlesMultipleAndMixedEntities() {
        assertEquals("AB", HtmlEntities.decode("&#65;&#66;"));
        assertEquals("A&B", HtmlEntities.decode("&#65;&amp;&#66;"));
        assertEquals("J", HtmlEntities.decode("&#x4a;"));
        assertEquals("B", HtmlEntities.decode("&#X42;"));
    }

    @Test
    public void decodeKeepsInvalidNumericEntities() {
        assertEquals("&#xZZZ;", HtmlEntities.decode("&#xZZZ;"));
        assertEquals("&#abc;", HtmlEntities.decode("&#abc;"));
        assertEquals("&#9999999;", HtmlEntities.decode("&#9999999;"));
        assertEquals("&#x;", HtmlEntities.decode("&#x;"));
        assertEquals("&#0;", HtmlEntities.decode("&#0;"));
        assertEquals("&#xFFFFFFFFFF;", HtmlEntities.decode("&#xFFFFFFFFFF;"));
    }

    @Test
    public void parseSyncedAndPlainDecodeHtmlEntitiesWithoutBreakingWordTags() {
        List<LyricsLine> synced = LRCParser.parseSynced(
                "[00:14.41]<00:14.41>It&apos;s <00:14.96>2 &lt; 3 &amp; &quot;true&quot;");
        assertEquals(1, synced.size());
        LyricsLine line = synced.get(0);
        assertEquals("It's 2 < 3 & \"true\"", line.text());
        assertEquals("It's", line.words().get(0).text());
        assertEquals("2 < 3 & \"true\"", line.words().get(1).text());

        List<LyricsLine> plain = LRCParser.parsePlain("It&apos;s true &#39;n&#x27; roll");
        assertEquals(1, plain.size());
        assertEquals("It's true 'n' roll", plain.get(0).text());
    }

    @Test
    public void parseDecodesHtmlEntitiesInWordsAndPlainLines() {
        List<LyricsLine> wordSynced = KRCParser.parse(
                "[14416,9478]<0,550,0>It&apos;s <550,1439,0>&quot;true&quot; &amp; fine");
        assertEquals(1, wordSynced.size());
        LyricsLine line = wordSynced.get(0);
        assertEquals("It's \"true\" & fine", line.text());
        assertEquals("It's ", line.words().get(0).text());
        assertEquals("\"true\" & fine", line.words().get(1).text());

        List<LyricsLine> plain = KRCParser.parse("[1000,500]Don&#39;t look &lt;back&gt;");
        assertEquals(1, plain.size());
        assertEquals("Don't look <back>", plain.get(0).text());
    }
}

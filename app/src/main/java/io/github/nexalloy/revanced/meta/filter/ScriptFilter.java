package io.github.nexalloy.revanced.meta.filter;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.BitSet;

/**
 * Ported from Threads Sieve (dev.threads.sieve.ScriptFilter).
 * Character evidence, not a claim to infer a writer's locale or identity.
 */
public final class ScriptFilter {
    private final BitSet simplified = new BitSet();
    private final BitSet traditional = new BitSet();

    public ScriptFilter(InputStream dictionary) throws IOException {
        try (BufferedReader reader =
                     new BufferedReader(new InputStreamReader(dictionary, StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                int tab = line.indexOf('\t');
                if (line.startsWith("#") || tab <= 0) continue;
                int key = line.codePointAt(0);
                boolean different = false, shared = false;
                for (int at = tab + 1; at < line.length(); ) {
                    if (line.charAt(at) <= ' ') {
                        at++;
                        continue;
                    }
                    int cp = line.codePointAt(at);
                    if (cp != key) {
                        traditional.set(cp);
                        different = true;
                    } else {
                        shared = true;
                    }
                    int space = line.indexOf(' ', at);
                    if (space < 0) break;
                    at = space + 1;
                }
                if (different && !shared) simplified.set(key);
            }
        }
        BitSet overlap = (BitSet) simplified.clone();
        overlap.and(traditional);
        simplified.andNot(overlap);
        traditional.andNot(overlap);
    }

    /**
     * Character evidence, not a claim to infer a writer's locale or identity.
     *
     * Three signals:
     *  1. Kana: Japanese writing always mixes kanji with kana, so a text with kana
     *     is Japanese and never blocked (the OpenCC variant sets overlap heavily
     *     with Japanese kanji and would otherwise swallow any post quoting them).
     *  2. Script-only characters: text with simplified-only or traditional-only
     *     characters is classified by them; text mixing both scripts hits either
     *     filter.
     *  3. Ambiguity: text whose Han characters are all shared by both scripts
     *     (e.g. "打死我也不信") is literally identical in either script, so it
     *     carries no evidence and is never blocked by a single-sided filter.
     */
    public boolean blocks(CharSequence text, boolean blockSimplified, boolean blockTraditional) {
        return matches(text, blockSimplified, blockTraditional, blockSimplified && blockTraditional);
    }

    // The two independent switches historically ran in sequence. Shared Han alone
    // must still pass both switches, unlike the explicit all-Han mode of blocks().
    boolean blocksEither(CharSequence text) {
        return matches(text, true, true, false);
    }

    private boolean matches(CharSequence text, boolean s, boolean t, boolean allHan) {
        if (text == null || (!s && !t)) return false;
        boolean han = false, evidence = allHan;
        for (int i = 0; i < text.length(); ) {
            int cp = Character.codePointAt(text, i);
            i += Character.charCount(cp);
            if (cp < 128) continue;
            if (isKana(cp)) return false;
            if (!han && isHan(cp)) han = true;
            if (!evidence && ((s && simplified.get(cp)) || (t && traditional.get(cp)))) {
                evidence = true;
            }
        }
        return han && evidence;
    }

    private static boolean isKana(int cp) {
        return (cp >= 0x3041 && cp <= 0x30FF) || cp == 0x3005;
    }

    private static boolean isHan(int cp) {
        return Character.UnicodeScript.of(cp) == Character.UnicodeScript.HAN;
    }
}

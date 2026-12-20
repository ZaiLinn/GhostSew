package io.github.nexalloy.revanced.twitter.links

import io.github.nexalloy.activity.TextSetting
import io.github.nexalloy.activity.appExtraSettings
import io.github.nexalloy.revanced.twitter.X_PACKAGE
import org.junit.jupiter.api.Test
import kotlin.test.*

class XLinksTest {
    @Test fun `cleaning preserves raw parameters fragments and media paths`() {
        val clean = ShareLinks(true, "")
        assertEquals("https://x.com/user/status/42/photo/1?ref=a%2Fb&ref=b+c#top",
            clean.rewrite("https://x.com/user/status/42/photo/1?s=1&ref=a%2Fb&t=2&ref=b+c&a=3&s=4#top"))
        assertEquals("https://twitter.com/i/web/status/1", clean.rewrite("https://twitter.com/i/web/status/1?s=2"))
    }

    @Test fun `custom host works independently and across repeated share hooks`() {
        val original = "https://x.com/i/status/42?s=1"
        assertEquals("https://fxtwitter.com/i/status/42?s=1", ShareLinks(false, " FXTwitter.com ").rewrite(original))
        val both = ShareLinks(true, "fx.example.com")
        val final = both.rewrite(original)
        assertEquals("https://fx.example.com/i/status/42", final)
        assertEquals(final, both.rewrite(final))
        for (host in listOf("", "domain/path", "https://x.com", "a@b.com", ".org", "a:443", "-x.com")) {
            assertEquals(original, ShareLinks(false, host).rewrite(original))
        }
    }

    @Test fun `leave unrelated or malformed links alone`() {
        val links = ShareLinks(true, "fx.example.com")
        for (url in listOf("https://x.com.evil.org/a/status/1?s=1", "https://x.com/explore?s=1", "invalid",
            "https://user@x.com/a/status/1", "https://x.com/i/status/abc", "https://example.org/i/status/2")) {
            assertEquals(url, links.rewrite(url))
        }
    }

    @Test fun `only genuine short links with web destinations expand`() {
        val target = "https://example.org/page?lang=zh#top"
        assertEquals(target, expandedTarget("https://t.co/a", target))
        for (bad in listOf("https://t.co.evil.org/a", "https://example.org", "invalid")) {
            assertNull(expandedTarget(bad, target))
        }
        for (bad in listOf("", "javascript:alert(1)", "intent://example", "https://t.co/b", "https://x.com@evil.org")) {
            assertNull(expandedTarget("https://t.co/a", bad))
        }
    }

    @Test fun `sharing defaults retain official domain and enable cleaning only`() {
        val field = appExtraSettings(X_PACKAGE).filterIsInstance<TextSetting>().single { it.key == X_SHARE_DOMAIN }
        assertEquals("", field.defaultValue)
        assertTrue(XCleanShares.use)
        assertFalse(XCustomShareDomain.use)
        assertFalse(XOpenExpandedLinks.use)
    }
}

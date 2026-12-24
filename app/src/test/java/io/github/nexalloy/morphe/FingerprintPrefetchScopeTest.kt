package io.github.nexalloy.morphe

import org.junit.jupiter.api.Test
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FingerprintPrefetchScopeTest {
    @Test
    fun `host scopes exclude other apps but retain shared dependencies`() {
        val hosts = mapOf(
            "com.google.android.youtube" to "youtube",
            "com.google.android.apps.youtube.music" to "music",
            "com.reddit.frontpage" to "reddit"
        )
        hosts.forEach { (host, app) ->
            val scope = assertNotNull(FingerprintPrefetchScope.forPackage(host))
            hosts.values.forEach { other ->
                val included = scope.includes("io.github.nexalloy.morphe.$other.misc.SampleFingerprint")
                if (app == other) assertTrue(included) else assertFalse(included)
            }
            assertTrue(scope.includes("io.github.nexalloy.morphe.shared.misc.glide.SampleFingerprint"))
            assertFalse(scope.includes("io.github.nexalloy.morphe.${app}extra.SampleFingerprint"))
        }
    }

    @Test
    fun `Reddit excludes media fingerprints and non-morphe hosts isolate their own packages`() {
        val reddit = assertNotNull(FingerprintPrefetchScope.forPackage("com.reddit.frontpage"))
        assertFalse(reddit.includes("io.github.nexalloy.morphe.shared.misc.spoof.SampleFingerprint"))

        val twitter = assertNotNull(FingerprintPrefetchScope.forPackage("com.twitter.android"))
        assertTrue(twitter.includes("io.github.nexalloy.revanced.twitter.ads.SampleFingerprint"))
        assertFalse(twitter.includes("io.github.nexalloy.revanced.instagram.ads.SampleFingerprint"))

        val instagram = assertNotNull(FingerprintPrefetchScope.forPackage("com.instagram.android"))
        assertTrue(instagram.includes("io.github.nexalloy.revanced.instagram.ad.FingerprintsKt"))
        assertTrue(instagram.includes("io.github.nexalloy.revanced.meta.FingerprintsKt"))
        assertFalse(instagram.includes("io.github.nexalloy.revanced.facebook.ad.FingerprintsKt"))

        val facebook = assertNotNull(FingerprintPrefetchScope.forPackage("com.facebook.katana"))
        assertTrue(facebook.includes("io.github.nexalloy.revanced.facebook.ad.FingerprintsKt"))
        assertFalse(facebook.includes("io.github.nexalloy.revanced.instagram.ad.FingerprintsKt"))

        assertNull(FingerprintPrefetchScope.forPackage("com.google.android.apps.photos"))
        assertNull(FingerprintPrefetchScope.forPackage("com.example.unknown"))
    }
}

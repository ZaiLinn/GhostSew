package io.github.nexalloy.revanced.medium

import io.github.nexalloy.ApkContext
import io.github.nexalloy.HostFixture
import io.github.nexalloy.revanced.medium.paywall.MediumFreediumPaywallRedirect
import io.github.nexalloy.revanced.medium.paywall.MediumFreediumRedirector
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import java.io.File
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MediumFreediumTest {
    private fun extractMediumBaseApk(): File? = HostFixture.baseApk(
        env = "MEDIUM_TEST_APK",
        packageName = "com.medium.reader",
        versionName = "4.5.1784911247",
        legacyBundle = "Medium_4.5.1784911247.apks",
        tempPrefix = "medium-base-",
    )

    @Test
    fun `Medium Freedium patch registration, cache, and dedup helpers work`() {
        assertTrue(MediumPatches.contains(MediumFreediumPaywallRedirect))
        assertTrue(MediumFreediumPaywallRedirect.isToggleable)

        assertEquals(
            "https://freedium-mirror.cfd/https://medium.com/@author/post-123",
            MediumFreediumRedirector.buildFreediumUrl(
                "https://freedium-mirror.cfd/",
                "https://medium.com/@author/post-123",
            ),
        )
        assertEquals(
            "https://freedium.cfd/https://medium.com/@author/post-123",
            MediumFreediumRedirector.buildFreediumUrl(
                "https://freedium.cfd",
                "https://medium.com/@author/post-123",
            ),
        )
        assertEquals(
            "https://freedium.net/https://medium.com/@author/post-123",
            MediumFreediumRedirector.buildFreediumUrl(
                "https://freedium.net/",
                "https://freedium.net/https://medium.com/@author/post-123",
            ),
        )

        assertEquals(
            "https://medium.com/@a/b",
            MediumFreediumRedirector.resolvePostUrl("https://medium.com/@a/b", "abc"),
        )
        assertEquals(
            "https://medium.com/p/abc",
            MediumFreediumRedirector.resolvePostUrl(null, "abc"),
        )
        assertNull(MediumFreediumRedirector.resolvePostUrl(null, null))

        // PostMetaData cache: locked posts return URL, unlocked posts return null.
        MediumFreediumRedirector.rememberPostMeta("locked-1", "https://medium.com/@u/locked-1", true)
        MediumFreediumRedirector.rememberPostMeta("free-1", "https://medium.com/@u/free-1", false)
        assertEquals("https://medium.com/@u/locked-1", MediumFreediumRedirector.getLockedPostUrl("locked-1"))
        assertNull(MediumFreediumRedirector.getLockedPostUrl("free-1"))

        // Per-ViewModel one-shot dedup: same ViewModel + post never redirects twice, new ViewModel does.
        val vm1 = Any()
        val vm2 = Any()
        assertTrue(MediumFreediumRedirector.markViewModelRedirected(vm1, "locked-1"))
        assertFalse(MediumFreediumRedirector.markViewModelRedirected(vm1, "locked-1"))
        assertTrue(MediumFreediumRedirector.markViewModelRedirected(vm2, "locked-1"))

        assertTrue(File("src/main/resources/META-INF/xposed/scope.list").readLines().contains("com.medium.reader"))
        assertContains(File("src/main/AndroidManifest.xml").readText(), "com.medium.reader")
    }

    @Test
    fun `Medium Freedium paywall fingerprints resolve uniquely on target APK`() {
        val apk = extractMediumBaseApk()
        assumeTrue(apk?.isFile == true, "Supply Medium base APK via MEDIUM_TEST_APK or app/binaries/")

        ApkContext(apk!!.absolutePath).use { ctx ->
            val bridge = ctx.dexkit

            assertEquals(
                "Lcom/medium/android/core/navigation/s;->i(Lcom/medium/android/core/navigation/s;Landroid/content/Context;Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;Lcom/medium/android/core/models/ReadingContext;I)V",
                mediumNavigateToPostMethod(bridge).descriptor,
            )
            assertTrue(mediumPostMetaDataConstructor(bridge).isConstructor)
            assertEquals(
                "Lcom/medium/android/graphql/fragment/PostMetaData;->isLocked:Ljava/lang/Boolean;",
                mediumPostMetaIsLockedField(bridge).descriptor,
            )
            assertEquals(
                "Lnkb;->p(Lcom/medium/android/graphql/FullPostQuery\$Data;ZLjava/util/ArrayList;)V",
                mediumPostViewModelOnFullPostData(bridge).descriptor,
            )
            assertEquals(
                "Lcom/medium/android/graphql/FullPostQuery\$Data;->post:Lcom/medium/android/graphql/FullPostQuery\$Post;",
                mediumFullPostQueryPostField(bridge).descriptor,
            )
            assertEquals(
                "Lcom/medium/android/graphql/FullPostQuery\$Post;->fullPostData:Lcom/medium/android/graphql/fragment/FullPostData;",
                mediumFullPostDataField(bridge).descriptor,
            )
            assertEquals(
                "Lcom/medium/android/graphql/fragment/FullPostData;->content:Lcom/medium/android/graphql/fragment/FullPostData\$Content;",
                mediumFullPostContentField(bridge).descriptor,
            )
            assertEquals(
                "Lcom/medium/android/graphql/fragment/FullPostData\$Content;->isLockedPreviewOnly:Z",
                mediumFullPostIsLockedPreviewOnlyField(bridge).descriptor,
            )
            assertEquals(
                "Lcom/medium/android/graphql/fragment/FullPostData;->postMetaData:Lcom/medium/android/graphql/fragment/PostMetaData;",
                mediumFullPostMetaDataField(bridge).descriptor,
            )
            assertEquals(
                "Lcom/medium/android/graphql/fragment/PostMetaData;->mediumUrl:Ljava/lang/String;",
                mediumPostMetaUrlField(bridge).descriptor,
            )
            assertEquals(
                "Lcom/medium/android/graphql/fragment/PostMetaData;->id:Ljava/lang/String;",
                mediumPostMetaIdField(bridge).descriptor,
            )
            assertEquals(
                "Lcom/medium/android/donkey/read/web/ExternalWebViewActivity;",
                mediumExternalWebViewActivityClass(bridge).descriptor,
            )
        }
    }
}

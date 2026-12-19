package io.github.nexalloy.revanced.gmail

import io.github.nexalloy.HostFixture
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import org.luckypray.dexkit.DexKitBridge
import java.io.File
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class GmailAdsFingerprintTest {
    @Test
    fun `gmail sponsored ad fingerprints and registration resolve`() {
        val apk = HostFixture.baseApk(
            env = "GMAIL_TEST_APK",
            packageName = "com.google.android.gm",
            versionName = "2026.11.09.1019722178.Release",
            legacyBundle = "Gmail_2026.11.09.1019722178.Release.apks",
            tempPrefix = "gmail-base-",
        )
        assumeTrue(apk != null && apk.isFile, "Supply Gmail base APK via GMAIL_TEST_APK or app/binaries/")

        System.loadLibrary("dexkit")
        DexKitBridge.create(apk!!.absolutePath).use { bridge ->
            assertEquals(
                "Lbdpz;->g()Lcom/google/common/util/concurrent/ListenableFuture;",
                gmailGetAllAds(bridge).descriptor,
            )
            assertEquals(
                "Lbdql;->b()Lcom/google/common/util/concurrent/ListenableFuture;",
                gmailFetchAdsSection(bridge).descriptor,
            )
            assertEquals(
                "Lcixn;-><init>(Ljava/lang/Object;)V",
                gmailImmediateFutureConstructor(bridge).descriptor,
            )
            assertEquals(
                setOf("Lbdql;->a()Lbdqk;", "Lbghu;->a()Lbght;"),
                gmailAdsStatusMethods(bridge).map { it.descriptor }.toSet(),
            )
        }

        assertTrue(File("src/main/resources/META-INF/xposed/scope.list").readLines().contains("com.google.android.gm"))
        assertContains(File("src/main/AndroidManifest.xml").readText(), "com.google.android.gm")
    }
}

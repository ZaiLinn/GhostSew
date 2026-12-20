package io.github.nexalloy.revanced.twitter

import io.github.nexalloy.revanced.twitter.timeline.*
import io.github.nexalloy.revanced.twitter.live.*
import io.github.nexalloy.revanced.twitter.upsell.*
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import org.luckypray.dexkit.DexKitBridge
import java.io.File
import kotlin.test.*
import io.github.nexalloy.revanced.twitter.downloads.*

class X12520FingerprintTest {
    @Test fun `X 12_52_0 resolves shipped hook contracts`() {
        val apk = File(System.getenv("X_TEST_APK") ?: "binaries/com.twitter.android_12.52.0-prod.01.apk")
        assumeTrue(apk.isFile, "Supply X 12.52.0 base APK")
        System.loadLibrary("dexkit")
        DexKitBridge.create(apk.absolutePath).use { bridge ->
            verifyXContracts(bridge)
            with(bridge) {
                assertEquals("Lcom/x/video/tab/r0;->h()V", XVideoCloseMenuFingerprint.run().descriptor)
                assertEquals(13, XHomeLiveBannerFingerprint.run().paramTypeNames.size)
                assertEquals("Lcom/x/urt/q0;->O0(Ljava/util/List;)Ljava/util/List;", XHomeBatchFingerprint.run().descriptor)
                assertEquals("Lcom/x/postdetail/t;->N0(Lcom/x/urt/s3;)Lcom/x/urt/s3;", xCommentBoundaryMethod(bridge).descriptor)
                assertEquals("com.x.home.tabbed.r", XUpgradeProducerFingerprint.run().declaredClassName)
                val fields = xTimelineModuleFields(bridge)
                assertEquals(9, fields.size)
                assertEquals(xTimelineModuleConstructor(bridge).paramTypeNames, fields.map { it.typeName })
            }
        }
    }

    @Test fun `registered Facebook and X packages are visible and in Xposed scope`() {
        val manifest = File("src/main/AndroidManifest.xml").readText()
        val scopes = File("src/main/resources/META-INF/xposed/scope.list").readLines()
        for (pkg in listOf("com.twitter.android", "com.facebook.katana")) {
            assertContains(scopes, pkg)
            assertContains(manifest, "<package android:name=\"$pkg\" />")
        }
    }
}

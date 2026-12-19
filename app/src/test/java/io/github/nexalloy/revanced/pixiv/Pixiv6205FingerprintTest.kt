package io.github.nexalloy.revanced.pixiv

import io.github.nexalloy.revanced.pixiv.ad.pixivAdGate
import io.github.nexalloy.revanced.pixiv.ad.pixivMainOnCreate
import java.io.File
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.luckypray.dexkit.DexKitBridge
import kotlin.test.*

class Pixiv6205FingerprintTest {
    @Test fun `6_205 ad gate and main entry resolve`() {
        val apk = File(System.getenv("PIXIV_TEST_APK") ?: "binaries/jp.pxv.android_6.205.0.apk")
        assumeTrue(apk.isFile, "Supply Pixiv 6.205.0 APK through PIXIV_TEST_APK")
        System.loadLibrary("dexkit")
        DexKitBridge.create(apk.absolutePath).use { bridge ->
            // Obfuscated ad gate `jc.a()` returns !isPremium on this build.
            assertEquals("Ljc;->a()Z", pixivAdGate(bridge).descriptor)
            assertEquals(
                "Ljp/pxv/android/MainActivity;->onCreate(Landroid/os/Bundle;)V",
                pixivMainOnCreate(bridge).descriptor,
            )
            assertContains(
                File("src/main/resources/META-INF/xposed/scope.list").readLines(),
                "jp.pxv.android",
            )
            assertContains(
                File("src/main/AndroidManifest.xml").readText(),
                "jp.pxv.android",
            )
        }
    }

    @Test fun `6_205 ranking preview resolves the client builder constructor`() {
        val apk = File(System.getenv("PIXIV_TEST_APK") ?: "binaries/jp.pxv.android_6.205.0.apk")
        assumeTrue(apk.isFile, "Supply Pixiv 6.205.0 APK through PIXIV_TEST_APK")
        System.loadLibrary("dexkit")
        DexKitBridge.create(apk.absolutePath).use { bridge ->
            assertEquals(
                "Lokhttp3/OkHttpClient;-><init>(Lokhttp3/OkHttpClient\$Builder;)V",
                pixivOkHttpClientCtor(bridge).descriptor,
            )
        }
    }
}

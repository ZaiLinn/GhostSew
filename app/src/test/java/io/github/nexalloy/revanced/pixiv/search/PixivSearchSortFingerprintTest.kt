package io.github.nexalloy.revanced.pixiv.search

import java.io.File
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.luckypray.dexkit.DexKitBridge
import kotlin.test.*

class PixivSearchSortFingerprintTest {
    @Test fun `6_205 popular sort gate and premium flag resolve`() {
        val apk = File(System.getenv("PIXIV_TEST_APK") ?: "binaries/jp.pxv.android_6.205.0.apk")
        assumeTrue(apk.isFile, "Supply Pixiv 6.205.0 APK through PIXIV_TEST_APK")
        System.loadLibrary("dexkit")
        DexKitBridge.create(apk.absolutePath).use { bridge ->
            // Sort controller `gx8.d()` returns the menu list [newest, current, oldest];
            // the menu case `gw8.b(Lf1a;)V` gates the popular picker on the user-state
            // premium flag `gc7.h`, which the ad gate holder `jc.a:Lgc7;` carries.
            assertEquals("Lgx8;->d()Ljava/util/List;", pixivSortMenuList(bridge).descriptor)
            assertEquals("Lgw8;->b(Lf1a;)V", pixivSortMenuGate(bridge).descriptor)
            assertEquals("Lgc7;->h:Z", pixivPremiumFlag(bridge).descriptor)
            assertEquals("Ljc;->a:Lgc7;", pixivUserStateHolder(bridge).descriptor)
            assertEquals("Lgc7;", pixivSortUserState(bridge).descriptor)
        }
    }
}

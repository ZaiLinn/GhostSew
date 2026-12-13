package io.github.nexalloy.revanced.twitch

import android.content.res.Configuration
import java.io.File
import kotlin.test.*
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.luckypray.dexkit.DexKitBridge

class TwitchHomeThemeTest {
    @Test fun `explicit theme wins over system and unknown values preserve host behavior`() {
        val day = Configuration.UI_MODE_NIGHT_NO or Configuration.UI_MODE_TYPE_NORMAL
        val night = Configuration.UI_MODE_NIGHT_YES or Configuration.UI_MODE_TYPE_NORMAL
        assertTrue(isLightHomeTheme("LIGHT", night))
        assertFalse(isLightHomeTheme("DARK", day))
        assertTrue(isLightHomeTheme("SYSTEM_DEFAULT", day))
        assertTrue(isLightHomeTheme(null, day))
        assertFalse(isLightHomeTheme("SYSTEM_DEFAULT", night))
        assertFalse(isLightHomeTheme("SYSTEM_DEFAULT", 0))
        assertFalse(isLightHomeTheme("unknown", day))
        assertTrue(TwitchPatches.single { it.name == "Fix Home theme flash" }.use)
    }

    @Test fun `32_2 Home calls the shared dark helpers during startup and resume`() {
        val apk = File(System.getenv("TWITCH_TEST_APK") ?: "binaries/tv.twitch.android.app_32.2.0.apk")
        assumeTrue(apk.isFile, "Supply Twitch 32.2.0 APK through TWITCH_TEST_APK")
        System.loadLibrary("dexkit")
        DexKitBridge.create(apk.absolutePath).use { dex ->
            fun calls(owner: String, method: String) = dex.findMethod {
                matcher { declaredClass(owner); name(method) }
            }.single().instructions.mapNotNull { it.methodRef?.descriptor }

            val navigate = calls(VIEWER_LANDING, "U")
            assertContains(navigate, "Lcar;->shouldForceDarkMode()Z")
            assertContains(navigate, "L${VIEWER_LANDING.replace('.', '/')};->M()V")
            val overrides = dex.findMethod { matcher { name("shouldForceDarkMode"); returnType("boolean") } }
            for (owner in homeThemeResolvers) {
                assertTrue(overrides.any { it.descriptor == "L${owner.replace('.', '/')};->shouldForceDarkMode()Z" })
            }
            val bars = "Lrah;->b(Lrah;Landroidx/fragment/app/s;)V"
            assertContains(calls(HOME_FEED, "onStart"), "Lrah;->a(Lrah;)V")
            assertContains(calls("rah", "a"), "L${VIEWER_LANDING.replace('.', '/')};->v(Lae1;)V")
            for (owner in listOf(HOME_FEED, RN_HOME_FEED)) assertContains(calls(owner, "onResume"), bars)
            assertContains(calls("rah", "b"), "Landroid/view/Window;->setStatusBarColor(I)V")
            assertContains(calls("rah", "b"), "Landroid/view/Window;->setNavigationBarColor(I)V")
        }
    }
}

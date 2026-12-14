package io.github.nexalloy.revanced.twitch

import java.io.File
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import org.luckypray.dexkit.DexKitBridge
import kotlin.test.*

class Twitch322FingerprintTest {
    @Test fun `32_2 native and RN ad boundaries resolve`() {
        val apk = File(System.getenv("TWITCH_TEST_APK") ?: "binaries/tv.twitch.android.app_32.2.0.apk")
        assumeTrue(apk.isFile, "Supply Twitch 32.2.0 base APK through TWITCH_TEST_APK")
        System.loadLibrary("dexkit")
        DexKitBridge.create(apk.absolutePath).use { bridge ->
            assertEquals("Lhs;->a(Lretrofit2/adapter/rxjava2/Result;Z)Lgs;", twitchAdResponse(bridge).descriptor)
            assertEquals("Lajj;->invoke(Ljava/lang/Object;)Ljava/lang/Object;", twitchBrowseAd(bridge).descriptor)
            assertEquals("Lcom/twitchrn/player/TwitchVideoAdView;->setVastXml(Ljava/lang/String;)V", twitchVideoAdVast(bridge).descriptor)
            assertEquals("a300", twitchDeletedLine(bridge).declaredClassName)
            assertEquals("v76", twitchChatGroupConstructor(bridge).declaredClassName)
            val inputMethods = bridge.findMethod { matcher { declaredClass(EMOTE_INPUT_VIEW) } }
            for (method in listOf("onAttachedToWindow()V", "handleUserEdit()V",
                "applyEmoteSpans(Z)V", "onSelectionChanged(II)V",
                "onFocusChanged(ZILandroid/graphics/Rect;)V", "onDetachedFromWindow()V")) {
                assertTrue(inputMethods.any { it.descriptor.endsWith("->$method") }, method)
            }
            for ((owner, method) in listOf(
                "com.facebook.react.modules.websocket.WebSocketModule" to "send(Ljava/lang/String;D)V",
                "qu30" to "g(Landroid/content/res/AssetManager;Lwko;Liaw;[I)Landroid/text/Spannable;",
                "caw" to "setText(Lbaw;)V",
            )) {
                assertTrue(bridge.findMethod { matcher { declaredClass(owner) } }
                    .any { it.descriptor.endsWith("->$method") }, method)
            }
            val imageSource = bridge.findMethod { matcher {
                declaredClass("x6w")
                name("getImageSource\$ReactAndroid_release")
            } }.single()
            assertEquals("Lx6w;->getImageSource\$ReactAndroid_release()Lsil;", imageSource.descriptor)
            val incoming = bridge.findMethod { matcher {
                declaredClass("mp90")
                name("l")
                paramTypes("agw", "java.lang.String")
                usingStrings("websocketMessage", "data", "text")
            } }.single()
            assertEquals("Lmp90;->l(Lagw;Ljava/lang/String;)V", incoming.descriptor)
            val source = bridge.findMethod { matcher {
                declaredClass("sil")
                name("<init>")
                paramTypes("android.content.Context", "java.lang.String", "double", "double", "xfl")
            } }.single()
            assertTrue(source.instructions.any { it.methodRef?.descriptor == "Landroid/net/Uri;->parse(Ljava/lang/String;)Landroid/net/Uri;" })
            assertEquals(2, twitchAdMeasures(bridge).size)
            for (name in listOf("zr", "as", "bs", "fs", "gs")) {
                assertEquals(1, bridge.findClass { matcher { className(name) } }.size, name)
            }
            assertTrue(File("src/main/resources/META-INF/xposed/scope.list").readLines().contains("tv.twitch.android.app"))
            assertContains(File("src/main/AndroidManifest.xml").readText(), "tv.twitch.android.app")
        }
    }
}

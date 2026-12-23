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
            assertTrue(bridge.getClassData(THEATRE_FRAGMENT)!!.methods.any {
                it.descriptor.endsWith("->onViewCreated(Landroid/view/View;Landroid/os/Bundle;)V")
            })
            val theatre = bridge.getClassData(THEATRE_CONTAINER)!!
            assertTrue(theatre.methods.any {
                it.descriptor.endsWith("->onConfigurationChanged(Landroid/content/res/Configuration;)V")
            })
            val minimize = theatre.methods.single {
                it.returnTypeName == "void" && it.paramTypeNames.size == 2 &&
                    it.paramTypeNames[0] == THEATRE_SIZE && it.descriptor.endsWith(";)V")
            }
            assertTrue(minimize.descriptor.endsWith("(Ltv/twitch/android/util/Size;Lx6t;)V"))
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
            assertEquals("Lx6w;->getImageSource\$ReactAndroid_release()Lsil;", twitchImageSourceGetter(bridge).descriptor)
            assertEquals("Lsil;->a:Ljava/lang/String;", twitchImageSourceUrl(bridge).descriptor)
            assertEquals("Lsil;-><init>(Landroid/content/Context;Ljava/lang/String;DDLxfl;)V",
                twitchImageSourceConstructor(bridge).descriptor)
            assertEquals("Lmp90;->l(Lagw;Ljava/lang/String;)V", twitchWebSocketTextMessage(bridge).descriptor)
            val player = bridge.getClassData(IVS_VIEW)!!
            assertTrue(player.methods.any { it.descriptor.endsWith("->onLayout(ZIIII)V") })
            fun instanceField(owner: String, name: String): String {
                val field = bridge.getClassData(owner)!!.fields.single { it.name == name }
                assertFalse(java.lang.reflect.Modifier.isStatic(field.modifiers), field.descriptor)
                return field.typeName
            }
            assertEquals("android.view.ViewTreeObserver\$OnPreDrawListener", instanceField(IVS_VIEW, "carryOnDraw"))
            assertEquals("com.twitchrn.player.PlaybackSurfaceBridge", instanceField(IVS_VIEW, "surfaceBridge"))
            assertEquals("int", instanceField("ajj", "a"))
            assertEquals("java.lang.Object", instanceField("tv.twitch.android.util.Optional", "a"))
            val ad = twitchVideoAdVast(bridge).declaredClassName
            assertEquals("java.lang.String", instanceField(ad, "adSessionId"))
            assertEquals("boolean", instanceField(ad, "generatedAdContracts"))
            for ((field, event) in listOf("generatedEvents" to "emitOnAdComplete", "legacyEvents" to "emitAdComplete")) {
                val emitter = bridge.getClassData(instanceField(ad, field))!!
                val callback = emitter.methods.single { it.name == event && it.paramTypeNames.isEmpty() }
                assertFalse(java.lang.reflect.Modifier.isStatic(callback.modifiers), callback.descriptor)
            }
            val ivs = bridge.getClassData("com.amazonaws.ivs.player.CorePlayerImpl")!!
            assertEquals("java.util.Set", ivs.methods.toList().single {
                it.name == "getQualities" && it.paramTypeNames.isEmpty()
            }.returnTypeName)
            val quality = bridge.getClassData("com.amazonaws.ivs.player.Quality")!!
            for ((method, type) in mapOf("getHeight" to "int", "getBitrate" to "int", "getFramerate" to "float")) {
                assertEquals(type, quality.methods.toList().single { it.name == method && it.paramTypeNames.isEmpty() }.returnTypeName)
            }
            assertEquals(2, twitchAdMeasures(bridge).size)
            for (name in listOf("zr", "as", "bs", "fs", "gs")) {
                assertEquals(1, bridge.findClass { matcher { className(name) } }.size, name)
            }
            assertTrue(File("src/main/resources/META-INF/xposed/scope.list").readLines().contains("tv.twitch.android.app"))
            assertContains(File("src/main/AndroidManifest.xml").readText(), "tv.twitch.android.app")
        }
    }
}

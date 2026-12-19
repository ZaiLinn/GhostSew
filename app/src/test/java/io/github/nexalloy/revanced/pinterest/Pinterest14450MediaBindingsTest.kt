package io.github.nexalloy.revanced.pinterest

import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import org.luckypray.dexkit.DexKitBridge
import java.io.File
import kotlin.test.assertEquals

class Pinterest14450MediaBindingsTest {
    @Test fun `14_45_0 download menu and media getter bindings exist in the supplied APK`() {
        val apk = listOfNotNull(
            System.getenv("PINTEREST_TEST_APK")?.let(::File),
            File("binaries/com.pinterest_14.45.0.apk"),
            File("/tmp/pinterest_14450/base.apk"),
        ).firstOrNull { it.isFile } ?: File("binaries/com.pinterest_14.45.0.apk")
        assumeTrue(apk.isFile, "Supply Pinterest 14.45.0 with PINTEREST_TEST_APK")
        System.loadLibrary("dexkit")
        DexKitBridge.create(apk.absolutePath).use { bridge ->
            fun method(owner: String, name: String, result: String, vararg params: String) {
                assertEquals(1, bridge.findMethod { matcher {
                    declaredClass(owner); name(name); returnType(result); paramTypes(*params)
                } }.size, "$owner.$name")
            }
            val model = "com.pinterest.api.model."
            method(model + "uu", "A5", "java.util.Map")
            method(model + "uu", "R7", model + "pv0")
            method(model + "uu", "c", "java.lang.String")
            method(model + "pv0", "g", "java.util.Map")
            method(model + "el", "j", "java.lang.String")
            method(model + "tv0", "s", "java.lang.String")
            for (name in listOf("t", "n", "k")) method(model + "tv0", name, "java.lang.Double")
            val modal = "com.pinterest.feature.gridactions.modal.view.PinOverflowMenuModalImpl"
            method(modal, "createModalView", "com.pinterest.component.modal.BaseModalViewWrapper", "android.content.Context", "android.os.Bundle")
            method("g61.w", "n0", "android.widget.RelativeLayout", "g61.w", "int", "d52.o0", "int")
            assertEquals(1, bridge.findField { matcher { declaredClass(modal); name("pin"); type(model + "uu") } }.size)
            assertEquals(1, bridge.findField { matcher { declaredClass(modal); name("modalView"); type("g61.w") } }.size)
            assertEquals(1, bridge.findField { matcher { declaredClass(modal); name("imageDownloadUrl"); type("java.lang.String") } }.size)
            assertEquals(1, bridge.findField { matcher { declaredClass(modal); name("isCarousel"); type("boolean") } }.size)
            assertEquals(1, bridge.findField { matcher { declaredClass(modal); name("pinImageIndex"); type("int") } }.size)
            // Model serializers tie these members to semantic JSON keys. Static code
            // evidence is recorded in testing/pinterest-14.45.0-downloads.json.
            // JADX presents this typed method as "write"; its raw DEX name is b.
            assertEquals(1, bridge.findMethod { matcher {
                declaredClass(model + "uu\$e"); usingStrings("images", "videos")
                name("b"); returnType("void"); paramTypes("gq.d", model + "uu")
            } }.size)
        }
    }
}

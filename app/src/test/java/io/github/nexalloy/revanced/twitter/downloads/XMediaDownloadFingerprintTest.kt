package io.github.nexalloy.revanced.twitter.downloads

import java.io.File
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import org.luckypray.dexkit.DexKitBridge
import kotlin.test.*

class XMediaDownloadFingerprintTest {
    @Test fun `12_46_1 media bindings select native GIF menu gallery save and current immersive video`() {
        val apk = File(System.getenv("X_TEST_APK") ?: "binaries/com.twitter.android_12.46.1-prod.01.apk")
        assumeTrue(apk.isFile)
        System.loadLibrary("dexkit")
        DexKitBridge.create(apk.absolutePath).use { bridge ->
            verifyXContracts(bridge)
            val methods = linkedMapOf(
                XVideoMediaFingerprint to "Lcom/x/models/y4;->toString()Ljava/lang/String;",
                XGifMediaFingerprint to "Lcom/x/models/r4;->toString()Ljava/lang/String;",
                XMediaVariantFingerprint to "Lcom/x/models/media/c3;->toString()Ljava/lang/String;",
                XVideoVariantsFingerprint to "Lcom/x/models/y4;->e()Lkotlinx/collections/immutable/c;",
                XGifVariantsFingerprint to "Lcom/x/models/r4;->e()Lkotlinx/collections/immutable/c;",
                XVideoDownloadableFingerprint to "Lcom/x/models/y4;->h()Z",
                XGifDownloadableFingerprint to "Lcom/x/models/r4;->h()Z",
                XGallerySaveFingerprint to "Lcom/x/media/q;->d(Lcom/x/models/c5;)V",
                XVideoDownloadActionFingerprint to "Lcom/x/video/tab/j8;->toString()Ljava/lang/String;",
                XVideoActionDispatcherFingerprint to "Lcom/x/video/tab/n0;->i(Lcom/x/video/tab/d9;)V",
                XVideoCloseMenuFingerprint to "Lcom/x/video/tab/n0;->f()V",
                XVideoProgressEventFingerprint to "Lcom/x/video/tab/b0;->toString()Ljava/lang/String;",
            )
            for ((fingerprint, expected) in methods) {
                val match = with(bridge) { fingerprint.run() }
                println("${fingerprint.javaClass.simpleName}: ${match.descriptor}")
                assertEquals(expected, match.descriptor)
            }
            val fields = linkedMapOf(
                "url" to (xVariantUrl(bridge).descriptor to "Lcom/x/models/media/c3;->a:Ljava/lang/String;"),
                "mime" to (xVariantMime(bridge).descriptor to "Lcom/x/models/media/c3;->c:Ljava/lang/String;"),
                "bitrate" to (xVariantBitrate(bridge).descriptor to "Lcom/x/models/media/c3;->b:Ljava/lang/Integer;"),
                "playerProgress" to (xPlayerProgress(bridge).descriptor to "Lcom/x/video/tab/n0;->l0:Lcom/x/video/tab/b0;"),
                "event" to (xProgressEvent(bridge).descriptor to "Lcom/x/video/tab/b0;->a:Lcom/x/video/tab/j7;"),
                "media" to (xProgressMedia(bridge).descriptor to "Lcom/x/video/tab/j7;->c:Lcom/x/models/media/s3;"),
            )
            for ((name, value) in fields) {
                println("$name: ${value.first}")
                assertEquals(value.second, value.first)
            }
        }
    }
}

internal fun verifyXContracts(bridge: DexKitBridge) = with(bridge) {
    assertFalse(java.lang.reflect.Modifier.isStatic(io.github.nexalloy.revanced.twitter.timeline.XHomeBatchFingerprint.run().modifiers))
    assertFalse(java.lang.reflect.Modifier.isStatic(io.github.nexalloy.revanced.twitter.timeline.xCommentBoundaryMethod(bridge).modifiers))
    val player = XVideoActionDispatcherFingerprint.run()
    val action = XVideoDownloadActionFingerprint.run().declaredClass!!
    assertTrue(action.interfaces.any { it.name == player.paramTypeNames.single() })
    val galleryType = XGallerySaveFingerprint.run().paramTypeNames.single()
    val progress = xPlayerProgress(bridge)
    val event = xProgressEvent(bridge)
    val media = xProgressMedia(bridge)
    assertEquals(player.declaredClassName, progress.declaredClassName)
    assertEquals(progress.typeName, event.declaredClassName)
    assertEquals(event.typeName, media.declaredClassName)
    for (fp in listOf(XVideoMediaFingerprint, XGifMediaFingerprint)) {
        val type = fp.run().declaredClass!!
        assertEquals(galleryType, type.superClass?.name)
        assertTrue(type.interfaces.any { it.name == media.typeName })
    }
    for (fp in listOf(XVideoActionDispatcherFingerprint, XVideoCloseMenuFingerprint,
        XVideoVariantsFingerprint, XGifVariantsFingerprint, XVideoDownloadableFingerprint, XGifDownloadableFingerprint)) {
        assertFalse(java.lang.reflect.Modifier.isStatic(fp.run().modifiers), fp.javaClass.simpleName)
    }
}

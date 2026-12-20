package io.github.nexalloy.revanced.twitter.downloads

import io.github.nexalloy.revanced.twitter.custom.XLandingBadges
import io.github.nexalloy.revanced.twitter.custom.XLandingConstructor
import org.luckypray.dexkit.DexKitBridge
import kotlin.test.*

internal fun verifyXContracts(bridge: DexKitBridge) = with(bridge) {
    assertFalse(java.lang.reflect.Modifier.isStatic(io.github.nexalloy.revanced.twitter.timeline.XHomeBatchFingerprint.run().modifiers))
    assertFalse(java.lang.reflect.Modifier.isStatic(io.github.nexalloy.revanced.twitter.timeline.xCommentBoundaryMethod(bridge).modifiers))
    val landing = XLandingConstructor.run()
    val tabs = XLandingBadges.run().instructions.mapNotNull { it.fieldRef }
        .single { it.typeName == "java.util.LinkedHashMap" }
    assertEquals(tabs.typeName, landing.paramTypeNames[3])
    assertTrue(landing.instructions.any { it.fieldRef?.descriptor == tabs.descriptor })
    assertTrue(tabs.readers.any { method -> method.invokes.any { it.name == "entrySet" } })
    assertTrue(tabs.readers.any { method -> method.invokes.any { it.name == "keySet" } })
    assertEquals(xSheetDispatch(bridge).declaredClassName, xSheetHandler(bridge).declaredClassName)
    assertEquals(xPhotoDispatch(bridge).declaredClassName, xPhotoHandler(bridge).declaredClassName)
    assertEquals(XSheetItem.run().declaredClassName, xSheetKey(bridge).declaredClassName)
    assertEquals(XGalleryControllerFingerprint.run().declaredClassName, xGalleryFlow(bridge).declaredClassName)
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

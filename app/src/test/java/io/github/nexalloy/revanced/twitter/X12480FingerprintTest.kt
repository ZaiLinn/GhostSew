package io.github.nexalloy.revanced.twitter

import io.github.nexalloy.revanced.twitter.downloads.*
import io.github.nexalloy.revanced.twitter.live.*
import io.github.nexalloy.revanced.twitter.timeline.*
import io.github.nexalloy.revanced.twitter.upsell.*
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import org.luckypray.dexkit.DexKitBridge
import java.io.File
import kotlin.test.assertEquals

class X12480FingerprintTest {
    @Test
    fun `X 12_48_0 resolves existing patch boundaries`() {
        val apk = File(System.getenv("X_12480_TEST_APK") ?: "binaries/com.twitter.android_12.48.0-prod.01.apk")
        assumeTrue(apk.isFile, "Supply X 12.48.0 base APK through X_12480_TEST_APK")
        System.loadLibrary("dexkit")
        DexKitBridge.create(apk.absolutePath).use { bridge ->
            verifyXContracts(bridge)
            val methods = mapOf(
                XBroadcastPillFingerprint to "Lcom/x/spaces/ui/home/m;->h(Lcom/x/spaces/model/a;Lkotlin/jvm/functions/Function0;Lkotlin/jvm/functions/Function0;Landroidx/compose/ui/Modifier;Landroidx/compose/runtime/Composer;I)V",
                XCommentStateConstructorFingerprint to "Lcom/x/urt/v3;-><init>(Lcom/x/models/timelines/v;Lkotlinx/collections/immutable/c;Lcom/x/urt/u3;ZZ)V",
                XFeatureSwitchesGetBooleanFingerprint to "Lcom/x/featureswitches/FeatureSwitchesRepositoryImpl;->getBoolean(Ljava/lang/String;Z)Z",
                XFeatureSwitchesPeekBooleanFingerprint to "Lcom/x/featureswitches/FeatureSwitchesRepositoryImpl;->peekBoolean(Ljava/lang/String;Z)Z",
                XGallerySaveFingerprint to "Lcom/x/media/q;->d(Lcom/x/models/c5;)V",
                XGifDownloadableFingerprint to "Lcom/x/models/s4;->h()Z",
                XGifMediaFingerprint to "Lcom/x/models/s4;->toString()Ljava/lang/String;",
                XGifVariantsFingerprint to "Lcom/x/models/s4;->d()Lkotlinx/collections/immutable/c;",
                XHomeBatchFingerprint to "Lcom/x/urt/s0;->X(Ljava/util/List;)Ljava/util/List;",
                XHomeLiveBannerFingerprint to "Lcom/x/spaces/ui/home/m;->j(Lkotlinx/coroutines/flow/c3;Lkotlin/jvm/functions/Function1;Landroidx/compose/ui/Modifier;ZLkotlin/jvm/functions/Function1;Lkotlin/jvm/functions/Function2;Lkotlin/jvm/functions/Function2;Lkotlin/jvm/functions/Function1;Lkotlin/jvm/functions/Function1;Lkotlin/jvm/functions/Function0;Lkotlin/jvm/functions/Function0;Landroidx/compose/runtime/Composer;II)V",
                XMediaVariantFingerprint to "Lcom/x/models/media/c3;->toString()Ljava/lang/String;",
                XModuleItemToStringFingerprint to "Lcom/x/models/timelines/items/e1;->toString()Ljava/lang/String;",
                XPromotedMetadataToStringFingerprint to "Lcom/x/models/ff;->toString()Ljava/lang/String;",
                XRawPostToStringFingerprint to "Lcom/x/models/timelines/items/l1;->toString()Ljava/lang/String;",
                XScopeEnumInitFingerprint to "Lcom/x/models/timelines/v;-><clinit>()V",
                XTimelineModuleToStringFingerprint to "Lcom/x/models/timelines/items/b1;->toString()Ljava/lang/String;",
                XUpgradeProducerFingerprint to "Lcom/x/home/tabbed/t;->q(Lkotlin/coroutines/jvm/internal/ContinuationImpl;)Ljava/lang/Object;",
                XVideoActionDispatcherFingerprint to "Lcom/x/video/tab/k0;->i(Lcom/x/video/tab/p9;)V",
                XVideoCloseMenuFingerprint to "Lcom/x/video/tab/k0;->f()V",
                XVideoDownloadActionFingerprint to "Lcom/x/video/tab/v8;->toString()Ljava/lang/String;",
                XVideoDownloadableFingerprint to "Lcom/x/models/y4;->h()Z",
                XVideoMediaFingerprint to "Lcom/x/models/y4;->toString()Ljava/lang/String;",
                XVideoProgressEventFingerprint to "Lcom/x/video/tab/y;->toString()Ljava/lang/String;",
                XVideoVariantsFingerprint to "Lcom/x/models/y4;->d()Lkotlinx/collections/immutable/c;",
            )
            for ((fingerprint, expected) in methods) {
                val actual = with(bridge) { fingerprint.run().descriptor }
                assertEquals(expected, actual, fingerprint.javaClass.simpleName)
            }
            assertEquals("Lcom/x/postdetail/t;->T(Lcom/x/urt/v3;)Lcom/x/urt/v3;", xCommentBoundaryMethod(bridge).descriptor)
            assertEquals("Lcom/x/models/media/c3;->a:Ljava/lang/String;", xVariantUrl(bridge).descriptor)
            assertEquals("Lcom/x/models/media/c3;->c:Ljava/lang/String;", xVariantMime(bridge).descriptor)
            assertEquals("Lcom/x/models/media/c3;->b:Ljava/lang/Integer;", xVariantBitrate(bridge).descriptor)
            assertEquals("Lcom/x/video/tab/k0;->n0:Lcom/x/video/tab/y;", xPlayerProgress(bridge).descriptor)
            assertEquals("Lcom/x/video/tab/y;->a:Lcom/x/video/tab/t7;", xProgressEvent(bridge).descriptor)
            assertEquals("Lcom/x/video/tab/t7;->c:Lcom/x/models/media/s3;", xProgressMedia(bridge).descriptor)

            val constructor = xTimelineModuleConstructor(bridge)
            val fields = xTimelineModuleFields(bridge)
            assertEquals(
                "Lcom/x/models/timelines/items/b1;-><init>(Ljava/util/List;Lcom/x/models/timelinemodule/u;Lcom/x/models/timelinemodule/q;Lcom/x/models/timelinemodule/n;JLjava/lang/String;Lcom/x/models/y0;Ljava/util/List;Ljava/lang/String;)V",
                constructor.descriptor,
            )
            assertEquals(listOf("a", "b", "c", "d", "e", "f", "g", "h", "i"), fields.map { it.name })
            assertEquals(constructor.paramTypeNames, fields.map { it.typeName })
        }
    }
}

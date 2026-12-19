package io.github.nexalloy.revanced.instagram

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.luckypray.dexkit.DexKitBridge

class Instagram457FingerprintTest {
    @Test
    fun `explore reels and profile queries resolve the intended targets on 457`() {
        val apk = File(System.getenv("INSTAGRAM_TEST_APK") ?: "binaries/com.instagram.android_457.0.0.55.73.apk")
        assumeTrue(apk.isFile, "Supply the Instagram 457.0.0.55.73 APK through INSTAGRAM_TEST_APK")
        System.loadLibrary("dexkit")
        DexKitBridge.create(apk.absolutePath).use { bridge ->
            val localRecord = seenReelsWatchedRecord(bridge)
            assertEquals(listOf("java.lang.String", "java.lang.String"), localRecord.paramTypeNames)
            assertTrue(watchHistoryRecordMethods(bridge).any { it.descriptor == localRecord.descriptor })
            assertEquals(
                "LX/05ZB;->A04(LX/0Hpp;Lcom/instagram/common/session/UserSession;LX/06eQ;)LX/075A;",
                reelsItemConverter(bridge).descriptor,
            )
            assertEquals("LX/05ZB;->A05(LX/0c8n;)LX/075A;", reelsFriendsTabPageMaker(bridge).descriptor)
            assertEquals("LX/0AO2;->A0Z(Ljava/util/List;)V", seenReelsDataSourceAdd(bridge).descriptor)
            val profileRowEnum = profileHeaderRowTypesSetup(bridge)
            assertEquals("LX/0Bn6;-><clinit>()V", profileRowEnum.descriptor)
            assertEquals("X.0Bn6", profileRowEnum.declaredClassName)

            val exploreParser = explorePageParser(bridge)
            assertEquals("java.lang.Object", exploreParser.returnTypeName)
            assertTrue(exploreParser.instructions.any { it.classRef?.name == EXPLORE_PAGE_CLASS })
        }
    }
}

package io.github.nexalloy.revanced.threads

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.luckypray.dexkit.DexKitBridge

class Threads450FingerprintTest {
    @Test
    fun `home paging can reuse the immutable list while copying state`() {
        val apk = File(System.getenv("THREADS_TEST_APK") ?: "binaries/com.instagram.barcelona_450.0.0.51.78.apk")
        assumeTrue(apk.isFile, "Supply the Threads 450.0.0.51.78 APK through THREADS_TEST_APK")
        System.loadLibrary("dexkit")
        DexKitBridge.create(apk.absolutePath).use { bridge ->
            val paging = requireNotNull(bridge.getClassData("X.1gO"))
            val copy = paging.methods.single { it.descriptor == "LX/1gO;->A00(LX/1gO;LX/8eb;I)LX/1gO;" }
            assertTrue(copy.instructions.any { it.fieldRef?.descriptor == "LX/1gO;->A06:LX/8eb;" })
            val factory = requireNotNull(bridge.getClassData("X.9zw"))
            assertTrue(factory.methods.any { it.descriptor == "LX/9zw;->A00(Ljava/lang/Iterable;)LX/8eb;" })
            val persistent = requireNotNull(bridge.getClassData("X.8ea"))
            assertTrue(persistent.methods.any { it.descriptor == "LX/8ea;->AMb(Ljava/util/Collection;)LX/8ea;" })
            val implementation = requireNotNull(bridge.getClassData("X.8eA"))
            val append = implementation.methods.single { it.name == "AMb" }
            val calls = append.instructions.mapNotNull { it.methodRef?.descriptor }
            assertTrue("LX/8ea;->ASy()LX/4Bc;" in calls)
            assertTrue("Ljava/util/AbstractCollection;->addAll(Ljava/util/Collection;)Z" in calls)
            assertTrue("LX/4Bc;->AST()LX/8ea;" in calls)
            val repository = requireNotNull(bridge.getClassData(
                "com.instagram.barcelona.feed.data.repository.BarcelonaFeedRepository"
            ))
            assertTrue(repository.methods.any { method ->
                method.instructions.any { it.methodRef?.descriptor ==
                    "LX/8kg;->A00(LX/4ss;Lcom/instagram/common/session/UserSession;LX/Gao;)LX/Gao;" }
            })
        }
    }

    @Test
    fun `post menu uses a concrete modifier and analytics finds only providers`() {
        val apk = File(System.getenv("THREADS_TEST_APK") ?: "binaries/com.instagram.barcelona_450.0.0.51.78.apk")
        assumeTrue(apk.isFile, "Supply the Threads 450.0.0.51.78 APK through THREADS_TEST_APK")
        System.loadLibrary("dexkit")
        DexKitBridge.create(apk.absolutePath).use { bridge ->
            val menu = threadsMenuLambda(bridge)
            assertEquals("LX/Slj;->invoke(Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;", menu.descriptor)
            assertTrue(menu.instructions.any { it.fieldRef?.descriptor == "LX/04K;->A02:LX/04L;" })
            assertTrue(menu.instructions.any {
                it.methodRef?.descriptor == "LX/024;->A0a(LX/A1m;LX/0zI;Ljava/lang/Object;Ljava/lang/String;Z)LX/A1m;"
            })
            assertTrue(menu.instructions.any { it.fieldRef?.descriptor == "LX/BZK;->A00:LX/BZK;" })
            assertEquals(
                setOf("LX/PoA;->get()Ljava/lang/Object;", "LX/blm;->get()Ljava/lang/Object;"),
                threadsAnalyticsDefaultAddressAnswers(bridge).map { it.descriptor }.toSet(),
            )
        }
    }
}

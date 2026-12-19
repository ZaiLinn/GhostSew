package io.github.nexalloy.revanced.facebook.ad

import io.github.nexalloy.revanced.facebook.reels.feedTailAdders
import java.io.File
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import org.luckypray.dexkit.DexKitBridge
import kotlin.test.*

class Facebook588FingerprintTest {
    @Test fun `Facebook 588 hooks resolve executable methods and preserve async factories`() {
        val apk = File(System.getenv("FACEBOOK_TEST_APK") ?: "binaries/com.facebook.katana_588.0.0.42.55.apk")
        verify(apk, "588", "LX/02fk;->run()V", 3, "A0T")
    }

    @Test fun facebook591AdHooks() {
        verify(File("binaries/com.facebook.katana_591.1.0.61.56.apk"), "591", "LX/02wc;->run()V", 2, "A0B")
    }

    private fun verify(apk: File, version: String, runnable: String, dispatchers: Int, aiGetter: String) {
        assumeTrue(apk.isFile, "Missing Facebook $version base APK")
        System.loadLibrary("dexkit")
        DexKitBridge.create(apk.absolutePath).use { bridge ->
            val groups = linkedMapOf(
                "feedRequests" to feedRequests(bridge),
                "sponsoredPool" to sponsoredPool(bridge),
                "multiAdRenderers" to multiAdRenderers(bridge),
                "feedCacheFilters" to feedCacheFilters(bridge),
                "reelsDispatchers" to reelsDispatchers(bridge),
                "reelsBannerRenderers" to reelsBannerRenderers(bridge),
                "videoAdFetchers" to videoAdFetchers(bridge),
                "storyAdParsers" to storyAdParsers(bridge),
                "marketplaceRequests" to marketplaceRequests(bridge),
                "marketplaceRenderers" to marketplaceRenderers(bridge),
            )
            for ((name, methods) in groups) {
                println("$name: ${methods.joinToString { it.descriptor }}")
                assertTrue(methods.isNotEmpty(), "$name must resolve on $version")
                assertTrue(methods.none { it.name.startsWith('<') || it.returnTypeName == "java.lang.String" || it.returnTypeName.contains("Future") }, name)
            }
            assertEquals(aiGetter, aiStoryAccessors(bridge).single().name)
            assertTrue(bridge.getClassData(BASE_MODEL_WITH_TREE)!!.methods.any {
                it.descriptor.endsWith("->getCachedVirtualModel(I)Ljava/lang/Object;")
            })
            for (target in listOf(feedEdgeFunnels(bridge).single(), feedTailAdders(bridge).single())) {
                assertEquals("boolean", target.returnTypeName)
                assertEquals(1, target.paramTypeNames.count { it == EDGE })
                assertEquals(1, target.declaredClass!!.fields.count { it.typeName == FEED_TYPE })
            }
            val feeds = bridge.getClassData(FEED_TYPE)!!.methods.single { it.isStaticInitializer }.usingStrings
            assertTrue(feeds.containsAll(listOf("top_stories", "offline", "feed_pymk_csr")))
            assertTrue(bridge.getClassData(TREE_JNI)!!.fields.any { it.name == "mTypeTag" && it.typeName == "int" })
            assertTrue(bridge.findMethod { matcher { usingStrings(PYMK_UNIT) } }.any { PYMK_UNIT in it.usingStrings })
            assertEquals(runnable, feedRunnable(bridge).descriptor)
            assertEquals(2, groups.getValue("feedRequests").size)
            assertEquals(dispatchers, groups.getValue("reelsDispatchers").size)
            assertEquals(3, groups.getValue("videoAdFetchers").size)
            val adGate = groups.getValue("storyAdParsers").single()
            assertEquals("boolean", adGate.returnTypeName)
            val parsers = bridge.findMethod { matcher { usingStrings("AdBucketParser.parse validation") } }
            val paths = parsers.filter { caller -> caller.invokes.any { it.descriptor == adGate.descriptor } }
            assertTrue(paths.any { it.returnTypeName != "void" })
            if (version == "591") assertTrue(paths.any { it.name == "onSuccess" })
            val reels = groups.getValue("reelsDispatchers")
            assertTrue(reels.none { "ReelsIsEligibleForInContentAds" in it.usingStrings })
            assertTrue(reels.any { "reels_ad_query_send" in it.usingStrings })
            assertTrue(searchRoleEnums(bridge).single().usingStrings.containsAll(SEARCH_AD_ROLES))
            val role = searchRoleEnums(bridge).single().declaredClassName
            assertTrue(searchModuleConverters(bridge).single().declaredClass!!.methods.any {
                it.paramCount == 0 && it.returnTypeName == role
            })
            assertTrue(legacyVideoTargets(bridge).isEmpty(), "$version event builder must not be treated as a renderer")
        }
    }
}

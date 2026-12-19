@file:OptIn(DexKitExperimentalApi::class)

package io.github.nexalloy.revanced.facebook.reels

import io.github.nexalloy.morphe.findMethodListDirect
import org.luckypray.dexkit.DexKitBridge
import org.luckypray.dexkit.annotations.DexKitExperimentalApi
import org.luckypray.dexkit.result.MethodData
import java.lang.reflect.Modifier

/*
 * Anchor sources (GPL-3.0), credited and then verified against the exact host
 * com.facebook.katana_588.0.0.42.55.apk with unzip + dexdump:
 *  - Hushfacebook patches/.../navigation/reelstabdot/HideReelsTabDotPatch.kt (jewel log tag)
 *  - Hushfacebook patches/.../feed/reels/Fingerprints.kt (feed tail-adder tag)
 *  - Hushfacebook extensions/.../navigation/FacebookTabs.java (WatchTab class name)
 * The tab-bar state anchor was read from classes2.dex directly. Obfuscated LX/ names
 * are deliberately never used here.
 */
internal const val JEWEL_COUNT = "FbMainTabActivityJewelController.getTrackedCountWithLogging"
internal const val TAB_STATE = "NavigationConfig accessed with no user ID available."
internal const val FEED_TAIL = "FeedUnitCollection.addElementAtTail"

internal const val FB_USER_SESSION = "com.facebook.auth.usersession.FbUserSession"
internal const val TAB_TAG = "com.facebook.navigation.tabbar.state.model.TabTag"
internal const val WATCH_TAB = "com.facebook.video.videohome.tab.WatchTab"
internal const val FEED_UNIT_EDGE = "com.facebook.graphql.model.GraphQLFeedUnitEdge"
internal const val FEED_CATEGORY = "com.crossapp.graphql.facebook.enums.GraphQLFeedStoryCategory"
internal const val IMMUTABLE_LIST = "com.google.common.collect.ImmutableList"

/** Enum constant names of GraphQLFeedStoryCategory that file a Reels showcase row. */
internal val REELS_CATEGORIES = setOf("FB_SHORTS", "FB_SHORTS_FALLBACK", "END_OF_FEED_REELS")

private fun DexKitBridge.anchored(anchor: String): List<MethodData> =
    findMethod { matcher { usingStrings(anchor) } }.filter(::callable)

private fun callable(method: MethodData): Boolean =
    method.name != "<init>" && method.name != "<clinit>" && !Modifier.isAbstract(method.modifiers)

// classes2.dex: static (FbUserSession, LX/01tc;, TabTag, int) -> int, the only holder of
// JEWEL_COUNT. Tab arg is param 2; WatchTab is a concrete TabTag on this build.
internal val jewelCounts = findMethodListDirect {
    anchored(JEWEL_COUNT).filter {
        Modifier.isStatic(it.modifiers) && it.paramCount == 4 &&
            it.paramTypeNames[0] == FB_USER_SESSION && it.paramTypeNames[2] == TAB_TAG &&
            it.paramTypeNames[3] == "int" && it.returnTypeName == "int"
    }
}

// classes2.dex: static void (state) -> void that reads NavigationConfig's ImmutableList,
// asks a Set about each cast TabTag and adds it to an ImmutableList.Builder. The class
// holds TAB_STATE in one of its other methods; the two invokes pick this method out.
internal val shownTabBuilders = findMethodListDirect {
    findMethod { matcher { usingStrings(TAB_STATE) } }
        .distinctBy { it.declaredClassName }
        .flatMap { it.declaredClass?.methods.orEmpty() }
        .filter {
            callable(it) && Modifier.isStatic(it.modifiers) && it.returnTypeName == "void" &&
                it.paramTypeNames.singleOrNull() == it.declaredClassName
        }.filter { method ->
            val calls = method.invokes
            calls.any { it.descriptor == "Ljava/util/Set;->contains(Ljava/lang/Object;)Z" } &&
                calls.any { it.descriptor == "Lcom/google/common/collect/ImmutableList\$Builder;->add(Ljava/lang/Object;)Lcom/google/common/collect/ImmutableList\$Builder;" }
        }
}

// classes2.dex: (GraphQLFeedUnitEdge) -> boolean holding FEED_TAIL. Every feed edge
// reaches this tail adder, including the pre-EOF Reels injector and the batch add.
internal val feedTailAdders = findMethodListDirect {
    anchored(FEED_TAIL).filter {
        it.returnTypeName == "boolean" && it.paramTypeNames == listOf(FEED_UNIT_EDGE)
    }
}

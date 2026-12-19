package io.github.nexalloy.revanced.facebook.ad

import io.github.nexalloy.morphe.findMethodDirect
import io.github.nexalloy.morphe.findMethodListDirect
import org.luckypray.dexkit.DexKitBridge
import org.luckypray.dexkit.query.enums.StringMatchType
import org.luckypray.dexkit.result.MethodData
import java.lang.reflect.Modifier

internal const val IMMUTABLE_LIST = "com.google.common.collect.ImmutableList"
internal const val EDGE = "com.facebook.graphql.model.GraphQLFeedUnitEdge"

// One pass per group, retaining the original anchor order and substring matches.
internal fun DexKitBridge.methodsUsingAny(anchors: List<String>): List<MethodData> {
    if (anchors.size == 1) return findMethod { matcher { usingStrings(anchors.single()) } }
    val matches = batchFindMethodUsingStrings {
        groups(anchors.associateWith { listOf(it) }, StringMatchType.Contains)
    }
    return anchors.flatMap { matches[it].orEmpty() }.distinctBy { it.descriptor }
}

// Keep the 1.27 anchors: obfuscated names change between releases. Never hook the
// shared (int)->String tables which now contain several of these literals in 588.
private fun DexKitBridge.anchored(vararg anchors: String): List<MethodData> =
    methodsUsingAny(anchors.asList()).filter { method ->
        method.name != "<init>" && method.name != "<clinit>" &&
            !Modifier.isAbstract(method.modifiers) &&
            !(Modifier.isStatic(method.modifiers) && method.returnTypeName == "java.lang.String" &&
                method.paramTypeNames == listOf("int"))
    }

internal val feedRequests = findMethodListDirect {
    anchored("FeedNetworkController.doAdChannelNetworkRequest").filter { it.returnTypeName == "void" } +
        anchored("ADS_CHANNEL_BACKGROUND_PREFETCH").filter {
            it.returnTypeName == "void" && it.paramTypeNames.size == 8
        }
}

internal val sponsoredPool = findMethodListDirect {
    anchored("FeedSponsoredStoryHolder.getTopValidAd", "Cannot add null or non-sponsored story",
        "not expected to be called in ad selection", "-WVCDF-NO-AD")
}

internal val multiAdRenderers = findMethodListDirect {
    anchored("FBMultiAdsFeedUnitKComponent").filter {
        it.paramTypeNames.size == 1 && it.returnType?.descriptor?.startsWith("L") == true
    }
}

internal val sponsoredRenderers = findMethodListDirect {
    anchored("NPE of attachment story", "Nothing Rendered.")
        .filter { it.returnType?.descriptor?.startsWith("L") == true }
}

internal val feedRunnable = findMethodDirect {
    findMethod {
        matcher {
            name("run")
            paramCount(0)
            returnType("void")
            declaredClass { usingStrings("Added stories to FUC") }
        }
    }.single()
}

internal val feedCacheFilters = findMethodListDirect {
    anchored("FeedCSRCacheFilter", "FeedCSRCacheFilter2025H1", "FeedCSRCacheFilter2026H1",
        "FeedCSRCacheFilter2026H2").filter {
        it.paramTypeNames.size == 4 && it.paramTypeNames[2] == IMMUTABLE_LIST &&
            it.returnType?.descriptor?.startsWith("L") == true
    }
}

// Litho components rendering the tiles of the stories tray strip (Create story,
// Music, PYMK/friend requests, story circles...). Nulling their render() is a
// valid host state: StoryTileSpecVitoComponent_profile already returns null.
internal val storyTileRenders = findMethodListDirect {
    val anchors = listOf(
        "AddToStoryTileComponent", "AddToStoryOverlayComponent",
        "AddToStoryTileCircularProfileLayoutComponent", "AddToStoryTileProfilePictureComponent",
        "AddToStoryCameraRollComponent", "AddToStoryHighlightNullComponent",
        "FriendRequestStoryTileComponent", "PYMKStoryTileComponent",
        "MusicMixtapeTileComponent", "SelfStatusTileComponent",
        "StoryTileSpecVitoComponent_profile", "StoryTileSpecVitoComponent_preview",
        "TopContentStoryTileComponent", "RetryStoryTileSpecVitoComponent",
        "OnlineNowTileComponent", "native_storiestray")
    methodsUsingAny(anchors).distinctBy { it.declaredClassName }
        .flatMap { it.declaredClass?.methods.orEmpty() }
        .filter { it.name == "render" && it.returnType?.descriptor?.startsWith("L") == true }
}

// The tray row itself: its root KComponent (render method A1B, seen live as
// TopOfFeedTrayRootComponent in the Litho view hierarchy) and the per-tile
// delayed-render wrapper. Nulling the root removes the whole strip at once.
internal val storiesTrayRoots = findMethodListDirect {
    anchored("TopOfFeedTrayRootComponent", "TileDelayedRenderComponent").filter {
        it.returnType?.descriptor?.startsWith("L") == true
    }
}

internal val reelsDispatchers = findMethodListDirect {
    // 591 moved the request into a Runnable. Its Future factory must still return
    // a Future, so intercept the void dispatcher that submits the ad job instead.
    val async = anchored("reels_ad_query_send").filter {
        it.returnTypeName == "void" && it.paramCount == 4 &&
            it.paramTypeNames[0] == "com.facebook.auth.usersession.FbUserSession" &&
            it.paramTypeNames[1] == it.declaredClassName && it.paramTypeNames[3] == "int" &&
            it.invokes.any { call ->
                call.descriptor == "Ljava/util/concurrent/Executor;->execute(Ljava/lang/Runnable;)V"
            }
    }
    // The eligibility flag shares a metadata builder with normal playback fields
    // on 588/591. Only use that legacy anchor on hosts without the async dispatcher.
    val direct = anchored("FBFetchReelsVideoAdsQuery", "REPLACE_POSTLOOP_WITH_BANNER")
    val legacy = if (async.isEmpty()) anchored("ReelsIsEligibleForInContentAds") else emptyList()
    (direct + async + legacy).filter { it.returnTypeName == "void" }.distinctBy { it.descriptor }
}

internal val reelsBannerRenderers = findMethodListDirect {
    anchored("REELS_BLOKS_BANNER_ADS_RENDER_COMPONENT_TEST_KEY").filter {
        it.paramTypeNames.size == 1 && it.returnType?.descriptor?.startsWith("L") == true
    }
}

internal val videoAdFetchers = findMethodListDirect {
    anchored("Kicking off video ad fetch", "Kicking off extended breaks fetch")
        .filter { it.returnTypeName == "void" }
}

internal val storyAdParsers = findMethodListDirect {
    val parsers = anchored("AdBucketParser.parse validation")
    // The 591 onSuccess callback also parses buckets inline. Both paths test
    // this same predicate before reading stories. Never short-circuit onSuccess.
    val validators = anchored("fb_story_ads_invalidation").filter { method ->
        method.returnTypeName == "boolean" && Modifier.isStatic(method.modifiers) &&
            method.paramTypeNames == listOf(
                "com.facebook.auth.usersession.FbUserSession", GRAPHQL_STORY, method.declaredClassName,
            ) && parsers.any { parser -> parser.invokes.any { it.descriptor == method.descriptor } }
    }
    validators.ifEmpty { parsers.filter { it.returnType?.descriptor?.startsWith("L") == true } }
}

@get:io.github.nexalloy.OptionalFingerprint
internal val legacyVideoTargets = findMethodListDirect {
    // Retained for older Facebook builds supported by the reference module.
    // 588's fb_in_content_ads literal belongs to an event builder, not a renderer.
    anchored("fb_in_content_ads").filter {
        it.paramTypeNames.size == 1 && it.returnType?.descriptor?.startsWith("L") == true
    }
}

internal val legacyAdBreakTargets = findMethodListDirect {
    anchored("AdBreakStateMachine",
        "Fetched and altered AdBreakStory when there's already an adbreak playing")
}

internal val legacyFullscreenFetch = findMethodListDirect {
    findMethod {
        matcher {
            name("maybeFetchTapToFullscreenAd")
            returnType("boolean")
            declaredClass { usingStrings("Host story doesn't have a media attachment") }
        }
    }
}

internal val shortsMidCardGetters = findMethodListDirect {
    findMethod {
        matcher { usingNumbers(3386882, 1742214758) }
    }.filter { it.paramTypeNames.isEmpty() && it.returnType?.descriptor?.startsWith("L") == true }
}

internal val marketplaceRequests = findMethodListDirect {
    findMethod {
        matcher {
            name("sendRequest")
            returnType("void")
            declaredClass { usingStrings("FBNetworkingModule_React_Native") }
        }
    }.filter { it.paramTypeNames.size == 9 &&
        it.paramTypeNames[4] == "com.facebook.react.bridge.ReadableMap" }
}

internal val marketplaceRenderers = findMethodListDirect {
    val candidates = methodsUsingAny(listOf(
        "MarketplaceVideoAdQuery", "MarketplaceVideoAdsComponent", "MarketplaceVideoAdsGrootLayoutSpec",
    )).distinctBy { it.declaredClassName }
        .flatMap { it.declaredClass?.methods.orEmpty() }
        .filter { it.paramCount == 1 }
    // The one-argument Litho layout method returns the same component base type
    // as the Reels banner renderer. Avoid constructors, setters and event builders.
    val componentTypes = reelsBannerRenderers().map { it.returnTypeName }.toSet()
    candidates.filter { it.name != "<init>" && it.returnTypeName in componentTypes &&
        !Modifier.isStatic(it.modifiers) && !Modifier.isAbstract(it.modifiers) }
        .distinctBy { it.descriptor }
}

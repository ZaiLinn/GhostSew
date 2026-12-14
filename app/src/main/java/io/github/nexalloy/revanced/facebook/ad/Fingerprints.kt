package io.github.nexalloy.revanced.facebook.ad

import io.github.nexalloy.morphe.findMethodDirect
import io.github.nexalloy.morphe.findMethodListDirect
import org.luckypray.dexkit.DexKitBridge
import org.luckypray.dexkit.result.MethodData
import java.lang.reflect.Modifier

internal const val IMMUTABLE_LIST = "com.google.common.collect.ImmutableList"
internal const val EDGE = "com.facebook.graphql.model.GraphQLFeedUnitEdge"

// Keep the 1.27 anchors: obfuscated names change between releases. Never hook the
// shared (int)->String tables which now contain several of these literals in 588.
private fun DexKitBridge.anchored(vararg anchors: String): List<MethodData> =
    anchors.flatMap { anchor ->
        findMethod { matcher { usingStrings(anchor) } }
    }.filter { method ->
        method.name != "<init>" && method.name != "<clinit>" &&
            !Modifier.isAbstract(method.modifiers) &&
            !(Modifier.isStatic(method.modifiers) && method.returnTypeName == "java.lang.String" &&
                method.paramTypeNames == listOf("int"))
    }.distinctBy { it.descriptor }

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
    anchors.flatMap { anchor ->
        findMethod {
            matcher {
                name("render")
                declaredClass { usingStrings(anchor) }
            }
        }
    }.filter {
        it.returnType?.descriptor?.startsWith("L") == true
    }.distinctBy { it.descriptor }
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
    // 1.27 already restricts these to void. In 588 the same query literal also
    // occurs in a ListenableFuture factory; suppress the dispatcher, not that factory.
    anchored("FBFetchReelsVideoAdsQuery", "REPLACE_POSTLOOP_WITH_BANNER",
        "ReelsIsEligibleForInContentAds").filter { it.returnTypeName == "void" }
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
    anchored("AdBucketParser.parse validation").filter { it.returnType?.descriptor?.startsWith("L") == true }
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
    val candidates = listOf("MarketplaceVideoAdQuery", "MarketplaceVideoAdsComponent",
        "MarketplaceVideoAdsGrootLayoutSpec").flatMap { anchor ->
        findMethod {
            matcher {
                paramCount(1)
                declaredClass { usingStrings(anchor) }
            }
        }
    }
    // The one-argument Litho layout method returns the same component base type
    // as the Reels banner renderer. Avoid constructors, setters and event builders.
    val componentTypes = reelsBannerRenderers().map { it.returnTypeName }.toSet()
    candidates.filter { it.name != "<init>" && it.returnTypeName in componentTypes &&
        !Modifier.isStatic(it.modifiers) && !Modifier.isAbstract(it.modifiers) }
        .distinctBy { it.descriptor }
}

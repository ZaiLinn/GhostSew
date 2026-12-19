package io.github.nexalloy.revanced.facebook

import io.github.nexalloy.revanced.facebook.ad.BlockAdTelemetry
import io.github.nexalloy.revanced.facebook.ad.HideAffiliateProductLinks
import io.github.nexalloy.revanced.facebook.ad.HideAiDetectedPosts
import io.github.nexalloy.revanced.facebook.ad.HideFeedAds
import io.github.nexalloy.revanced.facebook.ad.HideMarketplaceAds
import io.github.nexalloy.revanced.facebook.ad.HidePeopleYouMayKnow
import io.github.nexalloy.revanced.facebook.ad.HidePostPrompts
import io.github.nexalloy.revanced.facebook.ad.HideReelsAds
import io.github.nexalloy.revanced.facebook.ad.HideSponsoredSearchResults
import io.github.nexalloy.revanced.facebook.ad.HideStoriesTray
import io.github.nexalloy.revanced.facebook.ad.HideStoryAds
import io.github.nexalloy.revanced.facebook.ad.HideVideoAds
import io.github.nexalloy.revanced.facebook.download.FacebookDownloadFeedVideos
import io.github.nexalloy.revanced.facebook.download.FacebookDownloadPhoto
import io.github.nexalloy.revanced.facebook.download.FacebookDownloadReels
import io.github.nexalloy.revanced.facebook.download.FacebookDownloadStories
import io.github.nexalloy.revanced.facebook.reels.HideFeedReels
import io.github.nexalloy.revanced.facebook.reels.HideReelsTab
import io.github.nexalloy.revanced.facebook.reels.HideReelsTabDot

val FacebookPatches = arrayOf(
    HideFeedAds, HideStoriesTray, HideReelsAds, HideVideoAds, HideStoryAds, HideMarketplaceAds,
    HideSponsoredSearchResults, HideAffiliateProductLinks, HidePeopleYouMayKnow, HidePostPrompts, HideAiDetectedPosts,
    BlockAdTelemetry,
    HideReelsTab, HideFeedReels, HideReelsTabDot,
    FacebookDownloadPhoto, FacebookDownloadFeedVideos, FacebookDownloadReels, FacebookDownloadStories,
)

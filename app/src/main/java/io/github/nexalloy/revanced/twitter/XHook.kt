package io.github.nexalloy.revanced.twitter

import io.github.nexalloy.revanced.twitter.custom.*
import io.github.nexalloy.revanced.twitter.settings.XSettings
import io.github.nexalloy.revanced.twitter.downloads.XBatchSave
import io.github.nexalloy.revanced.twitter.downloads.XDownloadMedia
import io.github.nexalloy.revanced.twitter.links.XCleanShares
import io.github.nexalloy.revanced.twitter.links.XCustomShareDomain
import io.github.nexalloy.revanced.twitter.links.XOpenExpandedLinks
import io.github.nexalloy.revanced.twitter.live.XHideLiveVideoCarousel
import io.github.nexalloy.revanced.twitter.timeline.XFilterChineseSearchPosts
import io.github.nexalloy.revanced.twitter.timeline.XFilterChineseTimelinePosts
import io.github.nexalloy.revanced.twitter.timeline.XHideTimelineAds
import io.github.nexalloy.revanced.twitter.timeline.XHideWhoToFollow
import io.github.nexalloy.revanced.twitter.timeline.XHideRecommendedVideos
import io.github.nexalloy.revanced.twitter.upsell.XHideUpgradeButton

internal const val X_PACKAGE = "com.twitter.android"

val XPatches = arrayOf(
    XSettings,
    XHideTimelineAds,
    XHideWhoToFollow,
    XHideRecommendedVideos,
    XFilterChineseTimelinePosts,
    XFilterChineseSearchPosts,
    XHideUpgradeButton,
    XHideLiveVideoCarousel,
    XBottomNavigation,
    XSidebar,
    XDisableBlur,
    XOriginalImages,
    XHighQuality,
    XDownloadMedia,
    XBatchSave,
    XCleanShares,
    XCustomShareDomain,
    XOpenExpandedLinks,
)

package io.github.nexalloy.revanced.meta

import io.github.nexalloy.revanced.instagram.InstagramAskForVp9
import io.github.nexalloy.revanced.instagram.InstagramCallRecorder
import io.github.nexalloy.revanced.instagram.InstagramDontReportScreenshots
import io.github.nexalloy.revanced.instagram.InstagramDownloadVoiceMessages
import io.github.nexalloy.revanced.instagram.InstagramDontSaveRecentSearches
import io.github.nexalloy.revanced.instagram.InstagramExploreWithoutPersonalization
import io.github.nexalloy.revanced.instagram.InstagramDontSendFeedViewHistory
import io.github.nexalloy.revanced.instagram.InstagramDontSendReelWatchHistory
import io.github.nexalloy.revanced.instagram.InstagramDownloadStory
import io.github.nexalloy.revanced.instagram.InstagramFullResolutionPhotos
import io.github.nexalloy.revanced.instagram.InstagramPlaybackQuality
import io.github.nexalloy.revanced.instagram.InstagramHideAds
import io.github.nexalloy.revanced.instagram.InstagramHideExploreGrid
import io.github.nexalloy.revanced.instagram.InstagramHideInboxSuggestions
import io.github.nexalloy.revanced.instagram.InstagramHidePlusPrompts
import io.github.nexalloy.revanced.instagram.InstagramHideNewMessageButton
import io.github.nexalloy.revanced.instagram.InstagramHidePaidPartnershipReels
import io.github.nexalloy.revanced.instagram.InstagramHideProfileSuggestions
import io.github.nexalloy.revanced.instagram.InstagramHideSuggestedPosts
import io.github.nexalloy.revanced.instagram.InstagramHideSuggestedStories
import io.github.nexalloy.revanced.instagram.InstagramHideReelsSuggestions
import io.github.nexalloy.revanced.instagram.InstagramHideSeenReels
import io.github.nexalloy.revanced.instagram.InstagramKeepHdrOnPhotoUploads
import io.github.nexalloy.revanced.instagram.InstagramKeepHdrOnVideoUploads
import io.github.nexalloy.revanced.instagram.InstagramKeepPhotoLocations
import io.github.nexalloy.revanced.instagram.InstagramLockMessages
import io.github.nexalloy.revanced.instagram.InstagramOpenLinksExternally
import io.github.nexalloy.revanced.instagram.InstagramRemoveAdvertisingId
import io.github.nexalloy.revanced.instagram.InstagramSanitizeSharingLinks
import io.github.nexalloy.revanced.instagram.InstagramSaveProfilePicture
import io.github.nexalloy.revanced.instagram.InstagramSkipAdDataReminder
import io.github.nexalloy.revanced.instagram.InstagramUploadStoriesAtFullQuality
import io.github.nexalloy.revanced.instagram.InstagramZoomCommentPhotos
import io.github.nexalloy.revanced.meta.ads.HideAds
import io.github.nexalloy.revanced.meta.download.DownloadMedia
import io.github.nexalloy.revanced.meta.filter.SimplifiedChineseFilter
import io.github.nexalloy.revanced.meta.filter.TraditionalChineseFilter
import io.github.nexalloy.revanced.threads.ThreadsDisableAnalytics
import io.github.nexalloy.revanced.threads.ThreadsFullSizeProfilePictures
import io.github.nexalloy.revanced.threads.ThreadsMaxImageQuality
import io.github.nexalloy.revanced.threads.ThreadsDisableScreenshotDetection
import io.github.nexalloy.revanced.threads.ThreadsOpenLinksExternally
import io.github.nexalloy.revanced.threads.ThreadsPureBlack
import io.github.nexalloy.revanced.threads.ThreadsSanitizeSharingLinks
import io.github.nexalloy.revanced.threads.ThreadsSaveMedia

val MetaPatches = arrayOf(
    HideAds,
    DownloadMedia,
    InstagramAskForVp9,
    InstagramCallRecorder,
    InstagramDontReportScreenshots,
    InstagramDownloadVoiceMessages,
    InstagramDontSaveRecentSearches,
    InstagramExploreWithoutPersonalization,
    InstagramDontSendFeedViewHistory,
    InstagramDontSendReelWatchHistory,
    InstagramDownloadStory,
    InstagramFullResolutionPhotos,
    InstagramPlaybackQuality,
    InstagramHideAds,
    InstagramHideExploreGrid,
    InstagramHideInboxSuggestions,
    InstagramHidePlusPrompts,
    InstagramHideNewMessageButton,
    InstagramHidePaidPartnershipReels,
    InstagramHideProfileSuggestions,
    InstagramHideSuggestedPosts,
    InstagramHideSuggestedStories,
    InstagramHideReelsSuggestions,
    InstagramHideSeenReels,
    InstagramKeepHdrOnPhotoUploads,
    InstagramKeepHdrOnVideoUploads,
    InstagramKeepPhotoLocations,
    InstagramLockMessages,
    InstagramOpenLinksExternally,
    InstagramRemoveAdvertisingId,
    InstagramSanitizeSharingLinks,
    InstagramSaveProfilePicture,
    InstagramSkipAdDataReminder,
    InstagramUploadStoriesAtFullQuality,
    InstagramZoomCommentPhotos,
)

val ThreadsPatches = arrayOf(
    HideAds,
    SimplifiedChineseFilter,
    TraditionalChineseFilter,
    ThreadsDisableAnalytics,
    ThreadsDisableScreenshotDetection,
    ThreadsFullSizeProfilePictures,
    ThreadsMaxImageQuality,
    ThreadsOpenLinksExternally,
    ThreadsPureBlack,
    ThreadsSanitizeSharingLinks,
    ThreadsSaveMedia,
)

package io.github.nexalloy.activity

import io.github.nexalloy.Patch
import io.github.nexalloy.R
import io.github.nexalloy.revanced.instagram.InstagramAskForVp9
import io.github.nexalloy.revanced.instagram.InstagramCallRecorder
import io.github.nexalloy.revanced.instagram.InstagramDontReportScreenshots
import io.github.nexalloy.revanced.instagram.InstagramDontSaveRecentSearches
import io.github.nexalloy.revanced.instagram.InstagramDontSendFeedViewHistory
import io.github.nexalloy.revanced.instagram.InstagramDontSendReelWatchHistory
import io.github.nexalloy.revanced.instagram.InstagramDownloadStory
import io.github.nexalloy.revanced.instagram.InstagramDownloadVoiceMessages
import io.github.nexalloy.revanced.instagram.InstagramExploreWithoutPersonalization
import io.github.nexalloy.revanced.instagram.InstagramFullResolutionPhotos
import io.github.nexalloy.revanced.instagram.InstagramHideAds
import io.github.nexalloy.revanced.instagram.InstagramHideExploreGrid
import io.github.nexalloy.revanced.instagram.InstagramHideInboxSuggestions
import io.github.nexalloy.revanced.instagram.InstagramHideNewMessageButton
import io.github.nexalloy.revanced.instagram.InstagramHidePaidPartnershipReels
import io.github.nexalloy.revanced.instagram.InstagramHidePlusPrompts
import io.github.nexalloy.revanced.instagram.InstagramHideProfileSuggestions
import io.github.nexalloy.revanced.instagram.InstagramHideReelsSuggestions
import io.github.nexalloy.revanced.instagram.InstagramHideSeenReels
import io.github.nexalloy.revanced.instagram.InstagramHideSuggestedPosts
import io.github.nexalloy.revanced.instagram.InstagramHideSuggestedStories
import io.github.nexalloy.revanced.instagram.InstagramKeepHdrOnPhotoUploads
import io.github.nexalloy.revanced.instagram.InstagramKeepHdrOnVideoUploads
import io.github.nexalloy.revanced.instagram.InstagramKeepPhotoLocations
import io.github.nexalloy.revanced.instagram.InstagramLockMessages
import io.github.nexalloy.revanced.instagram.InstagramOpenLinksExternally
import io.github.nexalloy.revanced.instagram.InstagramPlaybackQuality
import io.github.nexalloy.revanced.instagram.InstagramRemoveAdvertisingId
import io.github.nexalloy.revanced.instagram.InstagramSanitizeSharingLinks
import io.github.nexalloy.revanced.instagram.InstagramSaveProfilePicture
import io.github.nexalloy.revanced.instagram.InstagramSkipAdDataReminder
import io.github.nexalloy.revanced.instagram.InstagramUploadStoriesAtFullQuality
import io.github.nexalloy.revanced.instagram.InstagramZoomCommentPhotos
import io.github.nexalloy.revanced.meta.ads.HideAds
import io.github.nexalloy.revanced.meta.download.DownloadMedia

// Keep presentation order independent of registration and hook execution order.
// Use the registered patch objects so version filtering and preference keys stay intact.
internal fun instagramSettingGroups(): List<Pair<Int, List<Patch>>> = listOf(
    R.string.settings_instagram_quality to listOf(
        InstagramPlaybackQuality,
        InstagramFullResolutionPhotos,
        InstagramAskForVp9,
        InstagramZoomCommentPhotos,
    ),
    R.string.settings_instagram_ads to listOf(
        HideAds,
        InstagramHideAds,
        InstagramHidePaidPartnershipReels,
        InstagramHidePlusPrompts,
        InstagramSkipAdDataReminder,
    ),
    R.string.settings_instagram_feed to listOf(
        InstagramHideSeenReels,
        InstagramHideSuggestedPosts,
        InstagramHideSuggestedStories,
        InstagramHideReelsSuggestions,
        InstagramHideProfileSuggestions,
        InstagramExploreWithoutPersonalization,
        InstagramHideExploreGrid,
    ),
    R.string.settings_instagram_downloads to listOf(
        DownloadMedia,
        InstagramDownloadStory,
        InstagramSaveProfilePicture,
        InstagramDownloadVoiceMessages,
    ),
    R.string.settings_instagram_uploads to listOf(
        InstagramUploadStoriesAtFullQuality,
        InstagramKeepHdrOnPhotoUploads,
        InstagramKeepHdrOnVideoUploads,
    ),
    R.string.settings_instagram_messages to listOf(
        InstagramLockMessages,
        InstagramHideInboxSuggestions,
        InstagramHideNewMessageButton,
        InstagramCallRecorder,
    ),
    R.string.settings_instagram_privacy to listOf(
        InstagramDontSendReelWatchHistory,
        InstagramDontSendFeedViewHistory,
        InstagramDontSaveRecentSearches,
        InstagramDontReportScreenshots,
        InstagramKeepPhotoLocations,
        InstagramRemoveAdvertisingId,
        InstagramSanitizeSharingLinks,
        InstagramOpenLinksExternally,
    ),
)

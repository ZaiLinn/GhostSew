package io.github.nexalloy.morphe.reddit

import io.github.nexalloy.ExtensionResourceHook
import io.github.nexalloy.morphe.reddit.ad.HideAds
import io.github.nexalloy.morphe.reddit.font.CustomFont
import io.github.nexalloy.morphe.reddit.font.ForceSystemFont
import io.github.nexalloy.morphe.reddit.font.finertext.RedditFinerTextSize
import io.github.nexalloy.morphe.reddit.interaction.avatars.HighQualityAvatars
import io.github.nexalloy.morphe.reddit.interaction.comments.RememberCollapsedComments
import io.github.nexalloy.morphe.reddit.interaction.dialogs.RemoveSubredditDialog
import io.github.nexalloy.morphe.reddit.interaction.maturedialog.SkipMaturePostDialog
import io.github.nexalloy.morphe.reddit.interaction.media.HideMediaViewerComponents
import io.github.nexalloy.morphe.reddit.interaction.media.KeepMediaViewerInSubreddit
import io.github.nexalloy.morphe.reddit.interaction.media.MediaViewerBlackBackground
import io.github.nexalloy.morphe.reddit.interaction.media.MediaViewerFade
import io.github.nexalloy.morphe.reddit.interaction.media.SwipeUpForComments
import io.github.nexalloy.morphe.reddit.interaction.profiles.SearchHiddenProfiles
import io.github.nexalloy.morphe.reddit.interaction.redgifs.RedgifsAudio
import io.github.nexalloy.morphe.reddit.interaction.reply.FullScreenReply
import io.github.nexalloy.morphe.reddit.interaction.screenshots.DisableScreenshotPopup
import io.github.nexalloy.morphe.reddit.layout.bottombar.RedditHighContrastNavigationButtons
import io.github.nexalloy.morphe.reddit.layout.bottombar.RedditSwipeBottomBar
import io.github.nexalloy.morphe.reddit.layout.collapseall.RedditCollapseAllComments
import io.github.nexalloy.morphe.reddit.layout.collapsedheaders.RedditCollapsedHeaders
import io.github.nexalloy.morphe.reddit.layout.contenttypefilter.contentTypeFilterPatch
import io.github.nexalloy.morphe.reddit.layout.copytext.RedditCopyText
import io.github.nexalloy.morphe.reddit.layout.customfeeds.RedditCustomFeedsSidebarRow
import io.github.nexalloy.morphe.reddit.layout.doubletap.RedditDoubleTapUpvote
import io.github.nexalloy.morphe.reddit.layout.emojireply.RedditCommentEmojiReply
import io.github.nexalloy.morphe.reddit.layout.feed.autoscroll.feedAutoScroll
import io.github.nexalloy.morphe.reddit.layout.feed.disableBottomBarAutoHide
import io.github.nexalloy.morphe.reddit.layout.feed.disableHomeFeedAutoRefresh
import io.github.nexalloy.morphe.reddit.layout.feed.disablePostDetailSwipe
import io.github.nexalloy.morphe.reddit.layout.feed.disableRefreshOnBack
import io.github.nexalloy.morphe.reddit.layout.feed.flairFilters
import io.github.nexalloy.morphe.reddit.layout.feed.keepFeedPosition
import io.github.nexalloy.morphe.reddit.layout.feed.keywordFilters
import io.github.nexalloy.morphe.reddit.layout.feed.media.feedMediaMaxHeight
import io.github.nexalloy.morphe.reddit.layout.feed.media.fullWidthFeedMedia
import io.github.nexalloy.morphe.reddit.layout.hide.RedditAutoModeratorComments
import io.github.nexalloy.morphe.reddit.layout.hide.RedditColorizeCommentIndentLines
import io.github.nexalloy.morphe.reddit.layout.hide.RedditHideAnswersPreview
import io.github.nexalloy.morphe.reddit.layout.hide.RedditHideAskButton
import io.github.nexalloy.morphe.reddit.layout.hide.RedditHideCommentFlairsAndBadges
import io.github.nexalloy.morphe.reddit.layout.hide.RedditHideCommunitiesShelf
import io.github.nexalloy.morphe.reddit.layout.hide.RedditHideCommunityHighlights
import io.github.nexalloy.morphe.reddit.layout.hide.RedditHideCommunityMenuBadge
import io.github.nexalloy.morphe.reddit.layout.hide.RedditHideInteractivePosts
import io.github.nexalloy.morphe.reddit.layout.hide.RedditHideNavigationButtons
import io.github.nexalloy.morphe.reddit.layout.hide.RedditHidePeopleAlsoSearchFor
import io.github.nexalloy.morphe.reddit.layout.hide.RedditHidePostButtons
import io.github.nexalloy.morphe.reddit.layout.search.RedditHideRedditSearch
import io.github.nexalloy.morphe.reddit.layout.hide.RedditHideRelatedPostsSection
import io.github.nexalloy.morphe.reddit.layout.hide.RedditHideSidebarComponents
import io.github.nexalloy.morphe.reddit.layout.hide.RedditHideTrendingShelves
import io.github.nexalloy.morphe.reddit.layout.hide.RedditSettingsInSidebar
import io.github.nexalloy.morphe.reddit.layout.hide.RedditShowFlairsInHomeFeed
import io.github.nexalloy.morphe.reddit.layout.hidepost.RedditAlwaysShowHide
import io.github.nexalloy.morphe.reddit.layout.playbackspeed.RedditVideoPlaybackSpeed
import io.github.nexalloy.morphe.reddit.layout.post.RedditCustomizePostLayout
import io.github.nexalloy.morphe.reddit.layout.posttext.RedditShowPostTextInFeed
import io.github.nexalloy.morphe.reddit.layout.sidepanel.RedditPostSidePanel
import io.github.nexalloy.morphe.reddit.layout.snapscroll.RedditSnapFeedScroll
import io.github.nexalloy.morphe.reddit.layout.statusbar.RedditImmersiveMode
import io.github.nexalloy.morphe.reddit.layout.subredditcreate.RedditSubredditCreateButton
import io.github.nexalloy.morphe.reddit.layout.suspensionbanner.HideSuspensionBanner
import io.github.nexalloy.morphe.reddit.layout.theme.RedditTheme
import io.github.nexalloy.morphe.reddit.layout.upsell.RedditHidePremiumUpsells
import io.github.nexalloy.morphe.reddit.layout.videopip.RedditVideoPip
import io.github.nexalloy.morphe.reddit.layout.videoquality.RedditDefaultVideoQuality
import io.github.nexalloy.morphe.reddit.layout.videosforyou.RedditHideVideosForYouShelf
import io.github.nexalloy.morphe.reddit.layout.viewedposts.hideViewedPosts
import io.github.nexalloy.morphe.reddit.layout.volumekeys.RedditVolumeKeyNavigation
import io.github.nexalloy.morphe.reddit.misc.debugging.EnableRedditDebugging
import io.github.nexalloy.morphe.reddit.misc.downloadlocation.RedditDownloadLocation
import io.github.nexalloy.morphe.reddit.misc.downloads.RedditAllowVideoDownloads
import io.github.nexalloy.morphe.reddit.misc.downloads.RedditDownloadAllFromGallery
import io.github.nexalloy.morphe.reddit.misc.guest.startAsGuestPatch
import io.github.nexalloy.morphe.reddit.misc.appicon.RedditAppIcon
import io.github.nexalloy.morphe.reddit.misc.openlink.OpenLinksDirectly
import io.github.nexalloy.morphe.reddit.misc.openlink.OpenLinksExternally
import io.github.nexalloy.morphe.reddit.misc.privacy.SanitizeSharingLinks
import io.github.nexalloy.morphe.reddit.misc.settings.SettingsHook
import io.github.nexalloy.morphe.reddit.misc.sharecontent.RedditSharePostContent
import io.github.nexalloy.morphe.reddit.misc.sharesheet.OpenRedditSystemShareSheet
import io.github.nexalloy.morphe.reddit.misc.trackers.DisableTrackers
import io.github.nexalloy.morphe.reddit.nsfw.FixNsfwWarning
import io.github.nexalloy.morphe.reddit.nsfw.PermanentNsfw

internal const val REDDIT_PACKAGE = "com.reddit.frontpage"
internal const val REDDIT_PORT_VERSION = "2026.39.1"
private const val REDDIT_MIN_MODERN_MAJOR = 2026
private const val REDDIT_MIN_MODERN_MINOR = 30

private val existingRedditPatches = arrayOf(
    // Adds the module assets to the host resources, for the extension settings UI.
    ExtensionResourceHook,
    SettingsHook,
    HideAds,
    SanitizeSharingLinks,
    startAsGuestPatch,
)

private val redditVersionPatches = arrayOf(
    disableHomeFeedAutoRefresh,
    disableRefreshOnBack,
    keepFeedPosition,
    disablePostDetailSwipe,
    disableBottomBarAutoHide,
    keywordFilters,
    flairFilters,
    hideViewedPosts,
    feedAutoScroll,
    feedMediaMaxHeight,
    fullWidthFeedMedia,
    RedditHideNavigationButtons,
    RedditHideSidebarComponents,
    RedditHidePostButtons,
    RedditHideCommentFlairsAndBadges,
    RedditHideCommunityHighlights,
    RedditHideCommunityMenuBadge,
    RedditHideCommunitiesShelf,
    RedditHideTrendingShelves,
    RedditHideVideosForYouShelf,
    RedditAlwaysShowHide,
    RedditHideInteractivePosts,
    RedditShowFlairsInHomeFeed,
    RedditHideRelatedPostsSection,
    RedditHideAnswersPreview,
    RedditHideAskButton,
    RedditHidePeopleAlsoSearchFor,
    RedditHideRedditSearch,
    RedditAutoModeratorComments,
    RedditCollapseAllComments,
    RedditColorizeCommentIndentLines,
    RedditSettingsInSidebar,
    RememberCollapsedComments,
    FullScreenReply,
    SearchHiddenProfiles,
    SwipeUpForComments,
    KeepMediaViewerInSubreddit,
    HideMediaViewerComponents,
    MediaViewerBlackBackground,
    MediaViewerFade,
    RedgifsAudio,
    HighQualityAvatars,
    RemoveSubredditDialog,
    DisableScreenshotPopup,
    RedditDownloadLocation,
    RedditSharePostContent,
    RedditCopyText,
    RedditCustomizePostLayout,
    OpenLinksDirectly,
    OpenLinksExternally,
    OpenRedditSystemShareSheet,
    RedditAppIcon,
    CustomFont,
    ForceSystemFont,
    RedditPostSidePanel,
    EnableRedditDebugging,
    RedditHidePremiumUpsells,
    contentTypeFilterPatch,
    DisableTrackers,
    SkipMaturePostDialog,
    FixNsfwWarning,
    PermanentNsfw,
    HideSuspensionBanner,
    RedditTheme,
    RedditImmersiveMode,
    RedditFinerTextSize,
    RedditHighContrastNavigationButtons,
    RedditSubredditCreateButton,
    RedditCustomFeedsSidebarRow,
    RedditDefaultVideoQuality,
    RedditDoubleTapUpvote,
    RedditCommentEmojiReply,
    RedditSwipeBottomBar,
    RedditCollapsedHeaders,
    RedditVolumeKeyNavigation,
    RedditSnapFeedScroll,
    RedditShowPostTextInFeed,
    RedditAllowVideoDownloads,
    RedditDownloadAllFromGallery,
    RedditVideoPlaybackSpeed,
    RedditVideoPip,
)

val RedditPatches = existingRedditPatches + redditVersionPatches

/**
 * Reddit 2026.30.0+ migrated settings and feed architecture to the modern Compose stack.
 * Enable the full patch set across 2026.30.0+ (with per-patch fail-closed isolation in
 * [io.github.nexalloy.PatchExecutor]) instead of disabling 50+ features on minor hotfixes.
 * A version that cannot be read or parsed is not proven modern, so only the core patch
 * set applies; users can override with the force_all_reddit_patches preference.
 */
internal fun isModernRedditVersion(versionName: String?): Boolean =
    redditAtLeast(versionName, REDDIT_MIN_MODERN_MAJOR, REDDIT_MIN_MODERN_MINOR)

internal fun redditAtLeast(versionName: String?, year: Int, week: Int): Boolean {
    if (versionName.isNullOrBlank()) return false
    val parts = versionName.trim().split('.')
    val major = parts.getOrNull(0)?.toIntOrNull() ?: return false
    val minor = parts.getOrNull(1)?.takeWhile { it.isDigit() }?.toIntOrNull() ?: 0
    return major > year || (major == year && minor >= week)
}

internal fun redditPatchesForVersion(
    versionName: String?,
    forceAllPatches: Boolean = false,
) = if (forceAllPatches || isModernRedditVersion(versionName)) RedditPatches else existingRedditPatches

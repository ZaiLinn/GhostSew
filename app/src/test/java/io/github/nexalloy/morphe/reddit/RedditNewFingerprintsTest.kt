package io.github.nexalloy.morphe.reddit

import io.github.nexalloy.ApkContext
import io.github.nexalloy.morphe.persistentKey
import io.github.nexalloy.morphe.reddit.nsfw.AccountPreferenceGetterFingerprint
import io.github.nexalloy.morphe.reddit.nsfw.NsfwSettingFingerprint
import org.luckypray.dexkit.wrap.DexMethod
import kotlin.test.assertEquals
import io.github.nexalloy.morphe.reddit.layout.collapsedheaders.SubredditHeaderCollapseFingerprint
import io.github.nexalloy.morphe.reddit.layout.collapsedheaders.TopAppBarStateConstructorFingerprint
import io.github.nexalloy.morphe.reddit.layout.posttext.FeedPostSectionContentFingerprint
import io.github.nexalloy.morphe.reddit.layout.posttext.GallerySectionToStringFingerprint
import io.github.nexalloy.morphe.reddit.layout.posttext.ImageSectionToStringFingerprint
import io.github.nexalloy.morphe.reddit.layout.posttext.PreviewTextSectionConstructorFingerprint
import io.github.nexalloy.morphe.reddit.layout.posttext.PreviewTextSectionContentFingerprint
import io.github.nexalloy.morphe.reddit.layout.posttext.PreviewTextSectionToStringFingerprint
import io.github.nexalloy.morphe.reddit.layout.posttext.RichTextSectionToStringFingerprint
import io.github.nexalloy.morphe.reddit.layout.posttext.VideoSectionToStringFingerprint
import io.github.nexalloy.morphe.reddit.layout.posttext.previewTextPaddingDefaultMethod
import io.github.nexalloy.morphe.reddit.layout.posttext.previewTextSectionDataField
import io.github.nexalloy.morphe.reddit.layout.snapscroll.CustomFeedContentFingerprint
import io.github.nexalloy.morphe.reddit.layout.snapscroll.DefaultFlingDecayFingerprint
import io.github.nexalloy.morphe.reddit.layout.snapscroll.FeedListStateFingerprint
import io.github.nexalloy.morphe.reddit.layout.snapscroll.FlingAnimationFingerprint
import io.github.nexalloy.morphe.reddit.layout.snapscroll.postDetailListStateMethods
import io.github.nexalloy.morphe.reddit.layout.snapscroll.ScrollingLogicConstructorFingerprint
import io.github.nexalloy.morphe.reddit.layout.snapscroll.SnapFlingBehaviorConstructorFingerprint
import io.github.nexalloy.morphe.reddit.layout.snapscroll.SnapFlingResultFingerprint
import io.github.nexalloy.morphe.reddit.layout.snapscroll.SpringFactoryFingerprint
import io.github.nexalloy.morphe.reddit.layout.snapscroll.customFeedComposableMethod
import io.github.nexalloy.morphe.reddit.layout.snapscroll.defaultFlingDecayField
import io.github.nexalloy.morphe.reddit.layout.snapscroll.flingAnimationThis0Field
import io.github.nexalloy.morphe.reddit.layout.snapscroll.flingBehaviorPerformFlingMethod
import io.github.nexalloy.morphe.reddit.layout.snapscroll.scrollingLogicScrollableStateField
import io.github.nexalloy.morphe.reddit.layout.snapscroll.snapFlingResultThis0Field
import io.github.nexalloy.morphe.reddit.layout.snapscroll.snapProviderApproachMethod
import io.github.nexalloy.morphe.reddit.layout.snapscroll.snapProviderSnapMethod
import io.github.nexalloy.morphe.reddit.layout.volumekeys.AppCompatActivityDispatchKeyEventFingerprint
import io.github.nexalloy.morphe.reddit.layout.volumekeys.CommentListConstructorFingerprint
import io.github.nexalloy.morphe.reddit.layout.volumekeys.CommentsParamsToStringFingerprint
import io.github.nexalloy.morphe.reddit.layout.volumekeys.FeedVisibleItemsFingerprint
import io.github.nexalloy.morphe.reddit.layout.volumekeys.LazyListRequestScrollToItemFingerprint
import io.github.nexalloy.morphe.reddit.layout.volumekeys.LazyListVisibleItemsFingerprint
import io.github.nexalloy.morphe.reddit.layout.volumekeys.PostDetailPagerPageSelectedFingerprint
import io.github.nexalloy.morphe.reddit.layout.volumekeys.PostDetailPagerScreenConstructorFingerprint
import io.github.nexalloy.morphe.reddit.layout.volumekeys.RequestScrollToNextRootFingerprint
import io.github.nexalloy.morphe.reddit.layout.volumekeys.ScrollRequesterConstructorFingerprint
import io.github.nexalloy.morphe.reddit.layout.volumekeys.ScrollToNextRootFingerprint
import io.github.nexalloy.morphe.reddit.layout.volumekeys.commentListParamsField
import io.github.nexalloy.morphe.reddit.layout.volumekeys.commentListScrollStateField
import io.github.nexalloy.morphe.reddit.layout.volumekeys.commentsParamsPostIdField
import io.github.nexalloy.morphe.reddit.layout.volumekeys.feedContentOffsetTopField
import io.github.nexalloy.morphe.reddit.layout.volumekeys.feedIsScreenVisibleField
import io.github.nexalloy.morphe.reddit.layout.volumekeys.feedListStateField
import io.github.nexalloy.morphe.reddit.layout.volumekeys.lazyListItemIndexField
import io.github.nexalloy.morphe.reddit.layout.volumekeys.lazyListItemOffsetField
import io.github.nexalloy.morphe.reddit.layout.volumekeys.lazyListItemSizeField
import io.github.nexalloy.morphe.reddit.layout.volumekeys.lazyListLayoutInfoMethod
import io.github.nexalloy.morphe.reddit.layout.volumekeys.lazyListViewportStartField
import io.github.nexalloy.morphe.reddit.layout.volumekeys.lazyListVisibleItemsField
import io.github.nexalloy.morphe.reddit.layout.volumekeys.pagerSelectedPostIdField
import io.github.nexalloy.morphe.reddit.layout.volumekeys.pagerViewField
import io.github.nexalloy.morphe.reddit.layout.volumekeys.scrollRequesterStateField
import io.github.nexalloy.morphe.reddit.layout.volumekeys.scrollStateFlowField
import io.github.nexalloy.morphe.reddit.layout.volumekeys.scrollStatePositionField
import io.github.nexalloy.morphe.reddit.layout.volumekeys.scrollToNextRootThis0Field
import io.github.nexalloy.morphe.reddit.misc.downloads.CommentVideoClickedEventConstructorFingerprint
import io.github.nexalloy.morphe.reddit.misc.downloads.CommentVideoHandleEventFingerprint
import io.github.nexalloy.morphe.reddit.misc.downloads.CommentVideoMenuItemConstructorFingerprint
import io.github.nexalloy.morphe.reddit.misc.downloads.CommentVideoMenuItemsFingerprint
import io.github.nexalloy.morphe.reddit.misc.downloads.CommentVideoOpenMenuFingerprint
import io.github.nexalloy.morphe.reddit.misc.downloads.CommentVideoPageToStringFingerprint
import io.github.nexalloy.morphe.reddit.misc.downloads.RedditVideoGetDownloadUrlFingerprint
import io.github.nexalloy.morphe.reddit.misc.downloads.commentVideoClickedMediaIdField
import io.github.nexalloy.morphe.reddit.misc.downloads.commentVideoListBuilderBuildMethod
import io.github.nexalloy.morphe.reddit.misc.downloads.commentVideoMenuItemEventField
import io.github.nexalloy.morphe.reddit.misc.downloads.commentVideoOpenMenuPagesField
import io.github.nexalloy.morphe.reddit.misc.downloads.commentVideoUrlsField
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import java.io.File
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class RedditNewFingerprintsTest {
    private fun redditApk(): File = File("binaries/com.reddit.frontpage_2026.39.1.apk")

    @Test
    fun `Reddit preference and setting queries keep distinct targets on cold and warm starts`() {
        val apk = redditApk()
        assumeTrue(apk.isFile, "Reddit 2026.39.1 APK not present at ${apk.path}")
        val cache = mutableMapOf<String, String>()
        fun queries() = listOf(
            AccountPreferenceGetterFingerprint("getOver18"),
            AccountPreferenceGetterFingerprint("getSearchIncludeOver18"),
            NsfwSettingFingerprint("label_over18"),
            NsfwSettingFingerprint("label_blur_nsfw_images"),
        )
        ApkContext(apk.absolutePath).use { ctx ->
            ctx.setupCurrentThread()
            for (query in queries()) {
                val key = assertNotNull(query.persistentKey)
                val descriptor = with(ctx.dexkit) { query.run().descriptor }
                query.validateDescriptor(DexMethod(descriptor))
                assertEquals(null, cache.put(key, descriptor))
            }
        }
        assertEquals(4, cache.values.distinct().size)
        for (query in queries().reversed()) {
            val descriptor = cache.getValue(assertNotNull(query.persistentKey))
            query.validateDescriptor(DexMethod(descriptor))
        }
    }

    @Test
    fun `all five ported Reddit patches resolve against Reddit 2026_39_1`() {
        val apk = redditApk()
        assumeTrue(apk.isFile, "Reddit 2026.39.1 APK not present at ${apk.path}")

        ApkContext(apk.absolutePath).use { ctx ->
            ctx.setupCurrentThread()
            with(ctx.dexkit) {
                // Collapsed page headers
                assertNotNull(TopAppBarStateConstructorFingerprint())
                assertNotNull(SubredditHeaderCollapseFingerprint())

                // Volume key navigation
                assertNotNull(AppCompatActivityDispatchKeyEventFingerprint())
                assertNotNull(RequestScrollToNextRootFingerprint())
                assertNotNull(ScrollRequesterConstructorFingerprint())
                assertNotNull(ScrollToNextRootFingerprint())
                assertNotNull(scrollToNextRootThis0Field())
                assertNotNull(scrollRequesterStateField())
                assertNotNull(scrollStateFlowField())
                assertNotNull(scrollStatePositionField())
                assertNotNull(PostDetailPagerScreenConstructorFingerprint())
                assertNotNull(PostDetailPagerPageSelectedFingerprint())
                assertNotNull(pagerSelectedPostIdField())
                assertNotNull(pagerViewField())
                assertNotNull(CommentsParamsToStringFingerprint())
                assertNotNull(commentsParamsPostIdField())
                assertNotNull(CommentListConstructorFingerprint())
                assertNotNull(commentListParamsField())
                assertNotNull(commentListScrollStateField())
                assertNotNull(FeedVisibleItemsFingerprint())
                assertNotNull(feedIsScreenVisibleField())
                assertNotNull(feedContentOffsetTopField())
                assertNotNull(feedListStateField())
                assertNotNull(lazyListLayoutInfoMethod())
                assertNotNull(lazyListViewportStartField())
                assertNotNull(lazyListItemOffsetField())
                assertNotNull(lazyListItemIndexField())
                assertNotNull(lazyListItemSizeField())
                assertNotNull(LazyListRequestScrollToItemFingerprint())
                assertNotNull(LazyListVisibleItemsFingerprint())
                assertNotNull(lazyListVisibleItemsField())

                // Snap feed scrolling
                assertNotNull(FlingAnimationFingerprint())
                assertNotNull(flingAnimationThis0Field())
                assertNotNull(flingBehaviorPerformFlingMethod())
                assertNotNull(ScrollingLogicConstructorFingerprint())
                assertNotNull(scrollingLogicScrollableStateField())
                assertNotNull(SnapFlingResultFingerprint())
                assertNotNull(snapFlingResultThis0Field())
                assertNotNull(snapProviderApproachMethod())
                assertNotNull(snapProviderSnapMethod())
                assertNotNull(SnapFlingBehaviorConstructorFingerprint())
                assertNotNull(DefaultFlingDecayFingerprint())
                assertNotNull(defaultFlingDecayField())
                assertNotNull(SpringFactoryFingerprint())
                assertNotNull(CustomFeedContentFingerprint())
                assertNotNull(customFeedComposableMethod())
                assertNotNull(FeedListStateFingerprint())
                assertTrue(postDetailListStateMethods().isNotEmpty())

                // Show post text in feed
                assertNotNull(FeedPostSectionContentFingerprint())
                assertNotNull(PreviewTextSectionToStringFingerprint())
                assertNotNull(PreviewTextSectionConstructorFingerprint())
                assertNotNull(previewTextSectionDataField())
                assertNotNull(PreviewTextSectionContentFingerprint())
                assertNotNull(previewTextPaddingDefaultMethod())
                assertNotNull(RichTextSectionToStringFingerprint())
                assertNotNull(ImageSectionToStringFingerprint())
                assertNotNull(GallerySectionToStringFingerprint())
                assertNotNull(VideoSectionToStringFingerprint())

                // Allow video downloads (Downloads)
                assertNotNull(RedditVideoGetDownloadUrlFingerprint())
                assertNotNull(CommentVideoPageToStringFingerprint())
                assertNotNull(commentVideoUrlsField())
                assertNotNull(CommentVideoOpenMenuFingerprint())
                assertNotNull(commentVideoOpenMenuPagesField())
                assertNotNull(CommentVideoMenuItemsFingerprint())
                assertNotNull(commentVideoListBuilderBuildMethod())
                assertNotNull(CommentVideoMenuItemConstructorFingerprint())
                assertNotNull(commentVideoMenuItemEventField())
                assertNotNull(CommentVideoClickedEventConstructorFingerprint())
                assertNotNull(commentVideoClickedMediaIdField())
                assertNotNull(CommentVideoHandleEventFingerprint())
            }
        }
    }
}

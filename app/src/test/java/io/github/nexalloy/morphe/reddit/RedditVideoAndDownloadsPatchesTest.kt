package io.github.nexalloy.morphe.reddit

import app.morphe.extension.reddit.patches.VideoPipPatch
import app.morphe.extension.reddit.patches.VideoPlaybackSpeedPatch
import app.morphe.extension.reddit.utils.PostMedia
import io.github.nexalloy.ApkContext
import io.github.nexalloy.morphe.reddit.layout.playbackspeed.PlaybackSpeedBranches
import io.github.nexalloy.morphe.reddit.layout.playbackspeed.VideoPlaybackSpeedParserFingerprint
import io.github.nexalloy.morphe.reddit.layout.playbackspeed.videoPlaybackSpeedGetEntriesMethod
import io.github.nexalloy.morphe.reddit.layout.videopip.ChromeStateModificationToStringFingerprint
import io.github.nexalloy.morphe.reddit.layout.videopip.FullBleedCurrentPageFingerprint
import io.github.nexalloy.morphe.reddit.layout.videopip.LegacyFullBleedSetActiveFingerprint
import io.github.nexalloy.morphe.reddit.layout.videopip.LegacyPostNsfwToStringFingerprint
import io.github.nexalloy.morphe.reddit.layout.videopip.LegacyVideoPagePostToStringFingerprint
import io.github.nexalloy.morphe.reddit.layout.videopip.PictureInPictureModeChangedFingerprint
import io.github.nexalloy.morphe.reddit.layout.videopip.ToggleChromeFingerprint
import io.github.nexalloy.morphe.reddit.layout.videopip.UserLeaveHintFingerprint
import io.github.nexalloy.morphe.reddit.layout.videopip.VideoDimensionsToStringFingerprint
import io.github.nexalloy.morphe.reddit.layout.videopip.VideoMediaStateConstructorFingerprint
import io.github.nexalloy.morphe.reddit.layout.videopip.VideoMediaStateToStringFingerprint
import io.github.nexalloy.morphe.reddit.layout.videopip.VideoMetadataToStringFingerprint
import io.github.nexalloy.morphe.reddit.layout.videopip.VideoPageToStringFingerprint
import io.github.nexalloy.morphe.reddit.layout.videopip.chromeApplyModificationMethod
import io.github.nexalloy.morphe.reddit.layout.videopip.chromeStateModificationConstructor
import io.github.nexalloy.morphe.reddit.layout.videopip.fullBleedChromeProducerField
import io.github.nexalloy.morphe.reddit.layout.videopip.legacyPostNsfwField
import io.github.nexalloy.morphe.reddit.layout.videopip.legacyVideoPagePostField
import io.github.nexalloy.morphe.reddit.layout.videopip.videoDimensionsHeightField
import io.github.nexalloy.morphe.reddit.layout.videopip.videoDimensionsWidthField
import io.github.nexalloy.morphe.reddit.layout.videopip.videoMetadataDimensionsField
import io.github.nexalloy.morphe.reddit.layout.videopip.videoPageChromeField
import io.github.nexalloy.morphe.reddit.layout.videopip.videoPageMetadataField
import io.github.nexalloy.morphe.reddit.misc.downloads.DownloadMediaLambdaConstructorFingerprint
import io.github.nexalloy.morphe.reddit.misc.downloads.FbpActivityOnCreateFingerprint
import io.github.nexalloy.morphe.reddit.misc.downloads.ShareActionDownloadMediaFingerprint
import io.github.nexalloy.morphe.reddit.misc.downloads.ShareActionHandlerConstructorFingerprint
import io.github.nexalloy.morphe.reddit.misc.downloads.ShareSheetLoadLinkArgsFingerprint
import io.github.nexalloy.morphe.reddit.misc.downloads.ShareSheetLoadLinkFingerprint
import io.github.nexalloy.morphe.reddit.misc.downloads.actionSheetArgsShareableDataField
import io.github.nexalloy.morphe.reddit.misc.downloads.downloadMediaLambdaThis0Field
import io.github.nexalloy.morphe.reddit.misc.downloads.shareActionHandlerArgsField
import io.github.nexalloy.morphe.reddit.misc.downloads.shareActionLaunchCoroutineMethod
import io.github.nexalloy.morphe.reddit.misc.downloads.shareSheetLinkGetPromotedMethod
import io.github.nexalloy.morphe.reddit.misc.downloads.shareablePostDataIdField
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class RedditVideoAndDownloadsPatchesTest {
    private fun redditApk(): File = File("binaries/com.reddit.frontpage_2026.39.1.apk")

    @Test
    fun `nested speed and unrelated parser branches cannot override each other`() {
        val branches = PlaybackSpeedBranches()
        branches.markSpeedVariant()
        branches.enter()
        branches.enter()
        branches.markSpeedVariant()
        assertTrue(branches.exit())
        assertFalse(branches.exit())

        branches.enter()
        branches.markSpeedVariant()
        branches.enter()
        assertFalse(branches.exit())
        assertTrue(branches.exit())
        branches.enter()
        assertFalse(branches.exit())
    }

    @Test
    fun `video and gallery download patches are registered and preserve existing download keys`() {
        val names = RedditPatches.map { it.name }.toSet()
        assertTrue("Video playback speed" in names)
        assertTrue("Video picture-in-picture" in names)
        assertTrue("Download all from gallery" in names)
        // Preserve existing SharedPreferences keys.
        assertTrue("Download location" in names)
        assertTrue("Allow video downloads" in names)

        val modernNames = redditPatchesForVersion("2026.39.1").map { it.name }.toSet()
        assertTrue("Video playback speed" in modernNames)
        assertTrue("Video picture-in-picture" in modernNames)
        assertTrue("Download all from gallery" in modernNames)
    }

    @Test
    fun `extension helpers normalize gallery urls and expose playback controls`() {
        assertEquals(
            "https://preview.redd.it/img.jpg?width=1080&auto=webp",
            PostMedia.toDownloadUrl("//preview.redd.it/img.jpg?width=1080&amp;auto=webp"),
        )
        assertEquals(
            listOf(
                VideoPlaybackSpeedPatch.PlaybackSpeedControls.DEFAULT,
                VideoPlaybackSpeedPatch.PlaybackSpeedControls.MENU,
                VideoPlaybackSpeedPatch.PlaybackSpeedControls.MENU_AND_HOLD,
            ),
            VideoPlaybackSpeedPatch.PlaybackSpeedControls.values().toList(),
        )
        assertFalse(VideoPipPatch.isAppActive())
    }

    @Test
    fun `video playback speed, video PiP, and gallery download fingerprints resolve on Reddit 2026_39_1`() {
        val apk = redditApk()
        assumeTrue(apk.isFile, "Reddit 2026.39.1 APK not present at ${apk.path}")

        ApkContext(apk.absolutePath).use { ctx ->
            ctx.setupCurrentThread()
            with(ctx.dexkit) {
                // 1. Video playback speed
                assertNotNull(VideoPlaybackSpeedParserFingerprint())
                assertEquals("getEntries", videoPlaybackSpeedGetEntriesMethod().name)

                // 2. Video picture-in-picture
                assertEquals("onUserLeaveHint", UserLeaveHintFingerprint().name)
                assertEquals("onPictureInPictureModeChanged", PictureInPictureModeChangedFingerprint().name)
                assertNotNull(LegacyFullBleedSetActiveFingerprint())
                assertNotNull(ChromeStateModificationToStringFingerprint())
                assertNotNull(ToggleChromeFingerprint())
                assertEquals("<init>", chromeStateModificationConstructor().name)
                assertNotNull(chromeApplyModificationMethod())
                assertNotNull(FullBleedCurrentPageFingerprint())
                assertNotNull(fullBleedChromeProducerField())
                assertNotNull(VideoPageToStringFingerprint())
                assertNotNull(videoPageMetadataField())
                assertNotNull(videoPageChromeField())
                assertNotNull(LegacyVideoPagePostToStringFingerprint())
                assertNotNull(legacyVideoPagePostField())
                assertNotNull(LegacyPostNsfwToStringFingerprint())
                assertNotNull(legacyPostNsfwField())
                assertNotNull(VideoMetadataToStringFingerprint())
                assertNotNull(videoMetadataDimensionsField())
                assertNotNull(VideoDimensionsToStringFingerprint())
                assertNotNull(videoDimensionsWidthField())
                assertNotNull(videoDimensionsHeightField())
                assertNotNull(VideoMediaStateToStringFingerprint())
                assertEquals("<init>", VideoMediaStateConstructorFingerprint().name)

                // 3. Download all from gallery
                assertEquals("invokeSuspend", ShareSheetLoadLinkFingerprint().name)
                assertEquals("getPromoted", shareSheetLinkGetPromotedMethod().name)
                assertEquals("invokeSuspend", ShareSheetLoadLinkArgsFingerprint().name)
                assertNotNull(actionSheetArgsShareableDataField())
                assertNotNull(shareablePostDataIdField())
                assertEquals("onCreate", FbpActivityOnCreateFingerprint().name)
                assertNotNull(ShareActionDownloadMediaFingerprint())
                assertNotNull(shareActionLaunchCoroutineMethod())
                assertEquals("<init>", DownloadMediaLambdaConstructorFingerprint().name)
                assertNotNull(downloadMediaLambdaThis0Field())
                assertEquals("<init>", ShareActionHandlerConstructorFingerprint().name)
                assertNotNull(shareActionHandlerArgsField())
            }
        }
    }
}

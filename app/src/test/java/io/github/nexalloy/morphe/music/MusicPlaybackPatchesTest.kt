package io.github.nexalloy.morphe.music

import io.github.nexalloy.morphe.music.interaction.playlisttracktap.CommandBuilderGetExtensionFingerprint
import io.github.nexalloy.morphe.music.interaction.playlisttracktap.playlistTrackTapPatch
import io.github.nexalloy.morphe.music.interaction.playlisttracktap.watchEndpointDefaultInstanceField
import io.github.nexalloy.morphe.music.interaction.playlisttracktap.watchEndpointExtensionField
import io.github.nexalloy.morphe.music.interaction.playlisttracktap.watchEndpointPlaylistIdField
import io.github.nexalloy.morphe.music.interaction.playlisttracktap.watchEndpointPlaylistIndexField
import io.github.nexalloy.morphe.music.interaction.playlisttracktap.watchEndpointPresenceBitsField
import io.github.nexalloy.morphe.music.interaction.remember.shufflestate.AlbumShuffleRuntime
import io.github.nexalloy.morphe.music.interaction.remember.shufflestate.DisplayedQueueMoveFingerprint
import io.github.nexalloy.morphe.music.interaction.remember.shufflestate.QueueRemovalMutationFingerprint
import io.github.nexalloy.morphe.music.interaction.remember.shufflestate.ShuffleOnClickFingerprint
import io.github.nexalloy.morphe.music.interaction.remember.shufflestate.albumShuffleMoveNotifierMethod
import io.github.nexalloy.morphe.music.interaction.remember.shufflestate.albumShuffleMutationProviderField
import io.github.nexalloy.morphe.music.interaction.remember.shufflestate.albumShuffleMutationProviderMethod
import io.github.nexalloy.morphe.music.interaction.remember.shufflestate.albumShufflePatch
import io.github.nexalloy.morphe.music.interaction.remember.shufflestate.shuffleStateGetter
import io.github.nexalloy.morphe.music.misc.album.CommandResolverFingerprint
import io.github.nexalloy.morphe.music.misc.album.WatchEndpointCommandBuilderFingerprint
import io.github.nexalloy.morphe.music.misc.settings.SettingsHook
import io.github.nexalloy.morphe.music.video.quality.MusicPlaybackStartParametersInitFingerprint
import io.github.nexalloy.morphe.music.video.quality.MusicPlaybackStartParametersToStringFingerprint
import io.github.nexalloy.morphe.music.video.quality.MusicVideoQualityFingerprint
import io.github.nexalloy.morphe.music.video.quality.VideoQualityItemOnClickFingerprint
import io.github.nexalloy.morphe.music.video.quality.VideoQualityMenuSetQualitiesFingerprint
import io.github.nexalloy.morphe.music.video.quality.musicInitialResolutionField
import io.github.nexalloy.morphe.music.video.quality.rememberVideoQualityPatch
import io.github.nexalloy.morphe.music.video.quality.videoQualityMenuListenerField
import io.github.nexalloy.morphe.music.video.quality.videoQualityResolutionField
import io.github.nexalloy.morphe.music.video.quality.videoQualitySetImplementations
import io.github.nexalloy.morphe.music.video.quality.videoQualitySetMethod
import io.github.nexalloy.morphe.music.video.speed.playbackSpeedPatch
import io.github.nexalloy.morphe.shared.misc.videoinformation.PlaybackParametersSetterFingerprint
import io.github.nexalloy.morphe.shared.misc.videoinformation.PlaybackParametersToStringFingerprint
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import org.luckypray.dexkit.DexKitBridge
import java.io.File
import java.lang.reflect.Modifier
import kotlin.random.Random
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class MusicPlaybackPatchesTest {

    private fun musicApk(): File =
        System.getenv("MUSIC_TEST_APK")?.let(::File)
            ?: File("binaries/com.google.android.apps.youtube.music_9.46.51.apk")

    @Test
    fun `all four playback patches are registered before SettingsHook`() {
        val patches = YTMusicPatches.toList()
        val settingsIndex = patches.indexOf(SettingsHook)
        assertTrue(settingsIndex > 0, "SettingsHook must be registered")

        for (patch in listOf(
            playbackSpeedPatch,
            rememberVideoQualityPatch,
            playlistTrackTapPatch,
            albumShufflePatch,
        )) {
            val index = patches.indexOf(patch)
            assertTrue(index >= 0, "${patch.name} must be registered in YTMusicPatches")
            assertTrue(index < settingsIndex, "${patch.name} must run before SettingsHook")
        }
    }

    @Test
    fun `album shuffle runtime preserves played tracks and only shuffles unplayed tracks`() {
        assertTrue(AlbumShuffleRuntime.isAlbumPlaylist("OLAK5uy_exampleAlbumId"))
        assertTrue(AlbumShuffleRuntime.isAlbumPlaylist("MPREb_exampleAlbumId"))
        assertFalse(AlbumShuffleRuntime.isAlbumPlaylist("PL12345"))
        assertFalse(AlbumShuffleRuntime.isAlbumPlaylist(null))

        val items = listOf("v1", "v2", "v3", "v4", "v5", "v6")
        val desired = AlbumShuffleRuntime.computeDesiredOrder(
            currentItems = items,
            preShuffleItems = items,
            playedIds = setOf("v1"),
            currentVideoId = "v2",
            videoIdOf = { it },
            random = Random(42),
        )
        assertNotNull(desired)
        assertEquals("v1", desired[0], "played track must stay in place")
        assertEquals("v2", desired[1], "current track must stay in place")
        assertEquals(setOf("v3", "v4", "v5", "v6"), desired.subList(2, 6).toSet())
    }

    @Test
    fun `music 94651 playback speed fingerprints resolve`() {
        val apk = musicApk()
        assumeTrue(apk.isFile, "Supply Music 9.46.51 base APK with MUSIC_TEST_APK")
        System.loadLibrary("dexkit")
        DexKitBridge.create(apk.absolutePath).use { bridge ->
            with(bridge) {
                val toString = PlaybackParametersToStringFingerprint()
                assertNotNull(toString)
                val setter = PlaybackParametersSetterFingerprint()
                assertNotNull(setter)
                val floatFields = toString.declaredClass!!.fields.filter { it.type.descriptor == "F" }
                assertTrue(floatFields.size >= 2, "Expected at least 2 float fields on PlaybackParameters")
            }
        }
    }

    @Test
    fun `music 94651 remember video quality fingerprints resolve`() {
        val apk = musicApk()
        assumeTrue(apk.isFile, "Supply Music 9.46.51 base APK with MUSIC_TEST_APK")
        System.loadLibrary("dexkit")
        DexKitBridge.create(apk.absolutePath).use { bridge ->
            with(bridge) {
                assertNotNull(MusicVideoQualityFingerprint())
                assertNotNull(MusicPlaybackStartParametersToStringFingerprint())
                assertNotNull(musicInitialResolutionField())
                assertNotNull(MusicPlaybackStartParametersInitFingerprint())
                assertNotNull(VideoQualityMenuSetQualitiesFingerprint())
                assertNotNull(VideoQualityItemOnClickFingerprint())
                assertEquals("I", videoQualityResolutionField().type.descriptor)
                assertEquals(listOf("I"), videoQualitySetMethod().paramTypes.map { it.descriptor })
                assertNotNull(videoQualityMenuListenerField())
                val setter = videoQualitySetMethod()
                assertTrue(Modifier.isAbstract(setter.modifiers))
                val targets = videoQualitySetImplementations()
                assertEquals(2, targets.size)
                for (target in targets) {
                    assertFalse(Modifier.isAbstract(target.modifiers))
                    assertEquals(setter.name, target.name)
                    assertEquals(listOf("I"), target.paramTypes.map { it.descriptor })
                    assertTrue(target.declaredClass!!.interfaces.any { it.descriptor == setter.declaredClass!!.descriptor })
                }
            }
        }
    }

    @Test
    fun `music 94651 playlist track tap fingerprints resolve`() {
        val apk = musicApk()
        assumeTrue(apk.isFile, "Supply Music 9.46.51 base APK with MUSIC_TEST_APK")
        System.loadLibrary("dexkit")
        DexKitBridge.create(apk.absolutePath).use { bridge ->
            with(bridge) {
                assertNotNull(CommandResolverFingerprint())
                assertNotNull(WatchEndpointCommandBuilderFingerprint())
                assertNotNull(watchEndpointDefaultInstanceField())
                assertEquals("Ljava/lang/String;", watchEndpointPlaylistIdField().type.descriptor)
                assertEquals("I", watchEndpointPresenceBitsField().type.descriptor)
                assertEquals("I", watchEndpointPlaylistIndexField().type.descriptor)
                assertNotNull(watchEndpointExtensionField())
                assertNotNull(CommandBuilderGetExtensionFingerprint())
            }
        }
    }

    @Test
    fun `music 94651 album shuffle fingerprints resolve`() {
        val apk = musicApk()
        assumeTrue(apk.isFile, "Supply Music 9.46.51 base APK with MUSIC_TEST_APK")
        System.loadLibrary("dexkit")
        DexKitBridge.create(apk.absolutePath).use { bridge ->
            with(bridge) {
                assertNotNull(ShuffleOnClickFingerprint())
                assertNotNull(shuffleStateGetter())
                assertNotNull(DisplayedQueueMoveFingerprint())
                assertNotNull(QueueRemovalMutationFingerprint())
                assertNotNull(albumShuffleMoveNotifierMethod())
                assertNotNull(albumShuffleMutationProviderField())
                assertNotNull(albumShuffleMutationProviderMethod())
            }
        }
    }
}

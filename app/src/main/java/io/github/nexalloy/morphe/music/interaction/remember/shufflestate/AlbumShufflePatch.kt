/*
 * Adapted from Morphe, https://github.com/MorpheApp/morphe-patches/pull/6166
 * See the included NOTICE file for GPLv3 Section 7 terms.
 */
package io.github.nexalloy.morphe.music.interaction.remember.shufflestate

import io.github.nexalloy.hookMethod
import io.github.nexalloy.morphe.music.misc.audiovideoswitch.queueExecutorField
import io.github.nexalloy.morphe.music.misc.audiovideoswitch.queueItemVideoIdMethod
import io.github.nexalloy.morphe.music.misc.audiovideoswitch.queueLaneMethod
import io.github.nexalloy.morphe.music.misc.audiovideoswitch.queueLaneMoveMethod
import io.github.nexalloy.morphe.music.misc.audiovideoswitch.queueLocalModeField
import io.github.nexalloy.morphe.music.misc.audiovideoswitch.queueManagerConstructor
import io.github.nexalloy.morphe.music.misc.audiovideoswitch.queueStorageField
import io.github.nexalloy.morphe.music.misc.audiovideoswitch.queueStorageItemsMethod
import io.github.nexalloy.morphe.music.misc.audiovideoswitch.queueStorageModeMethod
import io.github.nexalloy.morphe.music.misc.settings.PreferenceScreen
import io.github.nexalloy.morphe.music.video.information.musicVideoInformationPatch
import io.github.nexalloy.morphe.music.video.information.musicVideoTimeHook
import io.github.nexalloy.morphe.music.video.playerresponse.Hook
import io.github.nexalloy.morphe.music.video.playerresponse.PlayerResponseMethodHook
import io.github.nexalloy.morphe.music.video.playerresponse.addPlayerResponseMethodHook
import io.github.nexalloy.morphe.shared.misc.settings.preference.SwitchPreference
import io.github.nexalloy.patch
import io.github.nexalloy.scopedHook
import java.lang.ref.WeakReference
import java.util.concurrent.Executor

/**
 * Runtime port of YouTube Music "Shuffle only unplayed album tracks".
 */
val albumShufflePatch = patch(
    name = "Shuffle only unplayed album tracks",
    description = "Adds an option to shuffle only the album tracks that have not played yet " +
        "when shuffle is turned on during an album.",
) {
    dependsOn(
        musicVideoInformationPatch,
        PlayerResponseMethodHook,
        rememberShuffleStatePatch,
    )

    // Ensure the setting is registered before settings UI opens.
    AlbumShuffleRuntime.SHUFFLE_UNPLAYED_ALBUMS

    PreferenceScreen.PLAYER.addPreferences(
        SwitchPreference("morphe_music_shuffle_unplayed_albums", summary = true),
    )

    val executorField = ::queueExecutorField.field.apply { isAccessible = true }
    val storageField = ::queueStorageField.field.apply { isAccessible = true }
    val storageItemsMethod = ::queueStorageItemsMethod.method
    val storageModeMethod = ::queueStorageModeMethod.method
    val localMode = ::queueLocalModeField.field.apply { isAccessible = true }.get(null)
    val laneMethod = ::queueLaneMethod.method
    val laneMoveMethod = ::queueLaneMoveMethod.method
    val videoIdMethod = ::queueItemVideoIdMethod.method
    val mutationProviderField = ::albumShuffleMutationProviderField.field.apply { isAccessible = true }
    val mutationProviderMethod = ::albumShuffleMutationProviderMethod.method
    val moveNotifierMethod = ::albumShuffleMoveNotifierMethod.method
    val stateGetter = ::shuffleStateGetter.method

    ::queueManagerConstructor.hookMethod {
        after { param ->
            val manager = param.thisObject ?: return@after
            val managerRef = WeakReference(manager)
            AlbumShuffleRuntime.setQueue(object : AlbumShuffleRuntime.QueueAccess {
                override fun executor(): Executor? =
                    managerRef.get()?.let { executorField.get(it) as? Executor }

                override fun videoId(item: Any): String? =
                    videoIdMethod.invoke(item) as? String

                @Suppress("UNCHECKED_CAST")
                override fun items(): List<Any>? {
                    val m = managerRef.get() ?: return null
                    val storage = storageField.get(m) ?: return null
                    return storageItemsMethod.invoke(storage, 0) as? List<Any>
                }

                override fun isLocal(): Boolean {
                    val m = managerRef.get() ?: return false
                    val storage = storageField.get(m) ?: return false
                    return storageModeMethod.invoke(storage) === localMode
                }

                override fun move(fromIndex: Int, toIndex: Int) {
                    val m = managerRef.get() ?: return
                    val storage = storageField.get(m) ?: return
                    val lane = laneMethod.invoke(storage, 0) ?: return
                    laneMoveMethod.invoke(lane, fromIndex, toIndex)
                }

                override fun notifyMove(movedItem: Any, newPredecessor: Any?) {
                    val m = managerRef.get() ?: return
                    val provider = mutationProviderField.get(m) ?: return
                    val notifier = mutationProviderMethod.invoke(provider) ?: return
                    moveNotifierMethod.invoke(notifier, movedItem, newPredecessor)
                }
            })
        }
    }

    addPlayerResponseMethodHook(
        Hook.VideoIdAndPlaylistId(AlbumShuffleRuntime::onPlaylistLoaded),
    )

    musicVideoTimeHook(AlbumShuffleRuntime::onPlaybackTime)

    ShuffleOnClickFingerprint.hookMethod {
        before {
            AlbumShuffleRuntime.onShuffleClick()
        }
    }

    ShuffleOnClickFingerprint.hookMethod(
        scopedHook(stateGetter) {
            after { param ->
                val state = param.result as? Enum<*> ?: return@after
                AlbumShuffleRuntime.onShuffleStateChanged(state)
            }
        },
    )
}

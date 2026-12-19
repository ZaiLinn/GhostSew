/*
 * Adapted from Morphe, https://github.com/MorpheApp/morphe-patches/pull/6166
 * See the included NOTICE file for GPLv3 Section 7 terms.
 */
package io.github.nexalloy.morphe.music.interaction.remember.shufflestate

import app.morphe.extension.music.shared.VideoInformation
import app.morphe.extension.shared.Logger
import app.morphe.extension.shared.settings.BooleanSetting
import java.lang.ref.WeakReference
import java.util.Collections
import java.util.concurrent.Executor
import kotlin.random.Random

/**
 * Runtime state and queue reordering logic for "Shuffle only unplayed album tracks".
 *
 * Tracks which tracks in the current album playlist have already been played, and when
 * shuffle is enabled on a local album queue, shuffles only the unplayed tracks in place
 * while leaving played tracks and the currently playing track untouched.
 */
internal object AlbumShuffleRuntime {

    val SHUFFLE_UNPLAYED_ALBUMS: BooleanSetting by lazy {
        BooleanSetting("morphe_music_shuffle_unplayed_albums", false)
    }

    interface QueueAccess {
        fun executor(): Executor?
        fun videoId(item: Any): String?
        fun items(): List<Any>?
        fun isLocal(): Boolean
        fun move(fromIndex: Int, toIndex: Int)
        fun notifyMove(movedItem: Any, newPredecessor: Any?)
    }

    private val lock = Any()
    private var queueRef: WeakReference<QueueAccess?> = WeakReference(null)
    private var currentAlbumPlaylistId: String? = null
    private val playedVideoIds = mutableSetOf<String>()
    private var pendingShuffleSnapshot: List<Any>? = null

    fun setQueue(queue: QueueAccess) {
        queueRef = WeakReference(queue)
    }

    fun onPlaylistLoaded(videoId: String, playlistId: String?, playlistIndex: Int) {
        synchronized(lock) {
            if (isAlbumPlaylist(playlistId)) {
                if (playlistId != currentAlbumPlaylistId) {
                    currentAlbumPlaylistId = playlistId
                    playedVideoIds.clear()
                }
            } else if (!playlistId.isNullOrEmpty()) {
                currentAlbumPlaylistId = null
                playedVideoIds.clear()
            }
        }
    }

    fun onPlaybackTime(timeMs: Long) {
        if (timeMs < 0) return
        val videoId = VideoInformation.getVideoId()
        if (videoId.isNullOrEmpty()) return
        synchronized(lock) {
            if (currentAlbumPlaylistId != null) {
                playedVideoIds.add(videoId)
            }
        }
    }

    fun onShuffleClick() {
        if (!SHUFFLE_UNPLAYED_ALBUMS.get()) {
            pendingShuffleSnapshot = null
            return
        }
        val queue = queueRef.get() ?: return
        synchronized(lock) {
            if (currentAlbumPlaylistId == null || !queue.isLocal()) {
                pendingShuffleSnapshot = null
                return
            }
            pendingShuffleSnapshot = queue.items()?.toList()
        }
    }

    fun onShuffleStateChanged(state: Enum<*>) {
        if (!SHUFFLE_UNPLAYED_ALBUMS.get()) {
            pendingShuffleSnapshot = null
            return
        }
        val queue = queueRef.get() ?: return
        val isShuffleOn = state.name == "SHUFFLE_ALL"
        val snapshot: List<Any>?
        val played: Set<String>
        val currentVideoId = VideoInformation.getVideoId()
        synchronized(lock) {
            snapshot = pendingShuffleSnapshot
            pendingShuffleSnapshot = null
            if (!isShuffleOn || currentAlbumPlaylistId == null) return
            played = playedVideoIds.toSet()
        }

        if (!queue.isLocal()) return
        val executor = queue.executor() ?: return
        executor.execute {
            runCatching {
                shuffleUnplayedTracks(queue, snapshot, played, currentVideoId)
            }.onFailure { err ->
                Logger.printException({ "Album shuffle failed" }, err)
            }
        }
    }

    internal fun isAlbumPlaylist(playlistId: String?): Boolean {
        if (playlistId.isNullOrEmpty()) return false
        return playlistId.startsWith("OLAK5uy_") || playlistId.startsWith("MPREb_")
    }

    internal fun shuffleUnplayedTracks(
        queue: QueueAccess,
        preShuffleItems: List<Any>?,
        playedIds: Set<String>,
        currentVideoId: String?,
        random: Random = Random.Default,
    ) {
        val currentItems = queue.items()?.toMutableList() ?: return
        if (currentItems.size < 2) return

        // Restore played prefix order if the host already shuffled the queue, then shuffle
        // only the unplayed tracks among the unplayed slots.
        val desiredOrder = computeDesiredOrder(
            currentItems = currentItems,
            preShuffleItems = preShuffleItems,
            playedIds = playedIds,
            currentVideoId = currentVideoId,
            videoIdOf = { queue.videoId(it) },
            random = random,
        ) ?: return

        for (targetIndex in desiredOrder.indices) {
            val desiredItem = desiredOrder[targetIndex]
            val currentIndex = currentItems.indexOfFirst { it === desiredItem }
            if (currentIndex < 0 || currentIndex == targetIndex) continue
            queue.move(currentIndex, targetIndex)
            val moved = currentItems.removeAt(currentIndex)
            currentItems.add(targetIndex, moved)
            val predecessor = if (targetIndex > 0) currentItems[targetIndex - 1] else null
            queue.notifyMove(moved, predecessor)
        }
    }

    internal fun <T> computeDesiredOrder(
        currentItems: List<T>,
        preShuffleItems: List<T>?,
        playedIds: Set<String>,
        currentVideoId: String?,
        videoIdOf: (T) -> String?,
        random: Random = Random.Default,
    ): List<T>? {
        val baseOrder = if (preShuffleItems != null && preShuffleItems.size == currentItems.size) {
            val currentSet = Collections.newSetFromMap(java.util.IdentityHashMap<T, Boolean>())
            currentSet.addAll(currentItems)
            if (preShuffleItems.all { it in currentSet }) preShuffleItems else currentItems
        } else {
            currentItems
        }

        val unplayedIndices = mutableListOf<Int>()
        val unplayedItems = mutableListOf<T>()
        for (i in baseOrder.indices) {
            val item = baseOrder[i]
            val id = videoIdOf(item)
            val isPlayed = id != null && (id in playedIds || id == currentVideoId)
            if (!isPlayed) {
                unplayedIndices.add(i)
                unplayedItems.add(item)
            }
        }
        if (unplayedItems.size < 2) return null

        unplayedItems.shuffle(random)
        val result = baseOrder.toMutableList()
        for (i in unplayedIndices.indices) {
            result[unplayedIndices[i]] = unplayedItems[i]
        }
        return result
    }
}

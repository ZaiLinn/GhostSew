// Adapted from SysAdminDoc/HushGram (GPL-3.0):
// patches/src/main/kotlin/app/morphe/patches/instagram/reels/watchhistory/DontSendReelWatchHistoryPatch.kt
// and extensions/instagram/src/main/java/app/hushgram/extension/instagram/reels/ReelWatchHistory.java
package io.github.nexalloy.revanced.instagram

import app.morphe.extension.shared.Logger
import io.github.nexalloy.FindMethodListFunc
import io.github.nexalloy.hookMethod
import io.github.nexalloy.morphe.findMethodListDirect
import io.github.nexalloy.morphe.returns
import io.github.nexalloy.morphe.strings
import io.github.nexalloy.morphe.parameters
import io.github.nexalloy.patch
import org.luckypray.dexkit.DexAccessFlags
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Don't send reel watch history (Instagram 457.0.0.55.73).
 *
 * Instagram keeps the reels you watch in a pending batch and posts it to
 * `clips/write_seen_state/`: each reel's id as you reach it, and how far into it you got.
 * HushGram asks its extension first thing in both of the batch's record methods, so with the
 * switch on nothing goes into the batch, and a flush finds it empty — and so does the copy it
 * keeps on disk to send again later.
 *
 * Runtime port with the same discovery as HushGram: the one method holding both the
 * `clips/write_seen_state/` path and its encode-failure log line builds the watched-reels
 * request, and its class holds the pending batch. The two records are found by their exact
 * shapes after the batch itself: the watched reel record, an instance
 * `(String, String)V` taking a reel's media id and the id of the blend it came in, and the
 * watch progress record, a static `(batch, String, long, long)V` taking the batch first,
 * the media id, the time into it and when (verified on 457 as the batch class beside its
 * request). Each is hooked to return before anything goes into the batch.
 *
 * Anchors are string literals and exact signatures; no obfuscated names are hard-coded. On
 * other builds the finder fails closed and the patch skips with a log line.
 */
val InstagramDontSendReelWatchHistory = patch(
    name = "Don't send reel watch history",
    description = "Stops Instagram from learning which reels you watched and how far you got. " +
        "Reels you've already watched may come back. Starts off, like the original.",
    use = false,
) {
    runCatching {
        val records = ::watchHistoryRecordMethods.dexMethodList.map { it.toMethod() }
        for (method in records) {
            method.hookMethod {
                before { param ->
                    // Return before the reel goes into the batch.
                    param.result = null
                    if (heldFirst.compareAndSet(false, true)) {
                        Logger.printInfo {
                            "Don't send reel watch history: left a watched reel out of the batch"
                        }
                    }
                }
            }
        }
        Logger.printInfo {
            "Don't send reel watch history installed (${records.size} record methods: " +
                records.joinToString { it.declaringClass.name + "->" + it.name }
        }
    }.onFailure { t ->
        igWarn("Don't send reel watch history: incompatible Instagram build, skipping", t)
    }
}

private const val WATCHED_REELS_PATH = "clips/write_seen_state/"
private const val WATCHED_REELS_ERROR = "PendingClipsSeenState#progressImpressionsEncodeFailure"

private const val STRING = "Ljava/lang/String;"
private const val LONG = "J"

private val heldFirst = AtomicBoolean(false)

/**
 * The pending batch's two record methods, by their parameters after the batch itself: a reel
 * reached (its media id and the id of the blend it came in) and how far into a reel you got
 * (its media id, the time into it and when). The watch progress record is static and takes the
 * batch first, so its media id rides one argument later.
 */
internal val watchHistoryRecordMethods: FindMethodListFunc = findMethodListDirect {
    val request = findMethod { matcher { strings(WATCHED_REELS_PATH, WATCHED_REELS_ERROR) } }
        .singleOrNull()
        ?: error("found no watched-reels request holding both anchors")
    val batch = request.declaredClass ?: error("watched-reels request has no class")

    val watchedReel = findMethod {
        searchInClass(listOf(batch))
        matcher {
            parameters(STRING, STRING)
            returns("V")
        }
    }.filter { (it.accessFlags and DexAccessFlags.STATIC) == 0 }
        .singleOrNull()
        ?: error("expected one watched reel record (String, String)V beside the watched reels request in " + batch.descriptor)

    val watchProgress = findMethod {
        searchInClass(listOf(batch))
        matcher {
            parameters(batch.descriptor, STRING, LONG, LONG)
            returns("V")
        }
    }.filter { (it.accessFlags and DexAccessFlags.STATIC) != 0 }
        .singleOrNull()
        ?: error("expected one watch progress record (batch, String, long, long)V beside the watched reels request in " + batch.descriptor)

    listOf(watchedReel, watchProgress)
}

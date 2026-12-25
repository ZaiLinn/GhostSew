// Adapted from SysAdminDoc/HushGram (GPL-3.0): patches/instagram/media/hdr/KeepHdrOnVideoUploadsPatch.kt
// and extensions/instagram/.../media/HdrVideos.java.
// Runtime-hook port for NexAlloy: the bytecode patch rewrote the encoder search's SDR
// mark register; here the search call remembers whether HLG was asked for on its thread,
// and the encoder-candidate constructor's HLG mark is flipped before the field is stored.
package io.github.nexalloy.revanced.instagram

import android.os.Build
import app.morphe.extension.shared.Logger
import io.github.nexalloy.hookMethod
import io.github.nexalloy.patch


/**
 * Marks every encoder candidate Instagram's upload encoder search would mark SDR as
 * keeping HLG, so an HDR video you post is encoded in HDR on Android 13 and newer, on
 * phones where Instagram would make it SDR (Instagram 457 and 459).
 *
 * Before Instagram uploads a video it re-encodes it, and for an HDR source (HLG, or PQ on
 * Android 10+) it asks for a 10-bit HEVC encoder that keeps HLG. Instagram's search marks a
 * candidate as keeping HLG only when the encoder lists P010 among its input color formats;
 * many phones' hardware encoders take 10-bit HEVC from a surface, which is how Instagram
 * feeds them, yet don't list P010, so the video goes up with BT.709 colors. This patch
 * flips that mark to HLG for every candidate of a search that asked for HLG on Android 13+;
 * everything else the search checks (codec type, Main10 profile and level) still decides.
 */
val InstagramKeepHdrOnVideoUploads = patch(
    name = "Keep HDR on video uploads",
    description = "Encodes an HDR video you post in HDR on Android 13 and newer, on phones where Instagram " +
        "would make it SDR. Experimental. (Instagram 457 and 459)",
    supportedVersions = instagramVersions,
) {
    if (Build.VERSION.SDK_INT < 33) {
        Logger.printInfo { "Keep HDR on video uploads: Android ${Build.VERSION.SDK_INT} is below API 33, skipping hooks" }
        return@patch
    }
    val candidateInit = runCatching {
        IgxMediaBindings.resolveVideoHdrCandidate(classLoader)
    }.getOrElse {
        Logger.printException({ "Keep HDR on video uploads: no ${IgMediaClassTable.videoHdrCandidate(installedVersionName == INSTAGRAM_459)} 6-arg constructor, installing nothing" }, it)
        return@patch
    }

    val searchMethods = IgxMediaBindings.resolveVideoHdrSearches(classLoader)
    var searchesHooked = 0
    for (search in searchMethods) {
        val searchClassName = search.declaringClass.name
        runCatching {

            // Whether HLG is asked for is the search's 5th parameter (index 4). Keep a
            // per-thread stack so a nested/re-entrant search restores its caller's flag.
            search.hookMethod {
                before { param -> pushVideoHdrWanted(VIDEO_HDR_WANTED, param.args[4] as? Boolean ?: false) }
                after { _ -> popVideoHdrWanted(VIDEO_HDR_WANTED) }
            }
            searchesHooked++
        }.onFailure {
            Logger.printInfo {
                "Keep HDR on video uploads: no $searchClassName.A00 search on this build (${it.javaClass.simpleName})"
            }
        }
    }
    if (searchesHooked == 0) {
        Logger.printException {
            "Keep HDR on video uploads: no expected encoder search on Instagram $installedVersionName, installing nothing"
        }
        return@patch
    }

    // The candidate's last constructor parameter is the HLG mark: flip it to true for a
    // search that asked for HLG on Android 13+, where Instagram would have written false
    // (SDR). Instagram's own HLG path does the rest.
    candidateInit.hookMethod {
        before { param ->
            try {
                if (Build.VERSION.SDK_INT >= 33 &&
                    VIDEO_HDR_WANTED.get()?.lastOrNull() == true &&
                    param.args[5] == false
                ) {
                    param.args[5] = true
                }
            } catch (t: Throwable) {
                Logger.printException({ "Keep HDR on video uploads: candidate mark failed" }, t)
            }
        }
    }

    Logger.printInfo { "Keep HDR on video uploads installed ($searchesHooked searches, Instagram $installedVersionName)" }
}

/** Stack of active encoder searches on this thread; top is whether it asked for HLG. */
private val VIDEO_HDR_WANTED = ThreadLocal<ArrayList<Boolean>>()

internal fun pushVideoHdrWanted(target: ThreadLocal<ArrayList<Boolean>>, wanted: Boolean) {
    val stack = target.get()
    if (stack != null) stack.add(wanted) else target.set(arrayListOf(wanted))
}

internal fun popVideoHdrWanted(target: ThreadLocal<ArrayList<Boolean>>) {
    val stack = target.get() ?: return
    if (stack.isNotEmpty()) stack.removeAt(stack.size - 1)
    if (stack.isEmpty()) target.remove()
}

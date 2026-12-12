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
import java.util.HashSet

/** Instagram release the encoder-search bindings were verified against. */
internal const val VIDEO_HDR_SUPPORTED_INSTAGRAM_VERSION = "457.0.0.55.73"

/** The encoder search on the arm64 build; the x86_64 build has the same shape in [VIDEO_HDR_SEARCH_X86]. */
private const val VIDEO_HDR_SEARCH_ARM64 = "X.0KCB"
private const val VIDEO_HDR_SEARCH_X86 = "X.0KEq"

/** An encoder candidate the search returns: (codec type, name, profile, level, flag, HLG mark). */
private const val VIDEO_HDR_CANDIDATE = "X.0KEo"

/**
 * Marks every encoder candidate Instagram's upload encoder search would mark SDR as
 * keeping HLG, so an HDR video you post is encoded in HDR on Android 13 and newer, on
 * phones where Instagram would make it SDR (Instagram 457.0.0.55.73 only).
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
        "would make it SDR. Experimental. (Instagram $VIDEO_HDR_SUPPORTED_INSTAGRAM_VERSION only)",
) {
    val versionName = installedVersionName
    if (versionName != VIDEO_HDR_SUPPORTED_INSTAGRAM_VERSION) {
        Logger.printInfo {
            "Keep HDR on video uploads: unsupported Instagram version $versionName, skipping"
        }
        return@patch
    }

    val candidateInit = runCatching {
        val candidateClass = Class.forName(VIDEO_HDR_CANDIDATE, false, classLoader)
        candidateClass.declaredConstructors.single { it.parameterCount == 6 }.apply {
            isAccessible = true
        }
    }.getOrElse {
        Logger.printException({ "Keep HDR on video uploads: no $VIDEO_HDR_CANDIDATE 6-arg constructor, installing nothing" }, it)
        return@patch
    }

    var searchesHooked = 0
    for (searchClassName in listOf(VIDEO_HDR_SEARCH_ARM64, VIDEO_HDR_SEARCH_X86)) {
        runCatching {
            val searchClass = Class.forName(searchClassName, false, classLoader)
            val search = searchClass.declaredMethods.single {
                it.name == "A00" && it.parameterCount == 6 && it.returnType == HashSet::class.java
            }.apply { isAccessible = true }

            // Whether HLG is asked for is the search's 5th parameter (index 4).
            search.hookMethod {
                before { param -> VIDEO_HDR_WANTED.set(param.args[4] as? Boolean ?: false) }
                after { _ -> VIDEO_HDR_WANTED.remove() }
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
            "Keep HDR on video uploads: neither $VIDEO_HDR_SEARCH_ARM64 nor $VIDEO_HDR_SEARCH_X86 " +
                "has the expected encoder search, installing nothing"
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
                    VIDEO_HDR_WANTED.get() == true &&
                    param.args[5] == false
                ) {
                    param.args[5] = true
                }
            } catch (t: Throwable) {
                Logger.printException({ "Keep HDR on video uploads: candidate mark failed" }, t)
            }
        }
    }

    Logger.printInfo { "Keep HDR on video uploads installed ($searchesHooked searches, Instagram $VIDEO_HDR_SUPPORTED_INSTAGRAM_VERSION)" }
}

/** Whether the current search on this thread asked for an encoder that keeps HLG. */
private val VIDEO_HDR_WANTED = ThreadLocal<Boolean?>()

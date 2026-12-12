// Adapted from Piracola/Pixiv-Patched (GPL-3.0):
// patches/src/main/kotlin/app/morphe/patches/pixiv/downloader/PixivDownloaderPatch.kt
// (build-time patch rewritten as a runtime hook for NexAlloy).
package io.github.nexalloy.revanced.pixiv

import android.view.View
import app.morphe.extension.shared.Logger
import io.github.nexalloy.hookMethod
import io.github.nexalloy.morphe.findMethodDirect
import io.github.nexalloy.morphe.strings
import io.github.nexalloy.patch

/**
 * Pixiv release the hooked binding and the obfuscated entity field letters the helper reflects on
 * were verified against.
 */
private const val PIXIV_SUPPORTED_VERSION = "6.205.0"

/**
 * Adds a download button to the illustration and manga detail screen that writes the original
 * artwork to Pictures/Pixiv, named after the work id, title and author. Multi page works open a
 * page picker with thumbnails and checkmarks. Android 9 and older save into the app's private
 * folder instead (no storage permission is requested on the detail screen).
 *
 * Runtime translation of the build-time patch, which injected a helper call into
 * DetailBottomBarView.setWork right after its first instruction: the same binding is hooked after
 * the method. The view class and method survive obfuscation on 6.205.0 (kept for XML inflation),
 * but the helper reflects on obfuscated entity field letters (see PixivDownloaderHelper), so the
 * patch is version-guarded and fails closed: a missing binding is logged and skipped, never thrown.
 */
val PixivDownloader = patch(
    name = "Download original artwork",
    description = "Adds a download button to the illustration and manga detail screen that saves " +
        "the original artwork to Pictures/Pixiv, named after the work id, title and author. " +
        "Multi page works get a page picker. Android 9 and older save into the app's private " +
        "folder. (Pixiv $PIXIV_SUPPORTED_VERSION only)",
) {
    val versionName = installedVersionName
    if (versionName != PIXIV_SUPPORTED_VERSION) {
        Logger.printInfo {
            "NexAlloy Pixiv downloader: unsupported Pixiv version $versionName, skipping"
        }
        return@patch
    }

    val setWork = ::pixivDetailBottomBarSetWork.memberOrNull
    if (setWork == null) {
        Logger.printException {
            "NexAlloy Pixiv downloader: DetailBottomBarView.setWork not found, the save button is not added"
        }
        return@patch
    }

    setWork.hookMethod {
        after { param ->
            PixivDownloaderHelper.onDetailBottomBarBound(param.thisObject as? View, param.args[0])
        }
    }

    Logger.printInfo { "NexAlloy Pixiv downloader installed (Pixiv $PIXIV_SUPPORTED_VERSION)" }
}

/**
 * The detail bottom bar's setWork (DetailBottomBarView.setWork(work) on 6.205.0, unobfuscated —
 * the view is inflated from feature_component_detail_bottom_bar_view). Its collaborator-request
 * log string is unique in the app (verified on 6.205.0), so the method is found by the string
 * rather than by a class-name binding, and novels bound to the same view are filtered out by the
 * helper through the entity's shape.
 */
private val pixivDetailBottomBarSetWork = findMethodDirect {
    findMethod {
        matcher {
            strings("fanUserIconRes が、null 以外の場合は")
            returnType("void")
        }
    }.single()
}

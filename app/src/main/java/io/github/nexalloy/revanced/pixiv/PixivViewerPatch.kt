// Adapted from Piracola/Pixiv-Patched (GPL-3.0):
// patches/src/main/kotlin/app/morphe/patches/pixiv/viewer/PixivEnhancedViewerPatch.kt
// and patches/src/main/kotlin/app/morphe/patches/pixiv/shared/EnhancedViewerFingerprints.kt
// (build-time patch rewritten as runtime hooks for NexAlloy).
package io.github.nexalloy.revanced.pixiv

import app.morphe.extension.shared.Logger
import io.github.nexalloy.hookMethod
import io.github.nexalloy.morphe.findMethodDirect
import io.github.nexalloy.morphe.strings
import io.github.nexalloy.patch

/**
 * Pixiv release the obfuscated bindings (the pager adapter tb4, the Glide target sb4, the zoom
 * attacher yb7 and the illust entity ce7 with its single-letter fields) were verified against.
 */
private const val PIXIV_SUPPORTED_VERSION = "6.205.0"

/**
 * Shows the standard-resolution artwork as an instant placeholder while the full-resolution image
 * loads in the fullscreen viewer, so pinch-to-zoom and panning work right away and keep their
 * position when the full image replaces the placeholder. A discreet "HD" badge on the page shows
 * while the original is still on its way.
 *
 * Runtime translation of the build-time patch's three injections, all shapes verified on
 * Pixiv 6.205.0:
 *  - the detail image click (the static method that opens FullScreenImageActivity with
 *    KEY_ILLUST/KEY_POSITION, found by its unique log string): a before-hook captures the bitmap
 *    the user is looking at, tagged with the clicked page;
 *  - the fullscreen pager's instantiateItem (the one androidx PagerAdapter subclass whose page is
 *    a PixivImageView added to the pager): an after-hook installs the placeholder into the page
 *    layout the method returns; the zoom attacher the build-time patch read from a local is
 *    captured instead from the Glide target built inside the method (constructor after-hook);
 *  - the full resolution loader target's ready callback (found by its unique zoom-range log
 *    string): a before-hook marks the page as loaded — so a late placeholder can never overwrite
 *    the original — snapshots the user's zoom and puts it back after the original installed the
 *    drawable.
 *
 * Every step fails closed: a missing binding is logged and skipped, never thrown.
 */
val PixivEnhancedViewer = patch(
    name = "Enhanced viewer with instant zoom",
    description = "Shows the standard-resolution artwork as an instant placeholder while the " +
        "full-resolution image loads in the fullscreen viewer, so pinch-to-zoom and panning work " +
        "right away and keep their position when the original replaces the placeholder. " +
        "(Pixiv $PIXIV_SUPPORTED_VERSION only)",
) {
    val versionName = installedVersionName
    if (versionName != PIXIV_SUPPORTED_VERSION) {
        Logger.printInfo {
            "NexAlloy Pixiv enhanced viewer: unsupported Pixiv version $versionName, skipping"
        }
        return@patch
    }

    // 1. The detail click: capture the visible bitmap before the fullscreen activity opens.
    val click = ::pixivDetailImageClick.memberOrNull
    if (click == null) {
        Logger.printException { "NexAlloy Pixiv enhanced viewer: detail image click not found, no snapshot is taken" }
    } else {
        click.hookMethod {
            before { param ->
                // static (illust, holder, pageIndex, view)
                PixivViewerHelper.onDetailImageClicked(param.args[0], param.args[1], param.args[2] as? Int ?: 0)
            }
        }
    }

    // 2a. The Glide target's constructor hands the page layout and the zoom attacher to the target;
    // capture them so the placeholder path can drive the attacher.
    val fullResTarget = ::pixivFullResTarget.memberOrNull
    val targetConstructors = if (fullResTarget == null) {
        emptyList()
    } else {
        runCatching { fullResTarget.declaringClass.declaredConstructors.toList() }.getOrElse {
            Logger.printException({ "NexAlloy Pixiv enhanced viewer: full-res target class not loadable" }, it)
            emptyList()
        }
    }
    if (fullResTarget == null || targetConstructors.isEmpty()) {
        Logger.printException {
            "NexAlloy Pixiv enhanced viewer: full resolution target not found, placeholders cannot drive the zoom"
        }
    } else {
        for (constructor in targetConstructors) {
            constructor.hookMethod {
                after { param -> PixivViewerHelper.onFullResTargetCreated(param.thisObject) }
            }
        }

        // 2b. The full-res callback itself, before the drawable is installed (build-time: index 1).
        fullResTarget.hookMethod {
            before { param -> PixivViewerHelper.onFullResLoaded(param.thisObject) }
        }
    }

    // 3. The fullscreen pager's instantiateItem: the returned page gets the placeholder.
    val instantiateItem = ::pixivFullScreenPagerItem.memberOrNull
    if (instantiateItem == null) {
        Logger.printException {
            "NexAlloy Pixiv enhanced viewer: fullscreen pager adapter not found, no placeholder is shown"
        }
    } else {
        instantiateItem.hookMethod {
            after { param -> PixivViewerHelper.onFullScreenItemCreated(param.result) }
        }
    }

    Logger.printInfo { "NexAlloy Pixiv enhanced viewer installed (Pixiv $PIXIV_SUPPORTED_VERSION)" }
}

/**
 * The detail image click: the static void method that opens the fullscreen viewer with the
 * KEY_ILLUST/KEY_POSITION intent extras (DetailImageViewHolder.bind$lambda$0(illust, holder,
 * pageIndex, view) on 6.205.0). Its invalid-work log string is unique in the app
 * (verified on 6.205.0).
 */
private val pixivDetailImageClick = findMethodDirect {
    findMethod {
        matcher {
            strings("metaPage が一切含まれていない作品を検出")
            returnType("void")
        }
    }.single()
}

/**
 * The fullscreen artwork viewer's pager entry: instantiateItem(ViewGroup, int)Object of the one
 * androidx PagerAdapter subclass that adds a PixivImageView page to the pager (tb4 on 6.205.0;
 * the class is renamed each release, so it is recognised by what it builds). The fragment-hosting
 * PagerAdapter (vc6 on 6.205.0) has the same callback shape but never calls addView.
 */
private val pixivFullScreenPagerItem = findMethodDirect {
    findMethod {
        matcher {
            declaredClass { superClass("androidx.viewpager.widget.PagerAdapter") }
            name("instantiateItem")
            paramTypes("android.view.ViewGroup", "int")
            returnType("java.lang.Object")
            addInvoke {
                declaredClass("android.view.ViewGroup")
                name("addView")
            }
        }
    }.single()
}

/**
 * The Glide target that receives one page's full resolution drawable (sb4's ready callback on
 * 6.205.0): the one void method that also validates the attacher's zoom range, whose log strings
 * are unique in the app (verified on 6.205.0). The method installs the drawable and hides the
 * page's loading ProgressBar, which is exactly the moment the placeholder has to step aside.
 */
private val pixivFullResTarget = findMethodDirect {
    findMethod {
        matcher {
            strings("Minimum zoom has to be less than Medium zoom")
            returnType("void")
        }
    }.single()
}

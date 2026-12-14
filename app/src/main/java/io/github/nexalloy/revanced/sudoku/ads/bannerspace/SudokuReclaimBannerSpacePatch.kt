// Adapted from browzomje/browzomje-patches (GPL-3.0):
// patches/src/main/kotlin/app/browzomje/patches/easysudoku/ads/banner_space/ReclaimBannerSpacePatch.kt
package io.github.nexalloy.revanced.sudoku.ads.bannerspace

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import app.morphe.extension.shared.Logger
import io.github.nexalloy.hookMethod
import io.github.nexalloy.patch
import io.github.nexalloy.revanced.sudoku.ads.removeads.AdUtilShowBannerFingerprint
import io.github.nexalloy.revanced.sudoku.shared.SUDOKU_TARGET_VERSION

private const val ATTACHED_CHILD_INDEX = "nexalloySudokuBannerLayoutChild"

private val bannerViewsByLayout = mapOf(
    "activity_main" to "adBanner",
    "activity_tutorial_game" to "adBanner",
    "layout_main_guide" to "bottomPlaceHolder",
    "activity_cross_hatching_teach" to "bottomPlaceHolder",
)

val SudokuReclaimBannerSpace = patch(
    name = "Reclaim ad banner space",
    description = "Reclaims the horizontal banner strip on the board, in the tutorial, " +
        "in the initial guide and in the cross-hatching lesson. Adapted for Easy Sudoku 5.87.0.",
    supportedVersions = setOf(SUDOKU_TARGET_VERSION),
) {

    val resources = appContext.resources
    val packageName = appContext.packageName
    val viewIdsByLayout = bannerViewsByLayout.map { (layout, view) ->
        val layoutId = resources.getIdentifier(layout, "layout", packageName)
        val viewId = resources.getIdentifier(view, "id", packageName)
        check(layoutId != 0 && viewId != 0) { "Sudoku banner layout binding missing: $layout/$view" }
        layoutId to viewId
    }.toMap()

    // Preserve this toggle's banner suppression even when Remove ads is off.
    AdUtilShowBannerFingerprint.hookMethod {
        before { param -> param.result = null }
    }

    // Some screens use static placeholders and never call the banner loader. In the board
    // and tutorial the host can change the banner's visibility later, so clear its size too.
    val bannerId = resources.getIdentifier("adBanner", "id", packageName)
    LayoutInflater::class.java.getMethod(
        "inflate", Int::class.javaPrimitiveType, ViewGroup::class.java, Boolean::class.javaPrimitiveType,
    ).hookMethod {
        before { param ->
            if ((param.args[0] as Int) in viewIdsByLayout && param.args[2] == true) {
                val parent = param.args[1] as? ViewGroup ?: return@before
                param.setObjectExtra(ATTACHED_CHILD_INDEX, parent.childCount)
            }
        }
        after { param ->
            val viewId = viewIdsByLayout[param.args[0] as Int] ?: return@after
            val inflated = param.result as? View ?: return@after
            // With attachToRoot the returned view is the parent. Look only in the new child.
            val index = param.getObjectExtra(ATTACHED_CHILD_INDEX) as? Int
            val layout = if (index == null) inflated else (inflated as? ViewGroup)?.getChildAt(index)
            val banner = layout?.findViewById<View>(viewId) ?: return@after
            if (viewId == bannerId) {
                (banner.layoutParams as? ViewGroup.MarginLayoutParams)?.let { params ->
                    params.height = 0
                    params.topMargin = 0
                    banner.layoutParams = params
                }
            }
            banner.visibility = View.GONE
        }
    }
    Logger.printInfo { "Sudoku: banner space hooks installed for four layouts" }
}

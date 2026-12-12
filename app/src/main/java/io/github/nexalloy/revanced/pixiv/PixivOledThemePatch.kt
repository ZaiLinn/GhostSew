/*
 * Ported from /tmp/port-review/Pixiv-Patched (Piracola, GPL-3.0):
 *   patches/src/main/kotlin/app/morphe/patches/pixiv/theme/PixivOledThemePatch.kt
 *
 * The original build-time resource patch rewrote 17 dark theme color entries to
 * #ff000000 in res/values/colors.xml. Runtime hooking cannot rewrite resource
 * tables (the libxposed API has no resource hooks), so the same entries are
 * covered at their two resolution points instead:
 *  1. programmatic/Compose lookups: Resources.getColor(int, Theme) and
 *     Resources.getColorStateList(int, Theme), matched by resource id;
 *  2. XML-inflated view backgrounds: View.setBackground / setBackgroundColor /
 *     setBackgroundTintList, matched by the color value the entry resolves to,
 *     and only while the host is in night mode (the source patch replaced the
 *     dark-theme entries, so the light theme must stay untouched).
 *
 * Verified against the Pixiv 6.205.0 APK resources.arsc (16 of the 17 source
 * entries exist; notification_material_background_media_default_color was removed
 * in this build and is dropped here as well):
 *   charcoal_color_background1_dark / charcoal_color_surface1_dark /
 *   charcoal_gray_90 / feature_novelviewer_novel_background_black = 0xff1f1f1f
 *   charcoal_color_surface9_dark / charcoal_gray_80 = 0xff333333
 *   cardview_dark_background / material_grey_800 (background_floating_material_dark)
 *     = 0xff424242, material_grey_850 (background_material_dark) = 0xff303030,
 *     material_grey_900 (primary_material_dark) = 0xff212121,
 *   background_dark = 0xff444444, design_dark_default_color_surface = 0xff121212,
 *   design_snackbar_background_color = 0xff323232.
 */

package io.github.nexalloy.revanced.pixiv

import android.content.res.ColorStateList
import android.content.res.Configuration
import android.content.res.Resources
import android.content.res.Resources.Theme
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.view.View
import app.morphe.extension.shared.Logger
import de.robv.android.xposed.XC_MethodHook.MethodHookParam
import de.robv.android.xposed.XposedBridge
import io.github.nexalloy.hookMethod
import io.github.nexalloy.patch

private const val PIXIV_OLED_TARGET_VERSION = "6.205.0"

private const val OLED_BLACK = 0xFF000000.toInt()

/** The 16 dark theme entries of the source patch that still exist on 6.205.0. */
private val PIXIV_OLED_COLOR_NAMES = listOf(
    "charcoal_color_background1_dark",
    "charcoal_color_surface1_dark",
    "charcoal_color_surface9_dark",
    "charcoal_gray_90",
    "charcoal_gray_80",
    "cardview_dark_background",
    "design_dark_default_color_surface",
    "design_snackbar_background_color",
    "background_dark",
    "background_material_dark",
    "background_floating_material_dark",
    "primary_material_dark",
    "material_grey_900",
    "material_grey_850",
    "material_grey_800",
    "feature_novelviewer_novel_background_black",
)

/**
 * The values the entries above resolve to on 6.205.0 (parsed from the shipped
 * resources.arsc). Used for the XML-inflation path, where the resource id is
 * already resolved away.
 */
private val PIXIV_OLED_DARK_VALUES = setOf(
    0xFF1F1F1F.toInt(),
    0xFF333333.toInt(),
    0xFF424242.toInt(),
    0xFF303030.toInt(),
    0xFF212121.toInt(),
    0xFF444444.toInt(),
    0xFF121212.toInt(),
    0xFF323232.toInt(),
)

private fun oledLogFailure(tag: String, t: Throwable) {
    Logger.printException({ "NexAlloy Pixiv: OLED theme $tag" }, (t as? Exception) ?: Exception(t))
}

private fun isNightMode(resources: Resources): Boolean =
    (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
        Configuration.UI_MODE_NIGHT_YES

val PixivOledTheme = patch(
    name = "OLED dark theme",
    description = "Replaces the dark theme's surface and background colours with pure " +
        "black (#000000), the way the source patch's colors.xml overrides did, by " +
        "intercepting the colour lookups and view background assignments at runtime. " +
        "Only affects night mode. Adapted for Pixiv 6.205.0.",
    use = false,
    prewarmDexKit = false,
) {
    val versionName = runCatching {
        installedVersionName
    }.getOrNull()
    if (versionName != PIXIV_OLED_TARGET_VERSION) {
        Logger.printInfo {
            "NexAlloy Pixiv: OLED theme was verified for 6.205.0 colours only, " +
                "skipping (installed ${versionName ?: "unknown"})"
        }
        return@patch
    }

    // Resolve the resource ids up front; ids are stable within one APK build.
    val colorIds = PIXIV_OLED_COLOR_NAMES.mapNotNull { name ->
        runCatching {
            appContext.resources.getIdentifier(name, "color", appContext.packageName)
        }.getOrDefault(0)
    }.filterTo(HashSet()) { it != 0 }
    if (colorIds.isEmpty()) {
        Logger.printInfo { "NexAlloy Pixiv: no dark theme colour resources found, OLED theme disabled" }
        return@patch
    }
    Logger.printInfo { "NexAlloy Pixiv: OLED theme overriding ${colorIds.size} colour resources" }

    // Programmatic lookups (ContextCompat.getColor, Compose colorResource, ...):
    // return black for the overridden entries, like the rewritten resources would.
    // The package check keeps the module's own resources (added to this process or
    // loaded separately) out of the override even if their ids collide numerically.
    fun overrideHostColor(param: MethodHookParam): Boolean {
        val id = param.args[0] as? Int ?: return false
        if (id !in colorIds) return false
        val resources = param.thisObject as? Resources ?: return false
        return runCatching { resources.getResourcePackageName(id) }.getOrNull() ==
            appContext.packageName
    }

    runCatching {
        Resources::class.java
            .getDeclaredMethod("getColor", Int::class.javaPrimitiveType, Theme::class.java)
            .hookMethod {
                before { param ->
                    if (overrideHostColor(param)) param.result = OLED_BLACK
                }
            }
    }.onFailure { oledLogFailure("Resources.getColor hook failed", it) }

    runCatching {
        Resources::class.java
            .getDeclaredMethod("getColorStateList", Int::class.javaPrimitiveType, Theme::class.java)
            .hookMethod {
                before { param ->
                    if (overrideHostColor(param)) param.result = ColorStateList.valueOf(OLED_BLACK)
                }
            }
    }.onFailure { oledLogFailure("Resources.getColorStateList hook failed", it) }

    // XML-inflated backgrounds resolve the colour natively before View code runs,
    // so match on the resolved value instead. The View constructor routes
    // android:background / backgroundTint through these very setters.
    runCatching {
        View::class.java.getDeclaredMethod("setBackground", Drawable::class.java).hookMethod {
            before { param ->
                val view = param.thisObject as? View ?: return@before
                val drawable = param.args[0] as? ColorDrawable ?: return@before
                if (isNightMode(view.resources) && drawable.color in PIXIV_OLED_DARK_VALUES) {
                    param.args[0] = ColorDrawable(OLED_BLACK)
                }
            }
        }
    }.onFailure { oledLogFailure("View.setBackground hook failed", it) }

    runCatching {
        View::class.java.getDeclaredMethod("setBackgroundColor", Int::class.javaPrimitiveType).hookMethod {
            before { param ->
                val view = param.thisObject as? View ?: return@before
                val color = param.args[0] as? Int
                if (isNightMode(view.resources) && color != null && color in PIXIV_OLED_DARK_VALUES) {
                    param.args[0] = OLED_BLACK
                }
            }
        }
    }.onFailure { oledLogFailure("View.setBackgroundColor hook failed", it) }

    runCatching {
        View::class.java.getDeclaredMethod("setBackgroundTintList", ColorStateList::class.java).hookMethod {
            before { param ->
                val view = param.thisObject as? View ?: return@before
                val tint = param.args[0] as? ColorStateList ?: return@before
                if (isNightMode(view.resources) && tint.defaultColor in PIXIV_OLED_DARK_VALUES) {
                    param.args[0] = ColorStateList.valueOf(OLED_BLACK)
                }
            }
        }
    }.onFailure { oledLogFailure("View.setBackgroundTintList hook failed", it) }

    XposedBridge.log(
        "NexAlloy Pixiv: OLED dark theme enabled (${colorIds.size} colour ids + ${PIXIV_OLED_DARK_VALUES.size} dark values -> black)"
    )
}

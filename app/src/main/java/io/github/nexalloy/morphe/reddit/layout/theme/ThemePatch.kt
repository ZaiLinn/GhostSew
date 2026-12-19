/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5578
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package io.github.nexalloy.morphe.reddit.layout.theme

import android.content.Context
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import app.morphe.extension.reddit.patches.ThemePatch
import app.morphe.extension.shared.Logger
import de.robv.android.xposed.XC_MethodReplacement
import io.github.nexalloy.HookDsl
import io.github.nexalloy.IScopedHookCallback
import io.github.nexalloy.hookMethod
import io.github.nexalloy.morphe.ResourceType
import io.github.nexalloy.morphe.getResourceId
import io.github.nexalloy.morphe.reddit.layout.bottombar.TopTabContentColorFingerprint
import io.github.nexalloy.morphe.reddit.layout.bottombar.bottomNavButtonColorMethods
import io.github.nexalloy.morphe.reddit.layout.bottombar.bottomNavButtonLabelMethods
import io.github.nexalloy.morphe.reddit.layout.bottombar.bottomNavButtonLabelSelectedColorMethods
import io.github.nexalloy.morphe.reddit.layout.bottombar.bottomNavButtonSelectedColorMethods
import io.github.nexalloy.morphe.reddit.layout.bottombar.topTabSelectedColorMethod
import io.github.nexalloy.morphe.reddit.misc.settings.SettingsHook
import io.github.nexalloy.morphe.reddit.redditAtLeast
import io.github.nexalloy.morphe.setExtensionIsPatchIncluded
import io.github.nexalloy.patch
import io.github.nexalloy.scopedHook
import java.lang.reflect.Member
import java.lang.reflect.Modifier

val RedditTheme = patch(
    name = "Theme",
    description = "Adds options to change the background, secondary background and accent colors of the light and " +
        "dark themes, and to use wallpaper Material You colors.",
) {
    dependsOn(SettingsHook)
    setExtensionIsPatchIncluded(ThemePatch::class.java)

    // region Accent (supported on Reddit 2026.40.0+; gracefully skipped if absent on 2026.39.1).

    val accentSupported = redditAtLeast(installedVersionName, 2026, 40) && runCatching {
        val colorPaletteClass = ColorPaletteFingerprint.declaredClass
        val brandGetters = ::brandColorGetters.dexMethodList.map { it.toMethod() }
        val primaryGetter = ::primaryColorGetter.method
        val tabIndicator = TabIndicatorFingerprint.method
        val tabIndicatorColors = ::tabIndicatorColorMethods.dexMethodList.map { it.toMethod() }
        val buttonMethods = ::bottomNavButtonColorMethods.dexMethodList.map { it.toMethod() }
        val buttonSelectedGetters = ::bottomNavButtonSelectedColorMethods.dexMethodList.map { it.toMethod() }
        val labelMethods = ::bottomNavButtonLabelMethods.dexMethodList.map { it.toMethod() }
        val labelSelectedGetters = ::bottomNavButtonLabelSelectedColorMethods.dexMethodList.map { it.toMethod() }
        val topTabMethod = TopTabContentColorFingerprint.method
        val topTabSelectedGetter = ::topTabSelectedColorMethod.method
        val topAppBarNavIcon = TopAppBarNavigationIconFingerprint.method
        val topAppBarNavIconCall = ::topAppBarNavIconComposable.method
        val avatarRing = NavigationAvatarRingFingerprint.method
        val avatarRingColor = ::navigationAvatarRingColorMethod.method

        // Enable accent support before ThemePatch.initialize() builds accentLab.
        ThemePatch::class.java.getDeclaredMethod("isAccentSupported")
            .hookMethod(XC_MethodReplacement.returnConstant(true))
        ThemePatch.initialize()

        // Update static Compose Color(long) constants in the palette class after <clinit>.
        for (field in colorPaletteClass.declaredFields) {
            if (!Modifier.isStatic(field.modifiers) || field.type != java.lang.Long.TYPE) continue
            field.isAccessible = true
            val original = field.getLong(null)
            if (original.toInt() != 0) continue
            val argb = (original ushr 32) and 0xFFFFFFFFL
            val replaced = ThemePatch.color(argb)
            if (replaced != original) {
                field.setLong(null, replaced)
            }
        }

        for (getter in brandGetters) {
            getter.hookMethod {
                after {
                    if (!it.hasThrowable()) {
                        it.result = ThemePatch.brandColor(it.result as Long)
                    }
                }
            }
        }

        primaryGetter.hookMethod {
            after {
                if (!it.hasThrowable()) {
                    it.result = ThemePatch.primaryColor(it.result as Long)
                }
            }
        }

        val primaryColorHook: HookDsl<IScopedHookCallback>.() -> Unit = {
            after {
                if (innerDepth == 0 && !it.hasThrowable()) {
                    it.result = ThemePatch.primaryColor(it.result as Long)
                }
            }
        }

        tabIndicator.hookMethod(
            scopedHook(*tabIndicatorColors.map { (it as Member) to primaryColorHook }.toTypedArray())
        )

        val buttonTargets = buttonSelectedGetters.map { (it as Member) to primaryColorHook }.toTypedArray()
        for (method in buttonMethods) {
            method.hookMethod(scopedHook(*buttonTargets))
        }

        val labelTargets = labelSelectedGetters.map { (it as Member) to primaryColorHook }.toTypedArray()
        for (method in labelMethods) {
            method.hookMethod(scopedHook(*labelTargets))
        }

        topTabMethod.hookMethod(scopedHook(topTabSelectedGetter, primaryColorHook))

        topAppBarNavIcon.hookMethod(scopedHook(topAppBarNavIconCall) {
            before {
                if (innerDepth == 0) {
                    it.args[3] = ThemePatch.getMenuIconTint(it.args[3] as Long)
                    it.args[7] = ThemePatch.getMenuIconDefaults(it.args[7] as Int)
                }
            }
        })

        avatarRing.hookMethod(scopedHook(avatarRingColor, primaryColorHook))
        true
    }.getOrElse { ex ->
        Logger.printDebug { "Theme accent hooks skipped on this Reddit version: ${ex.message}" }
        false
    }

    if (!accentSupported) {
        ThemePatch.initialize()
    }

    // endregion

    // region Compose palettes.

    // Colors 1, 2, 5, 11, 14 and 16 (0-based indices 0, 1, 4, 10, 13, 15) are background,
    // canvas, strong container, hovered, strong and weak backgrounds.
    // Canvas is computed first while original background still identifies the palette.
    NeutralPaletteConstructorFingerprint.constructor.hookMethod {
        before {
            val origBackground = it.args[0] as Long
            val origCanvas = it.args[1] as Long
            it.args[1] = ThemePatch.getCanvasColor(origBackground, origCanvas)
            it.args[0] = ThemePatch.getBackgroundColor(origBackground)
            it.args[4] = ThemePatch.getStrongContainerBackgroundColor(it.args[4] as Long)
            it.args[10] = ThemePatch.getHoveredBackgroundColor(it.args[10] as Long)
            it.args[13] = ThemePatch.getStrongBackgroundColor(it.args[13] as Long)
            it.args[15] = ThemePatch.getWeakBackgroundColor(it.args[15] as Long)
        }
    }

    SecondaryPaletteConstructorFingerprint.constructor.hookMethod {
        before {
            it.args[0] = ThemePatch.getSecondaryBackgroundColor(it.args[0] as Long)
            it.args[1] = ThemePatch.getSecondaryBackgroundColor(it.args[1] as Long)
            it.args[2] = ThemePatch.getSecondaryBackgroundColor(it.args[2] as Long)
        }
    }

    runCatching {
        ProfileHeaderColorsConstructorFingerprint.constructor.hookMethod {
            before {
                it.args[7] = ThemePatch.getProfileBannerBackgroundColor(it.args[7] as Long)
            }
        }
    }.onFailure { Logger.printDebug { "ProfileHeaderColors hook skipped: ${it.message}" } }

    runCatching {
        val pairConstructor = classLoader.loadClass("kotlin.Pair")
            .getDeclaredConstructor(Any::class.java, Any::class.java)
        ProfileBannerGradientFingerprint.method.hookMethod(scopedHook(pairConstructor) {
            before {
                if (innerDepth != 0) return@before
                val stop = it.args[0] as? Float ?: return@before
                if (stop != 0.1f && stop != 0.9f) return@before
                val boxedColor = it.args[1] ?: return@before
                val longField = boxedColor.javaClass.declaredFields.singleOrNull { f ->
                    !Modifier.isStatic(f.modifiers) && f.type == java.lang.Long.TYPE
                } ?: return@before
                longField.isAccessible = true
                val original = longField.getLong(boxedColor)
                val updated = ThemePatch.getProfileBannerBackgroundColor(original)
                if (updated != original) {
                    longField.setLong(boxedColor, updated)
                }
            }
        })
    }.onFailure { Logger.printDebug { "ProfileBannerGradient hook skipped: ${it.message}" } }

    runCatching {
        val modToolMethod = ModToolHighlightBackgroundFingerprint.method
        val modToolColorGetter = ::modToolHighlightColorMethod.method
        modToolMethod.hookMethod(scopedHook(modToolColorGetter) {
            after {
                if (innerDepth == 0 && !it.hasThrowable()) {
                    it.result = ThemePatch.getHoveredBackgroundColor(it.result as Long)
                }
            }
        })
    }.onFailure { Logger.printDebug { "ModToolHighlightBackground hook skipped: ${it.message}" } }

    // endregion

    // region XML layouts.

    runCatching {
        CommunityDrawerOnCreateViewFingerprint.hookMethod {
            after {
                if (!it.hasThrowable()) {
                    (it.result as? View)?.let(ThemePatch::setLegacyBackground)
                }
            }
        }
    }.onFailure { Logger.printDebug { "CommunityDrawerOnCreateView hook skipped: ${it.message}" } }

    runCatching {
        val profileAccountLayoutId = getResourceId(ResourceType.LAYOUT, "profile_account")
        val inflateMethod = LayoutInflater::class.java.getDeclaredMethod(
            "inflate",
            Int::class.javaPrimitiveType,
            ViewGroup::class.java,
            Boolean::class.javaPrimitiveType,
        )
        ProfileAboutInflateFingerprint.method.hookMethod(scopedHook(inflateMethod) {
            after {
                if (innerDepth == 0 && !it.hasThrowable() && it.args[0] == profileAccountLayoutId) {
                    (it.result as? View)?.let(ThemePatch::setProfileAboutBackground)
                }
            }
        })
    }.onFailure { Logger.printDebug { "ProfileAboutInflate hook skipped: ${it.message}" } }

    runCatching {
        val widgetInflate = CommunityAboutWidgetInflateFingerprint.method
        val widgetInflateHelper = ::communityAboutWidgetInflateHelper.method
        widgetInflate.hookMethod(scopedHook(widgetInflateHelper) {
            after {
                if (innerDepth == 0 && !it.hasThrowable()) {
                    (it.result as? View)?.let(ThemePatch::setLegacyBackground)
                }
            }
        })
    }.onFailure { Logger.printDebug { "CommunityAboutWidgetInflate hook skipped: ${it.message}" } }

    runCatching {
        val aboutDivider = CommunityAboutDividerFingerprint.method
        val dividerDrawableMethod = ::communityAboutDividerDrawableMethod.method
        aboutDivider.hookMethod(scopedHook(dividerDrawableMethod) {
            after {
                if (innerDepth == 0 && !it.hasThrowable()) {
                    (it.result as? Drawable)?.let(ThemePatch::setCommunityAboutDivider)
                }
            }
        })
    }.onFailure { Logger.printDebug { "CommunityAboutDivider hook skipped: ${it.message}" } }

    runCatching {
        val bottomsheetFrameId = getResourceId(ResourceType.ID, "bottomsheet_frame")
        val findViewById = View::class.java.getDeclaredMethod("findViewById", Int::class.javaPrimitiveType)
        LegacyOptionSheetFrameFingerprint.method.hookMethod(scopedHook(findViewById) {
            after {
                if (innerDepth == 0 && !it.hasThrowable() && it.args[0] == bottomsheetFrameId) {
                    (it.result as? View)?.let(ThemePatch::setLegacyOptionSheetBackground)
                }
            }
        })
    }.onFailure { Logger.printDebug { "LegacyOptionSheetFrame hook skipped: ${it.message}" } }

    runCatching {
        SheetBackgroundFingerprint.hookMethod {
            before {
                ThemePatch.setSheetBackground(it.args[0] as? Drawable)
            }
        }
    }.onFailure { Logger.printDebug { "SheetBackground hook skipped: ${it.message}" } }

    runCatching {
        val setColor = GradientDrawable::class.java.getDeclaredMethod("setColor", Int::class.javaPrimitiveType)
        SheetIndicatorConstructorFingerprint.constructor.hookMethod(scopedHook(setColor) {
            before {
                if (innerDepth == 0) {
                    it.args[0] = ThemePatch.getSheetIndicatorColor(it.args[0] as Int)
                }
            }
        })
    }.onFailure { Logger.printDebug { "SheetIndicatorConstructor hook skipped: ${it.message}" } }

    runCatching {
        val setTheme = Context::class.java.getDeclaredMethod("setTheme", Int::class.javaPrimitiveType)
        ThemeDelegateOnCreateFingerprint.method.hookMethod(scopedHook(setTheme) {
            after {
                if (innerDepth == 0 && !it.hasThrowable()) {
                    (it.thisObject as? Context)?.let(ThemePatch::setLegacyThemeColors)
                }
            }
        })
    }.onFailure { Logger.printDebug { "ThemeDelegateOnCreate hook skipped: ${it.message}" } }

    // endregion
}

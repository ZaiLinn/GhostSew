package io.github.nexalloy.morphe.shared.layout.theme

import android.graphics.Paint
import android.graphics.drawable.Drawable
import de.robv.android.xposed.XposedBridge
import io.github.nexalloy.patch
import io.github.nexalloy.scopedHook
import java.lang.reflect.Modifier

private val colorOverrides = mutableListOf<(Int) -> Int>()
private val drawableColorOverrides = mutableListOf<(Drawable, Int) -> Int>()
private val drawableDrawnColorCallbacks = mutableListOf<(Drawable, Int) -> Unit>()
private var colorHookInstalled = false

fun lithoColorOverrideHook(override: (Int) -> Int) {
    colorOverrides.add(override)
}

/** Hooks the original color of a Litho background drawable, before the color overrides. */
fun lithoDrawableColorHook(override: (Drawable, Int) -> Int) {
    drawableColorOverrides.add(override)
}

/**
 * Passes on the color a Litho background drawable is drawn with, after the color overrides.
 * Mirrors `lithoDrawableDrawnColorHook` of the upstream patcher patch
 * (morphe-patches/patches/src/main/kotlin/app/morphe/patches/shared/layout/theme/LithoColorHookPatch.kt).
 * The patch that adds a callback must depend on [lithoColorHookPatch].
 */
fun lithoDrawableDrawnColorHook(callback: (Drawable, Int) -> Unit) {
    drawableDrawnColorCallbacks.add(callback)
}

internal fun lithoColorHookPatch(useModernHook: () -> Boolean) = patch {
    // Player controls and seekbar colors share this hook and must apply the overrides only once.
    if (colorHookInstalled) return@patch
    val modern = useModernHook()
    val fingerprint = if (modern) LithoOnBoundsChangeFingerprint else LithoOnBoundsChangeLegacyFingerprint
    val paintField = (if (modern) ::lithoPaintField.field else ::lithoPaintLegacyField.field).apply {
        isAccessible = true
    }
    // Avoid a global Xposed hook on android.graphics.Paint.setColor(int) (called thousands of
    // times per frame across TextPaint/ShapeDrawable/etc.) when the Litho background drawable
    // exposes its single backing color int field directly on onBoundsChange(Rect).
    val colorField = paintField.declaringClass.declaredFields
        .singleOrNull { !Modifier.isStatic(it.modifiers) && it.type == Int::class.javaPrimitiveType }
        ?.apply { isAccessible = true }

    if (colorField != null) {
        // The field is picked by a "single int field" heuristic and can be wrong or
        // desynchronized from Paint.setColor. Validate it once at runtime: the paint
        // must already carry the field value when onBoundsChange returns. If not,
        // permanently fall back to the global setColor hook instead of painting
        // garbage colors.
        var fastPathValidated = false
        val fallbackLock = Any()
        var fallbackInstalled = false
        fun installColorSetFallback() {
            synchronized(fallbackLock) {
                if (fallbackInstalled) return
                fallbackInstalled = true
                XposedBridge.log(
                    "GhostSew: Litho background color field is not in sync with Paint.setColor; falling back to the global setColor hook"
                )
                fingerprint.hookMethod(scopedHook(Paint::class.java.getDeclaredMethod("setColor", Int::class.javaPrimitiveType)) {
                    before {
                        if (it.thisObject === paintField.get(outerParam.thisObject)) {
                            val drawable = outerParam.thisObject as Drawable
                            val originalColor = drawableColorOverrides.fold(it.args[0] as Int) { color, override ->
                                override(drawable, color)
                            }
                            val drawnColor = colorOverrides.fold(originalColor) { color, override -> override(color) }
                            it.args[0] = drawnColor
                            if (drawableDrawnColorCallbacks.isNotEmpty()) {
                                drawableDrawnColorCallbacks.forEach { callback -> callback(drawable, drawnColor) }
                            }
                        }
                    }
                })
            }
        }
        fingerprint.hookMethod {
            after { param ->
                if (param.hasThrowable()) return@after
                val drawable = param.thisObject as Drawable
                if (!fastPathValidated) {
                    val paint = paintField.get(drawable) as? Paint
                    if (paint == null) return@after
                    if (paint.color != colorField.getInt(drawable)) {
                        installColorSetFallback()
                        return@after
                    }
                    fastPathValidated = true
                }
                val originalColor = colorField.getInt(drawable)
                val baseColor = drawableColorOverrides.fold(originalColor) { color, override ->
                    override(drawable, color)
                }
                if (baseColor != 0) {
                    val drawnColor = colorOverrides.fold(baseColor) { color, override -> override(color) }
                    if (drawnColor != originalColor) {
                        (paintField.get(drawable) as? Paint)?.color = drawnColor
                    }
                    if (drawableDrawnColorCallbacks.isNotEmpty()) {
                        drawableDrawnColorCallbacks.forEach { callback -> callback(drawable, drawnColor) }
                    }
                } else if (originalColor != 0) {
                    (paintField.get(drawable) as? Paint)?.color = 0
                }
            }
        }
    } else {
        fingerprint.hookMethod(scopedHook(Paint::class.java.getDeclaredMethod("setColor", Int::class.javaPrimitiveType)) {
            before {
                if (it.thisObject === paintField.get(outerParam.thisObject)) {
                    val drawable = outerParam.thisObject as Drawable
                    val originalColor = drawableColorOverrides.fold(it.args[0] as Int) { color, override ->
                        override(drawable, color)
                    }
                    val drawnColor = colorOverrides.fold(originalColor) { color, override -> override(color) }
                    it.args[0] = drawnColor
                    if (drawableDrawnColorCallbacks.isNotEmpty()) {
                        drawableDrawnColorCallbacks.forEach { callback -> callback(drawable, drawnColor) }
                    }
                }
            }
        })
    }
    colorHookInstalled = true
}

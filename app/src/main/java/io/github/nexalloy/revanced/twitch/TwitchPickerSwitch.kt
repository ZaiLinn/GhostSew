package io.github.nexalloy.revanced.twitch

import android.graphics.Rect
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.EditText

internal data class PickerSpace(val height: Int, val extra: Int)

internal fun pickerSpace(preferred: Int, reserved: Int): PickerSpace =
    PickerSpace(maxOf(preferred, reserved), (preferred - reserved).coerceAtLeast(0))

// React Native sets testID on the ordinary tag or the keyed tag when the
// ordinary one is occupied. Only look for the chat tray, never a generic Back.
internal class TwitchPickerSwitch(val input: EditText) {
    private val root = input.rootView
    private val tagKey = input.resources.getIdentifier("react_test_id", "id", TWITCH_PACKAGE)
    private val bounds = Rect()
    private var bar: View? = null
    private var keyboard: View? = null
    private var toggle: View? = null
    private var tray: View? = null
    private var reserve: View? = null

    private fun find(view: View) {
        if (view.visibility != View.VISIBLE || view.alpha == 0f) return
        val id = if (tagKey != 0) view.getTag(tagKey) as? String else null
        when (id ?: view.tag as? String) {
            "chat-input-bar" -> bar = view
            "emote-nav-keyboard" -> keyboard = view
            "chat-tray-button-emote" -> toggle = view
            "emote-picker-tray" -> tray = view
            "emote-overlay-reserve", "emote-overlay-reserve-backing" -> reserve = view
        }
        if (view is ViewGroup) for (i in 0 until view.childCount) find(view.getChildAt(i))
    }

    private fun View?.visible() = this != null && isShown && alpha > 0f && getGlobalVisibleRect(bounds)

    private fun reservedHeight(): Int {
        val editorBottom = when {
            bar.visible() -> bounds.bottom
            input.visible() -> bounds.bottom
            else -> return 0
        }
        val top = when {
            reserve.visible() || tray.visible() -> maxOf(bounds.top, editorBottom)
            keyboard.visible() -> editorBottom
            else -> return 0
        }
        val bottom = root.height - (root.rootWindowInsets?.stableInsetBottom ?: 0)
        return (bottom - top).coerceAtLeast(0)
    }

    fun open(current: () -> Boolean, show: (Int) -> Unit) {
        find(root)
        // A spacer alone is not evidence that pressing the smiley will close
        // anything. Only toggle it when the actual tray is on screen.
        val button = when {
            keyboard.visible() -> keyboard
            tray.visible() && toggle.visible() -> toggle
            else -> null
        }
        if (button?.performAccessibilityAction(AccessibilityNodeInfo.ACTION_CLICK, null) != true) {
            show(reservedHeight())
            return
        }
        val deadline = SystemClock.uptimeMillis() + 500
        fun waitForTray() {
            if (!current()) return
            val height = reservedHeight()
            if (height == 0 || SystemClock.uptimeMillis() >= deadline) show(height)
            else input.postOnAnimation { waitForTray() }
        }
        input.postOnAnimation { waitForTray() }
    }
}

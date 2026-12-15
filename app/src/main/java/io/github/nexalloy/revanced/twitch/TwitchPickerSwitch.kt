package io.github.nexalloy.revanced.twitch

import android.graphics.Rect
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.EditText

internal data class PickerSpace(val height: Int, val extra: Int)

// The measured gap includes padding we applied on the previous layout. Count
// only Twitch's contribution, even if its tray has already been unmounted.
internal fun pickerSpace(preferred: Int, gap: Int, applied: Int = 0): PickerSpace {
    val reserved = (gap - applied).coerceAtLeast(0)
    return PickerSpace(maxOf(preferred, reserved), (preferred - reserved).coerceAtLeast(0))
}

// An outside gesture belongs to the panel present at DOWN. A tap that
// opens or replaces a picker must never immediately dismiss the new one.
internal class PickerGesture<T : Any> {
    private var initial: T? = null
    var consume = false
        private set

    fun begin(panel: T?, reveal: Boolean) {
        initial = panel
        consume = panel != null && reveal
    }

    fun finish(current: T?, cancelled: Boolean): Boolean {
        val dismiss = !cancelled && initial != null && initial === current
        initial = null
        consume = false
        return dismiss
    }
}

internal class TwitchPickerSwitch(val input: EditText) {
    private val root = input.rootView
    private val tagKey = input.resources.getIdentifier("react_test_id", "id", TWITCH_PACKAGE)
    private val bounds = Rect()
    private var keyboard: View? = null
    private var toggle: View? = null
    private var tray: View? = null

    private fun find(view: View) {
        if (view.visibility != View.VISIBLE || view.alpha == 0f) return
        val id = if (tagKey != 0) view.getTag(tagKey) as? String else null
        when (id ?: view.tag as? String) {
            "emote-nav-keyboard" -> keyboard = view
            "chat-tray-button-emote" -> toggle = view
            "emote-picker-tray" -> tray = view
        }
        if (view is ViewGroup) for (i in 0 until view.childCount) find(view.getChildAt(i))
    }

    private fun View?.visible() = this != null && isShown && alpha > 0f && getGlobalVisibleRect(bounds)

    // If Twitch kept the tray mounted underneath us, reveal it on a smiley tap.
    // Sending that tap to the already selected toggle would close both panels.
    fun revealOnTap(x: Int, y: Int): Boolean {
        find(root)
        return (keyboard.visible() || tray.visible()) && toggle.visible() && bounds.contains(x, y)
    }

    fun open(current: () -> Boolean, show: () -> Unit) {
        find(root)
        val button = when {
            keyboard.visible() -> keyboard
            tray.visible() && toggle.visible() -> toggle
            else -> null
        }
        if (button?.performAccessibilityAction(AccessibilityNodeInfo.ACTION_CLICK, null) != true) {
            show()
            return
        }
        val deadline = SystemClock.uptimeMillis() + 500
        fun waitForTray() {
            if (!current()) return
            if ((!keyboard.visible() && !tray.visible()) || SystemClock.uptimeMillis() >= deadline) show()
            else input.postOnAnimation { waitForTray() }
        }
        input.postOnAnimation { waitForTray() }
    }
}

package io.github.nexalloy.revanced.twitch

import android.graphics.Rect
import android.os.Build
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import android.view.WindowInsets
import android.view.inputmethod.InputMethodManager
import android.widget.EditText

internal data class PickerSpace(val height: Int, val extra: Int)

// Measure before showing the window. Never feed a gap affected by our own
// padding back into the next layout.
internal fun pickerSpace(preferred: Int, gap: Int, tray: Boolean, ime: Boolean): PickerSpace {
    if (tray && gap > 0) return PickerSpace(gap, 0)
    if (!ime && gap >= preferred / 2) return PickerSpace(gap, 0)
    return PickerSpace(preferred, preferred)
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
    private val bounds = Rect()
    private val tagKey = input.resources.getIdentifier("react_test_id", "id", TWITCH_PACKAGE)
    private var toggle: View? = null
    private var tray: View? = null
    private var reserve: View? = null

    private fun find(view: View) {
        if (view.visibility != View.VISIBLE || view.alpha == 0f) return
        val id = if (tagKey != 0) view.getTag(tagKey) as? String else null
        when (id ?: view.tag as? String) {
            "chat-tray-button-emote" -> if (view.getGlobalVisibleRect(bounds)) toggle = view
            "emote-overlay-reserve" -> if (view.getGlobalVisibleRect(bounds)) reserve = view
            "emote-nav-keyboard", "emote-picker-tray", "emote-nav-bar", "emote-grid-list" ->
                if (view.getGlobalVisibleRect(bounds)) tray = view
        }
        if (view is ViewGroup) for (i in 0 until view.childCount) find(view.getChildAt(i))
    }

    fun revealOnTap(x: Int, y: Int, sharing: Boolean): Boolean {
        find(root)
        return (sharing || tray != null || reserve != null) && toggle?.getGlobalVisibleRect(bounds) == true && bounds.contains(x, y)
    }

    // Open the native tray once when starting from a closed composer. This
    // keeps the same host-owned layout for both pickers. Never press "ABC".
    fun open(current: () -> Boolean, show: () -> Unit) {
        find(root)
        if (tray != null || reserve != null || toggle == null) {
            show()
            return
        }
        input.post {
            if (!current()) return@post
            if (toggle?.performAccessibilityAction(AccessibilityNodeInfo.ACTION_CLICK, null) == true) {
                input.postDelayed({ if (current()) show() }, 300)
            } else show()
        }
    }

    private fun imeVisible(): Boolean {
        if (Build.VERSION.SDK_INT >= 30) return root.rootWindowInsets?.isVisible(WindowInsets.Type.ime()) == true
        root.getWindowVisibleDisplayFrame(bounds)
        return root.height - bounds.bottom > input.dp(100)
    }

    // Leave Twitch's tray mounted. In particular, never activate its keyboard
    // button to close it. That causes the editor and the popup to compete for IME.
    fun space(preferred: Int, inset: Int): PickerSpace {
        find(root)
        if (reserve?.getGlobalVisibleRect(bounds) == true) {
            return PickerSpace((root.height - inset - bounds.top).coerceAtLeast(1), 0)
        }
        val ime = imeVisible()
        val gap = if (input.getGlobalVisibleRect(bounds)) root.height - inset - bounds.bottom else 0
        val space = pickerSpace(preferred, gap, tray != null, ime)
        if (ime && tray == null) {
            input.context.getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(input.windowToken, 0)
        }
        return space
    }
}

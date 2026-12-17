package io.github.nexalloy.revanced.twitch

import android.graphics.Rect
import android.os.Build
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.view.WindowInsets
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout

// An outside gesture belongs to the panel present at DOWN. A tap that
// opens or replaces a picker must never immediately dismiss the new one.
internal class PickerGesture<T : Any> {
    private var initial: T? = null
    var consume = false
        private set

    fun begin(panel: T?, intercept: Boolean) {
        initial = panel
        consume = panel != null && intercept
    }

    fun finish(current: T?, cancelled: Boolean): Boolean {
        val dismiss = !cancelled && initial != null && initial === current
        initial = null
        consume = false
        return dismiss
    }
}

// The native gap is measured INSIDE fullscreen_layout. Our margin is outside
// that view, so a layout caused by our own change cannot become another inset.
internal fun pickerMargin(height: Int, nativeGap: Int, sharing: Boolean): Int =
    if (sharing) 0 else (height - nativeGap.coerceAtLeast(0)).coerceAtLeast(0)

internal enum class PickerTap { PANEL, EDITOR, NATIVE, OUTSIDE }

private class TwitchPickerSwitch(private val input: EditText) {
    private val bounds = Rect()
    private val tagKey = input.resources.getIdentifier("react_test_id", "id", TWITCH_PACKAGE)
    private var toggle: View? = null
    private var reserve: View? = null
    private var tray: View? = null

    fun chatArea(): View? = generateSequence<View>(input) { it.parent as? View }.firstOrNull {
        val id = if (tagKey != 0) it.getTag(tagKey) as? String else null
        (id ?: it.tag as? String) == "chat-area"
    }

    private fun find(view: View) {
        if (view.visibility != View.VISIBLE || view.alpha == 0f) return
        val id = if (tagKey != 0) view.getTag(tagKey) as? String else null
        when (id ?: view.tag as? String) {
            "chat-tray-button-emote" -> toggle = view
            "emote-overlay-reserve" -> reserve = view
            "emote-picker-tray" -> tray = view
        }
        if (view is ViewGroup) for (i in 0 until view.childCount) find(view.getChildAt(i))
    }

    fun scan(root: View) {
        toggle = null
        reserve = null
        tray = null
        find(root)
    }

    fun onToggle(x: Int, y: Int): Boolean {
        if (toggle?.isAttachedToWindow != true) scan(input.rootView)
        return toggle?.getGlobalVisibleRect(bounds) == true && bounds.contains(x, y)
    }

    fun trayTop(): Int? {
        if (reserve?.getGlobalVisibleRect(bounds) == true) return bounds.top
        if (tray?.getGlobalVisibleRect(bounds) == true && input.getGlobalVisibleRect(bounds)) return bounds.bottom
        return null
    }

    @Suppress("DEPRECATION")
    fun imeHeight(): Int {
        val root = input.rootView
        if (Build.VERSION.SDK_INT >= 30) return root.rootWindowInsets?.getInsets(WindowInsets.Type.ime())?.bottom ?: 0
        root.getWindowVisibleDisplayFrame(bounds)
        return (root.height - bounds.bottom).takeIf { it > input.dp(100) } ?: 0
    }
}

// Remove the previous correction from the measured position. Without this
// step a stationary editor would alternate between two positions every frame.
internal class ComposerMotion(private val anchor: Int, private val start: Long) {
    var applied = 0
        private set
    private var last = 0
    private var stableSince = start

    fun update(measured: Int, now: Long, arrived: Boolean): Boolean {
        val offset = anchor - (measured - applied)
        if (last != offset) {
            last = offset
            stableSince = now
        }
        // Two legitimate resting heights may differ. Release the correction
        // gradually once both the keyboard and RN have settled.
        val elapsed = now - maxOf(start + 250, stableSince + 100)
        if (arrived && elapsed >= 0) {
            if (elapsed >= 140 || offset == 0) return false
            applied = (offset * (140 - elapsed) / 140).toInt()
        } else applied = offset
        return true
    }
}

internal enum class ComposerTarget { EDITOR, GRID, NATIVE }

// RN can resize chat before the theatre and IME have finished resizing. Keep
// the composer at its original baseline across those intermediate layouts.
// No adapter, player, keyboard or RN layout parameters are changed here.
internal class ComposerHandoff private constructor(
    val input: EditText,
    private val chat: View,
    private val native: TwitchPickerSwitch,
    private val toKeyboard: Boolean,
) : ViewTreeObserver.OnPreDrawListener {
    private val location = IntArray(2)
    private val width = input.rootView.width
    private val motion = ComposerMotion(bottom(), SystemClock.uptimeMillis())
    private val applied get() = motion.applied
    private var finished = false
    private val timeout = Runnable { finish() }

    private fun bottom(): Int {
        input.getLocationInWindow(location)
        return location[1] + input.height
    }

    override fun onPreDraw(): Boolean {
        if (finished) return true
        if (!input.isShown || !chat.isAttachedToWindow || input.rootView.width != width ||
            chat.translationY != applied.toFloat()) {
            finish()
            return true
        }
        if (!motion.update(bottom(), SystemClock.uptimeMillis(), (native.imeHeight() > 0) == toKeyboard)) {
            finish()
            return true
        }
        if (chat.translationY != applied.toFloat()) chat.translationY = applied.toFloat()
        chat.postInvalidateOnAnimation()
        return true
    }

    fun finish() {
        if (finished) return
        finished = true
        chat.removeCallbacks(timeout)
        val observer = chat.viewTreeObserver
        if (observer.isAlive) observer.removeOnPreDrawListener(this)
        if (chat.translationY == applied.toFloat()) chat.translationY = 0f
    }

    companion object {
        fun begin(input: EditText, target: ComposerTarget, thirdParty: Boolean, x: Int, y: Int): ComposerHandoff? {
            val editor = target == ComposerTarget.EDITOR
            val native = TwitchPickerSwitch(input)
            val keyboard = native.imeHeight() > 0
            if (keyboard == editor || (!editor && thirdParty)) return null
            val chat = native.chatArea() ?: return null
            if (!chat.matrix.isIdentity || !input.isShown) return null
            if (target != ComposerTarget.GRID && !thirdParty) {
                native.scan(chat)
                if (editor && native.trayTop() == null) return null
                if (!editor && !native.onToggle(x, y)) return null
            }
            return ComposerHandoff(input, chat, native, editor).also {
                chat.viewTreeObserver.addOnPreDrawListener(it)
                chat.postDelayed(it.timeout, 1000)
            }
        }
    }
}

// A sibling of fullscreen_layout, never a second window. Twitch retains the
// editor, focus, IME animation and the native tray's own back handler.
internal class PickerSurface(
    private val input: EditText,
    private val body: View,
    private val onClose: () -> Unit,
) : ViewTreeObserver.OnPreDrawListener {
    private val native = TwitchPickerSwitch(input)
    private val bounds = Rect()
    private lateinit var host: View
    private lateinit var theatre: View
    private lateinit var parent: FrameLayout
    private var base = 0
    private var applied = 0
    private var height = 0
    private var width = 0
    private var parentHeight = 0
    private var sharing = false
    private lateinit var draggable: View
    private var closingTo: PickerTap? = null
    private var unregister: (() -> Unit)? = null
    private val expire = Runnable { dismiss() }
    private var attached = false

    fun show(preferred: Int) {
        fun ancestor(name: String): View? {
            val id = input.resources.getIdentifier(name, "id", TWITCH_PACKAGE)
            if (id == 0) return null
            return generateSequence<View>(input) { it.parent as? View }.firstOrNull { it.id == id }
        }
        draggable = ancestor("rn_theatre_draggable") ?: return onClose()
        theatre = ancestor("rn_theatre_container") ?: return onClose()
        host = ancestor("fullscreen_layout") ?: return onClose()
        parent = host.parent as? FrameLayout ?: return onClose()
        val params = host.layoutParams as? FrameLayout.LayoutParams ?: return onClose()
        if (theatre.parent !== host || draggable.parent !== theatre || !input.isShown || parent.height <= 0) return onClose()
        width = parent.width
        parentHeight = parent.height
        base = params.bottomMargin
        native.scan(theatre)
        val top = native.trayTop()
        sharing = top != null
        val ime = native.imeHeight()
        @Suppress("DEPRECATION")
        val inset = (input.rootWindowInsets?.stableInsetBottom ?: 0).coerceAtMost(parentHeight / 4)
        parent.getGlobalVisibleRect(bounds)
        height = when {
            top != null -> bounds.bottom - top
            ime > inset -> ime
            else -> preferred + inset
        }.coerceIn(1, maxOf(1, parentHeight - input.height * 2))
        body.isClickable = true
        body.setPadding(0, 0, 0, inset)
        attached = true
        parent.addView(body, FrameLayout.LayoutParams(-1, height, Gravity.BOTTOM))
        reserve()
        parent.viewTreeObserver.addOnPreDrawListener(this)
        if (!sharing && Build.VERSION.SDK_INT >= 33) {
            unregister = runCatching { registerPickerBack(input, ::dismiss) }.getOrNull()
        }
        if (!sharing && ime > 0) {
            input.context.getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(input.windowToken, 0)
        }
    }

    fun tap(x: Int, y: Int): PickerTap = when {
        body.getGlobalVisibleRect(bounds) && bounds.contains(x, y) -> PickerTap.PANEL
        input.getGlobalVisibleRect(bounds) && bounds.contains(x, y) -> PickerTap.EDITOR
        native.onToggle(x, y) -> PickerTap.NATIVE
        else -> PickerTap.OUTSIDE
    }

    fun sharesTray() = sharing && native.trayTop() != null

    fun outside(tap: PickerTap) {
        if (!attached) return
        if (tap == PickerTap.OUTSIDE || (tap == PickerTap.NATIVE && sharing)) return dismiss()
        // Keep the outgoing surface in place until the requested owner arrives.
        closingTo = tap
        parent.removeCallbacks(expire)
        parent.postDelayed(expire, 900) // Only a watchdog for a rejected focus/tray request.
    }

    private fun reserve() {
        val params = host.layoutParams as? FrameLayout.LayoutParams ?: return
        if (params.bottomMargin != base + applied) return dismiss()
        val extra = pickerMargin(height, host.height - theatre.bottom, sharing)
        if (extra == applied) return
        applied = extra
        params.bottomMargin = base + extra
        host.layoutParams = params
    }

    override fun onPreDraw(): Boolean {
        if (!attached) return true
        if (!input.isShown || !input.isAttachedToWindow || host.parent !== parent ||
            parent.width != width || parent.height != parentHeight || !theatre.matrix.isIdentity ||
            !draggable.matrix.isIdentity || draggable.width != theatre.width) {
            dismiss()
            return true
        }
        if (closingTo == PickerTap.NATIVE) native.scan(theatre)
        val handoff = when (closingTo) {
            PickerTap.NATIVE -> native.trayTop() != null
            PickerTap.EDITOR -> {
                val ime = native.imeHeight()
                ime > 0 && host.height - theatre.bottom >= minOf(height, ime) - 1
            }
            else -> false
        }
        if (handoff || (sharing && native.trayTop() == null)) {
            // Restoring the host margin needs one more layout before drawing.
            val relayout = applied != 0
            dismiss()
            return !relayout
        }
        reserve()
        return true
    }

    fun dismiss() {
        if (!attached) return
        attached = false
        parent.removeCallbacks(expire)
        parent.viewTreeObserver.removeOnPreDrawListener(this)
        runCatching { unregister?.invoke() }
        unregister = null
        val params = host.layoutParams as? FrameLayout.LayoutParams
        if (applied != 0 && params != null && params.bottomMargin == base + applied) {
            params.bottomMargin = base
            host.layoutParams = params
        }
        parent.removeView(body)
        onClose()
    }
}

package io.github.nexalloy.revanced.twitch

import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Rect
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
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

// Keep this helper for margin calculations and tests.
internal fun pickerMargin(height: Int, nativeGap: Int, sharing: Boolean): Int =
    if (sharing) 0 else (height - nativeGap.coerceAtLeast(0)).coerceAtLeast(0)

// On API 30+, rootWindowInsets reports the target IME height on frame 1 before
// the keyboard finishes sliding in. Wait for the animation window so the
// outgoing panel stays in place until the keyboard actually covers it.
internal class ImeArrival(
    private val targetHeight: Int,
    private val start: Long,
    private val minDelayMs: Long = 260L,
) {
    private var lastIme = 0
    private var stableSince = start

    fun ready(ime: Int, now: Long): Boolean {
        if (ime <= 0) {
            lastIme = 0
            stableSince = now
            return false
        }
        if (now - start < minDelayMs) {
            if (ime != lastIme) {
                lastIme = ime
                stableSince = now
            }
            return false
        }
        if (ime >= targetHeight - 1) return true
        if (ime != lastIme) {
            lastIme = ime
            stableSince = now
            return false
        }
        return now - stableSince >= 100
    }
}

internal enum class PickerTap { PANEL, EDITOR, NATIVE, OUTSIDE }

private var rememberedImeWidth = 0
private var rememberedImeHeight = 0

private fun rememberImeHeight(width: Int, ime: Int, inset: Int) {
    if (width > 0 && ime > inset) {
        rememberedImeWidth = width
        rememberedImeHeight = ime
    }
}

private data class TheatreViews(
    val draggable: View,
    val theatre: View,
    val host: View,
    val parent: FrameLayout,
)

private fun findTheatreViews(input: EditText, requireLayout: Boolean = true): TheatreViews? {
    fun ancestor(name: String): View? {
        val id = input.resources.getIdentifier(name, "id", TWITCH_PACKAGE)
        if (id == 0) return null
        return generateSequence<View>(input) { it.parent as? View }.firstOrNull { it.id == id }
    }
    val draggable = ancestor("rn_theatre_draggable") ?: return null
    val theatre = ancestor("rn_theatre_container") ?: return null
    val host = ancestor("fullscreen_layout") ?: return null
    val parent = host.parent as? FrameLayout ?: return null
    if (theatre.parent !== host || draggable.parent !== theatre) return null
    if (requireLayout && parent.height <= 0) return null
    return TheatreViews(draggable, theatre, host, parent)
}

internal fun isFullPortraitTheatre(
    shown: Boolean,
    portrait: Boolean,
    hostWidth: Int,
    theatreWidth: Int,
    draggableWidth: Int,
    theatreTop: Int,
    draggableTop: Int,
    theatreIdentity: Boolean,
    draggableIdentity: Boolean,
): Boolean = shown && portrait && hostWidth > 0 &&
    theatreIdentity && draggableIdentity &&
    theatreTop == 0 && draggableTop == 0 &&
    draggableWidth == theatreWidth && theatreWidth == hostWidth

// Fullscreen_layout, rn_theatre_container and rn_theatre_draggable are all
// transparent, so Twitch Home sits directly behind them. Painting host's
// background in full portrait mode blocks Home during keyboard dismissal,
// third-party picker dismissal and RN layout lag, while immediately restoring
// transparency when dragging the player into mini mode.
internal class PortraitTheatreBackdrop private constructor(
    private val input: EditText,
    private val views: TheatreViews,
    surfaceColor: Int,
) : ViewTreeObserver.OnPreDrawListener {
    private val cover = ColorDrawable(surfaceColor)
    private var original: Drawable? = null
    private var applied = false
    private var detached = false

    private fun sync() {
        if (detached) return
        val full = isFullPortraitTheatre(
            shown = input.isShown,
            portrait = views.host.resources.configuration.orientation == Configuration.ORIENTATION_PORTRAIT,
            hostWidth = views.host.width,
            theatreWidth = views.theatre.width,
            draggableWidth = views.draggable.width,
            theatreTop = views.theatre.top,
            draggableTop = views.draggable.top,
            theatreIdentity = views.theatre.matrix.isIdentity,
            draggableIdentity = views.draggable.matrix.isIdentity,
        ) && views.host.parent === views.parent && views.theatre.parent === views.host &&
            views.draggable.parent === views.theatre
        if (full) {
            if (!applied) {
                original = views.host.background
                views.host.background = cover
                applied = true
            }
        } else if (applied) {
            if (views.host.background === cover) views.host.background = original
            original = null
            applied = false
        }
    }

    override fun onPreDraw(): Boolean {
        sync()
        return true
    }

    fun detach() {
        if (detached) return
        detached = true
        val observer = views.host.viewTreeObserver
        if (observer.isAlive) observer.removeOnPreDrawListener(this)
        if (applied && views.host.background === cover) views.host.background = original
        original = null
        applied = false
    }

    companion object {
        fun attach(input: EditText): PortraitTheatreBackdrop? {
            val views = findTheatreViews(input, requireLayout = false) ?: return null
            val surfaceColor = EmoteColors(Color.luminance(input.currentTextColor) > 0.5f).surface
            return PortraitTheatreBackdrop(input, views, surfaceColor).also {
                views.host.viewTreeObserver.addOnPreDrawListener(it)
                it.sync()
            }
        }
    }
}

// Lock rn_theatre_container to an exact pixel height so RN never receives an
// intermediate full-height onSizeChanged during IME/panel handoffs.
private class TheatreHeightLock(private val theatre: View) {
    private var originalHeight: Int? = null
    private var lockedHeight: Int? = null

    val isLocked get() = lockedHeight != null

    fun lock(height: Int): Boolean {
        val lp = theatre.layoutParams ?: return false
        if (lockedHeight == height && lp.height == height) return false
        if (originalHeight == null) originalHeight = lp.height
        lockedHeight = height
        if (lp.height != height) {
            lp.height = height
            theatre.layoutParams = lp
            return true
        }
        return false
    }

    fun unlock(): Boolean {
        val orig = originalHeight ?: return false
        val expected = lockedHeight
        originalHeight = null
        lockedHeight = null
        val lp = theatre.layoutParams ?: return false
        if (expected != null && lp.height == expected && lp.height != orig) {
            lp.height = orig
            theatre.layoutParams = lp
            return true
        }
        return false
    }
}

private class TwitchPickerSwitch(private val input: EditText) {
    private val bounds = Rect()
    private val tagKey = input.resources.getIdentifier("react_test_id", "id", TWITCH_PACKAGE)
    private var toggle: View? = null
    private var reserve: View? = null
    private var tray: View? = null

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

// Lock rn_theatre_container height across keyboard <-> native emote tray
// handoffs so React Native never lays out chat at full screen height in between.
internal class NativeTrayHandoff private constructor(
    val input: EditText,
    private val views: TheatreViews,
    private val native: TwitchPickerSwitch,
    private val toKeyboard: Boolean,
    private val panelHeight: Int,
    private val lockedHeight: Int,
) : ViewTreeObserver.OnPreDrawListener {
    private val host = views.host
    private val theatre = views.theatre
    private val draggable = views.draggable
    private val parent = views.parent
    private val lock = TheatreHeightLock(theatre)
    private val width = parent.width
    private val parentHeight = parent.height
    private val bounds = Rect()
    private var waitingForTrayExit = toKeyboard
    private var arrival: ImeArrival? = null
    private var relayoutCancels = 0
    private var finished = false
    private val timeout = Runnable { finish() }
    private val checkArrival = Runnable {
        if (!finished && toKeyboard && !waitingForTrayExit) {
            val arrivalCheck = arrival
            if (arrivalCheck != null && arrivalCheck.ready(native.imeHeight(), SystemClock.uptimeMillis())) {
                finish()
            } else {
                parent.invalidate()
            }
        }
    }

    init {
        if (!toKeyboard) {
            // Lock immediately before Twitch hides the keyboard so RN never sees
            // the full-screen intermediate height before emote-overlay-reserve mounts.
            lock.lock(lockedHeight)
        }
    }

    private fun canCancel(): Boolean {
        if (relayoutCancels >= 2) return false
        relayoutCancels++
        return true
    }

    fun confirmUp(x: Int, y: Int) {
        if (finished) return
        val valid = if (toKeyboard) {
            input.getGlobalVisibleRect(bounds) && bounds.contains(x, y)
        } else {
            native.onToggle(x, y)
        }
        if (!valid) finish()
    }

    override fun onPreDraw(): Boolean {
        if (finished) return true
        if (!input.isShown || !input.isAttachedToWindow || host.parent !== parent ||
            parent.width != width || parent.height != parentHeight || !theatre.matrix.isIdentity ||
            !draggable.matrix.isIdentity || draggable.width != theatre.width) {
            finish()
            return true
        }
        val ime = native.imeHeight()
        rememberImeHeight(width, ime, 0)
        val now = SystemClock.uptimeMillis()
        native.scan(theatre)
        val trayPresent = native.trayTop() != null

        if (toKeyboard) {
            if (waitingForTrayExit) {
                if (trayPresent) {
                    relayoutCancels = 0
                    return true
                }
                waitingForTrayExit = false
                arrival = ImeArrival(panelHeight, now)
                val changed = lock.lock(lockedHeight)
                parent.removeCallbacks(checkArrival)
                parent.postDelayed(checkArrival, 270)
                if (changed && canCancel()) return false
                relayoutCancels = 0
                return true
            }
            if (arrival?.ready(ime, now) == true) {
                val relayout = lock.isLocked
                finish()
                return !(relayout && canCancel())
            }
            relayoutCancels = 0
            return true
        } else {
            if (trayPresent) {
                val relayout = lock.unlock()
                if (ime == 0) {
                    finish()
                    return !(relayout && canCancel())
                }
                if (relayout && canCancel()) return false
            }
            relayoutCancels = 0
            return true
        }
    }

    fun finish() {
        if (finished) return
        finished = true
        parent.removeCallbacks(timeout)
        parent.removeCallbacks(checkArrival)
        val observer = parent.viewTreeObserver
        if (observer.isAlive) observer.removeOnPreDrawListener(this)
        lock.unlock()
    }

    companion object {
        fun begin(input: EditText, toKeyboard: Boolean, x: Int, y: Int): NativeTrayHandoff? {
            val views = findTheatreViews(input) ?: return null
            if (!input.isShown || !views.theatre.matrix.isIdentity || !views.draggable.matrix.isIdentity ||
                views.draggable.width != views.theatre.width) return null
            val native = TwitchPickerSwitch(input)
            val ime = native.imeHeight()
            if ((ime > 0) == toKeyboard) return null
            native.scan(views.theatre)
            val bounds = Rect()
            views.parent.getGlobalVisibleRect(bounds)
            val panelHeight: Int
            val lockedHeight: Int
            if (toKeyboard) {
                val top = native.trayTop() ?: return null
                panelHeight = (bounds.bottom - top).coerceIn(1, maxOf(1, views.parent.height - input.height * 2))
                lockedHeight = (views.host.height - panelHeight).coerceAtLeast(input.height * 2)
            } else {
                if (!native.onToggle(x, y)) return null
                panelHeight = (views.host.height - views.theatre.bottom).takeIf { it > 0 } ?: ime
                lockedHeight = views.theatre.height.coerceAtLeast(input.height * 2)
            }
            if (panelHeight <= 0) return null
            return NativeTrayHandoff(input, views, native, toKeyboard, panelHeight, lockedHeight).also {
                views.parent.viewTreeObserver.addOnPreDrawListener(it)
                views.parent.postDelayed(it.timeout, 850)
            }
        }
    }
}

// A sibling of fullscreen_layout, never a second window. Twitch retains the
// editor, focus, IME animation and the native tray's own back handler.
internal class PickerSurface(
    private val input: EditText,
    private val body: View,
    @Suppress("UNUSED_PARAMETER") surfaceColor: Int,
    private val onClose: () -> Unit,
) : ViewTreeObserver.OnPreDrawListener {
    private val native = TwitchPickerSwitch(input)
    private val bounds = Rect()
    private lateinit var host: View
    private lateinit var theatre: View
    private lateinit var parent: FrameLayout
    private lateinit var draggable: View
    private lateinit var lock: TheatreHeightLock
    private var height = 0
    private var lockedHeight = 0
    private var width = 0
    private var parentHeight = 0
    private var sharing = false
    private var seenImeHidden = false
    private var closingTo: PickerTap? = null
    private var arrival: ImeArrival? = null
    private var relayoutCancels = 0
    private var unregister: (() -> Unit)? = null
    private val expire = Runnable { dismiss() }
    private val checkArrival = Runnable {
        if (attached && closingTo == PickerTap.EDITOR && !sharing) {
            val arrivalCheck = arrival
            if (arrivalCheck != null && arrivalCheck.ready(native.imeHeight(), SystemClock.uptimeMillis())) {
                dismiss()
            } else {
                parent.invalidate()
            }
        }
    }
    private var attached = false

    private fun canCancel(): Boolean {
        if (relayoutCancels >= 2) return false
        relayoutCancels++
        return true
    }

    fun show(preferred: Int) {
        val views = findTheatreViews(input) ?: return onClose()
        if (!input.isShown) return onClose()
        draggable = views.draggable
        theatre = views.theatre
        host = views.host
        parent = views.parent
        lock = TheatreHeightLock(theatre)
        width = parent.width
        parentHeight = parent.height
        native.scan(theatre)
        val top = native.trayTop()
        sharing = top != null
        val ime = native.imeHeight()
        seenImeHidden = ime == 0
        @Suppress("DEPRECATION")
        val inset = (input.rootWindowInsets?.stableInsetBottom ?: 0).coerceAtMost(parentHeight / 4)
        rememberImeHeight(width, ime, inset)
        parent.getGlobalVisibleRect(bounds)
        val currentGap = (host.height - theatre.bottom).coerceAtLeast(0)
        height = when {
            top != null -> bounds.bottom - top
            ime > inset && currentGap > inset -> currentGap
            ime > inset -> ime
            rememberedImeWidth == width && rememberedImeHeight > inset -> rememberedImeHeight
            else -> preferred + inset
        }.coerceIn(1, maxOf(1, parentHeight - input.height * 2))
        lockedHeight = when {
            !sharing && ime > inset && currentGap > inset -> theatre.height
            else -> host.height - height
        }.coerceAtLeast(input.height * 2)
        body.isClickable = true
        body.setPadding(0, 0, 0, inset)
        attached = true
        if (!sharing) {
            // Lock theatre height BEFORE hiding the keyboard so RN never sees
            // the full-screen height while the keyboard animates away.
            lock.lock(lockedHeight)
        }
        parent.addView(body, FrameLayout.LayoutParams(-1, height, Gravity.BOTTOM))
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
        if (tap == PickerTap.EDITOR) {
            arrival = ImeArrival(height, SystemClock.uptimeMillis())
            parent.removeCallbacks(checkArrival)
            parent.postDelayed(checkArrival, 270)
        }
        parent.removeCallbacks(expire)
        parent.postDelayed(expire, 900) // Only a watchdog for a rejected focus/tray request.
    }

    override fun onPreDraw(): Boolean {
        if (!attached) return true
        if (!input.isShown || !input.isAttachedToWindow || host.parent !== parent ||
            parent.width != width || parent.height != parentHeight || !theatre.matrix.isIdentity ||
            !draggable.matrix.isIdentity || draggable.width != theatre.width) {
            dismiss()
            return true
        }
        val ime = native.imeHeight()
        rememberImeHeight(width, ime, 0)
        if (ime == 0) seenImeHidden = true
        if (closingTo == null && !sharing && seenImeHidden && ime > 0) {
            outside(PickerTap.EDITOR)
        }
        val now = SystemClock.uptimeMillis()
        when (closingTo) {
            PickerTap.NATIVE -> {
                native.scan(theatre)
                if (native.trayTop() != null) {
                    val relayout = lock.isLocked
                    dismiss()
                    return !(relayout && canCancel())
                }
            }
            PickerTap.EDITOR -> {
                if (sharing) {
                    native.scan(theatre)
                    if (native.trayTop() == null) {
                        sharing = false
                        val changed = lock.lock(lockedHeight)
                        parent.removeCallbacks(checkArrival)
                        parent.postDelayed(checkArrival, 270)
                        if (changed && canCancel()) return false
                        relayoutCancels = 0
                        return true
                    }
                } else if (arrival?.ready(ime, now) == true) {
                    val relayout = lock.isLocked
                    dismiss()
                    return !(relayout && canCancel())
                }
            }
            else -> {
                if (sharing && native.trayTop() == null) {
                    dismiss()
                    return true
                }
            }
        }
        relayoutCancels = 0
        return true
    }

    fun dismiss() {
        if (!attached) return
        attached = false
        parent.removeCallbacks(expire)
        parent.removeCallbacks(checkArrival)
        val observer = parent.viewTreeObserver
        if (observer.isAlive) observer.removeOnPreDrawListener(this)
        runCatching { unregister?.invoke() }
        unregister = null
        lock.unlock()
        parent.removeView(body)
        onClose()
    }
}

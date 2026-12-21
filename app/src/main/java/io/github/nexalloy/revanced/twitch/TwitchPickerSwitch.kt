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

// The native gap is measured INSIDE fullscreen_layout. Our margin is outside
// that view, so a layout caused by our own change cannot become another inset.
internal fun pickerMargin(height: Int, nativeGap: Int, sharing: Boolean): Int =
    if (sharing) 0 else (height - nativeGap.coerceAtLeast(0)).coerceAtLeast(0)

internal enum class MarginPhase { ACQUIRING, RELEASING }

// Monotonic margin reservation prevents any feedback oscillation between
// host.bottomMargin and async theatre/WindowInsets layout updates.
internal class MarginReserve(
    private val height: Int,
    initial: Int = 0,
    private var phase: MarginPhase = MarginPhase.ACQUIRING,
) {
    var applied: Int = initial.coerceIn(0, height)
        private set

    fun update(nativeGap: Int, sharing: Boolean): Int {
        if (sharing) {
            applied = 0
            return 0
        }
        val desired = pickerMargin(height, nativeGap, sharing = false).coerceAtMost(height)
        applied = when (phase) {
            MarginPhase.ACQUIRING -> maxOf(applied, desired)
            MarginPhase.RELEASING -> minOf(applied, desired)
        }
        return applied
    }

    fun takeOver(nativeGap: Int): Int {
        phase = MarginPhase.RELEASING
        applied = pickerMargin(height, nativeGap, sharing = false).coerceAtMost(height)
        return applied
    }

    fun beginRelease() {
        phase = MarginPhase.RELEASING
    }

    fun reset() {
        applied = 0
    }
}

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
    val baseMargin: Int,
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
    val params = host.layoutParams as? FrameLayout.LayoutParams ?: return null
    if (theatre.parent !== host || draggable.parent !== theatre) return null
    if (requireLayout && (!input.isShown || parent.height <= 0)) return null
    return TheatreViews(draggable, theatre, host, parent, params.bottomMargin)
}

internal fun isFullPortraitTheatre(
    shown: Boolean,
    portrait: Boolean,
    hostWidth: Int,
    theatreWidth: Int,
    draggableWidth: Int,
    draggableLeft: Int,
    draggableTop: Int,
    theatreIdentity: Boolean,
    draggableIdentity: Boolean,
    hostIdentity: Boolean = true,
    hostHeight: Int = hostWidth,
    theatreHeight: Int = hostWidth,
    draggableHeight: Int = hostWidth,
    hostAlpha: Float = 1f,
    theatreAlpha: Float = 1f,
    draggableAlpha: Float = 1f,
    inputAlpha: Float = 1f,
): Boolean = shown && portrait && hostWidth > 0 && hostHeight > 0 &&
    theatreHeight > 0 && draggableHeight >= hostHeight / 2 &&
    hostIdentity && theatreIdentity && draggableIdentity &&
    hostAlpha >= 1f && theatreAlpha >= 1f && draggableAlpha >= 1f && inputAlpha >= 1f &&
    draggableLeft == 0 && draggableTop == 0 &&
    draggableWidth == theatreWidth && theatreWidth == hostWidth

// Fullscreen_layout, rn_theatre_container and rn_theatre_draggable are transparent
// above Twitch Home. Note that rn_theatre_container.top equals the status bar
// height (e.g. 80px), while rn_theatre_draggable sits at (0,0) inside it.
internal class PortraitTheatreBackdrop private constructor(
    private val input: EditText,
    private val views: TheatreViews,
    surfaceColor: Int,
) : ViewTreeObserver.OnPreDrawListener, View.OnAttachStateChangeListener {
    private val cover = ColorDrawable(surfaceColor)
    private var original: Drawable? = null
    private var applied = false
    private var detached = false

    private fun restore() {
        if (!applied) return
        if (views.host.background === cover) views.host.background = original
        original = null
        applied = false
    }

    private fun sync() {
        if (detached) return
        if (!input.isAttachedToWindow || !views.host.isAttachedToWindow) {
            restore()
            return
        }
        val full = isFullPortraitTheatre(
            shown = input.isShown && views.host.isShown && views.theatre.isShown && views.draggable.isShown,
            portrait = views.host.resources.configuration.orientation == Configuration.ORIENTATION_PORTRAIT,
            hostWidth = views.host.width,
            theatreWidth = views.theatre.width,
            draggableWidth = views.draggable.width,
            draggableLeft = views.draggable.left,
            draggableTop = views.draggable.top,
            theatreIdentity = views.theatre.matrix.isIdentity,
            draggableIdentity = views.draggable.matrix.isIdentity,
            hostIdentity = views.host.matrix.isIdentity,
            hostHeight = views.host.height,
            theatreHeight = views.theatre.height,
            draggableHeight = views.draggable.height,
            hostAlpha = views.host.alpha,
            theatreAlpha = views.theatre.alpha,
            draggableAlpha = views.draggable.alpha,
            inputAlpha = input.alpha,
        ) && views.host.parent === views.parent && views.theatre.parent === views.host &&
            views.draggable.parent === views.theatre
        if (full) {
            if (!applied) {
                original = views.host.background
                views.host.background = cover
                applied = true
            }
        } else {
            restore()
        }
    }

    override fun onPreDraw(): Boolean {
        sync()
        return true
    }

    override fun onViewAttachedToWindow(v: View) {}

    override fun onViewDetachedFromWindow(v: View) {
        detach()
    }

    fun detach() {
        if (detached) return
        detached = true
        views.host.removeOnAttachStateChangeListener(this)
        val observer = views.host.viewTreeObserver
        if (observer.isAlive) observer.removeOnPreDrawListener(this)
        restore()
    }

    companion object {
        fun attach(input: EditText): PortraitTheatreBackdrop? {
            val views = findTheatreViews(input, requireLayout = false) ?: return null
            val surfaceColor = EmoteColors(Color.luminance(input.currentTextColor) > 0.5f).surface
            return PortraitTheatreBackdrop(input, views, surfaceColor).also {
                views.host.addOnAttachStateChangeListener(it)
                views.host.viewTreeObserver.addOnPreDrawListener(it)
                it.sync()
            }
        }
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
        val r = reserve
        if (r != null && r.isAttachedToWindow && r.isShown && r.alpha > 0f &&
            r.getGlobalVisibleRect(bounds) && bounds.height() > 0) return bounds.top
        val t = tray
        if (t != null && t.isAttachedToWindow && t.isShown && t.alpha > 0f &&
            t.getGlobalVisibleRect(bounds) && bounds.height() > 0) return bounds.top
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

// Hold host.bottomMargin and cover the bottom gap with an opaque surface
// during keyboard <-> native emote tray handoffs so chat never jumps and
// Twitch Home never bleeds through.
internal class NativeTrayHandoff private constructor(
    val input: EditText,
    private val views: TheatreViews,
    private val native: TwitchPickerSwitch,
    private val toKeyboard: Boolean,
    private val height: Int,
    surfaceColor: Int,
) : ViewTreeObserver.OnPreDrawListener {
    private val host = views.host
    private val theatre = views.theatre
    private val draggable = views.draggable
    private val parent = views.parent
    private val base = views.baseMargin
    private val width = parent.width
    private val parentHeight = parent.height
    private val bounds = Rect()
    private val backdrop = ColorDrawable(surfaceColor)
    private var backdropShown = false
    private val reserve = MarginReserve(
        height = height,
        initial = 0,
        phase = if (toKeyboard) MarginPhase.RELEASING else MarginPhase.ACQUIRING,
    )
    private var applied = 0
    private var waitingForTrayExit = toKeyboard
    private val arrival = ImeArrival(height, SystemClock.uptimeMillis())
    private var relayoutCancels = 0
    private var finished = false
    private val timeout = Runnable { finish() }
    private val checkArrival = Runnable {
        if (!finished && toKeyboard && !waitingForTrayExit &&
            arrival.ready(native.imeHeight(), SystemClock.uptimeMillis())) {
            finish()
        } else if (!finished) {
            parent.invalidate()
        }
    }

    private fun canCancel(): Boolean {
        if (relayoutCancels >= 2) return false
        relayoutCancels++
        return true
    }

    private fun applyMargin(next: Int): Boolean {
        if (next == applied) return false
        val params = host.layoutParams as? FrameLayout.LayoutParams ?: return false
        if (params.bottomMargin != base + applied) {
            finish()
            return false
        }
        applied = next
        params.bottomMargin = base + next
        host.layoutParams = params
        return true
    }

    private fun showBackdrop() {
        val top = minOf(host.top + theatre.bottom, parent.height - height).coerceIn(0, parent.height)
        if (top >= parent.height) {
            hideBackdrop()
            return
        }
        backdrop.setBounds(0, top, parent.width, parent.height)
        if (!backdropShown) {
            parent.overlay.add(backdrop)
            backdropShown = true
        }
    }

    private fun hideBackdrop() {
        if (backdropShown) {
            parent.overlay.remove(backdrop)
            backdropShown = false
        }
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
        if (!input.isShown || !input.isAttachedToWindow || !host.isShown || !theatre.isShown ||
            !draggable.isShown || input.alpha < 1f || host.alpha < 1f || theatre.alpha < 1f ||
            draggable.alpha < 1f || host.parent !== parent ||
            parent.width != width || parent.height != parentHeight || !host.matrix.isIdentity ||
            !theatre.matrix.isIdentity || !draggable.matrix.isIdentity || draggable.width != theatre.width) {
            finish()
            return true
        }
        val ime = native.imeHeight()
        rememberImeHeight(width, ime, 0)
        val now = SystemClock.uptimeMillis()
        native.scan(theatre)
        val trayPresent = native.trayTop() != null
        val nativeGap = (host.height - theatre.bottom).coerceAtLeast(0)

        if (toKeyboard) {
            if (waitingForTrayExit) {
                if (trayPresent) {
                    if (arrival.ready(ime, now)) {
                        finish()
                    }
                    relayoutCancels = 0
                    return true
                }
                waitingForTrayExit = false
                if (arrival.ready(ime, now)) {
                    finish()
                    return true
                }
                val next = reserve.takeOver(nativeGap)
                val changed = applyMargin(next)
                showBackdrop()
                parent.removeCallbacks(checkArrival)
                parent.postDelayed(checkArrival, 270)
                if (changed && canCancel()) return false
                relayoutCancels = 0
                return true
            }
            if (arrival.ready(ime, now)) {
                val relayout = applied != 0
                finish()
                return !(relayout && canCancel())
            }
            val next = reserve.update(nativeGap, sharing = false)
            val changed = applyMargin(next)
            showBackdrop()
            if (changed && canCancel()) return false
            relayoutCancels = 0
            return true
        } else {
            if (trayPresent) {
                hideBackdrop()
                val changed = applyMargin(0)
                reserve.reset()
                if (ime == 0) {
                    finish()
                    return !(changed && canCancel())
                }
                if (changed && canCancel()) return false
                relayoutCancels = 0
                return true
            }
            val next = reserve.update(nativeGap, sharing = false)
            val changed = applyMargin(next)
            showBackdrop()
            if (changed && canCancel()) return false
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
        hideBackdrop()
        val params = host.layoutParams as? FrameLayout.LayoutParams
        if (applied != 0 && params != null && params.bottomMargin == base + applied) {
            params.bottomMargin = base
            host.layoutParams = params
        }
        applied = 0
    }

    companion object {
        fun begin(input: EditText, toKeyboard: Boolean, x: Int, y: Int): NativeTrayHandoff? {
            val views = findTheatreViews(input) ?: return null
            if (!views.theatre.matrix.isIdentity || !views.draggable.matrix.isIdentity ||
                views.draggable.width != views.theatre.width) return null
            val native = TwitchPickerSwitch(input)
            val ime = native.imeHeight()
            if ((ime > 0) == toKeyboard) return null
            native.scan(views.theatre)
            val height = if (toKeyboard) {
                val top = native.trayTop() ?: return null
                val bounds = Rect()
                views.parent.getGlobalVisibleRect(bounds)
                (bounds.bottom - top).coerceIn(1, maxOf(1, views.parent.height - input.height * 2))
            } else {
                if (!native.onToggle(x, y)) return null
                ime.coerceIn(1, maxOf(1, views.parent.height - input.height * 2))
            }
            val surfaceColor = EmoteColors(Color.luminance(input.currentTextColor) > 0.5f).surface
            return NativeTrayHandoff(input, views, native, toKeyboard, height, surfaceColor).also {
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
    surfaceColor: Int,
    private val onClose: () -> Unit,
) : ViewTreeObserver.OnPreDrawListener {
    private val native = TwitchPickerSwitch(input)
    private val bounds = Rect()
    private val backdrop = ColorDrawable(surfaceColor)
    private var backdropShown = false
    private lateinit var host: View
    private lateinit var theatre: View
    private lateinit var parent: FrameLayout
    private lateinit var draggable: View
    private lateinit var reserve: MarginReserve
    private var base = 0
    private var applied = 0
    private var height = 0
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
        if (attached && closingTo == PickerTap.EDITOR && !sharing &&
            arrival?.ready(native.imeHeight(), SystemClock.uptimeMillis()) == true) {
            dismiss()
        } else if (attached) {
            parent.invalidate()
        }
    }
    private var attached = false

    private fun canCancel(): Boolean {
        if (relayoutCancels >= 2) return false
        relayoutCancels++
        return true
    }

    private fun updateBackdrop() {
        val top = theatre.bottom.coerceIn(0, host.height)
        if (top < host.height) {
            backdrop.setBounds(0, top, host.width, host.height)
            if (!backdropShown) {
                host.overlay.add(backdrop)
                backdropShown = true
            }
        } else if (backdropShown) {
            host.overlay.remove(backdrop)
            backdropShown = false
        }
    }

    fun show(preferred: Int) {
        val views = findTheatreViews(input) ?: return onClose()
        draggable = views.draggable
        theatre = views.theatre
        host = views.host
        parent = views.parent
        base = views.baseMargin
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
        height = when {
            top != null -> bounds.bottom - top
            ime > inset -> ime
            rememberedImeWidth == width && rememberedImeHeight > inset -> rememberedImeHeight
            else -> preferred + inset
        }.coerceIn(1, maxOf(1, parentHeight - input.height * 2))
        reserve = MarginReserve(height, initial = 0, phase = MarginPhase.ACQUIRING)
        body.isClickable = true
        body.setPadding(0, 0, 0, inset)
        attached = true
        parent.addView(body, FrameLayout.LayoutParams(-1, height, Gravity.BOTTOM))
        applyReserve()
        updateBackdrop()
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
            reserve.beginRelease()
            arrival = ImeArrival(height, SystemClock.uptimeMillis())
            parent.removeCallbacks(checkArrival)
            parent.postDelayed(checkArrival, 270)
        }
        parent.removeCallbacks(expire)
        parent.postDelayed(expire, 900) // Only a watchdog for a rejected focus/tray request.
    }

    private fun applyMargin(next: Int): Boolean {
        if (next == applied) return false
        val params = host.layoutParams as? FrameLayout.LayoutParams ?: return false
        if (params.bottomMargin != base + applied) {
            dismiss()
            return false
        }
        applied = next
        params.bottomMargin = base + next
        host.layoutParams = params
        return true
    }

    private fun applyReserve(): Boolean {
        val next = reserve.update(host.height - theatre.bottom, sharing)
        return applyMargin(next)
    }

    override fun onPreDraw(): Boolean {
        if (!attached) return true
        if (!input.isShown || !input.isAttachedToWindow || !host.isShown || !theatre.isShown ||
            !draggable.isShown || input.alpha < 1f || host.alpha < 1f || theatre.alpha < 1f ||
            draggable.alpha < 1f || host.parent !== parent ||
            parent.width != width || parent.height != parentHeight || !host.matrix.isIdentity ||
            !theatre.matrix.isIdentity || !draggable.matrix.isIdentity || draggable.width != theatre.width) {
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
                    val relayout = applied != 0
                    dismiss()
                    return !(relayout && canCancel())
                }
            }
            PickerTap.EDITOR -> {
                if (sharing) {
                    native.scan(theatre)
                    if (native.trayTop() == null) {
                        if (arrival?.ready(ime, now) == true) {
                            dismiss()
                            return true
                        }
                        sharing = false
                        val next = reserve.takeOver(host.height - theatre.bottom)
                        val changed = applyMargin(next)
                        updateBackdrop()
                        if (changed && canCancel()) return false
                        relayoutCancels = 0
                        return true
                    }
                } else if (arrival?.ready(ime, now) == true) {
                    val relayout = applied != 0
                    dismiss()
                    return !(relayout && canCancel())
                }
            }
            else -> {
                if (sharing) {
                    native.scan(theatre)
                    if (native.trayTop() == null) {
                        dismiss()
                        return true
                    }
                }
            }
        }
        val changed = applyReserve()
        updateBackdrop()
        if (changed && canCancel()) return false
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
        if (backdropShown) {
            host.overlay.remove(backdrop)
            backdropShown = false
        }
        val params = host.layoutParams as? FrameLayout.LayoutParams
        if (applied != 0 && params != null && params.bottomMargin == base + applied) {
            params.bottomMargin = base
            host.layoutParams = params
        }
        applied = 0
        parent.removeView(body)
        onClose()
    }
}

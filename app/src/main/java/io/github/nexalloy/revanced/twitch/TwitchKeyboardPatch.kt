package io.github.nexalloy.revanced.twitch

import android.content.res.Configuration
import android.graphics.Rect
import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.view.View
import android.view.ViewTreeObserver
import android.view.WindowInsets
import io.github.nexalloy.hookMethod
import io.github.nexalloy.patch
import io.github.nexalloy.requireSignature

// Home fills the window before the theatre catches up. Keep the gap covered
// across focus loss, but never follow a player being dragged into mini mode.
internal class TheatreGap {
    private var armed = false
    var needsTimeout = false
        private set

    fun update(fullPortrait: Boolean, editing: Boolean, ime: Boolean, gap: Int): Boolean {
        armed = fullPortrait && gap > 0 && (armed || (ime && editing))
        needsTimeout = armed && (!ime || !editing)
        return armed
    }

    fun clear() {
        armed = false
        needsTimeout = false
    }
}

private class ChatBackdrop(
    private val input: View,
    private val draggable: View,
    private val theatre: View,
    private val host: View,
    color: Int,
) : ViewTreeObserver.OnGlobalLayoutListener, View.OnAttachStateChangeListener {
    private val cover = ColorDrawable(color)
    private val gap = TheatreGap()
    private val frame = Rect()
    private var visible = false
    private var pending = false
    private val expiry = Runnable { hide() }

    fun start() {
        input.addOnAttachStateChangeListener(this)
        input.viewTreeObserver.addOnGlobalLayoutListener(this)
        onGlobalLayout()
    }

    private fun hide() {
        gap.clear()
        if (visible) host.overlay.remove(cover)
        if (pending) host.removeCallbacks(expiry)
        pending = false
        visible = false
    }

    private fun imeVisible(): Boolean {
        if (Build.VERSION.SDK_INT >= 30) return host.rootWindowInsets?.isVisible(WindowInsets.Type.ime()) == true
        host.getWindowVisibleDisplayFrame(frame)
        return host.rootView.height - frame.bottom > 100 * host.resources.displayMetrics.density
    }

    override fun onGlobalLayout() {
        if (!visible && !input.isFocused) return
        val full = host.resources.configuration.orientation == Configuration.ORIENTATION_PORTRAIT &&
            theatre.isShown && theatre.parent === host && theatre.width == host.width &&
            theatre.left == 0 && theatre.matrix.isIdentity && theatre.alpha == 1f &&
            draggable.isShown && draggable.width == host.width && draggable.left == 0 && draggable.top == 0 &&
            draggable.bottom == theatre.height && draggable.matrix.isIdentity
        if (!gap.update(full, input.isFocused && input.isShown, imeVisible(), host.height - theatre.bottom)) {
            hide()
            return
        }
        cover.setBounds(0, theatre.bottom, host.width, host.height)
        if (!visible) host.overlay.add(cover)
        visible = true
        if (pending != gap.needsTimeout) {
            pending = gap.needsTimeout
            if (pending) host.postDelayed(expiry, 750) else host.removeCallbacks(expiry)
        }
    }

    override fun onViewDetachedFromWindow(v: View) {
        hide()
        v.viewTreeObserver.removeOnGlobalLayoutListener(this)
        v.removeOnAttachStateChangeListener(this)
    }

    override fun onViewAttachedToWindow(v: View) = Unit
}

internal val TwitchFixKeyboardFlash = patch(
    "Fix Home flash when hiding keyboard",
    "Cover the gap below portrait chat while the keyboard closes.",
    use = true, prewarmDexKit = false, supportedVersions = setOf(TWITCH_322),
) {
    fun id(name: String) = appContext.resources.getIdentifier(name, "id", TWITCH_PACKAGE).also { check(it != 0) }
    val draggableId = id("rn_theatre_draggable")
    val theatreId = id("rn_theatre_container")
    val hostId = id("fullscreen_layout")
    @Suppress("DEPRECATION")
    val prefs = android.preference.PreferenceManager.getDefaultSharedPreferences(appContext)
    val attach = classLoader.loadClass(EMOTE_INPUT_VIEW).getDeclaredMethod("onAttachedToWindow")
        .requireSignature(returns = Void.TYPE, static = false)
    attach.hookMethod {
        after { param ->
            if (param.hasThrowable()) return@after
            val input = param.thisObject as View
            var draggable = input
            while (draggable.id != draggableId) draggable = draggable.parent as? View ?: return@after
            val theatre = draggable.parent as? View ?: return@after
            val host = theatre.parent as? View ?: return@after
            if (theatre.id != theatreId || host.id != hostId) return@after
            val light = isLightHomeTheme(prefs.getString("user_theme", "SYSTEM_DEFAULT"), host.resources.configuration.uiMode)
            ChatBackdrop(input, draggable, theatre, host, if (light) 0xfff7f7f8.toInt() else 0xff0e0e10.toInt()).start()
        }
    }
}

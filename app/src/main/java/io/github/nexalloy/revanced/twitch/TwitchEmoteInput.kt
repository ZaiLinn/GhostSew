package io.github.nexalloy.revanced.twitch

import android.app.Activity
import android.content.ContextWrapper
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Rect
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.BaseInputConnection
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupWindow
import io.github.nexalloy.hookMethod
import java.lang.ref.WeakReference
import java.util.WeakHashMap
import kotlin.math.roundToInt

internal const val EMOTE_INPUT_VIEW = "com.twitchrn.emoteinput.TwitchEmoteInputView"

internal data class EmoteQuery(val start: Int, val end: Int, val prefix: String) {
    fun replacement(name: String, length: Int) = if (end == length) "$name " else name
}

internal fun emoteQuery(text: CharSequence, cursor: Int): EmoteQuery? {
    if (cursor !in 1..text.length || text[0] == '/' || text[cursor - 1].isWhitespace()) return null
    var start = cursor
    while (start > 0 && !text[start - 1].isWhitespace()) start--
    if (text[start] in "@/:#" || cursor - start > 100) return null
    var end = cursor
    while (end < text.length && !text[end].isWhitespace()) end++
    return EmoteQuery(start, end, text.subSequence(start, cursor).toString())
}

// EditText can replay a cached text block containing the preview bitmap even after
// invalidate(). Use the drawable's software frame callbacks only for animated drafts.
internal class ComposerLayers<T : Any> {
    private val previous = WeakHashMap<T, Int>()

    fun update(input: T, current: Int, runs: List<EmoteRun>): Int? {
        if (runs.any { run -> run.layers.any { it.isAnimated } }) {
            if (current == View.LAYER_TYPE_SOFTWARE) return null
            previous[input] = current
            return View.LAYER_TYPE_SOFTWARE
        }
        return previous.remove(input)?.takeIf { current == View.LAYER_TYPE_SOFTWARE }
    }
}

internal fun installEmoteInput(loader: ClassLoader, emotes: TwitchEmotes, thumbs: EmoteThumbnails): () -> Unit {
    val view = loader.loadClass(EMOTE_INPUT_VIEW).asSubclass(EditText::class.java)
    val main = Handler(Looper.getMainLooper())
    val layers = ComposerLayers<EditText>()
    fun updateLayer(input: EditText, runs: List<EmoteRun>) {
        layers.update(input, input.layerType, runs)?.let { input.setLayerType(it, null) }
    }
    var active = WeakReference<EditText>(null)
    var popup: PopupWindow? = null
    var picker: TwitchEmotePicker? = null
    var handoff: NativeTrayHandoff? = null
    fun stopHandoff() {
        handoff?.finish()
        handoff = null
    }
    val editors = WeakHashMap<EditText, Boolean>()
    val backdrops = WeakHashMap<EditText, PortraitTheatreBackdrop>()
    var openGrid: (EditText) -> Unit = {}
    // Allow a real host gesture to finish at its original coordinates before
    // releasing the panel. Never close a picker opened by that UP.
    val landing = loader.loadClass(VIEWER_LANDING)
    run {
        val gesture = PickerGesture<TwitchEmotePicker>()
        var grid: EditText? = null
        var tap = PickerTap.OUTSIDE
        val hit = Rect()
        fun onGrid(input: EditText, event: MotionEvent): Boolean {
            if (!input.isShown || !input.isEnabled || !input.getGlobalVisibleRect(hit) ||
                !hit.contains(event.x.toInt(), event.y.toInt())) return false
            return if (input.layoutDirection == View.LAYOUT_DIRECTION_RTL) event.x <= hit.left + input.compoundPaddingLeft
                else event.x >= hit.right - input.compoundPaddingRight
        }
        landing.getMethod("dispatchTouchEvent", MotionEvent::class.java).hookMethod {
            before { param ->
                if (!landing.isInstance(param.thisObject)) return@before
                val event = param.args[0] as MotionEvent
                if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                    val activity = param.thisObject as Activity
                    val x = event.x.toInt()
                    val y = event.y.toInt()
                    val editor = editors.keys.firstOrNull {
                        it.rootView === activity.window.decorView && it.isShown && it.getGlobalVisibleRect(hit)
                    }
                    // Consume the grid gesture before React Native can interpret it
                    // as a tap on the text field and request the software keyboard.
                    grid = editor?.takeIf { onGrid(it, event) }
                    val touched = picker?.takeIf { it.input.rootView === activity.window.decorView }
                    tap = touched?.tap(x, y) ?: PickerTap.OUTSIDE
                    gesture.begin(touched?.takeUnless { tap == PickerTap.PANEL },
                        tap == PickerTap.NATIVE && touched?.sharesTray() == true)
                    // Capture before Twitch receives DOWN. Focusing the editor or
                    // toggling the native tray can start resizing before UP arrives.
                    if (editor != null && touched == null && grid == null) {
                        stopHandoff()
                        handoff = NativeTrayHandoff.begin(editor, hit.contains(x, y), x, y)
                    }
                }
                if (grid != null || gesture.consume) param.result = true
            }
            after { param ->
                if (!landing.isInstance(param.thisObject)) return@after
                val event = param.args[0] as MotionEvent
                if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) {
                    val target = grid
                    grid = null
                    if (event.actionMasked == MotionEvent.ACTION_CANCEL) {
                        stopHandoff()
                    } else {
                        handoff?.confirmUp(event.x.toInt(), event.y.toInt())
                    }
                    val close = gesture.finish(picker, event.actionMasked == MotionEvent.ACTION_CANCEL)
                    if (target != null) {
                        if (event.actionMasked == MotionEvent.ACTION_UP && onGrid(target, event)) openGrid(target)
                    } else if (close) picker?.outside(tap)
                }
            }
        }
    }
    fun ownPanel(activity: Any): TwitchEmotePicker? = picker?.takeIf {
        landing.isInstance(activity) && it.input.rootView === (activity as Activity).window.decorView && !it.sharesTray()
    }
    // Consume the complete legacy key sequence, including repeats. Newer
    // gesture navigation also has a window-scoped callback on the surface.
    val back = PickerGesture<TwitchEmotePicker>()
    landing.getMethod("dispatchKeyEvent", KeyEvent::class.java).hookMethod {
        before { param ->
            if (!landing.isInstance(param.thisObject)) return@before
            val event = param.args[0] as KeyEvent
            if (event.keyCode != KeyEvent.KEYCODE_BACK) return@before
            if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                stopHandoff()
                back.begin(ownPanel(param.thisObject), true)
            }
            if (!back.consume) {
                if (event.action == KeyEvent.ACTION_UP && !event.isCanceled) {
                    val shared = picker?.takeIf {
                        it.input.rootView === (param.thisObject as Activity).window.decorView && it.sharesTray()
                    }
                    if (shared != null) main.post { if (picker === shared) shared.dismiss() }
                }
                return@before
            }
            param.result = true
            if (event.action == KeyEvent.ACTION_UP && back.finish(picker, event.isCanceled)) picker?.dismiss()
        }
    }
    landing.getMethod("onBackPressed").hookMethod {
        before { param ->
            val panel = ownPanel(param.thisObject)
            if (panel == null) {
                val shared = picker?.takeIf {
                    landing.isInstance(param.thisObject) &&
                        it.input.rootView === (param.thisObject as Activity).window.decorView && it.sharesTray()
                }
                if (shared != null) main.post { if (picker === shared) shared.dismiss() }
                return@before
            }
            stopHandoff()
            param.result = null
            panel.dismiss()
        }
    }
    fun dismiss() {
        popup?.dismiss()
        popup = null
    }
    fun preview(input: EditText, includeComposing: Boolean = false) {
        val draft = input.text
        val compStart = if (includeComposing) -1 else BaseInputConnection.getComposingSpanStart(draft)
        val compEnd = if (compStart >= 0) BaseInputConnection.getComposingSpanEnd(draft) else -1
        val body = draft.toString()
        val matches = emotes.draftEmotes(body)
        val runs = mutableListOf<EmoteRun>()
        if (matches.isNotEmpty()) {
            for (word in emoteWords.findAll(body)) {
                val emote = matches[word.value] ?: continue
                val start = word.range.first
                val end = word.range.last + 1
                if (compStart >= 0 && start < compEnd && end > compStart) continue
                if (draft.getSpans(start, end, android.text.style.ReplacementSpan::class.java)
                        .any { it !is ChatEmoteSpan }) continue
                runs.appendEmote(body, start, end, emote)
            }
        }
        updateLayer(input, runs)
        applyRuns(draft, runs, EmoteSurface.INPUT)
        for (span in draft.getSpans(0, draft.length, ChatEmoteSpan::class.java)) span.bind(input, thumbs)
    }
    val update = Runnable {
        val input = active.get()
        dismiss()
        if (picker != null || input == null || !input.isAttachedToWindow || !input.isShown || !input.hasFocus() ||
            !input.hasWindowFocus() || input.selectionStart != input.selectionEnd
        ) return@Runnable
        val query = emoteQuery(input.text, input.selectionEnd) ?: return@Runnable
        val matches = emotes.suggestions(query.prefix)
        if (matches.isEmpty()) return@Runnable
        val token = input.text.subSequence(query.start, query.end).toString()
        if (matches.any { it.key == token }) {
            preview(input, includeComposing = true)
            return@Runnable
        }
        val context = input.context
        fun dp(value: Int) = (value * input.resources.displayMetrics.density).roundToInt()
        val dividerHeight = dp(1).coerceAtLeast(1)
        val barHeight = dp(50)
        val height = dividerHeight + barHeight
        val frame = Rect()
        input.getWindowVisibleDisplayFrame(frame)
        val location = IntArray(2)
        input.getLocationOnScreen(location)
        if (location[1] - frame.top < height) return@Runnable
        val dark = Color.luminance(input.currentTextColor) > 0.5f
        val colors = EmoteColors(dark)
        val rippleColor = ColorStateList.valueOf(if (dark) 0x33ffffff else 0x1f000000)
        val emoteHeight = dp(32)
        val pad = dp(4)
        val itemPad = dp(8)
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(pad, pad, pad, pad)
        }
        val counts = matches.groupingBy { it.key }.eachCount()
        for ((name, emote) in matches) {
            val label = if (counts[name] == 1) name else {
                val provider = if (emote.provider == EmoteProvider.SEVEN) "7TV" else emote.provider.name
                "$name, $provider · ${if (emote.global) "Global" else "Channel"}"
            }
            val emoteWidth = (emoteHeight * emote.ratio).roundToInt().coerceIn(dp(24), dp(128))
            val item = FrameLayout(context).apply {
                contentDescription = label
                background = RippleDrawable(rippleColor, null, ColorDrawable(Color.WHITE))
                setPadding(itemPad, 0, itemPad, 0)
                val icon = ImageView(context).apply { scaleType = ImageView.ScaleType.FIT_CENTER }
                val iconParams = FrameLayout.LayoutParams(emoteWidth, emoteHeight, Gravity.CENTER)
                addView(icon, iconParams)
                runCatching {
                    thumbs.bind(icon, emote, onLoaded = {
                        val updatedWidth = (emoteHeight * emote.ratio).roundToInt().coerceIn(dp(24), dp(128))
                        if (iconParams.width != updatedWidth) {
                            iconParams.width = updatedWidth
                            icon.requestLayout()
                        }
                    })
                }
                setOnClickListener {
                    dismiss()
                    val draft = input.text
                    if (input.selectionStart != input.selectionEnd || emoteQuery(draft, input.selectionEnd) != query ||
                        !input.hasFocus() || !input.isEnabled
                    ) return@setOnClickListener
                    val replacement = query.replacement(name, draft.length)
                    emotes.choose(emote)
                    input.beginBatchEdit()
                    try {
                        BaseInputConnection.removeComposingSpans(draft)
                        draft.replace(query.start, query.end, replacement)
                        emotes.remember(emote)
                        input.setSelection((query.start + name.length + 1).coerceAtMost(draft.length))
                    } finally {
                        input.endBatchEdit()
                    }
                }
                setOnLongClickListener { view ->
                    view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                    val activity = generateSequence(context) { (it as? ContextWrapper)?.baseContext }
                        .filterIsInstance<Activity>().firstOrNull() ?: return@setOnLongClickListener true
                    showDetails(activity, emote, null, thumbs, emotes)
                    true
                }
            }
            row.addView(item, ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT)
        }
        val scroll = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
            addView(row, ViewGroup.LayoutParams.WRAP_CONTENT, barHeight)
        }
        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(colors.surface)
            addView(View(context).apply { setBackgroundColor(colors.line) },
                ViewGroup.LayoutParams.MATCH_PARENT, dividerHeight)
            addView(scroll, ViewGroup.LayoutParams.MATCH_PARENT, barHeight)
        }
        val width = frame.width()
        if (width <= 0) return@Runnable
        val window = PopupWindow(container, width, height, false).apply {
            elevation = 0f
            isOutsideTouchable = true
            inputMethodMode = PopupWindow.INPUT_METHOD_NEEDED
        }
        try {
            window.showAsDropDown(input, frame.left - location[0], -height - input.height, Gravity.LEFT)
            popup = window
        } catch (_: WindowManager.BadTokenException) {
            window.dismiss()
        }
    }
    fun schedule(input: EditText) {
        if (!input.hasFocus() || !input.isAttachedToWindow) return
        active = WeakReference(input)
        main.removeCallbacks(update)
        main.postDelayed(update, 120)
    }
    fun clear(input: EditText) {
        if (active.get() !== input) return
        main.removeCallbacks(update)
        active.clear()
        dismiss()
    }
    // Let Twitch finish its native tokens first. The remaining spans are
    // visual only, so React Native and the IME still read the original codes.
    val applySpans = view.getDeclaredMethod("applyEmoteSpans", Boolean::class.javaPrimitiveType)
        .apply { isAccessible = true }
    val int = Int::class.javaPrimitiveType
    val onAttachedToWindow = view.getDeclaredMethod("onAttachedToWindow")
    val handleUserEdit = view.getDeclaredMethod("handleUserEdit")
    val onSelectionChanged = view.getDeclaredMethod("onSelectionChanged", int, int)
    val onFocusChanged = view.getDeclaredMethod("onFocusChanged", Boolean::class.javaPrimitiveType, int, Rect::class.java)
    val onDetachedFromWindow = view.getDeclaredMethod("onDetachedFromWindow")
    applySpans.hookMethod {
        after { preview(it.thisObject as EditText) }
    }
    openGrid = openGridTap@{ input ->
        dismiss()
        stopHandoff()
        if (picker != null) {
            picker?.dismiss()
            return@openGridTap
        }
        if (!input.isAttachedToWindow || !input.isShown) return@openGridTap
        val panel = TwitchEmotePicker(input, emotes, thumbs)
        picker = panel
        panel.show { if (picker === panel) picker = null }
    }
    onAttachedToWindow.hookMethod {
        after { param ->
            val input = param.thisObject as EditText
            if (input.length() > 0) preview(input)
            if (attachPickerButton(input) { openGrid(input) }) editors[input] = true
            if (backdrops[input] == null) {
                PortraitTheatreBackdrop.attach(input)?.let { backdrops[input] = it }
            }
        }
    }
    handleUserEdit.hookMethod {
        after { schedule(it.thisObject as EditText) }
    }
    onSelectionChanged.hookMethod {
        after { schedule(it.thisObject as EditText) }
    }
    onFocusChanged.hookMethod {
        after { if (it.args[0] == false) clear(it.thisObject as EditText) }
    }
    onDetachedFromWindow.hookMethod {
        before {
            val input = it.thisObject as EditText
            editors.remove(input)
            backdrops.remove(input)?.detach()
            if (handoff?.input === input) stopHandoff()
            if (picker?.input === input) {
                back.finish(null, true)
                picker?.dismiss()
            }
            val text = input.text
            for (span in text.getSpans(0, text.length, ChatEmoteSpan::class.java)) span.pause()
            updateLayer(input, emptyList())
            clear(input)
        }
    }
    return { main.post {
        picker?.refresh()
        val draft = picker?.input ?: active.get() ?: return@post
        if (draft.isAttachedToWindow && draft.length() > 0 &&
            BaseInputConnection.getComposingSpanStart(draft.text) < 0
        ) preview(draft)
        schedule(draft)
    } }
}

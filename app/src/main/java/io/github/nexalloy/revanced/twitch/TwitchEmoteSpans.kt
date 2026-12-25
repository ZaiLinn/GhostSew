package io.github.nexalloy.revanced.twitch

import android.content.res.AssetManager
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.drawable.Animatable
import android.graphics.drawable.Drawable
import android.os.Handler
import android.os.Looper
import android.text.Spannable
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ReplacementSpan
import android.view.View
import android.view.ViewTreeObserver
import android.widget.TextView
import io.github.nexalloy.hookMethod
import java.lang.ref.WeakReference
import java.util.WeakHashMap
import kotlin.math.roundToInt


// Match only known chat bodies, including messages which arrived before the
// catalogs. Store token fingerprints instead of retaining the chat or drafts.
internal class InlineEmotes(private val resolve: (String, String) -> ChatEmote?) {
    private class Message(val tokens: List<Int>) {
        val codes = mutableMapOf<String, ChatEmote>()
        var pendingSource: String? = null
    }
    private val rooms = LinkedHashMap<String, LinkedHashMap<Long, Message>>(4, 0.75f, true)

    private fun bodyKey(trimmed: String): Long =
        (trimmed.hashCode().toLong() shl 32) or (trimmed.length.toLong() and 0xffffffffL)

    private fun record(channel: String, body: String): Message {
        val messages = rooms.getOrPut(channel) { LinkedHashMap(256, 0.75f, true) }
        if (rooms.size > 4) rooms.remove(rooms.keys.first())
        val trimmed = body.trim()
        val key = bodyKey(trimmed)
        val entry = messages.getOrPut(key) { Message(emoteWords.findAll(trimmed).map { it.value.hashCode() }.toList()) }
        if (messages.size > 512) messages.remove(messages.keys.first())
        return entry
    }

    @Synchronized fun register(channel: String, body: String, emote: ChatEmote) {
        record(channel, body).codes[emote.name] = emote
    }

    @Synchronized fun pending(channel: String, body: String, source: String = channel) {
        record(channel, body).pendingSource = source
    }

    fun match(channel: String?, text: String, attachments: Boolean = false,
              onPending: (String) -> Unit = {}, apply: (Int, Int, ChatEmote) -> Unit): Boolean {
        if (channel == null || text.length !in 1..2304) return false
        if (synchronized(this) { rooms[channel] == null }) return false
        val starts = mutableListOf(0)
        // The row may have a timestamp, badges, reply header and sender, or just the body.
        for (i in 0 until minOf(512, text.lastIndex)) {
            if (text[i] == ':' && text[i + 1].isWhitespace()) starts.add(i + 2)
        }
        for (candidate in starts) {
            // Twitch 32.2 wraps the body in FSI/PDI, independently of the
            // username. Narrow the range instead of rewriting the Spanned text:
            // Android needs the original UTF-16 offsets, including badge spans.
            var start = candidate
            var end = text.length
            while (start < end && text[start].isWhitespace()) start++
            while (start < end && text[end - 1].isWhitespace()) end--
            if (end - start >= 2 && text[start] in '\u2066'..'\u2068' && text[end - 1] == '\u2069') {
                start++
                end--
            }
            if (start >= end) continue
            val body = text.substring(start, end)
            val key = bodyKey(body.trim())
            val exact = synchronized(this) { rooms[channel]?.get(key) }
            if (exact == null && !attachments) continue
            val parts = emoteWords.findAll(body).toList()
            if (parts.isEmpty()) continue
            val match = synchronized(this) {
                val messages = rooms[channel] ?: return false
                val entry = exact ?: messages.values.lastOrNull { msg ->
                    msg.tokens.size == parts.size && parts.indices.all { i ->
                        val code = parts[i].value
                        code == "0" || code == "\uFFFC" || code.hashCode() == msg.tokens[i]
                    }
                } ?: return@synchronized null
                entry.pendingSource to entry.codes.toMap()
            } ?: continue
            for (word in parts) {
                val emote = match.second[word.value] ?: match.first?.let { resolve(it, word.value) }
                if (emote != null) apply(start + word.range.first, start + word.range.last + 1, emote)
            }
            match.first?.let(onPending)
            return match.first != null
        }
        return false
    }
}

internal data class EmoteRun(
    val start: Int,
    val end: Int,
    val layers: List<ChatEmote>,
    val overlayPrevious: Boolean = false,
)

internal fun MutableList<EmoteRun>.appendEmote(
    text: CharSequence,
    start: Int,
    end: Int,
    emote: ChatEmote,
    overlayPrevious: Boolean = false,
) {
    val base = lastOrNull()
    if (emote.zeroWidth && base != null && (base.end until start).all { text[it].isWhitespace() }) {
        this[lastIndex] = EmoteRun(base.start, end, base.layers + emote, base.overlayPrevious)
    } else if (emote.zeroWidth && overlayPrevious) {
        var spanStart = start
        while (spanStart > 0 && text[spanStart - 1].isWhitespace()) spanStart--
        add(EmoteRun(spanStart, end, listOf(emote), overlayPrevious = true))
    } else add(EmoteRun(start, end, listOf(emote)))
}

private val emoteMainHandler = Handler(Looper.getMainLooper())
@Volatile internal var twitchEmoteHeightScale: Float = 1.85f

internal fun emoteHeightScale(surface: EmoteSurface, name: String, scale: Float): Float =
    if (surface == EmoteSurface.INPUT && name == "om") minOf(scale, 1.2f) else scale

internal class ChatEmoteSpan(
    val layers: List<ChatEmote>,
    val overlayPrevious: Boolean = false,
    val surface: EmoteSurface = EmoteSurface.CHAT,
) : ReplacementSpan(), Drawable.Callback {
    val emote get() = layers.first()
    private val heightScale get() = emoteHeightScale(surface, emote.name, twitchEmoteHeightScale)
    private var target = WeakReference<TextView>(null)
    private val slots = Array(layers.size) { EmoteDecodeSlot() }
    val bound: Boolean get() {
        val view = target.get() ?: return false
        return view.isAttachedToWindow &&
            (view.text as? Spanned)?.let { it.getSpanStart(this) >= 0 } == true
    }
    val destination = RectF()
    private val images = arrayOfNulls<Drawable>(layers.size)
    private var measured = emote.ratio
    private var playback: EmoteThumbnails? = null

    fun bind(view: TextView, thumbs: EmoteThumbnails) {
        if (target.get() === view || !view.isAttachedToWindow) return
        if (target.get() != null) pause()
        target = WeakReference(view)
        playback = thumbs
        for (layer in layers.indices) {
            if (images[layer] == null || (layers[layer].isAnimated && images[layer] !is Animatable)) {
                thumbs.bind(this, layer, slots[layer])
            }
        }
    }

    fun pause() {
        target.clear()
        for (slot in slots) slot.cancel()
        for (image in images) playback?.stop(image)
        playback = null
    }

    fun release() {
        pause()
        for (image in images) image?.callback = null
        images.fill(null)
    }

    fun display(layer: Int, image: Drawable) {
        val view = target.get() ?: return
        playback?.stop(images[layer])
        images[layer] = image
        image.callback = this
        // Start the decoded animation immediately, even if the editor already drew its poster.
        if (surface == EmoteSurface.INPUT && view.isShown) playback?.play(image, surface)
        if (layer == 0 && measured != emote.ratio) {
            // TextView normally freezes Spanned strings. Rebuild its layout
            // after BTTV supplies dimensions without resetting editor selection.
            view.post {
                val text = view.text as? Spanned ?: return@post
                val start = text.getSpanStart(this)
                if (start < 0 || measured == emote.ratio) return@post
                if (text is android.text.Editable) {
                    val end = text.getSpanEnd(this)
                    val flags = text.getSpanFlags(this)
                    text.removeSpan(this)
                    text.setSpan(this, start, end, flags)
                } else view.setText(SpannableString(text), TextView.BufferType.SPANNABLE)
                view.requestLayout()
            }
        }
        view.invalidate()
    }

    override fun invalidateDrawable(who: Drawable) {
        val view = target.get()
        if (view == null || !view.isShown || (view.text as? Spanned)?.getSpanStart(this) == -1) {
            playback?.stop(who)
        } else view.invalidate()
    }

    override fun scheduleDrawable(who: Drawable, what: Runnable, whenMillis: Long) {
        (target.get()?.handler ?: emoteMainHandler).postAtTime(what, who, whenMillis)
    }
    override fun unscheduleDrawable(who: Drawable, what: Runnable) {
        (target.get()?.handler ?: emoteMainHandler).removeCallbacks(what, who)
    }

    override fun getSize(paint: Paint, text: CharSequence, start: Int, end: Int, fm: Paint.FontMetricsInt?): Int {
        val height = (paint.textSize * heightScale).roundToInt()
        if (fm != null) {
            fm.ascent = minOf(fm.ascent, fm.descent - height)
            fm.top = minOf(fm.top, fm.ascent)
        }
        measured = emote.ratio
        return if (overlayPrevious) 0 else (height * measured).roundToInt()
    }

    override fun draw(canvas: Canvas, text: CharSequence, start: Int, end: Int, x: Float,
                      top: Int, y: Int, bottom: Int, paint: Paint) {
        val height = minOf(paint.textSize * heightScale, (bottom - top).toFloat())
        val width = if (overlayPrevious) height else height * measured
        val drawX = if (overlayPrevious) (x - width).coerceAtLeast(0f) else x
        if (images.first() == null) {
            if (overlayPrevious) return
            canvas.save()
            canvas.clipRect(drawX, top.toFloat(), drawX + width, bottom.toFloat())
            canvas.drawText(text, start, end, drawX, y.toFloat(), paint)
            canvas.restore()
            return
        }
        val cy = (top + bottom) / 2f
        val cx = drawX + width / 2f
        destination.set(drawX, cy - height / 2, drawX + width, cy + height / 2)
        for (image in images) {
            if (image == null) continue
            val scale = minOf(width / image.intrinsicWidth.coerceAtLeast(1), height / image.intrinsicHeight.coerceAtLeast(1))
            val w = image.intrinsicWidth * scale / 2
            val h = image.intrinsicHeight * scale / 2
            image.setBounds((cx - w).roundToInt(), (cy - h).roundToInt(), (cx + w).roundToInt(), (cy + h).roundToInt())
            if (image is Animatable && !image.isRunning) playback?.play(image, surface)
            image.draw(canvas)
        }
    }
}

internal fun applyRuns(text: Spannable, runs: List<EmoteRun>, surface: EmoteSurface): Boolean {
    val existing = text.getSpans(0, text.length, ChatEmoteSpan::class.java)
    val keep = mutableSetOf<ChatEmoteSpan>()
    for (run in runs) {
        val span = existing.firstOrNull { text.getSpanStart(it) == run.start && text.getSpanEnd(it) == run.end &&
            it.surface == surface && it.layers == run.layers && it.overlayPrevious == run.overlayPrevious }
        if (span != null) keep.add(span)
    }
    var changed = false
    for (span in existing) if (span !in keep) {
        span.release()
        text.removeSpan(span)
        changed = true
    }
    for (run in runs) {
        if (text.getSpans(run.start, run.end, ReplacementSpan::class.java).isEmpty()) {
            text.setSpan(ChatEmoteSpan(run.layers, run.overlayPrevious, surface), run.start, run.end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            changed = true
        }
    }
    return changed
}

internal fun installInlineEmotes(loader: ClassLoader, emotes: TwitchEmotes, thumbs: EmoteThumbnails): (String) -> Unit {
    val layout = loader.loadClass("qu30").getDeclaredMethod("g", AssetManager::class.java,
        loader.loadClass("wko"), loader.loadClass("iaw"), IntArray::class.java)
    val view = loader.loadClass("caw")
    val update = loader.loadClass("baw")
    val field = update.getDeclaredField("a").apply { isAccessible = true }
    data class PendingRow(val channel: String, val source: String)
    val pending = WeakHashMap<TextView, PendingRow>()
    val main = Handler(Looper.getMainLooper())

    fun hasPrecedingNativeEmote(text: Spanned, start: Int): Boolean {
        var prev = start
        while (prev > 0 && text[prev - 1].isWhitespace()) prev--
        if (prev <= 0) return false
        return text.getSpans(prev - 1, prev, ReplacementSpan::class.java).any { it !is ChatEmoteSpan }
    }

    fun render(text: Spannable, onPending: (String) -> Unit = {}): Boolean {
        if (text.length !in 1..2304 || emotes.inputRoom == null) return false
        val runs = mutableListOf<EmoteRun>()
        val attachments = text.nextSpanTransition(-1, text.length, ReplacementSpan::class.java) < text.length
        emotes.inline.match(emotes.inputRoom, text.toString(), attachments, onPending) { start, end, emote ->
            val overlayNative = emote.zeroWidth && attachments && hasPrecedingNativeEmote(text, start)
            runs.appendEmote(text, start, end, emote, overlayPrevious = overlayNative)
        }
        if (runs.isEmpty()) return false
        return applyRuns(text, runs, EmoteSurface.CHAT)
    }
    // Fabric can keep clipped rows attached while scrolling. Check once per
    // row before drawing, including translation-only scrolls and relayouts.
    // Share one OnPreDrawListener per root view across all mounted emote rows
    // instead of registering a separate listener on every chat message row.
    class RootPlaybackTracker(private val root: View) : ViewTreeObserver.OnPreDrawListener {
        val rows = WeakHashMap<Any, (Rect) -> Unit>()
        private val bounds = Rect()
        private var observed: ViewTreeObserver? = null

        fun add(key: Any, update: (Rect) -> Unit) {
            rows[key] = update
            val observer = root.viewTreeObserver
            if (observer.isAlive && observed !== observer) {
                observed?.takeIf { it.isAlive }?.removeOnPreDrawListener(this)
                observer.addOnPreDrawListener(this)
                observed = observer
            }
        }

        fun remove(key: Any): Boolean {
            rows.remove(key)
            if (rows.isEmpty()) {
                observed?.takeIf { it.isAlive }?.removeOnPreDrawListener(this)
                observed = null
                return true
            }
            return false
        }

        override fun onPreDraw(): Boolean {
            if (rows.isEmpty()) {
                observed?.takeIf { it.isAlive }?.removeOnPreDrawListener(this)
                observed = null
                return true
            }
            val snapshot = rows.values.toList()
            for (update in snapshot) update(bounds)
            return true
        }
    }

    val trackers = WeakHashMap<View, RootPlaybackTracker>()
    fun registerRow(root: View, key: Any, update: (Rect) -> Unit) {
        trackers.getOrPut(root) { RootPlaybackTracker(root) }.add(key, update)
    }
    fun unregisterRow(root: View, key: Any) {
        val tracker = trackers[root] ?: return
        if (tracker.remove(key)) trackers.remove(root)
    }

    class RowPlayback(target: TextView, val spans: Array<ChatEmoteSpan>) :
        View.OnAttachStateChangeListener {
        private val row = WeakReference(target)
        private var visible = false
        private var registeredRoot: WeakReference<View>? = null
        private val checkVisibility: (Rect) -> Unit = { bounds -> updateVisibility(bounds) }

        private fun updateVisibility(bounds: Rect) {
            val host = row.get() ?: return
            val showing = host.windowVisibility == View.VISIBLE && host.isShown &&
                host.getLocalVisibleRect(bounds) && !bounds.isEmpty
            if (visible != showing) {
                visible = showing
                if (showing) {
                    for (span in spans) span.bind(host, thumbs)
                    host.invalidate()
                } else {
                    for (span in spans) span.pause()
                }
            }
        }

        override fun onViewAttachedToWindow(view: View) {
            val root = view.rootView ?: return
            if (registeredRoot?.get() === root) return
            registeredRoot?.get()?.let { unregisterRow(it, this) }
            registeredRoot = WeakReference(root)
            registerRow(root, this, checkVisibility)
        }

        override fun onViewDetachedFromWindow(view: View) {
            registeredRoot?.get()?.let { unregisterRow(it, this) }
            registeredRoot = null
            visible = false
            for (span in spans) span.pause()
        }
    }
    val rows = WeakHashMap<TextView, RowPlayback>()
    fun releaseRow(target: TextView) {
        val playback = rows.remove(target) ?: return
        target.removeOnAttachStateChangeListener(playback)
        if (target.isAttachedToWindow) playback.onViewDetachedFromWindow(target)
        for (span in playback.spans) span.release()
    }

    // Fabric can return the very same measured Spannable for identical messages.
    // Treat it as a template only. Each mounted row owns its drawable callbacks.
    fun mount(target: TextView, text: Spanned, refresh: Boolean = false) {
        val spans = text.getSpans(0, text.length, ChatEmoteSpan::class.java)
        if (spans.isEmpty() && !refresh) return
        val mounted = SpannableString(text)
        for (span in spans) {
            mounted.removeSpan(span)
            mounted.setSpan(ChatEmoteSpan(span.layers, span.overlayPrevious), text.getSpanStart(span), text.getSpanEnd(span),
                text.getSpanFlags(span))
        }
        if (refresh) releaseRow(target)
        target.setText(mounted, TextView.BufferType.SPANNABLE)
        if (spans.isEmpty()) return
        val playback = RowPlayback(target, mounted.getSpans(0, mounted.length, ChatEmoteSpan::class.java))
        rows[target] = playback
        target.addOnAttachStateChangeListener(playback)
        if (target.isAttachedToWindow) playback.onViewAttachedToWindow(target)
    }
    view.getDeclaredMethod("setText", update).hookMethod {
        before { param ->
            val target = param.thisObject as TextView
            pending.remove(target)
            releaseRow(target)
            val text = field.get(param.args[0]) as? Spannable ?: return@before
            val room = emotes.inputRoom ?: return@before
            // A source can finish between background measurement and mounting.
            render(text) { source ->
                if (emotes.loading(source)) pending[target] = PendingRow(room, source)
            }
        }
        after { param ->
            val target = param.thisObject as TextView
            (target.text as? Spanned)?.let { mount(target, it) }
        }
    }
    // Reserve the full width before Fabric measures the row.
    layout.hookMethod {
        after { param -> (param.result as? Spannable)?.let { render(it) } }
    }
    loader.loadClass("com.facebook.react.modules.websocket.WebSocketModule")
        .getDeclaredMethod("send", String::class.java, Double::class.javaPrimitiveType).hookMethod {
            before { param -> emotes.outgoing(param.args[0] as? String ?: return@before) }
        }
    emotes.inlineEnabled = true
    return { room ->
        main.post {
            for ((target, row) in pending.toMap()) {
                if (row.channel != emotes.inputRoom) {
                    pending.remove(target)
                    continue
                }
                if (room.isNotEmpty() && room != row.source) continue
                val text = SpannableString(target.text)
                if (render(text)) {
                    mount(target, text, refresh = true)
                }
                if (!emotes.loading(row.source)) pending.remove(target)
            }
        }
    }
}

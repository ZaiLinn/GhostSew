package io.github.nexalloy.revanced.twitch

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.drawable.Animatable
import android.graphics.drawable.AnimatedImageDrawable
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.os.Build
import android.view.View
import java.nio.ByteBuffer
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import android.widget.ImageView
import java.io.File
import java.lang.ref.WeakReference
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

internal const val TWITCH_PREF_ANIMATION_LIMIT = "twitch_emote_animation_limit"

internal const val TWITCH_ANIMATION_DEFAULT = "all"

internal fun chatAnimationLimit(value: String): Int? = value.toIntOrNull()?.coerceIn(0, 32)

internal enum class EmoteSurface { CHAT, INPUT, PANEL }

// Main thread only. A drawable must not keep a recycled host row alive.
internal class AnimationBudget<T : Any>(private val limit: Int?) {
    private val playing = java.util.WeakHashMap<T, Boolean>()
    private var decoding = 0

    fun beginDecode(surface: EmoteSurface): Boolean {
        if (limit == null || surface != EmoteSurface.CHAT) return true
        if (playing.size + decoding >= limit) return false
        decoding++
        return true
    }

    fun endDecode(surface: EmoteSurface) {
        if (limit != null && surface == EmoteSurface.CHAT) decoding--
    }

    fun acquire(owner: T, surface: EmoteSurface): Boolean {
        if (limit == null || surface != EmoteSurface.CHAT) return true
        if (owner in playing) return true
        if (playing.size >= limit) return false
        playing[owner] = true
        return true
    }

    fun release(owner: T) { playing.remove(owner) }
}

// Identity only. A failed candidate must not keep the bitmap or bytes alive.
internal class EmoteAssetVersion(val fromDisk: Boolean) {
    fun needsRefresh(current: EmoteAssetVersion?): Boolean =
        current == null || current === this || current.fromDisk
}

/** Shared by picker, suggestions and detail cards. The main thread owns the queue and bindings. */
internal class EmoteThumbnails(cache: File, animationLimit: Int?) {
    private val budget = AnimationBudget<Animatable>(animationLimit)

    fun play(image: Drawable?, surface: EmoteSurface) {
        if (image is Animatable && !image.isRunning && budget.acquire(image, surface)) image.start()
    }

    fun stop(image: Drawable?) {
        if (image is Animatable) {
            budget.release(image)
            image.stop()
        }
    }

    private companion object {
        const val MAX_BYTES = 8 * 1024 * 1024
        val RETRY_DELAYS = longArrayOf(1000, 4000, 15000)
    }
    private val directory = File(cache, "nexalloy-emote-thumbs")
    private class Asset(val first: Bitmap, val animation: ByteArray?, val version: EmoteAssetVersion)
    private val memory = object : LruCache<String, Asset>(12 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Asset) = value.first.allocationByteCount + (value.animation?.size ?: 0)
    }
    private val main = Handler(Looper.getMainLooper())
    private val workers = Executors.newFixedThreadPool(6)
    private val decoders = Executors.newFixedThreadPool(EmoteDecodeQueue.WORKERS)
    private val decodeQueue = EmoteDecodeQueue()
    private class Binding(val visible: () -> Boolean, val refresh: Boolean, val display: (Asset?) -> Unit)
    private val waiting = mutableMapOf<String, MutableList<Binding>>()
    private val pending = ArrayDeque<String>()
    private var active = 0
    private var writes = 0

    private val warming = mutableSetOf<String>()

    // Only warm the first four rows of the default tab, never an entire channel.
    fun warm(urls: List<String>) {
        main.post {
            warming.retainAll(urls.toSet())
            for (url in urls) {
                if (memory.get(url) != null || url in waiting) continue
                warming.add(url)
                waiting[url] = mutableListOf()
                pending.addLast(url)
            }
            drain()
        }
    }

    // Only module-owned ImageViews are bound. Invalidate pending callbacks on every reuse.
    fun unbind(icon: ImageView) {
        val listener = icon.tag as? View.OnAttachStateChangeListener ?: return
        icon.removeOnAttachStateChangeListener(listener)
        listener.onViewDetachedFromWindow(icon)
        icon.tag = null
        icon.setImageDrawable(null)
    }

    fun bind(icon: ImageView, emote: ChatEmote, preservePreview: Boolean = false, onLoaded: (() -> Unit)? = null) {
        // ListView also asks for rows just to measure them. Only a mounted
        // image should allocate a decoder or occupy a download slot.
        unbind(icon)
        val target = WeakReference(icon)
        val playback = object : View.OnAttachStateChangeListener {
            private val slot = EmoteDecodeSlot()
            private var complete = false
            override fun onViewAttachedToWindow(view: View) {
                if (complete) {
                    play((view as ImageView).drawable, EmoteSurface.PANEL)
                    return
                }
                val request = slot.generation
                load(emote, EmoteSurface.PANEL, slot, { request == slot.generation && target.get()?.isAttachedToWindow == true }) { drawable ->
                    val current = target.get() ?: return@load
                    if (drawable == null) return@load
                    current.setImageDrawable(drawable)
                    complete = drawable is Animatable || !emote.isAnimated
                    onLoaded?.invoke()
                    play(drawable, EmoteSurface.PANEL)
                }
            }
            override fun onViewDetachedFromWindow(view: View) {
                slot.cancel()
                stop((view as ImageView).drawable)
            }
        }
        if (!preservePreview) icon.setImageDrawable(null)
        icon.tag = playback
        icon.addOnAttachStateChangeListener(playback)
        if (icon.isAttachedToWindow) playback.onViewAttachedToWindow(icon)
    }

    fun bind(span: ChatEmoteSpan, layer: Int, slot: EmoteDecodeSlot) {
        val target = WeakReference(span)
        val generation = slot.generation
        load(span.layers[layer], span.surface, slot, { generation == slot.generation && target.get()?.bound == true }) { drawable ->
            if (drawable != null) target.get()?.display(layer, drawable)
        }
    }

    // Cache the source data, never a running drawable. Every layer gets its own
    // decoder and playback clock even when several layers share one download.
    private fun load(
        emote: ChatEmote, surface: EmoteSurface, slot: EmoteDecodeSlot,
        visible: () -> Boolean, display: (Drawable?) -> Unit,
    ) {
        val generation = slot.generation
        val urls = emote.playbackUrls()
        val failed = arrayOfNulls<EmoteAssetVersion>(urls.size)
        var previewed = false
        fun fetch(index: Int, retry: Int) {
            if (!visible()) return
            if (index >= urls.size) {
                if (retry < RETRY_DELAYS.size) {
                    main.postDelayed({ if (visible()) fetch(0, retry + 1) }, RETRY_DELAYS[retry])
                } else if (!previewed) display(null)
                return
            }
            val url = urls[index]
            val cached = memory.get(url)
            val refresh = failed[index]?.needsRefresh(cached?.version) == true
            val binding = Binding(visible, refresh) { asset ->
                if (asset == null) {
                    fetch(index + 1, retry)
                    return@Binding
                }
                emote.measure(asset.first.width, asset.first.height)
                if (!previewed) {
                    previewed = true
                    display(BitmapDrawable(android.content.res.Resources.getSystem(), asset.first))
                }
                if (!emote.isAnimated || Build.VERSION.SDK_INT < 28) return@Binding
                val version = asset.version
                val bytes = asset.animation
                if (bytes == null) {
                    failed[index] = version
                    fetch(index + 1, retry)
                    return@Binding
                }
                // Do not pin evicted cache entries while waiting for a worker.
                val sourceBytes = WeakReference(bytes)
                val retryDecode = { fetch(index, retry) }
                decodeQueue.submit(slot, visible, retryDecode) {
                    val data = sourceBytes.get()
                    if (data == null) {
                        retryDecode()
                        return@submit false
                    }
                    if (!budget.beginDecode(surface)) return@submit false
                    decoders.execute {
                        // A row can leave the viewport between dispatch and worker startup.
                        val animated = if (slot.generation != generation) null else runCatching {
                            val source = ImageDecoder.createSource(ByteBuffer.wrap(data))
                            ImageDecoder.decodeDrawable(source) as? AnimatedImageDrawable
                        }.getOrNull()
                        main.post {
                            budget.endDecode(surface)
                            try {
                                if (!visible()) return@post
                                if (animated == null) {
                                    failed[index] = version
                                    fetch(index + 1, retry)
                                } else {
                                    animated.repeatCount = AnimatedImageDrawable.REPEAT_INFINITE
                                    display(animated)
                                }
                            } finally {
                                decodeQueue.complete()
                            }
                        }
                    }
                    true
                }
            }
            if (cached != null && !refresh) binding.display(cached) else request(url, binding)
        }
        fetch(0, 0)
    }

    private fun request(url: String, binding: Binding) {
        if (url in warming && pending.remove(url)) pending.addFirst(url)
        waiting.getOrPut(url) {
            pending.addFirst(url)
            mutableListOf()
        }.add(binding)
        drain()
    }

    private fun drain() {
        while (active < 6 && pending.isNotEmpty()) {
            // Reserve workers for visible chat and keyboard images.
            if (active >= 3 && pending.first() in warming && waiting[pending.first()].isNullOrEmpty()) return
            val url = pending.removeFirst()
            // Skip queued requests whose rows have gone away.
            if (!warming.remove(url) && waiting[url]?.none { it.visible() } == true) {
                waiting.remove(url)
                continue
            }
            val refresh = waiting[url]?.any { it.refresh && it.visible() } == true
            active++
            workers.execute {
                val image = runCatching { readBytes(url, refresh)?.second }.getOrNull()
                main.post {
                    active--
                    if (image != null) memory.put(url, image)
                    waiting.remove(url)?.forEach { binding ->
                        if (!binding.visible()) return@forEach
                        // A retry can join an ordinary disk read already in flight.
                        if (binding.refresh && image?.version?.fromDisk == true) request(url, binding)
                        else binding.display(image)
                    }
                    drain()
                }
            }
        }
    }

    private fun isAnimatedContainer(data: ByteArray, mime: String?): Boolean {
        if (mime == "image/gif") return true
        if (mime != "image/webp" || data.size < 21) return false
        // Animated WebP uses an extended VP8X chunk with the animation flag (bit 1) at byte 20.
        return data[12] == 'V'.code.toByte() && data[13] == 'P'.code.toByte() &&
            data[14] == '8'.code.toByte() && data[15] == 'X'.code.toByte() &&
            (data[20].toInt() and 0x02) != 0
    }

    private fun decode(data: ByteArray, fromDisk: Boolean): Asset? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(data, 0, data.size, bounds)
        if (bounds.outWidth !in 1..1024 || bounds.outHeight !in 1..1024) return null
        val image = BitmapFactory.decodeByteArray(data, 0, data.size) ?: return null
        val animated = isAnimatedContainer(data, bounds.outMimeType)
        return Asset(image, if (animated) data else null, EmoteAssetVersion(fromDisk))
    }

    fun download(context: android.content.Context, emote: ChatEmote) {
        val app = context.applicationContext
        workers.execute {
            val saved = runCatching {
                val bytes = emote.playbackUrls().firstNotNullOfOrNull { url ->
                    runCatching attempt@{
                        val data = readBytes(url) ?: return@attempt null
                        if (!emote.isAnimated || data.second.animation != null) data.first else null
                    }.getOrNull()
                } ?: error("No valid image")
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                saveEmote(app, emote.name, bytes, checkNotNull(bounds.outMimeType))
            }.isSuccess
            main.post {
                val message = if (saved) "Saved to $EMOTE_DIRECTORY" else "Emote download failed"
                android.widget.Toast.makeText(app, message, android.widget.Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun readBytes(url: String, refresh: Boolean = false): Pair<ByteArray, Asset>? {
        val key = MessageDigest.getInstance("SHA-256").digest(url.toByteArray()).toHexString()
        val file = File(directory, key)
        if (!refresh && file.isFile && System.currentTimeMillis() - file.lastModified() < TimeUnit.DAYS.toMillis(7)) {
            if (file.length() in 1..MAX_BYTES.toLong()) {
                val bytes = file.readBytes()
                decode(bytes, fromDisk = true)?.let { return bytes to it }
            }
        }
        val connection = URL(url).openConnection() as HttpURLConnection
        val data = try {
            if (refresh) {
                connection.useCaches = false
                connection.setRequestProperty("Cache-Control", "no-cache")
            }
            connection.connectTimeout = 4000
            connection.readTimeout = 6000
            connection.instanceFollowRedirects = false
            if (connection.responseCode != 200) return null
            connection.inputStream.use { input ->
                val output = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    if (output.size() + count > MAX_BYTES) return null
                    output.write(buffer, 0, count)
                }
                output.toByteArray()
            }
        } finally {
            connection.disconnect()
        }
        val image = decode(data, fromDisk = false) ?: return null
        runCatching {
            directory.mkdirs()
            file.writeBytes(data)
            prune()
        }
        return data to image
    }

    @Synchronized
    private fun prune() {
        if (writes++ % 64 != 0) return
        var bytes = 0L
        directory.listFiles()?.sortedByDescending { it.lastModified() }?.forEach {
            bytes += it.length()
            if (bytes > 32L * 1024 * 1024) it.delete()
        }
    }
}

// Adapted from SysAdminDoc/HushGram (GPL-3.0):
// patches/src/main/kotlin/app/morphe/patches/instagram/feed/commentphotoback/CommentPhotoZoomPatch.kt
// ("Zoom comment photos") and
// extensions/instagram/src/main/java/app/hushgram/extension/instagram/comment/CommentPhotoZoom.java.
// The build-time patch asked HushGram's own extension viewer (CommentGifViewer, an activity merged
// into the app at build time) first in the overlay's open method; the build-time patch has been
// rewritten as a runtime hook port, so the same open method is taken over at runtime and the photo
// is shown in the module's own full-screen zoomable dialog instead — a runtime hook port cannot
// register a manifest activity (GPL-3.0).
package io.github.nexalloy.revanced.instagram

import io.github.nexalloy.revanced.meta.download.IgxMediaSaver

import android.annotation.SuppressLint
import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import app.morphe.extension.shared.Logger
import app.morphe.extension.shared.Utils
import io.github.nexalloy.hookMethod
import io.github.nexalloy.morphe.findMethodDirect
import io.github.nexalloy.morphe.strings
import io.github.nexalloy.patch
import java.lang.reflect.Method
import java.net.HttpURLConnection
import java.net.URI

/** The longest side, in pixels, the viewer decodes the photo at. */
private const val IGX_ZOOM_DECODE_MAX_SIDE = 2048

/** The most the photo can be pinched to. */
private const val IGX_ZOOM_MAX_SCALE = 8f

/** What a double tap pinches the photo to. */
private const val IGX_ZOOM_DOUBLE_TAP_SCALE = 2.5f

/** The largest photo, in bytes, the viewer will fetch. */
private const val IGX_ZOOM_MAX_BYTES = 64L * 1024 * 1024

/**
 * Tapping a photo in a comment opens it full screen in the module's viewer, where it can be
 * pinched, dragged and double tapped to zoom, instead of Instagram's fixed overlay over the
 * comments, which has no zoom.
 *
 * The overlay's open method is found by its "See photo" label (the one method in the app holding
 * it, verified on Instagram 457.0.0.55.73) rather than by its obfuscated name, and hooked before
 * it runs: with the photo's address read from the ImageUrl it is handed and on Meta's media
 * servers, the viewer opens over the activity and the overlay never does; anything else — no
 * address, an address anywhere else, an activity already going away or anything thrown — leaves
 * Instagram's overlay opening as before. The viewer is plain framework views: a full-screen
 * dialog over the comments' activity, so Back closes it and leaves the comments where they were,
 * with a pinch of up to [IGX_ZOOM_MAX_SCALE], a drag to pan while zoomed and a double tap to
 * [IGX_ZOOM_DOUBLE_TAP_SCALE]; a single tap closes it once it's back at its true size. Fixed
 * defaults (no runtime settings): the photo is decoded at up to [IGX_ZOOM_DECODE_MAX_SIDE] pixels
 * on its longer side.
 */
val InstagramZoomCommentPhotos = patch(
    name = "Zoom comment photos",
    description = "Tapping a photo in a comment opens it full screen in a viewer you can pinch, " +
        "drag and double tap to zoom, instead of Instagram's fixed overlay.",
    use = false,
) {
    val open = ::commentPhotoOverlayOpen.memberOrNull as? Method
    if (open == null) {
        Logger.printException {
            "Zoom comment photos: the comment photo overlay's open method not found, installing nothing"
        }
        return@patch
    }
    if (open.returnType != Void.TYPE || open.parameterTypes.firstOrNull() != Activity::class.java) {
        Logger.printException {
            "Zoom comment photos: the overlay's open method has an unexpected shape, installing nothing"
        }
        return@patch
    }
    val imageUrlIndex = open.parameterTypes.indexOfFirst { it.name == "com.instagram.common.typedurl.ImageUrl" }
    val imageUrlClass = open.parameterTypes.getOrNull(imageUrlIndex)
    if (imageUrlClass == null) {
        Logger.printException {
            "Zoom comment photos: the overlay's open method takes no photo address, installing nothing"
        }
        return@patch
    }
    val getUrl = runCatching {
        imageUrlClass.methods.single {
            it.name == "getUrl" && it.parameterCount == 0 && it.returnType == String::class.java
        }.apply { isAccessible = true }
    }.getOrNull()
    if (getUrl == null) {
        Logger.printException {
            "Zoom comment photos: the photo's ImageUrl has no address getter, installing nothing"
        }
        return@patch
    }

    open.hookMethod {
        before { param ->
            try {
                val activity = param.args.getOrNull(0) as? Activity
                val imageUrl = param.args.getOrNull(imageUrlIndex)
                if (activity == null || imageUrl == null || activity.isFinishing) return@before
                val address = IgxReflect.invokeOrNull(getUrl, imageUrl) as? String
                if (address == null || !IgxMediaSaver.isAllowedMediaUrl(address)) return@before
                IgxZoomPhotoViewer.show(activity, address.trim())
                // The viewer opened over the comments: the overlay doesn't.
                param.result = null
            } catch (t: Throwable) {
                Logger.printException(
                    { "Zoom comment photos: opening the viewer failed, Instagram's overlay opens" }, t,
                )
            }
        }
    }

    Logger.printInfo { "Zoom comment photos installed" }
}

/** The comment photo overlay's open method (X.0TRo.A01 on 457.0.0.55.73), found by its label. */
private val commentPhotoOverlayOpen = findMethodDirect {
    findMethod {
        matcher {
            strings("See photo")
        }
    }.single()
}

/**
 * The module's full-screen photo viewer: a dialog over the comments' activity holding one photo,
 * fetched from Meta's media servers on a background thread and shown once decoded. Nothing here
 * needs a manifest entry or a layout — every view is built in code.
 */
internal object IgxZoomPhotoViewer {
    fun show(activity: Activity, url: String) {
        val dialog = Dialog(activity, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
        val view = IgxZoomPhotoView(activity) { dialog.dismiss() }
        dialog.setContentView(
            view,
            ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT),
        )
        dialog.show()
        dialog.window?.setLayout(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT,
        )
        loadPhoto(url, view) { shown ->
            if (!shown) {
                IgxMediaSaver.toast(activity, "图片加载失败", "Couldn't load the photo")
                view.post { dialog.dismiss() }
            }
        }
    }

    /** Fetches [url] and shows it in [view], telling [done] whether it did. */
    private fun loadPhoto(url: String, view: IgxZoomPhotoView, done: (Boolean) -> Unit) {
        Utils.runOnBackgroundThread {
            val bitmap = runCatching { fetchPhoto(URI(url)) }.getOrNull()
            view.post {
                if (bitmap != null) {
                    view.setPhoto(bitmap)
                    done(true)
                } else {
                    done(false)
                }
            }
        }
    }

    /** Follows up to five redirects, reads up to [IGX_ZOOM_MAX_BYTES] and decodes within the bound. */
    private fun fetchPhoto(initial: URI): Bitmap? {
        var current = initial
        repeat(5) {
            val connection = current.toURL().openConnection() as HttpURLConnection
            connection.instanceFollowRedirects = false
            connection.connectTimeout = 15_000
            connection.readTimeout = 30_000
            connection.setRequestProperty("Accept", "*/*")
            var accepted = false
            try {
                when (val status = connection.responseCode) {
                    in 300..399 -> {
                        val location = connection.getHeaderField("Location") ?: return null
                        current = runCatching { URI(location) }.getOrNull()
                            ?.takeIf { it.scheme.equals("https", true) } ?: return null
                        return@repeat
                    }
                    !in 200..299 -> return null
                    else -> {
                        accepted = true
                        val bytes = connection.inputStream.use { input ->
                            val out = java.io.ByteArrayOutputStream()
                            val buffer = ByteArray(64 * 1024)
                            var total = 0L
                            while (true) {
                                val count = input.read(buffer)
                                if (count <= 0) break
                                total += count
                                if (total > IGX_ZOOM_MAX_BYTES) return null
                                out.write(buffer, 0, count)
                            }
                            out.toByteArray()
                        }
                        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                        var sample = 1
                        while (
                            maxOf(bounds.outWidth, bounds.outHeight) / sample > IGX_ZOOM_DECODE_MAX_SIDE
                        ) {
                            sample *= 2
                        }
                        val options = BitmapFactory.Options().apply { inSampleSize = sample }
                        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
                    }
                }
            } finally {
                if (!accepted) connection.disconnect()
            }
        }
        return null
    }
}

/**
 * The viewer's surface: a photo fitted and centered that can be pinched between its true size and
 * [IGX_ZOOM_MAX_SCALE], dragged to pan while zoomed, double tapped to [IGX_ZOOM_DOUBLE_TAP_SCALE]
 * and tapped once to close once it's back at its true size.
 */
private class IgxZoomPhotoView(context: Context, private val onClose: () -> Unit) : FrameLayout(context) {
    private val photo = ImageView(context).apply {
        scaleType = ImageView.ScaleType.FIT_CENTER
        setBackgroundColor(Color.BLACK)
    }
    private val scaleDetector = ScaleGestureDetector(context, ZoomPinch())
    private val gestureDetector = GestureDetector(context, ZoomTaps())
    private var scale = 1f
    private var spanX = 0f
    private var spanY = 0f

    init {
        setBackgroundColor(Color.BLACK)
        addView(photo, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
    }

    fun setPhoto(bitmap: Bitmap) {
        photo.setImageBitmap(bitmap)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        gestureDetector.onTouchEvent(event)
        scaleDetector.onTouchEvent(event)
        if (!scaleDetector.isInProgress && event.actionMasked == MotionEvent.ACTION_MOVE && scale > 1f) {
            // A drag while zoomed pans the photo, held inside the viewer.
            spanX = (spanX + event.x - lastDragX).coerceIn(-dragLimitX(), dragLimitX())
            spanY = (spanY + event.y - lastDragY).coerceIn(-dragLimitY(), dragLimitY())
        }
        lastDragX = event.x
        lastDragY = event.y
        applyTransform()
        return true
    }

    private var lastDragX = 0f
    private var lastDragY = 0f

    private fun dragLimitX(): Float = width * (scale - 1f) / 2f
    private fun dragLimitY(): Float = height * (scale - 1f) / 2f

    private fun applyTransform() {
        photo.scaleX = scale
        photo.scaleY = scale
        photo.translationX = spanX
        photo.translationY = spanY
    }

    private fun zoomTo(newScale: Float, focusX: Float, focusY: Float) {
        val next = newScale.coerceIn(1f, IGX_ZOOM_MAX_SCALE)
        // Keep the point under the fingers still while the scale changes.
        val oldRatio = next / scale
        spanX = (focusX - width / 2f) * (1f - oldRatio) + spanX * oldRatio
        spanY = (focusY - height / 2f) * (1f - oldRatio) + spanY * oldRatio
        scale = next
        if (scale <= 1f) {
            scale = 1f
            spanX = 0f
            spanY = 0f
        }
        spanX = spanX.coerceIn(-dragLimitX(), dragLimitX())
        spanY = spanY.coerceIn(-dragLimitY(), dragLimitY())
    }

    private inner class ZoomPinch : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(detector: ScaleGestureDetector): Boolean {
            zoomTo(scale * detector.scaleFactor, detector.focusX, detector.focusY)
            return true
        }
    }

    private inner class ZoomTaps : GestureDetector.SimpleOnGestureListener() {
        override fun onDoubleTap(event: MotionEvent): Boolean {
            zoomTo(if (scale > 1f) 1f else IGX_ZOOM_DOUBLE_TAP_SCALE, event.x, event.y)
            return true
        }

        override fun onSingleTapConfirmed(event: MotionEvent): Boolean {
            if (scale <= 1f) onClose()
            return true
        }

        override fun onDown(event: MotionEvent): Boolean = true
    }
}

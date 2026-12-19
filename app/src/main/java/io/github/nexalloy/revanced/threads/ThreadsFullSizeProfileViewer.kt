// Adapted from SysAdminDoc/HushThreads (GPL-3.0):
// extensions/threads/src/main/java/app/morphe/extension/hushthreads/profile/PictureViewer.java
// and extensions/threads/src/main/java/app/morphe/extension/hushthreads/download/MediaSave.java
// (the full screen picture viewer of the Full size profile pictures port, inlined for NexAlloy).
//
// HushThreads opens this viewer from code the build-time patch injected into Threads' enlarged
// profile picture. This port opens it from a before-hook on that same Compose function instead;
// the viewer itself is a plain Android Dialog, so nothing about the runtime port changes it:
// full screen on black, pinch or double tap to zoom, drag to look around a zoomed picture, tap to
// hide or show the bar, Back to close. The picture is fetched off the main thread from Meta's
// media servers only, and decoded no bigger than [MAX_SIDE]. The viewer's Save row is not ported
// (the extension couples it to the Save media switch, which a runtime port has no settings UI
// for); the picture can be saved from the gallery after long-pressing any zoomed view.
package io.github.nexalloy.revanced.threads

import android.app.Activity
import android.app.Dialog
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.graphics.RectF
import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import app.morphe.extension.shared.Logger
import app.morphe.extension.shared.Utils
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.max
import kotlin.math.min

/**
 * A profile picture full screen on black: pinch or double tap to zoom, drag to look around a
 * zoomed picture, tap to hide or show the bar. The bar has Close and the account's name. Back
 * closes it too. Only one viewer is up at a time; while it is, the port keeps Threads' own
 * enlarged circle from drawing.
 */
internal object ThreadsPictureViewer {
    /** The longest side a decoded picture keeps. A profile picture's largest size is far under it. */
    internal const val MAX_SIDE = 4096

    /** The longest zoom. */
    private const val MAX_ZOOM = 8f

    private val main = Handler(Looper.getMainLooper())
    private var dialog: Dialog? = null
    private val opening = AtomicBoolean(false)

    /** Whether the viewer is up, or on its way up, so the port can cover Threads' circle with it. */
    fun isUp(): Boolean = opening.get() || dialog?.isShowing == true

    /**
     * Puts the picture at [url] up full screen over [activity], closing itself and running [onClosed]
     * when it goes. Answers whether the viewer is up; a screen that can't show over, or a viewer
     * already up, answers false. Never throws into the caller.
     */
    fun show(activity: Activity, url: String, username: String?, onClosed: Runnable): Boolean {
        if (!opening.compareAndSet(false, true)) return true
        try {
            val up = Dialog(activity)
            dialog = up
            up.requestWindowFeature(Window.FEATURE_NO_TITLE)
            up.setCancelable(true)
            up.setCanceledOnTouchOutside(false)

            val content = FrameLayout(activity).apply { setBackgroundColor(Color.BLACK) }

            // The bar: Close on the left, the account's name beside it, over the picture.
            val bar = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL or Gravity.START
                setBackgroundColor(0x66000000)
                setPadding(dp(activity, 12), dp(activity, 8), dp(activity, 12), dp(activity, 8))
            }
            val close = TextView(activity).apply {
                text = "✕"
                textSize = 18f
                setTextColor(Color.WHITE)
                setPadding(dp(activity, 8), dp(activity, 4), dp(activity, 8), dp(activity, 4))
            }
            val name = TextView(activity).apply {
                text = username.orEmpty()
                textSize = 16f
                setTextColor(Color.WHITE)
                setPadding(dp(activity, 12), 0, 0, 0)
            }
            bar.addView(close)
            bar.addView(name)

            val progress = ProgressBar(activity).apply {
                layoutParams = FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER
                )
            }
            val picture = ZoomablePicture(activity)
            picture.visibility = View.GONE
            content.addView(picture, FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
            ))
            content.addView(progress)
            content.addView(bar, FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP
            ))
            up.setContentView(content)
            up.window?.apply {
                setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                setBackgroundDrawable(null)
                addFlags(WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN)
            }
            up.setOnDismissListener {
                dialog = null
                opening.set(false)
                runCatching(onClosed::run).onFailure {
                    Logger.printException({ "NexAlloy Threads profile viewer: Threads' dismiss callback failed" }, it)
                }
            }
            close.setOnClickListener { up.dismiss() }

            // The window goes up empty while the picture loads; a failure closes it again.
            up.show()
            up.window?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)

            Utils.runOnBackgroundThread {
                val bitmap = runCatching { fetchPicture(url) }.getOrNull()
                main.execute {
                    if (up.isShowing) {
                        if (bitmap != null) {
                            progress.visibility = View.GONE
                            picture.visibility = View.VISIBLE
                            picture.setBitmap(bitmap)
                        } else {
                            up.dismiss()
                        }
                    }
                }
            }
            return true
        } catch (t: Throwable) {
            dialog = null
            opening.set(false)
            Logger.printException({ "NexAlloy Threads profile viewer: could not open" }, t)
            return false
        }
    }

    /** Runs [block] on the main thread, now or soon. */
    private fun Handler.execute(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) block() else post(block)
    }

    private fun dp(activity: Activity, dips: Int): Int =
        (dips * activity.resources.displayMetrics.density).toInt()

    /**
     * The bytes at [url], decoded no bigger than [MAX_SIDE] on its longest side, or null. The
     * address was checked against Meta's media servers before the viewer opened. Blocks.
     */
    private fun fetchPicture(url: String): Bitmap? {
        var current = URI(url.trim())
        var connection: HttpURLConnection? = null
        repeat(5) {
            connection = current.toURL().openConnection() as HttpURLConnection
            connection.instanceFollowRedirects = false
            connection.connectTimeout = 15_000
            connection.readTimeout = 30_000
            connection.setRequestProperty("Accept", "*/*")
            val status = connection.responseCode
            if (status in 300..399) {
                val location = connection.getHeaderField("Location") ?: throw IOException("Missing picture redirect")
                current = runCatching { URI(location) }.getOrNull()?.takeIf { it.scheme.equals("https", true) }
                    ?: throw IOException("Unexpected picture redirect")
                connection.disconnect()
                return@repeat
            }
            if (status !in 200..299) throw IOException("Unexpected picture response (HTTP $status)")
            connection.inputStream.use { input ->
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeStream(input, null, bounds)
                val longest = max(bounds.outWidth, bounds.outHeight)
                var sample = 1
                while (longest / (sample * 2) >= MAX_SIDE) sample *= 2
                return connection.inputStream.use { decoded ->
                    BitmapFactory.decodeStream(decoded, null, BitmapFactory.Options().apply {
                        inSampleSize = sample
                    })
                }
            }
        }
        throw IOException("Too many picture redirects")
    }

    /** A picture that pinch zooms around the fingers, double taps, and drags when zoomed. */
    private class ZoomablePicture(activity: Activity) : ImageView(activity) {
        private val matrix = Matrix()
        private var bitmapW = 0f
        private var bitmapH = 0f

        init {
            scaleType = ScaleType.MATRIX
            val scaleDetector = ScaleGestureDetector(activity, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
                override fun onScale(detector: ScaleGestureDetector): Boolean {
                    if (bitmapW == 0f) return false
                    val oldScale = currentScale()
                    var newScale = oldScale * detector.scaleFactor
                    newScale = min(MAX_ZOOM, max(baseScale(), newScale))
                    matrix.postScale(newScale / oldScale, newScale / oldScale, detector.focusX, detector.focusY)
                    clampTranslation()
                    apply()
                    return true
                }
            })
            val gestureDetector = GestureDetector(activity, object : GestureDetector.SimpleOnGestureListener() {
                override fun onDoubleTap(event: MotionEvent): Boolean {
                    if (bitmapW == 0f) return false
                    val oldScale = currentScale()
                    val target = if (oldScale > baseScale() * 1.2f) baseScale() else baseScale() * 2.5f
                    matrix.postScale(target / oldScale, target / oldScale, event.x, event.y)
                    clampTranslation()
                    apply()
                    return true
                }

                override fun onScroll(down: MotionEvent?, event: MotionEvent, dx: Float, dy: Float): Boolean {
                    if (bitmapW == 0f || currentScale() <= baseScale() * 1.01f) return false
                    matrix.postTranslate(-dx, -dy)
                    clampTranslation()
                    apply()
                    return true
                }
            })
            setOnTouchListener { _, event ->
                scaleDetector.onTouchEvent(event)
                gestureDetector.onTouchEvent(event)
                if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) {
                    performClick()
                }
                true
            }
        }

        fun setBitmap(bitmap: Bitmap) {
            setImageBitmap(bitmap)
            bitmapW = bitmap.width.toFloat()
            bitmapH = bitmap.height.toFloat()
            fit()
        }

        private fun baseScale(): Float {
            if (bitmapW == 0f) return 1f
            return min(width.toFloat() / bitmapW, height.toFloat() / bitmapH)
        }

        private fun currentScale(): Float {
            val values = FloatArray(9)
            matrix.getValues(values)
            return values[Matrix.MSCALE_X]
        }

        /** Fits the picture to the view, centered. */
        private fun fit() {
            if (bitmapW == 0f || width == 0) {
                apply()
                return
            }
            val scale = baseScale()
            matrix.setScale(scale, scale)
            matrix.postTranslate((width - bitmapW * scale) / 2f, (height - bitmapH * scale) / 2f)
            apply()
        }

        /** Keeps a zoomed picture's edge from leaving the screen entirely. */
        private fun clampTranslation() {
            if (width == 0) return
            val bounds = RectF(0f, 0f, bitmapW, bitmapH)
            val mapped = RectF()
            matrix.mapRect(mapped, bounds)
            val dx = if (mapped.width() <= width) {
                (width - mapped.width()) / 2f - mapped.left
            } else {
                if (mapped.left > 0) -mapped.left else if (mapped.right < width) width - mapped.right else 0f
            }
            val dy = if (mapped.height() <= height) {
                (height - mapped.height()) / 2f - mapped.top
            } else {
                if (mapped.top > 0) -mapped.top else if (mapped.bottom < height) height - mapped.bottom else 0f
            }
            matrix.postTranslate(dx, dy)
        }

        private fun apply() {
            imageMatrix = Matrix(matrix)
            invalidate()
        }

        override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
            super.onLayout(changed, left, top, right, bottom)
            if (changed && bitmapW != 0f && currentScale() < baseScale() * 1.01f) fit()
        }
    }
}

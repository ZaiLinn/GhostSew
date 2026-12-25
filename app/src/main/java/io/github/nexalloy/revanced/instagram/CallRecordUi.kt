// Adapted from SysAdminDoc/HushGram (GPL-3.0):
// extensions/instagram/src/main/java/app/hushgram/extension/instagram/download/CallRecorder.java
// (record pill over the call screen and the activity lifecycle watcher).
package io.github.nexalloy.revanced.instagram

import android.app.Activity
import android.app.Application
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.Window
import kotlin.math.hypot
import android.view.WindowInsets
import android.widget.FrameLayout
import android.widget.TextView
import app.morphe.extension.shared.Logger
import android.os.Handler
import android.os.Looper
import java.lang.ref.WeakReference

/** Instagram's call screen, which the pill goes on. */
internal const val CALL_RECORD_CALL_SCREEN = "com.instagram.rtc.activity.RtcCallActivity"

internal const val CALL_RECORD_IDLE_COLOR = 0xE61C1C1E.toInt()
internal const val CALL_RECORD_RECORDING_COLOR = 0xE6C62828.toInt()
internal const val CALL_RECORD_DOT_COLOR = 0xFFFF5449.toInt()
internal const val CALL_RECORD_DOT = '●'

/** The pill's tag in the decor, so a resume finds the one it put there. */
private val CALL_RECORD_PILL_TAG = Any()

/**
 * The record pill: a draggable button over Instagram's call screen that starts and
 * stops [CallRecordEngine]'s recording. The engine's own clock runnable repaints it
 * while a recording runs.
 */
internal object CallRecordPill {
    /** The pill currently shown, if any. */
    private var shown = WeakReference<TextView>(null)

    /** Where the pill was dragged to, kept across the call screen's instances. */
    private var movedX = 0f
    private var movedY = 0f

    private val main = Handler(Looper.getMainLooper())

    /** The clock, repainting the pill's length while a recording runs. */
    private val clockTick = object : Runnable {
        override fun run() {
            val pill = shown.get()
            if (pill != null && pill.visibility == View.VISIBLE) paint(pill)
            main.removeCallbacks(this)
            if (pill != null && pill.visibility == View.VISIBLE && CallRecordEngine.isRecording()) {
                main.postDelayed(this, 1000L)
            }
        }
    }

    internal fun resumed(activity: Activity) {
        val pill = pill(activity, true) ?: return
        pill.visibility = View.VISIBLE
        shown = WeakReference(pill)
        paint(pill)
        place(pill, true)
        main.post { syncClockLoop() }
    }

    internal fun paused(activity: Activity) {
        main.removeCallbacks(clockTick)
        val pill = pill(activity, false) ?: return
        pill.visibility = View.GONE
    }

    internal fun destroyed(activity: Activity) {
        main.removeCallbacks(clockTick)
        val pill = pill(activity, false) ?: return
        (pill.parent as? ViewGroup)?.removeView(pill)
        if (shown.get() === pill) shown = WeakReference(null)
    }

    /** Repaints the shown pill and starts or stops its clock loop to match recording state. */
    internal fun repaint() {
        main.post {
            shown.get()?.let { if (it.visibility == View.VISIBLE) paint(it) }
            syncClockLoop()
        }
    }

    /** Schedules the next tick only while recording and visible; called on the main thread. */
    private fun syncClockLoop() {
        main.removeCallbacks(clockTick)
        val pill = shown.get()
        if (pill != null && pill.visibility == View.VISIBLE && CallRecordEngine.isRecording()) {
            main.postDelayed(clockTick, 1000L)
        }
    }

    /** The pill on [activity]'s decor, made there when [make] and it isn't yet. */
    private fun pill(activity: Activity, make: Boolean): TextView? {
        val window: Window? = activity.window
        val decor = window?.peekDecorView()
        if (decor !is FrameLayout) return null
        for (index in 0 until decor.childCount) {
            val child = decor.getChildAt(index)
            if (child is TextView && child.tag === CALL_RECORD_PILL_TAG) return child
        }
        if (!make) return null
        val pill = TextView(activity)
        pill.tag = CALL_RECORD_PILL_TAG
        pill.setTextColor(0xFFFFFFFF.toInt())
        pill.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        pill.typeface = Typeface.DEFAULT_BOLD
        pill.gravity = Gravity.CENTER
        pill.setSingleLine(true)
        val across = dp(pill, 16)
        val down = dp(pill, 10)
        pill.setPadding(across, down, across, down)
        pill.minHeight = dp(pill, 44)
        pill.elevation = dp(pill, 8).toFloat()
        val background = GradientDrawable()
        background.cornerRadius = dp(pill, 22).toFloat()
        background.setColor(CALL_RECORD_IDLE_COLOR)
        pill.background = background
        pill.setOnClickListener { view -> toggle(view.context) }
        pill.setOnTouchListener(CallRecordDrag())
        decor.addView(
            pill,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP or Gravity.CENTER_HORIZONTAL,
            ),
        )
        return pill
    }

    /** Below the status bar, where it was dragged to. Waits a frame for the insets when it isn't laid out yet. */
    private fun place(pill: TextView, again: Boolean) {
        val insets: WindowInsets? = pill.rootWindowInsets
        if (insets == null && again) {
            pill.post { place(pill, false) }
            return
        }
        val bar = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            insets?.getInsets(WindowInsets.Type.statusBars())?.top ?: 0
        } else {
            @Suppress("DEPRECATION")
            insets?.systemWindowInsetTop ?: 0
        }
        (pill.layoutParams as? FrameLayout.LayoutParams)?.let { params ->
            val top = bar + dp(pill, 72)
            if (params.topMargin != top) {
                params.topMargin = top
                pill.layoutParams = params
            }
        }
        pill.translationX = movedX
        pill.translationY = movedY
    }

    private fun paint(pill: TextView) {
        val recording = CallRecordEngine.isRecording()
        (pill.background as? GradientDrawable)?.setColor(
            if (recording) CALL_RECORD_RECORDING_COLOR else CALL_RECORD_IDLE_COLOR,
        )
        if (!recording) {
            val label = SpannableString("$CALL_RECORD_DOT Record")
            label.setSpan(
                ForegroundColorSpan(CALL_RECORD_DOT_COLOR),
                0,
                1,
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
            )
            pill.text = label
            pill.contentDescription = "Record this call"
        } else {
            pill.text = "$CALL_RECORD_DOT ${clock(CallRecordEngine.recordedMs())}"
            pill.contentDescription = "Stop recording"
        }
    }

    private fun toggle(context: android.content.Context) {
        try {
            CallRecordEngine.toggle(context)
            repaint()
        } catch (t: Throwable) {
            Logger.printException({ "Record calls: record button failed" }, t)
        }
    }

    private fun dp(view: View, value: Int): Int =
        Math.round(value * view.resources.displayMetrics.density)

    /** A drag moves the pill; a touch that didn't move is a tap. */
    private class CallRecordDrag : View.OnTouchListener {
        private var downX = 0f
        private var downY = 0f
        private var startX = 0f
        private var startY = 0f
        private var dragging = false

        override fun onTouch(view: View, event: MotionEvent): Boolean {
            return when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.rawX
                    downY = event.rawY
                    startX = view.translationX
                    startY = view.translationY
                    dragging = false
                    view.isPressed = true
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - downX
                    val dy = event.rawY - downY
                    if (!dragging && hypot(dx, dy) > ViewConfiguration.get(view.context).scaledTouchSlop) {
                        dragging = true
                        view.isPressed = false
                    }
                    if (dragging) {
                        movedX = within(startX + dx, view, true)
                        movedY = within(startY + dy, view, false)
                        view.translationX = movedX
                        view.translationY = movedY
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    view.isPressed = false
                    if (!dragging) view.performClick()
                    true
                }
                MotionEvent.ACTION_CANCEL -> {
                    view.isPressed = false
                    true
                }
                else -> false
            }
        }

        /** [moved] kept to where the whole pill stays on the screen. */
        private fun within(moved: Float, view: View, across: Boolean): Float {
            val parent = view.parent as? View ?: return moved
            return if (across) {
                val room = maxOf(0f, (parent.width - view.width) / 2f)
                moved.coerceIn(-room, room)
            } else {
                val top = -view.top.toFloat()
                val bottom = maxOf(top, (parent.height - view.bottom).toFloat())
                moved.coerceIn(top, bottom)
            }
        }
    }
}

/** Watches for the call screen and shows, hides and removes the record pill on it. */
internal class CallRecordWatcher : Application.ActivityLifecycleCallbacks {
    override fun onActivityResumed(activity: Activity) {
        if (!isCallScreen(activity)) return
        try {
            CallRecordPill.resumed(activity)
        } catch (t: Throwable) {
            Logger.printException({ "Record calls: call screen failed" }, t)
        }
    }

    override fun onActivityPaused(activity: Activity) {
        if (!isCallScreen(activity)) return
        try {
            CallRecordPill.paused(activity)
        } catch (t: Throwable) {
            Logger.printException({ "Record calls: call screen failed" }, t)
        }
    }

    override fun onActivityDestroyed(activity: Activity) {
        if (!isCallScreen(activity)) return
        try {
            CallRecordPill.destroyed(activity)
        } catch (t: Throwable) {
            Logger.printException({ "Record calls: call screen failed" }, t)
        }
    }

    override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {
    }

    override fun onActivityStarted(activity: Activity) {
    }

    override fun onActivityStopped(activity: Activity) {
    }

    override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {
    }

    private fun isCallScreen(activity: Activity): Boolean =
        activity.javaClass.name == CALL_RECORD_CALL_SCREEN
}

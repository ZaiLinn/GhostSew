package io.github.nexalloy.revanced.twitch

import android.app.Activity
import android.app.Dialog
import android.graphics.Color
import android.graphics.Paint
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.graphics.Typeface
import android.widget.ScrollView
import android.widget.FrameLayout
import android.view.WindowManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Rect
import android.net.Uri
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import io.github.nexalloy.hookMethod
import kotlin.math.abs

internal fun isOccludingTouchTarget(
    clickable: Boolean,
    viewAlpha: Float,
    backgroundAlpha: Int,
    isPickerSurface: Boolean,
): Boolean = isPickerSurface || (clickable && viewAlpha >= 0.95f && backgroundAlpha == 255)

private fun backgroundAlpha(view: View): Int {
    val bg = view.background ?: return 0
    return when (bg) {
        is ColorDrawable -> Color.alpha(bg.color)
        is GradientDrawable -> bg.color?.defaultColor?.let { minOf(Color.alpha(it), bg.alpha) } ?: 0
        else -> {
            @Suppress("DEPRECATION")
            val opacity = bg.opacity
            if (opacity == android.graphics.PixelFormat.OPAQUE) 255 else 0
        }
    }
}

internal fun io.github.nexalloy.PatchExecutor.installEmoteDetails(emotes: TwitchEmotes, thumbs: EmoteThumbnails) {
    val landing = classLoader.loadClass(VIEWER_LANDING)
    val source = ::twitchImageSourceGetter.method.apply { isAccessible = true }
    val imageView = source.declaringClass
    val uri = ::twitchImageSourceUrl.field.apply { isAccessible = true }
    val bounds = Rect()
    fun hit(view: View, x: Int, y: Int): Pair<ChatEmote, View>? {
        if (view.visibility != View.VISIBLE || view.alpha == 0f ||
            !view.getGlobalVisibleRect(bounds) || !bounds.contains(x, y)
        ) return null
        if (view is TextView && view !is android.widget.EditText) {
            val text = view.text as? android.text.Spanned ?: return null
            val localX = (x - bounds.left - view.totalPaddingLeft + view.scrollX).toFloat()
            val localY = (y - bounds.top - view.totalPaddingTop + view.scrollY).toFloat()
            val span = text.getSpans(0, text.length, ChatEmoteSpan::class.java)
                .firstOrNull { it.destination.contains(localX, localY) } ?: return null
            return span.emote to view
        }
        if (imageView.isInstance(view)) {
            val url = uri.get(source.invoke(view) ?: return null) as? String ?: return null
            return emotes.details(url)?.let { it to view }
        }
        if (view is ViewGroup) {
            for (i in view.childCount - 1 downTo 0) {
                val child = view.getChildAt(i)
                if (child.visibility != View.VISIBLE || child.alpha == 0f ||
                    !child.getGlobalVisibleRect(bounds) || !bounds.contains(x, y)
                ) continue
                hit(child, x, y)?.let { return it }
                if (isOccludingTouchTarget(child.isClickable, child.alpha, backgroundAlpha(child), child.tag === PICKER_SURFACE_TAG)) {
                    return null
                }
            }
        }
        return null
    }

    var x = 0f
    var y = 0f
    var tap = false
    var slop = 0
    // React Native handles the enclosing text press. Cancel only the final event of a
    // short tap on a recognized third-party image, leaving drags and long presses alone.
    landing.getMethod("dispatchTouchEvent", MotionEvent::class.java).hookMethod {
        before { param ->
            if (!landing.isInstance(param.thisObject)) return@before
            val activity = param.thisObject as Activity
            val event = param.args[0] as MotionEvent
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    x = event.rawX
                    y = event.rawY
                    slop = ViewConfiguration.get(activity).scaledTouchSlop
                    tap = true
                }
                MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_CANCEL -> tap = false
                MotionEvent.ACTION_MOVE, MotionEvent.ACTION_UP -> {
                    if (abs(event.rawX - x) > slop || abs(event.rawY - y) > slop) tap = false
                    if (!tap || event.actionMasked != MotionEvent.ACTION_UP) return@before
                    tap = false
                    if (event.eventTime - event.downTime >= ViewConfiguration.getLongPressTimeout()) return@before
                    if (activity.isFinishing || activity.isDestroyed) return@before
                    val root = activity.window?.decorView ?: return@before
                    val (emote, icon) = hit(root, event.x.toInt(), event.y.toInt()) ?: return@before
                    val preview = runCatching {
                        if (icon is TextView || icon.width !in 1..512 || icon.height !in 1..512) null
                        else Bitmap.createBitmap(icon.width, icon.height, Bitmap.Config.ARGB_8888).also {
                            icon.draw(Canvas(it))
                        }
                    }.getOrNull()
                    param.setObjectExtra("emoteTap", true)
                    event.action = MotionEvent.ACTION_CANCEL
                    root.post {
                        if (!activity.isFinishing && !activity.isDestroyed) showDetails(activity, emote, preview, thumbs, emotes)
                    }
                }
            }
        }
        after { param ->
            val event = param.args[0] as MotionEvent
            if (event.actionMasked == MotionEvent.ACTION_CANCEL && param.getObjectExtra("emoteTap") == true) {
                event.action = MotionEvent.ACTION_UP
            }
        }
    }
}

internal class EmoteColors(dark: Boolean) {
    val surface = if (dark) Color.BLACK else 0xfff8f8f8.toInt()
    val ink = if (dark) 0xffe8e6ed.toInt() else 0xff1c1b20.toInt()
    val secondary = if (dark) 0xffcbc5d1.toInt() else 0xff49454f.toInt()
    val accent = if (dark) 0xffceb6ff.toInt() else 0xff6941a5.toInt()
    val line = if (dark) 0xff37343c.toInt() else 0xffdedbe2.toInt()
}

private enum class ActionIcon { COPY, STAR, DOWNLOAD, OPEN }

internal fun showDetails(
    activity: Activity, emote: ChatEmote, preview: Bitmap?, thumbs: EmoteThumbnails,
    emotes: TwitchEmotes,
) {
    if (activity.isFinishing || activity.isDestroyed) return
    @Suppress("DEPRECATION")
    val theme = android.preference.PreferenceManager.getDefaultSharedPreferences(activity)
        .getString("user_theme", "SYSTEM_DEFAULT")
    val colors = EmoteColors(!isLightHomeTheme(theme, activity.resources.configuration.uiMode))
    val dialog = Dialog(activity, android.R.style.Theme_Material_Dialog_NoActionBar)
    val sheet = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        val r = dp(28).toFloat()
        background = GradientDrawable().apply {
            cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
            setColor(colors.surface)
        }
        clipToOutline = true
    }
    val handle = FrameLayout(activity).apply {
        contentDescription = "Dismiss"
        addView(View(activity).apply {
            background = GradientDrawable().apply {
                cornerRadius = dp(2).toFloat()
                setColor(colors.secondary)
                alpha = 105
            }
        }, FrameLayout.LayoutParams(dp(32), dp(4), Gravity.CENTER))
        setOnClickListener { dialog.dismiss() }
    }
    sheet.addView(handle, -1, sheet.dp(40))
    val scroll = ScrollView(activity)
    val rows = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
    scroll.addView(rows)
    sheet.addView(scroll, -1, -2)
    val header = LinearLayout(activity).apply {
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(16), dp(8), dp(16), dp(12))
    }
    val icon = ImageView(activity).apply {
        contentDescription = emote.name
        scaleType = ImageView.ScaleType.FIT_CENTER
        setImageBitmap(preview)
        thumbs.bind(this, emote, preservePreview = true)
        setOnClickListener {
            val placeholder = drawable?.constantState?.newDrawable()
            val viewer = Dialog(activity, android.R.style.Theme_Material_NoActionBar_Fullscreen)
            viewer.setContentView(ImageView(activity).apply {
                setBackgroundColor(Color.BLACK)
                scaleType = ImageView.ScaleType.FIT_CENTER
                setImageDrawable(placeholder)
                thumbs.bind(this, emote, preservePreview = true)
                setOnClickListener { viewer.dismiss() }
            })
            viewer.show()
        }
    }
    header.addView(icon, sheet.dp((56 * emote.ratio).toInt().coerceIn(56, 120)), sheet.dp(56))
    val labels = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(16), 0, 0, 0)
    }
    fun label(value: String, title: Boolean = false) {
        labels.addView(TextView(activity).apply {
            text = value
            textSize = if (title) 16f else 14f
            setTextColor(if (title) colors.ink else colors.secondary)
            if (title) setTypeface(typeface, Typeface.BOLD)
        })
    }
    label(emote.name + (emote.originalName?.let { " ($it)" } ?: ""), true)
    label("${emote.platform} ${if (emote.global) "global" else "channel"} emote")
    emote.owner?.let { label("by $it") }
    header.addView(labels)
    rows.addView(header)
    rows.addView(View(activity).apply { setBackgroundColor(colors.line) },
        LinearLayout.LayoutParams(-1, sheet.dp(1)).apply { setMargins(sheet.dp(16), sheet.dp(8), sheet.dp(16), sheet.dp(8)) })

    fun action(title: String, iconType: ActionIcon = ActionIcon.COPY, run: () -> Unit) {
        rows.addView(TextView(activity).apply {
            text = title
            textSize = 16f
            gravity = Gravity.CENTER_VERTICAL
            setTextColor(colors.ink)
            setPadding(dp(16), 0, dp(16), 0)
            val bitmap = Bitmap.createBitmap(dp(24), dp(24), Bitmap.Config.ARGB_8888)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = colors.secondary
                style = Paint.Style.STROKE
                strokeWidth = 2f
                strokeCap = Paint.Cap.ROUND
                strokeJoin = Paint.Join.ROUND
            }
            Canvas(bitmap).apply {
                scale(bitmap.width / 24f, bitmap.height / 24f)
                if (iconType == ActionIcon.DOWNLOAD) {
                    drawLines(floatArrayOf(12f,3f,12f,15f, 7f,10f,12f,15f, 12f,15f,17f,10f,
                        4f,16f,4f,20f, 4f,20f,20f,20f, 20f,20f,20f,16f), paint)
                } else if (iconType == ActionIcon.STAR) {
                    val star = android.graphics.Path()
                    for (i in 0..9) {
                        val angle = (i * 0.2 - 0.5) * Math.PI
                        val radius = if (i % 2 == 0) 10 else 5
                        val x = 12f + radius * kotlin.math.cos(angle).toFloat()
                        val y = 12f + radius * kotlin.math.sin(angle).toFloat()
                        if (i == 0) star.moveTo(x, y) else star.lineTo(x, y)
                    }
                    star.close()
                    if (emotes.isFavorite(emote)) paint.style = Paint.Style.FILL
                    drawPath(star, paint)
                } else if (iconType == ActionIcon.OPEN) {
                    drawLines(floatArrayOf(10f,14f,20f,4f, 14f,4f,20f,4f, 20f,4f,20f,10f,
                        9f,5f,4f,5f, 4f,5f,4f,20f, 4f,20f,19f,20f, 19f,20f,19f,15f), paint)
                } else {
                    drawRoundRect(8f, 7f, 20f, 21f, 2f, 2f, paint)
                    drawLines(floatArrayOf(4f,16f,4f,3f, 4f,3f,15f,3f), paint)
                }
            }
            val glyph = BitmapDrawable(resources, bitmap).apply { setBounds(0, 0, sheet.dp(24), sheet.dp(24)) }
            setCompoundDrawablesRelative(glyph, null, null, null)
            compoundDrawablePadding = dp(16)
            background = RippleDrawable(android.content.res.ColorStateList.valueOf(0x30888888), null, ColorDrawable(Color.WHITE))
            setOnClickListener {
                run()
                dialog.dismiss()
            }
        }, -1, sheet.dp(56))
    }
    fun copy(value: String) {
        activity.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("Emote", value))
    }
    action(if (emotes.isFavorite(emote)) "Remove from favorites" else "Add to favorites", ActionIcon.STAR) {
        emotes.toggleFavorite(emote)
    }
    action("Download emote", ActionIcon.DOWNLOAD) { thumbs.download(activity, emote) }
    action("Copy name") { copy(emote.name) }
    action("Copy image URL") { copy(emote.animated) }
    action("Open in browser", ActionIcon.OPEN) {
        runCatching { activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(emote.animated))) }
    }

    dialog.setContentView(sheet)
    dialog.setCanceledOnTouchOutside(true)
    dialog.window?.apply {
        setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        setGravity(Gravity.BOTTOM)
        setDimAmount(0.5f)
        setWindowAnimations(android.R.style.Animation_InputMethod)
        setLayout(minOf(activity.window.decorView.width, sheet.dp(640)), WindowManager.LayoutParams.WRAP_CONTENT)
    }
    dialog.show()
    var startY = 0f
    val slop = ViewConfiguration.get(activity).scaledTouchSlop
    handle.setOnTouchListener { view, event ->
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                sheet.animate().cancel()
                startY = event.rawY
            }
            MotionEvent.ACTION_MOVE -> sheet.translationY = (event.rawY - startY).coerceAtLeast(0f)
            MotionEvent.ACTION_UP -> when {
                abs(event.rawY - startY) < slop -> view.performClick()
                sheet.translationY > sheet.height / 4 -> dialog.dismiss()
                else -> sheet.animate().translationY(0f).setDuration(150).start()
            }
            MotionEvent.ACTION_CANCEL -> sheet.animate().translationY(0f).setDuration(150).start()
        }
        true
    }
}

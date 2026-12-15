package io.github.nexalloy.revanced.twitch

import android.annotation.SuppressLint
import android.app.Activity
import android.content.ContextWrapper
import android.graphics.drawable.ColorDrawable
import android.graphics.Canvas
import android.view.inputmethod.InputMethodManager
import android.widget.HorizontalScrollView
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.drawable.Drawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.os.Build
import android.view.WindowManager
import android.view.inputmethod.BaseInputConnection
import android.widget.BaseAdapter
import android.widget.EditText
import android.widget.ListView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.TextView

internal fun pickerInsertion(text: CharSequence, start: Int, end: Int, name: String) = buildString {
    if (start > 0 && !text[start - 1].isWhitespace()) append(' ')
    append(name)
    if (end == text.length || !text[end].isWhitespace()) append(' ')
}

private class GridIcon(color: Int) : Drawable() {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color }
    override fun draw(canvas: Canvas) {
        val unit = bounds.width() / 36f
        for (x in listOf(8, 19)) for (y in listOf(8, 19)) {
            canvas.drawRoundRect(x * unit, y * unit, (x + 9) * unit, (y + 9) * unit, 2 * unit, 2 * unit, paint)
        }
    }
    override fun setAlpha(alpha: Int) { paint.alpha = alpha }
    override fun setColorFilter(filter: ColorFilter?) { paint.colorFilter = filter }
    @Deprecated("Deprecated in Android")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
}

internal fun View.dp(value: Int) = (value * resources.displayMetrics.density + 0.5f).toInt()

// Only the Twitch emote editor gets the grid. Leave normal taps and the host smiley untouched.
@SuppressLint("ClickableViewAccessibility")
internal fun attachPickerButton(input: EditText, open: () -> Unit): Boolean {
    val icons = input.compoundDrawablesRelative
    if (icons[2] != null) return icons[2] is GridIcon
    val size = input.dp(36)
    val icon = GridIcon(input.currentTextColor).apply { setBounds(0, 0, size, size) }
    input.setCompoundDrawablesRelative(icons[0], icons[1], icon, icons[3])
    var pressed = false
    input.setOnTouchListener { _, event ->
        val inside = if (input.layoutDirection == View.LAYOUT_DIRECTION_RTL) event.x <= input.compoundPaddingLeft
            else event.x >= input.width - input.compoundPaddingRight
        if (event.actionMasked == MotionEvent.ACTION_DOWN) pressed = inside
        if (!pressed) return@setOnTouchListener false
        when (event.actionMasked) {
            MotionEvent.ACTION_UP -> {
                pressed = false
                if (inside && event.y in 0f..input.height.toFloat() && input.isEnabled) open()
            }
            MotionEvent.ACTION_CANCEL -> pressed = false
        }
        true
    }
    return true
}

internal data class PickerItem(val emote: ChatEmote, val available: Boolean = true) {
    val columns get() = (emote.ratio + 0.5f).toInt().coerceIn(1, 4)
}

internal fun pickerRows(items: List<PickerItem>, columns: Int): List<List<PickerItem>> = buildList {
    var start = 0
    var used = 0
    for ((index, item) in items.withIndex()) {
        if (used + item.columns > columns && used > 0) {
            add(items.subList(start, index))
            start = index
            used = 0
        }
        used += item.columns
    }
    if (start < items.size) add(items.subList(start, items.size))
}

internal class TwitchEmotePicker(
    val input: EditText,
    private val emotes: TwitchEmotes,
    private val thumbs: EmoteThumbnails,
) {
    private val context = input.context
    private val colors = EmoteColors(Color.luminance(input.currentTextColor) > 0.5f)
    private val window = PopupWindow(context)
    var sharingTray = false
        private set
    private var focusForSearchOnly = false
    private val tabs = LinearLayout(context)
    private val scopes = LinearLayout(context)
    private val empty = TextView(context)
    private val grid = ListView(context)
    private val adapter = EmoteAdapter()
    private data class Page(val title: String, val provider: EmoteProvider? = null)
    private val recent = Page("Recent")
    private val favorites = Page("Favorites")
    private val search = Page("Search")
    private val pages = listOf(recent, favorites, search) + emotes.providers.map { Page(it.title, it) }
    private var selected = if (emotes.recentEmotes().isEmpty()) pages.firstOrNull { it.provider != null } ?: recent else recent
    private val keyboard = context.getSystemService(InputMethodManager::class.java)
    private val query = EditText(context).apply {
        hint = "Search emotes"
        setSingleLine()
        filters = arrayOf(android.text.InputFilter.LengthFilter(100))
        imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_DONE
        inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        textSize = 14f
        setPadding(dp(12), 0, dp(12), 0)
        setTextColor(colors.ink)
        setHintTextColor(colors.secondary)
        setBackgroundColor(colors.surface)
        addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun afterTextChanged(s: android.text.Editable?) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                if (selected == search) showResults()
            }
        })
    }
    private var global = false
    private var hasChannel = false

    private val resize = Runnable {
        if (window.isShowing) adapter.entries = adapter.entries
    }

    private inner class EmoteAdapter : BaseAdapter() {
        var columns = 8
        var entries = emptyList<PickerItem>()
            set(value) {
                field = value
                rows = pickerRows(value, columns)
                notifyDataSetChanged()
            }
        private var rows = emptyList<List<PickerItem>>()
        override fun getCount() = rows.size
        override fun getItem(position: Int) = rows[position]
        override fun getItemId(position: Int) = position.toLong()
        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val row = convertView as? LinearLayout ?: LinearLayout(context)
            val size = (parent.width.takeIf { it > 0 } ?: input.rootView.width) / columns
            val items = rows[position]
            val inset = input.dp(5)
            for ((index, item) in items.withIndex()) {
                val cell = row.getChildAt(index) as? ImageView ?: ImageView(context).apply {
                    scaleType = ImageView.ScaleType.FIT_CENTER
                    row.addView(this)
                }
                cell.visibility = View.VISIBLE
                cell.layoutParams.apply {
                    width = size * item.columns
                    height = size
                }
                cell.setPadding(inset, inset, inset, inset)
                cell.contentDescription = item.emote.name
                cell.alpha = if (item.available) 1f else 0.5f
                cell.setOnClickListener { insert(item) }
                cell.setOnLongClickListener {
                    val activity = generateSequence(context) { (it as? ContextWrapper)?.baseContext }
                        .filterIsInstance<Activity>().firstOrNull()
                    if (activity != null) showDetails(activity, item.emote, null, thumbs, emotes, ::refresh)
                    true
                }
                val columnsBefore = item.columns
                thumbs.bind(cell, item.emote, onLoaded = {
                    if (columnsBefore != item.columns) {
                        grid.removeCallbacks(resize)
                        grid.postOnAnimation(resize)
                    }
                })
            }
            for (index in items.size until row.childCount) {
                val cell = row.getChildAt(index) as ImageView
                thumbs.unbind(cell)
                cell.visibility = View.GONE
                cell.setOnClickListener(null)
                cell.setOnLongClickListener(null)
            }
            return row
        }
    }

    private fun LinearLayout.tab(title: String, active: Boolean, click: () -> Unit) {
        addView(TextView(context).apply {
            text = title
            textSize = 14f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setTextColor(if (active) colors.accent else colors.secondary)
            isSelected = active
            gravity = Gravity.CENTER
            setPadding(dp(12), 0, dp(12), 0)
            if (active) background = object : ColorDrawable(Color.TRANSPARENT) {
                private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = colors.accent }
                override fun draw(canvas: Canvas) {
                    val bottom = bounds.bottom.toFloat()
                    val inset = input.dp(12).toFloat()
                    canvas.drawRoundRect(inset, bottom - input.dp(3), bounds.right - inset, bottom, 3f, 3f, paint)
                }
            }
            setOnClickListener { click() }
        }, -2, input.dp(48))
    }

    private fun select(page: Page) {
        if (selected == search && page != search) {
            keyboard?.hideSoftInputFromWindow(query.windowToken, 0)
            query.clearFocus()
        }
        selected = page
        global = false
        refresh()
        grid.setSelection(0)
        if (focusForSearchOnly) window.isFocusable = page == search
        window.softInputMode = if (page == search) WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
            else WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING
        window.inputMethodMode = if (page == search) PopupWindow.INPUT_METHOD_NEEDED else PopupWindow.INPUT_METHOD_NOT_NEEDED
        window.update()
        if (page == search) {
            query.requestFocus()
            query.post {
                if (window.isShowing && selected == search && query.isAttachedToWindow && query.hasFocus()) {
                    keyboard?.showSoftInput(query, 0)
                }
            }
        }
    }

    private fun showResults() {
        val matches = emotes.search(query.text.toString().trim())
        display(matches.map { PickerItem(it.value) }, "No matching emotes")
    }

    fun refresh() {
        tabs.removeAllViews()
        scopes.removeAllViews()
        for (page in pages) tabs.tab(page.title, selected == page) { select(page) }
        val active = tabs.getChildAt(pages.indexOf(selected))
        active.post { active.requestRectangleOnScreen(android.graphics.Rect(0, 0, active.width, active.height)) }
        val provider = selected.provider
        hasChannel = false
        scopes.visibility = if (provider == null) View.GONE else View.VISIBLE
        query.visibility = if (selected == search) View.VISIBLE else View.GONE
        when (selected) {
            search -> showResults()
            favorites -> display(emotes.favoriteEmotes(), "Long press an emote to add it to favorites")
            recent -> {
                val items = emotes.recentEmotes()
                if (items.isNotEmpty()) {
                    tabs.addView(ImageView(context).apply {
                        setImageResource(android.R.drawable.ic_menu_delete)
                        setColorFilter(colors.secondary)
                        contentDescription = "Clear recent emotes"
                        setPadding(dp(13), dp(13), dp(13), dp(13))
                        setOnClickListener { emotes.clearRecent(); refresh() }
                    }, input.dp(48), input.dp(48))
                }
                display(items, "No recent emotes")
            }
            else -> {
                val all = emotes.picker(provider ?: return, "")
                hasChannel = all.any { !it.value.global }
                if (hasChannel) scopes.tab("Channel", !global) { global = false; refresh() }
                scopes.tab("Global", global || !hasChannel) { global = true; refresh() }
                display(all.filter { it.value.global == (global || !hasChannel) }.map { PickerItem(it.value) },
                    "No emotes loaded")
            }
        }
    }

    private fun display(entries: List<PickerItem>, message: String) {
        if (adapter.entries != entries) {
            adapter.entries = entries
            grid.setSelection(0)
        }
        empty.text = message
        empty.visibility = if (entries.isEmpty()) View.VISIBLE else View.GONE
        grid.visibility = if (entries.isEmpty()) View.GONE else View.VISIBLE
    }

    private fun insert(item: PickerItem) {
        if (!item.available || !input.isAttachedToWindow || !input.isEnabled) return
        val text = input.text
        val start = input.selectionStart.takeIf { it >= 0 } ?: text.length
        val end = input.selectionEnd.takeIf { it >= 0 } ?: start
        val from = minOf(start, end)
        val to = maxOf(start, end)
        val code = pickerInsertion(text, from, to, item.emote.name)
        emotes.choose(item.emote)
        input.beginBatchEdit()
        try {
            BaseInputConnection.removeComposingSpans(text)
            text.replace(from, to, code)
            input.setSelection((from + code.length).coerceAtMost(text.length))
        } finally {
            input.endBatchEdit()
        }
        emotes.remember(item.emote)
        if (selected == recent) refresh()
    }

    fun dismiss() = window.dismiss()

    fun show(passThrough: Boolean, onClose: () -> Unit) {
        val root = input.rootView
        val portrait = root.height >= root.width
        val preferred = root.height / (if (portrait) 3 else 2)
        val body = object : LinearLayout(context) {
            private var startX = 0f
            private var startY = 0f
            override fun onInterceptTouchEvent(event: MotionEvent): Boolean {
                if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                    startX = event.x
                    startY = event.y
                }
                val dx = event.x - startX
                if (event.actionMasked == MotionEvent.ACTION_MOVE && startY > tabs.height + (if (selected == search) query.height else 0) &&
                    kotlin.math.abs(dx) > maxOf(dp(42).toFloat(), kotlin.math.abs(event.y - startY) * 2)
                ) {
                    val next = dx < 0
                    if (startY >= tabs.height + scopes.height && hasChannel && global != next) {
                        global = next
                        refresh()
                    } else {
                        val page = pages.indexOf(selected) + if (next) 1 else -1
                        if (page in pages.indices) select(pages[page])
                    }
                    return true
                }
                return super.onInterceptTouchEvent(event)
            }
        }.apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(colors.surface)
            dividerDrawable = object : ColorDrawable(colors.line) {
                override fun getIntrinsicHeight() = input.dp(1)
            }
            showDividers = LinearLayout.SHOW_DIVIDER_BEGINNING or LinearLayout.SHOW_DIVIDER_MIDDLE
            addView(HorizontalScrollView(context).apply {
                isHorizontalScrollBarEnabled = false
                addView(tabs)
            }, -1, -2)
            addView(scopes, -1, -2)
            addView(query, -1, input.dp(44))
        }
        adapter.columns = if (portrait) 8 else 16
        grid.divider = null
        grid.setRecyclerListener { row ->
            if (row is LinearLayout) for (i in 0 until row.childCount) thumbs.unbind(row.getChildAt(i) as ImageView)
        }
        grid.adapter = adapter
        empty.gravity = Gravity.CENTER
        empty.setTextColor(colors.secondary)
        body.addView(grid, LinearLayout.LayoutParams(-1, 0, 1f))
        body.addView(empty, LinearLayout.LayoutParams(-1, 0, 1f))
        refresh()
        val content = root.findViewById<View>(android.R.id.content)
        val bottom = content?.paddingBottom ?: 0
        val inset = root.rootWindowInsets?.stableInsetBottom ?: 0
        val space = TwitchPickerSwitch(input).space(preferred, inset)
        sharingTray = space.extra == 0
        window.apply {
            contentView = body
            width = root.width
            height = space.height
            softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING
            val nonModal = passThrough && runCatching {
                if (Build.VERSION.SDK_INT >= 29) setTouchModal(false)
                else PopupWindow::class.java.getDeclaredMethod("setTouchModal", Boolean::class.javaPrimitiveType)
                    .apply { isAccessible = true }.invoke(this, false)
            }.isSuccess
            focusForSearchOnly = nonModal
            isFocusable = !nonModal
            isOutsideTouchable = !nonModal
            inputMethodMode = PopupWindow.INPUT_METHOD_NOT_NEEDED
            setBackgroundDrawable(ColorDrawable(colors.surface))
            animationStyle = 0
            val unregisterBack = if (nonModal && Build.VERSION.SDK_INT >= 33) registerPickerBack(input, ::dismiss) else null
            setOnDismissListener {
                unregisterBack?.invoke()
                if (selected == search && query.isAttachedToWindow) {
                    keyboard?.hideSoftInputFromWindow(query.windowToken, 0)
                }
                if (space.extra > 0 && content != null && content.paddingBottom == bottom + space.extra) {
                    content.setPadding(content.paddingLeft, content.paddingTop, content.paddingRight, bottom)
                }
                onClose()
            }
            try {
                showAtLocation(input, Gravity.BOTTOM, 0, inset)
                if (space.extra > 0 && content != null) {
                    content.setPadding(content.paddingLeft, content.paddingTop, content.paddingRight, bottom + space.extra)
                }
            } catch (_: WindowManager.BadTokenException) {
                unregisterBack?.invoke()
                onClose()
            }
        }
    }
}


@android.annotation.TargetApi(33)
private fun registerPickerBack(view: View, close: () -> Unit): (() -> Unit)? {
    val dispatcher = view.findOnBackInvokedDispatcher() ?: return null
    val callback = android.window.OnBackInvokedCallback { close() }
    dispatcher.registerOnBackInvokedCallback(android.window.OnBackInvokedDispatcher.PRIORITY_OVERLAY, callback)
    return { dispatcher.unregisterOnBackInvokedCallback(callback) }
}

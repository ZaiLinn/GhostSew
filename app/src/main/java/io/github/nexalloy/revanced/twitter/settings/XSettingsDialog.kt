package io.github.nexalloy.revanced.twitter.settings

import app.morphe.extension.shared.Utils
import android.app.Activity
import android.app.AlertDialog
import android.app.Dialog
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.view.View
import android.view.WindowManager
import android.widget.*
import io.github.nexalloy.R
import io.github.nexalloy.revanced.twitter.custom.*
import io.github.nexalloy.revanced.twitter.links.X_SHARE_DOMAIN
import io.github.nexalloy.revanced.twitter.links.validDomain
import java.lang.ref.WeakReference

private var active = WeakReference<Dialog>(null)

internal fun showXSettings(activity: Activity) {
    if (activity.isFinishing || activity.isDestroyed || active.get()?.isShowing == true) return
    val config = activity.resources.configuration
    val zh = config.locales[0].language == "zh"
    fun text(cn: String, en: String) = if (zh) cn else en
    val dark = config.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
    val theme = if (dark) android.R.style.Theme_DeviceDefault_NoActionBar else android.R.style.Theme_DeviceDefault_Light_NoActionBar
    val dialog = Dialog(activity, theme)
    val context = dialog.context
    val prefs = activity.getSharedPreferences(X_PREFS, 0)
    val bg = if (dark) Color.BLACK else Color.WHITE
    val fg = if (dark) Color.WHITE else Color.BLACK
    fun dp(size: Int) = (size * context.resources.displayMetrics.density).toInt()
    val root = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        fitsSystemWindows = true
        setBackgroundColor(bg)
    }
    root.addView(Toolbar(context).apply {
        setTitle(R.string.morphe_settings_title)
        setTitleTextColor(fg)
        navigationIcon = context.getDrawable(R.drawable.morphe_settings_toolbar_arrow_left)?.mutate()?.apply { setTint(fg) }
        setNavigationContentDescription(android.R.string.cancel)
        setNavigationOnClickListener { dialog.dismiss() }
        elevation = dp(2).toFloat()
        setBackgroundColor(bg)
    }, -1, dp(56))
    val body = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    root.addView(ScrollView(context).apply { addView(body) }, -1, -1)
    fun label(value: String, size: Int) = TextView(context).apply {
        text = value
        textSize = size.toFloat()
        if (size >= 16) setTextColor(fg)
    }
    fun heading(value: String) {
        body.addView(label(value, 14).apply {
            setPadding(dp(20), dp(22), dp(20), dp(6))
            setTextColor(if (dark) 0xff80caff.toInt() else 0xff0068a5.toInt())
        })
    }
    val restart = Button(context).apply {
        text = text("重启 X", "Restart X")
        visibility = View.GONE
        setOnClickListener { Utils.restartApp(activity) }
    }
    val titles = TAB_NAMES.zip(if (zh) listOf("首页", "探索", "Grok", "通知", "私信", "社群", "空间")
        else listOf("Home", "Explore", "Grok", "Notifications", "Messages", "Communities", "Spaces")).toMap()
    fun option(key: String, title: String, hint: String, help: String) {
        fun read() = prefs.getString(key, "").orEmpty()
        fun describe(value: String) = when {
            value.isBlank() -> help
            key == X_TABS -> labels(value).joinToString("  ·  ") { titles[it] ?: it }
            else -> value
        }
        val summary = label(describe(read()), 14)
        fun save(value: String) {
            if (value == read()) return
            prefs.edit().putString(key, value).apply()
            summary.text = describe(value)
            restart.visibility = View.VISIBLE
        }
        body.addView(LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(14), dp(20), dp(14))
            addView(label(title, 17))
            addView(summary)
            val attr = android.util.TypedValue()
            context.theme.resolveAttribute(android.R.attr.selectableItemBackground, attr, true)
            setBackgroundResource(attr.resourceId)
            setOnClickListener {
                if (key == X_TABS) {
                    editTabs(context, title, titles, labels(read()), zh, ::save)
                    return@setOnClickListener
                }
                val input = EditText(context).apply {
                    setSingleLine()
                    this.hint = hint
                    setText(read())
                    selectAll()
                }
                val edit = AlertDialog.Builder(context).setTitle(title).setMessage(help)
                    .setView(FrameLayout(context).apply {
                        setPadding(dp(20), 0, dp(20), 0)
                        addView(input)
                    }).setNegativeButton(android.R.string.cancel, null)
                    .setPositiveButton(android.R.string.ok, null).show()
                edit.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                    val value = input.text.toString().trim()
                    if (key == X_SHARE_DOMAIN && value.isNotEmpty() && !validDomain(value)) {
                        input.error = help
                    } else {
                        save(value)
                        edit.dismiss()
                    }
                }
            }
        })
    }
    heading(text("布局", "Layout"))
    option(X_TABS, text("底部导航栏顺序", "Visible tabs and order"), "",
        text("选择要显示的标签并调整顺序。默认跟随 X。", "Select and reorder tabs. Defaults to X’s layout."))
    option(X_DRAWER, text("隐藏侧边栏项目", "Hidden sidebar items"), text("书签, 列表", "Bookmarks, Lists"),
        text("输入侧边栏显示的完整名称，用逗号分隔。", "Enter exact sidebar titles separated by commas."))
    heading(text("分享", "Sharing"))
    option(X_SHARE_DOMAIN, text("分享域名", "Sharing domain"), "fxtwitter.com",
        text("只输入域名，例如 fxtwitter.com。", "Enter a hostname such as fxtwitter.com."))
    body.addView(label(text("清空可恢复默认值。请在 NexAlloy 开启对应补丁，重启 X 生效。",
        "Clear a value to reset it. Enable the corresponding patches in NexAlloy and restart X to apply changes."), 14)
        .apply { setPadding(dp(20), dp(24), dp(20), dp(24)) })
    body.addView(restart)
    dialog.setContentView(root)
    dialog.window?.apply {
        setBackgroundDrawable(ColorDrawable(bg))
        clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        setWindowAnimations(0)
        statusBarColor = bg
        navigationBarColor = bg
        if (!dark) decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
    }
    dialog.show()
    dialog.window?.setLayout(-1, -1)
    active = WeakReference(dialog)
}

private fun editTabs(
    context: android.content.Context, title: String, titles: Map<String, String>,
    saved: List<String>, zh: Boolean, save: (String) -> Unit,
) {
    val order = (saved + TAB_NAMES).filter { it in titles }.distinct().toMutableList()
    val visible = saved.ifEmpty { TAB_NAMES }.toMutableSet().apply { add("HOME") }
    val list = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    val size = (48 * context.resources.displayMetrics.density).toInt()
    val edit = AlertDialog.Builder(context).setTitle(title)
        .setMessage(if (zh) "仅显示当前账号可用的标签，首页始终保留。" else "Only tabs available to your account appear. Home stays visible.")
        .setView(ScrollView(context).apply { addView(list) })
        .setNeutralButton(if (zh) "恢复默认" else "Reset") { _, _ -> save("") }
        .setNegativeButton(android.R.string.cancel, null)
        .setPositiveButton(android.R.string.ok) { _, _ -> save(order.filter(visible::contains).joinToString(",")) }
        .show()
    fun refresh() {
        edit.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled = validTabOrder(order.filter(visible::contains))
        list.removeAllViews()
        order.forEachIndexed { index, tab ->
            val row = LinearLayout(context).apply {
                gravity = android.view.Gravity.CENTER_VERTICAL
                setPaddingRelative(size / 3, 0, size / 4, 0)
            }
            row.addView(CheckBox(context).apply {
                text = titles[tab]
                isChecked = tab in visible
                isEnabled = tab != "HOME"
                setOnCheckedChangeListener { _, checked ->
                    if (checked) visible.add(tab) else visible.remove(tab)
                    edit.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled = visible.size >= 2
                }
            }, LinearLayout.LayoutParams(0, size, 1f))
            for (offset in listOf(-1, 1)) {
                row.addView(Button(context, null, android.R.attr.borderlessButtonStyle).apply {
                    text = if (offset < 0) "↑" else "↓"
                    textSize = 22f
                    setPadding(0, 0, 0, 0)
                    contentDescription = titles.getValue(tab) + if (offset < 0) {
                        if (zh) "上移" else " move up"
                    } else if (zh) "下移" else " move down"
                    isEnabled = index + offset in order.indices
                    setOnClickListener {
                        java.util.Collections.swap(order, index, index + offset)
                        refresh()
                    }
                }, size, size)
            }
            list.addView(row)
        }
    }
    refresh()
}

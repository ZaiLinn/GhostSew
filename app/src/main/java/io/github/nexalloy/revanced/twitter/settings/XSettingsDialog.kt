package io.github.nexalloy.revanced.twitter.settings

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
    fun option(key: String, title: String, hint: String, help: String) {
        fun read() = prefs.getString(key, "").orEmpty()
        val summary = label(read().ifBlank { help }, 14)
        body.addView(LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(14), dp(20), dp(14))
            addView(label(title, 17))
            addView(summary)
            val attr = android.util.TypedValue()
            context.theme.resolveAttribute(android.R.attr.selectableItemBackground, attr, true)
            setBackgroundResource(attr.resourceId)
            setOnClickListener {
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
                    val normalized = if (key == X_TABS) labels(value).joinToString(", ") else value
                    if (key == X_SHARE_DOMAIN && value.isNotEmpty() && !validDomain(value) ||
                        key == X_TABS && value.isNotEmpty() && !validTabOrder(labels(value))) {
                        input.error = help
                    } else {
                        prefs.edit().putString(key, normalized).apply()
                        summary.text = normalized.ifBlank { help }
                        edit.dismiss()
                    }
                }
            }
        })
    }
    heading(text("布局", "Layout"))
    option(X_TABS, text("底部导航栏顺序", "Visible tabs and order"), "HOME, EXPLORE, NOTIFICATIONS, DM",
        text("按顺序输入要显示的标签，用逗号分隔。保留首页和至少一个其他标签。可选项有 ", "List visible tabs in order, including at least one besides Home. Choose from ") + TAB_NAMES.joinToString(", "))
    option(X_DRAWER, text("隐藏侧边栏项目", "Hidden sidebar items"), text("书签, 列表", "Bookmarks, Lists"),
        text("输入侧边栏显示的完整名称，用逗号分隔。", "Enter exact sidebar titles separated by commas."))
    heading(text("分享", "Sharing"))
    option(X_SHARE_DOMAIN, text("分享域名", "Sharing domain"), "fxtwitter.com",
        text("只输入域名，例如 fxtwitter.com。", "Enter a hostname such as fxtwitter.com."))
    body.addView(label(text("清空可恢复默认值。请在 NexAlloy 开启对应补丁，重启 X 生效。",
        "Clear a value to reset it. Enable the corresponding patches in NexAlloy and restart X to apply changes."), 14)
        .apply { setPadding(dp(20), dp(24), dp(20), dp(24)) })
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

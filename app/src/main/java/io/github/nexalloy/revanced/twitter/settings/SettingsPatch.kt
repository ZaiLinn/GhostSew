package io.github.nexalloy.revanced.twitter.settings

import android.content.Context
import app.morphe.extension.shared.Utils
import app.morphe.extension.reddit.settings.preference.RedditSettingsStyle
import de.robv.android.xposed.XC_MethodReplacement
import io.github.nexalloy.*
import io.github.nexalloy.revanced.twitter.links.X_SHARE_DOMAIN
import java.lang.reflect.Modifier
import java.lang.reflect.Proxy

internal const val X_PREFS = "morphe_prefs"

internal fun PatchExecutor.xOption(key: String): String {
    val prefs = appContext.getSharedPreferences(X_PREFS, Context.MODE_PRIVATE)
    // Older releases stored the sharing domain in the module. An explicit blank is a reset.
    if (key == X_SHARE_DOMAIN && !prefs.contains(key)) {
        val previous = getPatchString(key)
        if (previous.isNotEmpty()) prefs.edit().putString(key, previous).apply()
    }
    return prefs.getString(key, "").orEmpty()
}

internal fun ClassLoader.xUnit(): Any {
    val type = loadClass("kotlin.Unit")
    return type.declaredFields.single { it.type == type && Modifier.isStatic(it.modifiers) }
        .apply { isAccessible = true }.get(null)!!
}

// Reuse NewX's native Compose row bindings. Both entries show the same in-process dialog.
internal val XSettings = patch(name = "<X Morphe settings>") {
    dependsOn(ExtensionResourceHook)
    RedditSettingsStyle::class.java.getDeclaredMethod("isModernStyle")
        .hookMethod(XC_MethodReplacement.returnConstant(true))
    // Screen rows match the YouTube main screen, which has no trailing caret.
    RedditSettingsStyle.hideScreenRowCarets = true
    xOption(X_SHARE_DOMAIN)
    val item = SettingsItemConstructor.constructor
    val icon = ::SettingsIconConstructor.constructor.newInstance(R.drawable.morphe_settings_icon_reddit)
    val title = ::SettingsTitleConstructor.constructor.newInstance(R.string.morphe_settings_title)
    val unit = classLoader.xUnit()
    val click = Proxy.newProxyInstance(classLoader, arrayOf(item.parameterTypes[5])) { proxy, method, args ->
        when (method.name) {
            "invoke" -> {
                Utils.getActivity()?.let { showXSettings(it) }
                unit
            }
            "hashCode" -> System.identityHashCode(proxy)
            "equals" -> proxy === args?.firstOrNull()
            else -> "Morphe"
        }
    }
    val row = item.newInstance(title, null, icon, null, false, click, null, null)
    val rows = ::SettingsSectionRows.field
    SettingsMenu.hookMethod {
        after { param ->
            val section = (param.result as? List<*>)?.lastOrNull() ?: return@after
            if (!rows.declaringClass.isInstance(section)) return@after
            val original = rows.get(section) as? List<*> ?: return@after
            if (row !in original) rows.set(section, original + row)
        }
    }
    val settingsIcon = ::NativeSettingsIcon.field.get(null)
    fun insert(method: java.lang.reflect.Method, args: Array<Any?>, label: Int, image: Int) {
        if (args[image] !== settingsIcon) return
        val extra = args.copyOf()
        extra[image] = icon
        extra[label] = appContext.getString(R.string.morphe_settings_title)
        extra[2] = click
        method.invoke(null, *extra)
    }
    val menu = DrawerMenuRow.method
    DrawerMenu.method.hookMethod(scopedHook(menu) {
        after { insert(menu, it.args, 0, 1) }
    })
    val footer = DrawerFooterRow.method
    DrawerFooter.method.hookMethod(scopedHook(footer) {
        after { insert(footer, it.args, 3, 0) }
    })
}

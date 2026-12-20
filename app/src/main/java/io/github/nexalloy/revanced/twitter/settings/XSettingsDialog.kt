@file:Suppress("DEPRECATION")

package io.github.nexalloy.revanced.twitter.settings

import android.app.Activity
import android.content.Context
import android.preference.Preference
import android.preference.PreferenceGroup
import android.preference.PreferenceScreen
import android.preference.SwitchPreference
import android.widget.EditText
import android.widget.Toast
import app.morphe.extension.reddit.settings.RedditActivityHook
import app.morphe.extension.reddit.settings.preference.RedditPreferenceFragment
import app.morphe.extension.shared.settings.preference.AbstractPreferenceFragment
import app.morphe.extension.shared.settings.preference.SettingsGroupCategory
import app.morphe.extension.shared.ui.CustomDialog
import app.morphe.extension.youtube.settings.preference.NavigationButtonsOrderPreference
import app.morphe.extension.youtube.settings.preference.YouTubeSettingsGroupCategory
import io.github.nexalloy.R
import io.github.nexalloy.revanced.twitter.custom.*
import io.github.nexalloy.revanced.twitter.links.X_SHARE_DOMAIN
import io.github.nexalloy.revanced.twitter.links.validDomain

internal fun showXSettings(activity: Activity) {
    RedditActivityHook.showSettingsDialog(activity, XSettingsDialog())
}

class XSettingsDialog : RedditActivityHook.MorpheSettingsDialog() {
    override fun createSettingsFragment() = XPreferences()
}

class XPreferences : RedditPreferenceFragment() {
    override fun createCategoryFragment() = XPreferences()

    override fun screens() = arrayOf(
        arrayOf("navigationBar", "morphe_screen_navigation_bar_title", "morphe_settings_screen_08_swipe_controls_bold"),
        arrayOf("sidebar", "morphe_screen_sidebar_title", "morphe_settings_screen_00_about_bold"),
        arrayOf("sharing", "morphe_share_link_domain_title", "morphe_settings_screen_11_misc_bold"),
    )

    override fun addScreenRows(root: PreferenceScreen) {
        // Same section look as the YouTube main screen: bold titles with a line between sections.
        val layout = YouTubeSettingsGroupCategory(root.context).apply { setTitle(R.string.morphe_screen_layout_title) }
        val sharing = YouTubeSettingsGroupCategory(root.context).apply { setTitle(R.string.x_sharing) }
        root.addPreference(layout)
        root.addPreference(sharing)
        for (spec in screens()) addScreenRow(if (spec[0] == "sharing") sharing else layout, spec)
    }

    private fun read(key: String) = preferenceManager.sharedPreferences.getString(key, "").orEmpty()

    private fun save(key: String, value: String) {
        if (read(key) == value) return
        preferenceManager.sharedPreferences.edit().putString(key, value).apply()
        AbstractPreferenceFragment.setRestartNeeded()
    }

    override fun newCategory(context: Context, screen: PreferenceScreen, key: String): PreferenceGroup {
        val group = SettingsGroupCategory(context)
        group.setTitle(when (key) {
            "navigationBar" -> R.string.x_navigation_buttons
            "sidebar" -> R.string.x_sidebar_items
            else -> R.string.x_shared_links
        })
        screen.addPreference(group)
        when (key) {
            "navigationBar" -> navigation(group)
            "sidebar" -> sidebar(group)
            "sharing" -> sharing(group)
        }
        return group
    }

    private fun sidebar(group: PreferenceGroup) {
        val hidden = labels(read(X_DRAWER)).toMutableSet()
        val titles = drawerTitles.toList().ifEmpty {
            // Settings can open before the drawer has ever been composed.
            listOf("drawer_profile_title", "drawer_subscription_title", "drawer_calls_title",
                "drawer_communities_title", "drawer_history_title", "drawer_lists",
                "creator_studio_drawer_menu_title").mapNotNull {
                val id = resources.getIdentifier(it, "string", "com.twitter.android")
                if (id != 0) getString(id) else null
            }
        }
        for (title in (titles + hidden).distinctBy { it.uppercase() }) {
            val id = title.uppercase()
            if (!hideDrawerTitle(title, setOf(id))) continue
            group.addPreference(SwitchPreference(group.context).apply {
                key = "x_hide_$id"
                isPersistent = false
                this.title = getString(R.string.x_hide_item, title)
                isChecked = id in hidden
                setOnPreferenceChangeListener { _, value ->
                    if (value == true) hidden.add(id) else hidden.remove(id)
                    save(X_DRAWER, hidden.joinToString("\n"))
                    true
                }
            })
        }
    }

    private fun navigation(group: PreferenceGroup) {
        val tabs = availableTabs.ifEmpty { TAB_NAMES }
        val names = TAB_NAMES.zip(listOf("Home", "Explore", "Grok", "Notifications", "Messages", "Communities", "Spaces")).toMap()
        val saved = labels(read(X_TABS))
        val order = (saved + tabs).distinct().filter { it in tabs }.toMutableList()
        val visible = (if (saved.isEmpty()) tabs else saved.filter { it in tabs }).toMutableSet()
        visible.add("HOME")
        fun persist() = save(X_TABS, order.filter(visible::contains).joinToString(","))
        val sort = Preference(group.context).apply {
            key = "x_sort_tabs"
            setTitle(R.string.morphe_navigation_buttons_order_title)
            setOnPreferenceClickListener {
                NavigationButtonsOrderPreference.showOrderDialog(context, title,
                    order.associateWith { names[it] ?: it }, visible.toList(), { updated ->
                        order.clear()
                        order.addAll(updated)
                        persist()
                    }, {
                        order.clear()
                        order.addAll(tabs)
                        persist()
                    })
                true
            }
        }
        group.addPreference(sort)
        for (id in tabs.filterNot { it == "HOME" }) {
            group.addPreference(SwitchPreference(group.context).apply {
                key = "x_hide_tab_$id"
                isPersistent = false
                title = getString(R.string.x_hide_item, names[id] ?: id)
                isChecked = id !in visible
                setOnPreferenceChangeListener { _, checked ->
                    if (checked == true && visible.size <= 2) {
                        Toast.makeText(context, R.string.x_min_tabs, Toast.LENGTH_SHORT).show()
                        false
                    } else {
                        if (checked == true) visible.remove(id) else visible.add(id)
                        persist()
                        true
                    }
                }
            })
        }
    }

    private fun sharing(group: PreferenceGroup) {
        group.addPreference(Preference(group.context).apply {
            key = X_SHARE_DOMAIN
            isPersistent = false
            setTitle(R.string.morphe_share_link_custom_domain_title)
            fun update(value: String) {
                save(X_SHARE_DOMAIN, value)
                summary = value.ifBlank { "x.com" }
            }
            summary = read(X_SHARE_DOMAIN).ifBlank { "x.com" }
            setOnPreferenceClickListener {
                val input = EditText(context).apply {
                    setSingleLine()
                    hint = "fxtwitter.com"
                    setText(read(X_SHARE_DOMAIN))
                    selectAll()
                }
                CustomDialog.create(context, title, null, input, null, {
                    val value = input.text.toString().trim()
                    if (value.isEmpty() || validDomain(value)) update(value)
                    else Toast.makeText(context, R.string.x_invalid_domain, Toast.LENGTH_SHORT).show()
                }, {}, getString(R.string.morphe_settings_reset), { update("") }, true).first.show()
                true
            }
        })
    }
}

package io.github.nexalloy.revanced.twitter.custom

internal const val X_TABS = "x_visible_tabs"
internal const val X_DRAWER = "x_hidden_drawer_titles"

internal fun labels(value: String) = value.split(',', '，', '\n')
    .map { it.trim().uppercase() }.filter { it.isNotEmpty() }.distinct()

internal fun visibleTabs(tabs: List<*>, selected: Any?, order: List<String>): List<*> {
    if (order.isEmpty() || tabs.any { it !is Enum<*> }) return tabs
    val available = tabs.filterIsInstance<Enum<*>>().associateBy { it.name }
    val home = available["HOME"] ?: return tabs
    val result = order.mapNotNull(available::get).toMutableList()
    if (home !in result) result.add(0, home)
    if (result.size < 2) return tabs
    // A deep link can open a hidden tab. Keep the selected index valid until the user leaves.
    if (selected is Enum<*> && selected in tabs && selected !in result) result.add(selected)
    return if (result == tabs) tabs else result
}

internal fun hideDrawerTitle(title: String, hidden: Set<String>): Boolean {
    val key = title.trim().uppercase()
    return key != "MORPHE" && key in hidden && "SETTINGS" !in key && "设置" !in key && "設定" !in key
}

internal val TAB_NAMES = listOf("HOME", "EXPLORE", "GROK", "NOTIFICATIONS", "DM", "COMMUNITIES", "SPACES")

/** Union of tabs seen so far, in X's canonical tab order with unknown tabs last. */
internal fun mergeTabs(known: List<String>, seen: List<String>): List<String> =
    (known + seen).distinct().sortedBy { TAB_NAMES.indexOf(it).let { i -> if (i < 0) Int.MAX_VALUE else i } }

internal fun validTabOrder(order: List<String>) = order.all { it in TAB_NAMES } && order.any { it != "HOME" }

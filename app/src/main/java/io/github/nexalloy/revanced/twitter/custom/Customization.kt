package io.github.nexalloy.revanced.twitter.custom

import io.github.nexalloy.hookMethod
import io.github.nexalloy.revanced.twitter.settings.xOption
import io.github.nexalloy.revanced.twitter.settings.NativeSettingsIcon
import io.github.nexalloy.patch
import io.github.nexalloy.revanced.twitter.downloads.photoCdnUri

val XBottomNavigation = patch(
    name = "Custom bottom navigation",
    description = "Choose visible tabs and their order in X’s Morphe settings. Home stays available.",
    use = false,
) {
    val order = labels(xOption(X_TABS))
    // Both classic and glass renderers read the tab map. Never mutate X's input.
    XLandingConstructor.constructor.hookMethod {
        before { param ->
            val tabs = param.args[3] as? LinkedHashMap<*, *> ?: return@before
            val keys = tabs.keys.toList()
            if (keys.isNotEmpty() && keys.all { it is Enum<*> }) {
                // X can rebuild the landing screen from an already filtered map, so never forget
                // a tab seen earlier: settings must still offer hidden tabs to bring them back.
                availableTabs = mergeTabs(availableTabs, keys.map { (it as Enum<*>).name })
            }
            val visible = visibleTabs(keys, null, order)
            if (visible !== keys) param.args[3] = visible.associateWithTo(LinkedHashMap()) { tabs[it] }
        }
    }
}

@Volatile internal var availableTabs = emptyList<String>()
internal val drawerTitles = linkedSetOf<String>()

val XSidebar = patch(
    name = "Custom sidebar",
    description = "Choose which sidebar rows to hide in X’s Morphe settings.",
    use = false,
) {
    val hidden = labels(xOption(X_DRAWER)).toSet()
    val settingsIcon = ::NativeSettingsIcon.field.get(null)
    for (row in ::xDrawerRows.dexMethodList.map { it.toMethod() }) {
        val index = row.parameterTypes.indexOf(String::class.java)
        row.hookMethod {
            before { param ->
                if (param.args.any { it === settingsIcon }) return@before
                val title = param.args[index] as? String ?: return@before
                if (title.isNotBlank() && title != "Morphe") drawerTitles.add(title)
                if (hideDrawerTitle(title, hidden)) param.result = null
            }
        }
    }
}

val XOriginalImages = patch(
    name = "Load original images",
    description = "Request original sizes for post photos. This can increase data and memory use.",
    use = false,
) {
    XImageUrl.method.hookMethod {
        before { param ->
            if (photoCdnUri(param.args[0] as? String) != null) param.args[1] = "orig"
        }
    }
}

val XHighQuality = patch(
    name = "Prefer HD playback",
    description = "Prefer higher bitrates during adaptive playback. This can increase data use and buffering.",
    use = false,
) {
    XAdaptiveTrack.method.hookMethod {
        before { param ->
            // Keep Media3's exclusion checks, buffer policy and any higher measured budget.
            param.args[1] = (param.args[1] as Long).coerceAtLeast(12_000_000L)
        }
    }
}

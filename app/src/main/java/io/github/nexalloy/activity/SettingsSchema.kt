package io.github.nexalloy.activity

import android.content.SharedPreferences
import android.content.pm.PackageInfo
import androidx.annotation.StringRes
import io.github.nexalloy.AppPatchInfo
import io.github.nexalloy.Patch
import io.github.nexalloy.R
import io.github.nexalloy.morphe.reddit.REDDIT_PACKAGE
import io.github.nexalloy.morphe.reddit.redditPatchesForVersion
import io.github.nexalloy.revanced.twitch.TWITCH_PACKAGE
import io.github.nexalloy.revanced.twitch.EmoteProvider
import io.github.nexalloy.revanced.twitch.TWITCH_ANIMATION_DEFAULT
import io.github.nexalloy.revanced.twitch.TWITCH_PREF_ANIMATION_LIMIT
import io.github.nexalloy.revanced.twitch.TWITCH_PREF_EMOTE_SCALE
import io.github.nexalloy.revanced.twitch.TWITCH_PREF_MAX_QUALITY
import io.github.nexalloy.revanced.twitch.TWITCH_PREF_SPAM_KEYWORDS
import io.github.nexalloy.revanced.twitter.X_PACKAGE
import io.github.nexalloy.revanced.twitter.links.X_SHARE_DOMAIN

internal sealed interface SettingItem {
    val key: String
    val title: String
    val description: String
}

internal data class PatchToggle(
    override val key: String,
    override val title: String,
    override val description: String,
    val defaultValue: Boolean,
) : SettingItem

internal data class ChoiceSetting(
    override val key: String,
    override val title: String,
    override val description: String,
    val defaultValue: String,
    val options: List<Pair<String, String>>,
) : SettingItem

internal data class TextSetting(
    override val key: String,
    override val title: String,
    override val description: String,
    val defaultValue: String = "",
    val hint: String = "",
) : SettingItem

internal data class SettingSection(
    @StringRes val titleRes: Int,
    val items: List<SettingItem>,
)

internal data class SettingsState(
    val booleans: Map<String, Boolean>,
    val strings: Map<String, String> = emptyMap(),
) {
    fun bool(key: String, default: Boolean = false): Boolean = booleans[key] ?: default

    fun string(key: String, default: String = ""): String = strings[key] ?: default

    fun withBooleans(updates: Map<String, Boolean>): SettingsState =
        copy(booleans = booleans + updates)

    fun withStrings(updates: Map<String, String>): SettingsState =
        copy(strings = strings + updates)
}

internal fun AppPatchInfo.userPatches(): List<Patch> =
    patches.filter { it.isToggleable }

internal fun appExtraSettings(packageName: String): List<SettingItem> = when (packageName) {
    X_PACKAGE -> listOf(
        TextSetting(
            key = X_SHARE_DOMAIN,
            title = "Sharing domain",
            description = "Enter a hostname such as fxtwitter.com and enable Custom sharing domain. Leave blank to keep X links.",
            hint = "fxtwitter.com",
        ),
    )
    TWITCH_PACKAGE -> EmoteProvider.entries.map { provider ->
        ChoiceSetting(
            key = provider.preferenceKey,
            title = "${provider.title} emotes",
            description = "Load global and channel emotes from ${provider.title}.",
            defaultValue = "on",
            options = listOf("on" to "Enabled", "off" to "Disabled"),
        )
    } + listOf(
        ChoiceSetting(
            key = TWITCH_PREF_ANIMATION_LIMIT,
            title = "Chat animation limit",
            description = "Limits animations in chat messages only. The input, suggestions and picker always play animated emotes.",
            defaultValue = TWITCH_ANIMATION_DEFAULT,
            options = listOf(
                TWITCH_ANIMATION_DEFAULT to "All animated emotes (default)",
                "0" to "Static chat only", "4" to "4", "8" to "8", "16" to "16", "32" to "32",
            ),
        ),
        ChoiceSetting(
            key = TWITCH_PREF_EMOTE_SCALE,
            title = "Third-party emote size",
            description = "Height scale for third-party emotes in chat and input.",
            defaultValue = "1.85",
            options = listOf(
                "1.5" to "Compact (1.5x)",
                "1.85" to "Default (1.85x)",
                "2.1" to "Large (2.1x)",
            ),
        ),
        ChoiceSetting(
            key = TWITCH_PREF_MAX_QUALITY,
            title = "Target video quality",
            description = "Preferred cap when Lock highest video quality is enabled.",
            defaultValue = "0",
            options = listOf(
                "0" to "Highest (Source)",
                "1080" to "1080p",
                "720" to "720p",
            ),
        ),
        TextSetting(
            key = TWITCH_PREF_SPAM_KEYWORDS,
            title = "Chat filter keywords",
            description = "Comma- or newline-separated keywords to hide when Filter chat spam is enabled.",
            defaultValue = "",
            hint = "promo, !raffle, keyword",
        ),
    )
    else -> emptyList()
}

internal fun AppPatchInfo.availableSettings(
    installedPackage: PackageInfo?,
    prefs: SharedPreferences?,
): AppPatchInfo {
    if (installedPackage == null) return this
    val forceAll = packageName == REDDIT_PACKAGE &&
        runCatching { prefs?.getBoolean("force_all_reddit_patches", false) }.getOrNull() == true
    return forHostVersion(installedPackage.versionName, forceAll)
}

internal fun AppPatchInfo.forHostVersion(version: String?, forceAllReddit: Boolean = false): AppPatchInfo {
    val candidates = if (packageName == REDDIT_PACKAGE) {
        redditPatchesForVersion(version, forceAllPatches = forceAllReddit)
    } else patches
    if (candidates === patches && candidates.all { it.supportsVersion(version) }) return this
    return AppPatchInfo(appName, packageName) {
        candidates.filter { it.supportsVersion(version) }.toTypedArray()
    }
}

internal fun defaultSettingsState(appPatchInfo: AppPatchInfo): SettingsState {
    val extra = appExtraSettings(appPatchInfo.packageName)
    val strings = buildMap {
        for (item in extra) {
            when (item) {
                is ChoiceSetting -> put(item.key, item.defaultValue)
                is TextSetting -> put(item.key, item.defaultValue)
                is PatchToggle -> Unit
            }
        }
    }
    return SettingsState(
        booleans = appPatchInfo.userPatches().associate { it.name to it.use },
        strings = strings,
    )
}

internal fun readSettingsState(
    appPatchInfo: AppPatchInfo,
    prefs: SharedPreferences,
): SettingsState {
    val defaults = defaultSettingsState(appPatchInfo)
    val booleans = defaults.booleans.mapValues { (key, defaultValue) ->
        prefs.getBoolean(key, defaultValue)
    }
    val strings = defaults.strings.mapValues { (key, defaultValue) ->
        prefs.getString(key, defaultValue) ?: defaultValue
    }
    return SettingsState(booleans = booleans, strings = strings)
}

internal fun writeSettingsState(
    prefs: SharedPreferences,
    state: SettingsState,
) {
    val editor = prefs.edit()
    state.booleans.forEach { (key, value) -> editor.putBoolean(key, value) }
    state.strings.forEach { (key, value) -> editor.putString(key, value) }
    editor.apply()
}

internal fun countActivePatches(
    appPatchInfo: AppPatchInfo,
    state: SettingsState,
): Int = appPatchInfo.userPatches().count { patch -> state.bool(patch.name, patch.use) }

internal fun buildSettingsSections(appPatchInfo: AppPatchInfo): List<SettingSection> = buildList {
    val extra = appExtraSettings(appPatchInfo.packageName)
    if (extra.isNotEmpty()) add(SettingSection(R.string.settings_section_options, extra))
    val remaining = appPatchInfo.userPatches().toMutableSet()
    if (appPatchInfo.packageName == "com.instagram.android") {
        for ((title, group) in instagramSettingGroups()) {
            val toggles = group.filter(remaining::remove).map { it.toToggle() }
            if (toggles.isNotEmpty()) add(SettingSection(title, toggles))
        }
    }
    // Keep new or uncategorized patches visible until assigned to a section.
    val items = remaining.sortedBy { it.name }.map { it.toToggle() }
    if (items.isNotEmpty()) add(SettingSection(R.string.settings_section_patches, items))
}

private fun Patch.toToggle(): PatchToggle = PatchToggle(
    key = name,
    title = name,
    description = description,
    defaultValue = use,
)

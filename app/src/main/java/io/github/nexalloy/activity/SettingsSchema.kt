package io.github.nexalloy.activity

import android.content.SharedPreferences
import android.content.pm.PackageInfo
import androidx.annotation.StringRes
import io.github.nexalloy.AppPatchInfo
import io.github.nexalloy.Patch
import io.github.nexalloy.R
import io.github.nexalloy.morphe.reddit.REDDIT_PACKAGE
import io.github.nexalloy.morphe.reddit.redditPatchesForVersion

internal data class PatchToggle(
    val key: String,
    val title: String,
    val description: String,
    val defaultValue: Boolean,
)

internal data class SettingSection(
    @StringRes val titleRes: Int,
    val items: List<PatchToggle>,
)

internal data class SettingsState(
    val booleans: Map<String, Boolean>,
) {
    fun bool(key: String, default: Boolean = false): Boolean = booleans[key] ?: default

    fun withBooleans(updates: Map<String, Boolean>): SettingsState =
        copy(booleans = booleans + updates)
}

internal fun AppPatchInfo.userPatches(): List<Patch> =
    patches.filter { it.isToggleable }

internal fun AppPatchInfo.availableSettings(
    installedPackage: PackageInfo?,
    prefs: SharedPreferences?,
): AppPatchInfo {
    if (packageName != REDDIT_PACKAGE || installedPackage == null) return this
    val forceAll = runCatching { prefs?.getBoolean("force_all_reddit_patches", false) }
        .getOrNull() ?: false
    return AppPatchInfo(appName, packageName) {
        redditPatchesForVersion(installedPackage.versionName, forceAllPatches = forceAll)
    }
}

internal fun defaultSettingsState(appPatchInfo: AppPatchInfo): SettingsState =
    SettingsState(booleans = appPatchInfo.userPatches().associate { it.name to it.use })

internal fun readSettingsState(
    appPatchInfo: AppPatchInfo,
    prefs: SharedPreferences,
): SettingsState {
    val defaults = defaultSettingsState(appPatchInfo)
    val booleans = defaults.booleans.mapValues { (key, defaultValue) ->
        prefs.getBoolean(key, defaultValue)
    }
    return SettingsState(booleans = booleans)
}

internal fun writeSettingsState(
    prefs: SharedPreferences,
    state: SettingsState,
) {
    val editor = prefs.edit()
    state.booleans.forEach { (key, value) -> editor.putBoolean(key, value) }
    editor.apply()
}

internal fun countActivePatches(
    appPatchInfo: AppPatchInfo,
    state: SettingsState,
): Int = appPatchInfo.userPatches().count { patch -> state.bool(patch.name, patch.use) }

internal fun buildSettingsSections(appPatchInfo: AppPatchInfo): List<SettingSection> {
    val items = appPatchInfo.userPatches()
        .sortedBy { it.name }
        .map { it.toToggle() }
    return if (items.isEmpty()) emptyList() else listOf(SettingSection(R.string.settings_section_patches, items))
}

private fun Patch.toToggle(): PatchToggle = PatchToggle(
    key = name,
    title = name,
    description = description,
    defaultValue = use,
)

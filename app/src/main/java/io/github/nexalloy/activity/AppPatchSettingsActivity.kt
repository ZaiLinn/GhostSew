@file:OptIn(ExperimentalMaterial3Api::class)

package io.github.nexalloy.activity

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageInfo
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.libxposed.service.XposedService
import io.github.nexalloy.AppPatchInfo
import io.github.nexalloy.R
import io.github.nexalloy.appPatchConfigurations
import io.github.nexalloy.common.PatchLoadDiagnostics
import io.github.nexalloy.common.PatchLoadDiagnosticsStore
import io.github.nexalloy.morphe.reddit.REDDIT_PACKAGE
import io.github.nexalloy.morphe.reddit.REDDIT_PORT_VERSION

class AppPatchSettingsActivity : ComponentActivity(), SettingApplication.ServiceStateListener {

    companion object {
        const val ARGUMENT_APP_NAME = "app_name_key"
        const val ARGUMENT_IN_SCOPE = "in_scope_key"
        private const val STATE_UNSAVED_RESTART = "unsaved_restart"
    }

    private lateinit var appPatchInfo: AppPatchInfo
    private var remotePrefs: SharedPreferences? = null
    private var installedPackage: PackageInfo? = null
    private var sections by mutableStateOf(emptyList<SettingSection>())
    private var settingsState by mutableStateOf<SettingsState?>(null)
    private var initialSettingsState by mutableStateOf<SettingsState?>(null)
    private var hasUnsavedRestart by mutableStateOf(false)
    private var isRestarting by mutableStateOf(false)
    private var inScope by mutableStateOf(true)
    private var isInstalled by mutableStateOf(false)
    private var versionName by mutableStateOf<String?>(null)
    private var appIcon by mutableStateOf<ImageBitmap?>(null)
    private var lastDiagnostics by mutableStateOf<PatchLoadDiagnostics?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        val appName = intent.getStringExtra(ARGUMENT_APP_NAME)
        appPatchInfo = appPatchConfigurations.find { it.appName == appName } ?: run {
            finish()
            return
        }

        inScope = intent.getBooleanExtra(ARGUMENT_IN_SCOPE, true)
        hasUnsavedRestart = savedInstanceState?.getBoolean(STATE_UNSAVED_RESTART) ?: false
        refreshPackageInfo()
        refreshDiagnostics()

        setContent {
            GhostSewTheme {
                AppPatchSettingsScreen(
                    appPatchInfo = appPatchInfo,
                    appIcon = appIcon,
                    isInstalled = isInstalled,
                    inScope = inScope,
                    versionName = versionName,
                    lastDiagnostics = lastDiagnostics,
                    sections = sections,
                    state = settingsState,
                    hasChanges = hasUnsavedRestart,
                    isRestarting = isRestarting,
                    onBack = { finish() },
                    onCopyDiagnostics = ::copyDiagnostics,
                    onClearDiagnostics = ::clearDiagnostics,
                    onClearCrashDiagnostics = ::clearCrashDiagnostics,
                    onClearRuntimeErrorDiagnostics = ::clearRuntimeErrorDiagnostics,
                    onRefreshDiagnostics = ::refreshDiagnostics,
                    onTogglePatch = { key, checked ->
                        val prefs = remotePrefs ?: return@AppPatchSettingsScreen
                        val current = settingsState ?: return@AppPatchSettingsScreen
                        writeChanges(current.withBooleans(mapOf(key to checked))) {
                            prefs.edit().putBoolean(key, checked).apply()
                        }
                    },
                    onSetString = { key, value ->
                        val prefs = remotePrefs ?: return@AppPatchSettingsScreen
                        val current = settingsState ?: return@AppPatchSettingsScreen
                        writeChanges(current.withStrings(mapOf(key to value))) {
                            prefs.edit().putString(key, value).apply()
                        }
                    },
                    onResetDefaults = {
                        val prefs = remotePrefs ?: return@AppPatchSettingsScreen
                        val defaults = defaultSettingsState(appPatchInfo.availableSettings(installedPackage, prefs))
                        writeChanges(defaults) { writeSettingsState(prefs, defaults) }
                    },
                    onDisableAll = {
                        val prefs = remotePrefs ?: return@AppPatchSettingsScreen
                        val current = settingsState ?: return@AppPatchSettingsScreen
                        val disabled = current.copy(booleans = current.booleans.mapValues { false })
                        writeChanges(disabled) { writeSettingsState(prefs, disabled) }
                    },
                    onOpenAppInfo = ::openAppInfo,
                    onRestartApp = ::restartApp,
                    onLaunchApp = ::launchApp,
                )
            }
        }
    }

    private inline fun writeChanges(state: SettingsState, write: () -> Unit) {
        runCatching(write).onSuccess {
            settingsState = state
            hasUnsavedRestart = initialSettingsState?.let { state != it } ?: true
        }.onFailure {
            Toast.makeText(this, R.string.settings_write_failed, Toast.LENGTH_SHORT).show()
        }
    }

    private fun launchApp() {
        packageManager.getLaunchIntentForPackage(appPatchInfo.packageName)?.let {
            it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            startActivity(it)
        }
    }

    private fun restartApp() {
        if (isRestarting) return
        val pkg = appPatchInfo.packageName
        if (!Regex("^[a-zA-Z0-9._]+$").matches(pkg)) {
            openAppInfo()
            return
        }
        isRestarting = true
        Thread {
            val stopped = runCatching {
                val process = ProcessBuilder("su", "-c", "am force-stop $pkg")
                    .redirectErrorStream(true)
                    .start()
                val finished = process.waitFor(5, java.util.concurrent.TimeUnit.SECONDS)
                if (!finished) {
                    process.destroyForcibly()
                    false
                } else {
                    process.exitValue() == 0
                }
            }.getOrDefault(false)
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                isRestarting = false
                if (stopped) {
                    initialSettingsState = settingsState
                    hasUnsavedRestart = false
                    launchApp()
                } else {
                    Toast.makeText(this, R.string.settings_restart_failed, Toast.LENGTH_SHORT).show()
                    openAppInfo()
                }
            }
        }.start()
    }

    private fun openAppInfo() {
        startActivity(
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                .setData(Uri.parse("package:${appPatchInfo.packageName}"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }

    private fun refreshDiagnostics() {
        lastDiagnostics = runCatching {
            PatchLoadDiagnosticsStore.read(this, appPatchInfo.packageName)
        }.getOrNull()
    }

    private fun copyDiagnostics(diagnostics: PatchLoadDiagnostics) {
        val clipboard = getSystemService(ClipboardManager::class.java) ?: return
        clipboard.setPrimaryClip(
            ClipData.newPlainText("GhostSew diagnostics", diagnostics.toCopyableReport()),
        )
        Toast.makeText(this, R.string.settings_diagnostics_copied, Toast.LENGTH_SHORT).show()
    }

    private fun clearDiagnostics() {
        runCatching { PatchLoadDiagnosticsStore.clear(this, appPatchInfo.packageName) }
        refreshDiagnostics()
    }

    private fun clearCrashDiagnostics() {
        runCatching { PatchLoadDiagnosticsStore.clearCrash(this, appPatchInfo.packageName) }
        refreshDiagnostics()
    }

    private fun clearRuntimeErrorDiagnostics() {
        runCatching { PatchLoadDiagnosticsStore.clearHookErrors(this, appPatchInfo.packageName) }
        refreshDiagnostics()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(STATE_UNSAVED_RESTART, hasUnsavedRestart)
    }

    override fun onStart() {
        super.onStart()
        if (!::appPatchInfo.isInitialized) return
        refreshPackageInfo()
        refreshDiagnostics()
        SettingApplication.addServiceStateListener(this, true)
    }

    override fun onResume() {
        super.onResume()
        if (!::appPatchInfo.isInitialized) return
        refreshDiagnostics()
    }

    private fun refreshPackageInfo() {
        val pkgInfo = runCatching { packageManager.getPackageInfo(appPatchInfo.packageName, 0) }.getOrNull()
        installedPackage = pkgInfo
        isInstalled = pkgInfo != null
        versionName = pkgInfo?.versionName
        appIcon = if (pkgInfo != null) loadAppIcon(this, appPatchInfo.packageName) else null
    }

    override fun onStop() {
        SettingApplication.removeServiceStateListener(this)
        super.onStop()
    }

    override fun onServiceStateChanged(service: XposedService?) {
        runOnUiThread {
            if (isFinishing || isDestroyed) return@runOnUiThread
            if (service == null) {
                remotePrefs = null
                settingsState = null
                return@runOnUiThread
            }
            val prefs = runCatching { service.getRemotePreferences(appPatchInfo.packageName) }.getOrNull()
            inScope = runCatching { appPatchInfo.packageName in service.scope }.getOrDefault(inScope)
            remotePrefs = prefs
            val available = appPatchInfo.availableSettings(installedPackage, prefs)
            sections = buildSettingsSections(available)
            val loaded = prefs?.let { runCatching { readSettingsState(available, it) }.getOrNull() }
            settingsState = loaded
            if (!hasUnsavedRestart || initialSettingsState == null) {
                initialSettingsState = loaded
            }
        }
    }
}

@Composable
private fun AppPatchSettingsScreen(
    appPatchInfo: AppPatchInfo,
    appIcon: ImageBitmap?,
    isInstalled: Boolean,
    inScope: Boolean,
    versionName: String?,
    lastDiagnostics: PatchLoadDiagnostics?,
    sections: List<SettingSection>,
    state: SettingsState?,
    hasChanges: Boolean,
    isRestarting: Boolean,
    onBack: () -> Unit,
    onCopyDiagnostics: (PatchLoadDiagnostics) -> Unit,
    onClearDiagnostics: () -> Unit,
    onClearCrashDiagnostics: () -> Unit,
    onClearRuntimeErrorDiagnostics: () -> Unit,
    onRefreshDiagnostics: () -> Unit,
    onTogglePatch: (String, Boolean) -> Unit,
    onSetString: (String, String) -> Unit,
    onResetDefaults: () -> Unit,
    onDisableAll: () -> Unit,
    onOpenAppInfo: () -> Unit,
    onRestartApp: () -> Unit,
    onLaunchApp: () -> Unit,
) {
    val haptic = LocalHapticFeedback.current
    var menuExpanded by remember { mutableStateOf(false) }
    var searchOpen by rememberSaveable { mutableStateOf(false) }
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var activeChoice by remember { mutableStateOf<ChoiceSetting?>(null) }
    var activeText by remember { mutableStateOf<TextSetting?>(null) }
    var pendingBulkAction by remember { mutableStateOf<String?>(null) }
    val searchFocusRequester = remember { FocusRequester() }
    val listState = rememberLazyListState()
    val patchFailureReasons = remember(lastDiagnostics) {
        lastDiagnostics?.failedPatches.orEmpty().associate { it.patchName to it.error }
    }

    BackHandler(enabled = searchOpen) {
        searchOpen = false
        searchQuery = ""
    }

    val resources = LocalContext.current.resources
    val filteredSections = remember(sections, searchQuery, resources) {
        val query = searchQuery.trim()
        sections.mapNotNull { section ->
            val category = section.titleRes != R.string.settings_section_options &&
                section.titleRes != R.string.settings_section_patches
            if (query.isEmpty() || (category && resources.getString(section.titleRes).contains(query, ignoreCase = true))) {
                return@mapNotNull section
            }
            val visibleItems = section.items.filter { item ->
                item.title.contains(query, ignoreCase = true) ||
                    item.description.contains(query, ignoreCase = true)
            }
            if (visibleItems.isEmpty()) null else section.copy(items = visibleItems)
        }
    }

    Scaffold(
        modifier = Modifier.imePadding(),
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(
                        onClick = {
                            if (searchOpen) {
                                searchOpen = false
                                searchQuery = ""
                            } else {
                                onBack()
                            }
                        }
                    ) {
                        Icon(NexIcons.ArrowBack, contentDescription = stringResource(R.string.settings_back))
                    }
                },
                title = {
                    if (searchOpen) {
                        LaunchedEffect(Unit) {
                            searchFocusRequester.requestFocus()
                        }
                        TextField(
                            value = searchQuery,
                            onValueChange = { searchQuery = it },
                            placeholder = { Text(stringResource(R.string.settings_search_patches)) },
                            singleLine = true,
                            colors = TextFieldDefaults.colors(
                                focusedContainerColor = Color.Transparent,
                                unfocusedContainerColor = Color.Transparent,
                                focusedIndicatorColor = Color.Transparent,
                                unfocusedIndicatorColor = Color.Transparent,
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .focusRequester(searchFocusRequester),
                        )
                    } else {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (appIcon != null) {
                                Image(
                                    bitmap = appIcon,
                                    contentDescription = null,
                                    modifier = Modifier
                                        .size(30.dp)
                                        .clip(RoundedCornerShape(8.dp)),
                                )
                                Spacer(Modifier.width(10.dp))
                            }
                            Column {
                                Text(
                                    text = appPatchInfo.appName,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (versionName != null) {
                                    Text(
                                        text = "v$versionName",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
                },
                actions = {
                    if (searchOpen) {
                        if (searchQuery.isNotEmpty()) {
                            IconButton(onClick = { searchQuery = "" }) {
                                Icon(NexIcons.Close, contentDescription = stringResource(R.string.settings_clear_search))
                            }
                        }
                    } else {
                        IconButton(onClick = { searchOpen = true }) {
                            Icon(NexIcons.Search, contentDescription = stringResource(R.string.settings_search_patches))
                        }
                        Box {
                            IconButton(onClick = { menuExpanded = true }) {
                                Icon(NexIcons.MoreVert, contentDescription = stringResource(R.string.settings_more_options))
                            }
                            DropdownMenu(
                                expanded = menuExpanded,
                                onDismissRequest = { menuExpanded = false },
                            ) {
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.settings_reset_defaults)) },
                                    enabled = state != null,
                                    onClick = {
                                        menuExpanded = false
                                        pendingBulkAction = "reset"
                                    },
                                )
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.settings_disable_all)) },
                                    enabled = state != null,
                                    onClick = {
                                        menuExpanded = false
                                        pendingBulkAction = "disable"
                                    },
                                )
                                if (isInstalled) {
                                    HorizontalDivider()
                                    DropdownMenuItem(
                                        text = { Text(stringResource(R.string.settings_launch_app, appPatchInfo.appName)) },
                                        onClick = {
                                            menuExpanded = false
                                            onLaunchApp()
                                        },
                                    )
                                    DropdownMenuItem(
                                        text = { Text(stringResource(R.string.settings_app_info)) },
                                        onClick = {
                                            menuExpanded = false
                                            onOpenAppInfo()
                                        },
                                    )
                                }
                            }
                        }
                    }
                },
            )
        },
        bottomBar = {
            AnimatedVisibility(
                visible = hasChanges && isInstalled && inScope,
                enter = slideInVertically { it },
                exit = slideOutVertically { it },
            ) {
                Surface(
                    tonalElevation = 6.dp,
                    shadowElevation = 8.dp,
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .windowInsetsPadding(
                                WindowInsets.safeDrawing.only(
                                    WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom
                                )
                            )
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                    ) {
                        Button(
                            onClick = onRestartApp,
                            enabled = !isRestarting,
                        ) {
                            if (isRestarting) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    strokeWidth = 2.dp,
                                    color = MaterialTheme.colorScheme.onPrimary,
                                )
                                Spacer(Modifier.width(8.dp))
                            }
                            Text(stringResource(R.string.settings_restart_app, appPatchInfo.appName))
                        }
                    }
                }
            }
        },
    ) { innerPadding ->
        if (state == null) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = stringResource(R.string.settings_waiting_service),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else {
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            ) {
                if (!inScope && isInstalled) {
                    item(key = "not_in_scope") {
                        Surface(
                            modifier = Modifier.fillMaxWidth().padding(bottom = 16.dp),
                            shape = RoundedCornerShape(16.dp),
                            color = MaterialTheme.colorScheme.secondaryContainer,
                        ) {
                            Text(
                                text = stringResource(R.string.settings_not_in_scope_banner, appPatchInfo.appName),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                            )
                        }
                    }
                }

                if (appPatchInfo.packageName == REDDIT_PACKAGE &&
                    versionName != null && versionName != REDDIT_PORT_VERSION
                ) {
                    item(key = "reddit_version") {
                        Text(
                            text = stringResource(R.string.settings_reddit_version, versionName, REDDIT_PORT_VERSION),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(start = 4.dp, end = 4.dp, bottom = 16.dp),
                        )
                    }
                }

                val showDiagnosticsCard = lastDiagnostics != null || (isInstalled && inScope)
                if (showDiagnosticsCard) {
                    item(key = "last_diagnostics") {
                        LastLoadDiagnosticsCard(
                            diagnostics = lastDiagnostics,
                            searchQuery = searchQuery,
                            canRestart = isInstalled,
                            isRestarting = isRestarting,
                            onRefresh = onRefreshDiagnostics,
                            onCopy = onCopyDiagnostics,
                            onClearCrash = onClearCrashDiagnostics,
                            onClearRuntimeErrors = onClearRuntimeErrorDiagnostics,
                            onClearAll = onClearDiagnostics,
                            onRestartHost = onRestartApp,
                        )
                    }
                }

                if (filteredSections.isEmpty() && searchQuery.isNotBlank()) {
                    item(key = "no_matches") {
                        Text(
                            text = stringResource(R.string.settings_no_matching_patches),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 4.dp, vertical = 8.dp),
                        )
                    }
                }

                filteredSections.forEachIndexed { sectionIndex, section ->
                    item(key = "section_${section.titleRes}") {
                        Text(
                            text = stringResource(section.titleRes),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(
                                start = 4.dp,
                                top = if (sectionIndex > 0) 16.dp else 0.dp,
                                bottom = 8.dp,
                            ),
                        )
                    }
                    itemsIndexed(section.items, key = { _, item -> item.key }) { index, item ->
                        val top = if (index == 0) 20.dp else 0.dp
                        val bottom = if (index == section.items.lastIndex) 20.dp else 0.dp
                        Surface(
                            shape = RoundedCornerShape(top, top, bottom, bottom),
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                        ) {
                            Column {
                                if (index > 0) {
                                    HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
                                }
                                when (item) {
                                    is PatchToggle -> ToggleRow(
                                        item = item,
                                        checked = state.bool(item.key, item.defaultValue),
                                        onCheckedChange = { checked ->
                                            haptic.performHapticFeedback(
                                                if (checked) HapticFeedbackType.ToggleOn else HapticFeedbackType.ToggleOff
                                            )
                                            onTogglePatch(item.key, checked)
                                        },
                                        failureText = patchFailureReasons[item.key]?.let { error ->
                                            stringResource(R.string.settings_patch_inline_failure, error)
                                        },
                                    )
                                    is ChoiceSetting -> {
                                        val selected = state.string(item.key, item.defaultValue)
                                        val label = item.options.firstOrNull { it.first == selected }?.second ?: selected
                                        OptionRow(
                                            title = item.title,
                                            description = item.description,
                                            valueText = label,
                                            onClick = { activeChoice = item },
                                        )
                                    }
                                    is TextSetting -> {
                                        val currentVal = state.string(item.key, item.defaultValue)
                                        OptionRow(
                                            title = item.title,
                                            description = item.description,
                                            valueText = currentVal.ifBlank { item.hint },
                                            muted = currentVal.isBlank(),
                                            onClick = { activeText = item },
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                item(key = "bottom_pad") {
                    Spacer(Modifier.height(24.dp))
                }
            }
        }
    }

    activeChoice?.let { choice ->
        val selected = state?.string(choice.key, choice.defaultValue) ?: choice.defaultValue
        ChoiceSettingDialog(
            choice = choice,
            selectedValue = selected,
            onSelect = { value ->
                onSetString(choice.key, value)
                activeChoice = null
            },
            onDismiss = { activeChoice = null },
        )
    }

    activeText?.let { setting ->
        val initialValue = state?.string(setting.key, setting.defaultValue) ?: setting.defaultValue
        TextSettingDialog(
            setting = setting,
            initialValue = initialValue,
            onSave = { value ->
                onSetString(setting.key, value)
                activeText = null
            },
            onDismiss = { activeText = null },
        )
    }

    pendingBulkAction?.let { action ->
        val isReset = action == "reset"
        AlertDialog(
            onDismissRequest = { pendingBulkAction = null },
            title = {
                Text(
                    stringResource(
                        if (isReset) R.string.settings_reset_defaults else R.string.settings_disable_all
                    )
                )
            },
            text = {
                Text(
                    stringResource(
                        if (isReset) R.string.settings_reset_defaults_confirm else R.string.settings_disable_all_confirm,
                        appPatchInfo.appName,
                    )
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingBulkAction = null
                        if (isReset) onResetDefaults() else onDisableAll()
                    }
                ) {
                    Text(stringResource(R.string.settings_confirm))
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingBulkAction = null }) {
                    Text(stringResource(R.string.settings_cancel))
                }
            },
        )
    }
}

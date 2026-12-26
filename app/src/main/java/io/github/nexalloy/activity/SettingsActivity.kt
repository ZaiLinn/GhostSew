@file:OptIn(ExperimentalMaterial3Api::class)

package io.github.nexalloy.activity

import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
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
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.morphe.extension.shared.Utils
import app.morphe.extension.shared.settings.preference.about.MorpheAboutPreference
import io.github.libxposed.service.XposedService
import io.github.nexalloy.AppPatchInfo
import io.github.nexalloy.BuildConfig
import io.github.nexalloy.R
import io.github.nexalloy.appPatchConfigurations
import io.github.nexalloy.common.PatchLoadDiagnosticsStore

private enum class ModuleStatus {
    Checking,
    Activated,
    Inactive,
}

private const val SERVICE_BIND_GRACE_MS = 2000L

class SettingsActivity : ComponentActivity(), SettingApplication.ServiceStateListener {

    private var mService by mutableStateOf<XposedService?>(null)
    private var moduleStatus by mutableStateOf(ModuleStatus.Checking)
    private var enabledScope by mutableStateOf<Set<String>?>(null)
    private var hideLauncherIcon by mutableStateOf(false)
    private var refreshTick by mutableIntStateOf(0)

    private val mainHandler = Handler(Looper.getMainLooper())
    private val inactiveTimeout = Runnable {
        if (moduleStatus == ModuleStatus.Checking) {
            moduleStatus = ModuleStatus.Inactive
        }
    }

    private lateinit var aboutPreference: MorpheAboutPreference

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                finishAndRemoveTask()
            }
        })

        Utils.setContext(this)
        @Suppress("DEPRECATION")
        aboutPreference = MorpheAboutPreference(this).apply {
            setTitle(R.string.about_title)
        }
        hideLauncherIcon = isLauncherIconHidden()
        SettingApplication.mService?.let(::applyServiceState)
            ?: mainHandler.postDelayed(inactiveTimeout, SERVICE_BIND_GRACE_MS)

        setContent {
            GhostSewTheme {
                SettingsHomeScreen(
                    moduleStatus = moduleStatus,
                    service = mService,
                    enabledScope = enabledScope,
                    refreshTick = refreshTick,
                    hideLauncherIcon = hideLauncherIcon,
                    onToggleHideIcon = ::toggleLauncherIcon,
                    onOpenAbout = {
                        @Suppress("DEPRECATION")
                        aboutPreference.onPreferenceClickListener?.onPreferenceClick(aboutPreference)
                    },
                    onOpenUrl = ::openUrl,
                    onOpenApp = ::openAppSettings,
                )
            }
        }
    }

    override fun onStart() {
        super.onStart()
        SettingApplication.addServiceStateListener(this, true)
    }

    override fun onResume() {
        super.onResume()
        refreshTick++
    }

    override fun onStop() {
        SettingApplication.removeServiceStateListener(this)
        super.onStop()
    }

    override fun onDestroy() {
        mainHandler.removeCallbacks(inactiveTimeout)
        super.onDestroy()
    }

    override fun onServiceStateChanged(service: XposedService?) {
        runOnUiThread {
            if (isFinishing || isDestroyed) return@runOnUiThread
            applyServiceState(service)
        }
    }

    private fun applyServiceState(service: XposedService?) {
        mService = service
        if (service == null) {
            enabledScope = null
            if (moduleStatus == ModuleStatus.Activated) {
                moduleStatus = ModuleStatus.Inactive
            }
            refreshTick++
            return
        }

        mainHandler.removeCallbacks(inactiveTimeout)
        val activated = runCatching {
            service.getRemotePreferences("prefs")
            service.apiVersion
            enabledScope = runCatching { service.scope.toSet() }.getOrNull()
            true
        }.getOrDefault(false)

        if (!activated) {
            enabledScope = null
        }
        moduleStatus = if (activated) ModuleStatus.Activated else ModuleStatus.Inactive
        refreshTick++
    }

    private fun isLauncherIconHidden(): Boolean {
        val aliasName = ComponentName(this, SettingsActivity::class.java.name + "Alias")
        return packageManager.getComponentEnabledSetting(aliasName) ==
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED
    }

    private fun toggleLauncherIcon() {
        val newHidden = !hideLauncherIcon
        hideLauncherIcon = newHidden
        val aliasName = ComponentName(this, SettingsActivity::class.java.name + "Alias")
        val status = if (newHidden) {
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED
        } else {
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED
        }
        packageManager.setComponentEnabledSetting(aliasName, status, PackageManager.DONT_KILL_APP)
    }

    private fun openUrl(url: String) {
        startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
    }

    private fun openAppSettings(appPatchInfo: AppPatchInfo) {
        val inScope = enabledScope == null || appPatchInfo.packageName in enabledScope!!
        startActivity(
            Intent(this, AppPatchSettingsActivity::class.java).apply {
                putExtra(AppPatchSettingsActivity.ARGUMENT_APP_NAME, appPatchInfo.appName)
                putExtra(AppPatchSettingsActivity.ARGUMENT_IN_SCOPE, inScope)
            }
        )
    }
}

@Composable
private fun SettingsHomeScreen(
    moduleStatus: ModuleStatus,
    service: XposedService?,
    enabledScope: Set<String>?,
    refreshTick: Int,
    hideLauncherIcon: Boolean,
    onToggleHideIcon: () -> Unit,
    onOpenAbout: () -> Unit,
    onOpenUrl: (String) -> Unit,
    onOpenApp: (AppPatchInfo) -> Unit,
) {
    val context = LocalContext.current
    val moduleActivated = moduleStatus == ModuleStatus.Activated
    val scrollBehavior = TopAppBarDefaults.pinnedScrollBehavior()
    val listState = rememberLazyListState()
    var menuExpanded by remember { mutableStateOf(false) }
    var showLicenses by remember { mutableStateOf(false) }

    val appRows = remember(service, moduleActivated, enabledScope, refreshTick) {
        appPatchConfigurations.map { info ->
            val pkgInfo = runCatching { context.packageManager.getPackageInfo(info.packageName, 0) }.getOrNull()
            val installed = pkgInfo != null
            val inScope = enabledScope == null || info.packageName in enabledScope
            val icon = if (installed) loadAppIcon(context, info.packageName) else null
            val prefs = if (moduleActivated) {
                runCatching { service?.getRemotePreferences(info.packageName) }.getOrNull()
            } else {
                null
            }
            val available = info.availableSettings(pkgInfo, prefs)
            val userPatches = available.userPatches()
            val active = prefs?.let { preferences ->
                runCatching {
                    countActivePatches(available, readSettingsState(available, preferences))
                }.getOrDefault(0)
            } ?: 0
            val diagnostics = if (installed) {
                runCatching { PatchLoadDiagnosticsStore.read(context, info.packageName) }.getOrNull()
            } else {
                null
            }
            AppRowModel(
                info = info,
                installed = installed,
                inScope = inScope,
                versionName = pkgInfo?.versionName,
                icon = icon,
                activePatches = active,
                totalPatches = userPatches.size,
                crashLabel = diagnostics?.currentCrash?.shortLabel(),
                failedPatchCount = diagnostics?.failedCount ?: 0,
                runtimeErrorCount = diagnostics?.activeRuntimeErrorCount ?: 0,
                historicalCrashLabel = diagnostics?.historicalCrash?.shortLabel(),
            )
        }
    }

    val installedApps = remember(appRows) {
        appRows.filter { it.installed }.sortedByDescending { it.inScope }
    }
    val uninstalledApps = remember(appRows) { appRows.filter { !it.installed } }
    var showUninstalled by remember(installedApps.isEmpty()) {
        mutableStateOf(installedApps.isEmpty())
    }

    Scaffold(
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = stringResource(R.string.app_name),
                        fontWeight = FontWeight.SemiBold,
                    )
                },
                actions = {
                    Box {
                        IconButton(onClick = { menuExpanded = true }) {
                            Icon(NexIcons.MoreVert, contentDescription = stringResource(R.string.settings_more_options))
                        }
                        DropdownMenu(
                            expanded = menuExpanded,
                            onDismissRequest = { menuExpanded = false },
                        ) {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.hide_icon_title)) },
                                modifier = Modifier.semantics { role = Role.Checkbox; toggleableState = ToggleableState(hideLauncherIcon) },
                                trailingIcon = { Checkbox(checked = hideLauncherIcon, onCheckedChange = null) },
                                onClick = {
                                    onToggleHideIcon()
                                    menuExpanded = false
                                },
                            )
                            HorizontalDivider()
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.about_title)) },
                                onClick = {
                                    menuExpanded = false
                                    onOpenAbout()
                                },
                            )
                        }
                    }
                },
                scrollBehavior = scrollBehavior,
            )
        },
    ) { innerPadding ->
        AnimatedVisibility(
            // The list waits for the service so the footer never shows alone and
            // the app rows never pop in above it.
            visible = moduleStatus != ModuleStatus.Checking,
            enter = fadeIn(),
            exit = fadeOut(),
        ) {
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                when (moduleStatus) {
                    ModuleStatus.Checking -> Unit
                    ModuleStatus.Inactive -> {
                        item(key = "status_inactive") {
                            Card(
                                modifier = Modifier.fillMaxWidth(),
                                colors = CardDefaults.cardColors(
                                    containerColor = MaterialTheme.colorScheme.errorContainer,
                                    contentColor = MaterialTheme.colorScheme.onErrorContainer,
                                ),
                                shape = RoundedCornerShape(20.dp),
                            ) {
                                Column(modifier = Modifier.padding(16.dp)) {
                                    Text(
                                        text = stringResource(R.string.module_not_activated_title),
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                    Spacer(Modifier.height(4.dp))
                                    Text(
                                        text = stringResource(R.string.module_not_activated_summary),
                                        style = MaterialTheme.typography.bodyMedium,
                                    )
                                }
                            }
                        }
                    }
                    ModuleStatus.Activated -> {
                        if (installedApps.isNotEmpty()) {
                            item(key = "installed_header") {
                                SectionLabel(stringResource(R.string.settings_installed_apps))
                            }
                            items(installedApps, key = { it.info.packageName }) { row ->
                                AppCard(row = row, onClick = { onOpenApp(row.info) })
                            }
                        }

                        if (uninstalledApps.isNotEmpty()) {
                            item(key = "uninstalled_toggle") {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(12.dp))
                                        .clickable { showUninstalled = !showUninstalled }
                                        .padding(horizontal = 4.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = stringResource(R.string.settings_other_supported_apps, uninstalledApps.size),
                                        style = MaterialTheme.typography.titleSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.weight(1f),
                                    )
                                    Icon(
                                        imageVector = if (showUninstalled) NexIcons.ExpandLess else NexIcons.ExpandMore,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                            if (showUninstalled) {
                                items(uninstalledApps, key = { it.info.packageName }) { row ->
                                    AppCard(row = row, onClick = { onOpenApp(row.info) })
                                }
                            }
                        }
                    }
                }

                item(key = "footer_header") {
                    SectionLabel(stringResource(R.string.settings_module_info))
                }

                item(key = "footer_card") {
                    Surface(
                        shape = RoundedCornerShape(20.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                    ) {
                        Column {
                            InfoRow(
                                title = stringResource(R.string.settings_version_title),
                                subtitle = BuildConfig.VERSION_NAME,
                            )
                            HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
                            InfoRow(
                                title = stringResource(R.string.morphe_settings),
                                subtitle = stringResource(R.string.settings_morphe_summary),
                                onClick = { onOpenUrl("https://morphe.software") },
                            )
                            HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
                            InfoRow(
                                title = stringResource(R.string.open_source_license),
                                subtitle = stringResource(R.string.settings_licenses_summary),
                                onClick = { showLicenses = true },
                            )
                        }
                    }
                }

                item(key = "bottom_spacer") {
                    Spacer(Modifier.height(16.dp))
                }
            }
        }
    }

    if (showLicenses) {
        OpenSourceLicensesDialog(
            onOpenUrl = onOpenUrl,
            onDismiss = { showLicenses = false },
        )
    }
}

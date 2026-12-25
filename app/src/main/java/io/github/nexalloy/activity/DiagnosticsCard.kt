package io.github.nexalloy.activity

import android.text.format.DateUtils
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.nexalloy.R
import io.github.nexalloy.common.DiagnosticSeverity
import io.github.nexalloy.common.PatchLoadDiagnostics
import kotlinx.coroutines.delay

@Composable
internal fun LastLoadDiagnosticsCard(
    diagnostics: PatchLoadDiagnostics?,
    searchQuery: String = "",
    canRestart: Boolean = false,
    isRestarting: Boolean = false,
    onRefresh: () -> Unit,
    onCopy: (PatchLoadDiagnostics) -> Unit,
    onClearCrash: () -> Unit,
    onClearRuntimeErrors: () -> Unit,
    onClearAll: () -> Unit,
    onRestartHost: () -> Unit,
) {
    if (diagnostics == null) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 16.dp),
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, top = 8.dp, bottom = 8.dp, end = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.settings_diagnostics_title),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = stringResource(R.string.settings_diagnostics_empty),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                IconButton(onClick = onRefresh) {
                    Icon(
                        imageVector = NexIcons.Refresh,
                        contentDescription = stringResource(R.string.settings_diagnostics_refresh),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        return
    }

    val severity = diagnostics.severity
    val activeCrash = diagnostics.currentCrash
    val previousCrash = diagnostics.historicalCrash
    val containerColor = when (severity) {
        DiagnosticSeverity.Error -> MaterialTheme.colorScheme.errorContainer
        DiagnosticSeverity.Warning -> MaterialTheme.colorScheme.tertiaryContainer
        DiagnosticSeverity.Healthy -> MaterialTheme.colorScheme.surfaceContainerLow
    }
    val contentColor = when (severity) {
        DiagnosticSeverity.Error -> MaterialTheme.colorScheme.onErrorContainer
        DiagnosticSeverity.Warning -> MaterialTheme.colorScheme.onTertiaryContainer
        DiagnosticSeverity.Healthy -> MaterialTheme.colorScheme.onSurface
    }
    val secondaryColor = when (severity) {
        DiagnosticSeverity.Error, DiagnosticSeverity.Warning -> contentColor.copy(alpha = 0.8f)
        DiagnosticSeverity.Healthy -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(30_000L)
            nowMs = System.currentTimeMillis()
        }
    }

    var expanded by rememberSaveable(
        severity,
        diagnostics.timestampMs,
        diagnostics.currentCrash?.timestampMs,
        diagnostics.failedCount,
        diagnostics.activeRuntimeErrors.size,
    ) {
        mutableStateOf(severity == DiagnosticSeverity.Error)
    }
    var clearMenuExpanded by remember { mutableStateOf(false) }

    val isSearching = searchQuery.isNotBlank()
    val effectiveExpanded = expanded && !isSearching
    val trimmedQuery = searchQuery.trim()
    val matchingFailure = if (trimmedQuery.isNotEmpty()) {
        diagnostics.failedPatches.firstOrNull {
            it.patchName.contains(trimmedQuery, ignoreCase = true)
        }
    } else {
        null
    }

    val headerModifier = if (isSearching) {
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp)
    } else {
        val stateLabel = stringResource(
            if (expanded) R.string.settings_diagnostics_collapse else R.string.settings_diagnostics_expand
        )
        Modifier
            .fillMaxWidth()
            .semantics {
                role = Role.Button
                stateDescription = stateLabel
            }
            .clickable { expanded = !expanded }
            .padding(horizontal = 16.dp, vertical = 12.dp)
    }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 16.dp),
        shape = RoundedCornerShape(16.dp),
        color = containerColor,
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = headerModifier,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = if (severity == DiagnosticSeverity.Healthy) {
                        NexIcons.Check
                    } else {
                        NexIcons.Warning
                    },
                    contentDescription = null,
                    tint = if (severity == DiagnosticSeverity.Healthy) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        contentColor
                    },
                    modifier = Modifier.size(20.dp),
                )
                Spacer(Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.settings_diagnostics_title),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Medium,
                        color = contentColor,
                    )
                    if (activeCrash != null) {
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = stringResource(
                                R.string.settings_diagnostics_crash_banner,
                                activeCrash.shortLabel(),
                                relativeTimeSpan(activeCrash.timestampMs, nowMs),
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.SemiBold,
                            color = contentColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    } else if (diagnostics.failedPatches.isNotEmpty()) {
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = stringResource(
                                R.string.settings_diagnostics_failures_banner,
                                diagnostics.failedCount,
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.SemiBold,
                            color = contentColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (diagnostics.activeRuntimeErrors.isNotEmpty()) {
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = stringResource(
                                R.string.settings_diagnostics_hook_errors_banner,
                                diagnostics.activeRuntimeErrors.size,
                                diagnostics.activeRuntimeErrorCount,
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.SemiBold,
                            color = contentColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (matchingFailure != null && isSearching) {
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = stringResource(
                                R.string.settings_diagnostics_search_match_failure,
                                matchingFailure.patchName,
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.error,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = if (diagnostics.hasLoadSnapshot) {
                            val modeLabel = stringResource(
                                if (diagnostics.coldStart) {
                                    R.string.settings_diagnostics_cache_rebuild
                                } else {
                                    R.string.settings_diagnostics_cache_hit
                                }
                            )
                            stringResource(
                                R.string.settings_diagnostics_summary,
                                diagnostics.appliedCount,
                                diagnostics.failedCount,
                                modeLabel,
                                diagnostics.totalMs,
                            )
                        } else {
                            stringResource(R.string.settings_diagnostics_no_load_snapshot)
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = secondaryColor,
                    )
                    Text(
                        text = stringResource(
                            R.string.settings_diagnostics_versions,
                            diagnostics.hostVersion,
                            diagnostics.moduleVersion,
                            relativeTimeSpan(diagnostics.timestampMs, nowMs),
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = secondaryColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (severity == DiagnosticSeverity.Healthy &&
                        previousCrash != null &&
                        !isSearching
                    ) {
                        Text(
                            text = stringResource(
                                R.string.settings_diagnostics_history_banner,
                                previousCrash.shortLabel(),
                                relativeTimeSpan(previousCrash.timestampMs, nowMs),
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = secondaryColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                IconButton(onClick = onRefresh, modifier = Modifier.size(36.dp)) {
                    Icon(
                        imageVector = NexIcons.Refresh,
                        contentDescription = stringResource(R.string.settings_diagnostics_refresh),
                        tint = secondaryColor,
                        modifier = Modifier.size(18.dp),
                    )
                }
                if (!isSearching) {
                    Icon(
                        imageVector = if (expanded) NexIcons.ExpandLess else NexIcons.ExpandMore,
                        contentDescription = null,
                        tint = secondaryColor,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }

            if (effectiveExpanded) {
                HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    if (diagnostics.lastCrash != null) {
                        val crash = diagnostics.lastCrash
                        Text(
                            text = stringResource(
                                if (diagnostics.currentCrash != null) {
                                    R.string.settings_diagnostics_crash_title
                                } else {
                                    R.string.settings_diagnostics_history_crash_title
                                }
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.SemiBold,
                            color = contentColor,
                            modifier = Modifier.padding(top = 4.dp),
                        )
                        val headline = if (crash.message.isNotBlank()) {
                            "${crash.exceptionType}: ${crash.message}"
                        } else {
                            crash.exceptionType
                        }
                        Text(
                            text = headline,
                            style = MaterialTheme.typography.bodySmall,
                            color = contentColor,
                        )
                        Text(
                            text = stringResource(
                                R.string.settings_diagnostics_thread_line,
                                crash.threadName,
                                crash.hostVersion,
                                crash.moduleVersion,
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = secondaryColor,
                        )
                        Text(
                            text = relativeTimeSpan(crash.timestampMs, nowMs),
                            style = MaterialTheme.typography.labelSmall,
                            color = secondaryColor,
                        )
                        crash.frames.forEach { frame ->
                            Text(
                                text = "at $frame",
                                style = MaterialTheme.typography.labelSmall,
                                fontFamily = FontFamily.Monospace,
                                color = contentColor,
                            )
                        }
                    }
                    if (diagnostics.runtimeErrors.isNotEmpty()) {
                        Text(
                            text = stringResource(R.string.settings_diagnostics_hook_errors_title),
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.SemiBold,
                            color = contentColor,
                            modifier = Modifier.padding(top = 6.dp),
                        )
                        diagnostics.runtimeErrors.forEach { error ->
                            val countSuffix = if (error.count > 1) " (×${error.count})" else ""
                            val headline = if (error.message.isNotBlank()) {
                                "${error.shortLabel()}: ${error.message}$countSuffix"
                            } else {
                                "${error.shortLabel()}$countSuffix"
                            }
                            Text(
                                text = "• $headline",
                                style = MaterialTheme.typography.bodySmall,
                                color = contentColor,
                            )
                            if (error.frame.isNotBlank()) {
                                Text(
                                    text = "at ${error.frame}",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontFamily = FontFamily.Monospace,
                                    color = contentColor,
                                )
                            }
                            Text(
                                text = relativeTimeSpan(error.timestampMs, nowMs),
                                style = MaterialTheme.typography.labelSmall,
                                color = secondaryColor,
                            )
                        }
                    }
                    if (diagnostics.failedPatches.isNotEmpty()) {
                        Text(
                            text = stringResource(R.string.settings_diagnostics_failures_title),
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.SemiBold,
                            color = contentColor,
                            modifier = Modifier.padding(top = 6.dp),
                        )
                        diagnostics.failedPatches.forEach { failure ->
                            Text(
                                text = "• ${failure.patchName}: ${failure.error}",
                                style = MaterialTheme.typography.bodySmall,
                                color = contentColor,
                            )
                        }
                        if (diagnostics.failedCount > diagnostics.failedPatches.size) {
                            Text(
                                text = stringResource(
                                    R.string.settings_diagnostics_more_failures,
                                    diagnostics.failedCount - diagnostics.failedPatches.size,
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = secondaryColor,
                            )
                        }
                    }
                    if (diagnostics.optionalCapabilityErrors.isNotEmpty()) {
                        Text(
                            text = stringResource(R.string.settings_diagnostics_optional_errors_title),
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.SemiBold,
                            color = contentColor,
                            modifier = Modifier.padding(top = 6.dp),
                        )
                        diagnostics.optionalCapabilityErrors.forEach { skipped ->
                            Text(
                                text = "• ${skipped.patchName} › ${skipped.feature}: ${skipped.reason}",
                                style = MaterialTheme.typography.bodySmall,
                                color = contentColor,
                            )
                        }
                    }
                    if (diagnostics.expectedUnavailableCapabilities.isNotEmpty()) {
                        Text(
                            text = stringResource(R.string.settings_diagnostics_unavailable),
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.Medium,
                            color = secondaryColor,
                            modifier = Modifier.padding(top = 6.dp),
                        )
                        diagnostics.expectedUnavailableCapabilities.forEach { skipped ->
                            Text(
                                text = "• ${skipped.patchName} › ${skipped.feature}: ${skipped.reason}",
                                style = MaterialTheme.typography.bodySmall,
                                color = secondaryColor,
                            )
                        }
                    }
                    if (diagnostics.unsupportedPatches.isNotEmpty()) {
                        Text(
                            text = stringResource(
                                R.string.settings_diagnostics_unsupported_title,
                                diagnostics.unsupportedPatches.size,
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.Medium,
                            color = secondaryColor,
                            modifier = Modifier.padding(top = 6.dp),
                        )
                        diagnostics.unsupportedPatches.forEach { unsupported ->
                            val detail = when {
                                unsupported.reason.isNotBlank() -> unsupported.reason
                                unsupported.supportedVersions.isNotEmpty() -> stringResource(
                                    R.string.settings_diagnostics_supported_versions,
                                    unsupported.supportedVersions.joinToString(", "),
                                )
                                else -> null
                            }
                            Text(
                                text = if (detail != null) {
                                    "• ${unsupported.patchName}: $detail"
                                } else {
                                    "• ${unsupported.patchName}"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = secondaryColor,
                            )
                        }
                    }
                    if (diagnostics.slowestPatches.isNotEmpty()) {
                        Text(
                            text = stringResource(R.string.settings_diagnostics_slowest_title),
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.Medium,
                            color = secondaryColor,
                            modifier = Modifier.padding(top = 6.dp),
                        )
                        diagnostics.slowestPatches.forEach { timing ->
                            Text(
                                text = "• ${timing.patchName}: ${timing.durationMs}ms",
                                style = MaterialTheme.typography.bodySmall,
                                color = secondaryColor,
                            )
                        }
                    }
                    diagnostics.performance?.let { perf ->
                        Text(
                            text = stringResource(
                                R.string.settings_diagnostics_performance,
                                perf.patchesMs,
                                perf.indexMs,
                                perf.cacheHits,
                                perf.cacheHits + perf.cacheMisses,
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = secondaryColor,
                            modifier = Modifier.padding(top = 6.dp),
                        )
                    }

                    if (canRestart) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 8.dp),
                            horizontalArrangement = Arrangement.End,
                        ) {
                            Button(onClick = onRestartHost, enabled = !isRestarting) {
                                if (isRestarting) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(16.dp),
                                        strokeWidth = 2.dp,
                                        color = MaterialTheme.colorScheme.onPrimary,
                                    )
                                    Spacer(Modifier.width(8.dp))
                                }
                                Text(stringResource(R.string.settings_diagnostics_restart_verify))
                            }
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box {
                            TextButton(onClick = { clearMenuExpanded = true }) {
                                Text(stringResource(R.string.settings_diagnostics_clear))
                            }
                            DropdownMenu(
                                expanded = clearMenuExpanded,
                                onDismissRequest = { clearMenuExpanded = false },
                            ) {
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.settings_diagnostics_clear_crash)) },
                                    enabled = diagnostics.lastCrash != null,
                                    onClick = {
                                        clearMenuExpanded = false
                                        onClearCrash()
                                    },
                                )
                                DropdownMenuItem(
                                    text = {
                                        Text(stringResource(R.string.settings_diagnostics_clear_hook_errors))
                                    },
                                    enabled = diagnostics.runtimeErrors.isNotEmpty(),
                                    onClick = {
                                        clearMenuExpanded = false
                                        onClearRuntimeErrors()
                                    },
                                )
                                HorizontalDivider()
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.settings_diagnostics_clear_all)) },
                                    onClick = {
                                        clearMenuExpanded = false
                                        onClearAll()
                                    },
                                )
                            }
                        }
                        TextButton(onClick = { onCopy(diagnostics) }) {
                            Text(stringResource(R.string.settings_diagnostics_copy))
                        }
                    }
                }
            }
        }
    }
}

private fun relativeTimeSpan(timestampMs: Long, nowMs: Long): String =
    DateUtils.getRelativeTimeSpanString(timestampMs, nowMs, DateUtils.SECOND_IN_MILLIS).toString()

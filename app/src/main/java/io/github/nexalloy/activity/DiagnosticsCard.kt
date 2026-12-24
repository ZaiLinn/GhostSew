package io.github.nexalloy.activity

import android.text.format.DateUtils
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.nexalloy.R
import io.github.nexalloy.common.PatchLoadDiagnostics

@Composable
internal fun LastLoadDiagnosticsCard(
    diagnostics: PatchLoadDiagnostics,
    onCopy: () -> Unit,
    onClear: () -> Unit,
) {
    val hasErrors = diagnostics.hasErrors
    val crash = diagnostics.lastCrash
    val latestHookErrorTimestamp = diagnostics.runtimeErrors.maxOfOrNull { it.timestampMs }
    var expanded by rememberSaveable(
        hasErrors,
        crash?.timestampMs,
        diagnostics.runtimeErrors.size,
        latestHookErrorTimestamp,
    ) {
        mutableStateOf(hasErrors)
    }
    val containerColor = if (hasErrors) {
        MaterialTheme.colorScheme.errorContainer
    } else {
        MaterialTheme.colorScheme.surfaceContainerLow
    }
    val contentColor = if (hasErrors) {
        MaterialTheme.colorScheme.onErrorContainer
    } else {
        MaterialTheme.colorScheme.onSurface
    }
    val secondaryColor = if (hasErrors) {
        MaterialTheme.colorScheme.onErrorContainer.copy(alpha = 0.8f)
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }
    val relativeTime = remember(diagnostics.timestampMs) {
        DateUtils.getRelativeTimeSpanString(diagnostics.timestampMs).toString()
    }
    val crashRelativeTime = remember(crash?.timestampMs) {
        crash?.let { DateUtils.getRelativeTimeSpanString(it.timestampMs).toString() }
    }
    val modeLabel = if (diagnostics.coldStart) "cold" else "warm"

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 16.dp),
        shape = RoundedCornerShape(16.dp),
        color = containerColor,
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { expanded = !expanded }
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.settings_diagnostics_title),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Medium,
                        color = contentColor,
                    )
                    if (crash != null && crashRelativeTime != null) {
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = stringResource(
                                R.string.settings_diagnostics_crash_banner,
                                crash.shortLabel(),
                                crashRelativeTime,
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.SemiBold,
                            color = contentColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (diagnostics.runtimeErrors.isNotEmpty()) {
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = stringResource(
                                R.string.settings_diagnostics_hook_errors_banner,
                                diagnostics.runtimeErrors.size,
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.SemiBold,
                            color = contentColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = stringResource(
                            R.string.settings_diagnostics_summary,
                            diagnostics.appliedCount,
                            diagnostics.failedPatches.size,
                            modeLabel,
                            diagnostics.totalMs,
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = secondaryColor,
                    )
                    Text(
                        text = "v${diagnostics.hostVersion} · GhostSew v${diagnostics.moduleVersion} · $relativeTime",
                        style = MaterialTheme.typography.bodySmall,
                        color = secondaryColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Icon(
                    imageVector = if (expanded) NexIcons.ExpandLess else NexIcons.ExpandMore,
                    contentDescription = null,
                    tint = secondaryColor,
                )
            }

            if (expanded) {
                HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    if (crash != null) {
                        Text(
                            text = stringResource(R.string.settings_diagnostics_crash_title),
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.SemiBold,
                            color = contentColor,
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
                            text = "Thread: ${crash.threadName} · host v${crash.hostVersion} · GhostSew v${crash.moduleVersion}",
                            style = MaterialTheme.typography.bodySmall,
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
                        Spacer(Modifier.height(4.dp))
                    }
                    if (diagnostics.runtimeErrors.isNotEmpty()) {
                        Text(
                            text = stringResource(R.string.settings_diagnostics_hook_errors_title),
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.SemiBold,
                            color = contentColor,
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
                        }
                        Spacer(Modifier.height(4.dp))
                    }
                    if (diagnostics.failedPatches.isNotEmpty()) {
                        diagnostics.failedPatches.forEach { failure ->
                            Text(
                                text = "• ${failure.patchName}: ${failure.error}",
                                style = MaterialTheme.typography.bodySmall,
                                color = contentColor,
                            )
                        }
                    }
                    if (diagnostics.skippedCapabilities.isNotEmpty()) {
                        Text(
                            text = stringResource(R.string.settings_diagnostics_unavailable),
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.Medium,
                            color = secondaryColor,
                        )
                        diagnostics.skippedCapabilities.forEach { skipped ->
                            Text(
                                text = "• ${skipped.patchName} › ${skipped.feature}: ${skipped.reason}",
                                style = MaterialTheme.typography.bodySmall,
                                color = secondaryColor,
                            )
                        }
                    }
                    if (diagnostics.slowestPatches.isNotEmpty()) {
                        Text(
                            text = diagnostics.slowestPatches.joinToString(" · ") {
                                "${it.patchName} ${it.durationMs}ms"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = secondaryColor,
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                    ) {
                        TextButton(onClick = onClear) {
                            Text(stringResource(R.string.settings_diagnostics_clear))
                        }
                        TextButton(onClick = onCopy) {
                            Text(stringResource(R.string.settings_diagnostics_copy))
                        }
                    }
                }
            }
        }
    }
}

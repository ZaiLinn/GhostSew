package io.github.nexalloy.activity

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.nexalloy.R
import io.github.nexalloy.common.PatchFailureSummary
import io.github.nexalloy.common.PatchLoadDiagnostics
import io.github.nexalloy.common.RuntimeCrashSummary
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Link 4: DiagnosticsCard renders null/healthy/error/historical states and responds to actions. */
@RunWith(AndroidJUnit4::class)
class DiagnosticsCardUiSmokeTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Test
    fun nullDiagnosticsRendersEmptyStateAndRefreshCallback() {
        var refreshCount = 0
        composeRule.setContent {
            GhostSewTheme {
                CardHarness(diagnostics = null, onRefresh = { refreshCount++ })
            }
        }

        composeRule.onNodeWithText(context.getString(R.string.settings_diagnostics_title)).assertIsDisplayed()
        composeRule.onNodeWithText(context.getString(R.string.settings_diagnostics_empty)).assertIsDisplayed()
        composeRule.onNodeWithContentDescription(context.getString(R.string.settings_diagnostics_refresh)).performClick()
        composeRule.waitForIdle()
        assertTrue(refreshCount == 1)
    }

    @Test
    fun healthyLoadShowsSummaryHistoryBannerAndSearchCollapsesTemporarily() {
        val now = System.currentTimeMillis()
        val oldCrash = crashAt(now - 60_000L)
        val healthy = PatchLoadDiagnostics(
            packageName = "com.google.android.youtube",
            hostVersion = "21.45.82",
            moduleVersion = "2.1.0",
            coldStart = false,
            totalMs = 123L,
            appliedCount = 12,
            timestampMs = now,
            loadStartedAtMs = now - 1_000L,
            lastCrash = oldCrash,
        )
        assertTrue("Old crash before loadStartedAtMs must not be current", healthy.currentCrash == null)
        assertTrue(healthy.historicalCrash != null)

        var query by mutableStateOf("")
        composeRule.setContent {
            GhostSewTheme {
                CardHarness(diagnostics = healthy, searchQuery = query)
            }
        }

        val summary = context.getString(
            R.string.settings_diagnostics_summary,
            12,
            0,
            context.getString(R.string.settings_diagnostics_cache_hit),
            123L,
        )
        val title = context.getString(R.string.settings_diagnostics_title)
        val historyTitle = context.getString(R.string.settings_diagnostics_history_crash_title)

        composeRule.onNodeWithText(summary).assertIsDisplayed()
        // Collapsed by default: history detail hidden, history banner visible.
        composeRule.onNodeWithText(historyTitle).assertDoesNotExist()
        composeRule.onNodeWithText(oldCrash.shortLabel(), substring = true).assertExists()

        // Expand via header click and find history crash section.
        composeRule.onNodeWithText(title).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText(historyTitle).assertExists()
        composeRule.onNodeWithText(historyTitle).performScrollTo().assertIsDisplayed()

        // Searching collapses details without wiping the user's expanded preference.
        composeRule.runOnUiThread { query = "no-such-patch" }
        composeRule.waitForIdle()
        composeRule.onNodeWithText(historyTitle).assertDoesNotExist()
        composeRule.runOnUiThread { query = "" }
        composeRule.waitForIdle()
        composeRule.onNodeWithText(historyTitle).assertExists()
    }

    @Test
    fun currentCrashAndFailuresAutoExpandAndCopyProducesReport() {
        val now = System.currentTimeMillis()
        val crash = crashAt(now)
        val failing = PatchLoadDiagnostics(
            packageName = "com.google.android.youtube",
            hostVersion = "21.45.82",
            moduleVersion = "2.1.0",
            coldStart = true,
            totalMs = 245L,
            appliedCount = 10,
            failedPatches = listOf(PatchFailureSummary("Remove ads", "anchor not found")),
            timestampMs = now,
            loadStartedAtMs = now - 1_000L,
            lastCrash = crash,
        )
        assertNotNull(failing.currentCrash)

        var copied: PatchLoadDiagnostics? = null
        composeRule.setContent {
            GhostSewTheme {
                CardHarness(diagnostics = failing, onCopy = { copied = it })
            }
        }

        // Error severity defaults to expanded.
        composeRule.onNodeWithText(context.getString(R.string.settings_diagnostics_crash_title)).assertExists()
        composeRule.onNodeWithText(context.getString(R.string.settings_diagnostics_failures_title)).assertExists()
        composeRule.onAllNodesWithText("Remove ads", substring = true).fetchSemanticsNodes().also {
            assertTrue(it.isNotEmpty())
        }

        val copyLabel = context.getString(R.string.settings_diagnostics_copy)
        composeRule.onNodeWithText(copyLabel).performScrollTo().performClick()
        composeRule.waitForIdle()
        val report = copied?.toCopyableReport()
        assertNotNull(report)
        assertTrue(report!!.contains("Patches: 10 applied, 1 failed"))
    }

    private fun crashAt(ts: Long) = RuntimeCrashSummary(
        packageName = "com.google.android.youtube",
        hostVersion = "21.45.82",
        moduleVersion = "2.1.0",
        exceptionType = "java.lang.IllegalStateException",
        message = "smoke ui crash",
        threadName = "main",
        frames = listOf("io.github.nexalloy.Smoke.onCreate"),
        timestampMs = ts,
    )

    @androidx.compose.runtime.Composable
    private fun CardHarness(
        diagnostics: PatchLoadDiagnostics?,
        searchQuery: String = "",
        onRefresh: () -> Unit = {},
        onCopy: (PatchLoadDiagnostics) -> Unit = {},
    ) {
        val scrollState = rememberScrollState()
        Column(modifier = Modifier.verticalScroll(scrollState)) {
            LastLoadDiagnosticsCard(
                diagnostics = diagnostics,
                searchQuery = searchQuery,
                canRestart = false,
                isRestarting = false,
                onRefresh = onRefresh,
                onCopy = onCopy,
                onClearCrash = {},
                onClearRuntimeErrors = {},
                onClearAll = {},
                onRestartHost = {},
            )
        }
    }
}

package io.github.nexalloy.activity

import android.content.Context
import android.content.Intent
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollToNode
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.nexalloy.BuildConfig
import io.github.nexalloy.R
import io.github.nexalloy.appPatchConfigurations
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Link 1: cold start of both settings activities renders without crashing. */
@RunWith(AndroidJUnit4::class)
class SettingsColdStartSmokeTest {
    @get:Rule
    val composeRule = createEmptyComposeRule()

    @Test
    fun settingsHomeColdStartRendersStatusAndVersionFooter() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val footerTitle = context.getString(R.string.settings_version_title)
        val inactiveTitle = context.getString(R.string.module_not_activated_title)

        val scenario = ActivityScenario.launch(SettingsActivity::class.java)
        try {
            composeRule.onNodeWithText(context.getString(R.string.app_name)).assertIsDisplayed()
            val list = hasScrollToIndexAction()
            composeRule.waitUntil(timeoutMillis = 8_000) {
                composeRule.onAllNodes(list).fetchSemanticsNodes().size == 1
            }
            if (SettingApplication.mService == null) {
                composeRule.onNodeWithText(inactiveTitle).assertIsDisplayed()
            }
            composeRule.onNode(list).performScrollToNode(hasText(footerTitle))
            composeRule.onNodeWithText(BuildConfig.VERSION_NAME).assertIsDisplayed()
            scenario.onActivity { activity ->
                assertFalse(activity.isFinishing || activity.isDestroyed)
            }
        } finally {
            scenario.close()
        }
    }

    @Test
    fun appPatchSettingsColdStartWithValidHostDoesNotFinishOrCrash() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val info = appPatchConfigurations.first()
        val intent = Intent(context, AppPatchSettingsActivity::class.java)
            .putExtra(AppPatchSettingsActivity.ARGUMENT_APP_NAME, info.appName)
            .putExtra(AppPatchSettingsActivity.ARGUMENT_IN_SCOPE, true)
        val waitingText = context.getString(R.string.settings_waiting_service)

        val scenario = ActivityScenario.launch<AppPatchSettingsActivity>(intent)
        try {
            if (SettingApplication.mService == null) {
                composeRule.waitUntil(timeoutMillis = 5_000) {
                    composeRule.onAllNodesWithText(waitingText).fetchSemanticsNodes().isNotEmpty()
                }
            } else {
                // LSPosed active: patch state loads from remote preferences.
                composeRule.waitUntil(timeoutMillis = 8_000) {
                    composeRule.onAllNodes(hasScrollToIndexAction()).fetchSemanticsNodes().isNotEmpty()
                }
            }
            scenario.onActivity { activity ->
                assertFalse(activity.isFinishing || activity.isDestroyed)
            }
            composeRule.waitForIdle()
            composeRule.onNodeWithText(info.appName).assertIsDisplayed()
        } finally {
            scenario.close()
        }
    }
}

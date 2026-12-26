package io.github.nexalloy.activity

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.nexalloy.appPatchConfigurations
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeNotNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class TogglePersistenceSmokeTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val info = appPatchConfigurations.first { it.packageName == "com.google.android.youtube" }
    private val prefs = ApplicationProvider.getApplicationContext<Context>()
        .getSharedPreferences("instrumentation_smoke_toggle_prefs", Context.MODE_PRIVATE)

    @After
    fun cleanUpTestPrefs() {
        assertTrue(prefs.edit().clear().commit())
    }

    @Test
    fun toggleRowWritesSurviveActivityReopen() {
        val item = buildSettingsSections(info).flatMap { it.items }.filterIsInstance<PatchToggle>().first()
        val initial = defaultSettingsState(info).withBooleans(mapOf(item.key to false))
        writeSettingsState(prefs, initial)
        val scenario = composeRule.activityRule.scenario
        // Install a fresh composition on each Activity instance.
        fun render() {
            scenario.onActivity { activity ->
                activity.setContent {
                    GhostSewTheme {
                        var state by remember { mutableStateOf(readSettingsState(info, prefs)) }
                        ToggleRow(item, state.bool(item.key), onCheckedChange = { checked ->
                            state = state.withBooleans(mapOf(item.key to checked))
                            writeSettingsState(prefs, state)
                        })
                    }
                }
            }
        }
        val row = hasText(item.title)
        render()
        composeRule.onNode(row).assertIsOff().performClick()
        composeRule.onNode(row).assertIsOn()
        assertTrue(prefs.getBoolean(item.key, false))
        scenario.recreate()
        render()
        composeRule.onNode(row).assertIsOn()
        assertEquals(initial.withBooleans(mapOf(item.key to true)), readSettingsState(info, prefs))
    }

    @Test
    fun remotePreferencesRoundTripWhenLsposedServiceAvailable() {
        val service = SettingApplication.mService
        assumeNotNull(service)
        val patch = info.userPatches().first()
        val remote = service!!.getRemotePreferences(info.packageName)
        val existed = remote.contains(patch.name)
        val original = remote.getBoolean(patch.name, patch.use)
        try {
            assertTrue(remote.edit().putBoolean(patch.name, !original).commit())
            val fresh = service.getRemotePreferences(info.packageName)
            assertEquals(!original, readSettingsState(info, fresh).bool(patch.name))
        } finally {
            val editor = remote.edit()
            if (existed) editor.putBoolean(patch.name, original) else editor.remove(patch.name)
            assertTrue(editor.commit())
            assertEquals(existed, remote.contains(patch.name))
            assertEquals(original, remote.getBoolean(patch.name, patch.use))
        }
    }
}

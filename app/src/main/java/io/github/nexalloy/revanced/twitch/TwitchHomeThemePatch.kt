package io.github.nexalloy.revanced.twitch

import android.content.res.Configuration
import de.robv.android.xposed.XposedBridge
import io.github.nexalloy.hookMethod
import io.github.nexalloy.patch
import io.github.nexalloy.scopedHook

internal const val HOME_FEED = "tv.twitch.android.feature.discovery.feed.tab.DiscoveryFeedHomeFragment"
internal const val RN_HOME_FEED = "tv.twitch.android.feature.discovery.feed.rn.feed.DiscoveryFeedRNFragment"
internal const val VIEWER_LANDING = "tv.twitch.android.feature.viewer.landing.ViewerLandingActivity"

internal val homeThemeResolvers = listOf("d2e", "$RN_HOME_FEED\$NavResolver")

internal fun isLightHomeTheme(theme: String?, uiMode: Int): Boolean = when (theme) {
    "LIGHT" -> true
    "SYSTEM_DEFAULT", null -> uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_NO
    else -> false
}

internal val TwitchFixHomeTheme = patch(
    "Fix Home theme flash",
    "Keep the status and navigation bars light when returning to Home in light mode.",
    use = true, prewarmDexKit = false,
) {
    if (!appContext.isTwitch322()) return@patch
    // Mirror ViewerLandingActivity.M(), including an explicit in-app override of the OS theme.
    @Suppress("DEPRECATION")
    val preferences = android.preference.PreferenceManager.getDefaultSharedPreferences(appContext)
    fun light() = isLightHomeTheme(
        preferences.getString("user_theme", "SYSTEM_DEFAULT"), appContext.resources.configuration.uiMode,
    )

    // ViewerLandingActivity.U chooses the tab theme before either fragment resumes.
    // Let the host restore the configured colors through its normal non-forced branch.
    for (owner in homeThemeResolvers) {
        val resolver = classLoader.loadClass(owner).getDeclaredMethod("shouldForceDarkMode")
        val logged = java.util.concurrent.atomic.AtomicBoolean()
        resolver.hookMethod {
            before { param ->
                val keepLight = light()
                if (keepLight) param.result = false
                if (logged.compareAndSet(false, true)) {
                    XposedBridge.log("NexAlloy Twitch: Home navigation $owner keepLight=$keepLight")
                }
            }
        }
    }

    val home = classLoader.loadClass(HOME_FEED)
    val rnHome = classLoader.loadClass(RN_HOME_FEED)
    val helper = classLoader.loadClass("rah")
    val tintBars = helper.getDeclaredMethod("b", helper, classLoader.loadClass("androidx.fragment.app.s"))
    val tintTabs = classLoader.loadClass(VIEWER_LANDING).getDeclaredMethod("v", classLoader.loadClass("ae1"))
    val start = home.getDeclaredMethod("onStart")
    val resumes = listOf(home, rnHome).map { it.getDeclaredMethod("onResume") }

    // Leave the rest of the native feed's onStart bookkeeping intact.
    start.hookMethod(scopedHook(tintTabs) {
        before { param ->
            if ((param.args[0] as? Enum<*>)?.name == "DARK" && light()) param.result = null
        }
    })
    // Clips and explicit RN setFeedChromeDark requests use the same helper outside these scopes.
    for (resume in resumes) {
        resume.hookMethod(scopedHook(tintBars) {
            before { param -> if (light()) param.result = null }
        })
    }
}

package io.github.nexalloy

import android.app.Activity
import android.app.Application
import android.os.Build
import android.os.Bundle
import android.webkit.WebView
import app.morphe.extension.shared.Logger
import app.morphe.extension.shared.ResourceUtils
import app.morphe.extension.shared.Utils
import de.robv.android.xposed.XposedHelpers

val ExtensionResourceHook = patch(name = "<ExtensionResourceHook>") {
    hookExtensionClassLoading(this::class.java.classLoader!!)
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
        // WebView and configuration changes replace AssetManagers, dropping manually added paths.
        // Add module assets before the replacement becomes visible to background threads.
        val hostResourcePath = appContext.applicationInfo.sourceDir
        XposedHelpers.findMethodExact(
            "android.app.ResourcesManager",
            classLoader,
            "createAssetManager",
            "android.content.res.ResourcesKey"
        ).hookMethod {
            after { param ->
                if (param.args[0].getObjectField("mResDir") != hostResourcePath) return@after
                param.result?.callMethod("addAssetPath", modulePath)
            }
        }
    }

    appContext.addModuleAssets()
    ResourceUtils.fallbackPackageName = BuildConfig.APPLICATION_ID

    appContext.callMethod(
        "registerActivityLifecycleCallbacks", object : Application.ActivityLifecycleCallbacks {
            var handleWebView: Boolean = false

            override fun onActivityCreated(activity: Activity, bundle: Bundle?) {
                Logger.printDebug { "onActivityCreated $activity" }
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R && !handleWebView) {
                    WebView(activity).destroy()
                    appContext.addModuleAssets()
                    handleWebView = true
                }

                activity.addModuleAssets()
            }

            override fun onActivityDestroyed(activity: Activity) {
                Logger.printDebug { "onActivityDestroyed $activity" }
            }

            override fun onActivityPaused(activity: Activity) {
                Logger.printDebug { "onActivityPaused $activity" }
            }

            override fun onActivityResumed(activity: Activity) {
                Logger.printDebug { "onActivityResumed $activity" }
                Utils.setActivity(activity)
                activity.addModuleAssets()
            }

            override fun onActivitySaveInstanceState(activity: Activity, bundle: Bundle) {
                Logger.printDebug { "onActivitySaveInstanceState $activity" }
            }

            override fun onActivityStarted(activity: Activity) {
                Logger.printDebug { "onActivityStarted $activity" }
            }

            override fun onActivityStopped(activity: Activity) {
                Logger.printDebug { "onActivityStopped $activity" }
            }
        })
}

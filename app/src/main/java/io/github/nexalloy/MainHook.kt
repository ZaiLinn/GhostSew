package io.github.nexalloy

import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import app.morphe.extension.shared.Utils
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import io.github.libxposed.api.XposedModuleInterface
import io.github.libxposed.api.XposedModuleInterface.PackageReadyParam
import io.github.nexalloy.morphe.ResourceFinder
import io.github.nexalloy.morphe.reddit.REDDIT_PACKAGE
import io.github.nexalloy.morphe.reddit.isModernRedditVersion
import io.github.nexalloy.morphe.reddit.redditPatchesForVersion
import io.github.nexalloy.morphe.resourceMappings
import io.github.nexalloy.revanced.twitch.TWITCH_PACKAGE
import io.github.nexalloy.revanced.twitch.installTwitchAnalyticsStartup
import java.util.concurrent.atomic.AtomicBoolean

class MainHook : XposedModule() {
    lateinit var param: PackageReadyParam
    lateinit var app: Application
    var targetPackageName: String? = null

    fun shouldHook(packageName: String): Boolean {
        if (!configurationsByPackage.containsKey(packageName)) return false
        if (targetPackageName == null) targetPackageName = packageName
        return targetPackageName == packageName
    }

    override fun onModuleLoaded(param: XposedModuleInterface.ModuleLoadedParam) {
        modulePath = moduleApplicationInfo.sourceDir
    }

    override fun onPackageReady(param: PackageReadyParam) {
        if (!param.isFirstPackage) return
        if (!shouldHook(param.packageName)) return
        this.param = param

        injectHostClassLoaderToSelf(MainHook::class.java.classLoader!!, param.classLoader)

        var prewarmedExecutor: PatchExecutor? = null
        var resolvedPatches: Array<Patch>? = null
        val prewarmStarted = AtomicBoolean(false)

        fun initHostEnvironment(app: Application): Array<Patch>? {
            this.app = app
            val resourceIdCache = java.util.concurrent.ConcurrentHashMap<String, Int>()
            resourceMappings = object : ResourceFinder {
                override operator fun get(type: String, name: String): Int {
                    val key = "$type/$name"
                    val id = resourceIdCache[key] ?: app.resources
                        .getIdentifier(name, type, param.packageName)
                        .also { resolved -> resourceIdCache.putIfAbsent(key, resolved) }
                    if (id == 0) throw Exception("Could not find resource type: $type name: $name")
                    return id
                }
            }
            return if (param.packageName == REDDIT_PACKAGE) {
                val forceAll = getRemotePreferences(REDDIT_PACKAGE)
                    .getBoolean("force_all_reddit_patches", false)
                val versionName = runCatching {
                    app.packageManager.getPackageInfo(REDDIT_PACKAGE, 0).versionName
                }.getOrNull()
                if (!forceAll && !isModernRedditVersion(versionName)) {
                    XposedBridge.log(
                        "NexAlloy: Reddit version \"$versionName\" is not verified as 2026.30.0+; applying core patches only. " +
                            "Enable force_all_reddit_patches to override."
                    )
                }
                redditPatchesForVersion(versionName, forceAllPatches = forceAll)
            } else {
                configurationsByPackage[param.packageName]?.patches
            }
        }

        // Start cold-start cache validation, immediate toast, and native DexKit indexing
        // as soon as the Application base context is attached, overlapping with host
        // ContentProvider initialization before Application.onCreate runs.
        val expectedAppClassName = param.applicationInfo.className ?: Application::class.java.name
        ContextWrapper::class.java.getDeclaredMethod("attachBaseContext", Context::class.java).hookMethod {
            after { hookParam ->
                val candidate = hookParam.thisObject as? Application ?: return@after
                if (candidate.javaClass.name != expectedAppClassName) return@after
                if (!prewarmStarted.compareAndSet(false, true)) return@after
                Utils.setContext(candidate)
                if (isReVancedPatched(param)) return@after
                val patches = runCatching { initHostEnvironment(candidate) }.getOrNull() ?: return@after
                resolvedPatches = patches
                // Never let early initialization escape into the host's attachBaseContext;
                // on failure the onCreate path rebuilds the executor and applies patches
                // synchronously (prepared stays false).
                runCatching {
                    PatchExecutor(candidate, param, this@MainHook)
                }.onSuccess { executor ->
                    prewarmedExecutor = executor
                    if (param.packageName == TWITCH_PACKAGE) {
                        runCatching { executor.installTwitchAnalyticsStartup() }.onFailure { XposedBridge.log(it) }
                    }
                    runCatching { executor.prewarmIfColdAsync(patches) }
                        .onFailure { XposedBridge.log(it) }
                }.onFailure { XposedBridge.log(it) }
            }
        }

        inContext(param) { app ->
            if (isReVancedPatched(param)) {
                Utils.showToastLong("GhostSew module does not work with patched app")
                return@inContext
            }
            val patches = resolvedPatches ?: initHostEnvironment(app) ?: return@inContext
            val executor = prewarmedExecutor ?: PatchExecutor(app, param, this)
            executor.applyPatches(patches)
        }
    }

    private fun isReVancedPatched(param: PackageReadyParam): Boolean {
        return runCatching {
            param.classLoader.loadClass("app.morphe.extension.shared.Utils")
        }.isSuccess || runCatching {
            param.classLoader.loadClass("app.morphe.extension.shared.utils.Utils")
        }.isSuccess || runCatching {
            param.classLoader.loadClass("app.revanced.integrations.shared.Utils")
        }.isSuccess || runCatching {
            param.classLoader.loadClass("app.revanced.integrations.shared.utils.Utils")
        }.isSuccess
    }

}

context(xposed: XposedInterface)
fun inContext(lpparam: PackageReadyParam, f: (Application) -> Unit) {
    val appClassName = lpparam.applicationInfo.className ?: Application::class.java.name
    val appClazz = XposedHelpers.findClass(appClassName, lpparam.classLoader)
    appClazz.getMethod("onCreate").hookMethod {
        before {
            val app = it.thisObject as Application
            Utils.setContext(app)
            f(app)
        }
    }
}

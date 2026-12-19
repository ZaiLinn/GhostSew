@file:OptIn(DexKitExperimentalApi::class)

package io.github.nexalloy

import android.annotation.SuppressLint
import android.app.Application
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.widget.Toast
import app.morphe.extension.shared.Logger
import app.morphe.extension.shared.Utils
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModuleInterface
import io.github.nexalloy.BuildConfig.DEBUG
import io.github.nexalloy.common.PatchFailureSummary
import io.github.nexalloy.common.PatchLoadDiagnostics
import io.github.nexalloy.common.PatchLoadDiagnosticsStore
import io.github.nexalloy.common.PatchTimingSummary
import io.github.nexalloy.common.SkippedCapabilitySummary
import io.github.nexalloy.common.sanitizeDiagnosticMessage
import io.github.nexalloy.morphe.Fingerprint
import io.github.nexalloy.morphe.FingerprintQueryCache
import io.github.nexalloy.morphe.cacheKey
import io.github.nexalloy.morphe.persistentKey
import io.github.nexalloy.morphe.fingerprintCacheIdentity
import io.github.nexalloy.morphe.canReuseFingerprintCache
import io.github.nexalloy.morphe.FingerprintPrefetchPlan
import io.github.nexalloy.morphe.PrefetchBudget
import org.luckypray.dexkit.DexKitBridge
import org.luckypray.dexkit.DexKitCacheBridge
import org.luckypray.dexkit.annotations.DexKitExperimentalApi
import org.luckypray.dexkit.result.ClassData
import org.luckypray.dexkit.result.FieldData
import org.luckypray.dexkit.result.MethodData
import org.luckypray.dexkit.wrap.DexClass
import org.luckypray.dexkit.wrap.DexField
import org.luckypray.dexkit.wrap.DexMethod
import java.io.File
import java.lang.reflect.Member
import kotlin.reflect.KProperty0
import kotlin.system.measureTimeMillis

/** Upper bound for waiting on the background cold-start index from the host's main thread. */
private const val PREWARM_JOIN_TIMEOUT_MS = 15_000L

@SuppressLint("CommitPrefEdits")
class PatchExecutor(
    val appContext: Application,
    val lpparam: XposedModuleInterface.PackageReadyParam,
    xposed: XposedInterface
) : IHook(xposed) {
    override val classLoader = lpparam.classLoader

    /**
     * @see io.github.nexalloy.activity.readSettingsState
     * */
    private val patchPreferences = xposed.getRemotePreferences(lpparam.packageName)

    private lateinit var patches: Array<Patch>
    private val planRecorder = PatchPlanRecorder { name, plan ->
        if (!DEBUG) {
            val key = FingerprintPrefetchPlan.PREFIX + name
            val previous = cache.getStringList(key, emptyList()).orEmpty()
            cache.putStringList(key, FingerprintPrefetchPlan.merge(previous, plan))
        }
    }
    private val startupMetrics = StartupMetrics()
    private val prepareLock = Any()
    private var prepared = false
    @Volatile
    private var coldPrewarmFuture: java.util.concurrent.CompletableFuture<Unit>? = null
    private var patchThread: Thread? = null
    private var queryStats: FingerprintQueryCache.Stats? = null
    internal var coldStart = true
        private set

    // cache
    private val moduleRel = BuildConfig.COMMIT_HASH
    internal val cache by lazy { SharedPrefCache(appContext) }
    internal val installedVersionName: String? by lazy {
        runCatching { hostPackageInfo.versionName }.getOrNull()
    }
    private val hostPackageInfo by lazy {
        appContext.packageManager.getPackageInfo(appContext.packageName, 0)
    }

    /**
     * The bridge is created lazily. On a warm start every fingerprint is served by
     * [cache] via the fast-cached accessors below, so libdexkit.so is never loaded
     * and the host dex is never parsed. The first cache miss pays that cost instead.
     * Synchronized: the prefetch pool and the main thread can race on first use.
     */
    private var dexkitBridge: DexKitCacheBridge.RecyclableBridge? = null

    @Synchronized
    private fun dexkit(): DexKitCacheBridge.RecyclableBridge {
        dexkitBridge?.let { return it }
        System.loadLibrary("dexkit")
        DexKitCacheBridge.init(cache)
        return DexKitCacheBridge.create("", lpparam.applicationInfo.sourceDir)
            .also { dexkitBridge = it }
    }

    // QueryCache currently serializes each bridge. One speculative worker limits
    // contention while the patch thread executes required work in order.
    private var prefetchPool: java.util.concurrent.ExecutorService? = null

    private fun startFingerprintPrefetch() {
        if (DEBUG) return
        val enabledNames = patches.map { it.name }.filter { it.isNotEmpty() }.distinct()
        val plans = enabledNames.associateWith {
            cache.getStringList(FingerprintPrefetchPlan.PREFIX + it, emptyList()).orEmpty()
        }
        val names = FingerprintPrefetchPlan.select(lpparam.packageName, enabledNames, plans)
        startupMetrics.planned = names.size
        if (names.isEmpty()) return
        val budget = PrefetchBudget()
        // Initialize only learned dependencies, on the ColdIndex thread. Workers cannot
        // hold initialization locks needed by patches. Stale names are optional misses.
        // Class initialization can be arbitrarily expensive, so the budget is checked
        // before every load, not only before the loop.
        val loaded = names.mapNotNull { name ->
            if (!budget.hasTime()) return@mapNotNull null
            runCatching {
                val type = Class.forName(name, true, javaClass.classLoader)
                type.getDeclaredField("INSTANCE").apply { isAccessible = true }.get(null) as Fingerprint
            }.getOrNull()
        }
        if (loaded.isEmpty() || !budget.hasTime()) return
        val pool = java.util.concurrent.Executors.newSingleThreadExecutor { r ->
            Thread(r, "NexAlloy-Prefetch").apply { isDaemon = true }
        }
        prefetchPool = pool
        loaded.forEach { fingerprint ->
            pool.execute {
                if (!budget.hasTime() || Thread.currentThread().isInterrupted) return@execute
                startupMetrics.started.incrementAndGet()
                runCatching {
                    getDexMethod(fingerprint.cacheKey) {
                        fingerprint.run()
                    }
                    startupMetrics.completed.add(fingerprint.cacheKey)
                }
            }
        }
    }

    private fun stopFingerprintPrefetch() {
        prefetchPool?.let { pool ->
            pool.shutdownNow()
            // Native queries cannot be interrupted. Wait for in-flight writers before
            // persisting the final snapshot or releasing their native bridge.
            var interrupted = false
            while (!pool.isTerminated) {
                try {
                    pool.awaitTermination(100, java.util.concurrent.TimeUnit.MILLISECONDS)
                } catch (_: InterruptedException) {
                    interrupted = true
                }
            }
            if (interrupted) Thread.currentThread().interrupt()
        }
        prefetchPool = null
    }

    private fun compatible(patch: Patch) =
        patch.supportedVersions == null || patch.supportsVersion(installedVersionName)

    internal fun isPatchEnabled(patch: Patch): Boolean {
        if (!compatible(patch)) return false
        return if (patch.isToggleable) patchPreferences.getBoolean(patch.name, patch.use) else patch.use
    }

    internal fun getPatchString(key: String, default: String = ""): String =
        patchPreferences.getString(key, default) ?: default

    private fun selectEnabledPatches(candidates: Array<Patch>): Array<Patch> =
        candidates.filter(::isPatchEnabled).toTypedArray()

    /**
     * Validates cache state early (e.g. right after [Application.attachBaseContext]).
     * Warm starts finish in sub-millisecond time without spawning threads; cold starts
     * immediately dispatch the Toast on an unblocked [HandlerThread] Looper and kick off
     * native DexKit indexing + prefetching in parallel with host ContentProvider startup.
     */
    internal fun prewarmIfColdAsync(candidates: Array<Patch>) {
        synchronized(prepareLock) {
            if (prepared) return
            this.patches = selectEnabledPatches(candidates)
            // No enabled patches means no host code is touched: skip the cold-start
            // toast, full native index and prefetch entirely for this app.
            if (this.patches.isEmpty()) {
                prepared = true
                XposedBridge.log(
                    "NexAlloy ${lpparam.packageName}: no patches enabled, skipping prewarm"
                )
                return
            }
            startupMetrics.cacheLoadMs = measureTimeMillis { loadCacheIfValid() }
            prepared = true
            if (!coldStart || this.patches.none(Patch::prewarmDexKit)) return
            showImmediateColdStartToast()
            val future = java.util.concurrent.CompletableFuture<Unit>()
            coldPrewarmFuture = future
            Thread({
                try {
                    runColdIndexAndPrefetch()
                    future.complete(Unit)
                } catch (t: Throwable) {
                    XposedBridge.log(t)
                    future.complete(Unit)
                }
            }, "NexAlloy-ColdIndex").apply {
                isDaemon = true
                start()
            }
        }
    }

    private fun runColdIndexAndPrefetch() {
        // Every enabled patch will re-query, so build all native indexes up front
        // in one multithreaded pass instead of lazily during ~hundreds of
        // sequential queries. Fail-closed: without the preload queries still work.
        startupMetrics.indexMs = measureTimeMillis {
            runCatching {
                dexkit().withBridge {
                    it.initFullCache()
                }
            }.onFailure { XposedBridge.log(it) }
        }
        XposedBridge.log("NexAlloy dex preload: ${startupMetrics.indexMs}ms")
        startupMetrics.prefetchInitMs = measureTimeMillis { startFingerprintPrefetch() }
    }

    private fun showImmediateColdStartToast() {
        // Dispatch Toast from a dedicated HandlerThread Looper so NotificationManagerService
        // displays it immediately instead of queuing behind the blocked main thread Looper.
        runCatching {
            val toastThread = HandlerThread("NexAlloy-Toast").apply {
                isDaemon = true
                start()
            }
            val handler = Handler(toastThread.looper)
            val dispatched = java.util.concurrent.CountDownLatch(1)
            handler.post {
                try {
                    Toast.makeText(
                        appContext.applicationContext ?: appContext,
                        "NexAlloy is initializing, please wait...",
                        Toast.LENGTH_LONG
                    ).show()
                } catch (t: Throwable) {
                    Logger.printException({ "Cold-start toast failed" }, t)
                } finally {
                    dispatched.countDown()
                }
            }
            handler.postDelayed({ runCatching { toastThread.quitSafely() } }, 4_500L)
            dispatched.await(50L, java.util.concurrent.TimeUnit.MILLISECONDS)
        }
    }

    private val failureReasons = linkedMapOf<String, String>()
    private val skippedCapabilities = linkedMapOf<Pair<String, String>, String>()

    fun applyPatches(patches: Array<Patch>) {
        patchThread = Thread.currentThread()
        val t = measureTimeMillis {
            val prewarm = synchronized(prepareLock) {
                if (!prepared) {
                    this.patches = selectEnabledPatches(patches)
                    if (this.patches.isNotEmpty()) {
                        startupMetrics.cacheLoadMs = measureTimeMillis { loadCacheIfValid() }
                    }
                    prepared = true
                    if (coldStart && this.patches.any(Patch::prewarmDexKit)) {
                        showImmediateColdStartToast()
                    }
                }
                coldPrewarmFuture
            }
            // Nothing enabled in the module settings for this app: no host code would
            // be touched, so do not run the index, prefetch, cache save or patch blocks.
            if (this.patches.isEmpty()) {
                XposedBridge.log(
                    "NexAlloy ${lpparam.packageName}: no patches enabled, skipping initialization"
                )
                return
            }
            if (coldStart && this.patches.any(Patch::prewarmDexKit)) {
                if (prewarm != null) {
                    // Bound the wait: a wedged native index must not block the host's
                    // onCreate indefinitely. On timeout the ColdIndex thread is abandoned
                    // (it is a daemon) and queries fall back to lazy on-demand execution.
                    try {
                        prewarm.get(PREWARM_JOIN_TIMEOUT_MS, java.util.concurrent.TimeUnit.MILLISECONDS)
                    } catch (_: java.util.concurrent.TimeoutException) {
                        XposedBridge.log(
                            "NexAlloy cold index prewarm exceeded ${PREWARM_JOIN_TIMEOUT_MS}ms; continuing without it"
                        )
                    } catch (_: InterruptedException) {
                        Thread.currentThread().interrupt()
                    } catch (e: java.util.concurrent.ExecutionException) {
                        XposedBridge.log(e)
                    }
                } else {
                    runColdIndexAndPrefetch()
                }
            }
            try {
                XposedBridge.log("NexAlloy version: ${BuildConfig.BUILD_TYPE} ${BuildConfig.VERSION_NAME} ${BuildConfig.COMMIT_HASH}")
                XposedBridge.log("${lpparam.applicationInfo.packageName} version: ${getAppVersion()}")

                startupMetrics.patchesMs = measureTimeMillis { executePatches() }
            } finally {
                startupMetrics.drainMs = measureTimeMillis { stopFingerprintPrefetch() }
                try {
                    dexkitBridge?.withBridge { queryStats = FingerprintQueryCache.shared.stats(it) }
                    startupMetrics.saveMs = measureTimeMillis { cache.saveCache() }
                } finally {
                    try {
                        dexkitBridge?.close()
                    } finally {
                        FingerprintQueryCache.shared.clearClosedBridges()
                    }
                }
            }
            finalizePatching()
            logDebugInfo()
        }
        XposedBridge.log("NexAlloy startup: " + startupMetrics.json(lpparam.packageName, coldStart, t, dexkitBridge != null, queryStats))
        XposedBridge.log(
            "NexAlloy ${lpparam.packageName} ${if (coldStart) "cold" else "warm"} init: ${t}ms"
        )
        recordLoadDiagnostics(t)
    }

    private fun recordLoadDiagnostics(totalMs: Long) {
        val applied = planRecorder.appliedPatches.count { it.isToggleable }
        val failures = planRecorder.failedPatches.map { patch ->
            PatchFailureSummary(
                patchName = patch.name.ifBlank { "<internal>" },
                error = failureReasons[patch.name] ?: "Unknown error",
            )
        }
        val slowest = planRecorder.timings
            .filter { it.first.isNotBlank() }
            .sortedByDescending { it.second }
            .take(3)
            .map { PatchTimingSummary(it.first, it.second) }
        val skipped = skippedCapabilities.entries.take(20).map { (key, reason) ->
            SkippedCapabilitySummary(patchName = key.first, feature = key.second, reason = reason)
        }
        PatchLoadDiagnosticsStore.recordFromHostAsync(
            appContext,
            PatchLoadDiagnostics(
                packageName = lpparam.packageName,
                hostVersion = installedVersionName ?: "unknown",
                moduleVersion = BuildConfig.VERSION_NAME,
                coldStart = coldStart,
                totalMs = totalMs,
                appliedCount = applied,
                failedPatches = failures,
                slowestPatches = slowest,
                skippedCapabilities = skipped,
            ),
        )
    }

    /**
     * Per-app patch code stamp (BuildConfig.PATCH_APP_CODE_STAMPS is `"<pkg>:<stamp>;..."`),
     * combined with the shared infrastructure stamp. Host apps whose patch sources are
     * not stamped fall back to the module-wide identity and re-index on every module
     * reinstall.
     */
    private fun patchCodeStamp(): String? {
        if (BuildConfig.PATCH_APP_CODE_STAMPS.isEmpty()) return null
        val appStamp = BuildConfig.PATCH_APP_CODE_STAMPS.split(';')
            .firstOrNull { it.substringBefore(':') == appContext.packageName }
            ?.substringAfter(':', "") ?: return null
        if (appStamp.isEmpty()) return null
        return BuildConfig.PATCH_SHARED_CODE_STAMP + ":" + appStamp
    }

    @Suppress("UNCHECKED_CAST")
    private fun loadCacheIfValid() {
        // APK installation/content metadata invalidates same-version local rebuilds.
        // Debug never reuses query results or prefetch plans across process starts.
        val packageInfo = hostPackageInfo
        val moduleApk = File(modulePath)
        val id = fingerprintCacheIdentity(packageInfo.lastUpdateTime, modulePath,
            moduleApk.length(), moduleApk.lastModified(), moduleRel, BuildConfig.VERSION_CODE,
            patchCodeStamp())
        val cachedId = cache.getString("id", null)
        coldStart = !canReuseFingerprintCache(DEBUG, cachedId, id)

        Logger.printInfo { "cache ID : $id" }
        Logger.printInfo { "cached ID: ${cachedId ?: ""}" }
        Logger.printInfo { "Using cached keys: ${!coldStart}" }

        if (coldStart) {
            // Only names of previous dependencies survive invalidation, never results.
            val plans = if (DEBUG) emptyMap() else cache.getAllKeys().filter {
                it.startsWith(FingerprintPrefetchPlan.PREFIX)
            }.associateWith { cache.getStringList(it, emptyList()).orEmpty() }
            cache.clearAll()
            cache.putString("id", id)
            plans.forEach { (key, names) -> cache.putStringList(key, names) }
        }
    }

    private fun executePatches() {
        patches.forEach { hook ->
            if (planRecorder.appliedPatches.contains(hook)) return@forEach
            /**
             * @see io.github.nexalloy.activity.readSettingsState
             * */
            Logger.printDebug { "Applying patch: ${hook.name}" }
            planRecorder.runTopLevel(hook, onError = { error ->
                val mismatch = generateSequence(error) { it.cause }.take(16).filterIsInstance<HookTargetMismatch>().firstOrNull()
                val summary = mismatch?.message
                    ?: buildString {
                        append(error.javaClass.simpleName)
                        if (!error.message.isNullOrBlank()) append(": ").append(error.message)
                    }
                failureReasons[hook.name] = sanitizeDiagnosticMessage(summary)
                if (mismatch != null) {
                    XposedBridge.log("NexAlloy ${lpparam.packageName} $installedVersionName [${hook.name}] ${mismatch.message}")
                } else XposedBridge.log(error)
            }) {
                it.run(this)
            }
        }
        XposedBridge.log("NexAlloy slow patches: " + planRecorder.timings
            .sortedByDescending { it.second }
            .take(5).joinToString { "${it.first}=${it.second}ms" })
    }

    private fun finalizePatching() {
        val failedPatches = planRecorder.failedPatches
        val success = failedPatches.isEmpty()
        if (!success) {
            XposedBridge.log("${lpparam.applicationInfo.packageName} version: ${getAppVersion()}")
            Utils.showToastLong("Error while apply following patches:\n${failedPatches.joinToString { it.name }}")
        }
    }

    private fun logDebugInfo() {
        val success = planRecorder.failedPatches.isEmpty()
        if (DEBUG) {
            if (success) {
                Utils.showToastLong("apply patches success")
            }
        }
    }

    private fun getAppVersion(): String {
        val packageInfo = hostPackageInfo
        val versionName = packageInfo.versionName
        val versionCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            packageInfo.longVersionCode
        } else {
            @Suppress("DEPRECATION") packageInfo.versionCode
        }
        return "$versionName ($versionCode)"
    }

    fun dependsOn(vararg patches: Patch) {
        patches.forEach { hook ->
            planRecorder.runDependency(hook) {
                check(compatible(it)) { "${it.name} does not support $installedVersionName" }
                it.run(this)
            }
        }
    }

    /**
     * Installs an optional capability of the running patch. When the host does not have what
     * [install] needs, the capability is skipped, recorded for the load diagnostics, and the
     * rest of the patch keeps installing. Any other failure still fails the patch.
     *
     * @return true when the capability was installed.
     */
    fun installCapability(feature: String, install: () -> Unit): Boolean = try {
        install()
        true
    } catch (error: Throwable) {
        if (!CapabilityFailure.isUnavailable(error)) throw error
        recordSkippedCapability(feature, error)
        false
    }

    /**
     * Same as [installCapability], but no failure of [install] can fail the patch. For
     * capabilities that must never take down the features they support.
     */
    fun installOptionalCapability(feature: String, install: () -> Unit): Boolean = try {
        install()
        true
    } catch (error: Throwable) {
        recordSkippedCapability(feature, error)
        false
    }

    private fun recordSkippedCapability(feature: String, error: Throwable) {
        val patchName = planRecorder.currentPatchName().ifBlank { "<internal>" }
        val reason = sanitizeDiagnosticMessage(CapabilityFailure.reason(error))
        skippedCapabilities[patchName to feature] = reason
        XposedBridge.log(
            "NexAlloy ${lpparam.packageName} $installedVersionName [$patchName] $feature unavailable: $reason"
        )
    }

    val KProperty0<FindMethodFunc>.dexMethod
        get() = getDexMethod(cacheKey, this.get())

    val KProperty0<FindMethodFunc>.method
        get() = dexMethod.toMethod()

    val KProperty0<FindMethodFunc>.constructor
        get() = dexMethod.toConstructor()

    val KProperty0<FindMethodFunc>.member
        get() = dexMethod.toMember()

    private inline fun optionalMember(feature: String, resolve: () -> Member): Member? =
        runCatching(resolve).onFailure { error ->
            if (error is HookTargetMismatch) {
                XposedBridge.log("NexAlloy ${lpparam.packageName} $installedVersionName [optional] ${error.message}")
            }
            if (CapabilityFailure.isUnavailable(error)) recordSkippedCapability(feature, error)
        }.getOrNull()

    val KProperty0<FindMethodFunc>.memberOrNull
        get() = optionalMember(this.name) { this.member }

    fun KProperty0<FindMethodFunc>.hookMethod(block: HookDsl<IHookCallback>.() -> Unit) {
        dexMethod.hookMethod(block)
    }

    fun KProperty0<FindMethodFunc>.hookMethod(callback: XC_MethodHook) {
        dexMethod.hookMethod(callback)
    }

    val KProperty0<FindMethodListFunc>.dexMethodList
        get() = getDexMethods(cacheKey, this.get())

    val KProperty0<FindFieldFunc>.dexField
        get() = getDexField(cacheKey, this.get())

    val KProperty0<FindFieldFunc>.field
        get() = dexField.toField()

    val KProperty0<FindFieldListFunc>.fieldList
        get() = (fastCachedList(cacheKey, 'f', 'l') { raw -> raw.map { DexField(it) } }
            ?: dexkit().getFieldsDirect(cacheKey, wrapFindList(cacheKey, this.get()) { it.descriptor }))
            .map { it.toField() }

    val KProperty0<FindFieldFunc>.declaredClass
        get() = classLoader.loadClass(dexField.declaredClassName)

    val KProperty0<FindFieldFunc>.type
        get() = classLoader.loadClass(dexField.className)

    val KProperty0<FindClassFunc>.dexClass
        get() = getDexClass(cacheKey, this.get())

    val KProperty0<FindClassFunc>.clazz
        get() = dexClass.toClass()

    // Fingerprint object extensions

    fun Fingerprint.hookMethod(block: HookDsl<IHookCallback>.() -> Unit) {
        member.hookMethod(block)
    }

    fun Fingerprint.hookMethod(callback: XC_MethodHook) {
        member.hookMethod(callback)
    }

    val Fingerprint.dexMethod: DexMethod
        get() {
            val key = persistentKey
            val result = if (key != null) {
                getDexMethod(key) { this@dexMethod.run() }
            } else {
                lateinit var uncached: DexMethod
                dexkit().withBridge { bridge ->
                    uncached = with(bridge) { DexMethod(this@dexMethod.runOrNotFound().descriptor) }
                }
                uncached
            }
            validateDescriptor(result)
            return result
        }

    val Fingerprint.member get() = dexMethod.toMember().also { validateModifiers(it.modifiers) }

    val Fingerprint.memberOrNull
        get() = optionalMember(this::class.simpleName ?: "fingerprint") { this.member }

    val Fingerprint.method get() = dexMethod.toMethod().also { validateModifiers(it.modifiers) }

    val Fingerprint.declaredClass get() = classLoader.loadClass(dexMethod.declaredClassName)

    val Fingerprint.constructor get() = dexMethod.toConstructor().also { validateModifiers(it.modifiers) }

    private inline fun <reified T : Any> wrapFind(
        key: String,
        crossinline funcFunc: DexKitBridge.() -> T,
        crossinline serializer: (T) -> String
    ): DexKitBridge.() -> T? {
        return {
            try {
                funcFunc().also { Logger.printInfo { "$key Matches: ${serializer(it)}" } }
            } catch (e: Exception) {
                Logger.printInfo({ "Fingerprint $key Not Found" }, e)
                null
            }
        }
    }

    private inline fun <reified T : Any> wrapFindList(
        key: String,
        crossinline funcFunc: DexKitBridge.() -> List<T>,
        crossinline serializer: (T) -> String
    ): DexKitBridge.() -> List<T> {
        return {
            try {
                funcFunc().also {
                    Logger.printInfo { "$key Matches: ${it.joinToString { serializer(it) }}" }
                }
            } catch (e: Exception) {
                Logger.printInfo({ "Fingerprint $key Not Found" }, e)
                emptyList()
            }
        }
    }

    private inline fun getDexClass(
        key: String, crossinline findFunc: DexKitBridge.() -> ClassData
    ): DexClass = fastCached(key, 'c', 's') { DexClass(it) }
        ?: dexkit().getClassDirectOrNull(key, wrapFind(key, findFunc) { it.descriptor })
        ?: throw HookTargetNotFound("fingerprint $key")

    private inline fun getDexMethod(
        key: String, crossinline findFunc: DexKitBridge.() -> MethodData
    ): DexMethod = fastCached(key, 'm', 's') { DexMethod(it) }
        ?: dexkit().getMethodDirectOrNull(key, wrapFind(key, findFunc) { it.descriptor })
        ?: throw HookTargetNotFound("fingerprint $key")

    private inline fun getDexField(
        key: String, crossinline findFunc: DexKitBridge.() -> FieldData
    ): DexField = fastCached(key, 'f', 's') { DexField(it) }
        ?: dexkit().getFieldDirectOrNull(key, wrapFind(key, findFunc) { it.descriptor })
        ?: throw HookTargetNotFound("fingerprint $key")

    private inline fun getDexMethods(
        key: String, crossinline findFunc: DexKitBridge.() -> List<MethodData>
    ): List<DexMethod> = fastCachedList(key, 'm', 'l') { raw -> raw.map { DexMethod(it) } }
        ?: dexkit().getMethodsDirectOrEmpty(
            key, wrapFindList(key, findFunc) { it.descriptor })

    // Mirrors DexKitCacheBridge's SharedPreferences key layout (CacheBridgeKeys) so
    // cache hits are served without creating the bridge. Any miss or value that fails
    // to parse falls back to the library, which re-checks the same cache before it
    // queries, so the fallback path stays correct on its own.
    private fun cacheSegment(raw: String): String {
        val hex = "0123456789ABCDEF"
        val out = StringBuilder(raw.length)
        for (byte in raw.toByteArray(Charsets.UTF_8)) {
            val value = byte.toInt() and 0xFF
            val ch = value.toChar()
            if (ch == ':' || ch == '%') {
                out.append('%').append(hex[value ushr 4]).append(hex[value and 0x0F])
            } else {
                out.append(ch)
            }
        }
        return out.toString()
    }

    private fun cacheKeyOf(type: Char, result: Char, key: String): String =
        "dkcb::${type}:${result}:user:${cacheSegment(key)}"

    private inline fun <T> fastCached(
        key: String, type: Char, result: Char, build: (String) -> T
    ): T? {
        recordFingerprintDemand(key)
        val value = cache.getString(cacheKeyOf(type, result, key), null)?.let { runCatching { build(it) }.getOrNull() }
        recordCacheResult(key, value != null)
        return value
    }

    private inline fun <T> fastCachedList(
        key: String, type: Char, result: Char, build: (List<String>) -> List<T>
    ): List<T>? {
        recordFingerprintDemand(key)
        val value = cache.getStringList(cacheKeyOf(type, result, key), null)?.let { runCatching { build(it) }.getOrNull() }
        recordCacheResult(key, value != null)
        return value
    }

    private fun recordFingerprintDemand(key: String) {
        if (Thread.currentThread() === patchThread && key.startsWith("fingerprint:")) {
            planRecorder.recordDemand(key.removePrefix("fingerprint:"))
        }
    }

    private fun recordCacheResult(key: String, hit: Boolean) {
        if (Thread.currentThread() !== patchThread) return
        if (hit) {
            startupMetrics.cacheHits++
            if (key in startupMetrics.completed) startupMetrics.used.add(key)
        } else {
            startupMetrics.cacheMisses++
            if (startupMetrics.missKeys.size < 8) startupMetrics.missKeys.add(key)
        }
    }
}

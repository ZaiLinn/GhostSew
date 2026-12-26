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
import io.github.nexalloy.common.SKIPPED_KIND_OPTIONAL_ERROR
import io.github.nexalloy.common.SKIPPED_KIND_UNAVAILABLE
import io.github.nexalloy.common.SkippedCapabilitySummary
import io.github.nexalloy.common.StartupBreakdownSummary
import io.github.nexalloy.common.UnsupportedPatchSummary
import io.github.nexalloy.common.sanitizeDiagnosticMessage
import io.github.nexalloy.morphe.Fingerprint
import io.github.nexalloy.morphe.FingerprintQueryCache
import io.github.nexalloy.morphe.FingerprintRegistry
import io.github.nexalloy.morphe.cacheKey
import io.github.nexalloy.morphe.persistentKey
import io.github.nexalloy.morphe.fingerprintCacheIdentity
import io.github.nexalloy.morphe.IncrementalQueryCache
import io.github.nexalloy.morphe.readQueryStamps
import io.github.nexalloy.morphe.FingerprintPrefetchPlan
import io.github.nexalloy.morphe.PrefetchBudget
import io.github.nexalloy.morphe.PrefetchWorker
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
private const val PREWARM_JOIN_TIMEOUT_MS = 500L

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
    private var recordPrefetchPlans = false
    private val planRecorder = PatchPlanRecorder { name, plan ->
        if (!DEBUG && recordPrefetchPlans) {
            val key = FingerprintPrefetchPlan.PREFIX + name
            FingerprintPrefetchPlan.merge(prefetchCache.getString(key, null), plan)?.let {
                prefetchCache.putString(key, it)
            }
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
    @Volatile
    private var prefetchCacheLoaded = false
    private val prefetchCache by lazy {
        prefetchCacheLoaded = true
        SharedPrefCache(appContext, "xpmorphe_prefetch")
    }
    private val queryCache by lazy { IncrementalQueryCache(cache) { readQueryStamps(modulePath) } }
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
    @Volatile
    private var dexkitBridge: DexKitCacheBridge.RecyclableBridge? = null

    @Synchronized
    private fun dexkit(): DexKitCacheBridge.RecyclableBridge {
        dexkitBridge?.let { return it }
        System.loadLibrary("dexkit")
        DexKitCacheBridge.init(cache)
        return DexKitCacheBridge.create("", lpparam.applicationInfo.sourceDir)
            .also { dexkitBridge = it }
    }

    private sealed interface PrefetchTarget {
        val cacheKey: String
        val type: Char
        val result: Char

        class FingerprintTarget(val fingerprint: Fingerprint) : PrefetchTarget {
            override val cacheKey: String = fingerprint.cacheKey
            override val type: Char = 'm'
            override val result: Char = 's'
        }

        class DirectFinderTarget(
            override val cacheKey: String,
            override val type: Char,
            override val result: Char,
            val finder: Any,
        ) : PrefetchTarget
    }

    private fun loadPrefetchTarget(entry: String): PrefetchTarget? {
        if (!entry.startsWith(FingerprintPrefetchPlan.FINDER_PREFIX)) {
            val type = Class.forName(entry, true, javaClass.classLoader)
            val fp = type.getDeclaredField("INSTANCE").apply { isAccessible = true }.get(null) as Fingerprint
            return PrefetchTarget.FingerprintTarget(fp)
        }
        val parts = entry.split(':')
        if (parts.size != 4) return null
        val typeChar = parts[1].singleOrNull() ?: return null
        val resultChar = parts[2].singleOrNull() ?: return null
        val ownerAndProp = parts[3]
        val sep = ownerAndProp.indexOf('#')
        if (sep <= 0 || sep >= ownerAndProp.lastIndex) return null
        val ownerClass = ownerAndProp.substring(0, sep)
        val propName = ownerAndProp.substring(sep + 1)
        val owner = Class.forName(ownerClass, true, javaClass.classLoader)
        val field = owner.getDeclaredField(propName).apply { isAccessible = true }
        val finder = field.get(null) ?: return null
        return PrefetchTarget.DirectFinderTarget(
            cacheKey = "${FingerprintPrefetchPlan.FINDER_PREFIX}$ownerAndProp",
            type = typeChar,
            result = resultChar,
            finder = finder,
        )
    }

    // Concurrent prefetch pool runs independent queries in parallel with the main patch
    // thread while FingerprintQueryCache / CacheBridgeStore coalesce duplicate keys.
    private val prefetch = PrefetchWorker()

    private fun migrateLegacyPrefetchPlans() {
        val legacyKeys = cache.getAllKeys().filter { it.startsWith(FingerprintPrefetchPlan.PREFIX) }
        if (legacyKeys.isEmpty()) return
        for (key in legacyKeys) {
            val legacyValue = cache.getString(key, null)
            if (!legacyValue.isNullOrEmpty()) {
                val merged = FingerprintPrefetchPlan.merge(
                    prefetchCache.getString(key, null),
                    legacyValue.splitToSequence('|').filterTo(LinkedHashSet()) { it.isNotEmpty() },
                )
                if (merged != null) {
                    prefetchCache.putString(key, merged)
                }
            }
            cache.remove(key)
        }
    }

    private fun startFingerprintPrefetch() {
        if (DEBUG || prefetch.stopped) return
        val enabledNames = patches.map { it.name }.filter { it.isNotEmpty() }.distinct()
        val entries = FingerprintPrefetchPlan.select(lpparam.packageName, enabledNames) {
            val key = FingerprintPrefetchPlan.PREFIX + it
            prefetchCache.getString(key, null) ?: cache.getString(key, null)
        }
        startupMetrics.planned = entries.size
        if (entries.isEmpty()) return
        val loadBudget = PrefetchBudget(durationMs = 2_000L)
        // Initialize only learned dependencies, on the ColdIndex thread. Workers cannot
        // hold initialization locks needed by patches. Stale names are optional misses.
        // Class initialization can be arbitrarily expensive, so the budget is checked
        // before every load, not only before the loop.
        val loaded = entries.mapNotNull { entry ->
            if (prefetch.stopped || !loadBudget.hasTime()) return@mapNotNull null
            runCatching { loadPrefetchTarget(entry) }.getOrNull()
        }
        if (loaded.isEmpty() || prefetch.stopped) return
        val fingerprintTargets = loaded.filterIsInstance<PrefetchTarget.FingerprintTarget>()
        val directFinderTargets = loaded.filterIsInstance<PrefetchTarget.DirectFinderTarget>()
        preseedStringBatchCandidates(fingerprintTargets.map { it.fingerprint })
        // Meet in the middle with the main thread (which walks patches front-to-back) and
        // resolve Fingerprints before DirectFinders so workers do not pile up on shared
        // parent-fingerprint futures.
        val ordered = ArrayList<PrefetchTarget>(loaded.size).apply {
            addAll(fingerprintTargets.asReversed())
            addAll(directFinderTargets.asReversed())
        }
        val cpus = Runtime.getRuntime().availableProcessors()
        val workerCount = (if (cpus >= 4) 2 else 1).coerceAtMost(ordered.size)
        if (workerCount > 1) {
            // Keep total active native worker threads aligned with core count (e.g. 2 concurrent
            // queries x 4 threads = 8 on an 8-core SoC) to avoid L2/L3 thrashing and A520 tail waits
            // while letting the remaining JVM thread overlap reflection and hooking.
            val perQueryThreads = (cpus / 2).coerceIn(2, 4)
            runCatching {
                dexkit().withBridge { bridge ->
                    bridge.setThreadNum(perQueryThreads)
                    bridge.setMaxConcurrentQueries(2)
                }
            }.onFailure { XposedBridge.log(it) }
        }
        val queryBudget = PrefetchBudget()
        val cursor = java.util.concurrent.atomic.AtomicInteger(0)
        prefetch.start(concurrency = workerCount) {
            while (!prefetch.stopped && queryBudget.hasTime() && !Thread.currentThread().isInterrupted) {
                val index = cursor.getAndIncrement()
                if (index >= ordered.size) break
                val target = ordered[index]
                if (cache.getString(cacheKeyOf(target.type, target.result, target.cacheKey), null) != null) continue
                startupMetrics.started.incrementAndGet()
                runCatching {
                    executePrefetchTarget(target)
                    startupMetrics.completed.add(target.cacheKey)
                }
            }
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun executePrefetchTarget(target: PrefetchTarget) {
        when (target) {
            is PrefetchTarget.FingerprintTarget ->
                getDexMethod(target.cacheKey) { target.fingerprint.run() }
            is PrefetchTarget.DirectFinderTarget -> when {
                target.type == 'm' && target.result == 's' ->
                    getDexMethod(target.cacheKey, target.finder as FindMethodFunc)
                target.type == 'm' && target.result == 'l' ->
                    getDexMethods(target.cacheKey, target.finder as FindMethodListFunc)
                target.type == 'f' && target.result == 's' ->
                    getDexField(target.cacheKey, target.finder as FindFieldFunc)
                target.type == 'f' && target.result == 'l' ->
                    getDexFields(target.cacheKey, target.finder as FindFieldListFunc)
                target.type == 'c' && target.result == 's' ->
                    getDexClass(target.cacheKey, target.finder as FindClassFunc)
            }
        }
    }

    /**
     * Scans string-bearing unscoped fingerprints in one native DexKit pass so each
     * subsequent `findMethod` only inspects its pre-matched candidate methods instead
     * of re-scanning every DEX file in the APK.
     */
    private fun preseedStringBatchCandidates(loaded: List<Fingerprint>) {
        val targets = loaded.mapNotNull { fp ->
            val filters = fp.batchStringFilters()
            if (filters.isEmpty()) null else fp to filters
        }
        if (targets.size < 2) return
        val batchMs = measureTimeMillis {
            runCatching {
                dexkit().withBridge { bridge ->
                    val byName = LinkedHashMap<String, Fingerprint>(targets.size)
                    val resolvedGroups = ArrayList<Pair<String, List<Pair<String, org.luckypray.dexkit.query.enums.StringMatchType>>>>(targets.size)
                    for ((fp, filters) in targets) {
                        if (prefetch.stopped) return@withBridge
                        val resolved = runCatching {
                            with(bridge) {
                                filters.map { sf -> sf.stringValue to sf.comparison.value }
                            }
                        }.getOrNull()?.takeIf { it.isNotEmpty() } ?: continue
                        val groupName = fp.javaClass.name
                        byName[groupName] = fp
                        resolvedGroups.add(groupName to resolved)
                    }
                    if (resolvedGroups.size < 2) return@withBridge
                    val matches = bridge.batchFindMethodUsingStrings {
                        for ((groupName, matchers) in resolvedGroups) {
                            addSearchGroup(groupName) {
                                for ((value, matchType) in matchers) {
                                    add(value, matchType)
                                }
                            }
                        }
                    }
                    val seeded = LinkedHashMap<Fingerprint, List<MethodData>>(resolvedGroups.size)
                    for ((groupName, fp) in byName) {
                        seeded[fp] = matches[groupName].orEmpty()
                    }
                    FingerprintQueryCache.shared.putBatchCandidates(bridge, seeded)
                }
            }.onFailure { XposedBridge.log(it) }
        }
        XposedBridge.log("GhostSew string batch: ${targets.size} groups in ${batchMs}ms")
    }

    private fun closeDexKit() {
        try {
            dexkitBridge?.close()
        } finally {
            FingerprintQueryCache.shared.clearClosedBridges()
        }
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
     * Warm YouTube starts overlap reflection with provider startup. Cold starts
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
                    "GhostSew ${lpparam.packageName}: no patches enabled, skipping prewarm"
                )
                return
            }
            startupMetrics.cacheLoadMs = measureTimeMillis { loadCacheIfValid() }
            prepared = true
            if (this.patches.none(Patch::prewarmDexKit)) return
            if (!coldStart) {
                val keys = cache.getAllKeys().toList()
                if (keys.size >= 20) {
                    val targets = WarmHookTargets(classLoader)
                    warmTargets = targets
                    val budget = PrefetchBudget(durationMs = 750)
                    val concurrency = if (keys.size >= 200) 2 else 1
                    targets.prepareParallel(
                        keys = keys,
                        concurrency = concurrency,
                        active = { warmTargets === targets && budget.hasTime() },
                    ) {
                        cache.getString(it, null)
                    }
                }
                return
            }
            showImmediateColdStartToast()
            val future = java.util.concurrent.CompletableFuture<Unit>()
            Thread({
                try {
                    runColdIndexAndPrefetch()
                } catch (t: Throwable) {
                    XposedBridge.log(t)
                } finally {
                    // Planning and batch seeding also use the bridge.
                    future.complete(Unit)
                }
            }, "GhostSew-ColdIndex").apply {
                isDaemon = true
                start()
            }
            coldPrewarmFuture = future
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
        XposedBridge.log("GhostSew dex preload: ${startupMetrics.indexMs}ms")
        startupMetrics.prefetchInitMs = measureTimeMillis { startFingerprintPrefetch() }
    }

    private fun showImmediateColdStartToast() {
        // Dispatch Toast from a dedicated HandlerThread Looper so NotificationManagerService
        // displays it immediately instead of queuing behind the blocked main thread Looper.
        runCatching {
            object : HandlerThread("GhostSew-Toast") {
                override fun onLooperPrepared() {
                    Handler(looper).postDelayed({ quitSafely() }, 4_500L)
                    runCatching {
                        Toast.makeText(
                            appContext.applicationContext ?: appContext,
                            "GhostSew is initializing, please wait...",
                            Toast.LENGTH_LONG
                        ).show()
                    }.onFailure { Logger.printException({ "Cold-start toast failed" }, it) }
                }
            }.apply {
                isDaemon = true
                start()
            }
        }
    }

    private val failureReasons = linkedMapOf<String, String>()
    private val skippedCapabilities = linkedMapOf<Pair<String, String>, SkippedCapabilitySummary>()

    fun applyPatches(patches: Array<Patch>) {
        patchThread = Thread.currentThread()
        val loadStartedAtMs = System.currentTimeMillis()
        val startedElapsedMs = android.os.SystemClock.uptimeMillis()
        val unsupported = runCatching { collectUnsupportedPatches(patches) }.getOrDefault(emptyList())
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
                    "GhostSew ${lpparam.packageName}: no patches enabled, skipping initialization"
                )
                recordLoadDiagnostics(
                    totalMs = (android.os.SystemClock.uptimeMillis() - startedElapsedMs).coerceAtLeast(0L),
                    loadStartedAtMs = loadStartedAtMs,
                    unsupported = unsupported,
                )
                return
            }
            // Without early preparation, resolve demanded queries lazily on the patch path.
            if (prewarm != null) {
                startupMetrics.prewarmWaitMs = measureTimeMillis {
                    try {
                        prewarm.get(PREWARM_JOIN_TIMEOUT_MS, java.util.concurrent.TimeUnit.MILLISECONDS)
                    } catch (_: java.util.concurrent.TimeoutException) {
                        XposedBridge.log(
                            "GhostSew cold index prewarm exceeded ${PREWARM_JOIN_TIMEOUT_MS}ms; continuing without it"
                        )
                    } catch (_: InterruptedException) {
                        Thread.currentThread().interrupt()
                    } catch (e: java.util.concurrent.ExecutionException) {
                        XposedBridge.log(e)
                    }
                }
            }
            try {
                XposedBridge.log("GhostSew version: ${BuildConfig.BUILD_TYPE} ${BuildConfig.VERSION_NAME} ${BuildConfig.COMMIT_HASH}")
                XposedBridge.log("${lpparam.applicationInfo.packageName} version: ${getAppVersion()}")

                val cpuStart = android.os.SystemClock.currentThreadTimeMillis()
                FingerprintQueryCache.shared.setThreadDemandObserver { fp ->
                    if (FingerprintRegistry.isRegistered(fp)) {
                        planRecorder.recordDemand(fp.javaClass.name)
                    }
                }
                try {
                    startupMetrics.patchesMs = measureTimeMillis { executePatches() }
                } finally {
                    FingerprintQueryCache.shared.setThreadDemandObserver(null)
                }
                startupMetrics.patchCpuMs = android.os.SystemClock.currentThreadTimeMillis() - cpuStart
            } finally {
                // A speculative class load can finish independently. Never join it on the main thread.
                startupMetrics.warmTargetsUsed = warmTargets?.used?.get() ?: 0
                warmTargets = null
                val idle: Boolean
                startupMetrics.drainMs = measureTimeMillis { idle = prefetch.stop() }
                if (idle && prewarm?.isDone != false) {
                    runCatching {
                        dexkitBridge?.withBridge { queryStats = FingerprintQueryCache.shared.stats(it) }
                    }.onFailure { XposedBridge.log(it) }
                }
                if (prewarm != null || dexkitBridge != null || recordPrefetchPlans || cache.hasPendingChanges()) {
                    val save = java.util.concurrent.CompletableFuture<Long?>()
                    startupMetrics.cacheSave = save
                    prefetch.finishAsync(prewarm) {
                        runCatching {
                            try {
                                val elapsed = kotlin.time.measureTime {
                                    if (!DEBUG && recordPrefetchPlans) migrateLegacyPrefetchPlans()
                                    queryCache.finish(dexkitBridge != null)
                                    if (prefetchCacheLoaded) prefetchCache.saveCache()
                                }.inWholeMilliseconds
                                save.complete(elapsed)
                                XposedBridge.log("GhostSew cache save: ${lpparam.packageName} ${elapsed}ms")
                            } finally {
                                if (!save.isDone) save.complete(null)
                                closeDexKit()
                            }
                        }.onFailure { XposedBridge.log(it) }
                    }
                }
            }
            finalizePatching()
            logDebugInfo()
        }
        XposedBridge.log("GhostSew startup: " + startupMetrics.json(lpparam.packageName, coldStart, t, dexkitBridge != null, queryStats))
        XposedBridge.log(
            "GhostSew ${lpparam.packageName} ${if (coldStart) "cold" else "warm"} init: ${t}ms"
        )
        recordLoadDiagnostics(t, loadStartedAtMs, unsupported)
    }

    private fun collectUnsupportedPatches(resolvedCandidates: Array<Patch>): List<UnsupportedPatchSummary> {
        val hostVersion = installedVersionName
        val resolvedNames = resolvedCandidates.mapTo(HashSet()) { it.name }
        val allUserPatches = (configurationsByPackage[lpparam.packageName]?.patches ?: resolvedCandidates)
            .filter { it.isToggleable }
            .distinctBy { it.name }
        return allUserPatches.mapNotNull { candidate ->
            val supportsVersion = candidate.supportsVersion(hostVersion)
            val inBranch = candidate.name in resolvedNames
            if (supportsVersion && inBranch) return@mapNotNull null
            UnsupportedPatchSummary(
                patchName = candidate.name,
                supportedVersions = candidate.supportedVersions?.sorted().orEmpty(),
                reason = if (!inBranch) "Not included in this host branch" else "",
            )
        }.take(30)
    }

    private fun recordLoadDiagnostics(
        totalMs: Long,
        loadStartedAtMs: Long,
        unsupported: List<UnsupportedPatchSummary>,
    ) {
        val applied = planRecorder.appliedPatches.count { it.isToggleable }
        val failedTotal = planRecorder.failedPatches.size
        val failures = planRecorder.failedPatches.take(PatchLoadDiagnostics.MAX_FAILED_PATCHES).map { patch ->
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
        val skipped = skippedCapabilities.values.toList()
            .sortedByDescending { !it.isExpectedUnavailable }
            .take(20)
        if (applied > 0 || failures.isNotEmpty()) {
            io.github.nexalloy.common.RuntimeCrashReporter.install(
                hostContext = appContext,
                loadStartedAtMs = loadStartedAtMs,
                packageName = lpparam.packageName,
                hostVersion = installedVersionName ?: "unknown",
                moduleVersion = BuildConfig.VERSION_NAME,
            )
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
                loadStartedAtMs = loadStartedAtMs,
                failedTotal = failedTotal,
                unsupportedPatches = unsupported,
                performance = StartupBreakdownSummary(
                    indexMs = startupMetrics.indexMs,
                    patchesMs = startupMetrics.patchesMs,
                    cacheLoadMs = startupMetrics.cacheLoadMs,
                    drainMs = startupMetrics.drainMs,
                    saveMs = startupMetrics.saveMs,
                    cacheHits = startupMetrics.cacheHits,
                    cacheMisses = startupMetrics.cacheMisses,
                ),
            ),
            cacheSave = startupMetrics.cacheSave,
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
        val stamp = patchCodeStamp()
        fun identity(code: String?) = fingerprintCacheIdentity(
            packageInfo.lastUpdateTime, modulePath, moduleApk.length(), moduleApk.lastModified(),
            moduleRel, BuildConfig.VERSION_CODE, code,
        )
        // Revalidate compiled dependencies once per installation, even on same-version rebuilds.
        val revision = identity(stamp?.let { "$it:${identity(null)}" })
        val engine = stamp?.let { identity(BuildConfig.QUERY_ENGINE_STAMP) }
        coldStart = queryCache.prepare(DEBUG, revision, engine)
        recordPrefetchPlans = coldStart || cache.getAllKeys().any { it.startsWith(FingerprintPrefetchPlan.PREFIX) }
        startupMetrics.retained = queryCache.retained
        startupMetrics.invalidated = queryCache.invalidated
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
                    XposedBridge.log("GhostSew ${lpparam.packageName} $installedVersionName [${hook.name}] ${mismatch.message}")
                } else XposedBridge.log(error)
            }) {
                it.run(this)
            }
        }
        XposedBridge.log("GhostSew slow patches: " + planRecorder.timings
            .sortedByDescending { it.second }
            .take(5).joinToString { "${it.first}=${it.second}ms" })
    }

    private fun finalizePatching() {
        val failedNames = planRecorder.failedPatches.map { it.name }
        if (failedNames.isEmpty()) return
        XposedBridge.log("${lpparam.applicationInfo.packageName} version: ${getAppVersion()}")
        Utils.showToastLong(formatPatchFailureToast(failedNames, failureReasons))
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
        recordSkippedCapability(feature, error, expected = true)
        false
    }

    /**
     * Same as [installCapability], but no failure of [install] can fail the patch. For
     * capabilities that must never take down the features they support.
     * Unexpected exceptions are tagged separately so diagnostics never label a defect
     * as "unavailable on this host version".
     */
    fun installOptionalCapability(feature: String, install: () -> Unit): Boolean = try {
        install()
        true
    } catch (error: Throwable) {
        val expected = CapabilityFailure.isUnavailable(error)
        recordSkippedCapability(feature, error, expected = expected)
        false
    }

    private fun recordSkippedCapability(feature: String, error: Throwable, expected: Boolean = true) {
        val patchName = planRecorder.currentPatchName().ifBlank { "<internal>" }
        val reason = sanitizeDiagnosticMessage(CapabilityFailure.reason(error), maxLength = 160)
        skippedCapabilities[patchName to feature] = SkippedCapabilitySummary(
            patchName = patchName,
            feature = feature,
            reason = reason,
            kind = if (expected) SKIPPED_KIND_UNAVAILABLE else SKIPPED_KIND_OPTIONAL_ERROR,
        )
        val label = if (expected) "unavailable" else "optional error"
        XposedBridge.log(
            "GhostSew ${lpparam.packageName} $installedVersionName [$patchName] $feature $label: $reason"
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
                XposedBridge.log("GhostSew ${lpparam.packageName} $installedVersionName [optional] ${error.message}")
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
        get() = getDexFields(cacheKey, this.get()).map { it.toField() }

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
                funcFunc().also { Logger.printDebug { "$key Matches: ${serializer(it)}" } }
            } catch (e: Exception) {
                Logger.printDebug { "Fingerprint $key Not Found: ${e.message}" }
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
                    Logger.printDebug { "$key Matches: ${it.joinToString { serializer(it) }}" }
                }
            } catch (e: Exception) {
                Logger.printDebug { "Fingerprint $key Not Found: ${e.message}" }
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
    ): DexMethod = fastCached(key, 'm', 's') { warmTargets?.method(it) ?: DexMethod(it) }
        ?: dexkit().getMethodDirectOrNull(key, wrapFind(key, findFunc) { it.descriptor })
        ?: throw HookTargetNotFound("fingerprint $key")

    private inline fun getDexField(
        key: String, crossinline findFunc: DexKitBridge.() -> FieldData
    ): DexField = fastCached(key, 'f', 's') { warmTargets?.field(it) ?: DexField(it) }
        ?: dexkit().getFieldDirectOrNull(key, wrapFind(key, findFunc) { it.descriptor })
        ?: throw HookTargetNotFound("fingerprint $key")

    private inline fun getDexMethods(
        key: String, crossinline findFunc: DexKitBridge.() -> List<MethodData>
    ): List<DexMethod> = fastCachedList(key, 'm', 'l') { raw -> raw.map { warmTargets?.method(it) ?: DexMethod(it) } }
        ?: dexkit().getMethodsDirectOrEmpty(
            key, wrapFindList(key, findFunc) { it.descriptor })

    private inline fun getDexFields(
        key: String, crossinline findFunc: DexKitBridge.() -> List<FieldData>
    ): List<DexField> = fastCachedList(key, 'f', 'l') { raw -> raw.map { warmTargets?.field(it) ?: DexField(it) } }
        ?: dexkit().getFieldsDirect(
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
        recordFingerprintDemand(key, type, result)
        val value = cache.getString(cacheKeyOf(type, result, key), null)?.let { runCatching { build(it) }.getOrNull() }
        recordCacheResult(key, value != null)
        return value
    }

    private inline fun <T> fastCachedList(
        key: String, type: Char, result: Char, build: (List<String>) -> List<T>
    ): List<T>? {
        recordFingerprintDemand(key, type, result)
        val value = cache.getStringList(cacheKeyOf(type, result, key), null)?.let { runCatching { build(it) }.getOrNull() }
        recordCacheResult(key, value != null)
        return value
    }

    private fun recordFingerprintDemand(key: String, type: Char, result: Char) {
        if (!recordPrefetchPlans || Thread.currentThread() !== patchThread) return
        when {
            key.startsWith("fingerprint:") ->
                planRecorder.recordDemand(key.removePrefix("fingerprint:"))
            key.startsWith(FingerprintPrefetchPlan.FINDER_PREFIX) ->
                planRecorder.recordDemand(FingerprintPrefetchPlan.formatDirectFinder(type, result, key))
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

internal fun formatPatchFailureToast(failedNames: List<String>, reasons: Map<String, String>): String {
    val base = "Error while apply following patches:\n${failedNames.joinToString { it }}"
    val firstName = failedNames.firstOrNull() ?: return base
    val reason = reasons[firstName]
        .orEmpty()
        .replace(Regex("\\s+"), " ")
        .trim()
        .take(100)
    return if (reason.isEmpty()) base else "$base\n$firstName: $reason"
}

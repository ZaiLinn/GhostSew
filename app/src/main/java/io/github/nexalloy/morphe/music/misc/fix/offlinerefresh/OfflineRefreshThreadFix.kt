package io.github.nexalloy.morphe.music.misc.fix.offlinerefresh

import app.morphe.extension.shared.Logger
import io.github.nexalloy.hookMethod
import io.github.nexalloy.patch
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Proxy
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** Only the verified native offline refresh job is moved off Music's non-blocking BG executor. */
val offlineRefreshThreadFix = patch(name = "<OfflineRefreshThreadFix>") {
    @Suppress("DEPRECATION")
    val version = installedVersionName
    if (version != "9.46.51") {
        Logger.printInfo { "Music offline refresh thread fix: unverified version $version; left unchanged" }
        return@patch
    }

    val workerStart = BackgroundWorkerStartFingerprint.method
    val taskClass = ::offlineRefreshTaskClass.clazz
    val parametersField = ::offlineWorkerParameters.field.apply { isAccessible = true }
    val tagsField = ::offlineWorkerTags.field.apply { isAccessible = true }
    val controllerProviderField = ::offlineWorkerControllerProvider.field.apply { isAccessible = true }
    val registryProviderField = ::offlineRegistryProvider.field.apply { isAccessible = true }
    val executorProviderField = ::offlineWorkerExecutorProvider.field.apply { isAccessible = true }
    val providerGet = ::offlineProviderGet.method.apply { isAccessible = true }
    val lookupTask = ::offlineRegistryLookup.method.apply { isAccessible = true }
    val decorate = ::offlineNativeListeningDecorator.method.apply { isAccessible = true }
    val markBlockable = ::offlineMarkThreadBlockable.method.apply { isAccessible = true }

    // The native decorator creates native ListenableFutures and propagates cancellation.
    // The pool is process-scoped and is not created until this particular job occurs.
    val listeningExecutor by lazy {
        val pool = createOfflineRefreshExecutor(
            markBlockable = { markBlockable.invoke(null) },
            onPolicyFailure = { error -> Logger.printException({ "Music offline refresh thread policy failed" }, error) },
        )
        try {
            checkNotNull(decorate.invoke(null, pool))
        } catch (error: Throwable) {
            pool.shutdownNow()
            throw error
        }
    }
    val savedProviderKey = "nexalloy_offline_refresh_executor_provider"
    workerStart.hookMethod {
        before { param ->
            runCatching {
                val worker = param.thisObject
                val parameters = parametersField.get(worker) ?: return@runCatching
                val tags = tagsField.get(parameters) as? Set<*> ?: return@runCatching
                val controller = providerGet.invoke(controllerProviderField.get(worker)) ?: return@runCatching
                val registry = providerGet.invoke(registryProviderField.get(controller)) ?: return@runCatching
                if (!isOnlyOfflineRefreshTask(
                        tags.filterIsInstance<String>(), worker.javaClass.name,
                        resolveTask = { lookupTask.invoke(registry, it) },
                        isOfflineTask = taskClass::isInstance,
                    )) return@runCatching

                val original = executorProviderField.get(worker) ?: return@runCatching
                val replacement = offlineExecutorProvider(
                    original, executorProviderField.type, providerGet.name,
                ) { listeningExecutor }
                param.setObjectExtra(savedProviderKey, original)
                executorProviderField.set(worker, replacement)
                Logger.printInfo { "Music offline refresh: using dedicated blocking worker" }
            }.onFailure { error ->
                Logger.printException({ "Music offline refresh routing failed; retaining native worker" }, error)
            }
        }
        after { param ->
            val original = param.getObjectExtra(savedProviderKey) ?: return@after
            runCatching { executorProviderField.set(param.thisObject, original) }
                .onFailure { error -> Logger.printException({ "Music offline refresh provider restore failed" }, error) }
            param.setObjectExtra(savedProviderKey, null)
        }
    }
}

/** More than one recognized task is intentionally left on the host's original route. */
internal fun isOnlyOfflineRefreshTask(
    tags: Iterable<String>,
    workerTag: String,
    resolveTask: (String) -> Any?,
    isOfflineTask: (Any) -> Boolean,
): Boolean {
    val tasks = tags.filter { it != workerTag }.mapNotNull(resolveTask)
    return tasks.size == 1 && isOfflineTask(tasks.single())
}

internal fun createOfflineRefreshExecutor(
    markBlockable: () -> Unit,
    onPolicyFailure: (Throwable) -> Unit = {},
): ThreadPoolExecutor {
    val ids = AtomicInteger()
    return ThreadPoolExecutor(
        2, 2, 30, TimeUnit.SECONDS, LinkedBlockingQueue(),
        { runnable ->
            Thread({
                // This policy is confined to newly created blocking-capable threads;
                // neither BG threads nor the host's generic guard are modified.
                // Never strand the native Future if an instrumentation-only policy
                // marker fails. The job still runs on our dedicated blocking pool.
                runCatching(markBlockable).exceptionOrNull()?.let(onPolicyFailure)
                runnable.run()
            }, "GhostSew-OfflineRefresh-${ids.incrementAndGet()}").apply { isDaemon = true }
        },
    ).apply { allowCoreThreadTimeOut(true) }
}

internal fun offlineExecutorProvider(
    original: Any,
    providerType: Class<*>,
    getter: String,
    executor: () -> Any,
): Any = Proxy.newProxyInstance(providerType.classLoader, arrayOf(providerType)) { proxy, method, args ->
    when {
        method.declaringClass == Any::class.java && method.name == "equals" -> proxy === args?.get(0)
        method.declaringClass == Any::class.java && method.name == "hashCode" -> System.identityHashCode(proxy)
        method.declaringClass == Any::class.java && method.name == "toString" -> "GhostSew offline-refresh executor provider"
        method.name == getter && method.parameterCount == 0 -> executor()
        else -> try {
            method.invoke(original, *(args ?: emptyArray()))
        } catch (error: InvocationTargetException) {
            throw error.cause ?: error
        }
    }
}

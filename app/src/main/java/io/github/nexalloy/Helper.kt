package io.github.nexalloy

import android.content.Context
import android.content.res.loader.ResourcesLoader
import android.content.res.loader.ResourcesProvider
import android.os.Build
import android.os.ParcelFileDescriptor
import androidx.annotation.RequiresApi
import app.morphe.extension.shared.Utils
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers
import io.github.libxposed.api.XposedInterface.PRIORITY_DEFAULT
import java.io.File
import java.lang.Enum.valueOf as javaEnumValueOf
import java.lang.ref.WeakReference
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Member
import java.lang.reflect.Modifier
import java.util.ArrayDeque
import java.util.WeakHashMap
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList

typealias IScopedHookCallback = ScopedHookParam.(MethodHookParam) -> Unit
typealias IHookCallback = (MethodHookParam) -> Unit

fun <T> Array<T>.atLast(index: Int) = this[this.size - index]

private val proxyRef = WeakHashMap<Any, Any>()

/*
 * Bind a proxy to the implement's lifecycle via WeakHashMap.
 *
 *
 * Do not hold a strong reference to `impl` inside the proxy!
 * It will create a strong-reference loop and cause memory leaks.
 *
 * See Implementation note https://docs.oracle.com/en/java/javase/11/docs/api/java.base/java/util/WeakHashMap.html
 * */
internal fun <TImpl> TImpl.bindProxy(proxy: Any) {
    synchronized(proxyRef) {
        proxyRef[this] = proxy
    }
}

/*
 * Creates a GC-safe proxy bound to the implement's lifecycle via WeakHashMap.
 *
 * WARN: Capturing the host instance directly in the closure will create a strong-reference loop and cause memory leaks.
 * */
internal inline fun <reified TProxy : Any, TImpl> TImpl.createProxy(crossinline createProxy: (impl: WeakReference<TImpl>) -> TProxy): TProxy {
    val hostRef = WeakReference(this)
    val proxy = createProxy(hostRef)
    this.bindProxy(proxy)
    return proxy
}

class HookDsl<TCallback>(emptyCallback: TCallback) {
    var priority: Int = PRIORITY_DEFAULT
    var before: TCallback = emptyCallback
    var after: TCallback = emptyCallback

    fun before(f: TCallback) {
        this.before = f
    }

    fun after(f: TCallback) {
        this.after = f
    }
}

fun Member.hookMethod(cb: XC_MethodHook) {
    XposedBridge.hookMethod(requireHookable(), cb)
}

inline fun Member.hookMethod(
    crossinline block: HookDsl<IHookCallback>.() -> Unit
) {
    val builder = HookDsl<IHookCallback> {}.apply(block)
    hookMethodInternal(builder.before, builder.after, builder.priority)
}

inline fun Member.hookMethodInternal(
    crossinline before: IHookCallback, crossinline after: IHookCallback, priority: Int
) {
    XposedBridge.hookMethod(requireHookable(), object : XC_MethodHook(priority) {
        override fun beforeHookedMethod(param: MethodHookParam) {
            try {
                before(param)
            } catch (t: Throwable) {
                io.github.nexalloy.common.RuntimeCrashReporter.reportHookError(t)
                throw t
            }
        }

        override fun afterHookedMethod(param: MethodHookParam) {
            try {
                after(param)
            } catch (t: Throwable) {
                io.github.nexalloy.common.RuntimeCrashReporter.reportHookError(t)
                throw t
            }
        }
    })
}

data class ScopedHookParam(
    val outerParam: MethodHookParam,
    val innerDepth: Int
)

@PublishedApi
internal val emptyScopedCallback: IScopedHookCallback = {}

fun scopedHook(vararg pairs: Pair<Member, HookDsl<IScopedHookCallback>.() -> Unit>): XC_MethodHook {
    pairs.forEach { it.first.requireHookable() }
    val hook = ScopedHook()
    pairs.forEach { (member, block) ->
        val builder = HookDsl(emptyScopedCallback).apply(block)
        hook.hookInnerMethod(member, builder.before, builder.after)
    }
    return hook
}

inline fun scopedHook(
    hookMethod: Member, crossinline f: HookDsl<IScopedHookCallback>.() -> Unit
): XC_MethodHook {
    val hook = ScopedHook()
    val builder = HookDsl(emptyScopedCallback).apply(f)
    hook.hookInnerMethod(hookMethod, builder.before, builder.after)
    return hook
}

class ScopedScopeState<TParam : Any> {
    private data class SavedScopeFrame<TParam>(val outer: TParam?, val depth: Int?)

    private val reentrantFrames = ThreadLocal<ArrayDeque<SavedScopeFrame<TParam>>>()
    val outerParam: ThreadLocal<TParam> = ThreadLocal<TParam>()
    val innerDepth: ThreadLocal<Int> = ThreadLocal.withInitial { 0 }

    fun enter(param: TParam) {
        val prevOuter = outerParam.get()
        if (prevOuter != null) {
            val stack = reentrantFrames.get() ?: ArrayDeque<SavedScopeFrame<TParam>>().also { reentrantFrames.set(it) }
            stack.push(SavedScopeFrame(prevOuter, innerDepth.get()))
        }
        outerParam.set(param)
        innerDepth.set(0)
        ScopedHook.activeScopeCount.set((ScopedHook.activeScopeCount.get() ?: 0) + 1)
    }

    fun exit() {
        val nextCount = ((ScopedHook.activeScopeCount.get() ?: 0) - 1).coerceAtLeast(0)
        // Keep the zero sentinel between calls, never an outer param or host object.
        ScopedHook.activeScopeCount.set(nextCount)
        val stack = reentrantFrames.get()
        if (stack != null && stack.isNotEmpty()) {
            val restored = stack.pop()
            outerParam.set(restored.outer)
            if (restored.depth != null) innerDepth.set(restored.depth) else innerDepth.remove()
            if (stack.isEmpty()) reentrantFrames.remove()
        } else {
            outerParam.remove()
            innerDepth.remove()
        }
    }
}

class ScopedInnerEntry<TParam : Any>(
    val state: ScopedScopeState<TParam>,
    val before: ((outer: TParam, depth: Int, inner: TParam) -> Unit)?,
    val after: ((outer: TParam, depth: Int, inner: TParam) -> Unit)?,
)

class ScopedInnerDispatcher<TParam : Any> {
    private val entries = CopyOnWriteArrayList<ScopedInnerEntry<TParam>>()

    fun register(entry: ScopedInnerEntry<TParam>) {
        entries.add(entry)
    }

    fun dispatchBefore(param: TParam) {
        if (ScopedHook.activeScopeCount.get() == 0) return
        for (i in 0 until entries.size) {
            val entry = entries[i]
            val outer = entry.state.outerParam.get() ?: continue
            val depth = entry.state.innerDepth.get() ?: 0
            entry.state.innerDepth.set(depth + 1)
            try {
                entry.before?.invoke(outer, depth, param)
            } catch (t: Throwable) {
                // Keep the depth increment so dispatchAfter pairs with this call, and
                // isolate the failure like Xposed does per hook: other entries still run.
                io.github.nexalloy.common.RuntimeCrashReporter.reportHookError(t)
                XposedBridge.log(t)
            }
        }
    }

    fun dispatchAfter(param: TParam) {
        if (ScopedHook.activeScopeCount.get() == 0) return
        for (i in entries.size - 1 downTo 0) {
            val entry = entries[i]
            val outer = entry.state.outerParam.get() ?: continue
            val depth = ((entry.state.innerDepth.get() ?: 0) - 1).coerceAtLeast(0)
            entry.state.innerDepth.set(depth)
            try {
                entry.after?.invoke(outer, depth, param)
            } catch (t: Throwable) {
                io.github.nexalloy.common.RuntimeCrashReporter.reportHookError(t)
                XposedBridge.log(t)
            }
        }
    }
}

// Resolve missing callbacks once at registration. Both phases still track depth.
internal fun scopedEntry(
    state: ScopedScopeState<MethodHookParam>,
    before: IScopedHookCallback,
    after: IScopedHookCallback,
) = ScopedInnerEntry(
    state,
    before = if (before === emptyScopedCallback) null else { outer, depth, param ->
        before(ScopedHookParam(outer, depth), param)
    },
    after = if (after === emptyScopedCallback) null else { outer, depth, param ->
        after(ScopedHookParam(outer, depth), param)
    },
)

open class ScopedHook : XC_MethodHook() {
    @PublishedApi
    internal val scopeState = ScopedScopeState<MethodHookParam>()
    val outerParam: ThreadLocal<MethodHookParam> get() = scopeState.outerParam
    val innerDepth: ThreadLocal<Int> get() = scopeState.innerDepth

    fun hookInnerMethod(
        hookMethod: Member,
        before: IScopedHookCallback = emptyScopedCallback,
        after: IScopedHookCallback = emptyScopedCallback,
    ) {
        registerInnerEntry(hookMethod, scopedEntry(scopeState, before, after))
    }

    @PublishedApi
    internal fun registerInnerEntry(hookMethod: Member, entry: ScopedInnerEntry<MethodHookParam>) {
        dispatcherFor(hookMethod).register(entry)
    }

    override fun beforeHookedMethod(param: MethodHookParam) {
        scopeState.enter(param)
    }

    override fun afterHookedMethod(param: MethodHookParam) {
        scopeState.exit()
    }

    companion object {
        internal val activeScopeCount: ThreadLocal<Int> = ThreadLocal.withInitial { 0 }
        private val dispatchers = ConcurrentHashMap<Member, ScopedInnerDispatcher<MethodHookParam>>()

        internal var hookInstaller: (Member, ScopedInnerDispatcher<MethodHookParam>) -> Unit = { member, dispatcher ->
            member.hookMethod {
                before { dispatcher.dispatchBefore(it) }
                after { dispatcher.dispatchAfter(it) }
            }
        }

        internal fun dispatcherFor(member: Member): ScopedInnerDispatcher<MethodHookParam> =
            dispatchers.computeIfAbsent(member) { target ->
                ScopedInnerDispatcher<MethodHookParam>().also { hookInstaller(target, it) }
            }
    }
}

lateinit var modulePath: String

private val resourceLoader by lazy @RequiresApi(Build.VERSION_CODES.R) {
    val fileDescriptor = ParcelFileDescriptor.open(
        File(modulePath), ParcelFileDescriptor.MODE_READ_ONLY
    )
    val provider = ResourcesProvider.loadFromApk(fileDescriptor)
    val loader = ResourcesLoader()
    loader.addProvider(provider)
    return@lazy loader
}

fun Context.addModuleAssets() {
    val moduleFile = File(modulePath)
    if (!moduleFile.exists()) {
        Utils.showToastLong("GhostSew has been updated")
        Utils.restartApp(this)
    }

    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        resources.addLoaders(resourceLoader)
        return
    }

    resources.assets.callMethod("addAssetPath", moduleFile.path)
}

fun injectHostClassLoaderToSelf(self: ClassLoader, host: ClassLoader) {
    val parent = self.parent
    if (parent is HostLibraryClassLoader && parent.host === host) return
    val findClassMethod =
        XposedHelpers.findMethodExact(ClassLoader::class.java, "findClass", String::class.java)
    self.setObjectField("parent", HostLibraryClassLoader(parent, host) { name ->
        // Preserve module-first lookup even on parent-first module loaders.
        try {
            findClassMethod(self, name) as Class<*>
        } catch (error: InvocationTargetException) {
            throw error.targetException
        }
    })
}

@Suppress("UNCHECKED_CAST")
fun Class<*>.enumValueOf(name: String): Enum<*>? {
    return try {
        javaEnumValueOf(this as Class<out Enum<*>>, name)
    } catch (_: IllegalArgumentException) {
        null
    }
}

/**
 * Returns the singleton instance of a Kotlin `object`, found by type rather than by field name.
 *
 * R8 renames the `INSTANCE` field on host classes, so `getField("INSTANCE")` throws
 * `NoSuchFieldException` on a minified app even though the object is still there. The field's
 * type keeps pointing at its own class, and a type reference survives renaming.
 *
 * Use this for host classes only: the class must come from the host class loader, and the
 * returned instance is only valid for as long as that loader lives.
 */
fun Class<*>.singletonOf(): Any {
    val candidates = declaredFields.filter { Modifier.isStatic(it.modifiers) && it.type == this }
    val field = candidates.singleOrNull() ?: throw NoSuchFieldException(
        if (candidates.isEmpty()) {
            "No static field of type $name on $name"
        } else {
            "Ambiguous singleton on $name: ${candidates.joinToString { it.name }}"
        },
    )
    return field.apply { isAccessible = true }.get(null)
        ?: throw IllegalStateException("Singleton ${field.name} on $name is null")
}

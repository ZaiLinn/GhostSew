package io.github.nexalloy

import android.content.SharedPreferences
import app.morphe.extension.shared.Logger
import app.morphe.extension.shared.settings.Setting
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import java.lang.reflect.Member

/** Owns the listener strongly: Android only keeps weak references to preference listeners. */
internal class HookSettingsWatcher(
    preferences: SharedPreferences,
    keys: Set<String>,
    update: () -> Unit,
) {
    private val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == null || key in keys) update()
    }

    init {
        preferences.registerOnSharedPreferenceChangeListener(listener)
        update()
    }
}

private val liveHookWatchers = mutableListOf<HookSettingsWatcher>()

/** Resolve members before calling this; callbacks may run after the DexKit bridge closes. */
internal fun watchHookSettings(label: String, vararg settings: Setting<*>, update: () -> Unit) {
    val watcher = HookSettingsWatcher(Setting.preferences.preferences, settings.map { it.key }.toSet()) {
        runCatching(update).onFailure { error ->
            Logger.printException({ "$label hooks could not be updated" }, error)
        }
    }
    synchronized(liveHookWatchers) { liveHookWatchers.add(watcher) }
}

internal fun MutableList<() -> Unit>.addHook(member: Member, block: HookDsl<IHookCallback>.() -> Unit) {
    val callback = HookDsl<IHookCallback> {}.apply(block)
    val handle = XposedBridge.hookMethod(member.requireHookable(), object : XC_MethodHook(callback.priority) {
        override fun beforeHookedMethod(param: MethodHookParam) = callback.before(param)
        override fun afterHookedMethod(param: MethodHookParam) = callback.after(param)
    })
    add { handle.unhook() }
}

/** Own both native hooks, including the inner hook, so disabling leaves no dormant dispatcher. */
internal fun MutableList<() -> Unit>.addScopedHook(
    outer: Member,
    inner: Member,
    block: HookDsl<IScopedHookCallback>.() -> Unit,
) {
    outer.requireHookable()
    inner.requireHookable()
    val state = ScopedScopeState<MethodHookParam>()
    val callback = HookDsl(emptyScopedCallback).apply(block)
    val dispatcher = ScopedInnerDispatcher<MethodHookParam>()
    dispatcher.register(scopedEntry(state, callback.before, callback.after))
    addHook(inner) {
        before { dispatcher.dispatchBefore(it) }
        after { dispatcher.dispatchAfter(it) }
    }
    addHook(outer) {
        before { state.enter(it) }
        after { state.exit() }
    }
}

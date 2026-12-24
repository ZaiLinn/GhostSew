/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 *
 * Runtime port of the Morphe patcher patches of the same names
 * (morphe-patches/patches/src/main/kotlin/app/morphe/patches/youtube/layout/player/fullscreen/
 *  OpenVideosFullscreenPatch.kt and OpenVideosFullscreenHookPatch.kt).
 *
 * Deviations from the patcher patch:
 * - The upstream hook patch adds the extension `FullscreenInterface` to the host fullscreen
 *   controller class and passes the controller instance from the watch layout constructor. A
 *   runtime hook cannot add interfaces to host classes, so a JDK dynamic proxy stand-in is
 *   bound instead. The proxy resolves the controller instance from the watch layout field of
 *   the controller type and invokes the resolved enter/exit methods reflectively.
 * - The portrait A/B condition override already lives in the Shorts regular player port
 *   (`OpenShortsInRegularPlayerPatch`), which routes through `doNotOpenVideoFullscreenPortrait`.
 */

package io.github.nexalloy.morphe.youtube.layout.player.fullscreen

import app.morphe.extension.youtube.patches.OpenVideosFullscreenHookPatch
import io.github.nexalloy.morphe.shared.misc.settings.preference.ListPreference
import io.github.nexalloy.morphe.youtube.misc.playertype.PlayerTypeHook
import io.github.nexalloy.morphe.youtube.misc.settings.PreferenceScreen
import io.github.nexalloy.morphe.youtube.video.information.VideoInformationPatch
import io.github.nexalloy.morphe.youtube.video.information.onCreateHook
import io.github.nexalloy.morphe.youtube.video.information.playerStatusHook
import io.github.nexalloy.patch
import java.lang.ref.WeakReference
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import java.lang.reflect.Proxy
import java.util.concurrent.atomic.AtomicReference

/**
 * Internal plumbing shared by [openVideosFullscreenPatch] and [exitFullscreenPatch]. Not a
 * user-toggleable patch: it only binds the resolved controller enter/exit methods to the
 * extension interface proxy.
 */
internal val openVideosFullscreenHookPatch = patch(
    description = "Bind the fullscreen controller enter/exit methods to the extension.",
) {
    val exitMethod: Method = ::exitFullscreenMethod.method
    val enterMethod: Method = ::enterFullscreenMethod.method
    val controllerClass = classLoader.loadClass(
        ::exitFullscreenMethod.dexMethod.declaredClassName,
    )

    // Watch layout instances hold the fullscreen controller in a field of the controller type.
    // Keep only a weak reference to the latest active controller so the proxy never pins the layout
    // and never iterates an unsynchronized WeakHashMap.
    val latestController = AtomicReference<WeakReference<Any>?>(null)

    fun findControllerField(owner: Class<*>): Field? {
        var current: Class<*>? = owner
        while (current != null && current != Any::class.java) {
            current.declaredFields.firstOrNull {
                !Modifier.isStatic(it.modifiers) && it.type == controllerClass
            }?.let { return it }
            current = current.superclass
        }
        return null
    }

    NextGenWatchLayoutConstructorFingerprint.hookMethod {
        after { param ->
            val layout = param.thisObject ?: return@after
            val field = findControllerField(layout.javaClass) ?: return@after
            field.isAccessible = true
            val controller = runCatching { field.get(layout) }.getOrNull() ?: return@after
            latestController.set(WeakReference(controller))
        }
    }

    val proxy = createFullscreenInterfaceProxy(
        controllerProvider = { latestController.get()?.get() },
        enterMethod = enterMethod,
        exitMethod = exitMethod,
    )

    OpenVideosFullscreenHookPatch.setFullscreenInterface(proxy)
}

internal fun createFullscreenInterfaceProxy(
    controllerProvider: () -> Any?,
    enterMethod: Method,
    exitMethod: Method,
): OpenVideosFullscreenHookPatch.FullscreenInterface = Proxy.newProxyInstance(
    OpenVideosFullscreenHookPatch.FullscreenInterface::class.java.classLoader,
    arrayOf(OpenVideosFullscreenHookPatch.FullscreenInterface::class.java),
) { proxy, method, args ->
    if (method.declaringClass == Any::class.java) {
        when (method.name) {
            "equals" -> proxy === args?.firstOrNull()
            "hashCode" -> System.identityHashCode(proxy)
            "toString" -> "FullscreenInterfaceProxy@${Integer.toHexString(System.identityHashCode(proxy))}"
            else -> null
        }
    } else {
        val controller = controllerProvider()
        if (controller != null) {
            runCatching {
                when (method.name) {
                    "patch_exitFullscreen" -> exitMethod.invoke(controller)
                    "patch_enterFullscreen" -> enterMethod.invoke(controller)
                }
            }
        }
        null
    }
} as OpenVideosFullscreenHookPatch.FullscreenInterface

val openVideosFullscreenPatch = patch(
    name = "Open videos fullscreen",
    description = "Adds options to automatically open videos in fullscreen portrait or landscape mode.",
) {
    dependsOn(openVideosFullscreenHookPatch, VideoInformationPatch, PlayerTypeHook)

    PreferenceScreen.PLAYER.addPreferences(
        ListPreference("morphe_open_videos_fullscreen"),
    )

    onCreateHook(OpenVideosFullscreenHookPatch::initialize)
    playerStatusHook { OpenVideosFullscreenHookPatch.playerStatusChanged(it) }
}

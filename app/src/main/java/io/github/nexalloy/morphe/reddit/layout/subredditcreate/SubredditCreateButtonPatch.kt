/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5457
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package io.github.nexalloy.morphe.reddit.layout.subredditcreate

import app.morphe.extension.reddit.patches.SubredditCreateButtonPatch
import app.morphe.extension.shared.Logger
import io.github.nexalloy.HookDsl
import io.github.nexalloy.IScopedHookCallback
import io.github.nexalloy.hookMethod
import io.github.nexalloy.morphe.reddit.misc.settings.SettingsHook
import io.github.nexalloy.morphe.setExtensionIsPatchIncluded
import io.github.nexalloy.patch
import io.github.nexalloy.scopedHook
import java.lang.reflect.Member
import java.lang.reflect.Proxy

/** Packed 20x20 dp icon size used by Reddit top bar icons. */
private const val TOP_BAR_ICON_PACKED_SIZE = 0x1400000014L

/** Changed flags passed by Reddit for the Search button in the community top bar. */
private const val ICON_BUTTON_CHANGED_FLAGS = 0x180000

val RedditSubredditCreateButton = patch(
    name = "Create button in communities",
    description = "Shows a Create post button next to Search in communities when the Create navigation button is hidden.",
) {
    dependsOn(SettingsHook)

    val toolbarMethod = SubredditToolbarFingerprint.method
    val testTagMethod = ::subredditToolbarTestTagMethod.method
    val iconButtonMethod = ::subredditToolbarIconButtonMethod.method.apply { isAccessible = true }
    val displayNameField = ::subredditHeaderDisplayNameField.field.apply { isAccessible = true }

    val iconClass = iconButtonMethod.parameterTypes[0]
    val iconConstructor = iconClass.constructors.single { ctor ->
        ctor.parameterTypes.size == 3 &&
            ctor.parameterTypes[0] == java.lang.Long.TYPE &&
            ctor.parameterTypes[1] == java.lang.Integer.TYPE &&
            ctor.parameterTypes[2] == java.lang.Boolean.TYPE
    }.apply { isAccessible = true }

    val hostFunction0 = classLoader.loadClass("kotlin.jvm.functions.Function0")

    val capturedModifier = ThreadLocal<Any?>()
    val drawingCreateButton = ThreadLocal<Boolean>()

    val onTestTag: HookDsl<IScopedHookCallback>.() -> Unit = {
        before {
            if (innerDepth == 0 && it.args[1] == "subreddit_toolbar_search_button") {
                capturedModifier.set(it.args[0])
            }
        }
    }

    val onIconButton: HookDsl<IScopedHookCallback>.() -> Unit = {
        after {
            if (innerDepth != 0 || it.hasThrowable() || drawingCreateButton.get() == true) return@after
            val modifier = capturedModifier.get() ?: return@after
            capturedModifier.remove()

            if (!SubredditCreateButtonPatch.isEnabled()) return@after

            try {
                val rawState = outerParam.args.getOrNull(0)
                val headerState = SubredditCreateButtonPatch.HeaderState {
                    if (rawState != null && displayNameField.declaringClass.isInstance(rawState)) {
                        displayNameField.get(rawState) as? String
                    } else {
                        null
                    }
                }
                val icon = iconConstructor.newInstance(
                    TOP_BAR_ICON_PACKED_SIZE,
                    SubredditCreateButtonPatch.getIcon(),
                    false,
                )
                val label = SubredditCreateButtonPatch.getLabel()
                val description = SubredditCreateButtonPatch.getDescription(headerState)
                val moduleClick = SubredditCreateButtonPatch.getClick(headerState)
                val hostClick = Proxy.newProxyInstance(
                    hostFunction0.classLoader,
                    arrayOf(hostFunction0),
                ) { proxy, method, args ->
                    when (method.name) {
                        "invoke" -> moduleClick.invoke()
                        "toString" -> "GhostSewSubredditCreateButtonClick"
                        "hashCode" -> System.identityHashCode(proxy)
                        "equals" -> proxy === args?.getOrNull(0)
                        else -> throw UnsupportedOperationException(method.toString())
                    }
                }

                drawingCreateButton.set(true)
                try {
                    iconButtonMethod.invoke(
                        null,
                        icon,
                        label,
                        description,
                        description,
                        it.args[4],
                        hostClick,
                        modifier,
                        null,
                        it.args[8],
                        ICON_BUTTON_CHANGED_FLAGS,
                    )
                } finally {
                    drawingCreateButton.set(false)
                }
            } catch (ex: Exception) {
                Logger.printException({ "SubredditCreateButton draw failure" }, ex)
            }
        }
    }

    toolbarMethod.hookMethod(
        scopedHook(
            (testTagMethod as Member) to onTestTag,
            (iconButtonMethod as Member) to onIconButton,
        )
    )
    toolbarMethod.hookMethod {
        after { capturedModifier.remove() }
    }

    setExtensionIsPatchIncluded(SubredditCreateButtonPatch::class.java)
}

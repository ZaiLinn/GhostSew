/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5902
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package io.github.nexalloy.morphe.reddit.layout.snapscroll

import app.morphe.extension.reddit.patches.SnapFeedScrollPatch
import app.morphe.extension.reddit.patches.SnapFeedScrollPatch.DefaultFlingBehavior
import app.morphe.extension.reddit.patches.SnapFeedScrollPatch.FlingAnimation
import io.github.nexalloy.hookMethod
import io.github.nexalloy.morphe.reddit.layout.volumekeys.LazyListRequestScrollToItemFingerprint
import io.github.nexalloy.morphe.reddit.layout.volumekeys.RedditVolumeKeyNavigation
import io.github.nexalloy.morphe.reddit.layout.volumekeys.sharedLazyListAccess
import io.github.nexalloy.morphe.reddit.misc.settings.SettingsHook
import io.github.nexalloy.morphe.setExtensionIsPatchIncluded
import io.github.nexalloy.patch
import io.github.nexalloy.scopedHook
import java.lang.reflect.Proxy

/**
 * Port of Morphe's `Snap feed scrolling` patch (#5902, #6106, post comments fix).
 */
val RedditSnapFeedScroll = patch(
    name = "Snap feed scrolling",
    description = "Makes each flick on a feed glide to the top of the next or previous post.",
) {
    dependsOn(SettingsHook, RedditVolumeKeyNavigation)

    val flingThis0Field = ::flingAnimationThis0Field.field.apply { isAccessible = true }
    val scrollableStateField = ::scrollingLogicScrollableStateField.field.apply { isAccessible = true }
    val decayField = ::defaultFlingDecayField.field.apply { isAccessible = true }
    val defaultFlingClass = decayField.declaringClass

    val interfacePerformFling = ::flingBehaviorPerformFlingMethod.method
    val defaultPerformFling = defaultFlingClass.getDeclaredMethod(
        interfacePerformFling.name,
        *interfacePerformFling.parameterTypes,
    ).apply { isAccessible = true }

    val snapFlingCtor = SnapFlingBehaviorConstructorFingerprint.constructor.apply { isAccessible = true }
    val snapFlingClass = snapFlingCtor.declaringClass
    val snapPerformFling = snapFlingClass.getDeclaredMethod(
        interfacePerformFling.name,
        *interfacePerformFling.parameterTypes,
    ).apply { isAccessible = true }

    val approachMethod = ::snapProviderApproachMethod.method
    val snapMethod = ::snapProviderSnapMethod.method
    val providerInterfaceClass = approachMethod.declaringClass
    val springFactory = SpringFactoryFingerprint.method.apply { isAccessible = true }

    val snapProviderProxy = Proxy.newProxyInstance(
        classLoader,
        arrayOf(providerInterfaceClass),
    ) { proxy, method, args ->
        when {
            method.declaringClass == Any::class.java -> when (method.name) {
                "toString" -> "GhostSewSnapLayoutProvider"
                "hashCode" -> System.identityHashCode(proxy)
                "equals" -> proxy === args?.getOrNull(0)
                else -> throw UnsupportedOperationException(method.toString())
            }
            method == approachMethod || (method.name == approachMethod.name && method.parameterCount == 2) ->
                SnapFeedScrollPatch.getApproachOffset(
                    args[0] as Float,
                    args[1] as Float,
                )
            method == snapMethod || (method.name == snapMethod.name && method.parameterCount == 1) ->
                SnapFeedScrollPatch.getSnapOffset(args[0] as Float)
            else -> throw UnsupportedOperationException(method.toString())
        }
    }

    FlingAnimationFingerprint.hookMethod(
        scopedHook(defaultPerformFling) {
            before {
                if (innerDepth != 0) return@before
                val coroutine = outerParam.thisObject ?: return@before
                val rawBehavior = it.thisObject ?: return@before
                val velocity = it.args[1] as? Float ?: return@before

                val flingAdapter = FlingAnimation {
                    val logic = flingThis0Field.get(coroutine) ?: return@FlingAnimation null
                    scrollableStateField.get(logic)
                }
                val behaviorAdapter = DefaultFlingBehavior { provider, dampingRatio, stiffness ->
                    val decaySpec = decayField.get(rawBehavior)
                    val snapSpec = springFactory.invoke(null, dampingRatio, stiffness, null, 0)
                    snapFlingCtor.newInstance(provider, decaySpec, snapSpec)
                }

                val chosen = SnapFeedScrollPatch.getFlingBehavior(
                    flingAdapter,
                    rawBehavior,
                    behaviorAdapter,
                    velocity,
                    snapProviderProxy,
                )
                if (chosen !== rawBehavior) {
                    it.result = snapPerformFling.invoke(chosen, it.args[0], it.args[1], it.args[2])
                }
            }
        },
    )

    // Custom feeds are not tracked by 'Volume key navigation', so record their list state
    // when CustomFeedContent invokes the feed composable with its LazyListState.
    val lazyListClass = LazyListRequestScrollToItemFingerprint.declaredClass
    val customFeedComposable = ::customFeedComposableMethod.method
    val stateParamIndex = customFeedComposable.parameterTypes.indexOfFirst { it == lazyListClass }
    if (stateParamIndex >= 0) {
        CustomFeedContentFingerprint.hookMethod(
            scopedHook(customFeedComposable) {
                before {
                    if (innerDepth != 0) return@before
                    val rawState = it.args.getOrNull(stateParamIndex) ?: return@before
                    val access = sharedLazyListAccess ?: return@before
                    SnapFeedScrollPatch.onCustomFeedListState(access.wrapState(rawState))
                }
            },
        )
    }

    // Post screens use a feed list for their comments, which must not snap.
    val feedListStateMethod = FeedListStateFingerprint.method
    val postListHook = scopedHook(feedListStateMethod) {
        after {
            if (innerDepth == 0 && !it.hasThrowable() && it.result != null) {
                SnapFeedScrollPatch.onPostListState(it.result)
            }
        }
    }
    ::postDetailListStateMethods.dexMethodList.forEach { dexMethod ->
        dexMethod.toMethod().hookMethod(postListHook)
    }

    setExtensionIsPatchIncluded(SnapFeedScrollPatch::class.java)
}

package io.github.nexalloy.revanced.facebook.ad

import app.morphe.extension.shared.Logger
import io.github.nexalloy.FindMethodListFunc
import io.github.nexalloy.PatchExecutor
import io.github.nexalloy.hookMethod
import io.github.nexalloy.patch
import java.util.concurrent.atomic.AtomicInteger
import kotlin.reflect.KProperty0

private val errors = AtomicInteger()
private fun guard(block: () -> Unit) {
    runCatching(block).onFailure {
        if (errors.incrementAndGet() <= 5) Logger.printException({ "Facebook ad filter: keeping original data" }, it)
    }
}

private fun PatchExecutor.filter(): FacebookAdFilter {
    val immutable = classLoader.loadClass(IMMUTABLE_LIST)
    val copy = immutable.getMethod("copyOf", Iterable::class.java)
    // Loading these classes is safe (no initializer runs); the sponsored-data hash is
    // resolved lazily by the filter on first real data, never during installation.
    return FacebookAdFilter(classLoader.loadClass(EDGE),
        classLoader.loadClass("com.crossapp.graphql.facebook.enums.GraphQLFeedStoryCategory")) {
        copy.invoke(null, it)!!
    }
}

private fun PatchExecutor.block(
    finder: KProperty0<FindMethodListFunc>, predicate: ((Any?, Array<Any?>) -> Boolean)? = null,
): Int {
    var installed = 0
    for (dexMethod in finder.dexMethodList) {
        guard {
            val method = dexMethod.toMethod()
            // Never turn a Future, primitive or coroutine return into null.
            val result = when (method.returnType) {
                Void.TYPE -> null
                Boolean::class.javaPrimitiveType -> false
                Byte::class.javaPrimitiveType -> 0.toByte()
                Short::class.javaPrimitiveType -> 0.toShort()
                Char::class.javaPrimitiveType -> ' '
                Int::class.javaPrimitiveType -> 0
                Long::class.javaPrimitiveType -> 0L
                Float::class.javaPrimitiveType -> 0f
                Double::class.javaPrimitiveType -> 0.0
                else -> {
                    check(!method.returnType.isPrimitive)
                    check(!method.returnType.name.contains("Future"))
                    null
                }
            }
            method.hookMethod {
                before { param ->
                    if (predicate == null || predicate(param.thisObject, param.args)) param.result = result
                }
            }
            installed++
        }
    }
    return installed
}

val HideFeedAds = patch(name = "Hide feed ads",
    description = "Filter sponsored feed stories and cached ads; block ad-channel requests.") {
    val filter = filter()
    var count = block(::feedRequests) + block(::sponsoredPool) + block(::multiAdRenderers)
    // Some edges are inserted directly, bypassing the cache and classic runnable.
    val edge = classLoader.loadClass(EDGE)
    count += block(::feedEdgeFunnels) { _, args ->
        args.firstOrNull(edge::isInstance)?.let(filter::sponsored) == true
    }
    count += block(::sponsoredRenderers) { receiver, args ->
        filter.sponsored(receiver) || args.any(filter::sponsored)
    }
    runCatching {
        ::feedRunnable.hookMethod {
            before { param -> guard { filter.filterRunnable(param.thisObject) } }
        }
        count++
    }.onFailure { Logger.printInfo { "Facebook classic feed hook unavailable: ${it.message}" } }
    for (method in ::feedCacheFilters.dexMethodList) {
        method.hookMethod {
            before { param -> guard { param.args[2] = filter.filtered(param.args[2]) } }
        }
        count++
    }
    check(count > 0) { "No Facebook feed ad hooks matched" }
    Logger.printInfo { "Facebook feed ads: installed $count hooks" }
}

val HideStoriesTray = patch(name = "Hide stories tray",
    description = "Remove the entire stories tray strip (Create story, Music, friend requests) at the top of the feed.") {
    // The tray is not a feed-unit list on this host generation: it is a Litho
    // KComponent row (TopOfFeedTrayRootComponent) with per-tile components on the
    // native_storiestray surface. A null render is a state the host itself
    // produces, so the whole strip simply stops drawing.
    var count = block(::storiesTrayRoots) + block(::storyTileRenders)
    check(count > 0) { "No Facebook stories tray hooks matched" }
    Logger.printInfo { "Facebook stories tray: $count render hooks nulled" }
}

val HideReelsAds = patch(name = "Hide Reels ads",
    description = "Block Reels ad dispatch, post-loop ads and banner rendering.") {
    var count = block(::reelsDispatchers) + block(::reelsBannerRenderers)
    val filter = filter()
    count += block(::shortsMidCardGetters) { receiver, _ -> filter.sponsored(receiver) || receiver?.toString()?.contains("SPONSORED") == true }
    check(count > 0) { "No Facebook Reels ad hooks matched" }
}

val HideVideoAds = patch(name = "Hide video ads",
    description = "Block in-stream ad fetching and tap-to-fullscreen ads.") {
    var count = block(::videoAdFetchers) + block(::legacyFullscreenFetch) + block(::legacyVideoTargets)
    val version = installedVersionName
    // Keep 1.27's older state-machine hooks on old hosts. In 588 this tag is
    // shared by lifecycle/logging methods; suppress only the specific fetchers above.
    if (version?.substringBefore('.')?.toIntOrNull()?.let { it < 588 } == true) {
        count += block(::legacyAdBreakTargets)
    }
    check(count > 0) { "No Facebook video ad hooks matched" }
}

val HideStoryAds = patch(name = "Hide story ads",
    description = "Prevent sponsored story buckets from being parsed.") {
    check(block(::storyAdParsers) > 0) { "No Facebook story ad hooks matched" }
}

val HideMarketplaceAds = patch(name = "Hide Marketplace ads",
    description = "Skip sponsored Marketplace requests and video ad components.") {
    var count = block(::marketplaceRenderers)
    val loader = classLoader
    for (dexMethod in ::marketplaceRequests.dexMethodList) {
        dexMethod.hookMethod {
            before { param -> guard {
                val original = param.args[4] ?: return@guard
                val type = original.javaClass
                if (type.getMethod("hasKey", String::class.java).invoke(original, "string") != true) return@guard
                val body = type.getMethod("getString", String::class.java).invoke(original, "string") as? String
                    ?: return@guard
                when (val action = MarketplaceRequest.rewrite(body)) {
                    MarketplaceRequest.DROP -> param.result = null
                    body -> Unit
                    else -> {
                        val mapType = loader.loadClass("com.facebook.react.bridge.WritableNativeMap")
                        val map = mapType.getDeclaredConstructor().newInstance()
                        // Preserve any extra body fields, unlike the reference's string-only copy.
                        val readable = loader.loadClass("com.facebook.react.bridge.ReadableMap")
                        mapType.getMethod("merge", readable).invoke(map, original)
                        mapType.getMethod("putString", String::class.java, String::class.java)
                            .invoke(map, "string", action)
                        param.args[4] = map
                    }
                }
            } }
        }
        count++
    }
    check(count > 0) { "No Facebook Marketplace ad hooks matched" }
}

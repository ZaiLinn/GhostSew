package io.github.nexalloy.revanced.twitch

import android.view.View
import de.robv.android.xposed.XposedBridge
import io.github.nexalloy.requireField
import io.github.nexalloy.requireHookable
import io.github.nexalloy.requireSignature
import io.github.nexalloy.requireSubtypeOf
import io.github.nexalloy.PatchExecutor
import io.github.nexalloy.hookMethod
import io.github.nexalloy.patch
import java.util.WeakHashMap
import java.util.concurrent.atomic.AtomicInteger

val TwitchHideDisplayAds = patch(
    name = "Hide display ads",
    description = "Hide feed ads, browse Headliners, stream display ads and Skyline banners. Adapted for Twitch 32.2.0.",
) {
    val measures = ::twitchAdMeasures.dexMethodList.map {
        it.toMethod().requireHookable().requireSignature(
            Int::class.javaPrimitiveType, Int::class.javaPrimitiveType, returns = Void.TYPE, static = false,
        ).also { method -> method.declaringClass.requireSubtypeOf(View::class.java) }
    }
    check(measures.distinct().size == 2 && measures.size == 2) { "Expected two Twitch display containers" }
    val dimension = View::class.java.getDeclaredMethod("setMeasuredDimension", Int::class.javaPrimitiveType, Int::class.javaPrimitiveType)
        .apply { isAccessible = true }
    if (installedVersionName == TWITCH_322) installDisplayResponses()
    for (method in measures) method.hookMethod {
        after { param ->
            val view = param.thisObject as View
            dimension.invoke(view, View.MeasureSpec.getSize(param.args[0] as Int), 0)
            if (view.visibility != View.GONE) {
                view.post {
                    if (view.visibility != View.GONE) view.visibility = View.GONE
                }
            }
        }
    }
    XposedBridge.log("NexAlloy Twitch: display container hooks installed")
}

val TwitchBlockVideoAds = patch(
    name = "Block video ads",
    description = "Skip client-side VAST video/audio ads and React Native video ads. Server-stitched live ads are not covered.",
) {
    val blocked = AtomicInteger()
    val setter = ::twitchVideoAdVast.method.requireHookable().requireSignature(String::class.java, returns = Void.TYPE, static = false)
    val owner = setter.declaringClass.requireSubtypeOf(View::class.java)
    fun field(name: String, type: Class<*>? = null) = owner.getDeclaredField(name).requireField(type, receiver = owner).apply { isAccessible = true }
    val session = field("adSessionId", String::class.java)
    val generated = field("generatedAdContracts", Boolean::class.javaPrimitiveType)
    val generatedEvents = field("generatedEvents")
    val legacyEvents = field("legacyEvents")
    val generatedComplete = generatedEvents.type.getDeclaredMethod("emitOnAdComplete").requireSignature(static = false)
        .apply { isAccessible = true }
    val legacyComplete = legacyEvents.type.getDeclaredMethod("emitAdComplete").requireSignature(static = false)
        .apply { isAccessible = true }
    val gates = WeakHashMap<View, AdCompletionGate>()
    if (installedVersionName == TWITCH_322) installVideoResponses(blocked)
    setter.hookMethod {
        before { param ->
            val view = param.thisObject as View
            val vast = param.args[0] as? String
            val gate = synchronized(gates) { gates.getOrPut(view) { AdCompletionGate() } }
            val ticket = gate.offer(session.get(view) as? String, vast)
            // Clearing the prop still runs the host's player cleanup.
            if (vast.isNullOrBlank()) return@before
            param.result = null
            if (ticket == null) return@before
            // React props may arrive before the native view has its React tag.
            view.post {
                if (gate.isCurrent(ticket)) runCatching {
                    if (generated.getBoolean(view)) generatedComplete.invoke(generatedEvents.get(view))
                    else legacyComplete.invoke(legacyEvents.get(view))
                    if (blocked.incrementAndGet() <= 5) XposedBridge.log("NexAlloy Twitch: RN VAST ad skipped via completion event")
                }.onFailure {
                    // Do not leave JS waiting forever if a future event contract changes.
                    XposedBridge.log("NexAlloy Twitch: ad completion failed (${it.javaClass.simpleName})")
                    runCatching {
                        if (view.isAttachedToWindow) XposedBridge.invokeOriginalMethod(setter, view, arrayOf(vast))
                    }.onFailure { fallbackError ->
                        XposedBridge.log("NexAlloy Twitch: ad fallback failed (${fallbackError.javaClass.simpleName})")
                    }
                }
            }
        }
    }
    XposedBridge.log("NexAlloy Twitch: React Native video hooks installed")
}

private fun PatchExecutor.adResponseTargets(): Pair<java.lang.reflect.Method, Any> {
    val parser = ::twitchAdResponse.method.requireHookable().requireSignature(
        classLoader.loadClass("retrofit2.adapter.rxjava2.Result"), Boolean::class.javaPrimitiveType,
    )
    val noAd = classLoader.loadClass("zr").getDeclaredField("a").requireField(static = true)
        .apply { isAccessible = true }.get(null)
    check(noAd != null && parser.returnType.isInstance(noAd)) { "Twitch no-ad response changed" }
    return parser to noAd
}

private fun PatchExecutor.installDisplayResponses() {
    val (parser, noAd) = adResponseTargets()
    val display = classLoader.loadClass("as").requireSubtypeOf(parser.returnType)
    val displayPod = classLoader.loadClass("bs").requireSubtypeOf(parser.returnType)
    val removed = AtomicInteger()
    val browse = ::twitchBrowseAd.method.requireHookable().requireSignature(Any::class.java, returns = Any::class.java, static = false)
    val branch = browse.declaringClass.getDeclaredField("a").requireField(Int::class.javaPrimitiveType, static = false).apply { isAccessible = true }
    val optional = classLoader.loadClass("tv.twitch.android.util.Optional")
    val value = optional.getDeclaredField("a").requireField(Any::class.java, static = false).apply { isAccessible = true }
    val empty = optional.getDeclaredConstructor(Any::class.java).newInstance(null)
    val browseResponse = classLoader.loadClass("tv.twitch.android.shared.ads.models.edge.api.BrowseDisplayAdResponse")
    parser.hookMethod {
        after { param ->
            if (display.isInstance(param.result) || displayPod.isInstance(param.result)) {
                param.result = noAd
                if (removed.incrementAndGet() <= 5) XposedBridge.log("NexAlloy Twitch: native display ad removed")
            }
        }
    }
    browse.hookMethod {
        before { param ->
            if (branch.getInt(param.thisObject) != 26) return@before
            val input = param.args[0]
            if (optional.isInstance(input) && browseResponse.isInstance(value.get(input))) {
                param.result = empty
                if (removed.incrementAndGet() <= 5) XposedBridge.log("NexAlloy Twitch: browse Headliner ad removed")
            }
        }
    }
}

private fun PatchExecutor.installVideoResponses(blocked: AtomicInteger) {
    val (parser, noAd) = adResponseTargets()
    val vastResponse = classLoader.loadClass("fs").requireSubtypeOf(parser.returnType)
    parser.hookMethod {
        after { param ->
            if (vastResponse.isInstance(param.result)) {
                param.result = noAd
                if (blocked.incrementAndGet() <= 5) XposedBridge.log("NexAlloy Twitch: native VAST ad removed")
            }
        }
    }
}

val TwitchPatches = arrayOf(
    TwitchHideDisplayAds,
    TwitchBlockVideoAds,
    TwitchAutoClaimDrops,
    TwitchAutoClaimChannelPoints,
    TwitchBackgroundAudio,
    TwitchChatTimestamps,
    TwitchShowDeletedMessages,
    TwitchHideChatBadges,
    TwitchFilterChatSpam,
    TwitchLockHighestQuality,
    TwitchForcePip,
    TwitchStartOnFollowing,
    TwitchDisableAnalytics,
    TwitchDisableAutoplay,
    TwitchDisableLowLatency,
    TwitchDownloadClips,
    TwitchFixHomeTheme,
    TwitchFixPlayerLayout,
    TwitchHideBitsTipping,
    TwitchHideClips,
    TwitchHideChatHighlights,
    TwitchHideExtensions,
    TwitchHideLandscapeChannelInfo,
    TwitchHideMatureWarning,
    TwitchHidePlayerButtons,
    TwitchHideSubscriptionUpsells,
    TwitchShowExactCounts,
    TwitchShowVideoStats,
    TwitchThirdPartyEmotes,
    TwitchAutoHideChatPin,
    TwitchHermesSupport,
)

package io.github.nexalloy.revanced.twitch

import android.view.View
import de.robv.android.xposed.XposedBridge
import io.github.nexalloy.PatchExecutor
import io.github.nexalloy.hookMethod
import io.github.nexalloy.patch
import java.util.WeakHashMap
import java.util.concurrent.atomic.AtomicInteger

val TwitchHideDisplayAds = patch(
    name = "Hide display ads",
    description = "Hide feed ads, browse Headliners, stream display ads and Skyline banners. Adapted for Twitch 32.2.0.",
) {
    if (installedVersionName == TWITCH_322) installDisplayResponses()
    val dimension = View::class.java.getDeclaredMethod("setMeasuredDimension", Int::class.javaPrimitiveType, Int::class.javaPrimitiveType)
        .apply { isAccessible = true }
    for (method in ::twitchAdMeasures.dexMethodList.map { it.toMethod() }) method.hookMethod {
        after { param ->
            val view = param.thisObject as View
            dimension.invoke(view, View.MeasureSpec.getSize(param.args[0] as Int), 0)
            if (view.visibility != View.GONE) view.visibility = View.GONE
        }
    }
    XposedBridge.log("NexAlloy Twitch: display container hooks installed")
}

val TwitchBlockVideoAds = patch(
    name = "Block video ads",
    description = "Skip client-side VAST video/audio ads and React Native video ads. Server-stitched live ads are not covered.",
) {
    val blocked = AtomicInteger()
    if (installedVersionName == TWITCH_322) installVideoResponses(blocked)
    val setter = ::twitchVideoAdVast.method
    val owner = setter.declaringClass
    fun field(name: String) = owner.getDeclaredField(name).apply { isAccessible = true }
    val session = field("adSessionId")
    val generated = field("generatedAdContracts")
    val generatedEvents = field("generatedEvents")
    val legacyEvents = field("legacyEvents")
    val generatedComplete = generatedEvents.type.getDeclaredMethod("emitOnAdComplete")
    val legacyComplete = legacyEvents.type.getDeclaredMethod("emitAdComplete")
    val gates = WeakHashMap<View, AdCompletionGate>()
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
                    XposedBridge.invokeOriginalMethod(setter, view, arrayOf(vast))
                }
            }
        }
    }
    XposedBridge.log("NexAlloy Twitch: React Native video hooks installed")
}

private fun PatchExecutor.installDisplayResponses() {
    val parser = ::twitchAdResponse.method
    val noAd = classLoader.loadClass("zr").getDeclaredField("a").apply { isAccessible = true }.get(null)
    check(parser.returnType.isInstance(noAd)) { "Twitch no-ad response changed" }
    val display = classLoader.loadClass("as")
    val displayPod = classLoader.loadClass("bs")
    val removed = AtomicInteger()
    parser.hookMethod {
        after { param ->
            if (display.isInstance(param.result) || displayPod.isInstance(param.result)) {
                param.result = noAd
                if (removed.incrementAndGet() <= 5) XposedBridge.log("NexAlloy Twitch: native display ad removed")
            }
        }
    }
    val browse = ::twitchBrowseAd.method
    val branch = browse.declaringClass.getDeclaredField("a").apply { isAccessible = true }
    val optional = classLoader.loadClass("tv.twitch.android.util.Optional")
    val value = optional.getDeclaredField("a").apply { isAccessible = true }
    val empty = optional.getDeclaredConstructor(Any::class.java).newInstance(null)
    val browseResponse = classLoader.loadClass("tv.twitch.android.shared.ads.models.edge.api.BrowseDisplayAdResponse")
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
    val parser = ::twitchAdResponse.method
    val noAd = classLoader.loadClass("zr").getDeclaredField("a").apply { isAccessible = true }.get(null)
    check(parser.returnType.isInstance(noAd)) { "Twitch no-ad response changed" }
    val vastResponse = classLoader.loadClass("fs")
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

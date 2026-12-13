package io.github.nexalloy.revanced.twitch

import android.app.Activity
import android.content.Context
import android.net.Uri
import android.os.Build
import android.view.View
import io.github.nexalloy.PatchExecutor
import io.github.nexalloy.hookMethod
import io.github.nexalloy.patch
import java.text.NumberFormat
import java.util.WeakHashMap

// Runtime ports of Lurk's Twitch 32.2.0 patches.
// https://github.com/jordanwoodson/lurk-morphe-patches/tree/3f41bdeabba5e86fbe285578bdfa2a077a08f546/patches/src/main/kotlin/io/github/jordanwoodson/patches/twitch
internal const val TWITCH_PACKAGE = "tv.twitch.android.app"
internal const val TWITCH_PREF_EMOTE_SCALE = "twitch_emote_scale"
internal const val TWITCH_PREF_MAX_QUALITY = "twitch_max_quality"
internal const val TWITCH_PREF_SPAM_KEYWORDS = "twitch_spam_keywords"

internal fun Context.isTwitch322(): Boolean =
    packageManager.getPackageInfo(packageName, 0).versionName == "32.2.0"

internal fun twitch322Patch(
    name: String,
    description: String,
    install: PatchExecutor.() -> Unit,
) = patch(name, description, use = false, prewarmDexKit = false) {
    if (appContext.isTwitch322()) install()
}

internal val TwitchBackgroundAudio = twitch322Patch(
    "Background audio", "Default to continuing audio in the background until a playback preference is saved.",
) {
    val preferences = classLoader.loadClass("nd1")
    classLoader.loadClass("kqz").getDeclaredMethod("f", String::class.java, String::class.java).hookMethod {
        before { param ->
            if (preferences.isInstance(param.thisObject) && param.args[0] == "background_audio_setting") {
                param.args[1] = "always"
            }
        }
        after { param ->
            if (!param.hasThrowable() && param.result == null && preferences.isInstance(param.thisObject) &&
                param.args[0] == "background_audio_setting"
            ) param.result = "always"
        }
    }
}

internal val TwitchDisableLowLatency = twitch322Patch(
    "Disable low latency", "Use standard latency for Twitch's IVS player.",
) {
    val ivs = classLoader.loadClass("com.amazonaws.ivs.player.CorePlayerImpl")
    val lowLatency = ivs.getDeclaredMethod("setLiveLowLatencyEnabled", Boolean::class.javaPrimitiveType)
    val loads = listOf(
        ivs.getDeclaredMethod("load", Uri::class.java, String::class.java),
        ivs.getDeclaredMethod("load", classLoader.loadClass("com.amazonaws.ivs.player.MediaPlayer\$LoadOptions")),
    )
    lowLatency.hookMethod {
        before { param -> param.args[0] = false }
    }
    for (load in loads) {
        load.hookMethod {
            before { param -> lowLatency.invoke(param.thisObject, false) }
        }
    }
}

internal val TwitchShowExactCounts = twitch322Patch(
    "Show exact counts", "Show full viewer and follower counts on native screens.",
) {
    classLoader.loadClass("tv.twitch.android.util.NumberFormatUtil")
        .getDeclaredMethod("a", Long::class.javaPrimitiveType, Boolean::class.javaPrimitiveType).hookMethod {
            before { param -> param.result = NumberFormat.getIntegerInstance().format(param.args[0] as Long) }
        }
}

internal val TwitchHideMatureWarning = twitch322Patch(
    "Hide mature content warning", "Dismiss Twitch's native content-label prompt.",
) {
    classLoader.loadClass("kqo").getDeclaredMethod("p", String::class.java).hookMethod {
        before { param -> param.result = true }
    }
}

internal val TwitchDisableAutoplay = twitch322Patch(
    "Disable autoplay", "Default feed previews to Never and stop automatic recommendations in the native player.",
) {
    val preferences = classLoader.loadClass("nd1")
    val readPreference = classLoader.loadClass("kqz").getDeclaredMethod("f", String::class.java, String::class.java)
    val recommendation = classLoader.loadClass("cmw").getDeclaredMethod("invoke", Any::class.java)
    val pair = classLoader.loadClass("kotlin.Pair")
    val first = pair.getDeclaredField("a").apply { isAccessible = true }
    val automatic = classLoader.loadClass("ra2").getDeclaredField("c").get(null)
    val unit = classLoader.loadClass("mx50").getDeclaredField("a").get(null)
    val recommendationCard = classLoader.loadClass("sa2")
    val countdown = recommendationCard.getDeclaredMethod("w", classLoader.loadClass("mmw"))
    val cardModel = classLoader.loadClass("kmw")
    val cardView = recommendationCard.getDeclaredField("f").apply { isAccessible = true }
    val timer = recommendationCard.getDeclaredField("l").apply { isAccessible = true }
    val disposeTimer = timer.type.getMethod("dispose")
    val controls = listOf("autoplay_progress", "autoplay_time_remaining", "cancel_autoplay").map {
        appContext.resources.getIdentifier(it, "id", TWITCH_PACKAGE)
    }.filter { it != 0 }

    readPreference.hookMethod {
        before { param ->
            if (preferences.isInstance(param.thisObject) && param.args[0] == "autoplay_enabled") {
                param.args[1] = "never"
            }
        }
    }
    recommendation.hookMethod {
        before { param ->
            val event = param.args[0]
            if (pair.isInstance(event) && first.get(event) === automatic) param.result = unit
        }
    }
    countdown.hookMethod {
        after { param ->
            if (param.hasThrowable() || !cardModel.isInstance(param.args[0])) return@after
            timer.get(param.thisObject)?.let { disposeTimer.invoke(it) }
            val view = cardView.get(param.thisObject) as View
            for (id in controls) view.findViewById<View>(id)?.visibility = View.GONE
        }
    }
}

internal val TwitchLockHighestQuality = twitch322Patch(
    "Lock highest video quality",
    "Automatically select the highest available stream quality when playback starts while still allowing manual changes.",
) {
    val ivs = classLoader.loadClass("com.amazonaws.ivs.player.CorePlayerImpl")
    val qualityClass = classLoader.loadClass("com.amazonaws.ivs.player.Quality")
    val getQualities = ivs.getDeclaredMethod("getQualities")
    val getQuality = ivs.getDeclaredMethod("getQuality")
    val setQuality = ivs.getDeclaredMethod("setQuality", qualityClass)
    val setQualityFast = ivs.getDeclaredMethod("setQuality", qualityClass, Boolean::class.javaPrimitiveType)
    val setAutoQuality = ivs.getDeclaredMethod("setAutoQualityMode", Boolean::class.javaPrimitiveType)
    val handleQualityChange = ivs.getDeclaredMethod("handleQualityChange", qualityClass)
    val handleStateChange = ivs.getDeclaredMethod("handleStateChange", Int::class.javaPrimitiveType)
    val loads = listOf(
        ivs.getDeclaredMethod("load", Uri::class.java, String::class.java),
        ivs.getDeclaredMethod("load", classLoader.loadClass("com.amazonaws.ivs.player.MediaPlayer\$LoadOptions")),
    )
    val getHeight = qualityClass.getDeclaredMethod("getHeight")
    val getFramerate = qualityClass.getDeclaredMethod("getFramerate")
    val getBitrate = qualityClass.getDeclaredMethod("getBitrate")

    val maxHeight = getPatchString(TWITCH_PREF_MAX_QUALITY, "0").toIntOrNull()?.coerceAtLeast(0) ?: 0
    val locked = WeakHashMap<Any, Boolean>()
    val applying = ThreadLocal.withInitial { false }

    fun applyHighest(player: Any) {
        synchronized(locked) {
            if (locked[player] == true) return
        }
        val qualities = (runCatching { getQualities.invoke(player) }.getOrNull() as? Collection<*>)
            ?.filterNotNull().orEmpty()
        val videoQualities = qualities.filter { (getHeight.invoke(it) as? Int ?: 0) > 0 }
        val pool = if (maxHeight > 0) {
            videoQualities.filter { (getHeight.invoke(it) as Int) <= maxHeight }.ifEmpty { videoQualities }
        } else videoQualities
        val best = pool
            .maxWithOrNull(compareBy(
                { getHeight.invoke(it) as Int },
                { getFramerate.invoke(it) as Float },
                { getBitrate.invoke(it) as Int },
            )) ?: return
        synchronized(locked) { locked[player] = true }
        val current = runCatching { getQuality.invoke(player) }.getOrNull()
        if (current == best) {
            runCatching { setAutoQuality.invoke(player, false) }
            return
        }
        applying.set(true)
        try {
            setAutoQuality.invoke(player, false)
            setQuality.invoke(player, best)
        } catch (_: Throwable) {
            // Keep playback uninterrupted if player state transitions concurrently.
        } finally {
            applying.set(false)
        }
    }

    for (load in loads) {
        load.hookMethod {
            before { param -> synchronized(locked) { locked[param.thisObject] = false } }
        }
    }
    for (setter in listOf(setQuality, setQualityFast)) {
        setter.hookMethod {
            before { param ->
                if (applying.get() != true) synchronized(locked) { locked[param.thisObject] = true }
            }
        }
    }
    handleQualityChange.hookMethod {
        after { param -> if (!param.hasThrowable()) applyHighest(param.thisObject) }
    }
    handleStateChange.hookMethod {
        after { param -> if (!param.hasThrowable()) applyHighest(param.thisObject) }
    }
}

internal val TwitchForcePip = twitch322Patch(
    "Force picture-in-picture",
    "Keep Picture-in-Picture enabled when leaving streams and bypass stream-level auto-PiP restrictions.",
) {
    val pipModule = classLoader.loadClass("com.twitchrn.player.TwitchPictureInPictureModule")
    val promiseClass = classLoader.loadClass("com.facebook.react.bridge.Promise")
    val resolvePromise = promiseClass.getMethod("resolve", Any::class.java)
    pipModule.getDeclaredMethod("isPipSupported", Activity::class.java).hookMethod {
        before { param ->
            if (param.args[0] != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                param.result = true
            }
        }
    }
    pipModule.getDeclaredMethod("disableAutoEnter", promiseClass).hookMethod {
        before { param ->
            runCatching { param.args[0]?.let { resolvePromise.invoke(it, null) } }
            param.result = null
        }
    }

    val controller = classLoader.loadClass("tv.twitch.android.feature.discovery.feed.rn.theatre.TheatrePipController")
    controller.getDeclaredMethod("enterOnUserLeave", Boolean::class.javaPrimitiveType).hookMethod {
        before { param -> param.args[0] = true }
    }
    controller.getDeclaredMethod("disableAutoEnter").hookMethod {
        before { param -> param.result = null }
    }

    val preferences = classLoader.loadClass("nd1")
    classLoader.loadClass("kqz").getDeclaredMethod("a", String::class.java, Boolean::class.javaPrimitiveType).hookMethod {
        before { param ->
            if (preferences.isInstance(param.thisObject) && param.args[0] == "pip_auto_popout") {
                param.result = true
            }
        }
    }
}

internal val TwitchStartOnFollowing = twitch322Patch(
    "Start on Following",
    "Open the Following tab on startup instead of the Live/Discover feed.",
) {
    val switched = java.util.concurrent.atomic.AtomicBoolean(false)
    val rnFeed = classLoader.loadClass(RN_HOME_FEED)
    val getArgs = rnFeed.getMethod("getArguments")

    fun findFollowingTab(root: View): View? {
        if (root.tag == "feed-tabs-following" ||
            (root.contentDescription?.toString() == "Following" && root.isClickable)
        ) return root
        if (root is android.view.ViewGroup) {
            for (i in 0 until root.childCount) {
                findFollowingTab(root.getChildAt(i))?.let { return it }
            }
        }
        return null
    }

    rnFeed.getDeclaredMethod("onViewCreated", View::class.java, android.os.Bundle::class.java).hookMethod {
        after { param ->
            if (param.hasThrowable() || switched.get()) return@after
            val args = runCatching { getArgs.invoke(param.thisObject) as? android.os.Bundle }.getOrNull()
            if (args?.getString("tv.twitch.android.rn.feed.clipSlug") != null ||
                args?.getString("tv.twitch.android.rn.feed.subfeedSlug") != null
            ) return@after
            val root = param.args[0] as? View ?: return@after
            val observer = root.viewTreeObserver
            lateinit var listener: android.view.ViewTreeObserver.OnGlobalLayoutListener
            val cleanup = Runnable {
                if (root.viewTreeObserver.isAlive) root.viewTreeObserver.removeOnGlobalLayoutListener(listener)
            }
            listener = android.view.ViewTreeObserver.OnGlobalLayoutListener {
                if (switched.get()) {
                    cleanup.run()
                    return@OnGlobalLayoutListener
                }
                val tab = findFollowingTab(root) ?: return@OnGlobalLayoutListener
                if (tab.width <= 0 || !tab.isShown) return@OnGlobalLayoutListener
                if (switched.compareAndSet(false, true)) {
                    root.removeCallbacks(cleanup)
                    cleanup.run()
                    tab.post {
                        if (tab.isAttachedToWindow && tab.isShown) tab.performClick()
                    }
                }
            }
            if (observer.isAlive) {
                observer.addOnGlobalLayoutListener(listener)
                root.postDelayed(cleanup, 4000L)
            }
        }
    }
}

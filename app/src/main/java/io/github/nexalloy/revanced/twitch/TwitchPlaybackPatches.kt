package io.github.nexalloy.revanced.twitch

import android.app.Activity
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.view.View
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

internal const val TWITCH_322 = "32.2.0"

internal val TwitchBackgroundAudio = patch(
    "Background audio", "Default to continuing audio in the background until a playback preference is saved.",
    use = false, prewarmDexKit = false,
    supportedVersions = setOf(TWITCH_322),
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

internal val TwitchDisableLowLatency = patch(
    "Disable low latency", "Use standard latency for Twitch's IVS player.",
    use = false, prewarmDexKit = false,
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

internal val TwitchShowExactCounts = patch(
    "Show exact counts", "Show full viewer and follower counts on native screens.",
    use = false, prewarmDexKit = false,
    supportedVersions = setOf(TWITCH_322),
) {
    classLoader.loadClass("tv.twitch.android.util.NumberFormatUtil")
        .getDeclaredMethod("a", Long::class.javaPrimitiveType, Boolean::class.javaPrimitiveType).hookMethod {
            before { param -> param.result = NumberFormat.getIntegerInstance().format(param.args[0] as Long) }
        }
}

internal val TwitchHideMatureWarning = patch(
    "Hide mature content warning", "Dismiss Twitch's native content-label prompt.",
    use = false, prewarmDexKit = false,
    supportedVersions = setOf(TWITCH_322),
) {
    classLoader.loadClass("kqo").getDeclaredMethod("p", String::class.java).hookMethod {
        before { param -> param.result = true }
    }
}

internal val TwitchDisableAutoplay = patch(
    "Disable autoplay", "Default feed previews to Never and stop automatic recommendations in the native player.",
    use = false, prewarmDexKit = false,
    supportedVersions = setOf(TWITCH_322),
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
            val view = cardView.get(param.thisObject) as? View ?: return@after
            for (id in controls) view.findViewById<View>(id)?.visibility = View.GONE
        }
    }
}

internal enum class QualityLockPhase { PENDING, LOCKED, MANUAL }

internal class QualityLockState<P : Any> {
    private val phases = WeakHashMap<P, QualityLockPhase>()

    @Synchronized fun phase(player: P): QualityLockPhase? = phases[player]

    @Synchronized fun onLoad(player: P) {
        phases[player] = QualityLockPhase.PENDING
    }

    @Synchronized fun shouldApply(player: P): Boolean {
        val phase = phases[player]
        return phase == null || phase == QualityLockPhase.PENDING
    }

    @Synchronized fun markLocked(player: P) {
        phases[player] = QualityLockPhase.LOCKED
    }

    @Synchronized fun onExternalQualityChange(player: P) {
        // Ignore host startup setQuality calls before we have locked the stream;
        // once locked, a manual quality/auto change is respected until next load().
        if (phases[player] == QualityLockPhase.LOCKED) {
            phases[player] = QualityLockPhase.MANUAL
        }
    }
}

internal val TwitchLockHighestQuality = patch(
    "Lock highest video quality",
    "Automatically select the highest available stream quality when playback starts while still allowing manual changes.",
    use = false, prewarmDexKit = false,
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

    check(Collection::class.java.isAssignableFrom(getQualities.returnType))
    check(getHeight.returnType == Int::class.javaPrimitiveType && getBitrate.returnType == Int::class.javaPrimitiveType)
    check(getFramerate.returnType == Float::class.javaPrimitiveType)

    val maxHeight = getPatchString(TWITCH_PREF_MAX_QUALITY, "0").toIntOrNull()?.coerceAtLeast(0) ?: 0
    val state = QualityLockState<Any>()
    val applying = ThreadLocal.withInitial { false }

    fun applyHighest(player: Any) {
        if (!state.shouldApply(player)) return
        val qualities = (runCatching { getQualities.invoke(player) }.getOrNull() as? Collection<*>)
            ?.filter(qualityClass::isInstance).orEmpty()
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
        val current = runCatching { getQuality.invoke(player) }.getOrNull()
        applying.set(true)
        try {
            setAutoQuality.invoke(player, false)
            if (current != best) {
                setQuality.invoke(player, best)
            }
            state.markLocked(player)
        } catch (_: Throwable) {
            // Keep playback uninterrupted if player state transitions concurrently.
        } finally {
            applying.set(false)
        }
    }

    for (load in loads) {
        load.hookMethod {
            before { param -> state.onLoad(param.thisObject) }
        }
    }
    for (setter in listOf(setQuality, setQualityFast)) {
        setter.hookMethod {
            before { param ->
                if (applying.get() != true) state.onExternalQualityChange(param.thisObject)
            }
        }
    }
    setAutoQuality.hookMethod {
        before { param ->
            if (applying.get() != true && param.args[0] == true) {
                state.onExternalQualityChange(param.thisObject)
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

internal val TwitchForcePip = patch(
    "Force picture-in-picture",
    "Enable Picture-in-Picture support and auto-PiP when leaving an active stream.",
    use = false, prewarmDexKit = false,
    supportedVersions = setOf(TWITCH_322),
) {
    val pipModule = classLoader.loadClass("com.twitchrn.player.TwitchPictureInPictureModule")
    pipModule.getDeclaredMethod("isPipSupported", Activity::class.java).hookMethod {
        before { param ->
            val activity = param.args[0] as? Activity ?: return@before
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
                activity.packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)
            ) {
                param.result = true
            }
        }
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

internal val TwitchStartOnFollowing = patch(
    "Start on Following",
    "Open the Following tab on startup instead of the Live/Discover feed.",
    use = false, prewarmDexKit = false,
) {
    val switched = java.util.concurrent.atomic.AtomicBoolean(false)
    val rnFeed = classLoader.loadClass(RN_HOME_FEED)
    val getArgs = rnFeed.getMethod("getArguments")
    val tagKey = appContext.resources.getIdentifier("react_test_id", "id", TWITCH_PACKAGE)

    fun findFollowingTab(root: View): View? {
        if ((tagKey != 0 && root.getTag(tagKey) == "feed-tabs-following") ||
            root.tag == "feed-tabs-following" ||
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
            if (!observer.isAlive) return@after
            lateinit var listener: android.view.ViewTreeObserver.OnGlobalLayoutListener
            lateinit var attachListener: View.OnAttachStateChangeListener
            val cleanup = object : Runnable {
                override fun run() {
                    root.removeCallbacks(this)
                    root.removeOnAttachStateChangeListener(attachListener)
                    if (observer.isAlive) observer.removeOnGlobalLayoutListener(listener)
                    val currentObserver = root.viewTreeObserver
                    if (currentObserver !== observer && currentObserver.isAlive) {
                        currentObserver.removeOnGlobalLayoutListener(listener)
                    }
                }
            }
            attachListener = object : View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(v: View) = Unit
                override fun onViewDetachedFromWindow(v: View) {
                    v.removeOnAttachStateChangeListener(this)
                    cleanup.run()
                }
            }
            listener = android.view.ViewTreeObserver.OnGlobalLayoutListener {
                if (switched.get()) {
                    cleanup.run()
                    return@OnGlobalLayoutListener
                }
                val tab = findFollowingTab(root) ?: return@OnGlobalLayoutListener
                if (tab.width <= 0 || !tab.isShown) return@OnGlobalLayoutListener
                if (switched.compareAndSet(false, true)) {
                    cleanup.run()
                    tab.post {
                        if (tab.isAttachedToWindow && tab.isShown) tab.performClick()
                    }
                }
            }
            observer.addOnGlobalLayoutListener(listener)
            root.addOnAttachStateChangeListener(attachListener)
            root.postDelayed(cleanup, 4000L)
        }
    }
}

package io.github.nexalloy.revanced.twitch

import android.view.View
import io.github.nexalloy.hookMethod
import io.github.nexalloy.scopedHook

private fun ClassLoader.twitchFlagConstructor(owner: String, vararg flags: Int) =
    loadClass(owner).declaredConstructors.single { constructor ->
        !constructor.isSynthetic && flags.all {
            constructor.parameterTypes.getOrNull(it) == Boolean::class.javaPrimitiveType
        }
    }

private fun java.lang.reflect.Constructor<*>.hideFlags(vararg flags: Int) {
    hookMethod { before { param -> flags.forEach { param.args[it] = false } } }
}

internal val TwitchHideBitsTipping = twitch322Patch(
    "Hide Bits tipping", "Hide native Bits purchase and cheering controls in chat.",
) {
    // Lurk's toolbar, OneChat, input configuration and chat header flags.
    val toolbar = classLoader.twitchFlagConstructor("wn70", 10, 12)
    val oneChat = classLoader.twitchFlagConstructor("b3s", 4, 10)
    val input = classLoader.twitchFlagConstructor("v46", 1)
    val header = classLoader.twitchFlagConstructor("tt5", 3)
    toolbar.hideFlags(10, 12)
    oneChat.hideFlags(4, 10)
    input.hideFlags(1)
    header.hideFlags(3)
}

internal val TwitchHidePlayerButtons = twitch322Patch(
    "Hide player buttons", "Hide Clip, Cast and Share controls and the chat-mode popup in the player.",
) {
    val clip = classLoader.twitchFlagConstructor("lqa", 0)
    val overlay = classLoader.twitchFlagConstructor("hut", 0, 1)
    val cast = classLoader.loadClass("androidx.mediarouter.app.MediaRouteButton")
    val castVisibility = cast.getDeclaredMethod("setVisibility", Int::class.javaPrimitiveType)
    val castAttached = cast.getDeclaredMethod("onAttachedToWindow")
    val seekableOverlay = classLoader.loadClass("kvt").declaredConstructors.single {
        it.parameterTypes.getOrNull(1) == View::class.java
    }
    val share = classLoader.loadClass("o4y").getDeclaredMethod(
        "w", classLoader.loadClass("mii"), classLoader.loadClass("lw9"), Int::class.javaPrimitiveType,
    )

    val chatMode = classLoader.loadClass("ac6").getDeclaredMethod("w", classLoader.loadClass("zb6"))
    val showPopup = classLoader.loadClass("f700").getDeclaredMethod("a")

    clip.hideFlags(0)
    overlay.hideFlags(0, 1)
    castVisibility.hookMethod { before { param -> param.args[0] = View.GONE } }
    castAttached.hookMethod {
        after { param -> (param.thisObject as View).visibility = View.GONE }
    }
    seekableOverlay.hookMethod {
        after { param ->
            if (!param.hasThrowable()) {
                (param.args[1] as View).findViewById<View>(0x7f0b1257)?.visibility = View.GONE
            }
        }
    }
    share.hookMethod { before { param -> param.result = null } }
    chatMode.hookMethod(scopedHook(showPopup) {
        before { param -> param.result = null }
    })
}

internal val TwitchHideSubscriptionUpsells = twitch322Patch(
    "Hide subscription upsells", "Hide native Subscribe, Gift a Sub and Upgrade offers.",
) {
    val subscribe = classLoader.loadClass("zk20")
    val gift = classLoader.loadClass("xk20")
    val renderer = classLoader.loadClass("dl20")
    val buttons = renderer.getDeclaredMethod("w", subscribe.superclass)
    val buttonGroup = renderer.getDeclaredField("e").apply { isAccessible = true }
    val header = classLoader.twitchFlagConstructor("tt5", 4)
    val status = header.parameterTypes[1]
    val disabled = status.getDeclaredField("DISABLED").get(null)
    val subscribed = status.getDeclaredField("SUBSCRIBED").get(null)
    val streamState = classLoader.loadClass("nt5").declaredConstructors.single { !it.isSynthetic }
    val subscribeStates = listOf("ht5", "ft5", "jt5").map(classLoader::loadClass)
    val profile = classLoader.twitchFlagConstructor("x3v", 2)
    val visibleTurbo = classLoader.loadClass("n150")
    val hiddenTurbo = classLoader.loadClass("l150").getDeclaredField("a").get(null)
    val turboEvent = classLoader.loadClass("e3e").getDeclaredConstructor(visibleTurbo.superclass)
    val turboSignup = classLoader.loadClass("tv.twitch.android.feature.viewer.landing.ViewerLandingActivity")
        .getDeclaredMethod("K")

    buttons.hookMethod {
        before { param ->
            val state = param.args[0]
            if (subscribe.isInstance(state) || gift.isInstance(state)) {
                (buttonGroup.get(param.thisObject) as View).visibility = View.GONE
                param.result = null
            }
        }
    }
    header.hookMethod {
        before { param ->
            param.args[4] = false
            param.args[1] = when ((param.args[1] as? Enum<*>)?.name) {
                "SUBSCRIBED", "GIFTING_ENABLED" -> subscribed
                "DISABLED", "NOT_SUBSCRIBED", "NOT_SUBSCRIBED_GIFTING_DISABLED" -> disabled
                else -> param.args[1]
            }
        }
    }
    profile.hideFlags(2)
    turboSignup.hookMethod { before { param -> param.result = null } }
    turboEvent.hookMethod {
        before { param ->
            if (visibleTurbo.isInstance(param.args[0])) param.args[0] = hiddenTurbo
        }
    }
    streamState.hookMethod {
        before { param ->
            val stock = param.args[0] as? List<*> ?: return@before
            param.args[0] = stock.filterNot { button -> subscribeStates.any { it.isInstance(button) } }
        }
    }
}

internal val TwitchHideChatHighlights = twitch322Patch(
    "Hide chat highlights", "Hide native Hype Train, sub and gift highlights, watch streaks and leaderboards.",
) {
    val add = classLoader.loadClass("k59")
    val model = add.getDeclaredField("a").apply { isAccessible = true }
    val highlight = model.type.getDeclaredField("b").apply { isAccessible = true }
    val id = highlight.type.getDeclaredField("a").apply { isAccessible = true }
    val dispatch = classLoader.loadClass("h49").getDeclaredMethod("J2", add.superclass)
    val leaderboard = classLoader.twitchFlagConstructor("m45", 1, 2, 3)
    val celebrations = classLoader.twitchFlagConstructor("et4", 0, 1)
    val pinnedCheers = classLoader.twitchFlagConstructor("xts", 0)
    val notice = classLoader.loadClass("ke6").getDeclaredMethod(
        "c", classLoader.loadClass("fe6"), classLoader.loadClass("nyn"),
    )
    val hiddenNotices = listOf("ud6", "be6", "ee6").map(classLoader::loadClass)
    val subscriptionNotice = classLoader.loadClass("ce6")
    val subscription = subscriptionNotice.getDeclaredField("c").apply { isAccessible = true }
    val subscriptionKind = subscription.type.declaredFields.single {
        it.type.enumConstants?.any { constant -> (constant as Enum<*>).name == "SubMassGift" } == true
    }.apply { isAccessible = true }
    val hiddenSubscriptionKinds = setOf("Sub", "Resub", "SubGift", "SubMassGift", "ExtendSub")
    val callout = classLoader.loadClass("kwu")
    val calloutType = callout.declaredFields.single {
        it.type.enumConstants?.any { constant -> (constant as Enum<*>).name == "WATCH_STREAK_REACHED" } == true
    }.apply { isAccessible = true }
    val calloutObserver = classLoader.loadClass("qyu").getDeclaredMethod("invoke", Any::class.java)
    val unit = classLoader.loadClass("mx50").getDeclaredField("a").get(null)

    val giftHighlights = setOf("gift_sub", "gift_promotion", "subtember")
    dispatch.hookMethod {
        before { param ->
            val event = param.args[0]
            if (!add.isInstance(event)) return@before
            val key = id.get(highlight.get(model.get(event))) as? String ?: return@before
            if (key.startsWith("hype_train") || key in giftHighlights) {
                param.result = null
            }
        }
    }
    leaderboard.hideFlags(1, 2, 3)
    celebrations.hideFlags(0, 1)
    pinnedCheers.hideFlags(0)
    notice.hookMethod {
        before { param ->
            val event = param.args[0]
            if (hiddenNotices.any { it.isInstance(event) }) {
                param.result = null
            } else if (subscriptionNotice.isInstance(event)) {
                val kind = (subscriptionKind.get(subscription.get(event)) as? Enum<*>)?.name
                if (kind in hiddenSubscriptionKinds) param.result = null
            }
        }
    }
    calloutObserver.hookMethod {
        before { param ->
            val input = param.args[0]
            if (!callout.isInstance(input)) return@before
            val type = (calloutType.get(input) as? Enum<*>)?.name
            if (type == "WATCH_STREAK_REACHED" || type == "HYPE_TRAIN_REWARD") param.result = unit
        }
    }
}

internal val TwitchHideLandscapeChannelInfo = twitch322Patch(
    "Hide landscape channel info",
    "Hide the streamer title, category, and tags panel below the player when watching in landscape.",
) {
    val belowId = appContext.resources.getIdentifier("metadata_below_player_container", "id", TWITCH_PACKAGE)
    val metaId = appContext.resources.getIdentifier("metadata_container", "id", TWITCH_PACKAGE)
    val rnBands = java.util.Collections.synchronizedMap(java.util.WeakHashMap<View, Boolean>())
    val rnScrims = java.util.Collections.synchronizedMap(java.util.WeakHashMap<View, Boolean>())
    val logged = java.util.concurrent.atomic.AtomicInteger(0)

    fun isLandscape(view: View): Boolean =
        view.resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE

    fun isTarget(view: View): Boolean {
        if (!isLandscape(view)) return false
        if (rnBands.containsKey(view)) return true
        val id = view.id
        return id != View.NO_ID && (id == belowId || id == metaId)
    }

    fun applyBandState(view: View) {
        val land = isLandscape(view)
        val want = if (land) View.GONE else View.VISIBLE
        if (view.visibility != want) view.visibility = want
        if (land && view.alpha != 0f) view.alpha = 0f
    }

    fun fixScrim(view: View) {
        if (!isLandscape(view) || view !is android.view.ViewGroup) return
        for (i in 0 until view.childCount) {
            val child = view.getChildAt(i)
            if (child.javaClass.simpleName == "SvgView") {
                child.visibility = View.GONE
            }
        }
        view.setBackgroundColor(0x4d000000)
        view.invalidate()
    }

    val bandLayoutListener = View.OnLayoutChangeListener { view, _, _, _, _, _, _, _, _ ->
        if (rnBands.containsKey(view)) applyBandState(view)
    }

    val scrimLayoutListener = View.OnLayoutChangeListener { view, _, _, _, _, _, _, _, _ ->
        if (rnScrims.containsKey(view)) fixScrim(view)
    }

    fun onTag(view: View, value: Any?) {
        val testId = value as? String ?: return
        when (testId) {
            "theatre-fullbleed-metadata-band", "channel-metadata" -> {
                if (rnBands.put(view, true) == null) {
                    view.addOnLayoutChangeListener(bandLayoutListener)
                    if (logged.incrementAndGet() <= 5) {
                        de.robv.android.xposed.XposedBridge.log(
                            "NexAlloy Twitch: Hide landscape channel info matched $testId land=${isLandscape(view)}",
                        )
                    }
                }
                applyBandState(view)
            }
            "player-controls-scrim" -> {
                if (rnScrims.put(view, true) == null) {
                    view.addOnLayoutChangeListener(scrimLayoutListener)
                }
                view.post { fixScrim(view) }
            }
        }
    }

    de.robv.android.xposed.XposedBridge.log("NexAlloy Twitch: Hide landscape channel info installed")
    View::class.java.getDeclaredMethod("setTag", Any::class.java).hookMethod {
        after { param -> if (!param.hasThrowable()) onTag(param.thisObject as View, param.args[0]) }
    }
    View::class.java.getDeclaredMethod("setTag", Int::class.javaPrimitiveType, Any::class.java).hookMethod {
        after { param -> if (!param.hasThrowable()) onTag(param.thisObject as View, param.args[1]) }
    }
    runCatching {
        classLoader.loadClass("com.facebook.react.uimanager.BaseViewManager")
            .getDeclaredMethod("setTestId", View::class.java, String::class.java).hookMethod {
                after { param ->
                    if (!param.hasThrowable()) {
                        (param.args[0] as? View)?.let { onTag(it, param.args[1]) }
                    }
                }
            }
    }

    View::class.java.getDeclaredMethod("setVisibility", Int::class.javaPrimitiveType).hookMethod {
        before { param ->
            val view = param.thisObject as View
            if (param.args[0] != View.GONE && isTarget(view)) {
                param.args[0] = View.GONE
            }
        }
    }
}

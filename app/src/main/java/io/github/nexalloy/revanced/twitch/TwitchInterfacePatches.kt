package io.github.nexalloy.revanced.twitch

import io.github.nexalloy.patch
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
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

internal val TwitchHideBitsTipping = patch(
    "Hide Bits tipping", "Hide native Bits purchase and cheering controls in chat.",
    use = false, prewarmDexKit = false,
    supportedVersions = setOf(TWITCH_322),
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

internal val TwitchHidePlayerButtons = patch(
    "Hide player buttons", "Hide Clip, Cast and Share controls and the chat-mode popup in the player.",
    use = false, prewarmDexKit = false,
    supportedVersions = setOf(TWITCH_322),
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
    val shareButtonId = appContext.resources.getIdentifier("share_button", "id", appContext.packageName)
        .takeIf { it != 0 } ?: 0x7f0b1257
    seekableOverlay.hookMethod {
        after { param ->
            if (!param.hasThrowable()) {
                (param.args[1] as View).findViewById<View>(shareButtonId)?.visibility = View.GONE
            }
        }
    }
    share.hookMethod { before { param -> param.result = null } }
    chatMode.hookMethod(scopedHook(showPopup) {
        before { param -> param.result = null }
    })
}

internal val TwitchHideSubscriptionUpsells = patch(
    "Hide subscription upsells", "Hide native Subscribe, Gift a Sub and Upgrade offers.",
    use = false, prewarmDexKit = false,
    supportedVersions = setOf(TWITCH_322),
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

internal val TwitchHideChatHighlights = patch(
    "Hide chat highlights", "Hide native Hype Train, sub and gift highlights, watch streaks and leaderboards.",
    use = false, prewarmDexKit = false,
    supportedVersions = setOf(TWITCH_322),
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

internal val TwitchHideLandscapeChannelInfo = patch(
    "Hide landscape channel info",
    "Hide the streamer title, category, and tags panel below the player when watching in landscape.",
    use = true, prewarmDexKit = false,
) {
    val belowId = appContext.resources.getIdentifier("metadata_below_player_container", "id", TWITCH_PACKAGE)
    val metaId = appContext.resources.getIdentifier("metadata_container", "id", TWITCH_PACKAGE)
    val reactTestIdKey = appContext.resources.getIdentifier("react_test_id", "id", TWITCH_PACKAGE)
    if (belowId == 0 && metaId == 0 && reactTestIdKey == 0 && installedVersionName != TWITCH_322) return@patch
    val rnHiddenViews = java.util.Collections.synchronizedMap(java.util.WeakHashMap<View, Boolean>())
    val overlayViews = java.util.Collections.synchronizedMap(java.util.WeakHashMap<View, Boolean>())
    val tapLayerViews = java.util.Collections.synchronizedMap(java.util.WeakHashMap<View, Boolean>())
    val overlayOrigHeights = java.util.Collections.synchronizedMap(java.util.WeakHashMap<View, Int>())
    val parentToChild = java.util.Collections.synchronizedMap(
        java.util.WeakHashMap<View, MutableSet<View>>(),
    )
    val landscapeHiddenTestIds = setOf(
        "theatre-fullbleed-metadata-band",
        "channel-metadata",
        "channel-metadata-collapsible",
        "channel-metadata-persistent-row",
        "channel-metadata-actions",
        "player-controls-scrim-bleed",
    )

    fun isLandscape(view: View): Boolean =
        view.resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE

    fun isTarget(view: View): Boolean {
        if (!isLandscape(view)) return false
        return rnHiddenViews.containsKey(view) ||
            (view.id > 0 && (view.id == belowId || view.id == metaId))
    }

    fun applyState(view: View) {
        val land = isLandscape(view)
        val want = if (land) View.GONE else View.VISIBLE
        if (view.visibility != want) view.visibility = want
        val wantAlpha = if (land) 0f else 1f
        if (view.alpha != wantAlpha) view.alpha = wantAlpha
    }

    fun targetHeightFor(view: View): Int {
        var cur = view.parent
        var maxH = 0
        repeat(5) {
            val v = cur as? View ?: return@repeat
            if (v.height > maxH) maxH = v.height
            cur = v.parent
        }
        return maxH
    }

    fun resetChildrenTranslation(view: View) {
        val group = view as? ViewGroup ?: return
        for (i in 0 until group.childCount) {
            val child = group.getChildAt(i)
            if (child.translationY != 0f) child.translationY = 0f
        }
    }

    val trackedOverlayChildren = java.util.Collections.synchronizedMap(java.util.WeakHashMap<View, Boolean>())
    lateinit var parentLayoutListener: View.OnLayoutChangeListener
    lateinit var overlayChildLayoutListener: View.OnLayoutChangeListener
    lateinit var overlayChildAttachListener: View.OnAttachStateChangeListener

    fun trackParent(child: View, p: View) {
        var newlyAdded = false
        val children = synchronized(parentToChild) {
            parentToChild.getOrPut(p) {
                newlyAdded = true
                java.util.Collections.newSetFromMap(java.util.WeakHashMap())
            }
        }
        synchronized(children) { children.add(child) }
        if (newlyAdded) {
            p.addOnLayoutChangeListener(parentLayoutListener)
        }
    }

    fun trackOverlayChild(child: View) {
        if (trackedOverlayChildren.put(child, true) == null) {
            child.addOnLayoutChangeListener(overlayChildLayoutListener)
            child.addOnAttachStateChangeListener(overlayChildAttachListener)
        }
    }

    // The tap layer and overlay share a compact wrapper. Its bounds also
    // gate hit testing, even when React Native draws outside those bounds.
    fun fitControlParents(view: View, targetH: Int) {
        val parent = view.parent as? View ?: return
        trackParent(view, parent)
        val root = view.rootView
        if (targetH == root.height && root.width > targetH && view.width == root.width &&
            view.left == 0 && view.top == 0) {
            val branch = generateSequence(parent) { it.parent as? View }.take(4)
                .takeWhile { it.left == 0 && it.top == 0 && it.width == root.width && it.height in 1..targetH }
                .toList()
            val compact = branch.firstOrNull { it.javaClass.name == "com.twitchrn.player.TheatreCompactHiddenView" }
            if (compact != null) {
                for (ancestor in branch) {
                    trackParent(view, ancestor)
                    if (ancestor.height < targetH) ancestor.bottom = targetH
                    if (ancestor === compact) break
                }
            }
        }
        if (parent.height != targetH) parent.bottom = parent.top + targetH
    }

    fun controlId(child: View) =
        (if (reactTestIdKey != 0) child.getTag(reactTestIdKey) else null) as? String ?: child.tag as? String

    fun isPlayPause(child: View, id: String?, group: ViewGroup) =
        id == "player-controls-play-pause" ||
            (child.width > 0 && child.width == child.height && (child.top < 0 || child.isClickable) &&
                kotlin.math.abs(child.left + child.right - group.width) <= 1)

    fun isBottomControl(id: String?) =
        id?.startsWith("player-controls-bottom") == true || id?.startsWith("viewer-stats") == true ||
            id == "player-controls-mute" || id == "player-controls-chat-mode" || id == "player-controls-rotate"

    // Fabric can mount the bottom row after pause or reset all translations
    // when one sibling reaches full height. Resolve both against the same frame.
    val pendingControls = java.util.WeakHashMap<ViewGroup, java.lang.ref.WeakReference<ViewTreeObserver>>()
    fun positionBeforeDraw(group: ViewGroup) {
        if (!group.isAttachedToWindow) return
        val observer = group.viewTreeObserver
        if (!observer.isAlive || pendingControls[group]?.get() === observer) return
        pendingControls[group] = java.lang.ref.WeakReference(observer)
        observer.addOnPreDrawListener(object : ViewTreeObserver.OnPreDrawListener {
            override fun onPreDraw(): Boolean {
                if (observer.isAlive) observer.removeOnPreDrawListener(this)
                if (pendingControls[group]?.get() !== observer) return true
                pendingControls.remove(group)
                if (!group.isAttachedToWindow || group.viewTreeObserver !== observer ||
                    !overlayViews.containsKey(group) || !isLandscape(group)) return true
                val root = group.rootView
                val edgeInset = 24f * group.resources.displayMetrics.density
                // Flattened icons and labels can be untagged siblings of the
                // button they belong to. Their row centers agree within rounding.
                var rowCenter: Float? = null
                for (i in 0 until group.childCount) {
                    val child = group.getChildAt(i)
                    if (child.height > 0 && child.visibility == View.VISIBLE && isBottomControl(controlId(child))) {
                        rowCenter = (child.top + child.bottom) * 0.5f
                        break
                    }
                }
                for (i in 0 until group.childCount) {
                    val child = group.getChildAt(i)
                    if (child.visibility != View.VISIBLE || rnHiddenViews.containsKey(child)) continue
                    val id = controlId(child)
                    val sameRow = id == null && rowCenter != null &&
                        kotlin.math.abs((child.top + child.bottom) * 0.5f - rowCenter) <= 1f
                    val offset = controlOffsetBeforeDraw(
                        root.width, root.height, group.width, group.top, child.top, child.bottom,
                        isPlayPause(child, id, group), isBottomControl(id) || sameRow || (id == null && child.top < 0),
                        edgeInset,
                    ) ?: continue
                    if (child.translationY != offset) child.translationY = offset
                }
                return true
            }
        })
    }

    fun applyOverlayLayout(view: View, shiftChildren: Boolean) {
        if (!isLandscape(view)) {
            overlayOrigHeights.remove(view)
            if (shiftChildren) resetChildrenTranslation(view)
            return
        }
        if (shiftChildren && view is ViewGroup) positionBeforeDraw(view)
        val targetH = targetHeightFor(view)
        if (targetH <= 0) return
        val group = view as? ViewGroup
        if (shiftChildren && group != null) {
            var maxChildBottom = 0
            for (i in 0 until group.childCount) {
                val child = group.getChildAt(i)
                if (!rnHiddenViews.containsKey(child) && child.bottom > maxChildBottom) {
                    maxChildBottom = child.bottom
                }
            }
            if (maxChildBottom > targetH - 100) {
                overlayOrigHeights.remove(view)
                resetChildrenTranslation(view)
                return
            }
        }
        val curH = view.bottom - view.top
        if (curH in 1 until (targetH - 50)) {
            overlayOrigHeights[view] = curH
        }
        val origH = overlayOrigHeights[view] ?: return
        val delta = targetH - origH
        if (delta <= 50) return

        val wantBottom = view.top + targetH
        if (view.bottom != wantBottom) view.bottom = wantBottom
        fitControlParents(view, targetH)
        if (shiftChildren && group != null) {
            val edgeInset = 24f * view.resources.displayMetrics.density
            for (i in 0 until group.childCount) {
                val child = group.getChildAt(i)
                if (rnHiddenViews.containsKey(child)) continue
                trackOverlayChild(child)
                val id = controlId(child)
                val wantTy = landscapeControlOffset(
                    origH, targetH, child.top, child.bottom,
                    playPause = isPlayPause(child, id, group),
                    bottomControl = isBottomControl(id),
                    edgeInset = edgeInset,
                )
                if (child.translationY != wantTy) child.translationY = wantTy
            }
        }
    }

    parentLayoutListener = View.OnLayoutChangeListener { parent, _, _, _, _, _, _, _, _ ->
        val children = synchronized(parentToChild) { parentToChild[parent] } ?: return@OnLayoutChangeListener
        val snapshot = synchronized(children) { children.toList() }
        for (child in snapshot) {
            if (generateSequence(child.parent) { it.parent }.take(4).none { it === parent }) continue
            when {
                overlayViews.containsKey(child) -> applyOverlayLayout(child, shiftChildren = true)
                tapLayerViews.containsKey(child) -> applyOverlayLayout(child, shiftChildren = false)
            }
        }
    }

    val layoutListener = View.OnLayoutChangeListener { view, _, _, _, _, _, _, _, _ ->
        if (rnHiddenViews.containsKey(view)) applyState(view)
        if (overlayViews.containsKey(view)) applyOverlayLayout(view, shiftChildren = true)
        if (tapLayerViews.containsKey(view)) applyOverlayLayout(view, shiftChildren = false)
    }

    overlayChildLayoutListener = View.OnLayoutChangeListener { child, _, _, _, _, _, _, _, _ ->
        val parent = child.parent as? View ?: return@OnLayoutChangeListener
        if (overlayViews.containsKey(parent)) applyOverlayLayout(parent, shiftChildren = true)
    }

    overlayChildAttachListener = object : View.OnAttachStateChangeListener {
        override fun onViewAttachedToWindow(v: View) {
            val parent = v.parent as? View ?: return
            if (overlayViews.containsKey(parent)) applyOverlayLayout(parent, shiftChildren = true)
        }
        override fun onViewDetachedFromWindow(v: View) {}
    }

    fun isOverlayControlTestId(testId: String): Boolean =
        testId == "player-controls-play-pause" || testId == "player-controls-mute-tooltip" ||
            isBottomControl(testId)

    fun onTag(view: View, value: Any?, isTestId: Boolean) {
        val testId = value as? String ?: return
        if (testId in landscapeHiddenTestIds) {
            if (rnHiddenViews.put(view, true) == null) {
                view.addOnLayoutChangeListener(layoutListener)
            }
            applyState(view)
        } else if (isTestId && rnHiddenViews.remove(view) != null) {
            if (!overlayViews.containsKey(view) && !tapLayerViews.containsKey(view)) {
                view.removeOnLayoutChangeListener(layoutListener)
            }
            if (view.visibility == View.GONE) view.visibility = View.VISIBLE
            if (view.alpha == 0f) view.alpha = 1f
        }

        if (testId == "player-controls-overlay") {
            if (overlayViews.put(view, true) == null) {
                view.addOnLayoutChangeListener(layoutListener)
                (view as? ViewGroup)?.let { group ->
                    for (i in 0 until group.childCount) {
                        trackOverlayChild(group.getChildAt(i))
                    }
                }
            }
            (view.parent as? View)?.let { trackParent(view, it) }
            applyOverlayLayout(view, shiftChildren = true)
            view.post { if (overlayViews.containsKey(view)) applyOverlayLayout(view, shiftChildren = true) }
        } else if (isTestId && overlayViews.remove(view) != null) {
            overlayOrigHeights.remove(view)
            resetChildrenTranslation(view)
        }

        if (testId == "player-controls-tap-layer") {
            if (tapLayerViews.put(view, true) == null) {
                view.addOnLayoutChangeListener(layoutListener)
            }
            (view.parent as? View)?.let { trackParent(view, it) }
            applyOverlayLayout(view, shiftChildren = false)
            view.post { if (tapLayerViews.containsKey(view)) applyOverlayLayout(view, shiftChildren = false) }
        } else if (isTestId && tapLayerViews.remove(view) != null) {
            overlayOrigHeights.remove(view)
        }

        if (isOverlayControlTestId(testId)) {
            trackOverlayChild(view)
        }
        val parentView = view.parent as? View
        if (parentView != null && overlayViews.containsKey(parentView)) {
            trackOverlayChild(view)
            applyOverlayLayout(parentView, shiftChildren = true)
        }
    }

    val hasSetTestId = runCatching {
        classLoader.loadClass("com.facebook.react.uimanager.BaseViewManager")
            .getDeclaredMethod("setTestId", View::class.java, String::class.java).hookMethod {
                after { param ->
                    if (!param.hasThrowable()) {
                        (param.args[0] as? View)?.let { onTag(it, param.args[1], isTestId = true) }
                    }
                }
            }
    }.isSuccess

    // Avoid hooking View.setTag globally across the entire app when React Native's
    // BaseViewManager.setTestId is available.
    if (!hasSetTestId) {
        View::class.java.getDeclaredMethod("setTag", Any::class.java).hookMethod {
            after { param -> if (!param.hasThrowable()) onTag(param.thisObject as View, param.args[0], isTestId = false) }
        }
        View::class.java.getDeclaredMethod("setTag", Int::class.javaPrimitiveType, Any::class.java).hookMethod {
            after { param ->
                if (!param.hasThrowable()) {
                    val key = param.args[0] as Int
                    if (reactTestIdKey == 0 || key == reactTestIdKey) {
                        onTag(param.thisObject as View, param.args[1], isTestId = reactTestIdKey != 0)
                    }
                }
            }
        }
    }

    View::class.java.getDeclaredMethod("setVisibility", Int::class.javaPrimitiveType).hookMethod {
        before { param ->
            if (param.args[0] == View.GONE) return@before
            val view = param.thisObject as View
            if (rnHiddenViews.isEmpty() && view.id != belowId && view.id != metaId) return@before
            if (isTarget(view)) {
                param.args[0] = View.GONE
            }
        }
    }
}

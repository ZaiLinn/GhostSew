package io.github.nexalloy.revanced.twitch

import io.github.nexalloy.patch
import io.github.nexalloy.hookMethod
import io.github.nexalloy.scopedHook
import java.util.LinkedHashMap
import org.luckypray.dexkit.wrap.DexMethod

private const val EVENT_DISPATCHER = "tv.twitch.android.core.mvp.viewdelegate.EventDispatcher"
private const val CLAIM_HISTORY_SIZE = 256
internal const val TWITCH_IRC_EVENT_CONSTRUCTOR =
    "Lu46;-><init>(Lvr6;Ln46;Ljava/lang/Long;ILjava/util/List;Ljava/util/List;Ljava/lang/String;Ljava/util/Map;Ljava/lang/String;Lgnz;)V"

// A bounded, process-local cache like Lurk's claim handlers. Updates can repeat an outstanding claim.
private class ClaimHistory {
    private val attempted = LinkedHashMap<String, Unit>()

    fun claim(id: String?, action: () -> Unit) {
        if (id.isNullOrBlank()) return
        synchronized(attempted) {
            if (attempted.putIfAbsent(id, Unit) != null) return
            if (attempted.size > CLAIM_HISTORY_SIZE) {
                val entries = attempted.entries.iterator()
                entries.next()
                entries.remove()
            }
        }
        try {
            action()
        } catch (_: ReflectiveOperationException) {
            synchronized(attempted) { attempted.remove(id) }
        }
    }
}

internal val TwitchAutoClaimChannelPoints = patch(
    "Auto-claim channel points", "Claim available channel point bonus chests in native and React Native chat.",
    use = false, prewarmDexKit = false,
    supportedVersions = setOf(TWITCH_322),
) {
    val model = classLoader.loadClass("tv.twitch.android.models.communitypoints.CommunityPointsModel")
    val getClaim = model.getMethod("getClaim")
    val id = getClaim.returnType.getDeclaredField("a").apply { isAccessible = true }
    val observer = classLoader.loadClass("s89")
    val presenter = observer.getDeclaredField("b").apply { isAccessible = true }
    val action = presenter.type.getDeclaredField("m").apply { isAccessible = true }
    val claim = action.type.getMethod(
        "F", String::class.java, classLoader.loadClass("tv.twitch.android.shared.one.chat.pub.ChatModeMetadata"),
    )
    val history = ClaimHistory()

    observer.getDeclaredMethod("invoke", Any::class.java).hookMethod {
        after { param ->
            if (param.hasThrowable()) return@after
            val update = param.args[0]
            if (!model.isInstance(update)) return@after
            val bonus = getClaim.invoke(update) ?: return@after
            val handler = action.get(presenter.get(param.thisObject)) ?: return@after
            val claimId = id.get(bonus) as? String
            history.claim(claimId) { claim.invoke(handler, claimId, null) }
        }
    }
}

internal val TwitchAutoClaimDrops = patch(
    "Auto-claim Drops", "Submit the native Claim action when a channel's Drops panel presents a claimable Drop.",
    use = false, prewarmDexKit = false,
    supportedVersions = setOf(TWITCH_322),
) {
    val presenter = classLoader.loadClass("m60")
    val state = classLoader.loadClass("j3f")
    val presentation = state.getDeclaredField("a").apply { isAccessible = true }
    val change = presentation.type.getDeclaredField("a").apply { isAccessible = true }
    val claimable = classLoader.loadClass("f0f")
    val instanceId = claimable.getDeclaredField("d").apply { isAccessible = true }
    val event = classLoader.loadClass("m0f").getDeclaredConstructor(claimable, Int::class.javaPrimitiveType)
    val handlerType = classLoader.loadClass("h3f")
    val handler = handlerType.getDeclaredConstructor(presenter, Int::class.javaPrimitiveType)
    val invoke = handlerType.getDeclaredMethod("invoke", Any::class.java)
    val presenterBase = classLoader.loadClass("tv.twitch.android.core.mvp.presenter.RxPresenter")
    val presenterState = classLoader.loadClass("tv.twitch.android.core.mvp.presenter.PresenterState")
    val history = ClaimHistory()

    presenterBase.getDeclaredMethod("u2", presenterState).hookMethod {
        after { param ->
            if (param.hasThrowable() || !presenter.isInstance(param.thisObject)) return@after
            val presented = param.args[0]
            if (!state.isInstance(presented)) return@after
            val available = change.get(presentation.get(presented))
            if (!claimable.isInstance(available)) return@after
            history.claim(instanceId.get(available) as? String) {
                invoke.invoke(handler.newInstance(param.thisObject, 1), event.newInstance(available, 0))
            }
        }
    }
}

internal val TwitchChatTimestamps = patch(
    "Chat timestamps", "Show timestamps on native channel chat messages.",
    use = false, prewarmDexKit = false,
    supportedVersions = setOf(TWITCH_322),
) {
    val configuration = classLoader.loadClass("m86")
    val source = configuration.getDeclaredField("b").apply { isAccessible = true }
    val dispatcher = classLoader.loadClass(EVENT_DISPATCHER)
    val line = classLoader.loadClass("m46").getDeclaredMethod(
        "a", classLoader.loadClass("a26"), Boolean::class.javaPrimitiveType, configuration,
        Boolean::class.javaPrimitiveType, classLoader.loadClass("e66"), dispatcher, dispatcher,
    )
    val parser = classLoader.loadClass("g8z").getDeclaredMethod(
        "J", String::class.java, String::class.java, classLoader.loadClass("s8o"), Map::class.java,
        classLoader.loadClass("n46"), classLoader.loadClass("bn5"), classLoader.loadClass("sx2"),
    )
    // The parser calls the full IRC event constructor, including its two String arguments.
    val event = DexMethod(TWITCH_IRC_EVENT_CONSTRUCTOR).toConstructor()

    line.hookMethod {
        before { param ->
            val config = param.args[2] ?: return@before
            if ((source.get(config) as? Enum<*>)?.name == "Chat") param.args[3] = true
        }
    }
    parser.hookMethod(scopedHook(event) {
        before { param ->
            if (param.args[2] == null) param.args[2] = System.currentTimeMillis() / 1_000
        }
    })
}

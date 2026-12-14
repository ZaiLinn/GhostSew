package io.github.nexalloy.revanced.twitch

import io.github.nexalloy.patch
import android.content.Context
import io.github.nexalloy.PatchExecutor
import io.github.nexalloy.hookMethod
import org.json.JSONObject
import java.util.ArrayList
import java.util.LinkedHashMap

private const val WATCH_TIME_EVENT = "minute-watched"

internal val TwitchDisableAnalytics = patch(
    "Disable analytics", "Block Twitch's native analytics and crash reporting while preserving watch-time events.",
    use = false, prewarmDexKit = false,
    supportedVersions = setOf(TWITCH_322),
) {
    val spade = classLoader.loadClass("sm0")
    val callback = classLoader.loadClass("xzq")
    val complete = callback.getMethod("p", Any::class.java)
    val emit = spade.getDeclaredMethod(
        "d", String::class.java, LinkedHashMap::class.java, callback, Boolean::class.javaPrimitiveType,
    )
    val batch = classLoader.loadClass("sf00").getDeclaredMethod("a", ArrayList::class.java)
    val branchEvent = spade.getDeclaredMethod("c", String::class.java)
    val branchState = classLoader.loadClass("qoe")
    val branchToggle = branchState.getDeclaredMethod("h", Context::class.java, Boolean::class.javaPrimitiveType)
    val branchInitialized = classLoader.loadClass("hc3").getDeclaredConstructor(Context::class.java)
    val branchStateField = branchInitialized.declaringClass.getDeclaredField("m").apply { isAccessible = true }
    val disabled = branchState.getDeclaredField("a").apply { isAccessible = true }
    val sentry = classLoader.loadClass("io.sentry.android.core.SentryAndroid").getDeclaredMethod(
        "init", Context::class.java, classLoader.loadClass("io.sentry.ILogger"),
        classLoader.loadClass("io.sentry.Sentry\$OptionsConfiguration"),
    )
    val crashlytics = classLoader.loadClass("com.google.firebase.crashlytics.FirebaseCrashlytics")
    val crashlyticsFlags = listOf(Boolean::class.javaPrimitiveType, Boolean::class.javaObjectType)
        .map { crashlytics.getDeclaredMethod("setCrashlyticsCollectionEnabled", it) }
    val consent = classLoader.loadClass("to60")
    val comScoreConsent = consent.getDeclaredMethod("a")
    val vendorConsent = classLoader.loadClass("sui")
        .getDeclaredMethod("a", consent, classLoader.loadClass("yq40"))
    val denied = vendorConsent.returnType.getDeclaredField("Denied").get(null)
    val reporting = setOf("sendUnsentReports", "log", "recordException", "setUserId", "setCustomKey", "setCustomKeys")
    val crashReports = crashlytics.declaredMethods.filter { it.name in reporting && it.returnType == Void.TYPE }
    val nielsen = classLoader.loadClass("tv.twitch.android.shared.nielsen.a")
        .getDeclaredMethod("a", classLoader.loadClass("ifr"), Boolean::class.javaPrimitiveType)
    val sprig = classLoader.loadClass("com.userleap.UserLeap")
        .getDeclaredMethod("configure", Context::class.java, String::class.java)

    emit.hookMethod {
        before { param ->
            if (param.args[0] == WATCH_TIME_EVENT) return@before
            val continuation = param.args[2]
            if (continuation != null) complete.invoke(continuation, null)
            param.result = null
        }
    }
    batch.hookMethod {
        before { param ->
            val events = param.args[0] as? ArrayList<*> ?: return@before
            val allowed = events.filterTo(ArrayList()) {
                (it as? JSONObject)?.optString("event") == WATCH_TIME_EVENT
            }
            if (allowed.isEmpty()) param.result = null else param.args[0] = allowed
        }
    }
    for (method in crashReports + listOf(branchEvent, sentry, nielsen, sprig)) {
        method.hookMethod { before { param -> param.result = null } }
    }
    comScoreConsent.hookMethod { before { param -> param.result = false } }
    vendorConsent.hookMethod { before { param -> param.result = denied } }
    branchInitialized.hookMethod {
        after { param ->
            if (!param.hasThrowable()) disabled.setBoolean(branchStateField.get(param.thisObject), true)
        }
    }
    branchToggle.hookMethod { before { param -> param.args[1] = true } }
    for (setter in crashlyticsFlags) {
        setter.hookMethod { before { param -> param.args[0] = false } }
    }
}

/** ContentProviders run after attachBaseContext and before Twitch's Application.onCreate. */
internal fun PatchExecutor.installTwitchAnalyticsStartup() {
    if (!isPatchEnabled(TwitchDisableAnalytics)) return
    val sentryProviders = listOf(
        "io.sentry.android.core.SentryInitProvider",
        "io.sentry.android.core.SentryPerformanceProvider",
        "io.sentry.ndk.SentryNdkPreloadProvider",
    ).map { classLoader.loadClass(it).getDeclaredMethod("onCreate") }
    val arbiter = classLoader.loadClass("wjc").declaredMethods.single {
        it.parameterCount == 0 && it.returnType == Boolean::class.javaPrimitiveType
    }
    for (provider in sentryProviders) {
        provider.hookMethod { before { param -> param.result = true } }
    }
    arbiter.hookMethod { before { param -> param.result = false } }
}

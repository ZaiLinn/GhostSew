// Adapted from SysAdminDoc/HushPinterest (GPL-3.0): privacy/DisableAnalyticsPatch.kt
// + extensions/pinterest/.../privacy/Analytics.java.
// Stops Pinterest from sending usage reports, crash reports and ad-tracking data.
// The build-time patch also flipped Firebase's manifest collection flags; at
// runtime that part is covered by disabling FirebaseAnalytics collection when
// the app first obtains the instance (build-time manifest edits are impossible
// in an Xposed module). Fixed defaults: the telemetry path list below and the
// loopback refusal address are constants from HushPinterest's endpoint whitelist.
package io.github.nexalloy.revanced.pinterest

import android.content.Context
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers
import io.github.nexalloy.hookMethod
import io.github.nexalloy.patch
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.URL
import java.security.cert.Certificate
import java.util.concurrent.atomic.AtomicInteger
import javax.net.ssl.HttpsURLConnection

/** Pinterest telemetry endpoints, from the API annotations in the declared 14.45.0 APK. */
private val PINTEREST_ANALYTICS_TELEMETRY_PATHS = listOf(
    "/v3/callback/event/", "/v3/callback/ping/", "/v3/callback/post_install/",
    "/v3/callback/track_funnel/", "/v3/register/track_action/", "/v4/log/mobile_perf/",
    "/callback/client_network_error/", "/log/", "/track/",
)

/** Where refused telemetry uploads are sent instead: an unrouted loopback port that refuses instantly. */
private const val PINTEREST_ANALYTICS_REFUSAL_URL = "http://127.0.0.1:9/"

private fun analyticsTelemetryUrl(url: String?): Boolean {
    if (url == null) return false
    val scheme = url.indexOf("://")
    if (scheme <= 0) return false
    val pathAt = url.indexOf('/', scheme + 3)
    if (pathAt < 0) return false
    val path = url.substring(pathAt)
    return PINTEREST_ANALYTICS_TELEMETRY_PATHS.any { path.startsWith(it) }
}

/**
 * A completed local response, so AppsFlyer's and Bugsnag's transports finish their
 * callbacks without scheduling network retries. Ported from Analytics.QuietConnection.
 */
private class AnalyticsQuietConnection(url: URL) : HttpsURLConnection(url) {
    private val sink = object : OutputStream() {
        override fun write(value: Int) {}
        override fun write(buffer: ByteArray, offset: Int, length: Int) {}
    }

    override fun connect() { connected = true }
    override fun disconnect() { connected = false }
    override fun usingProxy() = false
    override fun getCipherSuite(): String = ""
    override fun getLocalCertificates(): Array<Certificate>? = null
    override fun getServerCertificates(): Array<Certificate> = arrayOf()
    override fun getResponseCode(): Int = HTTP_OK
    override fun getResponseMessage(): String = "OK"
    override fun getContentType(): String = "application/json"
    override fun getContentLength(): Int = 2
    override fun getInputStream(): InputStream = ByteArrayInputStream("{ }".toByteArray())
    override fun getOutputStream(): OutputStream = sink
    override fun getHeaderFields(): Map<String, List<String>> = emptyMap()
}

val PinterestDisableAnalytics = patch(
    name = "Disable analytics",
    description = "Stops Pinterest from sending usage reports, crash reports and ad-tracking data, " +
        "and turns off Google's analytics inside the app. Pinterest 14.45.0.",
) {
    check(installedVersionName == "14.45.0") {
        "Pinterest analytics bindings support 14.45.0 only"
    }

    // Analytics startup tasks (AppsFlyer/Firebase init, RUM reporting, network metrics, ...)
    // are skipped by their tag name, the same way Analytics.blockTask did.
    runCatching {
        val scheduler = ::pinterestAnalyticsTaskScheduler.method
        val tagField = scheduler.declaringClass.declaredFields.single {
            it.type.isEnum && !java.lang.reflect.Modifier.isStatic(it.modifiers)
        }
        val skipped = AtomicInteger()
        scheduler.hookMethod {
            before { param ->
                val tag = runCatching { tagField.get(param.thisObject) }.getOrNull() ?: return@before
                if (tag !is Enum<*> || tag.name !in PINTEREST_ANALYTICS_TASKS) return@before
                param.result = null
                if (skipped.incrementAndGet() <= 5) {
                    XposedBridge.log("NexAlloy Pinterest: skipped analytics startup task ${tag.name}")
                }
            }
        }
        XposedBridge.log("NexAlloy Pinterest: analytics startup task scheduler hooked")
    }.onFailure {
        XposedBridge.log("NexAlloy Pinterest: analytics task scheduler skipped: ${it.javaClass.simpleName} ${it.message}")
    }

    // AppsFlyer's and Bugsnag's URL transports answer a completed local response,
    // including a tracker already started before the module was enabled.
    runCatching {
        val trackers = listOfNotNull(
            runCatching { classLoader.loadClass("com.appsflyer.AppsFlyerLib") }.getOrNull()?.let { "com.appsflyer." },
            runCatching { classLoader.loadClass("com.bugsnag.Bugsnag") }.getOrNull()?.let { "com.bugsnag." },
        )
        if (trackers.isEmpty()) throw NoSuchElementException("AppsFlyer and Bugsnag are not bundled")
        val quieted = AtomicInteger()
        URL::class.java.getDeclaredMethod("openConnection").hookMethod {
            before { param ->
                val url = param.thisObject as? URL ?: return@before
                val stack = Thread.currentThread().stackTrace
                if (stack.none { element -> trackers.any { element.className.startsWith(it) } }) return@before
                param.result = AnalyticsQuietConnection(url)
                if (quieted.incrementAndGet() <= 3) {
                    XposedBridge.log("NexAlloy Pinterest: tracker transport answered quietly")
                }
            }
        }
        XposedBridge.log("NexAlloy Pinterest: AppsFlyer/Bugsnag transport hooks installed for $trackers")
    }.onFailure {
        XposedBridge.log("NexAlloy Pinterest: tracker transport hooks skipped: ${it.javaClass.simpleName} ${it.message}")
    }

    // Google Engage calls take the SDK's own "service not found" refusal, the same
    // path a device without Engage takes: the service field is emptied before the
    // gateway's own null test reads it.
    runCatching {
        val gateway = ::pinterestAnalyticsEngageGateway.method
        val serviceField = ::pinterestAnalyticsEngageServiceField.field
        gateway.hookMethod {
            before { param ->
                runCatching { serviceField.set(param.thisObject, null) }
            }
        }
        XposedBridge.log("NexAlloy Pinterest: Google Engage gateway refusal installed")
    }.onFailure {
        XposedBridge.log("NexAlloy Pinterest: Engage refusal skipped: ${it.javaClass.simpleName} ${it.message}")
    }

    // Firebase reads its manifest flags before application.onCreate, which a runtime
    // hook cannot change; collection is instead disabled as soon as the app first
    // obtains the FirebaseAnalytics instance. (FirebaseCrashlytics is not bundled;
    // Pinterest reports crashes through Bugsnag, silenced above.)
    runCatching {
        val analytics = classLoader.loadClass("com.google.firebase.analytics.FirebaseAnalytics")
        analytics.getDeclaredMethod("getInstance", Context::class.java).hookMethod {
            after { param ->
                if (param.hasThrowable()) return@after
                runCatching { XposedHelpers.callMethod(param.result, "setAnalyticsCollectionEnabled", false) }
            }
        }
        XposedBridge.log("NexAlloy Pinterest: Firebase analytics collection disable installed")
    }.onFailure {
        XposedBridge.log("NexAlloy Pinterest: Firebase collection disable skipped: ${it.javaClass.simpleName} ${it.message}")
    }

    // Pinterest's own telemetry uploads (usage reports, funnel tracking, mobile perf
    // logs, network error callbacks) leave through Cronet's request builder; their
    // URLs are rewritten to an unrouted loopback so the upload fails fast and the
    // caller takes its normal network-error path.
    runCatching {
        val builders = ::pinterestAnalyticsCronetBuilders.dexMethodList.map { it.toMethod() }
        if (builders.isEmpty()) throw NoSuchElementException("no Cronet request builder entry points")
        val blocked = AtomicInteger()
        for (builder in builders) builder.hookMethod {
            before { param ->
                val url = param.args[0] as? String ?: return@before
                if (!analyticsTelemetryUrl(url)) return@before
                param.args[0] = PINTEREST_ANALYTICS_REFUSAL_URL
                if (blocked.incrementAndGet() <= 5) {
                    XposedBridge.log("NexAlloy Pinterest: refused telemetry upload $url")
                }
            }
        }
        XposedBridge.log("NexAlloy Pinterest: telemetry upload refusal installed on ${builders.size} Cronet builders")
    }.onFailure {
        XposedBridge.log("NexAlloy Pinterest: telemetry upload refusal skipped: ${it.javaClass.simpleName} ${it.message}")
    }
}

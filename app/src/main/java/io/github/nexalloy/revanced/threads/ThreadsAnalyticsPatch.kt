// Adapted from SysAdminDoc/HushThreads (GPL-3.0):
// patches/src/main/kotlin/app/morphe/patches/threads/misc/analytics/DisableAnalyticsPatch.kt
// + extensions/threads/src/main/java/app/morphe/extension/hushthreads/misc/Analytics.java
// (runtime-hook port: the injected Analytics.endpoint(String) wraps around each address builder's
// return, and the value read from the MQTT client's settings JSON is replaced where it is stored.)
package io.github.nexalloy.revanced.threads

import app.morphe.extension.shared.Logger
import de.robv.android.xposed.XposedBridge
import io.github.nexalloy.FindMethodFunc
import io.github.nexalloy.FindMethodListFunc
import io.github.nexalloy.hookMethod
import io.github.nexalloy.morphe.findMethodDirect
import io.github.nexalloy.morphe.findMethodListDirect
import io.github.nexalloy.morphe.parameters
import io.github.nexalloy.morphe.returns
import io.github.nexalloy.morphe.strings
import io.github.nexalloy.patch
import org.json.JSONObject
import org.luckypray.dexkit.DexAccessFlags
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Sends Threads' analytics uploads nowhere.
 *
 * Each place Threads builds the address it posts event logs to hands that address to the
 * extension in the build-time patch, and the extension answers a port on the phone itself that
 * nothing listens on, so the upload fails there and then. The three kinds of place on 450:
 * the Pigeon logger's address builder (a host in, `https://<host>/logging_client_events` out, or
 * `https://<host>/pigeon_nest` for a batch), the providers that answer Meta's default event log
 * address (`https://graph.facebook.com/logging_client_events`) as it is, and the MQTT client's
 * settings, whose `analytics_endpoint` (with the default address as the fallback) is stored in a
 * field of the settings object.
 *
 * Runtime translation: the Pigeon builder's returns are rewritten by an after-hook, the default
 * address answers are rewritten wherever a method hands the exact address back, and the stored
 * MQTT endpoint is overwritten right after the settings object is built. The three installs stand
 * alone: a build that renamed one still has the others covered, and each miss is logged.
 *
 * Every anchor is a string literal, so a renamed build still finds them. Verified on
 * 450.0.0.51.78: the one static (String, boolean) String method holding both "/pigeon_nest" and
 * "/logging_client_events" (X.4bp->A00), the two providers returning the default address
 * (X.PoA->get, X.blm->get), and the one (JSONObject) constructor reading "analytics_endpoint"
 * with the default address as its fallback (X.MeH-><init>, stored in X.MeH.A0S).
 */
val ThreadsDisableAnalytics = patch(
    name = "Disable analytics",
    description = "Stops Threads from sending most of its usage reports to Meta. A few may still " +
        "get through. Threads $THREADS_SUPPORTED_VERSION.",
    use = false,
) {
    val versionName = installedVersionName
    if (versionName != THREADS_SUPPORTED_VERSION) {
        Logger.printInfo {
            "NexAlloy Threads analytics: unsupported Threads version $versionName, skipping"
        }
        return@patch
    }

    // The Pigeon logger's address builder: every address it hands back goes nowhere.
    val pigeon = ::threadsAnalyticsPigeonAddress.memberOrNull
    if (pigeon == null) {
        Logger.printException {
            "NexAlloy Threads analytics: Pigeon logger's address builder not found, its uploads still go out"
        }
    } else {
        val sent = AtomicBoolean()
        pigeon.hookMethod {
            after { param ->
                val address = param.result as? String ?: return@after
                param.result = THREADS_ANALYTICS_NOWHERE
                if (sent.compareAndSet(false, true)) {
                    Logger.printInfo { "NexAlloy Threads analytics: Pigeon upload address refused ($address)" }
                }
            }
        }
        Logger.printInfo { "NexAlloy Threads analytics: Pigeon upload addresses refused" }
    }

    // The default event log address: wherever a method answers it as it is, it goes nowhere
    // instead. The MQTT settings constructor uses the same string as a fallback and is handled
    // below, so it is left out of this group.
    runCatching {
        val refused = AtomicBoolean()
        var installed = 0
        for (target in ::threadsAnalyticsDefaultAddressAnswers.dexMethodList) {
            runCatching {
                val answer = target.toMethod()
                answer.hookMethod {
                    after { param ->
                        if (param.result != THREADS_ANALYTICS_LOGGING_URL) return@after
                        param.result = THREADS_ANALYTICS_NOWHERE
                        if (refused.compareAndSet(false, true)) {
                            Logger.printInfo {
                                "NexAlloy Threads analytics: default event log address refused in ${answer.declaringClass.name}->${answer.name}"
                            }
                        }
                    }
                }
                installed++
            }.onFailure { error ->
                XposedBridge.log("NexAlloy Threads analytics: could not hook ${target.className}->${target.name}")
                XposedBridge.log(error)
            }
        }
        check(installed > 0) { "no method answers the default event log address" }
        Logger.printInfo { "NexAlloy Threads analytics: default event log address refused on $installed answer(s)" }
    }.onFailure { error ->
        Logger.printException(
            { "NexAlloy Threads analytics: default event log answers not found, those uploads still go out" },
            error,
        )
    }

    // The MQTT client's settings: the analytics endpoint they read is stored as a String field
    // of the settings object, where it goes nowhere right after the object is built.
    runCatching {
        val settings = ::threadsAnalyticsMqttSettings.memberOrNull
            ?: error("no constructor reads analytics_endpoint from the MQTT client's settings")
        val endpointField = runCatching {
            settings.declaringClass.getDeclaredField(THREADS_ANALYTICS_MQTT_ENDPOINT_FIELD)
        }.getOrNull()
        settings.hookMethod {
            after { param ->
                val settingsObject = param.thisObject ?: return@after
                runCatching {
                    if (endpointField != null) {
                        endpointField.isAccessible = true
                        endpointField.set(settingsObject, THREADS_ANALYTICS_NOWHERE)
                        return@after
                    }
                    // The field's name moved: fall back to the field holding the address the
                    // settings read, the JSON's endpoint or the default address.
                    val expected = (param.args[0] as? JSONObject)
                        ?.takeIf { it.has(THREADS_ANALYTICS_MQTT_ENDPOINT_KEY) }
                        ?.optString(THREADS_ANALYTICS_MQTT_ENDPOINT_KEY)
                    for (field in settingsObject.javaClass.declaredFields) {
                        if (field.type != String::class.java) continue
                        field.isAccessible = true
                        val held = runCatching { field.get(settingsObject) as? String }.getOrNull() ?: continue
                        if (held == expected || held == THREADS_ANALYTICS_LOGGING_URL) {
                            field.set(settingsObject, THREADS_ANALYTICS_NOWHERE)
                            Logger.printInfo {
                                "NexAlloy Threads analytics: analytics endpoint field moved, refused in ${field.name}"
                            }
                            return@after
                        }
                    }
                }
            }
        }
        Logger.printInfo { "NexAlloy Threads analytics: MQTT settings endpoint refused" }
    }.onFailure {
        Logger.printException {
            "NexAlloy Threads analytics: MQTT settings not found, the MQTT client's analytics still go out"
        }
    }
}

/**
 * The Pigeon logger's address builder: the one static (String, boolean) String method holding
 * both endpoint paths, `https://<host>/logging_client_events` or `https://<host>/pigeon_nest`.
 * X.4bp->A00 on 450.
 */
private val threadsAnalyticsPigeonAddress: FindMethodFunc = findMethodDirect {
    findMethod {
        matcher {
            strings("/pigeon_nest", "/logging_client_events")
            parameters("Ljava/lang/String;", "Z")
            returns("Ljava/lang/String;")
        }
    }.filter { (it.accessFlags and DexAccessFlags.STATIC) != 0 }
        .singleOrNull()
        ?: error("expected one static (String, boolean) String method building the Pigeon logger's address")
}

/**
 * Every method that answers Meta's default event log address as it is. On 450: the two
 * providers X.PoA->get and X.blm->get. The MQTT constructor also contains the
 * literal and is handled separately.
 */
internal val threadsAnalyticsDefaultAddressAnswers: FindMethodListFunc = findMethodListDirect {
    findMethod {
        matcher {
            strings(THREADS_ANALYTICS_LOGGING_URL)
        }
    }.filter { it.isMethod && (it.returnTypeName == "java.lang.String" || it.returnTypeName == "java.lang.Object") }
}

/**
 * The MQTT client's settings constructor: the one (JSONObject) constructor reading the
 * "analytics_endpoint" key with the default event log address as its fallback.
 * X.MeH-><init> on 450.
 */
private val threadsAnalyticsMqttSettings: FindMethodFunc = findMethodDirect {
    findMethod {
        matcher {
            parameters("Lorg/json/JSONObject;")
            strings(THREADS_ANALYTICS_MQTT_ENDPOINT_KEY, THREADS_ANALYTICS_LOGGING_URL)
        }
    }.filter { it.paramTypes.size == 1 }
        .singleOrNull()
        ?: error("expected one (JSONObject) constructor reading analytics_endpoint")
}

/** Threads version the anchors below were verified against. */
private const val THREADS_SUPPORTED_VERSION = "450.0.0.51.78"

/** Where refused uploads go instead: this phone, on a port nothing listens on (Analytics.NOWHERE). */
private const val THREADS_ANALYTICS_NOWHERE = "https://127.0.0.1:1/"

/** Where Meta's apps post their event logs when nothing else says where. */
private const val THREADS_ANALYTICS_LOGGING_URL = "https://graph.facebook.com/logging_client_events"

/** The MQTT client's settings key whose value is the address its own analytics go to. */
private const val THREADS_ANALYTICS_MQTT_ENDPOINT_KEY = "analytics_endpoint"

/** The settings object's field the analytics endpoint is stored in (X.MeH.A0S on 450). */
private const val THREADS_ANALYTICS_MQTT_ENDPOINT_FIELD = "A0S"

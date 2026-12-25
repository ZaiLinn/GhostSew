// Adapted from SysAdminDoc/HushGram (GPL-3.0):
// patches/src/main/kotlin/app/morphe/patches/instagram/misc/adid/RemoveAdIdPatch.kt.
//
// Runtime-hook port for NexAlloy. The build-time patch edited AndroidManifest.xml, taking out the
// AD_ID, ACCESS_ADSERVICES_AD_ID and ACCESS_ADSERVICES_ATTRIBUTION permission requests, so Google
// Play services answered Instagram's advertising-ID reads with a string of zeros and Android's ad
// services refused its one attribution registration. A runtime hook cannot change an installed
// app's manifest, so this port gets the same two effects at the sources Instagram reads them:
//
//  - the one ad-id reader Instagram runs (the method that reflectively asks
//    com.google.android.gms.ads.identifier.AdvertisingIdClient for getAdvertisingIdInfo, falls back
//    to talking to the GMS service itself, and also reads the Facebook app's attribution provider)
//    has its answer rewritten: the advertising-id string becomes the zeros GMS answers without the
//    permission, and limit tracking turns on. That covers every path the reader takes, not only the
//    reflection one the manifest change touched;
//  - Android's own MeasurementManager never registers a source or trigger while the patch is on,
//    which is what the attribution refusal amounted to.
package io.github.nexalloy.revanced.instagram

import app.morphe.extension.shared.Logger
import io.github.nexalloy.hookMethod
import io.github.nexalloy.morphe.findFieldListDirect
import io.github.nexalloy.morphe.findMethodDirect
import io.github.nexalloy.morphe.findMethodListDirect
import io.github.nexalloy.morphe.strings
import io.github.nexalloy.patch
import java.lang.reflect.Method
import org.luckypray.dexkit.DexAccessFlags
import org.luckypray.dexkit.result.FieldData

/**
 * Stops Instagram from reading your phone's advertising ID, which ad companies use to follow you
 * between apps, and from registering ad attribution with Android's ad services. Instagram reads
 * a string of zeros instead, and limit tracking is on.
 *
 * The build-time original worked by removing the manifest's permission requests and shipped in the
 * default selection with no switch; this port is a pure switch with no UI, on when the patch is
 * (fixed default). Its zeros answer and limit tracking are the fixed defaults GMS gives an app
 * without the AD_ID permission.
 */
val InstagramRemoveAdvertisingId = patch(
    name = "Remove the advertising ID",
    description = "Stops Instagram from reading your phone's advertising ID, which ad companies use to " +
        "follow you between apps. Instagram gets a string of zeros instead, and Android's ad " +
        "attribution registrations never run.",
    use = false,
) {
    // 1. The ad-id reader: rewrite whatever it answered.
    runCatching {
        val reader = ::removeAdIdReader.memberOrNull as? Method
        val fields = ::removeAdIdReaderFields.fieldList
        val idField = fields.firstOrNull { it.type == String::class.java }
        val limitField = fields.firstOrNull { it.type == Boolean::class.javaPrimitiveType }
        if (reader == null || idField == null || limitField == null) {
            Logger.printException { "NexAlloy IG remove ad id: reader or its fields not found, the id is read as before" }
            return@runCatching
        }
        idField.isAccessible = true
        limitField.isAccessible = true
        reader.hookMethod {
            after { param ->
                try {
                    val info = param.result ?: return@after
                    idField.set(info, AD_ID_ZEROS)
                    limitField.setBoolean(info, true)
                } catch (e: Exception) {
                    Logger.printException({ "NexAlloy IG remove ad id: rewriting the id failed" }, e)
                }
            }
        }
        Logger.printInfo { "NexAlloy IG remove ad id: the reader answers zeros with limit tracking on" }
    }.onFailure { Logger.printException { "NexAlloy IG remove ad id: reader half not installed" } }

    // 1b. The second ad-id chain: GMS's AdvertisingIdClient.A00() returns AdvertisingIdClient$Info,
    // and Instagram's background fetcher (X.0kj4.A00 on 457, called from X.0zlP.run) invokes it
    // directly without going through removeAdIdReader. Hook both GMS's own getter and any external
    // method that calls it and returns the same Info type; rewrite the Info's id and limit fields.
    runCatching {
        val infoMethods = runCatching { ::removeAdIdGmsMethods.dexMethodList }.getOrDefault(emptyList())
            .mapNotNull { runCatching { it.toMethod() }.getOrNull() }
            .filter { !java.lang.reflect.Modifier.isAbstract(it.modifiers) }
        if (infoMethods.isEmpty()) {
            Logger.printException { "NexAlloy IG remove ad id: second ad-id chain methods not found" }
        } else {
            for (m in infoMethods) m.isAccessible = true
            for (m in infoMethods) {
                m.hookMethod {
                    after { param ->
                        try {
                            val info = param.result ?: return@after
                            rewriteGmsAdInfo(info)
                        } catch (e: Exception) {
                            Logger.printException({ "NexAlloy IG remove ad id: rewriting GMS Info failed" }, e)
                        }
                    }
                }
            }
            Logger.printInfo { "NexAlloy IG remove ad id: hooked ${infoMethods.size} direct GMS ad-id method(s)" }
        }
    }.onFailure { t ->
        Logger.printException({ "NexAlloy IG remove ad id: second ad-id chain not installed" }, t)
    }

    // 2. Android's own attribution: registrations never run. The framework class only exists from
    //    Android 12 on; without it there was nothing to register with anyway.
    runCatching {
        val manager = Class.forName(AD_ATTRIBUTION_MANAGER, false, classLoader)
        var hooked = 0
        for (method in manager.declaredMethods) {
            if (!method.name.startsWith("register")) continue
            method.isAccessible = true
            method.hookMethod {
                before { param ->
                    notifyAdAttributionError(param.args)
                    param.result = null
                }
            }
            hooked++
        }
        if (hooked == 0) {
            Logger.printInfo { "NexAlloy IG remove ad id: ad services register nothing to hold back" }
        } else {
            Logger.printInfo { "NexAlloy IG remove ad id: holding back $hooked ad attribution registration(s)" }
        }
    }.onFailure {
        Logger.printInfo { "NexAlloy IG remove ad id: no ad services MeasurementManager on this Android, attribution half skipped" }
    }
}

/**
 * The zeros Google Play services answers an app that targets Android 13 or later without the AD_ID
 * permission — the fixed default this patch answers with. Limit tracking on is the other half of
 * that answer.
 */
private const val AD_ID_ZEROS = "00000000-0000-0000-0000-000000000000"

/** Android's own attribution manager, the framework class the manifest's removal refused. */
private const val AD_ATTRIBUTION_MANAGER = "android.adservices.measurement.MeasurementManager"
private const val GMS_AD_CLIENT = "com.google.android.gms.ads.identifier.AdvertisingIdClient"
private const val GMS_AD_INFO = "com.google.android.gms.ads.identifier.AdvertisingIdClient\$Info"

@Volatile
private var gmsInfoIdField: java.lang.reflect.Field? = null

@Volatile
private var gmsInfoLimitField: java.lang.reflect.Field? = null

/** AdvertisingIdClient$Info has exactly one String field (id) and one boolean field (limit tracking). */
private fun rewriteGmsAdInfo(info: Any) {
    val cls = info.javaClass
    if (gmsInfoIdField == null) {
        val fields = cls.declaredFields.filter { !java.lang.reflect.Modifier.isStatic(it.modifiers) }
        val idF = fields.singleOrNull { it.type == String::class.java }?.apply { isAccessible = true }
        val limitF = fields.singleOrNull { it.type == Boolean::class.javaPrimitiveType }?.apply { isAccessible = true }
        if (idF != null) gmsInfoIdField = idF
        if (limitF != null) gmsInfoLimitField = limitF
    }
    gmsInfoIdField?.set(info, AD_ID_ZEROS)
    gmsInfoLimitField?.setBoolean(info, true)
}

/** Calls the registration callback's onError so callers blocked from registering do not hang waiting. */
private fun notifyAdAttributionError(args: Array<Any?>?) {
    if (args == null) return
    for (arg in args) {
        if (arg == null) continue
        val onError = arg.javaClass.methods.firstOrNull {
            it.name == "onError" && it.parameterCount == 1 &&
                Throwable::class.java.isAssignableFrom(it.parameterTypes[0])
        } ?: continue
        try {
            onError.invoke(arg, SecurityException("Ad attribution disabled"))
            return
        } catch (_: Throwable) {
            // Try the next candidate callback argument.
        }
    }
}

/**
 * Instagram's one ad-id reader: the only method that loads both the GMS advertising ID class's
 * name and the getter it asks for, taking a Context (X.C0pdN.A00 on 457.0.0.55.73). Every path it
 * takes — the reflective GMS call, its direct service fallback, the Facebook app's attribution
 * provider — ends in the one answer it hands back, which the hook rewrites.
 */
private val removeAdIdReader = findMethodDirect {
    findMethod {
        matcher {
            strings("com.google.android.gms.ads.identifier.AdvertisingIdClient", "getAdvertisingIdInfo")
        }
    }.filter { method ->
        method.paramTypes.size == 1 && method.paramTypes[0].descriptor == "Landroid/content/Context;" &&
            (method.accessFlags and DexAccessFlags.STATIC) != 0
    }.singleOrNull()
        ?: error("expected one ad id reader asking AdvertisingIdClient for getAdvertisingIdInfo")
}

/**
 * The reader's answer's own fields: the advertising-id string, stored right after the reader
 * reflectively looks up getId, and the limit-tracking flag, stored right after it looks up
 * isLimitAdTrackingEnabled (A01 and A03 of the answer on 457).
 */
private val removeAdIdReaderFields = findFieldListDirect {
    val reader = removeAdIdReader()
    val code = reader.instructions

    fun storedAfter(marker: String, want: String): FieldData? {
        val at = code.indexOfFirst { it.string == marker }
        if (at < 0) return null
        for (index in at + 1 until minOf(at + FIELD_WALK_LIMIT, code.size)) {
            val field = code[index].fieldRef ?: continue
            if (field.declaredClassName != reader.className) continue
            if (field.type.descriptor == want) return field
        }
        return null
    }

    val id = storedAfter("getId", "Ljava/lang/String;")
        ?: error("the ad id reader never keeps a string after looking up getId")
    val limit = storedAfter("isLimitAdTrackingEnabled", "Z")
        ?: error("the ad id reader never keeps a flag after looking up isLimitAdTrackingEnabled")
    listOf(id, limit)
}

/** How far past a reflected lookup the hook walks for the field the reader keeps it in. */
private const val FIELD_WALK_LIMIT = 120

/**
 * GMS AdvertisingIdClient's own no-arg instance getter returning AdvertisingIdClient$Info,
 * plus every external method that calls it and returns the same Info type. In 457.0.0.55.73
 * this resolves AdvertisingIdClient.A00() and X.0kj4.A00 (called by X.0zlP.run); in 459 it
 * resolves the same structure without hard-coding the obfuscated class names.
 */
internal val removeAdIdGmsMethods = findMethodListDirect {
    val gmsGetters = findMethod {
        matcher {
            declaredClass(GMS_AD_CLIENT)
            paramCount(0)
            returnType(GMS_AD_INFO)
        }
    }.filter { (it.accessFlags and DexAccessFlags.STATIC) == 0 }
    val out = LinkedHashMap<String, org.luckypray.dexkit.result.MethodData>()
    for (gms in gmsGetters) {
        out[gms.descriptor] = gms
        for (caller in gms.callers) {
            if (caller.className == GMS_AD_CLIENT) continue
            if (caller.returnTypeName != GMS_AD_INFO) continue
            if ((caller.accessFlags and DexAccessFlags.ABSTRACT) != 0) continue
            out[caller.descriptor] = caller
        }
    }
    out.values.toList()
}

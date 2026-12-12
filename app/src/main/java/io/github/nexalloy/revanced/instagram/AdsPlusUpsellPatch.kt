// Adapted from SysAdminDoc/HushGram (GPL-3.0):
// patches/src/main/kotlin/app/morphe/patches/instagram/ads/plus/HidePlusUpsellPatch.kt,
// with the matching extension helper
// extensions/instagram/src/main/java/app/hushgram/extension/instagram/ads/PlusUpsell.java.
//
// Runtime-hook port for NexAlloy: the build-time patch passed every answer of Instagram's Plus
// offer check through a filter that says no, and made Meta's newer offer builder hand back no
// offer from its first instruction. Here the check runs as it does and an after-hook answers
// false over it (keeping its side effects, the way the return filter did), and the builder is
// skipped by a before-hook that answers no offer, before it logs that the offer was seen. Both
// targets resolve through string literals and call shapes; no obfuscated name is hard-coded,
// and a target that stops resolving fails closed with a log, taking only its own half with it.
// Pure switch with no UI: on when the patch is (fixed default, off), where the build-time
// original started off in HushGram's settings.
package io.github.nexalloy.revanced.instagram

import app.morphe.extension.shared.Logger
import io.github.nexalloy.hookMethod
import io.github.nexalloy.morphe.findMethodDirect
import io.github.nexalloy.morphe.strings
import io.github.nexalloy.patch
import java.lang.reflect.Method
import org.luckypray.dexkit.DexAccessFlags

/**
 * Takes Instagram's offers to try Plus out of chats, stories and menus. Nothing that comes with
 * Plus is turned on; what a subscriber has is read elsewhere, before the offer is asked about.
 *
 * Two hooks, the runtime translation of the build-time patch's injections:
 *  - the offer check, which every spot on an account Instagram still decides for itself asks
 *    (the card and "See preview" row on a held chat, the story menu's row, the viewer list's
 *    diamond), now answers no after it runs, so each spot shows nothing of Plus;
 *  - Meta's newer offer builder, which the accounts on that path draw their card from without
 *    ever reaching the check, now answers no offer without building one, and every spot treats
 *    no offer as nothing to show.
 *
 * Instagram 457.0.0.55.73 only; every binding was verified against that build, so anything
 * else skips whole, logged.
 */
val InstagramHidePlusPrompts = patch(
    name = "Hide Instagram Plus prompts",
    description = "Takes Instagram's offers to try Plus out of chats, stories and menus. " +
        "Nothing that comes with Plus is turned on. Instagram 457.0.0.55.73 only.",
    use = false,
) {
    val versionName = installedVersionName
    if (versionName != ADS_PLUS_SUPPORTED_VERSION) {
        Logger.printInfo {
            "NexAlloy IG plus upsell: unsupported Instagram version $versionName, skipping"
        }
        return@patch
    }

    // --- 1. the offer check ---
    runCatching {
        val check = ::adsPlusOfferCheck.memberOrNull as? Method
        if (check == null) {
            Logger.printException {
                "NexAlloy IG plus upsell: offer check not found, spots keep Instagram's answers"
            }
        } else {
            check.hookMethod { after { param -> param.result = false } }
            Logger.printInfo { "NexAlloy IG plus upsell: every offer check now answers no" }
        }
    }.onFailure { Logger.printException { "NexAlloy IG plus upsell: offer check half not installed" } }

    // --- 2. Meta's newer offer builder ---
    runCatching {
        val builder = ::adsPlusOfferBuilder.memberOrNull as? Method
        if (builder == null) {
            Logger.printException {
                "NexAlloy IG plus upsell: offer builder not found, Meta-path spots keep their cards"
            }
        } else {
            builder.hookMethod { before { param -> param.result = null } }
            Logger.printInfo { "NexAlloy IG plus upsell: the offer builder now answers no offer" }
        }
    }.onFailure { Logger.printException { "NexAlloy IG plus upsell: offer builder half not installed" } }
}

/** Instagram release every binding of this patch was verified against. */
private const val ADS_PLUS_SUPPORTED_VERSION = "457.0.0.55.73"

/** What the offer check logs when it decides a spot, held by no other method of 457. */
private const val ADS_PLUS_DECISION = "eligibility_decision"

/** What the offer check logs when Meta's server couldn't say, the second thing that picks it out. */
private const val ADS_PLUS_SERVER_UNAVAILABLE = "server_unavailable"

/** The session the offer check is asked about, its first parameter. */
private const val ADS_PLUS_USER_SESSION = "com.instagram.common.session.UserSession"

/** The query Meta's offer resolver fetches offers with, loaded only around that resolver. */
private const val ADS_PLUS_FETCH = "MetaSubsEntrypointExperienceBatchQuery"

/** The cached offer the resolver builds a Plus card's offer from, a parameter of that builder. */
private const val ADS_PLUS_SNAPSHOT =
    "Lcom/meta/foa/subs/entrypointexperience/MetaSubsEntrypointExperienceSnapshot;"

/**
 * Instagram's Plus offer check (X.C07vc.A02 on 457): the one static method loading both of its
 * log keys that takes the session first and answers a boolean. The build-time patch passed
 * every answer through a filter that said no while the switch was on; the after-hook answers
 * false over the check's own answer, after it ran and kept its side effects, the same way.
 */
private val adsPlusOfferCheck = findMethodDirect {
    findMethod {
        matcher { strings(ADS_PLUS_DECISION, ADS_PLUS_SERVER_UNAVAILABLE) }
    }.filter { method ->
        (method.accessFlags and DexAccessFlags.STATIC) != 0 &&
            method.returnType?.descriptor == "Z" &&
            method.paramTypeNames.firstOrNull() == ADS_PLUS_USER_SESSION
    }.singleOrNull() ?: error("expected one Plus offer check loading its decision and its server_unavailable")
}

/**
 * Where Meta's newer Plus offer is built (MetaSubsEntrypointExperienceResolver.A00 on 457): the
 * one static method of the classes holding the batch query that takes a cached snapshot and
 * answers the offer a spot draws its Plus card and "See preview" row from. Both the cached and
 * the freshly fetched offer come through here, and every spot treats no offer as nothing to
 * show. The build-time patch made it hand back no offer from its first instruction; the
 * before-hook skips it the same way, before it logs that the offer was seen.
 */
private val adsPlusOfferBuilder = findMethodDirect {
    val holders = findMethod { matcher { strings(ADS_PLUS_FETCH) } }
        .mapNotNull { it.declaredClass }
        .distinctBy { it.descriptor }
    holders.flatMap { holder -> holder.methods }.filter { method ->
        (method.accessFlags and DexAccessFlags.STATIC) != 0 &&
            method.returnType?.descriptor?.startsWith("L") == true &&
            method.returnType?.descriptor != "Ljava/lang/Object;" &&
            method.paramTypes.any { it.descriptor == ADS_PLUS_SNAPSHOT }
    }.singleOrNull() ?: error("expected one Plus offer builder taking a snapshot beside the batch query")
}

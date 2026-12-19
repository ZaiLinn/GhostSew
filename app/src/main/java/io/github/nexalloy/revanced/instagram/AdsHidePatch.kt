// Adapted from SysAdminDoc/HushGram (GPL-3.0):
// patches/src/main/kotlin/app/morphe/patches/instagram/ads/HideAdsPatch.kt,
// patches/src/main/kotlin/app/morphe/patches/instagram/ads/Fingerprints.kt,
// patches/src/main/kotlin/app/morphe/patches/instagram/ads/SponsoredPosts.kt,
// patches/src/main/kotlin/app/morphe/patches/instagram/ads/CommentAds.kt,
// patches/src/main/kotlin/app/morphe/patches/instagram/feed/FeedItems.kt
// (findFeedItemHelper / filterParsedFeedItems) and feed/suggested/HideSuggestedPostsPatch.kt
// (itemPost), with the matching extension helpers
// extensions/instagram/src/main/java/app/hushgram/extension/instagram/ads/Ads.java and
// extensions/instagram/src/main/java/app/hushgram/extension/instagram/feed/FeedItemKinds.java.
//
// Runtime-hook port for NexAlloy: the build-time patch injected a false answer first thing in
// Instagram's own ad insert, a filter at every return of the feed item parse helper, and the
// extension's answer into every write of the comments sheet's comment-ads flag and its two card
// types. Here the insert is skipped by a before-hook that answers false, the parse helper's
// sponsored items and ad pivots are dropped by an after-hook that nulls its answer, and the
// field writes are replaced by after-hooks on the methods that write them (on 457 the comments
// sheet's settings data class has one constructor, its only writer). The 459 feed model uses a version-specific
// field checked against the static Media factory. The build-time patch's emptiedPageHeader dependency is a separate patch and is
// not ported here; its "on by default" switch becomes this module's fixed default (off).
package io.github.nexalloy.revanced.instagram

import app.morphe.extension.shared.Logger
import io.github.nexalloy.hookMethod
import io.github.nexalloy.revanced.meta.ads.HideAds
import io.github.nexalloy.morphe.Opcode
import io.github.nexalloy.morphe.findFieldDirect
import io.github.nexalloy.morphe.findFieldListDirect
import io.github.nexalloy.morphe.findMethodDirect
import io.github.nexalloy.morphe.findMethodListDirect
import io.github.nexalloy.morphe.opcodeEnum
import io.github.nexalloy.morphe.strings
import io.github.nexalloy.morphe.writeRegister
import io.github.nexalloy.patch
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import org.luckypray.dexkit.DexAccessFlags
import org.luckypray.dexkit.DexKitBridge
import org.luckypray.dexkit.result.FieldData
import org.luckypray.dexkit.result.InstructionData
import org.luckypray.dexkit.result.MethodData

/**
 * Hides sponsored posts, reels, stories and the ad in comments, and leaves no gap where an ad
 * would have been. The runtime hooks cover these paths:
 *
 *  - Instagram's own ad insert answers that nothing went in, so the item isn't shown and no gap
 *    is left where it would have been;
 *  - the Reels data source drops explicit ad rows on append and granular insertion;
 *  - every feed item the parse helper reads — Home's pages (Following and Older Posts are pages
 *    of Home's response too), Explore's chain of posts, the contextual and shop ad responses —
 *    goes out with its sponsored posts (a post carrying Instagram's ad details, the "injected"
 *    key its own sponsored check reads) and its two rows of ads (the item kinds Instagram gives
 *    only its ad pivots); the helper's callers skip a null answer the way they skip one that
 *    didn't parse, as the build-time filter relied on;
 *  - the comments sheet's settings come built with their comment-ads flag false, so the sheet
 *    never fetches its ad and none shows among the comments; settings saved into and restored
 *    from a Bundle go through the same writer, so they carry the answer too;
 *  - the same settings' ad card types come null, the type of a sheet with no card above the
 *    comments, so the comments open on their own.
 *
 * Opt-in on the two reviewed Instagram releases.
 */
val InstagramHideAds = patch(
    name = "Hide ads in feed and comments",
    description = "Hides sponsored posts, reels, stories and the ad in comments, and leaves " +
        "no gap where an ad would have been. Instagram 457 and 459.",
    use = false,
    supportedVersions = instagramVersions,
) {
    // --- 1. Instagram's own ad insert ---
    // Both switches resolve the same insert method on 457 and 459. PatchExecutor
    // runs a shared dependency once even if the basic switch is already enabled.
    runCatching { dependsOn(HideAds) }.recoverCatching {
        val injector = ::adsHideFeedInjector.memberOrNull ?: error("Missing ad insert")
        injector.hookMethod { before { param -> param.result = false } }
    }.onFailure { Logger.printException({ "Instagram ad insert hook failed" }, it) }

    // The server can also supply ad cards inside a page. Filter at the two list
    // boundaries so individual item constructors still return valid objects.
    for (target in listOf(::seenReelsDataSourceAdd, ::seenReelsDataSourceInsert)) {
        runCatching {
            val method = target.memberOrNull as? Method ?: error("Missing ${target.name}")
            val index = method.parameterTypes.indexOf(List::class.java)
            check(index >= 0)
            method.hookMethod {
                before { param ->
                    val items = param.args[index] as? List<*> ?: return@before
                    val filtered = withoutReelsAds(items) ?: return@before
                    if (filtered.isEmpty() && method.returnType == Void.TYPE) {
                        param.result = null
                    } else {
                        param.args[index] = filtered
                    }
                }
            }
        }.onFailure { Logger.printException({ "Instagram Reels ad filter failed for ${target.name}" }, it) }
    }

    runCatching {
        val helper = ::adsHideFeedItemHelper.memberOrNull as? Method
        val adDetails = ::adsHideMediaAdDetailsGetter.memberOrNull as? Method
        val post = ::adsHideFeedItemPost.field
        if (helper == null || adDetails == null) {
            Logger.printException {
                "NexAlloy IG hide ads: the feed item's parser targets not found, ads inside a page stay"
            }
        } else {
            // The build-time requireOneKindField: one of the item's enum types names both ad
            // pivots, and none of the others names any, so reading the kind by constant name
            // can't mistake another enum for it.
            val kinds = helper.returnType.declaredFields
                .filter { !Modifier.isStatic(it.modifiers) && it.type.isEnum }
                .onEach { it.isAccessible = true }
            val holders = kinds.map { it.type }.distinct().map { type ->
                type to ADS_HIDE_UNITS.filter { name ->
                    type.enumConstants?.any { constant -> (constant as? Enum<*>)?.name == name } == true
                }
            }.filter { it.second.isNotEmpty() }
            if (holders.size != 1 || holders.single().second != ADS_HIDE_UNITS) {
                Logger.printException {
                    "NexAlloy IG hide ads: the feed item's ad kinds unreadable ($holders), ads inside a page stay"
                }
            } else {
                post.isAccessible = true
                adDetails.isAccessible = true
                AdsHideFeedItems.postField = post
                AdsHideFeedItems.adDetailsGetter = adDetails
                AdsHideFeedItems.kindFields = kinds
                helper.hookMethod {
                    after { param ->
                        try {
                            val item = param.result ?: return@after
                            if (AdsHideFeedItems.goes(item)) param.result = null
                        } catch (e: Exception) {
                            Logger.printException({ "NexAlloy IG hide ads: reading a feed item failed" }, e)
                        }
                    }
                }
                Logger.printInfo { "NexAlloy IG hide ads: sponsored posts and ad pivots now leave their pages" }
            }
        }
    }.onFailure { Logger.printException { "NexAlloy IG hide ads: feed page half not installed" } }

    // --- 3. the ad among a post's comments ---
    runCatching {
        val flag = ::adsHideCommentAdsFlag.field
        val writers = ::adsHideCommentAdsFlagWriters.dexMethodList
            .map { runCatching { it.toMember() }.getOrNull() }
            .filterNotNull()
        if (writers.isEmpty()) {
            Logger.printException {
                "NexAlloy IG hide ads: the comments sheet's ad flag is never written, its ad stays"
            }
        } else {
            flag.isAccessible = true
            var hooked = 0
            for (writer in writers) {
                if (writer is Method && Modifier.isStatic(writer.modifiers)) continue
                writer.hookMethod {
                    after { param ->
                        try {
                            flag.set(param.thisObject, false)
                        } catch (e: Exception) {
                            Logger.printException({ "NexAlloy IG hide ads: turning the comments sheet's ad off failed" }, e)
                        }
                    }
                }
                hooked++
            }
            if (hooked == 0) {
                Logger.printException {
                    "NexAlloy IG hide ads: only static writers of the comments sheet's ad flag, its ad stays"
                }
            } else {
                if (writers.size > hooked) {
                    Logger.printInfo {
                        "NexAlloy IG hide ads: ${writers.size - hooked} static writer(s) of the ad flag left alone"
                    }
                }
                Logger.printInfo { "NexAlloy IG hide ads: the comments sheet's ad now comes turned off ($hooked writer(s))" }
            }
        }
    }.onFailure { Logger.printException { "NexAlloy IG hide ads: comments ad half not installed" } }

    // --- 4. the card above a post's comments ---
    runCatching {
        val cards = ::adsHideCommentCardFields.fieldList
        val writers = ::adsHideCommentCardWriters.dexMethodList
            .map { runCatching { it.toMember() }.getOrNull() }
            .filterNotNull()
        if (writers.isEmpty()) {
            Logger.printException {
                "NexAlloy IG hide ads: the comments sheet's card types are never written, its card stays"
            }
        } else {
            cards.forEach { it.isAccessible = true }
            var hooked = 0
            for (writer in writers) {
                if (writer is Method && Modifier.isStatic(writer.modifiers)) continue
                writer.hookMethod {
                    after { param ->
                        try {
                            for (card in cards) card.set(param.thisObject, null)
                        } catch (e: Exception) {
                            Logger.printException({ "NexAlloy IG hide ads: taking the card off the comments failed" }, e)
                        }
                    }
                }
                hooked++
            }
            if (hooked == 0) {
                Logger.printException {
                    "NexAlloy IG hide ads: only static writers of the comments sheet's card types, its card stays"
                }
            } else {
                if (writers.size > hooked) {
                    Logger.printInfo {
                        "NexAlloy IG hide ads: ${writers.size - hooked} static writer(s) of the card types left alone"
                    }
                }
                Logger.printInfo { "NexAlloy IG hide ads: the card now comes off the top of the comments ($hooked writer(s))" }
            }
        }
    }.onFailure { Logger.printException { "NexAlloy IG hide ads: comments card half not installed" } }
}

/** The model of a feed item's post, a name Instagram keeps. */
private const val ADS_HIDE_MEDIA_CLASS = "com.instagram.feed.media.Media"

/** The unit a post, a suggested post or an ad all come in, the key of the feed item serializer. */
private const val ADS_HIDE_MEDIA_OR_AD = "media_or_ad"

/** The JSON key of a post's ad details, which a sponsored post carries and no other post does. */
private const val ADS_HIDE_AD_DETAILS = "injected"

/**
 * The feed item kinds Instagram gives only its rows of ads: the row a contextual ad response
 * fills, and the post carrying "multi_ads_info" with a row of other posts. The item's kind
 * enum has to name both (checked when the patch installs, the way requireOneKindField did).
 */
private val ADS_HIDE_UNITS = listOf("INTENT_AWARE_AD_PIVOT", "STAND_ALONE_MULTI_AD_PIVOT")

/** The writes of a boolean into a Bundle, either spelling of it. */
private const val ADS_HIDE_PUT_BOOLEAN = "->putBoolean(Ljava/lang/String;Z)V"

/** The writes of a String into a Bundle, either spelling of it. */
private const val ADS_HIDE_PUT_STRING = "->putString(Ljava/lang/String;Ljava/lang/String;)V"

/** The register moves a value flows through, for following one back once. */
private val ADS_HIDE_MOVES = setOf(
    Opcode.MOVE, Opcode.MOVE_FROM16, Opcode.MOVE_16,
    Opcode.MOVE_OBJECT, Opcode.MOVE_OBJECT_FROM16, Opcode.MOVE_OBJECT_16,
)

// --- string-driven fingerprints, all verified against 457.0.0.55.73 ---

/**
 * Instagram's own ad insert (X.C06jF.A02 on 457): the one static method of three arguments
 * answering a boolean that holds both of its debug map's keys. The build-time patch guarded the
 * same method first thing; the before-hook answers false first thing the same way, so the
 * insert answers that nothing went in and no gap is left where the item would have been.
 */
private val adsHideFeedInjector = findMethodDirect {
    findMethod {
        matcher {
            strings("cross_surface_duplicate_ad", "Is ad pod")
            paramCount(3)
            returnType("boolean")
        }
    }.filter { (it.accessFlags and DexAccessFlags.STATIC) != 0 }
        .singleOrNull()
        ?: error("expected one static ad insert of three arguments answering a boolean")
}

/**
 * The field a feed item keeps its post in (X.C02AP.A0y on 457): the Media field the feed item
 * serializer reads when it writes the item's media_or_ad unit, cross-checked against the item's
 * own factory from a post, the build-time itemPost. On 457 the serializer (X.C02AQ.A01) is the
 * one method holding both unit keys that reads a Media field for that unit; the kind enum's own
 * initializer and the item parser hold the keys too but read no field, so the trace leaves them
 * out.
 */
private val adsHideFeedItemPost = findFieldDirect {
    val mediaType = if (isInstagram459) MEDIA_459 else ADS_HIDE_MEDIA_CLASS
    val post = if (isInstagram459) {
        getClassData("X.08rj")!!.fields.single { it.name == "A0z" && it.typeName == mediaType }
    } else findMethod { matcher { strings(ADS_HIDE_MEDIA_OR_AD, "clips_netego") } }
        .mapNotNull { adsHideMediaOrAdField(it) }
        .distinct()
        .singleOrNull()
        ?: error("expected one feed item serializer reading its media_or_ad post")
    val item = post.declaredClass ?: error("the feed item serializer reads its post off nothing")
    val factory = item.methods.filter { method ->
        (method.accessFlags and DexAccessFlags.STATIC) != 0 &&
            method.paramTypeNames == listOf(mediaType) &&
            method.returnType?.descriptor == item.descriptor
    }.singleOrNull() ?: error("expected one static factory of ${item.name} taking a post")
    val written = factory.instructions.mapNotNull { it.fieldRef }
        .filter { it.declaredClass?.descriptor == item.descriptor && it.typeName == mediaType }
        .distinct()
    if (written.singleOrNull()?.descriptor != post.descriptor) {
        error("the feed item's factory keeps its post in $written, not $post")
    }
    post
}

/**
 * The feed item parse helper (X.C02AP.A02 on 457): the item's one static single-argument method
 * that parses one from JSON, which every feed reading items goes through. The after-hook drops
 * the same items the build-time filter took out of its returns; a nulled answer reads as one
 * that didn't parse, which every caller skips.
 */
private val adsHideFeedItemHelper = findMethodDirect {
    val item = adsHideFeedItemPost().declaredClass
        ?: error("the feed item keeps its post off nothing")
    item.methods.filter { method ->
        (method.accessFlags and DexAccessFlags.STATIC) != 0 &&
            method.paramCount == 1 &&
            method.returnType?.descriptor == item.descriptor &&
            method.instructions.any { it.methodRef?.name == "parseFromJsonParser" }
    }.singleOrNull() ?: error("expected one parse helper of ${item.name}")
}

/**
 * Media's getter for its ad details (Media.A38 on 457): the one instance method taking nothing
 * and answering an object that loads the Java hash of "injected", the key Instagram's own
 * sponsored check reads, the way Instagram's models read a field from the tree the server sent.
 * The build-time patch found the same getter the same way; the tracking token read (String) and
 * the boolean checks of the same key fall out by their answers.
 */
private val adsHideMediaAdDetailsGetter = findMethodDirect {
    if (isInstagram459) return@findMethodDirect getClassData(MEDIA_459)!!.methods.single { it.name == "Bu7" }
    findMethod {
        matcher {
            declaredClass(ADS_HIDE_MEDIA_CLASS)
            paramCount(0)
            addUsingNumber(ADS_HIDE_AD_DETAILS.hashCode())
        }
    }.filter { method ->
        (method.accessFlags and DexAccessFlags.STATIC) == 0 &&
            method.returnType?.descriptor?.startsWith("L") == true &&
            method.returnType?.descriptor != "Ljava/lang/String;"
    }.singleOrNull() ?: error("expected one Media getter answering its ad details")
}

/**
 * The comments sheet's comment ads flag (X.C0M2A.A1G on 457): the one boolean field read into
 * the value of the putBoolean the sheet's settings write under "enable_comment_ads" when they
 * go into a Bundle — the server's name for the flag, which Instagram keeps. Found by the
 * build-time fieldsPutUnder walk, ported instruction for instruction.
 */
private val adsHideCommentAdsFlag = findFieldDirect {
    adsHideFieldsPutUnder("enable_comment_ads", Opcode.IGET_BOOLEAN, "boolean", ADS_HIDE_PUT_BOOLEAN)
        .singleOrNull() ?: error("expected one field behind the comments sheet's enable_comment_ads")
}

/**
 * The methods that write the comment ads flag (on 457 the settings data class's one
 * constructor). The build-time patch wrapped each write with the extension's answer; the
 * after-hooks rewrite the written instance instead, which no write of 457 escapes, and which a
 * static writer would (a runtime hook can't say which instance a static method wrote), so
 * static writers are left alone and logged.
 */
private val adsHideCommentAdsFlagWriters = findMethodListDirect {
    adsHideFieldWriters(adsHideCommentAdsFlag(), Opcode.IPUT_BOOLEAN)
}

/**
 * The comments sheet's two card types (X.C0M2A.A0O and A0h on 457): the String fields read into
 * the values of the putString calls under "ad_card_type" and "organic_card_type" — an ad's
 * in-app browser card, and the shop page a post links to — kept by one class. A null type is
 * what a sheet with no card above the comments has, and every reader checks for none.
 */
private val adsHideCommentCardFields = findFieldListDirect {
    val fields = listOf("ad_card_type", "organic_card_type").map { key ->
        adsHideFieldsPutUnder(key, Opcode.IGET_OBJECT, "java.lang.String", ADS_HIDE_PUT_STRING)
            .singleOrNull() ?: error("expected one field behind the comments sheet's $key")
    }
    val owners = fields.map { it.declaredClass?.descriptor }.distinct()
    if (owners.size != 1) error("the comments sheet's card types are kept in $owners")
    fields
}

/** The methods that write either card type (on 457 the same one constructor). */
private val adsHideCommentCardWriters = findMethodListDirect {
    adsHideCommentCardFields().flatMap { adsHideFieldWriters(it, Opcode.IPUT_OBJECT) }.distinct()
}

/**
 * The post field a feed item keeps, read by [serializer]: within the unit's stretch of the
 * serializer — from the media_or_ad key to the next key it loads — the Media field whose value
 * the unit's write takes, following the value's register back past the writer's add of the key.
 */
private fun adsHideMediaOrAdField(serializer: MethodData): FieldData? {
    val ins = serializer.instructions
    ins.forEachIndexed { at, instruction ->
        if (instruction.string != ADS_HIDE_MEDIA_OR_AD) return@forEachIndexed
        val keyRegister = instruction.registerOrNull(0) ?: return@forEachIndexed
        val limit = (at + 1 until ins.size).firstOrNull { ins[it].string != null } ?: ins.size
        for (call in at + 1 until limit) {
            if (ins[call].methodRef == null) continue
            val valueRegister = ins[call].registerOrNull(ins[call].registerCount - 1) ?: continue
            // The writer's add of the key takes the key's own register.
            if (valueRegister == keyRegister) continue
            val field = adsHideFieldRead(ins, call, valueRegister, Opcode.IGET_OBJECT, ADS_HIDE_MEDIA_CLASS)
            if (field != null) return field
        }
    }
    return null
}

/**
 * The fields read into the values of the [put] calls a key rides in, across every method
 * loading [key]: the key's register is the value's, the call is the first invoke after the key
 * is loaded, and the field is the read of [type] that wrote the value register within 8
 * instructions before the call, following a move once. The window and the move follow match the
 * build-time fieldsPutUnder; either spelling of the Bundle write counts, as it did there.
 */
private fun DexKitBridge.adsHideFieldsPutUnder(key: String, read: Opcode, type: String, put: String): List<FieldData> {
    val fields = linkedMapOf<String, FieldData>()
    for (writer in findMethod { matcher { strings(key) } }) {
        val ins = writer.instructions
        ins.forEachIndexed { at, instruction ->
            if (instruction.string != key) return@forEachIndexed
            val keyRegister = instruction.registerOrNull(0) ?: return@forEachIndexed
            val call = (at + 1 until ins.size).firstOrNull { ins[it].methodRef != null }
                ?: return@forEachIndexed
            val invoked = ins[call].methodRef ?: return@forEachIndexed
            if (!invoked.descriptor.endsWith(put)) return@forEachIndexed
            if (ins[call].registerOrNull(1) != keyRegister) return@forEachIndexed
            val valueRegister = ins[call].registerOrNull(2) ?: return@forEachIndexed
            val field = adsHideFieldRead(ins, call, valueRegister, read, type) ?: return@forEachIndexed
            fields[field.descriptor] = field
        }
    }
    return fields.values.toList()
}

/**
 * The methods of [field]'s own class that write it, the writes the build-time patch wrapped.
 */
private fun adsHideFieldWriters(field: FieldData, write: Opcode): List<MethodData> {
    val owner = field.declaredClass ?: return emptyList()
    return owner.methods.filter { method ->
        method.instructions.any { it.opcodeEnum == write && it.fieldRef?.descriptor == field.descriptor }
    }
}

/**
 * The field read into [register] just before the instruction at [at] in [ins]: the instruction
 * that wrote the register within 8 before it, following a move once, answering null for
 * anything but a read of [read] taking a field of [type].
 */
private fun adsHideFieldRead(
    ins: List<InstructionData>,
    at: Int,
    register: Int,
    read: Opcode,
    type: String,
): FieldData? {
    var wanted = register
    var moved = false
    for (i in at - 1 downTo maxOf(0, at - 8)) {
        val instruction = ins[i]
        val written = instruction.writeRegister ?: continue
        if (written != wanted) continue
        if (instruction.opcodeEnum == read) {
            val field = instruction.fieldRef ?: return null
            if (field.typeName != type) return null
            return field
        }
        if (!moved && instruction.opcodeEnum in ADS_HIDE_MOVES) {
            wanted = instruction.registerOrNull(1) ?: return null
            moved = true
            continue
        }
        return null
    }
    return null
}

/**
 * Reads a parsed feed item the way the extension stubs did: the item's kind against the two ad
 * pivots by constant name (FeedItemKinds.kindIn over its enum fields), and its post's ad
 * details (the sponsored stub). Never throws; anything unreadable answers false, leaving the
 * item in.
 */
private object AdsHideFeedItems {

    var postField: Field? = null
    var adDetailsGetter: Method? = null
    var kindFields: List<Field> = emptyList()

    /** Whether [item] is one Hide ads takes out of a feed's pages. */
    fun goes(item: Any): Boolean {
        for (kind in kindFields) {
            val value = runCatching { kind.get(item) }.getOrNull() as? Enum<*> ?: continue
            if (value.name in ADS_HIDE_UNITS) return true
        }
        val post = runCatching { postField?.get(item) }.getOrNull() ?: return false
        val getter = adDetailsGetter ?: return false
        return runCatching { getter.readIgField(post, ADS_HIDE_AD_DETAILS) != null }.getOrDefault(false)
    }
}

// These are the ad-only enum values in 457 and 459. AD_PREVIEW is a deliberate
// preview, and generic MIDCARD, survey and recommendation rows have other uses.
internal fun withoutReelsAds(items: List<*>): List<*>? {
    var kept: ArrayList<Any?>? = null
    items.forEachIndexed { index, item ->
        val kind = item?.let { runCatching { reelsItemKind(it) }.getOrNull() }
        val ad = kind == "AD" || kind == "MULTI_ADS" ||
            kind == "NETEGO_AD4AD" || kind == "NETEGO_AD4AD_CREATORS" ||
            kind == "NETEGO_AD4AD_ACQUISITION" ||
            (kind != null && kind.startsWith("AD_") && kind.endsWith("_CONSIDERATION_MIDCARD"))
        if (ad) {
            if (kept == null) kept = ArrayList(items.subList(0, index))
        } else {
            kept?.add(item)
        }
    }
    return kept
}

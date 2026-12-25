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
import io.github.nexalloy.morphe.AccessFlags
import io.github.nexalloy.morphe.accessFlags
import io.github.nexalloy.scopedHook
import java.util.Optional
import java.util.concurrent.ConcurrentHashMap
import de.robv.android.xposed.XC_MethodHook.MethodHookParam
import io.github.libxposed.api.XposedInterface
import io.github.nexalloy.ScopedHook

/**
 * AdsFeed: the feed / reels / stories ad and suggestion surface patches.
 * Consolidates 5 files into one so per-patch toggles stay identical while sharing
 * the same package helpers and IgAdScope scoped-hook plumbing.
 */

// ============================================================================
// From AdsHidePatch.kt
// ============================================================================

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
                    try {
                        val items = param.args[index] as? List<*> ?: return@before
                        val filtered = withoutReelsAds(items) ?: return@before
                        if (filtered.isEmpty() && method.returnType == Void.TYPE) {
                            param.result = null
                        } else {
                            param.args[index] = filtered
                        }
                    } catch (t: Throwable) {
                        Logger.printException({ "Instagram Reels ad filter failed for ${method.name}" }, t)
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
                // Only read the enum type that actually holds the ad-only constants, not
                // every unrelated enum field on the item class.
                AdsHideFeedItems.kindFields = kinds.filter { it.type == holders.single().first }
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
    }.onFailure { e -> Logger.printException({ "NexAlloy IG hide ads: feed page half not installed" }, e) }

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
    }.onFailure { e -> Logger.printException({ "NexAlloy IG hide ads: comments ad half not installed" }, e) }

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
    }.onFailure { e -> Logger.printException({ "NexAlloy IG hide ads: comments card half not installed" }, e) }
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
    val item = post.declaredClass
    val factory = item.methods.filter { method ->
        (method.accessFlags and DexAccessFlags.STATIC) != 0 &&
            method.paramTypeNames == listOf(mediaType) &&
            method.returnType?.descriptor == item.descriptor
    }.singleOrNull() ?: error("expected one static factory of ${item.name} taking a post")
    val written = factory.instructions.mapNotNull { it.fieldRef }
        .filter { it.declaredClass.descriptor == item.descriptor && it.typeName == mediaType }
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
    val owners = fields.map { it.declaredClass.descriptor }.distinct()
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
    val owner = field.declaredClass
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

// ============================================================================
// From AdsSuggestedPostsPatch.kt
// ============================================================================

/**
 * Leaves the suggested units out of every feed that reads its items through Instagram's feed item
 * parser: suggested accounts, shops, hashtags and lists, a single suggested post or reel, the
 * Threads units, the survey between posts, rows of story cards and the shopping rows. Posts from
 * accounts you follow stay, and every caller of the parse helper skips a null answer the way it
 * skips one that didn't parse, so answering null for a suggested unit takes it out.
 *
 * One pure switch, no UI: the six unit groups the build-time patch's filter read on six HushGram
 * switches all go together while this patch is on (fixed default). The kinds are compared by the
 * enum constant names Instagram's own JSON names them with, after an install-time check that
 * exactly one of the item's enum types names them all — the check the build-time patch ran before
 * writing anything, so a build where the item's enums moved keeps its suggestions rather than
 * dropping something else.
 */
val InstagramHideSuggestedPosts = patch(
    name = "Hide suggested posts",
    description = "Removes suggested accounts, shops, hashtags and lists, suggested posts and reels, " +
        "Threads units, in-feed surveys, rows of story cards and shopping rows from the feeds that read " +
        "their items through Instagram's feed item parser. Posts from accounts you follow stay.",
    use = false,
) {
    val helper = ::suggestedFeedItemParseHelper.memberOrNull as? Method
    if (helper == null) {
        Logger.printException {
            "NexAlloy IG suggested posts: feed item parse helper not found, suggested units stay"
        }
        return@patch
    }

    // The kinds are read off the item's enum fields by constant name, which only works while one
    // of the item's enum types names them all and none of the others names any — the same
    // requireOneKindField check the build-time patch ran before writing anything.
    val itemClass = helper.returnType
    val enumFields = try {
        itemClass.declaredFields
            .filter { field -> !Modifier.isStatic(field.modifiers) && field.type.isEnum }
            .onEach { it.isAccessible = true }
    } catch (e: Exception) {
        Logger.printException({ "NexAlloy IG suggested posts: reading the feed item's fields failed" }, e)
        emptyList()
    }
    val naming = enumFields.map { it.type }.distinct().map { type ->
        type to SUGGESTED_FEED_UNITS.filter { unit ->
            type.enumConstants?.any { constant -> (constant as? Enum<*>)?.name == unit } == true
        }
    }.filter { it.second.isNotEmpty() }
    if (naming.size != 1 || naming.single().second != SUGGESTED_FEED_UNITS) {
        Logger.printException {
            "NexAlloy IG suggested posts: expected one enum type of the feed item naming every " +
                "suggestion kind, found ${naming.map { "${it.first.name}: ${it.second}" }}, units stay"
        }
        return@patch
    }

    helper.hookMethod {
        after { param ->
            try {
                val item = param.result ?: return@after
                for (field in enumFields) {
                    val kind = (field.get(item) as? Enum<*>)?.name ?: continue
                    if (kind in suggestedFeedUnitNames) {
                        param.result = null
                        return@after
                    }
                }
            } catch (e: Exception) {
                Logger.printException({ "NexAlloy IG suggested posts: filtering a feed item failed" }, e)
            }
        }
    }
    Logger.printInfo { "NexAlloy IG suggested posts: filtering feed items at the parse helper" }
}

/**
 * The feed item kinds this filter takes out, by the enum constant names Instagram's own JSON names
 * them with (FeedSuggestions' ACCOUNT_UNITS, SUGGESTED_POST, THREADS_UNITS, SURVEY_UNITS,
 * STORY_UNITS and SHOPPING_UNITS).
 */
private val SUGGESTED_FEED_UNITS = listOf(
    "SUGGESTED_USERS", "SUGGESTED_TOP_ACCOUNTS", "SUGGESTED_PRODUCERS", "SUGGESTED_PRODUCERS_V2",
    "SUGGESTED_CLOSE_FRIENDS", "SUGGESTED_BUSINESSES", "SUGGESTED_SHOPS", "SUGGESTED_HASHTAGS",
    "SUGGESTED_SHAREABLE_LISTS", "FOLLOW_CHAIN_USERS", "TYA_SUGGESTIONS_IN_FEED_UNIT",
    "EXPLORE_STORY",
    "THREADS_IN_FEED_UNIT", "TIFU_IN_EXPLORE", "EOF_TIFU", "KICKSTART_FEED_UNIT",
    "COMMUNITIES_IN_FEED_UNIT", "SMSL_IN_FEED_UNIT", "LIVE_CHAT_IN_FEED_UNIT", "SPORT_GAME_IN_FEED_UNIT",
    "THREADS_IN_FEED_UNIT_MUSE", "VERTICALS_IN_FEED_UNIT",
    "FEED_SURVEY",
    "STORIES_NETEGO",
    "SHOPPING_RECOMMENDATION_UNIT", "PRODUCT_PIVOTS", "LIVE_SHOPPING_NETEGO",
)

/** The same names as a set, for the per-item check. */
private val suggestedFeedUnitNames = SUGGESTED_FEED_UNITS.toSet()

/** The kind of a row of suggested reels, the field that tells the feed item class from the rest. */
private const val CLIPS_NETEGO = "Lcom/instagram/api/schemas/ClipsNetego;"

// --- fingerprints, verified against 457.0.0.55.73 ---

/**
 * The parser that reads one feed item from Instagram's JSON: the one method holding both the
 * "media_or_ad" key of a post or ad and the "clips_netego" key of a row of suggested reels while
 * taking one parameter and answering the item as an Object (X.02AQ.unsafeParseFromJson on 457;
 * the enum naming the keys and the serializer of the same keys don't share its shape). The
 * build-time patch's FeedItemParserFingerprint found the same method by the same strings.
 */
private val suggestedFeedItemParser = findMethodDirect {
    findMethod {
        matcher {
            strings("media_or_ad", "clips_netego")
            paramCount(1)
            returnType("java.lang.Object")
        }
    }.single()
}

/**
 * The static helper every feed reading items calls to parse one: the one static one-parameter
 * method of the item class that hands its parameter to a parseFromJsonParser call and answers the
 * item (X.02AP.A02 on 457). The item class is the one class the parser makes with a ClipsNetego
 * field, read off the parser's new-instance instructions the same way the build-time patch's
 * findFeedItemHelper read them.
 */
private val suggestedFeedItemParseHelper = findMethodDirect {
    val itemTypes = suggestedFeedItemParser().instructions
        .filter { it.opcode == Opcode.NEW_INSTANCE.opCode }
        .mapNotNull { it.classRef }
        .filter { made -> made.fields.any { field -> field.typeSign == CLIPS_NETEGO } }
        .distinctBy { it.descriptor }
    val itemType = itemTypes.singleOrNull()
        ?: error("expected one class the feed item parser makes with a ClipsNetego field, found ${itemTypes.map { it.descriptor }}")
    findMethod {
        matcher {
            declaredClass(itemType.name)
            returnType(itemType.name)
            paramCount(1)
            accessFlags(AccessFlags.STATIC)
        }
    }.filter { candidate ->
        candidate.instructions.any { it.methodRef?.name == "parseFromJsonParser" }
    }.single()
}

// ============================================================================
// From AdsSuggestedStoriesPatch.kt
// ============================================================================

/**
 * Leaves stories from accounts you don't follow out of the row of stories at the top of Home.
 * Stories from accounts you follow, your own story and highlights stay, and the tray loads and
 * pages as before: only the suggested items are skipped, the way the tray parser skips one that
 * didn't parse.
 *
 * One pure switch, no UI: the suggested reel types are read off each tray item's enum fields by
 * constant name, the way the build-time patch's extension read them, and only while one of the
 * item's enum types names them all and no other names any — the same requireOneKindField check
 * the build-time patch ran before writing anything, run here on the first item of each class and
 * remembered, so a build where the item's enums moved keeps its suggested stories rather than
 * dropping something else.
 */
val InstagramHideSuggestedStories = patch(
    name = "Hide suggested stories",
    description = "Takes stories from accounts you don't follow out of the row of stories at the top " +
        "of Home. Stories from accounts you follow, your own story and highlights stay.",
    use = false,
) {
    val itemParse = ::trayItemParser.memberOrNull as? Method
    val trayParse = ::trayResponseParser.memberOrNull as? Method
    if (itemParse == null || trayParse == null) {
        Logger.printException {
            "NexAlloy IG suggested stories: tray parser not found, suggested stories stay"
        }
        return@patch
    }
    // The parser singleton's parse could be resolved onto an interface if a build moved it; an
    // abstract method can't be hooked, and its callers would go unfiltered.
    if (Modifier.isAbstract(itemParse.modifiers) || Modifier.isAbstract(trayParse.modifiers)) {
        Logger.printException {
            "NexAlloy IG suggested stories: a tray parse is abstract, suggested stories stay"
        }
        return@patch
    }

    // The kept interface every tray item implements, which the build-time patch checked of the
    // class its parser cast to; here it guards each answer at runtime instead.
    val trayItemInterface = try {
        Class.forName(TRAY_ITEM_INTERFACE, false, classLoader)
    } catch (e: Exception) {
        Logger.printException({ "NexAlloy IG suggested stories: no $TRAY_ITEM_INTERFACE, suggested stories stay" }, e)
        return@patch
    }

    val hooked = IgAdScope.after(listOf(trayParse), listOf(itemParse)) after@{ param ->
        try {
            val item = param.result ?: return@after
            if (!trayItemInterface.isInstance(item)) return@after
            if (trayItemIsSuggested(item)) param.result = null
        } catch (e: Exception) {
            Logger.printException({ "NexAlloy IG suggested stories: filtering a tray item failed" }, e)
        }
    }
    if (hooked == 0) {
        Logger.printInfo { "NexAlloy IG suggested stories: tray item parser could not be scoped, suggested stories stay" }
        return@patch
    }
    Logger.printInfo { "NexAlloy IG suggested stories: filtering tray items inside the tray response parser" }
}

/**
 * The reel types of a suggested tray item, by the enum constant names Instagram names them with
 * (StoriesTray's SUGGESTED set): an account to follow, its story, and a creator's story.
 */
private val SUGGESTED_TRAY_REELS = listOf("SUGGESTED_USER", "SUGGESTED_USER_REEL", "SUGGESTED_CREATOR_REEL")

/** The same names as a set, for the per-item check. */
private val suggestedTrayReelNames = SUGGESTED_TRAY_REELS.toSet()

/** The kept interface every stories tray item implements. */
private const val TRAY_ITEM_INTERFACE = "com.instagram.model.reels.ReelResponseItemIntf"

/** The same interface as a dex descriptor, for the item class the parse method makes. */
private const val TRAY_ITEM_INTERFACE_DESCRIPTOR = "Lcom/instagram/model/reels/ReelResponseItemIntf;"

/** The enum-typed fields of each tray item class, resolved once; empty when the class isn't filtered. */
private val trayItemEnumFields = ConcurrentHashMap<Class<*>, Optional<List<Field>>>()

/**
 * Whether [item] is a suggested tray item, reading its reel type off each of its enum fields by
 * constant name. A class whose enum types don't name the suggested reel types the way 457's tray
 * item does — exactly one enum type naming all of them, and no other naming any — is never
 * filtered, and says so once. Never throws.
 */
private fun trayItemIsSuggested(item: Any): Boolean = try {
    trayItemEnumFields.computeIfAbsent(item.javaClass) { type ->
        val fields = type.declaredFields
            .filter { field -> !Modifier.isStatic(field.modifiers) && field.type.isEnum }
            .onEach { it.isAccessible = true }
        val naming = fields.map { it.type }.distinct().map { enumType ->
            enumType to SUGGESTED_TRAY_REELS.filter { reel ->
                enumType.enumConstants?.any { constant -> (constant as? Enum<*>)?.name == reel } == true
            }
        }.filter { it.second.isNotEmpty() }
        if (naming.size != 1 || naming.single().second != SUGGESTED_TRAY_REELS) {
            Logger.printException {
                "NexAlloy IG suggested stories: expected one enum type of ${type.name} naming every " +
                    "suggested reel type, found ${naming.map { "${it.first.name}: ${it.second}" }}; its items stay"
            }
            Optional.empty()
        } else {
            Optional.of(fields)
        }
    }.orElse(emptyList()).any { field ->
        val kind = (field.get(item) as? Enum<*>)?.name
        kind != null && kind in suggestedTrayReelNames
    }
} catch (e: Exception) {
    Logger.printException({ "NexAlloy IG suggested stories: reading a tray item's reel type failed" }, e)
    false
}

// --- fingerprints, verified against 457.0.0.55.73 ---

/**
 * The stories tray response's parser: the one unsafeParseFromJson holding the "tray" key of the
 * tray's items, the "story_ranking_token" beside them and the "remaining_reel_ids_to_fetch" after
 * them, while taking one parameter and answering the response as an Object (X.04og's on 457). The
 * build-time patch's findTrayItemParse found the same method by the same three strings.
 */
internal val trayResponseParser = findMethodDirect {
    findMethod {
        matcher {
            strings("tray", "story_ranking_token", "remaining_reel_ids_to_fetch")
            name("unsafeParseFromJson")
            paramCount(1)
            returnType("java.lang.Object")
        }
    }.single()
}

/**
 * The tray item's parse: between the parser's "tray" key and the next key, the one
 * parseFromJsonParser call the loop reads items with, whose answer a move-result-object takes
 * and a null test of that register skips — the shape the build-time patch's readUnderKey
 * checked, which is what makes a null answer drop an item. The call itself references the base
 * parseFromJsonParser every JSON adapter shares, so the method answered here is the parse of the
 * singleton the loop reads with (the nearest static field read before the call, X.08uh's on 457,
 * the same singleton readUnderKey took): the one unsafeParseFromJson that singleton declares
 * itself (X.08uh's on 457, whose answer is what the shared base parse and the bridge over it
 * hand back), whose new-instance names the one item class implementing the kept tray item
 * interface, checked the way the build-time patch checked it before hooking.
 */
internal val trayItemParser = findMethodDirect {
    val code = trayResponseParser().instructions
    val trayKey = code.indexOfFirst { it.string == "tray" }
    if (trayKey < 0) error("the stories tray parser holds no \"tray\" key")
    val nextKey = (trayKey + 1 until code.size).firstOrNull { code[it].string != null } ?: code.size
    val reads = (trayKey + 1 until nextKey).filter { code[it].methodRef?.name == "parseFromJsonParser" }
    val read = reads.singleOrNull()
        ?: error("expected one tray item read between the \"tray\" key and the next, found ${reads.size}")
    val moved = code.getOrNull(read + 1) ?: error("the tray parser drops the item it reads")
    if (moved.opcode != Opcode.MOVE_RESULT_OBJECT.opCode) error("the tray parser drops the item it reads")
    val itemRegister = moved.registerOrNull(0) ?: error("the tray item's register is unreadable")
    val test = code.getOrNull(read + 2) ?: error("the tray parser keeps a null item")
    if (test.opcode != Opcode.IF_EQZ.opCode || test.registerOrNull(0) != itemRegister) {
        error("the tray parser keeps a null item")
    }

    // The singleton the loop reads with: the nearest static field read before the call.
    val singleton = (read - 1 downTo maxOf(0, read - 4))
        .mapNotNull { at -> code.getOrNull(at)?.takeIf { it.opcode == Opcode.SGET_OBJECT.opCode }?.fieldRef?.type }
        .firstOrNull()
        ?: error("the tray read has no parser singleton before it")
    // Its own parse, which the base-referenced call ends up in.
    val parse = findMethod {
        matcher {
            declaredClass(singleton.name)
            name("unsafeParseFromJson")
            paramCount(1)
            returnType("java.lang.Object")
        }
    }.singleOrNull() ?: error("${singleton.name} has no unsafeParseFromJson of its own")
    // Which makes one class implementing the kept tray item interface.
    val itemTypes = parse.instructions
        .filter { it.opcode == Opcode.NEW_INSTANCE.opCode }
        .mapNotNull { it.classRef }
        .filter { made -> made.interfaces.any { intf -> intf.descriptor == TRAY_ITEM_INTERFACE_DESCRIPTOR } }
        .distinctBy { it.descriptor }
    if (itemTypes.size != 1) {
        error("expected ${singleton.name}'s parse to make one class implementing $TRAY_ITEM_INTERFACE, found ${itemTypes.map { it.descriptor }}")
    }
    parse
}

// ============================================================================
// From AdsReelsSuggestionsPatch.kt
// ============================================================================

/**
 * Leaves the cards of accounts to follow out of Reels. Every reel still plays.
 *
 * Every item of a Reels page comes out of one converter as a clips item, and every caller of
 * that converter skips an item it answers null for (X.05ZB.A04 on 457). While this patch is on,
 * an item whose kind is one of the four suggested
 * kinds is answered null, and so is a NETEGO item whose unit type is friends or creators to
 * follow. The friends tab of Reels, when it has no reels to show, makes a page of people to
 * follow into a clips item of its own outside the converter; that maker's answer is nulled too,
 * so Instagram shows its own empty friends tab. Reels, ads and every other unit stay.
 *
 * The kinds are read the way the extension read them: through whichever of the item's enum
 * fields has a type naming "SUGGESTED_USERS" (X.075A.A0e, an X.05ZE, on 457), so no field name
 * is fixed. The one obfuscated 457 name the netego half can't do without (the item's combined-
 * dict getter) plus the converter class keep the whole patch version-guarded to
 * 457.0.0.55.73. Every resolution fails closed with a log.
 */
val InstagramHideReelsSuggestions = patch(
    name = "Hide suggested accounts in Reels",
    description = "Leaves out the cards of accounts to follow that Instagram puts between " +
        "reels, and the page of people to follow the Reels friends tab shows when it has no " +
        "reels. Every reel still plays. Instagram 457 and 459.",
    use = false,
    supportedVersions = instagramVersions,
) {
    // 1. The converter: every return passes through the same filter the build-time patch
    //    injected at each of them.
    val converter = ::reelsItemConverter.memberOrNull
    if (converter == null) {
        Logger.printException {
            "NexAlloy IG reels suggestions: Reels item converter not found, suggestion cards stay"
        }
    } else {
        converter.hookMethod {
            after { param -> if (dropReelsSuggestion(param.result)) param.result = null }
        }
        Logger.printInfo { "NexAlloy IG reels suggestions: the converter's returns are filtered" }
    }

    // 2. The friends tab's page maker: its answer is nulled like its returns were wrapped.
    val maker = ::reelsFriendsTabPageMaker.memberOrNull
    if (maker == null) {
        Logger.printException {
            "NexAlloy IG reels suggestions: friends tab page maker not found, its page of people to follow stays"
        }
    } else {
        maker.hookMethod {
            after { param -> if (dropReelsSuggestion(param.result)) param.result = null }
        }
        Logger.printInfo { "NexAlloy IG reels suggestions: filtering the friends tab page maker" }
    }
}

/** The clips item kinds of a card of accounts or creators to follow (ReelsSuggestions.KINDS). */
private val REELS_SUGGESTED_KINDS = setOf(
    "SUGGESTED_USERS",
    "CREATORS_YOU_MAY_FOLLOW",
    "NETEGO_SUGGESTED_USERS",
    "NETEGO_SUGGESTED_CREATORS",
)

/** The netego unit types of friends and creators to follow (ReelsSuggestions.NETEGO_TYPES). */
private val REELS_NETEGO_TYPES = setOf("friend_su_in_reels", "creators_in_reels")

/** The kind every netego unit's item carries; its type says what it holds. */
private const val REELS_NETEGO_KIND = "NETEGO"

/**
 * The item's combined clips dict (X.09ZG on 457), read through the item's own getter
 * (X.075A.A0C), and the dict's String field its netego unit's type sits in (X.09ZG.A0e). Both
 * are obfuscated 457 names, so anything that stops resolving fails closed: the item stays.
 */
private const val REELS_ITEM_COMBINED_GETTER = "A0C"
private const val REELS_NETEGO_TYPE_FIELD = "A0e"

/**
 * Whether this patch takes the clips item out: true for a card of accounts or creators to
 * follow and for a netego item of friends or creators to follow, false for every other item and
 * for anything that goes wrong reading it. The hook answers null for the item on a true.
 */
private fun dropReelsSuggestion(item: Any?): Boolean {
    if (item == null) return false
    try {
        val kind = reelsItemKind(item) ?: return false
        if (kind in REELS_SUGGESTED_KINDS) return true
        return kind == REELS_NETEGO_KIND && reelsNetegoType(item) in REELS_NETEGO_TYPES
    } catch (e: Exception) {
        Logger.printException({ "NexAlloy IG reels suggestions: reading an item's kind failed" }, e)
        return false
    }
}

/** The kind field of each item class seen, and the classes walked and found without one. */
private val reelsKindFields = ConcurrentHashMap<Class<*>, Field>()
private val reelsNoKindClasses: MutableSet<Class<*>> = ConcurrentHashMap.newKeySet()

/**
 * The item's kind, read from whichever of its enum fields has a type naming
 * "SUGGESTED_USERS" - the one enum field the build-time patch verified the clips item keeps its
 * kind in. Null when the item has no such field or more than one, which leaves the item alone.
 */
internal fun reelsItemKind(item: Any): String? {
    val type = item.javaClass
    reelsKindFields[type]?.let { return (it.get(item) as? Enum<*>)?.name }
    if (type in reelsNoKindClasses) return null
    val found = runCatching {
        generateSequence(type) { it.superclass }.takeWhile { it != Any::class.java }
            .flatMap { it.declaredFields.asSequence() }
            .filter { !java.lang.reflect.Modifier.isStatic(it.modifiers) && it.type.isEnum }
            .filter { enumField ->
                enumField.type.enumConstants?.any { constant ->
                    (constant as? Enum<*>)?.name == "SUGGESTED_USERS"
                } == true
            }
            .toList()
    }.getOrDefault(emptyList())
    if (found.size != 1) {
        reelsNoKindClasses.add(type)
        return null
    }
    val kindField = found.single().apply { isAccessible = true }
    reelsKindFields[type] = kindField
    return (kindField.get(item) as? Enum<*>)?.name
}

private val reelsNetegoGetters = ConcurrentHashMap<Class<*>, Method>()
private val reelsNetegoFields = ConcurrentHashMap<Class<*>, Field>()

/** The netego unit type of a NETEGO item, read through its combined dict, or null. */
private fun reelsNetegoType(item: Any): String? = runCatching {
    val getter = reelsNetegoGetters[item.javaClass] ?: run {
        val standard = runCatching { item.javaClass.getMethod(REELS_ITEM_COMBINED_GETTER) }.getOrNull()
        val preferred = item.javaClass.methods.firstOrNull { m ->
            m.name == "A0E" && m.parameterCount == 0 &&
                (standard == null || m.returnType == standard.returnType)
        } ?: standard ?: return@runCatching null
        preferred.apply { isAccessible = true }.also { reelsNetegoGetters.putIfAbsent(item.javaClass, it) }
    }
    val dict = getter.invoke(item) ?: return null
    val field = reelsNetegoFields[dict.javaClass] ?: dict.javaClass.getDeclaredField(REELS_NETEGO_TYPE_FIELD)
        .apply { isAccessible = true }.also { reelsNetegoFields.putIfAbsent(dict.javaClass, it) }
    field.get(dict) as? String
}.getOrNull()

// --- fingerprints, verified against 457.0.0.55.73 ---

/** The 457 converter that turns a server item into a Reels item. */
internal val reelsItemConverter = findMethodDirect {
    val modern = isInstagram459
    findMethod {
        matcher {
            declaredClass(if (modern) "X.05MQ" else "X.05ZB")
            name(if (modern) "A03" else "A04")
            paramTypes(if (modern) "X.0Yfm" else "X.0Hpp", "com.instagram.common.session.UserSession", if (modern) "X.02xD" else "X.06eQ")
            returnType(if (modern) "X.05t5" else "X.075A")
            accessFlags(AccessFlags.STATIC)
        }
    }.single()
}

/** The 457 friends tab's fallback page of suggested accounts. */
internal val reelsFriendsTabPageMaker = findMethodDirect {
    val modern = isInstagram459
    findMethod {
        matcher {
            declaredClass(if (modern) "X.05MQ" else "X.05ZB")
            name(if (modern) "A04" else "A05")
            paramTypes(if (modern) "X.0UyO" else "X.0c8n")
            returnType(if (modern) "X.05t5" else "X.075A")
            accessFlags(AccessFlags.STATIC)
        }
    }.single()
}

// ============================================================================
// From SeenReelsPatch.kt
// ============================================================================

// Both filters share 36 fetchers on 459. Registering an outer callback per fetcher
// exceeds LSPosed's limit of 64 registrations on the same method.
internal fun Method.hookReelsPages(fetchers: List<Method>, filter: (List<*>?, String?) -> List<*>?) {
    val outer = this
    IgAdScope.after(fetchers.distinct(), listOf(outer)) { inner ->
        val module = SeenReelsStore.moduleOf(outerParam.thisObject)
        val filtered = filter(inner.result as? List<*>, module)
        if (filtered != null) inner.result = filtered
    }
}

/**
 * Leaves reels you've already watched out of the Reels tab when Instagram shows them again. Reels
 * you open from a profile or a chat still play.
 *
 * Three hooks, the runtime translation of the build-time patch's injections:
 *  - the pending seen-state batch's record of a reel reached (the (String, String) void method
 *    beside the clips/write_seen_state/ request on 457: X.02pY.A0W) hands its media id to the
 *    store, first thing, before the batch could hold it back;
 *  - each page the Reels viewer's network callback fetches — on 457 the callback X.05YF.A0G asks
 *    its page interface (X.0Nsg) with the (UserSession)List methods (BYt for the page, BYv for the
 *    fallback) — is filtered through a scoped hook that knows the callback instance, and so the
 *    viewer's module name, when the fetch happens inside it. The build-time patch injected the
 *    filter where the page and its fallback meet; the scoped inner hooks cover whichever of the
 *    two the callback takes;
 *  - each list the viewer's data source takes in (on 457: X.0AO2's A0Z(List), the add through the
 *    addItemInternal helper, and A0c(int, List), the granular insert) is filtered too, once the
 *    data source holds more than the reel it opened on, so a page the page filter kept whole
 *    (every reel on it seen) still loses those reels.
 *
 * The Media id getter (CZr) is a 457 Redex name, so the whole patch is version-guarded to
 * 457.0.0.55.73; every resolution fails closed with a log, and the build-time patch's
 * "ask the viewer for its next page when an add would lose every reel" is downgraded to keeping
 * such a list whole (see SeenReelsStore).
 */
val InstagramHideSeenReels = patch(
    name = "Hide reels you've seen",
    description = "Leaves reels you've already watched out of the Reels tab when Instagram shows " +
        "them again. Reels you open from a profile or a chat still play. " +
        "Instagram 457 and 459.",
    use = false,
    supportedVersions = instagramVersions,
) {
    SeenReelsStore.init(appContext, classLoader)

    // 1. The record of a reel reached: keep its media id, whichever side of the batch it rides in.
    val record = ::seenReelsWatchedRecord.memberOrNull
    if (record == null) {
        Logger.printException { "NexAlloy IG seen reels: watched reel record not found, nothing remembered" }
    } else {
        val idIndex = if (Modifier.isStatic(record.modifiers)) 1 else 0
        record.hookMethod {
            // The history privacy patch short-circuits this same call at default
            // priority. Remember the ID locally even when the network batch is blocked.
            priority = XposedInterface.PRIORITY_DEFAULT + 1
            before { param -> SeenReelsStore.watched(param.args[idIndex] as? String) }
        }
    }

    // 2. The pages: filter each list the callback fetches, with the callback's module name.
    val callback = ::seenReelsPageCallback.memberOrNull as? Method
    if (callback == null) {
        Logger.printException { "NexAlloy IG seen reels: Reels page callback not found, pages not filtered" }
    } else {
        val pageInterface = callback.parameterTypes.singleOrNull()
        if (pageInterface == null || !pageInterface.isInterface) {
            Logger.printException { "NexAlloy IG seen reels: page callback takes no single interface, pages not filtered" }
        } else {
            val fetchers = ::seenReelsPageFetchers.dexMethodList
                .map { runCatching { it.toMember() }.getOrNull() }
                .filterIsInstance<Method>()
                .filter { !Modifier.isAbstract(it.modifiers) && pageInterface.isAssignableFrom(it.declaringClass) }
            if (fetchers.isEmpty()) {
                Logger.printException { "NexAlloy IG seen reels: no page fetchers found, pages not filtered" }
            } else {
                callback.hookReelsPages(fetchers, SeenReelsStore::page)
                Logger.printInfo { "NexAlloy IG seen reels: filtering ${fetchers.size} page fetchers" }
            }
        }
    }

    // 3. The data source: filter each list it adds or inserts, with its own module name and size.
    val insert = ::seenReelsDataSourceInsert.memberOrNull as? Method
    val add = ::seenReelsDataSourceAdd.memberOrNull as? Method
    if (insert == null || add == null) {
        Logger.printException { "NexAlloy IG seen reels: data source hooks not found, appends not filtered" }
    } else {
        val insertListIndex = insert.parameterTypes.indexOfFirst { List::class.java == it }
        val addListIndex = add.parameterTypes.indexOfFirst { List::class.java == it }
        val size = insert.declaringClass.methods.firstOrNull {
            it.name == "size" && it.parameterCount == 0 && it.returnType == Int::class.javaPrimitiveType
        }
        if (insertListIndex < 0 || addListIndex < 0 || size == null) {
            Logger.printException { "NexAlloy IG seen reels: data source shapes don't match, appends not filtered" }
        } else {
            insert.hookMethod { before { param -> filterListArg(param, insertListIndex, size) } }
            add.hookMethod { before { param -> filterListArg(param, addListIndex, size) } }
        }
    }
}

/** Filters the hooked data source method's list argument through the store, fail-closed. */
private fun filterListArg(
    param: de.robv.android.xposed.XC_MethodHook.MethodHookParam,
    listIndex: Int,
    size: Method,
) {
    runCatching {
        val items = param.args[listIndex] as? List<*> ?: return
        val held = size.invoke(param.thisObject) as? Int ?: return
        val module = SeenReelsStore.moduleOf(param.thisObject)
        val filtered = SeenReelsStore.added(items, module, held)
        if (filtered != null) param.args[listIndex] = filtered
    }.onFailure { t ->
        Logger.printException({ "NexAlloy IG seen reels: data source filter failed" }, t)
    }
}

// --- string-driven fingerprints, all verified against 457.0.0.55.73 ---

/**
 * The method building the clips/write_seen_state/ request (X.02pY.A0S on 457); its class holds the
 * pending batch and its two record methods.
 */
private val seenReelsWatchedRequest = findMethodDirect {
    findMethod {
        matcher {
            strings(
                "clips/write_seen_state/",
                "PendingClipsSeenState#progressImpressionsEncodeFailure",
            )
        }
    }.single()
}

/**
 * The watched reel record: the one (String, String) void method on the batch class — its media id
 * and blend id (X.02pY.A0W, instance, on 457). A static record would take the batch first, so its
 * media id rides one argument later.
 */
internal val seenReelsWatchedRecord = findMethodDirect {
    val batchClass = seenReelsWatchedRequest().className
    val instanceRecords = findMethod {
        matcher {
            declaredClass(batchClass)
            paramTypes("java.lang.String", "java.lang.String")
            returnType("void")
        }
    }.filter { !Modifier.isStatic(it.modifiers) }
    val staticRecords = findMethod {
        matcher {
            declaredClass(batchClass)
            paramTypes(batchClass, "java.lang.String", "java.lang.String")
            returnType("void")
        }
    }
    (instanceRecords + staticRecords).single()
}

/** The Reels viewer's network callback (X.05YF.A0G on 457): the one method loading its trace name. */
private val seenReelsPageCallback = findMethodDirect {
    findMethod {
        matcher { strings("clips_delivery_prefetch") }
    }.single()
}

/**
 * The page interface's (UserSession)List methods (X.0Nsg.BYt and BYv on 457) and every method of
 * that name and shape in the app: the interface's own declarations and each implementing class's.
 */
private val seenReelsPageFetchers = findMethodListDirect {
    val pageInterface = seenReelsPageCallback().paramTypeNames.single()
    val names = findMethod {
        matcher {
            declaredClass(pageInterface)
            paramTypes("com.instagram.common.session.UserSession")
            returnType("java.util.List")
        }
    }.map { it.name }.distinct()
    names.flatMap { name ->
        findMethod {
            matcher {
                name(name)
                paramTypes("com.instagram.common.session.UserSession")
                returnType("java.util.List")
            }
        }
    }.filterNot { Modifier.isAbstract(it.modifiers) }
}

/** The data source's granular insert (X.0AO2.A0c(int, List) on 457): the one method loading its trace name. */
internal val seenReelsDataSourceInsert = findMethodDirect {
    findMethod {
        matcher { strings("ClipsStandaloneAdapterDataSource:insertItemsGranular") }
    }.single()
}

/**
 * The data source's public append entry. Its private static list helper also calls
 * addItemInternal() on 457, so the helper call alone cannot distinguish them.
 */
internal val seenReelsDataSourceAdd = findMethodDirect {
    val dataSource = seenReelsDataSourceInsert().className
    val helper = findMethod {
        matcher {
            declaredClass(dataSource)
            strings("addItemInternal()")
        }
    }.single()
    findMethod {
        matcher {
            declaredClass(dataSource)
            paramTypes("java.util.List")
            returnType("void")
            accessFlags(AccessFlags.PUBLIC)
            addInvoke(helper.descriptor)
        }
    }.single()
}

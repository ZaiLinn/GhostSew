// Adapted from SysAdminDoc/HushGram (GPL-3.0):
// patches/src/main/kotlin/app/morphe/patches/instagram/stories/tray/HideSuggestedStoriesPatch.kt
// (the tray filter half: findTrayItemParse, filterTrayItems and the StoriesTray.filter helper)
// with the matching extension helper
// extensions/instagram/src/main/java/app/hushgram/extension/instagram/stories/StoriesTray.java.
//
// Runtime-hook port for NexAlloy: the build-time patch found the stories tray response's parser
// (the unsafeParseFromJson holding the "tray", "story_ranking_token" and
// "remaining_reel_ids_to_fetch" keys) and passed each tray item the parser reads through
// StoriesTray.filter right after its parseFromJsonParser call, before the parser's own null
// test, so a suggested item answered null was skipped the way one that didn't parse is. A runtime
// hook cannot jump into the middle of the parser's loop, and the loop's call names the base
// parseFromJsonParser every JSON adapter shares (not the singleton's). Instead this port reads the
// parser singleton the loop reads with — the static field right before the call (X.08uh on 457) —
// and hooks that singleton's own unsafeParseFromJson through a scopedHook on the tray response's
// unsafeParseFromJson. Restricting the inner hook to the tray parser's own execution is what keeps
// the other 50+ callers of that singleton (in particular ReelItemSerializer's disk-cache decode,
// which catches only IOException and NPEs on a null item) from ever receiving a null.
// The extension's "is the switch on" check is dropped: this patch is the switch.
//
// Not ported: the source patch's other switches — story rewinds, memories and recaps, watched
// stories, the verified filter, the whole-tray switch with its floating tray and row build
// guards, live broadcasts, the Music for you card, the between-stories suggestion cards and the
// story viewer's next-reel step — are separate HushGram switches, each with its own settings
// half; this port is the one switch its own name names, with the suggested reel types the
// original's Hide suggested stories switch dropped. Nothing obfuscated is hard-coded, so no
// version guard; every target fails closed with a log.
package io.github.nexalloy.revanced.instagram

import app.morphe.extension.shared.Logger
import io.github.nexalloy.hookMethod
import io.github.nexalloy.morphe.Opcode
import io.github.nexalloy.morphe.findMethodDirect
import io.github.nexalloy.morphe.strings
import io.github.nexalloy.patch
import io.github.nexalloy.scopedHook
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import java.util.Optional
import java.util.concurrent.ConcurrentHashMap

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

    trayParse.hookMethod(scopedHook(itemParse) {
        after { param ->
            try {
                val item = param.result ?: return@after
                if (!trayItemInterface.isInstance(item)) return@after
                if (trayItemIsSuggested(item)) param.result = null
            } catch (e: Exception) {
                Logger.printException({ "NexAlloy IG suggested stories: filtering a tray item failed" }, e)
            }
        }
    })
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

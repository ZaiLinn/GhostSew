// Adapted from SysAdminDoc/HushGram (GPL-3.0):
// patches/src/main/kotlin/app/morphe/patches/instagram/reels/suggested/HideReelsSuggestionsPatch.kt
// with the matching extension helper
// extensions/instagram/src/main/java/app/hushgram/extension/instagram/reels/ReelsSuggestions.java
//
// Runtime-hook port for NexAlloy: the build-time patch passed the Reels item converter's every
// return through ReelsSuggestions.filter(), its netego return through ReelsSuggestions.netego()
// as well, and the friends tab's page maker through ReelsSuggestions.friendsTab(). One after-
// hook on the converter covers all of its returns at once (a runtime hook sees every exit a
// method takes, where the build-time patch had to wrap each return), and the same filter runs
// on the page maker. An item answered null never reaches the viewer, so paging carries on as
// if the unit hadn't been sent. The extension's three switches collapse into this one switch,
// and its "is the switch on" checks are dropped: this patch is the switch.
//
// Fixed defaults and degradations against the build-time original:
//  - only the suggested-accounts behavior is ported (the four suggested item kinds and the two
//    netego unit types). The original's two extra switches - the "Catch up with friends" pages
//    of stories (STORIES_IN_REELS) and the Threads cards (NETEGO_THREADS_IN_REELS_UNIT_
//    ACQUISITION) - belong to switches of their own there and stay here;
//  - the netego unit's type is read through the item's combined-dict getter (X.075A.A0C() and
//    the String field X.09ZG.A0e on 457), which is what the binder dispatch reads it through,
//    rather than through the unit's own field the build-time patch read: a runtime after-hook
//    sees the finished item, not the register the unit sat in.
package io.github.nexalloy.revanced.instagram

import app.morphe.extension.shared.Logger
import io.github.nexalloy.hookMethod
import io.github.nexalloy.morphe.AccessFlags
import io.github.nexalloy.morphe.accessFlags
import io.github.nexalloy.morphe.findMethodDirect
import io.github.nexalloy.patch
import java.lang.reflect.Field
import java.util.concurrent.ConcurrentHashMap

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
        "reels. Every reel still plays. Instagram $SUPPORTED_INSTAGRAM_VERSION only.",
    use = false,
) {
    val versionName = installedVersionName
    if (versionName != SUPPORTED_INSTAGRAM_VERSION) {
        Logger.printInfo {
            "NexAlloy IG reels suggestions: unsupported Instagram version $versionName, skipping"
        }
        return@patch
    }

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

/** Instagram release the obfuscated bindings were verified against. */
private const val SUPPORTED_INSTAGRAM_VERSION = "457.0.0.55.73"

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
private fun reelsItemKind(item: Any): String? {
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

/** The netego unit type of a NETEGO item, read through its combined dict, or null. */
private fun reelsNetegoType(item: Any): String? = runCatching {
    val dict = item.javaClass.getMethod(REELS_ITEM_COMBINED_GETTER).apply { isAccessible = true }
        .invoke(item) ?: return null
    val type = dict.javaClass.getDeclaredField(REELS_NETEGO_TYPE_FIELD)
        .apply { isAccessible = true }.get(dict)
    type as? String
}.getOrNull()

// --- fingerprints, verified against 457.0.0.55.73 ---

/** The 457 converter that turns a server item into a Reels item. */
internal val reelsItemConverter = findMethodDirect {
    findMethod {
        matcher {
            declaredClass("X.05ZB")
            name("A04")
            paramTypes("X.0Hpp", "com.instagram.common.session.UserSession", "X.06eQ")
            returnType("X.075A")
            accessFlags(AccessFlags.STATIC)
        }
    }.single()
}

/** The 457 friends tab's fallback page of suggested accounts. */
internal val reelsFriendsTabPageMaker = findMethodDirect {
    findMethod {
        matcher {
            declaredClass("X.05ZB")
            name("A05")
            paramTypes("X.0c8n")
            returnType("X.075A")
            accessFlags(AccessFlags.STATIC)
        }
    }.single()
}

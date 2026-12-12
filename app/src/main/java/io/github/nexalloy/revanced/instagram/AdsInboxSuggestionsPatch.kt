// Adapted from SysAdminDoc/HushGram (GPL-3.0):
// patches/src/main/kotlin/app/morphe/patches/instagram/direct/suggested/HideInboxSuggestionsPatch.kt
// with the matching extension helper
// extensions/instagram/src/main/java/app/hushgram/extension/instagram/direct/InboxSuggestions.java
//
// Runtime-hook port for NexAlloy: the build-time patch handed the inbox's units list to
// InboxSuggestions.units() first thing in the section builder (X.02Ds.A0E on 457) and the
// accounts to InboxSuggestions.searchSuggestions() first thing in the sort behind More
// suggestions in Messages search (X.0NNu.A00 on 457). Both become before-hooks that rewrite
// the list argument, which is what the injected calls did to the same registers. The
// extension's "is the switch on" check is dropped: this patch is the switch.
//
// Degraded on purpose: the build-time patch also took the SUGGESTED section's header out of
// Messages search by injecting a call at an instruction inside the section walker's loop
// (X.0ln0.A06 on 457, found only through Redex string pools). A runtime hook cannot jump into
// the middle of a method, so the header stays; with the rows gone it shows nothing. That is
// the same state the original logs as its own fallback ("empties More suggestions in
// Messages search but leaves its header").
package io.github.nexalloy.revanced.instagram

import app.morphe.extension.shared.Logger
import io.github.nexalloy.hookMethod
import io.github.nexalloy.morphe.AccessFlags
import io.github.nexalloy.morphe.accessFlags
import io.github.nexalloy.morphe.findMethodDirect
import io.github.nexalloy.morphe.strings
import io.github.nexalloy.patch

/**
 * Leaves the section of accounts to follow out of the bottom of your messages, and More
 * suggestions out of Messages search. Your chats and follow requests stay; the accounts are
 * still fetched, only the section built from them is left out.
 *
 * The section builder (X.02Ds.A0E, an obfuscated 457 name, so the patch is version-guarded to
 * 457.0.0.55.73) reads the first unit of the list it's handed: a list led by the unit named
 * "suggested_accounts_to_follow" becomes an empty list before the original method runs, which
 * is exactly what the build-time injection answered, so no section is built. A list led by any
 * other unit (the people who follow you, and follow requests, read from the second unit
 * elsewhere) goes through untouched. The search sort (found by the "more_suggestions_removed_users"
 * string its own code loads, not by name) gets an empty accounts list whenever it has some, so
 * every list of More suggestions comes out empty. Both hooks fail closed with a log.
 */
val InstagramHideInboxSuggestions = patch(
    name = "Hide suggested accounts in DMs",
    description = "Takes the Accounts to follow section off the bottom of your messages, and More " +
        "suggestions out of Messages search. Your chats and follow requests stay. " +
        "Instagram $SUPPORTED_INSTAGRAM_VERSION only.",
    use = false,
) {
    val versionName = installedVersionName
    if (versionName != SUPPORTED_INSTAGRAM_VERSION) {
        Logger.printInfo {
            "NexAlloy IG inbox suggestions: unsupported Instagram version $versionName, skipping"
        }
        return@patch
    }

    // 1. The section builder: an empty units list in, so Accounts to follow isn't built.
    val sectionBuilder = ::inboxSuggestionsSectionBuilder.memberOrNull
    if (sectionBuilder == null) {
        Logger.printException {
            "NexAlloy IG inbox suggestions: section builder not found, the Accounts to follow section stays"
        }
    } else {
        sectionBuilder.hookMethod {
            before { param ->
                try {
                    val units = param.args[0] as? List<*> ?: return@before
                    val first = units.firstOrNull() ?: return@before
                    if (INBOX_ACCOUNTS_TO_FOLLOW == inboxUnitName(first)) {
                        param.args[0] = ArrayList<Any?>()
                    }
                } catch (e: Exception) {
                    Logger.printException({ "NexAlloy IG inbox suggestions: filtering the section failed" }, e)
                }
            }
        }
        Logger.printInfo { "NexAlloy IG inbox suggestions: the section builder is filtered" }
    }

    // 2. The sort behind More suggestions: an empty accounts list in, so no suggestions sort out.
    val sort = ::inboxSearchSuggestionsSort.memberOrNull
    if (sort == null) {
        Logger.printException {
            "NexAlloy IG inbox suggestions: More suggestions sort not found, Messages search still suggests"
        }
    } else {
        sort.hookMethod {
            before { param ->
                try {
                    val people = param.args[1] as? List<*> ?: return@before
                    if (people.isNotEmpty()) param.args[1] = ArrayList<Any?>()
                } catch (e: Exception) {
                    Logger.printException({ "NexAlloy IG inbox suggestions: filtering More suggestions failed" }, e)
                }
            }
        }
        Logger.printInfo { "NexAlloy IG inbox suggestions: More suggestions comes out empty" }
    }
}

/** Instagram release the obfuscated section builder was verified against. */
private const val SUPPORTED_INSTAGRAM_VERSION = "457.0.0.55.73"

/** The name Instagram's unit of accounts to follow carries (InboxSuggestions.ACCOUNTS_TO_FOLLOW). */
private const val INBOX_ACCOUNTS_TO_FOLLOW = "suggested_accounts_to_follow"

/**
 * A unit's name through the getName() Instagram's unit models keep their name for, or null for
 * an item without one. The model's class needn't be public, so its public method is made
 * accessible first, the way the extension's own reader does.
 */
private fun inboxUnitName(unit: Any): String? = runCatching {
    val getName = unit.javaClass.getMethod("getName")
    getName.isAccessible = true
    getName.invoke(unit) as? String
}.getOrNull()

// --- fingerprints, verified against 457.0.0.55.73 ---

/**
 * The method building your messages' section of accounts: the one instance (List, String)
 * void method of the section holder (X.02Ds on 457) that the suggested-accounts loader calls
 * with its units and their name. The class name is an obfuscated 457 name held nowhere in a
 * string, so it's fixed here and the whole patch is version-guarded; the hook itself only acts
 * on a list led by the accounts-to-follow unit, so any build where the class moved fails
 * closed at the fingerprint instead of touching the wrong method.
 */
private val inboxSuggestionsSectionBuilder = findMethodDirect {
    findMethod {
        matcher {
            declaredClass("X.02Ds")
            paramTypes("java.util.List", "java.lang.String")
            returnType("void")
        }
    }.single()
}

/**
 * The method More suggestions in Messages search goes through before it shows: the one static
 * (UserSession, List) List method loading "more_suggestions_removed_users", which takes out
 * the accounts you removed from it (X.0NNu.A00 on 457). Located by its own string literal, not
 * by name.
 */
private val inboxSearchSuggestionsSort = findMethodDirect {
    findMethod {
        matcher {
            strings("more_suggestions_removed_users")
            paramTypes("com.instagram.common.session.UserSession", "java.util.List")
            returnType("java.util.List")
            accessFlags(AccessFlags.STATIC)
        }
    }.single()
}

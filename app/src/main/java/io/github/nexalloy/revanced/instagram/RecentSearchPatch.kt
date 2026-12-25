// Adapted from SysAdminDoc/HushGram (GPL-3.0): patches/.../instagram/explore/recent/DontSaveRecentSearchesPatch.kt
// (runtime-hook port: the injected keep() early return becomes before-hooks that skip the methods).
package io.github.nexalloy.revanced.instagram

import io.github.nexalloy.hookMethod
import io.github.nexalloy.morphe.findMethodDirect
import io.github.nexalloy.morphe.strings
import io.github.nexalloy.patch
import java.lang.reflect.Modifier

/**
 * Keeps the accounts and tags you open from search out of your Recent list. Instagram remembers
 * a search result you open two ways: it tells its servers (the register_recent_search_click
 * endpoint) and it puts the entry at the top of its recent searches cache, which the Recent list
 * shows. Both are skipped while this patch is on. Searches already in Recent stay until you clear
 * them; searching itself works as before.
 *
 * Runtime translation of the build-time patch, which injected a keep() call first thing in both
 * methods: a before-hook that sets a void result to null skips the original method the same way.
 * Both targets are found by their string literals (verified on 457.0.0.55.73), not by obfuscated
 * names; a build where either fingerprint no longer resolves skips just that half, logged.
 */
val InstagramDontSaveRecentSearches = patch(
    name = "Don't save recent searches",
    description = "Keeps the accounts and tags you open from search out of your Recent list. " +
        "Searches already in Recent stay until you clear them.",
    use = false,
) {
    // The endpoint search tells about each result you open, which keeps Recent on Instagram's side.
    val register = ::recentSearchRegisterClick.memberOrNull
    if (register == null) {
        igWarn("NexAlloy IG recent searches: register click endpoint not found, server-side Recent still grows")
    } else {
        // A void method skipped before its first instruction: the original never runs.
        register.hookMethod { before { param -> param.result = null } }
    }

    // The recent searches cache's add, which puts the new entry at the top of its list.
    val add = ::recentSearchCacheAdd.memberOrNull
    if (add == null) {
        igWarn("NexAlloy IG recent searches: recent cache add not found, the Recent list still grows")
    } else {
        add.hookMethod { before { param -> param.result = null } }
    }
}

/** The endpoint registration call: the one (UserSession, String, String, int) void method holding the endpoint path. X.0GVW->A00 on 457. */
private val recentSearchRegisterClick = findMethodDirect {
    findMethod {
        matcher {
            strings("fbsearch/register_recent_search_click/")
            paramTypes("com.instagram.common.session.UserSession", "java.lang.String", "java.lang.String", "int")
            returnType("void")
        }
    }.single()
}

/**
 * The recent searches cache's add: in the one class holding the cache's save logs (X.0C1a on 457),
 * the one instance (Object) void method that puts the new entry at the top of its list with
 * List.add(int, Object). The cache's remove answers the same shape but never adds.
 */
private val recentSearchCacheAdd = findMethodDirect {
    val cacheClass = findMethod {
        matcher {
            strings("RecentSearchCache", "Error saving recent searches. Clearing results.")
        }
    }.single().className
    findMethod {
        matcher {
            declaredClass(cacheClass)
            paramTypes("java.lang.Object")
            returnType("void")
            addInvoke("Ljava/util/List;->add(ILjava/lang/Object;)V")
        }
    }.filter { !Modifier.isStatic(it.modifiers) }.single()
}

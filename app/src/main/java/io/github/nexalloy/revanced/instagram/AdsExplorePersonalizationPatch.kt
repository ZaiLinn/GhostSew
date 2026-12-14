// Adapted from SysAdminDoc/HushGram (GPL-3.0):
// patches/src/main/kotlin/app/morphe/patches/instagram/explore/SearchSuggestions.kt
// and patches/src/main/kotlin/app/morphe/patches/instagram/explore/SearchRecommendations.kt
// (helpers of the "Hide the Explore grid" patch), with the matching extension helpers
// extensions/instagram/src/main/java/app/hushgram/extension/instagram/explore/SearchSuggestions.java
// and .../explore/SearchRecommendations.java.
//
// Runtime-hook port for NexAlloy: the build-time patch injected list filters first thing in the
// search screen's builder and both builders of the search results page, and a false answer first
// thing in the page's own "more pages after this" check. Here the same lists are filtered by
// before-hooks that rewrite the list argument, and the page's answer is answered false by a
// before-hook that sets the result. Everything resolves through string literals and call shapes,
// so no obfuscated names are hard-coded; any target that stops resolving fails closed with a log.
package io.github.nexalloy.revanced.instagram

import io.github.nexalloy.common.changedFeedOrNull
import app.morphe.extension.shared.Logger
import io.github.nexalloy.hookMethod
import io.github.nexalloy.morphe.findFieldListDirect
import io.github.nexalloy.morphe.findMethodDirect
import io.github.nexalloy.morphe.findMethodListDirect
import io.github.nexalloy.morphe.strings
import io.github.nexalloy.patch
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import java.util.ArrayList
import java.util.Optional
import java.util.concurrent.ConcurrentHashMap
import org.luckypray.dexkit.DexAccessFlags

/**
 * Takes the personalization out of Instagram search while the patch is on:
 *
 *  - the accounts Instagram suggests under the search bar before you type (the Suggested for you
 *    block) go, leaving your recent searches and everything else on that screen;
 *  - the You may also like block Instagram appends below search results goes, with the section
 *    title it rides in front of, and a results page that still holds that block reads as the last
 *    one so no load more button follows it.
 *
 * The build-time original splits this across two switches of "Hide the Explore grid"; this port is
 * one pure switch with no UI, so both halves are always on together (fixed default). The older
 * search screen that added its Suggested for you section in a method of its own was dropped by
 * Instagram before 457; if a build still has one, this port can only log it (a runtime hook cannot
 * jump into the middle of a method the way the build-time injection did), so its suggestions stay.
 */
val InstagramExploreWithoutPersonalization = patch(
    name = "Explore without personalization",
    description = "Takes the suggested accounts out of the screen you see when you tap the search bar, " +
        "and the You may also like recommendations below search results. Recent searches and search " +
        "itself keep working as before.",
    use = false,
) {
    // --- 1. The suggested accounts under the search bar (SearchSuggestions.kt) ---

    runCatching {
        val builder = ::exploreSuggestionBuilder.memberOrNull as? Method
        if (builder == null) {
            Logger.printException { "NexAlloy IG explore: search screen builder not found, suggestions stay" }
        } else {
            val listIndex = builder.parameterTypes.indexOfFirst { it == List::class.java }
            if (listIndex < 0) {
                Logger.printException { "NexAlloy IG explore: search screen builder takes no list, suggestions stay" }
            } else {
                builder.hookMethod {
                    before { param ->
                        try {
                            val kept = exploreFilterSuggestedItems(param.args[listIndex])
                            if (kept != null) param.args[listIndex] = kept
                        } catch (e: Exception) {
                            Logger.printException({ "NexAlloy IG explore: filtering the search screen failed" }, e)
                        }
                    }
                }
                Logger.printInfo { "NexAlloy IG explore: hiding suggested accounts under the search bar" }
            }
        }
    }.onFailure { Logger.printException { "NexAlloy IG explore: suggestions half not installed" } }

    // A build that still has the older screen's own section method (dropped before 457) can't have
    // just that block skipped by a runtime hook; say so instead of silently missing it.
    runCatching {
        val older = ::exploreOlderSuggestionSections.dexMethodList
        if (older.isNotEmpty()) {
            Logger.printInfo {
                "NexAlloy IG explore: ${older.size} older search section method(s) found; " +
                    "their Suggested for you block can't be skipped mid-method at runtime and stays"
            }
        }
    }

    // --- 2. The You may also like block below search results (SearchRecommendations.kt) ---

    val check = ::exploreRecommendationCheck.memberOrNull as? Method
    if (check == null) {
        Logger.printException { "NexAlloy IG explore: results recommendation check not found, results stay as they came" }
        return@patch
    }
    check.isAccessible = true
    ExploreRecommendations.check = check
    if (!ExploreRecommendations.resolveHeader()) {
        Logger.printInfo { "NexAlloy IG explore: results section title kind unreadable, its titles stay" }
    }

    // Both builders of the results page ask the list they're handed through the same filter.
    runCatching {
        var hooked = 0
        for (member in ::exploreRecommendationAskers.dexMethodList) {
            val method = runCatching { member.toMember() }.getOrNull() ?: continue
            if (method !is Method) continue
            if (Modifier.isStatic(method.modifiers) &&
                method.parameterTypes.count { it == List::class.java } == 1
            ) {
                // The static builder: the one list parameter goes through the filter.
                val listIndex = method.parameterTypes.indexOfFirst { it == List::class.java }
                method.hookMethod {
                    before { param ->
                        try {
                            val kept = ExploreRecommendations.filterUnits(param.args[listIndex])
                            if (kept != null) param.args[listIndex] = kept
                        } catch (e: Exception) {
                            Logger.printException({ "NexAlloy IG explore: filtering results failed" }, e)
                        }
                    }
                }
                hooked++
            } else if (!Modifier.isStatic(method.modifiers) &&
                method.name == "invoke" && method.parameterCount == 2 &&
                method.parameterTypes.all { it == Any::class.java } &&
                method.returnType == Any::class.java
            ) {
                // The merged lambda: its second argument is the list of units.
                method.hookMethod {
                    before { param ->
                        try {
                            val kept = ExploreRecommendations.filterUnits(param.args[1])
                            if (kept != null) param.args[1] = kept
                        } catch (e: Exception) {
                            Logger.printException({ "NexAlloy IG explore: filtering results failed" }, e)
                        }
                    }
                }
                hooked++
            }
        }
        if (hooked == 0) {
            Logger.printException { "NexAlloy IG explore: no results page builder found, You may also like stays" }
        } else {
            Logger.printInfo { "NexAlloy IG explore: filtering $hooked results page builder(s)" }
        }
    }.onFailure { Logger.printException { "NexAlloy IG explore: results builders half not installed" } }

    // A results page holding the block reads as the last one, so no load more button follows it.
    runCatching {
        val more = ::exploreResultsPageMore.memberOrNull as? Method
        val unitsField = ::exploreResultsPageUnitsFields.fieldList.singleOrNull()
        if (more == null || unitsField == null) {
            Logger.printException {
                "NexAlloy IG explore: results page's more-pages answer not found, the load more button stays"
            }
        } else {
            unitsField.isAccessible = true
            more.hookMethod {
                before { param ->
                    try {
                        val units = unitsField.get(param.thisObject) as? List<*> ?: return@before
                        for (unit in units) {
                            if (unit != null && ExploreRecommendations.isRecommendation(unit)) {
                                param.result = false
                                return@before
                            }
                        }
                    } catch (e: Exception) {
                        Logger.printException({ "NexAlloy IG explore: answering the results page failed" }, e)
                    }
                }
            }
            Logger.printInfo { "NexAlloy IG explore: results pages holding the block now read as the last" }
        }
    }.onFailure { Logger.printException { "NexAlloy IG explore: results page half not installed" } }
}

/**
 * The newer search screen's builder: the one static method that holds all three analytics names of
 * that screen — the suggested accounts, their follow chaining unit and the Show more row of recent
 * searches — and takes exactly one list of items (X.C0GZI.A00 on 457.0.0.55.73). The build-time
 * patch asked the same holder, found by the same strings.
 */
private val exploreSuggestionBuilder = findMethodDirect {
    findMethod {
        matcher {
            strings("null_state_suggested_users", "search_follow_chaining_unit", "show_more_recents")
        }
    }.filter { method ->
        (method.accessFlags and DexAccessFlags.STATIC) != 0 &&
            method.paramTypes.count { it.descriptor == "Ljava/util/List;" } == 1
    }.singleOrNull()
        ?: error("expected one static builder of the search screen taking one list, holding the suggestion names")
}

/**
 * The older search screen's section methods, when a build still has them: the void methods holding
 * both suggestion names. 455 dropped that screen, so 457 resolves none; this port only logs them.
 */
@field:io.github.nexalloy.OptionalFingerprint
private val exploreOlderSuggestionSections = findMethodListDirect {
    findMethod {
        matcher { strings("null_state_suggested_users", "search_follow_chaining_unit") }
    }.filter { it.returnType?.descriptor == "V" }
}

/**
 * Instagram's own check of a results unit for the marker the server puts on the You may also like
 * block: the one static single-argument boolean method loading it (X.C0I5v.A02 on 457). The port
 * calls Instagram's check itself rather than reading the marker, exactly as the extension stub the
 * build-time patch filled did.
 */
private val exploreRecommendationCheck = findMethodDirect {
    findMethod {
        matcher { strings("end_of_serp_recommendation") }
    }.filter { method ->
        (method.accessFlags and DexAccessFlags.STATIC) != 0 &&
            method.paramTypes.size == 1 && method.returnType?.descriptor == "Z"
    }.singleOrNull()
        ?: error("expected one static check of a results unit loading end_of_serp_recommendation")
}

/** Every method of the app that asks [exploreRecommendationCheck] about a unit. */
private val exploreRecommendationAskers = findMethodListDirect {
    findMethod { matcher { addInvoke(exploreRecommendationCheck().descriptor) } }
}

/**
 * The results state's reducer: the one static asker of the check that takes its own answer among
 * its parameters, folding a fetched page into the state it's handed (X.C0I6b.A00 on 457). Only its
 * shape matters here: it names the page the last-page hook answers for.
 */
private val exploreRecommendationReducers = findMethodListDirect {
    exploreRecommendationAskers().filter { method ->
        val returns = method.returnType ?: return@filter false
        (method.accessFlags and DexAccessFlags.STATIC) != 0 &&
            method.paramTypes.any { it.descriptor == returns.descriptor }
    }
}

/**
 * The results page's own answer to whether more pages come after it: the one no-argument boolean
 * method the reducer asks on one of the page types it takes (X.C0I5U.EIs on 457). The build-time
 * patch hooked the same answer first thing.
 */
private val exploreResultsPageMore = findMethodDirect {
    val reducer = exploreRecommendationReducers().singleOrNull()
        ?: error("expected one static reducer folding a search results page")
    val pageTypes = reducer.paramTypes.map { it.descriptor }.toSet()
    findMethod {
        matcher {
            addCaller(reducer.descriptor)
            paramCount(0)
            returnType("boolean")
        }
    }.filter { method ->
        (method.accessFlags and DexAccessFlags.STATIC) == 0 &&
            (method.accessFlags and DexAccessFlags.FINAL) != 0 &&
            (method.declaredClass?.descriptor ?: "") in pageTypes
    }.singleOrNull()
        ?: error("expected one final ()Z more-pages answer of the results page the reducer asks")
}

/**
 * The one list of the results page the reducer reads (X.C0I5U.A0B on 457): the single List field
 * of the page class among the reducer's field reads, taken from the reducer's instructions.
 */
private val exploreResultsPageUnitsFields = findFieldListDirect {
    val reducer = exploreRecommendationReducers().singleOrNull()
        ?: error("expected one static reducer folding a search results page")
    val page = exploreResultsPageMore().declaredClassName
    val units = reducer.instructions.mapNotNull { it.fieldRef }
        .filter { it.declaredClassName == page && it.type.descriptor == "Ljava/util/List;" }
        .distinctBy { it.name }
        .singleOrNull()
        ?: error("expected the reducer to read one list of the results page")
    listOf(units)
}

/**
 * Reads a search results unit the way the extension stubs did: Instagram's own check for the
 * block, and the unit's kind against the HEADER constant of its kind enum for the title.
 */
private object ExploreRecommendations {

    /** The check, resolved once the patch installs. */
    var check: Method? = null

    /** The unit's kind getter (the one no-argument answer returning an enum) and its HEADER constant. */
    private var kindGetter: Method? = null
    private var header: Any? = null

    fun resolveHeader(): Boolean {
        return try {
            val check = check ?: return false
            val unitClass = check.parameterTypes.singleOrNull() ?: return false
            val getter = unitClass.declaredMethods
                .filter { it.parameterCount == 0 && !Modifier.isStatic(it.modifiers) && it.returnType.isEnum }
                .singleOrNull() ?: return false
            getter.isAccessible = true
            val constant = getter.returnType.enumConstants?.firstOrNull { (it as? Enum<*>)?.name == "HEADER" }
            if (constant == null) return false
            kindGetter = getter
            header = constant
            true
        } catch (e: Exception) {
            Logger.printException({ "NexAlloy IG explore: reading the results unit's kind failed" }, e)
            false
        }
    }

    /** Whether [unit] is one Instagram marked as the You may also like block. Never throws. */
    fun isRecommendation(unit: Any): Boolean {
        val check = check ?: return false
        return try {
            if (!check.parameterTypes[0].isInstance(unit)) return false
            check.invoke(null, unit) as? Boolean == true
        } catch (e: Exception) {
            false
        }
    }

    /** Whether [unit] is a section title (the unit's kind is the kind enum's HEADER). Never throws. */
    private fun isHeader(unit: Any): Boolean {
        val getter = kindGetter ?: return false
        return try {
            if (!getter.declaringClass.isInstance(unit)) return false
            getter.invoke(unit) == header
        } catch (e: Exception) {
            false
        }
    }

    /**
     * The list of units without the You may also like block and the title in front of it, or null
     * to leave the list as it came (nothing matched, or it wasn't a list). Never changes the list
     * handed in.
     */
    fun filterUnits(units: Any?): ArrayList<Any?>? {
        val list = units as? List<*> ?: return null
        if (list.isEmpty()) return null
        var goes: BooleanArray? = null
        var removed = 0
        for (at in list.indices) {
            val unit = list[at] ?: continue
            if (!isRecommendation(unit)) continue
            if (goes == null) goes = BooleanArray(list.size)
            goes[at] = true
            removed++
            // The block's You may also like title is a unit of its own right before it.
            if (at > 0 && !goes[at - 1] && list[at - 1] != null && isHeader(list[at - 1]!!)) {
                goes[at - 1] = true
                removed++
            }
        }
        if (goes == null) return null
        val kept = ArrayList<Any?>(list.size - removed)
        for (at in list.indices) {
            if (!goes[at]) kept.add(list[at])
        }
        return kept
    }
}

/** The enum-typed instance fields of each item class of the search screen, resolved once. */
private val exploreSuggestionKindFields = ConcurrentHashMap<Class<*>, Optional<List<Field>>>()

/**
 * The search screen's items without the suggested accounts: a new list, or null to leave it as it
 * came (nothing matched, or it wasn't a list). An item goes when any of its enum-typed fields holds
 * the SUGGESTED_USERS kind, the way the extension read the kind by its constant's name.
 */
private fun exploreFilterSuggestedItems(items: Any?): ArrayList<Any?>? {
    val list = items as? List<*> ?: return null
    if (list.isEmpty()) return null
    return list.changedFeedOrNull { item ->
        if (exploreItemKindIs(item, "SUGGESTED_USERS")) null else item
    }
}

/** Whether any enum-typed field of [item] holds a constant named [name]. Never throws. */
private fun exploreItemKindIs(item: Any, name: String): Boolean {
    return try {
        exploreSuggestionKindFields.computeIfAbsent(item.javaClass) { type ->
            Optional.ofNullable(
                type.declaredFields.filter { field ->
                    !Modifier.isStatic(field.modifiers) && field.type.isEnum
                }.onEach { it.isAccessible = true },
            )
        }.orElse(emptyList()).any { field ->
            (field.get(item) as? Enum<*>)?.name == name
        }
    } catch (e: Exception) {
        false
    }
}

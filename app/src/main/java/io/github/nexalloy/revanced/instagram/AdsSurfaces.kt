package io.github.nexalloy.revanced.instagram

import app.morphe.extension.shared.Logger
import io.github.nexalloy.hookMethod
import io.github.nexalloy.morphe.AccessFlags
import io.github.nexalloy.morphe.accessFlags
import io.github.nexalloy.morphe.findMethodDirect
import io.github.nexalloy.morphe.strings
import io.github.nexalloy.patch
import io.github.nexalloy.scopedHook
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.util.Collections
import java.util.WeakHashMap
import io.github.nexalloy.common.changedFeedOrNull
import io.github.nexalloy.morphe.findFieldListDirect
import io.github.nexalloy.morphe.findMethodListDirect
import java.lang.reflect.Modifier
import java.util.ArrayList
import java.util.Optional
import java.util.concurrent.ConcurrentHashMap
import org.luckypray.dexkit.DexAccessFlags
import android.view.View
import io.github.nexalloy.ScopedHook

/**
 * AdsSurfaces: non-feed-surface ad, suggestion and upsell toggles (Explore, Inbox,
 * New Message, Paid Partnership, Plus prompts, Profile suggestions).
 * Consolidates 7 files into one with every top-level patch property unchanged.
 */

// ============================================================================
// From AdsExploreGridPatch.kt
// ============================================================================

/**
 * Empties the grid of posts and reels on the Search tab. Search, recent searches and search
 * results come from other requests and stay.
 *
 * The Search tab's grid comes from Instagram's topical Explore pages, read by one parser (the
 * one method loading "sectional_items" and "session_paging_token" - X.0D9X's
 * unsafeParseFromJson on 457). While this patch is on, every page it hands back leaves with an
 * empty section list and its "more" flags off, so the grid stays empty and nothing more loads
 * on its own. The cursor stays, so Explore doesn't sit on its loading placeholder for good;
 * instead an emptied page would show a load-more row, and that row's button asks a check
 * (X.04Ue.A01 on 457, derived from the picker LoadMoreButton.setViewType hands its state to)
 * which answers false for the row states the Explore fragment (X.0GGz on 457) hands its grid
 * adapter (X.0C3c) - noted while that one builder is on the stack, so the same adapter type
 * drawing another page (a location's among them) keeps its own row.
 *
 * The page's section list and "more" flags are the only obfuscated 457 names held nowhere in a
 * string (X.086M's A06, A09 and A0A), so together with the fragment and adapter names the
 * patch is version-guarded to 457.0.0.55.73. Every resolution fails closed with a log.
 */
val InstagramHideExploreGrid = patch(
    name = "Hide the Explore grid",
    description = "Empties the grid of posts and reels on the Search tab. Search, recent " +
        "searches and search results stay. Instagram 457 and 459.",
    use = false,
    supportedVersions = instagramVersions,
) {
    // 1. The pages: every page the parser hands back leaves empty, with nothing more behind it.
    val parser = ::explorePageParser.memberOrNull as? Method
    val pageClass = IgxReflect.classOrNull(classLoader, if (installedVersionName == INSTAGRAM_459) "X.09D1" else EXPLORE_PAGE_CLASS)
        ?.takeIf { parser?.returnType?.isAssignableFrom(it) == true }
    val pageFields = pageClass?.let(::explorePageFields)
    if (parser == null || pageClass == null || pageFields == null) {
        Logger.printException {
            "NexAlloy IG explore grid: Explore page parser or its page's fields not found, the grid stays"
        }
    } else {
        val (sections, moreAvailable, autoLoadMore) = pageFields
        parser.hookMethod {
            after { param ->
                val page = param.result ?: return@after
                if (!pageClass.isInstance(page)) return@after
                try {
                    sections.set(page, ArrayList<Any?>())
                    moreAvailable.setBoolean(page, false)
                    autoLoadMore.setBoolean(page, false)
                } catch (e: Exception) {
                    Logger.printException({ "NexAlloy IG explore grid: emptying an Explore page failed" }, e)
                }
            }
        }
        Logger.printInfo { "NexAlloy IG explore grid: every Explore page the parser reads leaves empty" }
    }

    // 2. The load-more row: its check answers false for the states the Explore fragment hands over.
    val check = ::exploreRowCheck.memberOrNull as? java.lang.reflect.Method
    val site = ::exploreGridAdapterSite.memberOrNull as? java.lang.reflect.Method
    val adapterCtor = runCatching { ::exploreGridAdapterConstructor.constructor }.getOrNull()
    if (check == null || site == null || adapterCtor == null) {
        Logger.printException {
            "NexAlloy IG explore grid: load-more row not found, a + row would follow the empty grid"
        }
    } else {
        val stateIndex = adapterCtor.parameterTypes.indexOfFirst { it == check.parameterTypes[0] }
        if (stateIndex < 0) {
            Logger.printException {
                "NexAlloy IG explore grid: the grid adapter takes no row state, the + row stays"
            }
        } else {
            // Only the Explore fragment's own builder notes its state, so the same adapter type
            // drawing another page (a location's among them) keeps its own load-more row.
            val hookedLoadMore = IgAdScope.after(listOf(site), listOf(adapterCtor)) { inner ->
                inner.args.getOrNull(stateIndex)?.let { exploreStates.put(it, true) }
            }
            if (hookedLoadMore > 0) {
                check.hookMethod {
                    before { param ->
                        if (param.args[0] != null && exploreStates.containsKey(param.args[0])) {
                            param.result = false
                        }
                    }
                }
                Logger.printInfo { "NexAlloy IG explore grid: the + row hides on the emptied grid" }
            }
        }
    }
}

internal const val EXPLORE_PAGE_CLASS = "X.086M"

/** The Explore fragments' load-more row states, held weakly the way the extension held them. */
private val exploreStates: MutableMap<Any, Boolean> =
    Collections.synchronizedMap(WeakHashMap<Any, Boolean>())

/**
 * The page's three fields (X.086M on 457): its section list, and its two "more" flags. Fixed
 * names, validated against the concrete model. The parser declares its result as Object.
 */
private fun explorePageFields(page: Class<*>): Triple<Field, Field, Field>? =
    runCatching {
        val listField = page.getDeclaredField("A06")
        val moreField = page.getDeclaredField("A09")
        val autoField = page.getDeclaredField("A0A")
        if (listField.type != List::class.java ||
            moreField.type != Boolean::class.javaPrimitiveType ||
            autoField.type != Boolean::class.javaPrimitiveType
        ) {
            return null
        }
        listOf(listField, moreField, autoField).forEach { it.isAccessible = true }
        Triple(listField, moreField, autoField)
    }.getOrNull()

// --- fingerprints, verified against 457.0.0.55.73 ---

/**
 * The topical Explore page's JSON parser: the one method loading "sectional_items" and
 * "session_paging_token", the keys of the page it reads (X.0D9X's unsafeParseFromJson on
 * 457). Located by its own string literals, not by name.
 */
internal val explorePageParser = findMethodDirect {
    findMethod {
        matcher {
            name("unsafeParseFromJson")
            strings("session_paging_token")
        }
    }.single()
}

/** The load-more button's own state picker: setViewType takes the state first and hands it over. */
private val exploreSetViewType = findMethodDirect {
    findMethod {
        matcher {
            name("setViewType")
            declaredClass("com.instagram.ui.widget.loadmore.LoadMoreButton")
            paramCount(2)
        }
    }.single()
}

/**
 * The load-more row's check: the static (state) boolean of the picker class
 * LoadMoreButton.setViewType hands its state to (X.04Ue.A01 on 457), the one that answers
 * whether a list shows the row at all. Derived from the button's own code, so no class or
 * method name is fixed for it.
 */
private val exploreRowCheck = findMethodDirect {
    val setViewType = exploreSetViewType()
    val state = setViewType.paramTypeNames.first()
    val pickers = setViewType.instructions.orEmpty()
        .mapNotNull { it.methodRef }
        .filter { it.returnTypeName == "java.lang.Integer" && it.paramTypeNames == listOf(state) }
        .map { it.className }
        .distinct()
        .single()
    findMethod {
        matcher {
            declaredClass(pickers)
            paramTypes(state)
            returnType("boolean")
            accessFlags(AccessFlags.STATIC)
        }
    }.single()
}

/**
 * The Explore fragment's grid adapter (X.0C3c on 457): the constructor that takes the
 * load-more row state, the same type the row check takes. The class name is an obfuscated 457
 * name held nowhere in a string, so it's fixed here and the patch is version-guarded.
 */
private val exploreGridAdapterConstructor = findMethodDirect {
    val modern = isInstagram459
    val state = exploreSetViewType().paramTypeNames.first()
    findMethod {
        matcher {
            declaredClass(if (modern) "X.0D8H" else "X.0C3c")
            name("<init>")
        }
    }.filter { it.paramTypeNames.contains(state) }.single()
}

/**
 * Where the Explore fragment (X.0GGz on 457, another obfuscated name fixed here) builds its
 * grid adapter: the one method of the fragment that calls that adapter's constructor. The
 * scoped hook on the constructor only fires while this method is on the stack.
 */
private val exploreGridAdapterSite = findMethodDirect {
    val modern = isInstagram459
    findMethod {
        matcher { declaredClass(if (modern) "X.0J6m" else "X.0GGz") }
    }.filter { method ->
        method.instructions.orEmpty().any {
            it.methodRef?.name == "<init>" && it.methodRef?.className == (if (modern) "X.0D8H" else "X.0C3c")
        }
    }.single()
}

// ============================================================================
// From AdsExplorePersonalizationPatch.kt
// ============================================================================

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

    // Only the results state builder (one List parameter) filters the fetched page here.
    // The other asker is a Redex-merged Compose Function2.invoke(Object, Object) whose second
    // argument is the Composer (not a List): hooking it fired an Xposed bridge on every
    // recomposition without ever seeing a unit list, and double-filtered the same page when
    // the builder and lambda shared one.
    runCatching {
        var hooked = 0
        for (member in ::exploreRecommendationAskers.dexMethodList) {
            val method = runCatching { member.toMember() }.getOrNull() ?: continue
            if (method !is Method) continue
            if (Modifier.isStatic(method.modifiers) &&
                method.parameterTypes.count { it == List::class.java } == 1
            ) {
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

// ============================================================================
// From AdsInboxSuggestionsPatch.kt
// ============================================================================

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
        "Instagram 457 and 459.",
    use = false,
    supportedVersions = instagramVersions,
) {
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
        // The sort (X.0NNu.A00 on 457, X.0OOB.A00 on 459) is shared with the recipient picker
        // and the Share Sheet's "More suggestions" sort. Restrict to calls made inside
        // DirectSearchInboxSeeAllFragment so Share Sheet suggestions stay untouched.
        val outers = ::inboxSeeAllSortCallers.dexMethodList
            .mapNotNull { data -> runCatching { data.toMethod() }.getOrNull() }
        val scoped = if (outers.isEmpty()) 0 else IgAdScope.before(outers, listOf(sort)) { param ->
            try {
                val people = param.args[1] as? List<*> ?: return@before
                if (people.isNotEmpty()) param.args[1] = ArrayList<Any?>()
            } catch (e: Exception) {
                Logger.printException({ "NexAlloy IG inbox suggestions: filtering More suggestions failed" }, e)
            }
        }
        if (scoped == 0) {
            Logger.printException {
                "NexAlloy IG inbox suggestions: Messages search entry not found, More suggestions left alone"
            }
        } else {
            Logger.printInfo { "NexAlloy IG inbox suggestions: More suggestions in Messages search comes out empty" }
        }
    }
}

/** The single method of the Messages "See all" fragment that calls the More suggestions sort. */
private val inboxSeeAllSortCallers = findMethodListDirect {
    findMethod {
        matcher {
            declaredClass("instagram.features.direct.inbox.fragment.DirectSearchInboxSeeAllFragment")
            addInvoke(inboxSearchSuggestionsSort().descriptor)
        }
    }
}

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
    val modern = isInstagram459
    findMethod {
        matcher {
            declaredClass(if (modern) "X.07DK" else "X.02Ds")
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

// ============================================================================
// From AdsNewMessagePatch.kt
// ============================================================================

/**
 * Takes the New message button off the top bar of your messages, and the Suggested people off the
 * New message screen and the new group picker. Search still works: a search with text in it lists
 * its matches as before.
 *
 * The build-time original was two switches, both starting off; this port is a pure switch with no
 * UI, so both halves are always on together (fixed default). The same row controller elsewhere,
 * such as the share sheet, is never marked and keeps its rows.
 */
val InstagramHideNewMessageButton = patch(
    name = "Hide New message button and suggestions",
    description = "Takes the New message button off the top of your messages, and the Suggested people " +
        "off the New message screen and the new group picker. Searching for someone still works.",
    use = false,
    supportedVersions = instagramVersions,
) {
    // --- 1. The New message button on the newer inbox top bar (IgdsActionBar) ---

    runCatching {
        val binder = ::newMessageBinder.memberOrNull as? Method
        val makers = ::newMessageModelMakers.dexMethodList
            .map { runCatching { it.toMember() }.getOrNull() }
            .filterIsInstance<Method>()
        if (binder == null || makers.isEmpty()) {
            Logger.printException {
                "NexAlloy IG new message: bar binder or action model maker not found, the button stays"
            }
        } else if (makers.size > 1) {
            Logger.printException {
                "NexAlloy IG new message: ${makers.size} methods make the New message action, " +
                    "the button stays rather than the wrong one go"
            }
        } else {
            val maker = makers[0]
            maker.hookMethod {
                after { param ->
                    val model = param.result ?: return@after
                    newMessageMarkedModels[model] = true
                }
            }
            binder.hookMethod {
                before { param ->
                    try {
                        val button = param.args[0] as? View ?: return@before
                        val model = param.args.getOrNull(1)
                        if ((model == null || !newMessageMarkedModels.containsKey(model)) &&
                            newMessageHiddenButtons.remove(button) != null
                        ) {
                            // Restore before the original binder runs, so it can set whatever
                            // visibility (VISIBLE or INVISIBLE) the new action actually needs.
                            button.visibility = View.VISIBLE
                        }
                    } catch (e: Exception) {
                        Logger.printException({ "NexAlloy IG new message: restoring a reused button failed" }, e)
                    }
                }
                after { param ->
                    try {
                        val button = param.args[0] as? View ?: return@after
                        val model = param.args.getOrNull(1) ?: return@after
                        if (newMessageMarkedModels.containsKey(model)) {
                            button.visibility = View.GONE
                            newMessageHiddenButtons[button] = true
                        }
                    } catch (e: Exception) {
                        Logger.printException({ "NexAlloy IG new message: hiding the button failed" }, e)
                    }
                }
            }
            Logger.printInfo { "NexAlloy IG new message: leaving the button off the inbox top bar" }
        }
    }.onFailure { Logger.printException { "NexAlloy IG new message: button half not installed" } }

    // --- 2. The Suggested people on the New message and new group pickers ---

    runCatching {
        val rowsMarker = ::newMessageRowsMarker.memberOrNull as? Method
        val suggested = ::newMessageRowsSuggested.memberOrNull as? Method
        val results = ::newMessageRowsResults.memberOrNull as? Method
        val pickerInit = ::newMessagePickerInit.memberOrNull
        if (rowsMarker == null || suggested == null || results == null || pickerInit == null) {
            Logger.printException {
                "NexAlloy IG new message: recipient picker not found, the Suggested people stay"
            }
        } else {
            val rowsClass = rowsMarker.declaringClass
            pickerInit.hookMethod {
                after { param ->
                    try {
                        val controller = param.thisObject ?: return@after
                        var walker: Class<*>? = controller.javaClass
                        while (walker != null) {
                            for (field in walker.declaredFields) {
                                if (Modifier.isStatic(field.modifiers) || field.type != rowsClass) continue
                                field.isAccessible = true
                                val rows = field.get(controller) ?: continue
                                newMessagePickerRows[rows] = true
                            }
                            walker = walker.superclass
                        }
                    } catch (e: Exception) {
                        Logger.printException({ "NexAlloy IG new message: marking the picker's rows failed" }, e)
                    }
                }
            }
            suggested.hookMethod {
                before { param ->
                    val rows = param.thisObject
                    if (rows != null && newMessagePickerRows.containsKey(rows)) {
                        param.args[0] = emptyList<Any?>()
                    }
                }
            }
            results.hookMethod {
                before { param ->
                    val rows = param.thisObject ?: return@before
                    if (!newMessagePickerRows.containsKey(rows)) return@before
                    val query = param.args[0] as? String
                    if (query.isNullOrEmpty()) param.args[1] = emptyList<Any?>()
                }
            }
            Logger.printInfo { "NexAlloy IG new message: leaving the Suggested people out of the pickers" }
        }
    }.onFailure { Logger.printException { "NexAlloy IG new message: picker half not installed" } }
}

/** The models this hid, held weakly, so one the bar hands another action shows again. */
private val newMessageMarkedModels: MutableMap<Any, Boolean> =
    Collections.synchronizedMap(WeakHashMap<Any, Boolean>())

/** The buttons this hid, held weakly, so one the bar reuses comes back visible. */
private val newMessageHiddenButtons: MutableMap<View, Boolean> =
    Collections.synchronizedMap(WeakHashMap<View, Boolean>())

/** The pickers' row controllers, held weakly so a closed picker lets its controller go. */
private val newMessagePickerRows: MutableMap<Any, Boolean> =
    Collections.synchronizedMap(WeakHashMap<Any, Boolean>())

/**
 * The newer inbox top bar's binder: the one method of Instagram's IgdsActionBar (a name the
 * layouts keep) that takes an ImageView and an action model and sets the button's tap listener
 * (IgdsActionBar.A00 on 457.0.0.55.73). The build-time patch bound the same place.
 */
private val newMessageBinder = findMethodDirect {
    findMethod {
        matcher {
            declaredClass("com.instagram.igds.components.actionbar.IgdsActionBar")
            addInvoke("Landroid/view/View;->setOnClickListener(Landroid/view/View\$OnClickListener;)V")
            paramCount(2)
            returnType("void")
        }
    }.filter { method ->
        (method.accessFlags and DexAccessFlags.STATIC) == 0 &&
            method.paramTypes[0].descriptor == "Landroid/widget/ImageView;"
    }.singleOrNull()
        ?: error("expected one IgdsActionBar binder taking an ImageView and an action model")
}

/** What Instagram logs when the New message button in the inbox's top bar is tapped. */
private const val NEW_MESSAGE_TAPPED = "direct_new_message_button_tapped"

/**
 * The New message tap: the one no-argument instance method that logs [NEW_MESSAGE_TAPPED]
 * (X.C01Qn.A07 on 457). The build-time patch found the same tap the same way.
 */
private val newMessageTap = findMethodDirect {
    findMethod {
        matcher { strings(NEW_MESSAGE_TAPPED) }
    }.filter { method ->
        (method.accessFlags and DexAccessFlags.STATIC) == 0 &&
            method.paramTypes.isEmpty() && method.returnType?.descriptor == "V"
    }.singleOrNull()
        ?: error("expected one New message tap logging $NEW_MESSAGE_TAPPED")
}

/**
 * The methods that start a new message: the no-argument instance void callers of the tap. The
 * inbox header's is the one the bar's lambda reaches (X.C01OZ.A0F on 457); another surface has one
 * of its own, and the maker filter below tells the bar's model maker from anything it makes.
 */
private val newMessageStarts = findMethodListDirect {
    findMethod { matcher { addInvoke(newMessageTap().descriptor) } }
        .filter { method ->
            (method.accessFlags and DexAccessFlags.STATIC) == 0 &&
                method.paramTypes.isEmpty() && method.returnType?.descriptor == "V"
        }
}

/**
 * The Function0 lambda classes that start a new message: the no-argument invoke methods calling
 * one of the starts, on a class that implements kotlin's Function0 (X.08KI's invoke, whose case 0
 * reaches the inbox header's start, on 457).
 */
private val newMessageTapLambdas = findMethodListDirect {
    newMessageStarts().flatMap { start ->
        findMethod { matcher { addInvoke(start.descriptor) } }
            .filter { invoke ->
                invoke.name == "invoke" && invoke.paramTypes.isEmpty() &&
                    invoke.declaredClass?.interfaces?.any { it.descriptor == "Lkotlin/jvm/functions/Function0;" } == true
            }
    }.distinctBy { it.descriptor }
}

/**
 * The New message action model's makers: the methods that create one of the start-reaching lambdas
 * and answer the bar's action model type (X.C02Gv.A06 on 457, which creates the lambda the tap
 * reaches the inbox header through). The build-time patch bound the same maker by the same two
 * facts, plus the case number its switch analysis read; here more than one maker refuses rather
 * than hide the wrong button.
 */
private val newMessageModelMakers = findMethodListDirect {
    if (isInstagram459) {
        // The inbox action uses a FunctionReferenceImpl on 459.
        val action = newMessageBinder().paramTypeNames[1]
        return@findMethodListDirect findMethod {
            matcher {
                declaredClass("X.07GE")
                name("A06")
                returnType(action)
            }
        }.filter { method -> method.instructions.any { it.methodRef?.className == "X.08Ln" } }
    }
    val actionType = newMessageBinder().paramTypes[1].descriptor
    newMessageTapLambdas().flatMap { lambda ->
        findMethod { matcher { declaredClass(lambda.className); name("<init>") } }
            .filter { ctor ->
                ctor.paramTypes.map { it.descriptor } == listOf("Ljava/lang/Object;", "I")
            }
            .flatMap { ctor ->
                findMethod { matcher { addInvoke(ctor.descriptor) } }
                    .filter { maker -> maker.returnType?.descriptor == actionType }
            }
    }.distinctBy { it.descriptor }
}

/** The row key only the recipient row controller builds. */
private const val COMMUNITY_ROW = "_community_row_"

/**
 * A method of the recipient row controller: the only class of the app that loads [COMMUNITY_ROW]
 * (marked by its own class here, so the class name can be read off the match).
 */
private val newMessageRowsMarker = findMethodDirect {
    findMethod {
        matcher { strings(COMMUNITY_ROW) }
    }.distinctBy { it.className }.singleOrNull()
        ?: error("expected exactly one class loading $COMMUNITY_ROW")
}

/**
 * The row controller's list of suggestions: the one instance (List)V method of its class, the
 * people Instagram suggests before anything is typed.
 */
private val newMessageRowsSuggested = findMethodDirect {
    findMethod {
        matcher {
            declaredClass(newMessageRowsMarker().className)
            paramTypes("java.util.List")
            returnType("void")
        }
    }.filter { (it.accessFlags and DexAccessFlags.STATIC) == 0 }
        .singleOrNull()
        ?: error("expected one (List)V list of suggestions in the recipient row controller")
}

/**
 * The row controller's list of matches: the one instance (String, List)V method of its class, the
 * people matching what you type.
 */
private val newMessageRowsResults = findMethodDirect {
    findMethod {
        matcher {
            declaredClass(newMessageRowsMarker().className)
            paramTypes("java.lang.String", "java.util.List")
            returnType("void")
        }
    }.filter { (it.accessFlags and DexAccessFlags.STATIC) == 0 }
        .singleOrNull()
        ?: error("expected one (String, List)V list of matches in the recipient row controller")
}

/** What the pickers' own controller says when it's built without its list. */
private const val PICKER_ADAPTER = "igRecyclerViewAdapter must not be null"

/**
 * The pickers' controller's constructor: the one constructor loading [PICKER_ADAPTER], which makes
 * the recipient row controller and keeps it in a field. The share sheet's controller never loads
 * it, so its rows are never marked.
 */
private val newMessagePickerInit = findMethodDirect {
    val modern = isInstagram459
    findMethod {
        matcher {
            if (modern) declaredClass("X.0JUe") else strings(PICKER_ADAPTER)
            name("<init>")
        }
    }.singleOrNull()
        ?: error("expected one picker controller constructor loading the adapter log")
}

// ============================================================================
// From AdsPaidPartnershipPatch.kt
// ============================================================================

/**
 * Leaves reels with a Paid partnership label, and ones Instagram marks as boosted, out of the
 * Reels tab. Reels you went to see — from a profile, a hashtag, Saved or a chat — keep their reels
 * as they came, so a reel you tapped always opens.
 *
 * Two things about a reel's post decide it, both fields Instagram already parsed from the page:
 * is_paid_partnership, the flag Instagram's own Paid partnership label reads (true drops the reel),
 * and boosted_status, the state of the boost its owner bought (only boosted, running now, and
 * finished, run to its end, drop it, case ignored as Instagram ignores it). Sponsored ads are the
 * ads patches' to remove, not this one's.
 *
 * A page where every reel would go keeps every item, so the viewer always has a reel to stand on.
 * The build-time original was one switch starting off; this port is a pure switch with no UI, on
 * when the patch is (fixed default). Only the Reels tab's own viewers are filtered, by the module
 * name the viewer's callback carries — HushGram also excluded chat viewers whose Blend shares the
 * tab's module name through a config bridge; that exclusion is not ported (the SeenReels port made
 * the same call), so a Blend opened from a chat gets its partnership reels filtered too.
 */
val InstagramHidePaidPartnershipReels = patch(
    name = "Hide paid partnership Reels",
    description = "Leaves out reels with a Paid partnership label, and reels Instagram marks as boosted, " +
        "from the Reels tab. Reels you open from a profile, a hashtag, Saved or a chat still play.",
    use = false,
    supportedVersions = instagramVersions,
) {
    val partnership = ::partnershipFlagGetter.memberOrNull as? Method
    val boosted = ::partnershipBoostGetter.memberOrNull as? Method
    if (partnership == null || boosted == null) {
        Logger.printException {
            "NexAlloy IG partnership reels: Media's paid partnership or boost getters not found, reels stay"
        }
        return@patch
    }
    partnership.isAccessible = true
    boosted.isAccessible = true
    val mediaClass = runCatching {
        Class.forName(if (classLoader.isInstagram459) MEDIA_459 else PARTNERSHIP_MEDIA_CLASS, false, classLoader)
    }.getOrElse {
        Logger.printException({ "NexAlloy IG partnership reels: no $PARTNERSHIP_MEDIA_CLASS, reels stay" }, it as? Exception)
        return@patch
    }
    PartnershipReels.partnershipGetter = partnership
    PartnershipReels.boostedGetter = boosted
    PartnershipReels.mediaClass = mediaClass

    // Where each page of the Reels viewer comes in: the callback that knows the viewer's module
    // name, and the page fetchers it asks for the page and its fallback.
    val callback = ::partnershipPageCallback.memberOrNull as? Method
    if (callback == null) {
        Logger.printException { "NexAlloy IG partnership reels: Reels page callback not found, pages not filtered" }
        return@patch
    }
    val pageInterface = callback.parameterTypes.singleOrNull()
    if (pageInterface == null || !pageInterface.isInterface) {
        Logger.printException { "NexAlloy IG partnership reels: page callback takes no single interface, pages not filtered" }
        return@patch
    }
    val fetchers = ::partnershipPageFetchers.dexMethodList
        .map { runCatching { it.toMember() }.getOrNull() }
        .filterIsInstance<Method>()
        .filter { !Modifier.isAbstract(it.modifiers) && pageInterface.isAssignableFrom(it.declaringClass) }
    if (fetchers.isEmpty()) {
        Logger.printException { "NexAlloy IG partnership reels: no page fetchers found, pages not filtered" }
        return@patch
    }

    callback.hookReelsPages(fetchers, PartnershipReels::page)
    Logger.printInfo { "NexAlloy IG partnership reels: filtering ${fetchers.size} page fetcher(s)" }
}

/** The model of a Reels item's post, a name Instagram keeps. */
private const val PARTNERSHIP_MEDIA_CLASS = "com.instagram.feed.media.Media"

/**
 * The module names of the Reels tab's viewer, the only pages this filters: "clips_viewer_" and the
 * source of each lane the tab offers. Copied from PaidPartnershipReels.PICKED_BY_INSTAGRAM, the
 * same list the SeenReels store keeps. Any other name is a viewer the user opened on a reel or a
 * place they chose.
 */
private val PARTNERSHIP_PICKED_BY_INSTAGRAM = setOf(
    "clips_viewer_clips_tab",
    "clips_viewer_homecoming_fyp",
    "clips_viewer_clips_connected",
    "clips_viewer_clips_location",
    "clips_viewer_friends_lane",
    "clips_viewer_trending_only",
    "clips_viewer_clips_shop_lane",
    "clips_viewer_clips_ads_only",
    "clips_viewer_social_debug",
    "clips_viewer_clips_voice_translation_dogfooding",
    "clips_viewer_clips_translated_stickers_dogfooding",
    "clips_viewer_clips_translated_closed_captions_dogfooding",
    "clips_viewer_clips_blend",
)

/**
 * The Reels viewer's network callback: the one method loading its trace name
 * (X.05YF.A0G on 457.0.0.55.73), taking the page interface. Same fingerprint the SeenReels port
 * and the build-time patch's findReelsPage used.
 */
private val partnershipPageCallback = findMethodDirect {
    findMethod { matcher { strings("clips_delivery_prefetch") } }.singleOrNull()
        ?: error("expected one Reels page callback loading clips_delivery_prefetch")
}

/**
 * The page interface's (UserSession)List methods and every method of that name and shape in the
 * app: the interface's own declarations and each implementing class's — the page and its fallback.
 */
private val partnershipPageFetchers = findMethodListDirect {
    val pageInterface = partnershipPageCallback().paramTypeNames.single()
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

/**
 * Media's getter for is_paid_partnership: Instagram's models read a field from the tree the server
 * sent by the Java hash of its name, so the getter holds that hash as a constant however the
 * release shortened the getter's own name (Media.A59 on 457, answering Boolean).
 * The build-time patch found the same getter the same way.
 */
private val partnershipFlagGetter = findMethodDirect {
    if (isInstagram459) return@findMethodDirect getClassData(MEDIA_459)!!.methods.single { it.name == "Chw" }
    findMethod {
        matcher {
            declaredClass(PARTNERSHIP_MEDIA_CLASS)
            paramCount(0)
            returnType("java.lang.Boolean")
            addUsingNumber("is_paid_partnership".hashCode())
        }
    }.filter { (it.accessFlags and DexAccessFlags.PUBLIC) != 0 }
        .singleOrNull()
        ?: error("expected one public Media getter answering Boolean for is_paid_partnership")
}

/** Media's getter for boosted_status, answering String, found the same way (Media.A6v on 457). */
private val partnershipBoostGetter = findMethodDirect {
    if (isInstagram459) return@findMethodDirect getClassData(MEDIA_459)!!.methods.single { it.name == "Ci8" }
    findMethod {
        matcher {
            declaredClass(PARTNERSHIP_MEDIA_CLASS)
            paramCount(0)
            returnType("java.lang.String")
            addUsingNumber("boosted_status".hashCode())
        }
    }.filter { (it.accessFlags and DexAccessFlags.PUBLIC) != 0 }
        .singleOrNull()
        ?: error("expected one public Media getter answering String for boosted_status")
}

/**
 * Filters a page of the Reels tab: a new list without the paid partnership and boosted reels, or
 * null to leave the page as it came (not the tab's viewer, nothing matched, every reel on it
 * matched so the page is kept whole and the viewer always has a reel to stand on, or anything went
 * wrong). Never changes the list handed in, and never throws.
 */
private object PartnershipReels {

    var partnershipGetter: Method? = null
    var boostedGetter: Method? = null
    var mediaClass: Class<*>? = null

    /** The Reels item classes' single Media (post) field, resolved on first use. */
    private val mediaFields = ConcurrentHashMap<Class<*>, Optional<Field>>()

    /** boosted_status values that say the boost delivered: running now, and run to its end. */
    private val BOOST_RAN = setOf("boosted", "finished")

    fun page(items: List<*>?, module: String?): ArrayList<Any?>? {
        if (items == null || items.isEmpty() || module == null) return null
        if (module !in PARTNERSHIP_PICKED_BY_INSTAGRAM) return null
        return try {
            val goes = BooleanArray(items.size)
            var matched = 0
            var reels = 0
            for (at in items.indices) {
                val media = mediaOf(items[at]) ?: continue
                reels++
                if (goesFor(media)) {
                    goes[at] = true
                    matched++
                }
            }
            if (matched == 0 || matched == reels) return null
            val kept = ArrayList<Any?>(items.size - matched)
            for (at in items.indices) {
                if (!goes[at]) kept.add(items[at])
            }
            kept
        } catch (e: Exception) {
            Logger.printException({ "NexAlloy IG partnership reels: reading a page failed" }, e)
            null
        }
    }

    /** Why the reel carrying [media] goes: paid partnership, or a boost that delivered. */
    private fun goesFor(media: Any): Boolean {
        val partnership = partnershipGetter ?: return false
        val boosted = boostedGetter ?: return false
        if (partnership.readIgField(media, "is_paid_partnership") as? Boolean == true) return true
        val status = boosted.readIgField(media, "boosted_status") as? String ?: return false
        return BOOST_RAN.any { it.equals(status, ignoreCase = true) }
    }

    /** The post a Reels item carries, or null for anything that isn't a reel with one. */
    private fun mediaOf(item: Any?): Any? {
        if (item == null) return null
        val media = mediaClass ?: return null
        val field = mediaFields.computeIfAbsent(item.javaClass) { type ->
            Optional.ofNullable(mediaFieldOf(type, media))
        }.orElse(null) ?: return null
        return runCatching { field.get(item) }.getOrNull()
    }

    /** The one instance field of [type]'s class hierarchy holding a Media, or null. */
    private fun mediaFieldOf(type: Class<*>, mediaClass: Class<*>): Field? {
        var walker: Class<*>? = type
        val fields = ArrayList<Field>()
        while (walker != null) {
            walker.declaredFields.filterTo(fields) {
                !Modifier.isStatic(it.modifiers) && it.type == mediaClass
            }
            walker = walker.superclass
        }
        return fields.singleOrNull()?.apply { isAccessible = true }
    }
}

// ============================================================================
// From AdsPlusUpsellPatch.kt
// ============================================================================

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
 * Restricted to the two reviewed Instagram releases.
 */
val InstagramHidePlusPrompts = patch(
    name = "Hide Instagram Plus prompts",
    description = "Takes Instagram's offers to try Plus out of chats, stories and menus. " +
        "Nothing that comes with Plus is turned on. Instagram 457 and 459.",
    use = false,
    supportedVersions = instagramVersions,
) {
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

// ============================================================================
// From AdsProfileSuggestionsPatch.kt
// ============================================================================

/**
 * Takes the accounts Instagram suggests off profiles: Suggested for you and the person-plus
 * (Discover people) button off a profile's action row, the standalone row of suggested accounts
 * out of the profile header, and - through the two arguments Instagram's own code reads - the
 * Suggested for you fetch and the Suggested tab off the follow lists. Bios, counts and posts
 * stay.
 *
 * The obfuscated 457 names the inline row's model and the action row's binder (X.0CnK and
 * X.0CkR) can't be found through string literals, so the patch is version-guarded to
 * 457.0.0.55.73. Everything else resolves by shape or by string literal, and every resolution
 * fails closed with a log, one part at a time.
 */
val InstagramHideProfileSuggestions = patch(
    name = "Hide suggested people on profiles",
    description = "Takes Suggested for you, the person-plus button and the header's own row of " +
        "suggested accounts off profiles, and the Suggested for you fetch and Suggested tab off " +
        "the follow lists. Bios, counts and posts stay. Instagram 457 and 459.",
    use = false,
    supportedVersions = instagramVersions,
) {
    // 1. The action row's inline suggestions: the model's show flag is answered false.
    val rowModelCtor = runCatching { ::profileInlineRowModelConstructor.constructor }.getOrNull()
    if (rowModelCtor == null ||
        rowModelCtor.parameterCount != PROFILE_ROW_MODEL_PARAMETER_COUNT ||
        rowModelCtor.parameterTypes[PROFILE_ROW_MODEL_SHOW_FLAG_INDEX] != Boolean::class.javaPrimitiveType
    ) {
        Logger.printException {
            "NexAlloy IG profile suggestions: action row's model not found, its inline suggestions stay"
        }
    } else {
        rowModelCtor.hookMethod {
            before { param -> param.args[PROFILE_ROW_MODEL_SHOW_FLAG_INDEX] = false }
        }
        Logger.printInfo { "NexAlloy IG profile suggestions: the action row's inline suggestions go" }
    }

    // 2. The person-plus button: hidden right after the action row sets it up.
    val binder = ::profileActionRowBinder.memberOrNull
    val buttonSetup = ::profileChainingButtonSetup.memberOrNull
    if (binder == null || buttonSetup == null) {
        Logger.printException {
            "NexAlloy IG profile suggestions: action row binder or button setup not found, the person-plus button stays"
        }
    } else {
        binder.hookMethod(scopedHook(buttonSetup) {
            after { inner ->
                (inner.thisObject as? View)?.visibility = View.GONE
            }
        })
        Logger.printInfo { "NexAlloy IG profile suggestions: the person-plus button goes" }
    }

    // 3. The header's standalone row of suggestions: its type is never added to the row list.
    // The fingerprint identifies <clinit>, which has no reflection Member.
    val enumClass = runCatching {
        classLoader.loadClass(::profileHeaderRowTypesSetup.dexMethod.declaredClassName)
    }.getOrNull()
    val standaloneRow = enumClass?.let { profileStandaloneRowType(it, classLoader) }
    if (standaloneRow == null) {
        Logger.printException {
            "NexAlloy IG profile suggestions: header row types not found, the standalone suggestions row stays"
        }
    } else {
        val (rowTypeValue, collectorInterface) = standaloneRow
        val collectors = ::profileRowTypeCollectors.dexMethodList
            .map { runCatching { it.toMember() }.getOrNull() }
            .filterIsInstance<java.lang.reflect.Method>()
            .filter { collectorInterface.isAssignableFrom(it.declaringClass) && it.declaringClass != collectorInterface }
        val headerBuild = ::profileHeaderRowTypeBuilder.memberOrNull as? java.lang.reflect.Method
        if (collectors.isEmpty() || headerBuild == null || Modifier.isAbstract(headerBuild.modifiers)) {
            Logger.printException {
                "NexAlloy IG profile suggestions: profile header row builder not found, the standalone suggestions row stays"
            }
        } else {
            // The collector interface's AMP(int)/A9q(int) is shared by ~120 BinderGroups across
            // the app (viewType 6 belongs to notifications and shimmer rows too). Only filter
            // calls made while the profile header builds its own row types, on the exact
            // collector instance passed into that build.
            val hookedCollectors = IgAdScope.before(listOf(headerBuild), collectors) { param ->
                val expectedCollector = outerParam.args.getOrNull(0)
                if (param.thisObject === expectedCollector && param.args.getOrNull(0) == rowTypeValue) {
                    param.result = null
                }
            }
            Logger.printInfo {
                "NexAlloy IG profile suggestions: the standalone suggestions row leaves the profile header only ($hookedCollectors scoped collector methods)"
            }
        }
    }

    // 4. The follow lists: never ask for accounts to suggest, never add the Suggested tab.
    val onCreates = listOfNotNull(
        ::profileFollowListFetchOnCreate.memberOrNull as? java.lang.reflect.Method,
        ::profileUnifiedFollowOnCreate.memberOrNull as? java.lang.reflect.Method,
    )
    val answeredFalse = hookFollowListGates(onCreates)
    if (!answeredFalse) {
        Logger.printException {
            "NexAlloy IG profile suggestions: android.os.BaseBundle.getBoolean not found, the follow lists still suggest"
        }
    }
}

/** The action row's model (X.0CnK on 457) builds with twelve arguments, its show flag the ninth. */
private const val PROFILE_ROW_MODEL_PARAMETER_COUNT = 12
private const val PROFILE_ROW_MODEL_SHOW_FLAG_INDEX = 8

/**
 * The keys the follow lists read out of their arguments (FollowListSuggestions.kt): a false for
 * the first means the list never asks the server for accounts to suggest, so its Suggested for
 * you section is never fetched or drawn; a false for the second means the follow-list pager
 * never adds its Suggested tab, and a list opened on it starts on its first tab, the way
 * Instagram itself starts it when the tab it was asked for isn't there.
 */
private const val FOLLOW_LIST_FETCH_SUGGESTED = "FollowListFragment.ShouldFetchSuggestedUsers"
private const val FOLLOW_LIST_HAS_SIMILAR_ACCOUNTS = "UnifiedFollowFragment.HAS_SIMILAR_ACCOUNTS"

/**
 * The standalone row's own int type and the header's row-type list interface, read from the
 * constant the build-time patch read them through: the enum whose setup names
 * "ITEM_TYPE_STANDALONE_USER_CHAINING" (X.0Bn6 on 457), that constant, and its one int field.
 * Null when any of it isn't there exactly once.
 */
private fun profileStandaloneRowType(
    enumClass: Class<*>,
    loader: ClassLoader,
): Pair<Int, Class<*>>? = runCatching {
        if (!enumClass.isEnum) return null
        val constant = enumClass.enumConstants.orEmpty().filterIsInstance<Enum<*>>()
            .singleOrNull { it.name == "ITEM_TYPE_STANDALONE_USER_CHAINING" } ?: return null
        val intFields = enumClass.declaredFields.filter {
            !Modifier.isStatic(it.modifiers) && it.type == Int::class.javaPrimitiveType
        }
        if (intFields.size != 1) return null
        val collectorInterface = runCatching { loader.loadClass(if (loader.isInstagram459) "X.0Jmo" else "X.09ot") }.getOrNull() ?: return null
        val rowType = intFields.single().apply { isAccessible = true }.get(constant) as Int
        rowType to collectorInterface
    }.getOrNull()

/** Hooks BaseBundle.getBoolean, scoped to the two follow-list onCreate calls; false when it can't. */
private fun hookFollowListGates(onCreates: List<java.lang.reflect.Method>): Boolean = runCatching {
    if (onCreates.size != 2 || onCreates.any { Modifier.isAbstract(it.modifiers) }) return false
    val keys = setOf(FOLLOW_LIST_FETCH_SUGGESTED, FOLLOW_LIST_HAS_SIMILAR_ACCOUNTS)
    val reads = Class.forName("android.os.BaseBundle").getDeclaredMethods().filter {
        it.name == "getBoolean" && it.returnType == Boolean::class.javaPrimitiveType &&
            it.parameterCount in 1..2 && it.parameterTypes[0] == String::class.java
    }
    if (reads.isEmpty()) return false
    // One scoped hook shared by both fragments, so BaseBundle.getBoolean gets at most one
    // underlying Xposed hook per overload instead of a global filter on every Bundle read.
    val hookedReads = IgAdScope.before(onCreates, reads) { param ->
        if (param.args.getOrNull(0) as? String in keys) param.result = false
    }
    if (hookedReads == 0) return false
    Logger.printInfo {
        "NexAlloy IG profile suggestions: the follow lists stop asking for suggestions (scoped to ${onCreates.size} onCreate calls)"
    }
    true
}.getOrDefault(false)

// --- fingerprints, verified against 457.0.0.55.73 ---

/**
 * The action row's model's constructor (X.0CnK on 457): the data class the action row's binder
 * reads its show flag out of, built with twelve arguments, the flag ninth. The class name is an
 * obfuscated 457 name held nowhere in a string, so it's fixed here and the patch is
 * version-guarded; the flag's index is validated against the constructor's own shape before
 * anything is hooked.
 */
private val profileInlineRowModelConstructor = findMethodDirect {
    val modern = isInstagram459
    findMethod {
        matcher {
            declaredClass(if (modern) "X.0Clc" else "X.0CnK")
            name("<init>")
            paramCount(PROFILE_ROW_MODEL_PARAMETER_COUNT)
        }
    }.single()
}

/**
 * The action row's binder (X.0CkR.A01 on 457): the method that builds and binds the profile's
 * action row, the one place the person-plus button is set up for a profile. Its class holds the
 * "No suggested ViewBinder to bind suggested users" message only through a Redex string pool,
 * so the class and the eight-argument void shape are fixed here, version-guarded.
 */
private val profileActionRowBinder = findMethodDirect {
    val modern = isInstagram459
    findMethod {
        matcher {
            declaredClass(if (modern) "X.0Cie" else "X.0CkR")
            paramCount(8)
            returnType("void")
        }
    }.single()
}

/**
 * The person-plus button's setup: the one three-argument void method of Instagram's kept
 * FollowChainingButton taking a state, a java.lang.Integer and a boolean - the shape the
 * build-time fingerprint looked for in the action row, so no method name is fixed.
 */
private val profileChainingButtonSetup = findMethodDirect {
    findMethod {
        matcher {
            declaredClass("com.instagram.follow.chaining.FollowChainingButton")
            paramCount(3)
            returnType("void")
        }
    }.filter { it.paramTypeNames.takeLast(2) == listOf("java.lang.Integer", "boolean") }
        .single()
}

/**
 * The header's row-type enum setup: the one method loading "ITEM_TYPE_STANDALONE_USER_CHAINING"
 * (X.0Bn6's static setup on 457). Located by its own string literal, not by name.
 */
internal val profileHeaderRowTypesSetup = findMethodDirect {
    findMethod {
        matcher { strings("ITEM_TYPE_STANDALONE_USER_CHAINING") }
    }.single()
}

/**
 * The profile header's buildRowViewTypes: many RowBinderGroups implement buildRowViewTypes
 * (X.09ot, Object, Object) -> void, but only one reads the ITEM_TYPE_STANDALONE_USER_CHAINING
 * enum constant's static field (X.0Bl5 on 457, X.0Bed on 459).
 */
internal val profileHeaderRowTypeBuilder = findMethodDirect {
    val enumClassName = profileHeaderRowTypesSetup().className
    findMethod {
        matcher {
            name("buildRowViewTypes")
            paramCount(3)
            returnType("void")
        }
    }.filter { m ->
        m.instructions.any { ins ->
            val field = ins.fieldRef
            field != null && field.className == enumClassName &&
                (field.accessFlags and DexAccessFlags.STATIC) != 0
        }
    }.single()
}

/** FollowListFragment.onCreate(Bundle): loads FollowListFragment.ShouldFetchSuggestedUsers. */
internal val profileFollowListFetchOnCreate = findMethodDirect {
    findMethod {
        matcher {
            name("onCreate")
            paramTypes("android.os.Bundle")
            returnType("void")
            strings("FollowListFragment.ShouldFetchSuggestedUsers")
        }
    }.single()
}

/** UnifiedFollowFragment.onCreate(Bundle) on the kept fragment class. */
internal val profileUnifiedFollowOnCreate = findMethodDirect {
    findMethod {
        matcher {
            declaredClass("com.instagram.user.userlist.fragment.UnifiedFollowFragment")
            name("onCreate")
            paramTypes("android.os.Bundle")
            returnType("void")
        }
    }.single()
}

/**
 * Every method that adds a row to the header's list of row types: the header's row-type
 * collector interface takes the row's int type (X.09ot.AMP(int) on 457), so every method of
 * that name and shape is a candidate, the way the Reels page fetchers fingerprint collected
 * every implementation of the page interface's methods. Implementers are filtered by
 * assignment to the interface before anything is hooked.
 */
private val profileRowTypeCollectors = findMethodListDirect {
    val modern = isInstagram459
    val names = findMethod {
        matcher {
            declaredClass(if (modern) "X.0Jmo" else "X.09ot")
            paramTypes("int")
            returnType("void")
        }
    }.map { it.name }.distinct()
    names.flatMap { name ->
        findMethod {
            matcher {
                name(name)
                paramTypes("int")
                returnType("void")
            }
        }
    }.filterNot { Modifier.isAbstract(it.modifiers) }
}

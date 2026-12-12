// Adapted from SysAdminDoc/HushGram (GPL-3.0):
// patches/src/main/kotlin/app/morphe/patches/instagram/explore/HideExploreGridPatch.kt
// with the matching extension helper
// extensions/instagram/src/main/java/app/hushgram/extension/instagram/explore/ExploreGrid.java
//
// Runtime-hook port for NexAlloy: the build-time patch injected a block at the topical Explore
// page parser's return that emptied the page's sections and turned off its "more" flags, a
// call after the Explore fragment built its grid adapter that noted the load-more row state it
// handed over, and a call where the load-more button asks its row check that answered no for
// Explore's state. Here the parser is after-hooked (an after-hook sees every exit the method
// takes, where the build-time block sat on one return's label), the adapter's constructor is
// after-hooked through a scoped hook that only fires while the Explore fragment's own
// builder is on the stack, and the row check is before-hooked to answer false for the states
// noted. The extension's "is the switch on" check is dropped: this patch is the switch.
//
// Not ported (their own switches in the build-time original, each a mid-method rewrite): the
// tall-reel and wide-video section filters that keep the grid and drop sections instead
// (ExploreGrid.drop), and the search suggestions, search recommendations and search-dates
// helpers shipped beside this patch (SearchSuggestions.kt, SearchRecommendations.kt,
// SearchDates.kt), which belong to other NexAlloy patches. With the grid emptied those have
// nothing to filter.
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
        "searches and search results stay. Instagram $SUPPORTED_INSTAGRAM_VERSION only.",
    use = false,
) {
    val versionName = installedVersionName
    if (versionName != SUPPORTED_INSTAGRAM_VERSION) {
        Logger.printInfo {
            "NexAlloy IG explore grid: unsupported Instagram version $versionName, skipping"
        }
        return@patch
    }

    // 1. The pages: every page the parser hands back leaves empty, with nothing more behind it.
    val parser = ::explorePageParser.memberOrNull as? Method
    val pageClass = IgxReflect.classOrNull(classLoader, EXPLORE_PAGE_CLASS)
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
            site.hookMethod(scopedHook(adapterCtor) {
                after { inner ->
                    inner.args.getOrNull(stateIndex)?.let { exploreStates.put(it, true) }
                }
            })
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

/** Instagram release the obfuscated bindings were verified against. */
private const val SUPPORTED_INSTAGRAM_VERSION = "457.0.0.55.73"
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
        matcher { strings("sectional_items", "session_paging_token") }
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
    val state = exploreSetViewType().paramTypeNames.first()
    findMethod {
        matcher {
            declaredClass("X.0C3c")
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
    findMethod {
        matcher { declaredClass("X.0GGz") }
    }.filter { method ->
        method.instructions.orEmpty().any {
            it.methodRef?.name == "<init>" && it.methodRef?.className == "X.0C3c"
        }
    }.single()
}

// Adapted from SysAdminDoc/HushGram (GPL-3.0):
// patches/src/main/kotlin/app/morphe/patches/instagram/profile/suggested/HideProfileSuggestionsPatch.kt
// with its helpers profile/suggested/FollowListSuggestions.kt (followList / suggestedTab halves)
// and the matching extension helpers
// extensions/instagram/src/main/java/app/hushgram/extension/instagram/profile/ProfileSuggestions.java
// (inlineRow, chainingButton, keepStandaloneRow, followList, suggestedTab).
//
// Runtime-hook port for NexAlloy: the build-time patch rewrote registers and mid-method
// instructions. Each site becomes the nearest method-level hook:
//  - inlineRow(I)I was injected right after the action row reads its show flag; a runtime hook
//    cannot rewrite a local register, so the flag itself is answered false where the row's model
//    is made: the model's constructor gets false for the flag parameter (X.0CnK's ninth argument
//    on 457), which sends the action row down Instagram's own path for no suggestions - the
//    container it would hold the suggestions in goes View.GONE and nothing is bound;
//  - chainingButton(View) was injected right after the person-plus button is set up inside the
//    action row; the setup method (FollowChainingButton.A01 on 457, found by its shape, not its
//    name) is after-hooked - scoped to the action row's binder, so every other surface that sets
//    the button up keeps it - and the button is hidden;
//  - keepStandaloneRow() replaced the read of the header's standalone-row type before the type
//    is added to the header's list of rows; the list's add (X.09ot.AMP(int) on 457, every
//    implementer hooked) is before-hooked, scoped through ScopedHook to the profile header's
//    own buildRowViewTypes call AND to that call's exact collector instance, so a row of type
//    6 added anywhere else in the app (notifications, shimmer rows) is left untouched;
//  - followList(I)I and suggestedTab(I)I rewrote the answers of two Bundle.getBoolean reads;
//    android.os.BaseBundle.getBoolean is before-hooked to answer false for exactly those two
//    keys, so a follow list never asks the server for accounts to suggest and the pager never
//    adds its Suggested tab.
// The extension's "is the switch on" checks are dropped: this patch is the switch.
//
// Degraded on purpose against the build-time original (all one switch there too, but each was
// mid-method register surgery a runtime hook cannot land on, and each has its own sub-switch
// there): the mutual list's Suggested for you section (MutualSuggestions.kt), the Suggested
// subscriptions and the Discover people button on your own follow lists, the Follow requests
// screen's suggestions and its empty header, the friending center's unit, the Complete your
// profile cards (ProfileCompletion.kt), People you don't follow back (FollowBacks.kt), the
// notifications' suggested and featured rows (NotificationSuggestions.kt), the heart's badge,
// and ActionRow.fitRow spreading the action row's other buttons over the hidden person-plus
// button's space (#87). The button simply goes, the row keeps its own layout.
package io.github.nexalloy.revanced.instagram

import android.view.View
import app.morphe.extension.shared.Logger
import io.github.nexalloy.hookMethod
import io.github.nexalloy.morphe.findMethodDirect
import io.github.nexalloy.morphe.findMethodListDirect
import io.github.nexalloy.morphe.strings
import io.github.nexalloy.ScopedHook
import io.github.nexalloy.patch
import io.github.nexalloy.scopedHook
import java.lang.reflect.Modifier
import org.luckypray.dexkit.DexAccessFlags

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
            val scope = ScopedHook()
            for (collector in collectors) {
                scope.hookInnerMethod(collector, before = { param ->
                    val expectedCollector = scope.outerParam.get()?.args?.getOrNull(0)
                    if (param.thisObject === expectedCollector && param.args.getOrNull(0) == rowTypeValue) {
                        param.result = null
                    }
                })
            }
            headerBuild.hookMethod(scope)
            Logger.printInfo {
                "NexAlloy IG profile suggestions: the standalone suggestions row leaves the profile header only"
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
    val scope = ScopedHook()
    for (read in reads) {
        read.isAccessible = true
        scope.hookInnerMethod(read, before = { param ->
            if (param.args.getOrNull(0) as? String in keys) param.result = false
        })
    }
    for (onCreate in onCreates) onCreate.hookMethod(scope)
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

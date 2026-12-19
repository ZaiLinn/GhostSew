// Adapted from SysAdminDoc/HushGram (GPL-3.0): patches/.../instagram/reels/seen/HideSeenReelsPatch.kt,
// reels/partnership/HidePaidPartnershipReelsPatch.kt (findReelsPage), reels/live/HideLiveReelsPatch.kt
// (findReelsItemInserts) and reels/watchhistory (WatchedReelsRequestFingerprint).
// Runtime-hook port for Instagram 457.0.0.55.73.
package io.github.nexalloy.revanced.instagram

import app.morphe.extension.shared.Logger
import de.robv.android.xposed.XC_MethodHook.MethodHookParam
import io.github.libxposed.api.XposedInterface
import io.github.nexalloy.ScopedHook
import io.github.nexalloy.hookMethod
import io.github.nexalloy.morphe.AccessFlags
import io.github.nexalloy.morphe.accessFlags
import io.github.nexalloy.morphe.findMethodDirect
import io.github.nexalloy.morphe.findMethodListDirect
import io.github.nexalloy.morphe.strings
import io.github.nexalloy.patch
import java.lang.reflect.Method
import java.lang.reflect.Modifier

// Both filters share 36 fetchers on 459. Registering an outer callback per fetcher
// exceeds LSPosed's limit of 64 registrations on the same method.
internal fun Method.hookReelsPages(fetchers: List<Method>, filter: (List<*>?, String?) -> List<*>?) {
    val scope = ScopedHook()
    for (fetcher in fetchers.distinct()) {
        scope.hookInnerMethod(fetcher, after = { inner ->
            val module = SeenReelsStore.moduleOf(outerParam.thisObject)
            val filtered = filter(inner.result as? List<*>, module)
            if (filtered != null) inner.result = filtered
        })
    }
    hookMethod(scope)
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

// Adapted from SysAdminDoc/HushGram (GPL-3.0):
// patches/src/main/kotlin/app/morphe/patches/instagram/reels/partnership/HidePaidPartnershipReelsPatch.kt
// and extensions/instagram/src/main/java/app/hushgram/extension/instagram/reels/PaidPartnershipReels.java.
//
// Runtime-hook port for NexAlloy: the build-time patch injected a page filter where the Reels
// viewer's network callback takes its page, and filled extension stubs with the post's
// is_paid_partnership and boosted_status getters. Here the same pages are filtered by scoped
// after-hooks on the page fetchers inside the callback (the pattern the SeenReels port uses), the
// two Media getters are found by the Java hash of their JSON field names the way the build-time
// pando getter search did, and the module name is read off the callback instance with the SeenReels
// store's reader. Nothing obfuscated is hard-coded; every target fails closed with a log.
package io.github.nexalloy.revanced.instagram

import app.morphe.extension.shared.Logger
import io.github.nexalloy.hookMethod
import io.github.nexalloy.morphe.findMethodDirect
import io.github.nexalloy.morphe.findMethodListDirect
import io.github.nexalloy.morphe.strings
import io.github.nexalloy.patch
import io.github.nexalloy.scopedHook
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import java.util.ArrayList
import java.util.Optional
import java.util.concurrent.ConcurrentHashMap
import org.luckypray.dexkit.DexAccessFlags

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
        Class.forName(if (installedVersionName == INSTAGRAM_459) MEDIA_459 else PARTNERSHIP_MEDIA_CLASS, false, classLoader)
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

    for (fetcher in fetchers) {
        callback.hookMethod(
            scopedHook(fetcher) {
                after { inner ->
                    try {
                        val module = SeenReelsStore.moduleOf(outerParam.thisObject)
                        val filtered = PartnershipReels.page(inner.result as? List<*>, module)
                        if (filtered != null) inner.result = filtered
                    } catch (e: Exception) {
                        Logger.printException({ "NexAlloy IG partnership reels: filtering a page failed" }, e)
                    }
                }
            },
        )
    }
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

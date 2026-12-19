// Adapted from SysAdminDoc/HushGram (GPL-3.0): extensions/instagram/src/main/java/app/hushgram/extension/instagram/reels/SeenReels.java
// and reels/PaidPartnershipReels.java (module whitelist). Runtime store for the
// "Hide reels you've seen" port; the patch writes and reads this.
package io.github.nexalloy.revanced.instagram

import android.content.Context
import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import app.morphe.extension.shared.Logger
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import java.util.Locale
import java.util.Optional
import java.util.concurrent.ConcurrentHashMap

/**
 * Remembers the media ids of the reels you reach (any Reels viewer, before Instagram batches them
 * for clips/write_seen_state/) and takes those reels out of the Reels tab's pages and lists.
 *
 * Only media ids are kept — the id up to the underscore Instagram puts before the author's id —
 * the last [MAX_SEEN] of them, oldest first, in a preferences file of their own, written [SAVE_DELAY_MS]
 * after the last new id so a run of swipes writes once. Nothing is sent anywhere.
 *
 * The module-name whitelist is PaidPartnershipReels' PICKED_BY_INSTAGRAM: only the Reels tab's
 * own viewers are filtered, so reels opened from a profile, a hashtag, Saved or a chat keep
 * their reels as they came. HushGram also excluded chat viewers whose Blend shares the tab's
 * module name through a config bridge; that exclusion is not ported, so a Blend opened from a
 * chat gets its seen reels filtered too.
 */
internal object SeenReelsStore {

    /** The preferences file the ids are kept in. Only this object writes it. */
    private const val FILE = "nexalloy_seen_reels"
    private const val KEY = "ids"

    /** How many reels are remembered; the one watched longest ago goes first. */
    private const val MAX_SEEN = 3000

    /** How long after the last new id the file is written, so a run of swipes writes it once. */
    private const val SAVE_DELAY_MS = 3000L

    private val LOCK = Any()

    /** The ids, oldest first, until read from the file. Guarded by [LOCK]. */
    private var seen: LinkedHashSet<String>? = null

    private var store: SharedPreferences? = null
    private var savePending = false
    private var newestId: String? = null
    private val mainHandler = Handler(Looper.getMainLooper())

    private var mediaClass: Class<*>? = null
    private var mediaIdGetter: Method? = null

    /** The Reels item classes' single Media (post) field, resolved on first use. */
    private val mediaFields = ConcurrentHashMap<Class<*>, Optional<Field>>()

    /** The callback / data source classes' String fields, whose value names the viewer's module. */
    private val stringFields = ConcurrentHashMap<Class<*>, List<Field>>()

    /**
     * The module names of the Reels tab's viewer, the only pages this filters: "clips_viewer_" and
     * the source of each lane the tab offers. Any other name is a viewer the user opened on a
     * reel or a place they chose.
     */
    private val PICKED_BY_INSTAGRAM = setOf(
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

    /** Opens the id file and resolves the Media bindings once, when the patch installs. */
    fun init(context: Context, loader: ClassLoader) {
        store = (context.applicationContext ?: context).getSharedPreferences(FILE, Context.MODE_PRIVATE)
        val media = loader.loadClass(if (loader.isInstagram459) MEDIA_459 else MEDIA_CLASS)
        mediaClass = media
        // 457's Redex renamed Media's getId() to CZr (verified on 457.0.0.55.73, build of
        // 386314341's line); getId() stays as the fallback a kept name gives.
        mediaIdGetter = sequenceOf(if (loader.isInstagram459) "CNx" else "CZr", "getId")
            .mapNotNull { name ->
                runCatching {
                    media.getDeclaredMethod(name).takeIf {
                        it.returnType == String::class.java && it.parameterCount == 0 &&
                            !Modifier.isStatic(it.modifiers)
                    }
                }.getOrNull()
            }
            .firstOrNull()
    }

    /** The model of a Reels item's post. */
    private const val MEDIA_CLASS = "com.instagram.feed.media.Media"

    /** Keeps the reel [id] names as reached: its media id up to the author's id. Never throws. */
    fun watched(id: String?) {
        try {
            val key = key(id) ?: return
            synchronized(LOCK) {
                val ids = loaded() ?: return
                if (newestId == key) return
                ids.remove(key)
                ids.add(key)
                while (ids.size > MAX_SEEN) ids.remove(ids.iterator().next())
                newestId = key
                scheduleSave()
            }
        } catch (t: Throwable) {
            Logger.printException({ "NexAlloy IG seen reels: keeping the reel failed" }, t)
        }
    }

    /**
     * The page the Reels viewer's network callback takes: a new list without the reels already
     * watched, or null to leave it as it came (not the tab's viewer, nothing matched, or every reel
     * on it was watched so the page is kept whole and the viewer always has a reel to stand on).
     */
    fun page(items: List<*>?, module: String?): List<*>? {
        if (items == null || !pickedByInstagram(module) || items.isEmpty()) return null
        return takeOut(items) ?: return null
    }

    /**
     * The list the Reels viewer's data source takes in: a new list without the reels already
     * watched, or null to leave it as it came. [held] is how many items the data source holds
     * already; while it holds no more than one — the placeholder while a page loads, or the reel
     * the viewer opened on — nothing goes, so the viewer always keeps a reel to stand on.
     */
    fun added(items: List<*>?, module: String?, held: Int): List<*>? {
        if (items == null || held <= 1 || !pickedByInstagram(module) || items.isEmpty()) return null
        return takeOut(items) ?: return null
    }

    /** Whether [module] names one of the Reels tab's own viewers. */
    private fun pickedByInstagram(module: String?): Boolean = module != null && module in PICKED_BY_INSTAGRAM

    /**
     * The watched reels taken out of [items]: a new list, or null when nothing changes, the list
     * changed size while it was read, or every reel in it was watched. The whole-vs-empty rule is a
     * deliberate downgrade from the build-time patch, which asked the viewer for its next page
     * when an add would lose every reel: this port keeps the whole list instead, so a few seen
     * reels show rather than a standing placeholder.
     */
    private fun takeOut(items: List<*>): List<*>? {
        val size = items.size
        var goes: BooleanArray? = null
        var matched = 0
        var reels = 0
        var at = 0
        synchronized(LOCK) {
            val watchedIds = loaded() ?: return null
            if (watchedIds.isEmpty()) return null
            for (item in items) {
                if (at >= size) return null
                val key = mediaKeyOfItem(item)
                if (key != null) reels++
                val hit = key != null && watchedIds.contains(key)
                if (hit) {
                    val mask = goes ?: BooleanArray(size).also { goes = it }
                    mask[at] = true
                    matched++
                }
                at++
            }
        }
        val mask = goes ?: return null
        if (at != size || matched == reels || items.size != size) return null
        val kept = ArrayList<Any?>(size - matched)
        var index = 0
        for (item in items) {
            if (index >= size) return null
            if (!mask[index]) kept.add(item)
            index++
        }
        return if (index == size) kept else null
    }

    /** The normalized media id of a Reels item's post, or null for anything that isn't one. */
    private fun mediaKeyOfItem(item: Any?): String? {
        if (item == null) return null
        val getter = mediaIdGetter ?: return null
        val field = mediaFields.computeIfAbsent(item.javaClass) { type -> Optional.ofNullable(mediaFieldOf(type)) }
            .orElse(null) ?: return null
        val media = runCatching { field.get(item) }.getOrNull() ?: return null
        val id = runCatching { getter.invoke(media) as? String }.getOrNull() ?: return null
        return key(id)
    }

    /** The one instance field of [type]'s class hierarchy holding a Media, or null. */
    private fun mediaFieldOf(type: Class<*>): Field? {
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

    /**
     * The viewer's module name, read off [instance]: the one String field whose value starts with
     * "clips_viewer_". The callback and the data source each keep the name their viewer built in
     * one String field; an instance this can't read answers null and its reels stay as they came.
     */
    fun moduleOf(instance: Any?): String? {
        if (instance == null) return null
        val fields = stringFields.computeIfAbsent(instance.javaClass) { type ->
            var walker: Class<*>? = type
            val found = ArrayList<Field>()
            while (walker != null) {
                walker.declaredFields.filterTo(found) {
                    it.type == String::class.java && !Modifier.isStatic(it.modifiers)
                }
                walker = walker.superclass
            }
            found.onEach { it.isAccessible = true }
        }
        for (field in fields) {
            val value = runCatching { field.get(instance) as? String }.getOrNull() ?: continue
            if (value.startsWith("clips_viewer_", ignoreCase = false)) return value
        }
        return null
    }

    /** The key a reel is kept under: its media id up to the underscore before the author's id. */
    private fun key(id: String?): String? {
        if (id == null) return null
        val cut = id.indexOf('_')
        val key = (if (cut < 0) id else id.substring(0, cut)).trim { it <= ' ' }
        if (key.isEmpty()) return null
        for (c in key) {
            if (Character.isWhitespace(c)) return null
        }
        return key.lowercase(Locale.ROOT)
    }

    /** The ids, read from the file the first time, or null before the store is open. Guarded by [LOCK]. */
    private fun loaded(): LinkedHashSet<String>? {
        seen?.let { return it }
        val file = store ?: return null
        val ids = LinkedHashSet<String>()
        val stored = file.getString(KEY, null)
        if (stored != null) {
            for (id in stored.split(" ")) {
                key(id)?.let { ids.add(it) }
            }
            while (ids.size > MAX_SEEN) ids.remove(ids.iterator().next())
        }
        newestId = ids.lastOrNull()
        seen = ids
        return ids
    }

    /** Writes the ids [SAVE_DELAY_MS] after the last change, once for a run of them. Guarded by [LOCK]. */
    private fun scheduleSave() {
        if (savePending) return
        savePending = true
        mainHandler.postDelayed({
            try {
                synchronized(LOCK) {
                    savePending = false
                    write()
                }
            } catch (t: Throwable) {
                Logger.printException({ "NexAlloy IG seen reels: save failed" }, t)
            }
        }, SAVE_DELAY_MS)
    }

    /** Puts the ids in the file. Guarded by [LOCK]. */
    private fun write() {
        val file = store ?: return
        val ids = seen ?: return
        file.edit().putString(KEY, ids.joinToString(" ")).apply()
    }
}

/*
 * Ported from /tmp/port-review/Pixiv-Patched (Piracola, GPL-3.0):
 *   patches/src/main/kotlin/app/morphe/patches/pixiv/history/PixivHistoryPatch.kt
 *   extensions/pixiv/src/main/kotlin/app/morphe/extension/pixiv/history/HistoryRecorder.kt
 *   extensions/pixiv/src/main/kotlin/app/morphe/extension/pixiv/history/HistoryStore.kt
 *   extensions/pixiv/src/main/kotlin/app/morphe/extension/pixiv/ui/PatchedSettings.kt (setupHistory)
 *
 * Pixiv only serves its own browsing history to premium accounts, so the works the
 * app opens are recorded locally and the history screen is taken over with them,
 * like the source patch did. The build-time smali injections become runtime hooks.
 *
 * Verified against the Pixiv 6.205.0 jadx dump:
 *  - DetailBottomBarView.setWork(xi7) — receives illusts and novels on the detail
 *    screens; the work interface exposes getId()/getTitle() un-obfuscated.
 *  - NovelTextActivity.onCreate(Bundle) / onDestroy() — bracket the novel reader.
 *  - JavaScriptNovel.<init> — 11 parameters, (id: J, title: String, user, ...) on
 *    6.205.0, same shape the source patch's p1..p4 injection targeted.
 *  - BrowsingHistoryActivity.onCreate(Bundle) — this activity (not the Compose
 *    variant) is the one launched from the app's navigation (n86/rc).
 *
 * Downgrades from the original: the built-in takeover screen is a plain view list
 * without cover thumbnails (the source pulled them through the host's image loader
 * via extension classes) and rows are view-only: the 6.205.0 manifest exposes no
 * illust/novel deep link to launch, and the internal navigators are obfuscated.
 */

package io.github.nexalloy.revanced.pixiv

import android.app.Activity
import android.content.Context
import android.graphics.Typeface
import android.os.Bundle
import android.text.format.DateUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import app.morphe.extension.shared.Logger
import de.robv.android.xposed.XposedBridge
import io.github.nexalloy.hookMethod
import io.github.nexalloy.patch
import org.json.JSONArray
import org.json.JSONObject
import java.lang.reflect.Field

private const val PIXIV_HISTORY_TARGET_VERSION = "6.205.0"

private const val HISTORY_PREFS = "nexalloy_pixiv_history"
private const val HISTORY_KEY = "entries"

/** The source HistoryStore kept the newest 200 works per device. */
private const val HISTORY_MAX_ENTRIES = 200

private const val HISTORY_KIND_ILLUST = "illust"
private const val HISTORY_KIND_NOVEL = "novel"

/** Simple dark palette for the takeover screen; independent of the host theme. */
private const val HISTORY_BG = 0xFF121212.toInt()
private const val HISTORY_CARD = 0xFF1E1E1E.toInt()
private const val HISTORY_TEXT = 0xFFFFFFFF.toInt()
private const val HISTORY_TEXT_SECONDARY = 0xFF9AA0A6.toInt()
private const val HISTORY_ACCENT = 0xFF0096FA.toInt()

/** On-device history, mirroring the source extension's HistoryStore (JSON in prefs). */
private object PixivHistoryStore {

    class Entry(
        val id: Long,
        val kind: String,
        val title: String,
        val author: String,
        val thumb: String,
        val time: Long,
    )

    private val lock = Any()

    fun record(context: Context?, id: Long, kind: String, title: String?, author: String?, thumb: String?) {
        if (context == null || id <= 0L) return
        runCatching {
            synchronized(lock) {
                val entries = load(context).filterNot { it.id == id && it.kind == kind }.toMutableList()
                entries.add(
                    0,
                    Entry(
                        id = id,
                        kind = kind,
                        title = title.orEmpty().trim(),
                        author = author.orEmpty().trim(),
                        thumb = thumb.orEmpty(),
                        time = System.currentTimeMillis(),
                    )
                )
                save(context, if (entries.size > HISTORY_MAX_ENTRIES) entries.subList(0, HISTORY_MAX_ENTRIES).toList() else entries)
            }
        }
    }

    fun entries(context: Context?, kind: String): List<Entry> {
        if (context == null) return emptyList()
        return runCatching {
            synchronized(lock) { load(context).filter { it.kind == kind } }
        }.getOrDefault(emptyList())
    }

    fun contains(context: Context?, id: Long, kind: String): Boolean {
        if (context == null) return false
        return runCatching {
            synchronized(lock) { load(context).any { it.id == id && it.kind == kind } }
        }.getOrDefault(false)
    }

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(HISTORY_PREFS, Context.MODE_PRIVATE)

    private fun load(context: Context): List<Entry> {
        val raw = prefs(context).getString(HISTORY_KEY, null) ?: return emptyList()
        val array = runCatching { JSONArray(raw) }.getOrNull() ?: return emptyList()
        val entries = ArrayList<Entry>(array.length())
        for (index in 0 until array.length()) {
            val item = array.optJSONObject(index) ?: continue
            val id = item.optLong("id", 0L)
            if (id <= 0L) continue
            entries.add(
                Entry(
                    id = id,
                    kind = item.optString("kind", HISTORY_KIND_ILLUST),
                    title = item.optString("title", ""),
                    author = item.optString("author", ""),
                    thumb = item.optString("thumb", ""),
                    time = item.optLong("time", 0L),
                )
            )
        }
        return entries
    }

    private fun save(context: Context, entries: List<Entry>) {
        val array = JSONArray()
        for (entry in entries) {
            array.put(
                JSONObject()
                    .put("id", entry.id)
                    .put("kind", entry.kind)
                    .put("title", entry.title)
                    .put("author", entry.author)
                    .put("thumb", entry.thumb)
                    .put("time", entry.time)
            )
        }
        prefs(context).edit().putString(HISTORY_KEY, array.toString()).apply()
    }
}

/** Turns the works handed to the detail screens into history entries (source HistoryRecorder). */
private object PixivHistoryRecorder {

    @Volatile
    private var novelScreenOpen = false

    @Volatile
    private var novelRecordedOnScreen = false

    private val userNameRegex = Regex("""name=([^,)\]]+)""")

    private val imageUrlRegex = Regex("""(?:square|medium|large|url)=(https?://[^,)\]\s"]+)""")

    /** The detail bottom bar also binds novels, so they have to be told apart from illusts here. */
    private fun isNovel(work: Any, text: String, thumb: String?): Boolean =
        text.startsWith("PixivNovel(") || thumb?.contains("/novel-cover") == true ||
            work.javaClass.simpleName.contains("Novel", ignoreCase = true)

    fun recordWork(context: Context?, work: Any?) {
        if (context == null || work == null) return
        runCatching {
            val id = (invokeNoArg(work, "getId") as? Number)?.toLong() ?: return
            if (id <= 0L) return
            val title = invokeNoArg(work, "getTitle") as? String
            val text = runCatching { work.toString() }.getOrNull().orEmpty()
            val author = userNameRegex.find(text)?.groupValues?.get(1)
            val thumb = imageUrlRegex.find(text)?.groupValues?.get(1)
            val kind = if (isNovel(work, text, thumb)) HISTORY_KIND_NOVEL else HISTORY_KIND_ILLUST
            PixivHistoryStore.record(context, id, kind, title, author, thumb)
        }
    }

    fun enterNovelScreen() {
        novelScreenOpen = true
        novelRecordedOnScreen = false
    }

    fun leaveNovelScreen() {
        novelScreenOpen = false
        novelRecordedOnScreen = false
    }

    /**
     * Called for every novel the reader serialises to its web view, including the
     * related works in the sidebar; only the first one per reader session counts.
     */
    fun recordNovel(context: Context?, id: Long, title: String?, user: Any?) {
        if (!novelScreenOpen || novelRecordedOnScreen || id <= 0L) return
        novelRecordedOnScreen = true
        runCatching {
            if (context == null) return
            // A detail screen may already have recorded this novel with its cover.
            if (PixivHistoryStore.contains(context, id, HISTORY_KIND_NOVEL)) return
            val author = readField(user, "name") as? String
                ?: user?.let { userNameRegex.find(it.toString())?.groupValues?.get(1) }
            PixivHistoryStore.record(context, id, HISTORY_KIND_NOVEL, title, author, null)
        }
    }

    private fun invokeNoArg(target: Any, name: String): Any? = runCatching {
        target.javaClass.getMethod(name).invoke(target)
    }.getOrNull()

    private fun readField(target: Any?, name: String): Any? {
        if (target == null) return null
        var clazz: Class<*>? = target.javaClass
        while (clazz != null) {
            val field: Field? = runCatching { clazz!!.getDeclaredField(name) }.getOrNull()
            if (field != null) {
                field.isAccessible = true
                return runCatching { field.get(target) }.getOrNull()
            }
            clazz = clazz.superclass
        }
        return null
    }
}

private class PixivHistoryRowHolder(val title: TextView, val meta: TextView)

private fun pixivHistoryTabs(context: Context, selected: String, onSelect: (String) -> Unit): View =
    LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        setBackgroundColor(HISTORY_CARD)
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            pixivHistoryDp(context, 48f),
        )
        listOf(
            HISTORY_KIND_ILLUST to "Illust/Manga",
            HISTORY_KIND_NOVEL to "Novel",
        ).forEach { (kind, label) ->
            val active = kind == selected
            addView(
                LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER
                    layoutParams = LinearLayout.LayoutParams(
                        0,
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        1f,
                    )
                    setOnClickListener { onSelect(kind) }
                    addView(
                        TextView(context).apply {
                            text = label
                            textSize = 14f
                            gravity = Gravity.CENTER
                            setTextColor(if (active) HISTORY_ACCENT else HISTORY_TEXT_SECONDARY)
                            if (active) typeface = Typeface.DEFAULT_BOLD
                            layoutParams = LinearLayout.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.WRAP_CONTENT,
                            )
                        }
                    )
                    addView(
                        View(context).apply {
                            setBackgroundColor(if (active) HISTORY_ACCENT else 0x00000000)
                            layoutParams = LinearLayout.LayoutParams(
                                pixivHistoryDp(context, 28f),
                                pixivHistoryDp(context, 3f),
                            )
                        }
                    )
                }
            )
        }
    }

private fun pixivHistoryList(context: Context, kind: String): View {
    val entries = PixivHistoryStore.entries(context, kind)
    if (entries.isEmpty()) {
        return TextView(context).apply {
            text = "No locally recorded history yet."
            textSize = 14f
            gravity = Gravity.CENTER
            setTextColor(HISTORY_TEXT_SECONDARY)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
        }
    }
    val adapter = object : BaseAdapter() {
        override fun getCount() = entries.size

        override fun getItem(position: Int) = entries[position]

        override fun getItemId(position: Int) = position.toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val entry = entries[position]
            val row: LinearLayout
            val holder: PixivHistoryRowHolder
            if (convertView is LinearLayout && convertView.tag is PixivHistoryRowHolder) {
                row = convertView
                holder = convertView.tag as PixivHistoryRowHolder
            } else {
                val title = TextView(parent.context).apply {
                    textSize = 15f
                    setTextColor(HISTORY_TEXT)
                    maxLines = 1
                    ellipsize = android.text.TextUtils.TruncateAt.END
                }
                val meta = TextView(parent.context).apply {
                    textSize = 12f
                    setTextColor(HISTORY_TEXT_SECONDARY)
                    maxLines = 1
                    ellipsize = android.text.TextUtils.TruncateAt.MIDDLE
                }
                row = LinearLayout(parent.context).apply {
                    orientation = LinearLayout.VERTICAL
                    val padH = pixivHistoryDp(context, 16f)
                    val padV = pixivHistoryDp(context, 12f)
                    setPadding(padH, padV, padH, padV)
                    addView(
                        title,
                        LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                        )
                    )
                    addView(
                        meta,
                        LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                        ).apply { topMargin = pixivHistoryDp(context, 4f) }
                    )
                    tag = PixivHistoryRowHolder(title, meta)
                }
                holder = row.tag as PixivHistoryRowHolder
            }
            holder.title.text = entry.title.ifEmpty { "#${entry.id}" }
            val relative = if (entry.time > 0L) {
                DateUtils.getRelativeTimeSpanString(entry.time).toString()
            } else {
                ""
            }
            holder.meta.text = listOf(entry.author, relative)
                .filter { it.isNotEmpty() }
                .joinToString(" · ")
            return row
        }
    }
    val list = ListView(context)
    list.divider = null
    list.adapter = adapter
    list.layoutParams = LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT,
        ViewGroup.LayoutParams.MATCH_PARENT,
    )
    return list
}

private fun pixivHistoryDp(context: Context, dp: Float): Int =
    android.util.TypedValue.applyDimension(
        android.util.TypedValue.COMPLEX_UNIT_DIP,
        dp,
        context.resources.displayMetrics
    ).toInt()

/** Replacement content view for BrowsingHistoryActivity (source setupHistory). */
private fun buildPixivHistoryView(activity: Activity): View {
    val context = activity
    val root = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setBackgroundColor(HISTORY_BG)
    }

    val header = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setBackgroundColor(HISTORY_CARD)
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            pixivHistoryDp(context, 56f),
        )
    }
    header.addView(
        TextView(context).apply {
            text = "‹"
            textSize = 24f
            setTextColor(HISTORY_TEXT)
            val pad = pixivHistoryDp(context, 16f)
            setPadding(pad, 0, pad, 0)
            setOnClickListener { runCatching { activity.finish() } }
        }
    )
    header.addView(
        TextView(context).apply {
            text = "Browsing history"
            textSize = 16f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(HISTORY_TEXT)
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
        }
    )
    root.addView(header)

    val holder = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            0,
            1f,
        )
    }
    var kind = HISTORY_KIND_ILLUST
    fun render() {
        holder.removeAllViews()
        holder.addView(pixivHistoryTabs(context, kind) { next ->
            kind = next
            render()
        })
        holder.addView(pixivHistoryList(context, kind))
    }
    render()
    root.addView(holder)
    return root
}

private fun historyLogFailure(tag: String, t: Throwable) {
    Logger.printException({ "NexAlloy Pixiv: browsing history $tag" }, (t as? Exception) ?: Exception(t))
}

val PixivBrowseHistory = patch(
    name = "Browsing history",
    description = "Records the illustrations, manga and novels opened in the app into a " +
        "history kept on the device (newest 200), and takes over Pixiv's premium-gated " +
        "history screen with it on separate Illust/Manga and Novel tabs. Rows are " +
        "view-only; nothing is sent to Pixiv. Adapted for Pixiv 6.205.0.",
    use = false,
    prewarmDexKit = false,
) {
    val versionName = runCatching {
        installedVersionName
    }.getOrNull()
    if (versionName != PIXIV_HISTORY_TARGET_VERSION) {
        Logger.printInfo {
            "NexAlloy Pixiv: browsing history binds 6.205.0 anchors only, " +
                "skipping (installed ${versionName ?: "unknown"})"
        }
        return@patch
    }

    // Illustrations and manga (and novel details) arrive at the bottom bar as the
    // decoded work entity, right as the detail screen binds them.
    runCatching {
        val barClass = classLoader.loadClass("jp.pxv.android.feature.component.androidview.DetailBottomBarView")
        val setWork = barClass.declaredMethods.single { it.name == "setWork" && it.parameterTypes.size == 1 }
        setWork.hookMethod {
            after { param -> PixivHistoryRecorder.recordWork(appContext, param.args[0]) }
        }
    }.onFailure { historyLogFailure("DetailBottomBarView.setWork hook failed", it) }

    // The novel reader screen brackets the recording: the web view serialises the
    // novel itself plus its sidebar works, so only the first one inside counts.
    runCatching {
        val novelActivity = classLoader.loadClass("jp.pxv.android.feature.novelviewer.noveltext.NovelTextActivity")
        novelActivity.getDeclaredMethod("onCreate", Bundle::class.java).hookMethod {
            after { PixivHistoryRecorder.enterNovelScreen() }
        }
        novelActivity.getDeclaredMethod("onDestroy").hookMethod {
            after { PixivHistoryRecorder.leaveNovelScreen() }
        }
    }.onFailure { historyLogFailure("NovelTextActivity hooks failed", it) }

    runCatching {
        val novelClass = classLoader.loadClass("jp.pxv.android.feature.novelviewer.legacy.JavaScriptNovel")
        val constructor = novelClass.constructors.singleOrNull {
            it.parameterTypes.size == 11 &&
                it.parameterTypes[0] == java.lang.Long.TYPE &&
                it.parameterTypes[1] == String::class.java
        }
        if (constructor == null) {
            Logger.printInfo { "NexAlloy Pixiv: JavaScriptNovel 11-parameter constructor not found, novels not recorded" }
        } else {
            constructor.hookMethod {
                after { param ->
                    PixivHistoryRecorder.recordNovel(
                        appContext,
                        (param.args[0] as? Number)?.toLong() ?: 0L,
                        param.args[1] as? String,
                        param.args[2],
                    )
                }
            }
        }
    }.onFailure { historyLogFailure("JavaScriptNovel constructor hook failed", it) }

    // The stock history screen asks the API for the premium-only account history;
    // the local list takes that screen over instead, like the source patch's
    // setupHistory takeover did.
    runCatching {
        val historyActivity = classLoader.loadClass("jp.pxv.android.feature.browsinghistory.list.BrowsingHistoryActivity")
        historyActivity.getDeclaredMethod("onCreate", Bundle::class.java).hookMethod {
            after { param ->
                val activity = param.thisObject as? Activity ?: return@after
                runCatching { activity.setContentView(buildPixivHistoryView(activity)) }
                    .onFailure { historyLogFailure("history takeover failed", it) }
            }
        }
    }.onFailure { historyLogFailure("BrowsingHistoryActivity hook failed", it) }

    XposedBridge.log("NexAlloy Pixiv: browsing history enabled (local record + history screen takeover)")
}

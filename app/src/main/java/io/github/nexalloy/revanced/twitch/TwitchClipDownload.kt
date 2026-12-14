package io.github.nexalloy.revanced.twitch

import io.github.nexalloy.patch
import android.app.DownloadManager
import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.util.TypedValue
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import app.morphe.extension.shared.Utils
import io.github.nexalloy.hookMethod
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URI
import java.util.concurrent.ConcurrentHashMap

private const val CLIP_CLIENT_ID = "kd1unb4b3q4t58fwlpcbzcbnm76a8fp"
private const val CLIP_QUERY = """
    query(${'$'}slug: ID!) {
        clip(slug: ${'$'}slug) {
            videoQualities { quality sourceURL }
            playbackAccessToken(params: {platform: "android", playerType: "mobile_player"}) { signature value }
        }
    }
"""

// Uses the menu binding and public clip lookup from Lurk's ClipDownloadPatch and TwitchClips.
internal val TwitchDownloadClips = patch(
    "Download clips", "Save Twitch Clips to Downloads/Twitch from the Clips feed menu.",
    use = false, prewarmDexKit = false,
    supportedVersions = setOf(TWITCH_322),
) {
    val fragment = classLoader.loadClass("tv.twitch.android.feature.discovery.feed.overflow.DiscoveryFeedOverflowMenuFragment")
    val presenter = fragment.getDeclaredField("R").apply { isAccessible = true }
    val arguments = presenter.type.getDeclaredField("o").apply { isAccessible = true }
    val feedItem = arguments.type.getMethod("getFeedItem")
    val clipItem = classLoader.loadClass("tv.twitch.android.shared.viewer.pub.FeedItem\$ContentItem\$ClipItem")
    val clipModel = clipItem.getMethod("getClipModel")
    val clipSlug = clipModel.returnType.getMethod("getClipSlugId")
    val clipTitle = clipModel.returnType.getMethod("getTitle")
    val broadcaster = clipModel.returnType.getMethod("getBroadcasterName")
    val menuTag = Any()
    val lookingUp = ConcurrentHashMap.newKeySet<String>()
    val host = appContext

    fragment.getDeclaredMethod(
        "onCreateView", LayoutInflater::class.java, ViewGroup::class.java, Bundle::class.java,
    ).hookMethod {
        after { param ->
            val sheet = param.result as? LinearLayout ?: return@after
            if (sheet.findViewWithTag<View>(menuTag) != null) return@after
            val boundPresenter = presenter.get(param.thisObject) ?: return@after
            val args = arguments.get(boundPresenter) ?: return@after
            val item = feedItem.invoke(args)
            if (!clipItem.isInstance(item)) return@after
            val clip = clipModel.invoke(item) ?: return@after
            val slug = clipSlug.invoke(clip) as? String ?: return@after
            if (slug.isBlank()) return@after
            val title = clipTitle.invoke(clip) as? String
            val channel = broadcaster.invoke(clip) as? String
            val cancelId = sheet.resources.getIdentifier("cancel_button", "id", sheet.context.packageName)
            val cancel = sheet.findViewById<TextView>(cancelId)
            val context = sheet.context
            val row = TextView(context).apply {
                tag = menuTag
                text = context.clipText("下载片段", "Download clip")
                gravity = Gravity.CENTER_VERTICAL
                cancel?.let {
                    setTextColor(it.textColors)
                    setTextSize(TypedValue.COMPLEX_UNIT_PX, it.textSize)
                    typeface = it.typeface
                }
                val horizontal = (16 * resources.displayMetrics.density).toInt()
                val vertical = (14 * resources.displayMetrics.density).toInt()
                setPaddingRelative(horizontal, vertical, horizontal, vertical)
                val style = TypedValue()
                if (context.theme.resolveAttribute(android.R.attr.selectableItemBackground, style, true)) {
                    setBackgroundResource(style.resourceId)
                }
                setOnClickListener {
                    cancel?.performClick()
                    if (!lookingUp.add(slug)) return@setOnClickListener
                    try {
                        Utils.runOnBackgroundThread {
                            try {
                                enqueueClip(host, slug, title, channel)
                                Utils.showToastShort(host.clipText("已加入下载队列", "Clip download queued"))
                            } catch (_: Exception) {
                                Utils.showToastShort(host.clipText("无法开始下载片段", "Couldn't start clip download"))
                            } finally {
                                lookingUp.remove(slug)
                            }
                        }
                    } catch (_: RuntimeException) {
                        lookingUp.remove(slug)
                        Utils.showToastShort(host.clipText("无法开始下载片段", "Couldn't start clip download"))
                    }
                }
            }
            val index = cancel?.let(sheet::indexOfChild)?.takeIf { it >= 0 } ?: sheet.childCount
            sheet.addView(row, index, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
    }
}

private fun enqueueClip(context: Context, slug: String, title: String?, channel: String?) {
    val body = JSONObject().put("query", CLIP_QUERY)
        .put("variables", JSONObject().put("slug", slug)).toString().toByteArray()
    val connection = URI("https://gql.twitch.tv/gql").toURL().openConnection() as HttpURLConnection
    val clip = try {
        connection.requestMethod = "POST"
        connection.instanceFollowRedirects = false
        connection.connectTimeout = 10_000
        connection.readTimeout = 10_000
        connection.setRequestProperty("Content-Type", "application/json")
        connection.setRequestProperty("Client-ID", CLIP_CLIENT_ID)
        connection.doOutput = true
        connection.outputStream.use { it.write(body) }
        check(connection.responseCode == HttpURLConnection.HTTP_OK)
        val response = connection.inputStream.bufferedReader().use { reader ->
            val buffer = CharArray(128 * 1024)
            var size = 0
            while (size < buffer.size) {
                val count = reader.read(buffer, size, buffer.size - size)
                if (count < 0) break
                size += count
            }
            check(size < buffer.size)
            String(buffer, 0, size)
        }
        JSONObject(response).getJSONObject("data").getJSONObject("clip")
    } finally {
        connection.disconnect()
    }
    val url = requireNotNull(twitchClipUrl(clip))
    val filename = listOfNotNull(channel, title, slug).map {
        it.replace(Regex("[^A-Za-z0-9._-]+"), "_").trim('_', '.', '-').take(50)
    }.filter(String::isNotEmpty).joinToString("-").ifEmpty { "clip" }
    val manager = checkNotNull(context.getSystemService(DownloadManager::class.java))
    manager.enqueue(
        DownloadManager.Request(url).setTitle(title ?: slug).setMimeType("video/mp4")
            .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            .setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, "Twitch/$filename-${System.currentTimeMillis()}.mp4"),
    )
}

private fun twitchClipUrl(clip: JSONObject): Uri? {
    val qualities = clip.getJSONArray("videoQualities")
    val token = clip.getJSONObject("playbackAccessToken")
    val signature = token.getString("signature").takeIf(String::isNotEmpty) ?: return null
    val access = token.getString("value").takeIf(String::isNotEmpty) ?: return null
    val sources = (0 until qualities.length()).mapNotNull { index ->
        val quality = qualities.getJSONObject(index)
        val address = runCatching { URI(quality.getString("sourceURL")) }.getOrNull() ?: return@mapNotNull null
        val host = address.host?.lowercase() ?: return@mapNotNull null
        if (address.scheme != "https" || address.rawUserInfo != null || address.rawFragment != null ||
            address.port !in listOf(-1, 443) ||
            !(host == "twitch.tv" || host.endsWith(".twitch.tv") || host.endsWith(".twitchcdn.net"))
        ) return@mapNotNull null
        val height = quality.optString("quality").takeWhile(Char::isDigit).toIntOrNull() ?: 0
        height to address
    }
    val source = sources.maxByOrNull { it.first }?.second ?: return null
    return Uri.parse(source.toString()).buildUpon()
        .appendQueryParameter("sig", signature).appendQueryParameter("token", access).build()
}

private fun Context.clipText(chinese: String, english: String): String =
    if (resources.configuration.locales[0].language == "zh") chinese else english

package io.github.nexalloy.revanced.twitter.downloads

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import app.morphe.extension.shared.Utils
import de.robv.android.xposed.XposedBridge
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI

/** Stream directly to MediaStore; no dependency on the system Downloads provider. */
internal class MediaDownloads(private val context: Context) {
    private companion object { val pending = HashSet<URI>() }

    fun enqueue(sources: List<URI>, total: Int = sources.size) {
        val queue = synchronized(pending) {
            val fresh = sources.distinct().filterNot(pending::contains)
            if (fresh.isEmpty()) {
                toast("没有新的可下载媒体", "No new media to download")
                return
            }
            if (pending.size + fresh.size > 8) {
                toast("下载队列已满", "Download queue is full")
                return
            }
            pending.addAll(fresh)
            fresh
        }
        toast("正在下载 ${queue.size} 项", "Downloading ${queue.size} items")
        try {
            Utils.runOnBackgroundThread {
                try {
                    val saved = queue.count { source ->
                        try {
                            save(source)
                            true
                        } catch (error: Exception) {
                            XposedBridge.log("NexAlloy X: media save failed: ${error.javaClass.simpleName}")
                            false
                        }
                    }
                    if (total == 1 && saved == 1) {
                        val folder = if (queue.single().host.equals("pbs.twimg.com", true)) "Pictures/X" else "Movies/X"
                        toast("已保存到 $folder", "Saved to $folder")
                    } else toast("已保存 $saved/$total 项", "Saved $saved/$total items")
                } finally {
                    synchronized(pending) { pending.removeAll(queue) }
                }
            }
        } catch (error: Exception) {
            synchronized(pending) { pending.removeAll(queue) }
            toast("无法开始下载，请重试", "Couldn't start download. Please retry.")
        }
    }

    private fun save(source: URI) {
        val photo = source.host.equals("pbs.twimg.com", true)
        val connection = open(source, photo)
        val resolver = context.contentResolver
        var destination: Uri? = null
        try {
            val mime = if (photo) connection.contentType.substringBefore(';').trim().lowercase() else "video/mp4"
            val ext = if (photo) requireNotNull(imageExtension(mime)) else "mp4"
            val name = downloadFileName(null, System.currentTimeMillis()).substringBeforeLast('.') + ".$ext"
            val folder = if (photo) Environment.DIRECTORY_PICTURES else Environment.DIRECTORY_MOVIES
            val volume = MediaStore.VOLUME_EXTERNAL_PRIMARY
            val collection = if (photo) MediaStore.Images.Media.getContentUri(volume) else MediaStore.Video.Media.getContentUri(volume)
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                put(MediaStore.MediaColumns.MIME_TYPE, mime)
                put(MediaStore.MediaColumns.RELATIVE_PATH, folder + "/X/")
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val uri = resolver.insert(collection, values)
                ?: throw IOException("MediaStore insert failed")
            destination = uri
            connection.inputStream.use { input ->
                val stream = resolver.openOutputStream(uri, "w") ?: throw IOException("MediaStore output unavailable")
                stream.use { output -> copyMedia(input, output, connection.contentLengthLong) }
            }
            values.clear()
            values.put(MediaStore.MediaColumns.IS_PENDING, 0)
            if (resolver.update(uri, values, null, null) != 1) throw IOException("MediaStore publish failed")
            destination = null
        } finally {
            connection.disconnect()
            destination?.let { runCatching { resolver.delete(it, null, null) } }
        }
    }

    private fun open(initial: URI, photo: Boolean): HttpURLConnection {
        var source = initial
        repeat(5) {
            val connection = source.toURL().openConnection() as HttpURLConnection
            connection.instanceFollowRedirects = false
            connection.connectTimeout = 15_000
            connection.readTimeout = 30_000
            connection.setRequestProperty("Accept", if (photo) "image/*" else "video/mp4")
            connection.setRequestProperty("Accept-Encoding", "identity")
            var accepted = false
            try {
                val status = connection.responseCode
                if (status in 300..399) {
                    val location = connection.getHeaderField("Location") ?: throw IOException("Missing media redirect")
                    val next = source.resolve(location).toString()
                    source = (if (photo) photoCdnUri(next) else videoCdnUri(next))
                        ?: throw IOException("Unexpected media redirect")
                    return@repeat
                }
                val mime = connection.contentType?.substringBefore(';')?.trim()
                val valid = if (photo) imageExtension(mime) != null else
                    mime.equals("video/mp4", true) || mime.equals("application/octet-stream", true)
                if (status != 200 || !valid) {
                    throw IOException("Unexpected media response (HTTP $status)")
                }
                accepted = true
                return connection
            } finally {
                if (!accepted) connection.disconnect()
            }
        }
        throw IOException("Too many media redirects")
    }

    private fun toast(chinese: String, english: String) {
        val language = context.resources.configuration.locales[0].language
        Utils.showToastShort(if (language == "zh") chinese else english)
    }
}

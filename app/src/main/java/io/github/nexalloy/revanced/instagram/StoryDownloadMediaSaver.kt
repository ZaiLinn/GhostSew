// Adapted from SysAdminDoc/HushGram (GPL-3.0): extensions/instagram/src/main/java/app/hushgram/extension/instagram/download/Downloader.java,
// MediaSave.java, MediaStoreWriter.java and MediaUrlPolicy.java, re-using the download/notification/naming
// pattern of NexAlloy's InstagramMediaDownloads (revanced/meta/download/DownloadMediaPatch.kt).
package io.github.nexalloy.revanced.instagram

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import app.morphe.extension.shared.Logger
import app.morphe.extension.shared.Utils
import de.robv.android.xposed.XposedBridge
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.io.PushbackInputStream
import java.lang.reflect.Field
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method
import java.net.HttpURLConnection
import java.net.URI

/** True when [rawUrl] is an https URL on Meta's media servers, the only host the saver accepts. */
internal fun igxIsMetaMediaUrl(rawUrl: String?): Boolean {
    if (rawUrl.isNullOrBlank()) return false
    val uri = runCatching { URI(rawUrl.trim()) }.getOrNull() ?: return false
    if (!uri.scheme.equals("https", ignoreCase = true)) return false
    if (uri.userInfo != null || uri.fragment != null || uri.path.isNullOrEmpty()) return false
    val host = uri.host?.lowercase().orEmpty()
    return host.endsWith(".cdninstagram.com") || host.endsWith(".fbcdn.net") ||
        host == "cdninstagram.com" || host == "fbcdn.net"
}

/** Small fail-safe reflection helpers shared by the Instagram download ports. */
internal object IgxReflect {
    fun classOrNull(loader: ClassLoader, name: String): Class<*>? =
        runCatching { Class.forName(name, false, loader) }.getOrNull()

    fun clazz(loader: ClassLoader, name: String): Class<*> =
        classOrNull(loader, name) ?: throw ClassNotFoundException(name)

    fun field(cls: Class<*>, name: String): Field =
        cls.getDeclaredField(name).apply { isAccessible = true }

    fun method(cls: Class<*>, name: String, vararg parameterTypes: Class<*>): Method =
        cls.getDeclaredMethod(name, *parameterTypes).apply { isAccessible = true }

    /** The single declared method of [cls] with the exact parameter types, or null when absent/ambiguous. */
    fun methodOrNull(cls: Class<*>, vararg parameterTypes: Class<*>): Method? =
        cls.declaredMethods.filter {
            it.parameterCount == parameterTypes.size && it.parameterTypes.contentEquals(parameterTypes)
        }.singleOrNull()?.apply { isAccessible = true }

    /** The single declared instance field of [cls] with [type], or null when absent/ambiguous. */
    fun fieldOfType(cls: Class<*>, type: Class<*>): Field? =
        cls.declaredFields.filter { !java.lang.reflect.Modifier.isStatic(it.modifiers) && it.type == type }
            .singleOrNull()?.apply { isAccessible = true }

    fun get(obj: Any?, field: Field): Any? = if (obj == null) null else runCatching { field.get(obj) }.getOrNull()

    /** Invokes [method], unwrapping [InvocationTargetException] so callers see the host's own throw. */
    fun invoke(method: Method, receiver: Any?, vararg args: Any?): Any? = try {
        method.invoke(receiver, *args)
    } catch (e: InvocationTargetException) {
        throw e.cause ?: e
    } catch (e: IllegalAccessException) {
        throw e
    }

    fun invokeOrNull(method: Method?, receiver: Any?, vararg args: Any?): Any? =
        if (method == null) null else runCatching { invoke(method, receiver, *args) }.getOrNull()

    fun invokeInt(method: Method?, receiver: Any?, vararg args: Any?): Int =
        (invokeOrNull(method, receiver, *args) as? Number)?.toInt() ?: 0
}

/** What a queued download saves: the address, the kind of file and the name it saves under. */
internal class IgxPending(
    val uri: URI,
    val isVideo: Boolean,
    val isAudio: Boolean,
    val baseName: String,
)

/**
 * Saves a queued media file to MediaStore in the background: pictures under Pictures/Instagram,
 * videos under Movies/Instagram and voice recordings under Music/Instagram, published only after the
 * response was copied completely, with a pending-row cleanup on failure. Fail-closed: every
 * failure leaves MediaStore untouched and only says so on a toast.
 */
internal object IgxMediaSaver {
    private const val MAX_PENDING = 8
    private val pending = HashSet<URI>()

    fun enqueue(context: Context, target: IgxPending, queuedToast: Pair<String, String>, doneToast: Pair<String, String>) {
        synchronized(pending) {
            if (target.uri in pending) {
                toast(context, "已在下载队列中", "Already queued for download")
                return
            }
            if (pending.size >= MAX_PENDING) {
                toast(context, "下载队列已满", "Download queue is full")
                return
            }
            pending.add(target.uri)
        }
        toast(context, queuedToast.first, queuedToast.second)
        try {
            Utils.runOnBackgroundThread {
                try {
                    save(context, target)
                    XposedBridge.log("NexAlloy IG: saved ${if (target.isVideo) "video" else if (target.isAudio) "audio" else "image"} ${target.uri}")
                    toast(context, doneToast.first, doneToast.second)
                } catch (t: Throwable) {
                    Logger.printException({ "NexAlloy IG: media save failed" }, t)
                    toast(context, "保存失败，请重试", "Save failed. Please retry.")
                } finally {
                    synchronized(pending) { pending.remove(target.uri) }
                }
            }
        } catch (t: Throwable) {
            synchronized(pending) { pending.remove(target.uri) }
            toast(context, "无法开始下载，请重试", "Couldn't start download. Please retry.")
        }
    }

    private fun save(context: Context, target: IgxPending) {
        val connection = open(target.uri)
        val resolver = context.contentResolver
        var destination: Uri? = null
        try {
            val rawStream = PushbackInputStream(connection.inputStream, 16)
            rawStream.use { input ->
                val (mimeType, ext) = if (target.isVideo) {
                    "video/mp4" to "mp4"
                } else if (target.isAudio) {
                    detectAudioFormat(input, connection.contentType)
                } else {
                    detectImageFormat(input, connection.contentType)
                }
                val fileName = buildFileName(target.baseName, System.currentTimeMillis(), ext)
                val collection = when {
                    target.isVideo -> MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                    target.isAudio -> MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                    else -> MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                }
                val relativePath = when {
                    target.isVideo -> Environment.DIRECTORY_MOVIES + "/Instagram/"
                    target.isAudio -> Environment.DIRECTORY_MUSIC + "/Instagram/"
                    else -> Environment.DIRECTORY_PICTURES + "/Instagram/"
                }
                val values = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
                    put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
                    put(MediaStore.MediaColumns.RELATIVE_PATH, relativePath)
                    put(MediaStore.MediaColumns.IS_PENDING, 1)
                }
                val uri = resolver.insert(collection, values) ?: throw IOException("MediaStore insert failed")
                destination = uri
                val out = resolver.openOutputStream(uri, "w") ?: throw IOException("MediaStore output unavailable")
                out.use { output -> copyVerified(input, output, connection.contentLengthLong) }
                values.clear()
                values.put(MediaStore.MediaColumns.IS_PENDING, 0)
                if (resolver.update(uri, values, null, null) != 1) {
                    throw IOException("MediaStore publish failed")
                }
                destination = null
            }
        } finally {
            connection.disconnect()
            destination?.let { runCatching { resolver.delete(it, null, null) } }
        }
    }

    private fun open(initial: URI): HttpURLConnection {
        var current = initial
        repeat(5) {
            val connection = current.toURL().openConnection() as HttpURLConnection
            connection.instanceFollowRedirects = false
            connection.connectTimeout = 15_000
            connection.readTimeout = 30_000
            connection.setRequestProperty("Accept", "*/*")
            connection.setRequestProperty("Accept-Encoding", "identity")
            var accepted = false
            try {
                val status = connection.responseCode
                if (status in 300..399) {
                    val location = connection.getHeaderField("Location") ?: throw IOException("Missing media redirect")
                    current = runCatching { URI(location) }.getOrNull()?.takeIf { it.scheme.equals("https", true) }
                        ?: throw IOException("Unexpected media redirect")
                    return@repeat
                }
                if (status !in 200..299) throw IOException("Unexpected media response (HTTP $status)")
                accepted = true
                return connection
            } finally {
                if (!accepted) connection.disconnect()
            }
        }
        throw IOException("Too many media redirects")
    }

    private fun detectImageFormat(input: PushbackInputStream, headerContentType: String?): Pair<String, String> {
        val probe = ByteArray(16)
        var total = 0
        while (total < probe.size) {
            val n = input.read(probe, total, probe.size - total)
            if (n <= 0) break
            total += n
        }
        if (total > 0) input.unread(probe, 0, total)
        fun b(i: Int) = probe.getOrNull(i)?.toInt()?.and(0xFF) ?: -1
        when {
            total >= 3 && b(0) == 0xFF && b(1) == 0xD8 && b(2) == 0xFF -> return "image/jpeg" to "jpg"
            total >= 8 && b(0) == 0x89 && b(1) == 'P'.code && b(2) == 'N'.code && b(3) == 'G'.code ->
                return "image/png" to "png"
            total >= 12 && b(0) == 'R'.code && b(1) == 'I'.code && b(2) == 'F'.code && b(3) == 'F'.code &&
                b(8) == 'W'.code && b(9) == 'E'.code && b(10) == 'B'.code && b(11) == 'P'.code ->
                return "image/webp" to "webp"
            total >= 12 && b(4) == 'f'.code && b(5) == 't'.code && b(6) == 'y'.code && b(7) == 'p'.code -> {
                val brand = if (total >= 12) String(probe, 8, 4, Charsets.US_ASCII) else ""
                if (brand == "avif" || brand == "avis") return "image/avif" to "avif"
                if (brand == "heic" || brand == "heix" || brand == "mif1" || brand == "msf1") {
                    return "image/heic" to "heic"
                }
            }
        }
        return when (headerContentType?.substringBefore(';')?.trim()?.lowercase()) {
            "image/png" -> "image/png" to "png"
            "image/webp" -> "image/webp" to "webp"
            "image/heic", "image/heif" -> "image/heic" to "heic"
            "image/avif" -> "image/avif" to "avif"
            else -> "image/jpeg" to "jpg"
        }
    }

    /** Voice recordings arrive as an ISO media file; name them .m4a unless the container says otherwise. */
    private fun detectAudioFormat(input: PushbackInputStream, headerContentType: String?): Pair<String, String> {
        val probe = ByteArray(12)
        var total = 0
        while (total < probe.size) {
            val n = input.read(probe, total, probe.size - total)
            if (n <= 0) break
            total += n
        }
        if (total > 0) input.unread(probe, 0, total)
        val brand = if (total >= 12) String(probe, 8, 4, Charsets.US_ASCII) else ""
        return when {
            brand == "M4A " -> "audio/mp4" to "m4a"
            brand == "opus" -> "audio/ogg" to "opus"
            brand == "OggS" -> "audio/ogg" to "ogg"
            else -> "audio/mp4" to "m4a"
        }
    }

    private fun buildFileName(baseName: String?, timestamp: Long, ext: String): String {
        val safe = baseName.orEmpty().replace(Regex("[^a-zA-Z0-9_-]"), "_").take(80).ifEmpty { "media" }
        return "IG_${safe}_$timestamp.$ext"
    }

    private fun copyVerified(input: InputStream, output: OutputStream, expectedLength: Long): Long {
        val buffer = ByteArray(64 * 1024)
        var written = 0L
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            output.write(buffer, 0, count)
            written += count
        }
        if (written == 0L || (expectedLength >= 0 && written != expectedLength)) {
            throw IOException("Incomplete media response (expected=$expectedLength, actual=$written)")
        }
        return written
    }

    fun toast(context: Context, chinese: String, english: String) {
        val language = context.resources.configuration.locales[0].language
        Utils.showToastShort(if (language == "zh") chinese else english)
    }
}

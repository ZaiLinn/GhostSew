// Adapted from SysAdminDoc/HushThreads (GPL-3.0):
// patches/src/main/kotlin/app/morphe/patches/threads/download/SaveMediaPatch.kt and MediaBridges.kt,
// extensions/threads/src/main/java/app/morphe/extension/hushthreads/download/{MediaSave,MediaStoreWriter,MediaUrlPolicy,SaveFolder,DownloadQuality}.java
// (Save media runtime helper for the NexAlloy runtime-hook port, following the saver pattern of
// NexAlloy's Instagram download ports in revanced/instagram/StoryDownloadMediaSaver.kt).
//
// The build-time patch writes stubs into an injected extension that bridge into the media model.
// This port reads the same model through reflection instead: Media's own lists (video renditions,
// image candidates, carousel pages) read by their 450-verified obfuscated getters, and the picture
// saved is the largest listed size, the video the largest listed rendition — HushThreads'
// graph-wide best-address search (RenditionPicker) and its DASH rendition joining (Mp4Join) are
// not ported; a text post's linked or quoted post video is not ported either.
package io.github.nexalloy.revanced.threads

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

/**
 * True when [rawUrl] is an https URL on Meta's media servers, the only host the saver accepts.
 */
internal fun threadsIsMetaMediaUrl(rawUrl: String?): Boolean {
    if (rawUrl.isNullOrBlank()) return false
    val uri = runCatching { URI(rawUrl.trim()) }.getOrNull() ?: return false
    if (!uri.scheme.equals("https", ignoreCase = true)) return false
    if (uri.userInfo != null || uri.fragment != null || uri.path.isNullOrEmpty()) return false
    val host = uri.host?.lowercase().orEmpty()
    return host.endsWith(".cdninstagram.com") || host.endsWith(".fbcdn.net") ||
        host == "cdninstagram.com" || host == "fbcdn.net"
}

/** Small fail-safe reflection helpers shared by the Threads ports. */
internal object ThreadsReflect {
    fun classOrNull(loader: ClassLoader, name: String): Class<*>? =
        runCatching { Class.forName(name, false, loader) }.getOrNull()

    fun clazz(loader: ClassLoader, name: String): Class<*> =
        classOrNull(loader, name) ?: throw ClassNotFoundException(name)

    fun field(cls: Class<*>, name: String): Field =
        cls.getDeclaredField(name).apply { isAccessible = true }

    /** The value of [field] on [obj], or null when [obj] is null or the read fails. */
    fun get(obj: Any?, field: Field): Any? =
        if (obj == null) null else runCatching { field.get(obj) }.getOrNull()

    /** The single declared method of [cls] with the exact parameter types, or null when absent/ambiguous. */
    fun methodOrNull(cls: Class<*>, vararg parameterTypes: Class<*>): Method? =
        cls.declaredMethods.filter {
            it.parameterCount == parameterTypes.size && it.parameterTypes.contentEquals(parameterTypes)
        }.singleOrNull()?.apply { isAccessible = true }

    /** The single no-argument declared method of [cls] named [name], or null when absent/ambiguous. */
    fun noArgNamed(cls: Class<*>, name: String): Method? =
        cls.declaredMethods.filter { it.name == name && it.parameterCount == 0 }
            .singleOrNull()?.apply { isAccessible = true }

    fun invoke(method: Method, receiver: Any?, vararg args: Any?): Any? = try {
        method.invoke(receiver, *args)
    } catch (e: InvocationTargetException) {
        throw e.cause ?: e
    } catch (e: IllegalAccessException) {
        throw e
    }

    fun invokeOrNull(method: Method?, receiver: Any?, vararg args: Any?): Any? =
        if (method == null) null else runCatching { invoke(method, receiver, *args) }.getOrNull()

    fun invokeInt(method: Method?, receiver: Any?): Int =
        (invokeOrNull(method, receiver) as? Number)?.toInt() ?: 0

    fun invokeString(method: Method?, receiver: Any?): String? =
        invokeOrNull(method, receiver) as? String
}

/**
 * The media model of Threads 450 as the save port reads it, resolved fail-closed before anything is
 * hooked: the post's video renditions, image sizes, carousel pages, kind and code, each candidate's
 * address and size. All getters are the 450-verified obfuscated names; a wrong build throws in
 * [resolve] and the caller skips the patch.
 */
internal class ThreadsSaveBindings(
    val mediaClass: Class<*>,
    val videoVersionsMethod: Method,
    val imageInfoMethod: Method,
    val carouselMethod: Method,
    val mediaTypeMethod: Method,
    val mediaCodeMethod: Method,
    val candidatesMethod: Method,
    val imageUrlGetMethod: Method,
    val imageUrlWidthMethod: Method,
    val imageUrlHeightMethod: Method,
    val versionUrlMethod: Method,
    val versionWidthMethod: Method,
    val versionHeightMethod: Method,
) {
    companion object {
        /** Instagram's media_type for a photo. */
        const val MEDIA_TYPE_PHOTO = 1

        /** Instagram's media_type for a video. */
        const val MEDIA_TYPE_VIDEO = 2

        fun resolve(loader: ClassLoader): ThreadsSaveBindings {
            val mediaClass = ThreadsReflect.clazz(loader, "com.instagram.feed.media.Media")
            val imageInfoClass = ThreadsReflect.clazz(loader, "com.instagram.model.mediasize.ImageInfo")
            val imageUrlClass = ThreadsReflect.clazz(loader, "com.instagram.common.typedurl.ImageUrl")
            val videoVersionClass = ThreadsReflect.clazz(loader, "com.instagram.api.schemas.VideoVersionIntf")

            fun noArg(name: String, returns: Class<*>): Method =
                ThreadsReflect.noArgNamed(mediaClass, name)?.takeIf {
                    it.returnType == returns
                } ?: throw NoSuchMethodException("Media.$name() -> $returns")

            // Media's 450-verified getters (AAW video_versions, A3D image_versions2, A8Z
            // carousel_media, A6J media_type, A7B code).
            val videoVersionsMethod = noArg("AAW", List::class.java)
            val imageInfoMethod = noArg("A3D", imageInfoClass)
            val carouselMethod = noArg("A8Z", List::class.java)
            val mediaTypeMethod = noArg("A6J", Int::class.javaObjectType)
            val mediaCodeMethod = noArg("A7B", String::class.java)

            // ImageInfo's candidates list (BJF on 450, whose twin ClW answers another list) and
            // ImageUrl's kept getters.
            val candidatesMethod = ThreadsReflect.noArgNamed(imageInfoClass, "BJF")
                ?.takeIf { it.returnType == List::class.java }
                ?: throw NoSuchMethodException("ImageInfo candidates reader")
            fun imageUrlMethod(name: String, returns: Class<*>): Method =
                ThreadsReflect.noArgNamed(imageUrlClass, name)?.takeIf { it.returnType == returns }
                    ?: throw NoSuchMethodException("ImageUrl.$name")
            val imageUrlGetMethod = imageUrlMethod("getUrl", String::class.java)
            val imageUrlWidthMethod = imageUrlMethod("getWidth", Int::class.javaPrimitiveType!!)
            val imageUrlHeightMethod = imageUrlMethod("getHeight", Int::class.javaPrimitiveType!!)

            // VideoVersionIntf's kept getUrl and 450-verified width/height readers (D6k / BqN).
            fun versionMethod(name: String, returns: Class<*>): Method =
                ThreadsReflect.noArgNamed(videoVersionClass, name)?.takeIf { it.returnType == returns }
                    ?: throw NoSuchMethodException("VideoVersionIntf.$name")
            val versionUrlMethod = versionMethod("getUrl", String::class.java)
            val versionWidthMethod = versionMethod("D6k", Int::class.javaObjectType)
            val versionHeightMethod = versionMethod("BqN", Int::class.javaObjectType)

            return ThreadsSaveBindings(
                mediaClass = mediaClass,
                videoVersionsMethod = videoVersionsMethod,
                imageInfoMethod = imageInfoMethod,
                carouselMethod = carouselMethod,
                mediaTypeMethod = mediaTypeMethod,
                mediaCodeMethod = mediaCodeMethod,
                candidatesMethod = candidatesMethod,
                imageUrlGetMethod = imageUrlGetMethod,
                imageUrlWidthMethod = imageUrlWidthMethod,
                imageUrlHeightMethod = imageUrlHeightMethod,
                versionUrlMethod = versionUrlMethod,
                versionWidthMethod = versionWidthMethod,
                versionHeightMethod = versionHeightMethod,
            )
        }
    }
}

/** What a queued download saves: the address, the kind of file and the name it saves under. */
internal class ThreadsPending(
    val uri: URI,
    val isVideo: Boolean,
    val baseName: String,
)

/**
 * Saves a queued media file to MediaStore in the background: pictures under Pictures/Threads and
 * videos under Movies/Threads (HushThreads' fixed default folder), published only after the
 * response was copied completely, with a pending-row cleanup on failure. Fail-closed: every failure
 * leaves MediaStore untouched and only says so on a toast.
 */
internal object ThreadsMediaSaver {
    private const val MAX_PENDING = 8
    private val pending = HashSet<URI>()

    fun enqueue(context: Context, target: ThreadsPending, queuedToast: Pair<String, String>, doneToast: Pair<String, String>) {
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
                    XposedBridge.log(
                        "NexAlloy Threads: saved ${if (target.isVideo) "video" else "image"} ${target.uri}"
                    )
                    toast(context, doneToast.first, doneToast.second)
                } catch (t: Throwable) {
                    Logger.printException({ "NexAlloy Threads: media save failed" }, t)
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

    private fun save(context: Context, target: ThreadsPending) {
        val connection = open(target.uri)
        val resolver = context.contentResolver
        var destination: Uri? = null
        try {
            val rawStream = PushbackInputStream(connection.inputStream, 16)
            rawStream.use { input ->
                val (mimeType, ext) = if (target.isVideo) {
                    "video/mp4" to "mp4"
                } else {
                    detectImageFormat(input, connection.contentType)
                }
                val fileName = buildFileName(target.baseName, System.currentTimeMillis(), ext)
                val collection = if (target.isVideo) {
                    MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                } else {
                    MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                }
                val relativePath = if (target.isVideo) {
                    Environment.DIRECTORY_MOVIES + "/Threads/"
                } else {
                    Environment.DIRECTORY_PICTURES + "/Threads/"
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

    private fun buildFileName(baseName: String?, timestamp: Long, ext: String): String {
        val safe = baseName.orEmpty().replace(Regex("[^a-zA-Z0-9_-]"), "_").take(80).ifEmpty { "media" }
        return "Threads_${safe}_$timestamp.$ext"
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

/**
 * The largest picture size a post's Media lists, on Meta's media servers only, or null when the
 * post carries no downloadable picture.
 */
internal fun threadsBestImageUrl(bindings: ThreadsSaveBindings, media: Any?): URI? {
    val imageInfo = ThreadsReflect.invokeOrNull(bindings.imageInfoMethod, media) ?: return null
    val candidates = ThreadsReflect.invokeOrNull(bindings.candidatesMethod, imageInfo) as? Iterable<*>
        ?: return null
    var best: URI? = null
    var bestArea = -1L
    for (candidate in candidates) {
        if (candidate == null) continue
        val url = ThreadsReflect.invokeString(bindings.imageUrlGetMethod, candidate) ?: continue
        if (!threadsIsMetaMediaUrl(url)) continue
        val uri = runCatching { URI(url.trim()) }.getOrNull() ?: continue
        val width = ThreadsReflect.invokeInt(bindings.imageUrlWidthMethod, candidate)
        val height = ThreadsReflect.invokeInt(bindings.imageUrlHeightMethod, candidate)
        val area = if (width > 0 && height > 0) width.toLong() * height else Long.MAX_VALUE / 2
        if (best == null || area > bestArea) {
            best = uri
            bestArea = area
        }
    }
    return best
}

/** The post's video at the largest listed resolution, on Meta's media servers only, or null. */
internal fun threadsBestVideoUrl(bindings: ThreadsSaveBindings, media: Any?): URI? {
    val versions = ThreadsReflect.invokeOrNull(bindings.videoVersionsMethod, media) as? Iterable<*>
        ?: return null
    var best: URI? = null
    var bestArea = -1L
    for (version in versions) {
        if (version == null) continue
        val url = ThreadsReflect.invokeString(bindings.versionUrlMethod, version) ?: continue
        if (!threadsIsMetaMediaUrl(url)) continue
        val uri = runCatching { URI(url.trim()) }.getOrNull() ?: continue
        val width = (ThreadsReflect.invokeOrNull(bindings.versionWidthMethod, version) as? Number)?.toInt() ?: 0
        val height = (ThreadsReflect.invokeOrNull(bindings.versionHeightMethod, version) as? Number)?.toInt() ?: 0
        val area = if (width > 0 && height > 0) width.toLong() * height else Long.MAX_VALUE / 2
        if (best == null || area > bestArea) {
            best = uri
            bestArea = area
        }
    }
    return best
}

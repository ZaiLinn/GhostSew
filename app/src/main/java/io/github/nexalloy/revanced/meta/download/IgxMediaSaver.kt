package io.github.nexalloy.revanced.meta.download

import android.content.ContentValues
import android.content.Context
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import app.morphe.extension.shared.Logger
import app.morphe.extension.shared.Utils
import de.robv.android.xposed.XposedBridge
import io.github.nexalloy.revanced.instagram.igWarn
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.io.PushbackInputStream
import java.net.HttpURLConnection
import java.net.URI
import java.util.Locale

/** Media collection kind used by every Meta media saver (images, videos, and voice/audio). */
internal enum class MediaKind(val directory: String, val label: String) {
    IMAGE(Environment.DIRECTORY_PICTURES, "Pictures/Instagram"),
    VIDEO(Environment.DIRECTORY_MOVIES, "Movies/Instagram"),
    AUDIO(Environment.DIRECTORY_MUSIC, "Music/Instagram"),
}

/** What a queued download saves: the CDN address, media kind, and the name stem it saves under. */
internal data class MediaSaveRequest(
    val uri: URI,
    val kind: MediaKind,
    val baseName: String,
)

/**
 * The media itself couldn't be fetched: an expired link, a refused CDN response, or a response
 * that stopped short of its declared length. Nothing about the phone's storage.
 */
internal class MediaSourceException(message: String, cause: Throwable? = null) : IOException(message, cause)

/**
 * The bytes arrived but couldn't be written: no space left, a refused MediaStore row, a failed
 * rename. Retrying the same link won't help.
 */
internal class MediaStorageException(message: String, cause: Throwable? = null) : IOException(message, cause)

/**
 * The single media-saving backend shared by DownloadMedia, StoryDownload (+ its old saver),
 * ProfilePictureSave, VoiceMessageDownload, and CallRecordRecorder:
 *  - Meta CDN host allowlist (cdninstagram.com / fbcdn.net) on the initial URL and EVERY redirect hop;
 *  - MIME/extension sniffing by magic bytes (image formats, MP4 video, and Ogg/Opus/M4A/MP3 audio
 *    with the OggS signature read at offset 0 rather than granule position bytes);
 *  - API 29+ MediaStore with RELATIVE_PATH and IS_PENDING cleanup on failure;
 *  - API 27-28 public Pictures/Movies/Music/Instagram write via .part + fsync + rename + media scan
 *    (never touching VOLUME_EXTERNAL_PRIMARY / RELATIVE_PATH / IS_PENDING on those releases);
 *  - one shared download queue (deduplicated URIs, max 8 pending) and redacted URL logging.
 */
internal object IgxMediaSaver {
    private const val MAX_PENDING = 8
    private const val MAX_REDIRECTS = 5
    private val pending = HashSet<URI>()

    private val META_MEDIA_HOSTS = listOf("cdninstagram.com", "fbcdn.net")

    fun isMetaMediaHost(host: String?): Boolean {
        if (host.isNullOrBlank()) return false
        val h = host.lowercase(Locale.ROOT).trimEnd('.')
        return META_MEDIA_HOSTS.any { h == it || h.endsWith(".$it") }
    }

    fun isAllowedMediaUri(uri: URI): Boolean {
        if (!uri.scheme.equals("https", ignoreCase = true)) return false
        if (uri.userInfo != null || uri.fragment != null) return false
        if (uri.port != -1 && uri.port != 443) return false
        if (uri.path.isNullOrEmpty()) return false
        return isMetaMediaHost(uri.host)
    }

    fun isAllowedMediaUrl(rawUrl: String?): Boolean {
        if (rawUrl.isNullOrBlank()) return false
        val uri = runCatching { URI(rawUrl.trim()) }.getOrNull() ?: return false
        return isAllowedMediaUri(uri)
    }

    fun enqueue(
        context: Context,
        target: MediaSaveRequest,
        queuedToast: Pair<String, String>,
        doneToast: Pair<String, String>,
        originalPhoto: (() -> OriginalPhoto?)? = null,
    ) {
        val appContext = context.applicationContext ?: context
        synchronized(pending) {
            if (target.uri in pending) {
                toast(appContext, "已在下载队列中", "Already queued for download")
                return
            }
            if (pending.size >= MAX_PENDING) {
                toast(appContext, "下载队列已满", "Download queue is full")
                return
            }
            pending.add(target.uri)
        }
        toast(appContext, queuedToast.first, queuedToast.second)
        try {
            Utils.runOnBackgroundThread {
                var qualityLookupFailed = false
                try {
                    val effectiveUri = if (target.kind == MediaKind.IMAGE && originalPhoto != null) {
                        val original = runCatching { originalPhoto.invoke() }
                            .onFailure { failure ->
                                qualityLookupFailed = true
                                Logger.printDebug { "Original image lookup failed: ${failure.javaClass.simpleName}" }
                            }
                            .getOrNull()
                        if (original != null && isAllowedMediaUri(original.uri)) original.uri else target.uri
                    } else target.uri
                    val finalTarget = target.copy(uri = effectiveUri)
                    val redacted = "${effectiveUri.scheme}://${effectiveUri.host}"
                    save(appContext, finalTarget)
                    XposedBridge.log("GhostSew IG: saved ${target.kind.label} media from $redacted")
                    if (qualityLookupFailed) {
                        toast(
                            appContext,
                            "原图获取失败，已保存可用画质到 ${target.kind.label}",
                            "Original unavailable; saved available quality to ${target.kind.label}",
                        )
                    } else {
                        toast(appContext, doneToast.first, doneToast.second)
                    }
                } catch (t: Throwable) {
                    igWarn("GhostSew IG: media save failed for ${target.kind.label}", t)
                    val (chinese, english) = saveFailureToast(t)
                    toast(appContext, chinese, english)
                } finally {
                    synchronized(pending) { pending.remove(target.uri) }
                }
            }
        } catch (t: Throwable) {
            synchronized(pending) { pending.remove(target.uri) }
            toast(appContext, "无法开始下载，请重试", "Couldn't start download. Please retry.")
        }
    }

    private fun save(context: Context, target: MediaSaveRequest) {
        try {
            openAllowed(target.uri).use { connection ->
                PushbackInputStream(connection.inputStream, 64).use { input ->
                    val (mimeType, ext) = sniffFormat(target.kind, input, connection.contentType)
                    val fileName = buildFileName(target.baseName, System.currentTimeMillis(), ext)
                    saveToLibrary(
                        context = context,
                        input = input,
                        expectedBytes = connection.contentLengthLong,
                        fileName = fileName,
                        mimeType = mimeType,
                        kind = target.kind,
                    )
                }
            }
        } catch (e: MediaStorageException) {
            throw e
        } catch (e: IOException) {
            // Anything else raised before or while reading the response is the source's.
            throw MediaSourceException(e.message ?: "Media fetch failed", e)
        }
    }

    /**
     * Publishes a byte stream into the system gallery/music library. Throws on failure and never
     * leaves a half-written pending MediaStore row or a .part file behind.
     */
    @Throws(IOException::class)
    fun saveToLibrary(
        context: Context,
        input: InputStream,
        expectedBytes: Long,
        fileName: String,
        mimeType: String,
        kind: MediaKind,
    ) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            saveViaMediaStoreQPlus(context, input, expectedBytes, fileName, mimeType, kind)
        } else {
            saveToPublicFolderLegacy(context, input, expectedBytes, fileName, mimeType, kind)
        }
    }

    private fun saveViaMediaStoreQPlus(
        context: Context,
        input: InputStream,
        expectedBytes: Long,
        fileName: String,
        mimeType: String,
        kind: MediaKind,
    ) {
        val resolver = context.contentResolver
        val collection = when (kind) {
            MediaKind.VIDEO -> MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            MediaKind.AUDIO -> MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            MediaKind.IMAGE -> MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        }
        val relativePath = when (kind) {
            MediaKind.VIDEO -> Environment.DIRECTORY_MOVIES + "/Instagram/"
            MediaKind.AUDIO -> Environment.DIRECTORY_MUSIC + "/Instagram/"
            MediaKind.IMAGE -> Environment.DIRECTORY_PICTURES + "/Instagram/"
        }
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
            put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
            put(MediaStore.MediaColumns.RELATIVE_PATH, relativePath)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = storage("MediaStore insert failed") { resolver.insert(collection, values) }
            ?: throw MediaStorageException("MediaStore insert failed")
        var pendingUri: Uri? = uri
        try {
            val out = storage("MediaStore output failed") { resolver.openOutputStream(uri, "w") }
                ?: throw MediaStorageException("MediaStore output unavailable")
            try {
                out.use { output -> copyVerified(input, output, expectedBytes) }
            } catch (e: MediaSourceException) {
                throw e
            } catch (e: MediaStorageException) {
                throw e
            } catch (e: IOException) {
                // Only the stream's own close can still fail here; the bytes were the source's job.
                throw MediaStorageException("MediaStore write failed", e)
            }

            values.clear()
            values.put(MediaStore.MediaColumns.IS_PENDING, 0)
            val published = storage("MediaStore publish failed") { resolver.update(uri, values, null, null) }
            if (published != 1) {
                throw MediaStorageException("MediaStore publish failed")
            }
            pendingUri = null
        } finally {
            pendingUri?.let { runCatching { resolver.delete(it, null, null) } }
        }
    }

    /**
     * A ContentResolver call that fails on the phone's side — a refused row, a full disk, a dead
     * provider, an output stream that can't be opened — read as a storage failure. A missing
     * permission stays a [SecurityException] so it keeps its own message.
     */
    internal fun <T> storage(what: String, block: () -> T): T = try {
        block()
    } catch (e: SecurityException) {
        throw e
    } catch (e: IOException) {
        throw MediaStorageException(what, e)
    } catch (e: RuntimeException) {
        throw MediaStorageException(what, e)
    }

    @Suppress("DEPRECATION")
    private fun saveToPublicFolderLegacy(
        context: Context,
        input: InputStream,
        expectedBytes: Long,
        fileName: String,
        mimeType: String,
        kind: MediaKind,
    ) {
        val publicDir = Environment.getExternalStoragePublicDirectory(kind.directory)
        val folder = File(publicDir, "Instagram")
        if (!folder.isDirectory && !folder.mkdirs()) {
            throw MediaStorageException("Cannot create ${folder.absolutePath}")
        }
        val target = File(folder, fileName)
        val temp = File(folder, "$fileName.part")
        try {
            FileOutputStream(temp).use { output ->
                copyVerified(input, output, expectedBytes)
                output.fd.sync()
            }
            if (target.exists() && !target.delete()) {
                throw MediaStorageException("Cannot replace existing ${target.name}")
            }
            if (!temp.renameTo(target)) {
                throw MediaStorageException("Cannot finalize ${target.name}")
            }
            MediaScannerConnection.scanFile(context, arrayOf(target.absolutePath), arrayOf(mimeType), null)
        } catch (e: MediaSourceException) {
            runCatching { if (temp.exists()) temp.delete() }
            throw e
        } catch (e: MediaStorageException) {
            runCatching { if (temp.exists()) temp.delete() }
            throw e
        } catch (e: IOException) {
            // The output stream's own open or close, a sync, or the rename: all the phone's side.
            runCatching { if (temp.exists()) temp.delete() }
            throw MediaStorageException("Cannot write ${target.name}", e)
        } catch (t: Throwable) {
            runCatching { if (temp.exists()) temp.delete() }
            throw t
        }
    }

    /** Opens [initial] only when it and every redirect hop stay on Meta's HTTPS media CDN hosts. */
    fun openAllowed(initial: URI): HttpURLConnection {
        var current = initial
        repeat(MAX_REDIRECTS) {
            if (!isAllowedMediaUri(current)) {
                throw IOException("Media URL is not on the allowed Meta CDN hosts")
            }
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
                    val location = connection.getHeaderField("Location")
                        ?: throw IOException("Missing media redirect")
                    current = runCatching { current.resolve(location) }.getOrNull()
                        ?: throw IOException("Invalid media redirect")
                    if (!isAllowedMediaUri(current)) {
                        throw IOException("Media redirect left the allowed Meta CDN hosts")
                    }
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

    private fun HttpURLConnection.use(block: (HttpURLConnection) -> Unit) {
        try {
            block(this)
        } finally {
            disconnect()
        }
    }

    private fun sniffFormat(kind: MediaKind, input: PushbackInputStream, headerContentType: String?): Pair<String, String> {
        val probe = ByteArray(64)
        var total = 0
        while (total < probe.size) {
            val n = input.read(probe, total, probe.size - total)
            if (n <= 0) break
            total += n
        }
        if (total > 0) input.unread(probe, 0, total)
        return sniffFormatBytes(kind, probe.copyOf(total), headerContentType)
    }

    /** Pure magic-byte format sniffing, split out so JVM unit tests can exercise every signature. */
    internal fun sniffFormatBytes(kind: MediaKind, probe: ByteArray, headerContentType: String?): Pair<String, String> {
        val normalizedHeader = headerContentType?.substringBefore(';')?.trim()?.lowercase(Locale.ROOT)
        fun b(i: Int) = probe.getOrNull(i)?.toInt()?.and(0xFF) ?: -1
        val ftyp = probe.size >= 12 && b(4) == 'f'.code && b(5) == 't'.code && b(6) == 'y'.code && b(7) == 'p'.code

        if (kind == MediaKind.IMAGE || probe.size >= 3 && b(0) == 0xFF && b(1) == 0xD8 && b(2) == 0xFF) {
            when {
                b(0) == 0xFF && b(1) == 0xD8 && b(2) == 0xFF -> return "image/jpeg" to "jpg"
                b(0) == 0x89 && b(1) == 'P'.code && b(2) == 'N'.code && b(3) == 'G'.code -> return "image/png" to "png"
                b(0) == 'R'.code && b(1) == 'I'.code && b(2) == 'F'.code && b(3) == 'F'.code &&
                    b(8) == 'W'.code && b(9) == 'E'.code && b(10) == 'B'.code && b(11) == 'P'.code ->
                    return "image/webp" to "webp"
                ftyp -> {
                    val brand = String(probe, 8, 4, Charsets.US_ASCII)
                    if (brand == "avif" || brand == "avis") return "image/avif" to "avif"
                    if (brand == "heic" || brand == "heix" || brand == "hevc" || brand == "mif1" || brand == "msf1") {
                        return "image/heic" to "heic"
                    }
                }
            }
            return when (normalizedHeader) {
                "image/png" -> "image/png" to "png"
                "image/webp" -> "image/webp" to "webp"
                "image/heic", "image/heif" -> "image/heic" to "heic"
                "image/avif" -> "image/avif" to "avif"
                else -> "image/jpeg" to "jpg"
            }
        }

        if (kind == MediaKind.AUDIO) {
            // Ogg container: "OggS" magic sits at offset 0 (bytes 6..13 are granule position,
            // not the format brand). OpusHead is the first packet after the segment table.
            if (probe.size >= 4 && String(probe, 0, 4, Charsets.US_ASCII) == "OggS") {
                val ascii = String(probe, Charsets.ISO_8859_1)
                return if (ascii.contains("OpusHead")) "audio/ogg" to "opus" else "audio/ogg" to "ogg"
            }
            if (ftyp) {
                val brand = String(probe, 8, 4, Charsets.US_ASCII)
                if (brand == "opus") return "audio/ogg" to "opus"
                return "audio/mp4" to "m4a"
            }
            if (probe.size >= 3 && String(probe, 0, 3, Charsets.US_ASCII) == "ID3" ||
                b(0) == 0xFF && (b(1) and 0xE0) == 0xE0
            ) {
                return "audio/mpeg" to "mp3"
            }
            return when (normalizedHeader) {
                "audio/ogg", "application/ogg", "audio/opus" -> "audio/ogg" to "ogg"
                "audio/mpeg", "audio/mp3" -> "audio/mpeg" to "mp3"
                else -> "audio/mp4" to "m4a"
            }
        }

        // VIDEO
        if (probe.size >= 4 && b(0) == 0x1A && b(1) == 0x45 && b(2) == 0xDF && b(3) == 0xA3) {
            return "video/webm" to "webm"
        }
        return "video/mp4" to "mp4"
    }

    private fun buildFileName(baseName: String?, timestamp: Long, ext: String): String {
        val safe = baseName.orEmpty().replace(Regex("[^a-zA-Z0-9_-]"), "_").take(80).ifEmpty { "media" }
        return "IG_${safe}_$timestamp.$ext"
    }

    /**
     * Copies [input] into [output], answering the length. The two halves fail for different reasons,
     * so they are told apart here: a read that fails or a response shorter than its declared length
     * is the source's ([MediaSourceException]); a write that fails is the phone's
     * ([MediaStorageException]).
     */
    @Throws(IOException::class)
    internal fun copyVerified(input: InputStream, output: OutputStream, expectedLength: Long): Long {
        val buffer = ByteArray(64 * 1024)
        var written = 0L
        while (true) {
            val count = try {
                input.read(buffer)
            } catch (e: IOException) {
                throw MediaSourceException("Media read failed", e)
            }
            if (count < 0) break
            try {
                output.write(buffer, 0, count)
            } catch (e: IOException) {
                throw MediaStorageException("Media write failed", e)
            }
            written += count
        }
        if (written == 0L || (expectedLength >= 0 && written != expectedLength)) {
            throw MediaSourceException("Incomplete media response (expected=$expectedLength, actual=$written)")
        }
        return written
    }

    internal fun saveFailureToast(error: Throwable): Pair<String, String> = when (error) {
        is SecurityException -> "保存失败：存储权限不足" to "Save failed: storage permission denied"
        is MediaStorageException -> "保存失败：存储空间不足或写入失败" to "Save failed: not enough storage or a write error"
        is MediaSourceException -> "保存失败：链接失效或网络异常" to "Save failed: link expired or network error"
        is IOException -> "保存失败，请重试" to "Save failed. Please retry."
        else -> "保存失败，请重试" to "Save failed. Please retry."
    }

    fun toast(context: Context, chinese: String, english: String) {
        val locales = context.resources.configuration.locales
        val language = if (locales.size() > 0) locales[0].language else "en"
        Utils.showToastShort(if (language == "zh") chinese else english)
    }
}

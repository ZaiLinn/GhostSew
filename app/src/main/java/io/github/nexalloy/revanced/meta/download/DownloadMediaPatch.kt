package io.github.nexalloy.revanced.meta.download

import io.github.nexalloy.revanced.instagram.instagramVersions
import io.github.nexalloy.revanced.instagram.isInstagram459
import io.github.nexalloy.revanced.instagram.MEDIA_459
import io.github.nexalloy.revanced.instagram.igGetter
import io.github.nexalloy.revanced.instagram.readIgField
import android.content.Context
import android.net.Uri
import android.os.Build
import android.view.View
import app.morphe.extension.shared.Logger
import app.morphe.extension.shared.Utils
import io.github.nexalloy.hookMethod
import io.github.nexalloy.patch
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.lang.reflect.Field
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method
import java.net.HttpURLConnection
import java.net.URI
import java.util.concurrent.atomic.AtomicInteger

/**
 * Appends a native "Download" row to the Instagram feed post overflow bottom sheet (⋯ menu),
 * downloading the highest-resolution image or progressive MP4 video (including active carousel
 * slides) in the background and publishing it to MediaStore.
 *
 * Obfuscated X.* and Media member bindings are locked to [instagramVersions] and
 * resolved fail-closed up front so an incompatible build skips installation cleanly.
 */
val DownloadMedia = patch(
    name = "Download media",
    description = "Add a Download option to the feed post menu (Instagram 457 and 459).",
    supportedVersions = instagramVersions,
) {
    val bindings = try {
        SheetAndMediaBindings.resolve(classLoader)
    } catch (t: Throwable) {
        Logger.printException(
            { "Download media: missing hook points or bindings, installing nothing" },
            t
        )
        return@patch
    }

    val downloads = InstagramMediaDownloads(appContext)

    bindings.showSheetMethod.hookMethod {
        before { param ->
            try {
                val rootMedia = param.args[0] ?: return@before
                val sheetBuilder = param.args[2] ?: return@before
                val helper = param.args[4] ?: return@before
                val carouselIndex = (param.args[6] as? Long)?.toInt() ?: 0
                val context = bindings.resolveContext(helper) ?: return@before

                bindings.appendDownloadRow(context, sheetBuilder) {
                    try {
                        val target = bindings.resolveDownloadTarget(rootMedia, carouselIndex, helper)
                        if (target == null) {
                            downloads.toast("未找到可下载的媒体资源", "No downloadable media found")
                        } else {
                            downloads.enqueue(target)
                        }
                    } catch (t: Throwable) {
                        failure(t)
                        downloads.toast("无法解析媒体链接", "Couldn't resolve media URL")
                    }
                }
            } catch (t: Throwable) {
                // Fail-closed: leave the original overflow sheet untouched.
                failure(t)
            }
        }
    }

    Logger.printInfo { "Download media installed (Instagram $installedVersionName)" }
}

private const val OVERFLOW_HELPER_CLASS = "X.03Qf"
private const val SHEET_BUILDER_CLASS = "X.0Zwh"
private const val BUTTON_ITEM_CLASS = "X.0PHK"
private const val MEDIA_OPTION_ENUM_CLASS = "com.instagram.feed.media.mediaoption.MediaOption\$Option"
private const val MEDIA_CLASS = "com.instagram.feed.media.Media"
private const val IMAGE_INFO_CLASS = "com.instagram.model.mediasize.ImageInfo"
private const val EXTENDED_IMAGE_URL_CLASS = "com.instagram.model.mediasize.ExtendedImageUrl"
private const val VIDEO_VERSION_INTF_CLASS = "com.instagram.api.schemas.VideoVersionIntf"

private const val DOWNLOAD_ROW_LABEL = "Download"
private const val MEDIA_TYPE_PHOTO = 1

private val failures = AtomicInteger(0)

private fun failure(t: Throwable) {
    if (failures.incrementAndGet() <= 5) {
        Logger.printException({ "Download media skipped after binding error" }, t)
    }
}

private fun invokeUnwrapped(method: Method, receiver: Any?, vararg args: Any?): Any? {
    return try {
        method.invoke(receiver, *args)
    } catch (e: InvocationTargetException) {
        throw e.cause ?: e
    }
}

private class DownloadRowClickListener(
    private val onDownload: () -> Unit,
) : View.OnClickListener {
    override fun onClick(v: View?) = onDownload()
}

internal data class DownloadTarget(
    val uri: URI,
    val mediaId: String?,
    val isVideo: Boolean,
    val originalPhoto: (() -> OriginalPhoto?)? = null,
)

private class SheetAndMediaBindings(
    val showSheetMethod: Method,
    private val helperFragmentField: Field,
    private val fragmentGetContextMethod: Method,
    private val addRowMethod: Method,
    private val sheetItemsField: Field,
    private val buttonItemClass: Class<*>,
    private val buttonItemIconField: Field,
    private val buttonItemClickField: Field,
    private val downloadOptionField: Field,
    private val optionIconMethod: Method,
    private val mediaCarouselMethod: Method,
    private val mediaVideoVersionsMethod: Method,
    private val mediaImageInfoMethod: Method,
    private val mediaTypeMethod: Method,
    private val mediaOriginalWidthMethod: Method,
    private val mediaOriginalHeightMethod: Method,
    private val mediaIdMethod: Method,
    private val mediaCodeMethod: Method,
    private val mediaFallbackImageField: Field,
    private val imageCandidatesMethod: Method,
    private val extendedImageUrlClass: Class<*>,
    private val imageUrlMethod: Method,
    private val imageWidthMethod: Method,
    private val imageHeightMethod: Method,
    private val imageFallbackField: Field,
    private val videoVersionIntfClass: Class<*>,
    private val videoUrlMethod: Method,
    private val videoWidthMethod: Method,
    private val videoHeightMethod: Method,
) {
    @Volatile
    private var cachedDownloadIconRes: Int = 0

    fun resolveContext(helper: Any): Context? {
        val fragment = helperFragmentField.get(helper) ?: return null
        return invokeUnwrapped(fragmentGetContextMethod, fragment) as? Context
    }

    fun appendDownloadRow(context: Context, sheetBuilder: Any, onDownload: () -> Unit) {
        val items = sheetItemsField.get(sheetBuilder) as? Iterable<*>
        var sawButtonItem = false
        var anyButtonHasIcon = false
        if (items != null) {
            for (item in items) {
                if (item != null && buttonItemClass.isInstance(item)) {
                    if (buttonItemClickField.get(item) is DownloadRowClickListener) {
                        return
                    }
                    sawButtonItem = true
                    if (buttonItemIconField.getInt(item) != -1) {
                        anyButtonHasIcon = true
                    }
                }
            }
        }
        val iconRes = if (sawButtonItem && !anyButtonHasIcon) -1 else resolveDownloadIconRes()
        val listener = DownloadRowClickListener(onDownload)
        invokeUnwrapped(addRowMethod, sheetBuilder, context, listener, DOWNLOAD_ROW_LABEL, iconRes)
    }

    private fun resolveDownloadIconRes(): Int {
        val cached = cachedDownloadIconRes
        if (cached != 0) return cached
        val option = downloadOptionField.get(null)
        val icon = invokeUnwrapped(optionIconMethod, option) as Int
        cachedDownloadIconRes = icon
        return icon
    }

    fun resolveDownloadTarget(rootMedia: Any, carouselIndex: Int, helper: Any): DownloadTarget? {
        val carouselItems = (mediaCarouselMethod.readIgField(rootMedia, "carousel_media") as? List<*>)
            ?.filterNotNull()
        val activeMedia = if (!carouselItems.isNullOrEmpty()) {
            carouselItems[carouselIndex.coerceIn(0, carouselItems.lastIndex)]
        } else {
            rootMedia
        }

        val mediaId = runCatching { invokeUnwrapped(mediaIdMethod, activeMedia) as? String }
            .getOrNull()
            ?.substringBefore('_')
            ?.takeIf { it.isNotBlank() }
            ?: runCatching { mediaCodeMethod.readIgField(activeMedia, "code") as? String }
                .getOrNull()
                ?.takeIf { it.isNotBlank() }

        val mediaType = mediaTypeMethod.readIgField(activeMedia, "media_type") as? Int
        if (mediaType != MEDIA_TYPE_PHOTO) {
            bestVideoUri(activeMedia)?.let { videoUri ->
                return DownloadTarget(videoUri, mediaId, isVideo = true)
            }
        }

        val imageSource = bestImageUri(activeMedia) ?: if (activeMedia !== rootMedia) {
            bestImageUri(rootMedia)
        } else {
            null
        }
        return imageSource?.let { (imageUri, minimumArea) ->
            val (width, height) = originalArea(activeMedia)
            DownloadTarget(imageUri, mediaId, isVideo = false, originalPhoto = mediaId?.let { id ->
                {
                    // Resolve on the shared download worker, never while opening the menu.
                    val sessionField = helper.javaClass.declaredFields.single {
                        it.type.name == "com.instagram.common.session.UserSession"
                    }.apply { isAccessible = true }
                    val session = sessionField.get(helper)
                    val authClass = Class.forName(if (mediaIdMethod.declaringClass.name == MEDIA_459) "X.02wn" else "X.02uq", false, helper.javaClass.classLoader)
                    val factory = authClass.declaredMethods.single {
                        it.name == "A00" && it.parameterCount == 1 && it.returnType == authClass &&
                            it.parameterTypes[0].isInstance(session)
                    }.apply { isAccessible = true }
                    val auth = invokeUnwrapped(factory, null, session)
                    val authorization = invokeUnwrapped(authClass.getDeclaredMethod("A04"), auth) as? String
                    if (authorization.isNullOrBlank()) null
                    else requestOriginalPhoto(id, minimumArea, authorization)?.also { photo ->
                        Logger.printDebug { "Original image model=${width}x$height API=${photo.width}x${photo.height}" }
                    }
                }
            })
        }
    }

    private fun originalArea(media: Any): Pair<Int, Int> {
        val w = (mediaOriginalWidthMethod.readIgField(media, "original_width") as? Int) ?: -1
        val h = (mediaOriginalHeightMethod.readIgField(media, "original_height") as? Int) ?: -1
        return w to h
    }

    private fun bestVideoUri(media: Any): URI? {
        val versions = (mediaVideoVersionsMethod.readIgField(media, "video_versions") as? Iterable<*>)
            ?.filterNotNull()
            ?.filter { videoVersionIntfClass.isInstance(it) }
            ?: return null

        val (origW, origH) = originalArea(media)
        val fallbackArea = if (origW > 0 && origH > 0) {
            origW.toLong() * origH.toLong()
        } else {
            UNSPECIFIED_ORIGINAL_AREA
        }

        var bestUri: URI? = null
        var bestArea = -1L
        for (version in versions) {
            val rawUrl = invokeUnwrapped(videoUrlMethod, version) as? String
            val uri = parseHttpsMediaUri(rawUrl) ?: continue
            val width = invokeUnwrapped(videoWidthMethod, version) as? Int ?: -1
            val height = invokeUnwrapped(videoHeightMethod, version) as? Int ?: -1
            val area = if (width > 0 && height > 0) {
                width.toLong() * height.toLong()
            } else {
                fallbackArea
            }
            if (bestUri == null || area > bestArea) {
                bestUri = uri
                bestArea = area
            }
        }
        return bestUri
    }

    private fun bestImageUri(media: Any): Pair<URI, Long>? {
        val (origW, origH) = originalArea(media)
        val variants = ArrayList<Any>(8)

        val imageInfo = mediaImageInfoMethod.readIgField(media, "image_versions2")
        if (imageInfo != null) {
            val candidates = (invokeUnwrapped(imageCandidatesMethod, imageInfo) as? Iterable<*>)
                ?.filterNotNull()
                ?.filter { extendedImageUrlClass.isInstance(it) }
            if (candidates != null) {
                for (candidate in candidates) {
                    collectExtendedImageVariants(candidate, variants)
                }
            }
        }

        val fallback = mediaFallbackImageField.get(media)
        if (fallback != null && extendedImageUrlClass.isInstance(fallback)) {
            collectExtendedImageVariants(fallback, variants)
        }

        var bestUri: URI? = null
        var bestArea = -1L
        var bestFormatRank = -1
        var bestDesc = "none"

        for (variant in variants) {
            val rawUrl = invokeUnwrapped(imageUrlMethod, variant) as? String
            val uri = parseHttpsMediaUri(rawUrl) ?: continue
            val stp = extractQueryParam(uri.rawQuery, "stp")
            val declaredW = invokeUnwrapped(imageWidthMethod, variant) as? Int ?: -1
            val declaredH = invokeUnwrapped(imageHeightMethod, variant) as? Int ?: -1
            val area = estimateImageArea(declaredW, declaredH, stp, origW, origH)
            val formatRank = scoreImageFormat(stp)
            if (bestUri == null ||
                area > bestArea ||
                (area == bestArea && formatRank > bestFormatRank)
            ) {
                bestUri = uri
                bestArea = area
                bestFormatRank = formatRank
                bestDesc = "${declaredW}x${declaredH}(stp=${stp ?: "raw"},rank=$formatRank)"
            }
        }

        if (bestUri != null) {
            Logger.printDebug { "Image orig=${origW}x${origH} variants=${variants.size} picked=$bestDesc" }
        }
        return bestUri?.let { it to bestArea }
    }

    private fun collectExtendedImageVariants(root: Any, out: MutableList<Any>) {
        var current: Any? = root
        var depth = 0
        while (current != null && extendedImageUrlClass.isInstance(current) && depth < 3) {
            if (out.none { it === current }) {
                out.add(current)
            }
            current = imageFallbackField.get(current)
            depth++
        }
    }

    companion object {
        fun resolve(loader: ClassLoader): SheetAndMediaBindings {
            val modern = loader.isInstagram459
            val mediaClass = Class.forName(if (modern) MEDIA_459 else MEDIA_CLASS, false, loader)
            val sheetBuilderClass = Class.forName(if (modern) "X.0lGo" else SHEET_BUILDER_CLASS, false, loader)
            val overflowHelperClass = Class.forName(if (modern) "X.017d" else OVERFLOW_HELPER_CLASS, false, loader)
            val buttonItemClass = Class.forName(if (modern) "X.0mMU" else BUTTON_ITEM_CLASS, false, loader)
            val mediaOptionEnumClass = Class.forName(MEDIA_OPTION_ENUM_CLASS, false, loader)
            val imageInfoClass = Class.forName(IMAGE_INFO_CLASS, false, loader)
            val extendedImageUrlClass = Class.forName(EXTENDED_IMAGE_URL_CLASS, false, loader)
            val videoVersionIntfClass = Class.forName(VIDEO_VERSION_INTF_CLASS, false, loader)

            val showSheetMethod = overflowHelperClass.declaredMethods.singleOrNull { method ->
                method.name == "A08" &&
                    method.parameterCount == 9 &&
                    method.parameterTypes[0] == mediaClass &&
                    method.parameterTypes[2] == sheetBuilderClass &&
                    method.parameterTypes[4] == overflowHelperClass &&
                    method.parameterTypes[6] == Long::class.javaPrimitiveType
            }?.apply { isAccessible = true }
                ?: throw NoSuchMethodException("$OVERFLOW_HELPER_CLASS.A08")

            val helperFragmentField = overflowHelperClass.getDeclaredField(if (modern) "A05" else "A02").apply {
                isAccessible = true
            }
            val fragmentGetContextMethod = helperFragmentField.type
                .getMethod("getContext").apply { isAccessible = true }

            val addRowMethod = sheetBuilderClass.getDeclaredMethod(
                "A04",
                Context::class.java,
                View.OnClickListener::class.java,
                String::class.java,
                Int::class.javaPrimitiveType,
            ).apply { isAccessible = true }
            val sheetItemsField = sheetBuilderClass.getDeclaredField(if (modern) "A0I" else "A0H").apply {
                isAccessible = true
            }

            val buttonItemIconField = buttonItemClass.getDeclaredField("A01").apply {
                isAccessible = true
            }
            val buttonItemClickField = buttonItemClass.getDeclaredField(if (modern) "A07" else "A08").apply {
                isAccessible = true
            }

            val downloadOptionField = mediaOptionEnumClass.getDeclaredField("DOWNLOAD").apply {
                isAccessible = true
            }
            val optionIconMethod = mediaOptionEnumClass.getDeclaredMethod("getIconDrawable").apply {
                isAccessible = true
            }

            val mediaCarouselMethod = mediaClass.igGetter("A8U").apply {
                isAccessible = true
            }
            val mediaVideoVersionsMethod = mediaClass.igGetter("AAM").apply {
                isAccessible = true
            }
            val mediaImageInfoMethod = mediaClass.igGetter("A3C").apply {
                isAccessible = true
            }
            val mediaTypeMethod = mediaClass.igGetter("A64").apply {
                isAccessible = true
            }
            val mediaOriginalWidthMethod = mediaClass.igGetter("A68").apply {
                isAccessible = true
            }
            val mediaOriginalHeightMethod = mediaClass.igGetter("A66").apply {
                isAccessible = true
            }
            val mediaIdMethod = mediaClass.getDeclaredMethod(if (modern) "CNx" else "A82").apply {
                isAccessible = true
            }
            val mediaCodeMethod = mediaClass.igGetter("A72").apply {
                isAccessible = true
            }
            val mediaFallbackImageField = mediaClass.getDeclaredField("A03").apply {
                isAccessible = true
            }

            val imageCandidatesMethod = imageInfoClass.getDeclaredMethod(if (modern) "BHi" else "BTg").apply {
                isAccessible = true
            }
            val imageUrlMethod = extendedImageUrlClass.getDeclaredMethod("getUrl").apply {
                isAccessible = true
            }
            val imageWidthMethod = extendedImageUrlClass.getDeclaredMethod("getWidth").apply {
                isAccessible = true
            }
            val imageHeightMethod = extendedImageUrlClass.getDeclaredMethod("getHeight").apply {
                isAccessible = true
            }
            val imageFallbackField = extendedImageUrlClass.getDeclaredField("A01").apply {
                isAccessible = true
            }

            val videoUrlMethod = videoVersionIntfClass.getDeclaredMethod("getUrl").apply {
                isAccessible = true
            }
            val videoWidthMethod = videoVersionIntfClass.getDeclaredMethod(if (modern) "Dvd" else "E8l").apply {
                isAccessible = true
            }
            val videoHeightMethod = videoVersionIntfClass.getDeclaredMethod(if (modern) "C5x" else "CHg").apply {
                isAccessible = true
            }

            return SheetAndMediaBindings(
                showSheetMethod = showSheetMethod,
                helperFragmentField = helperFragmentField,
                fragmentGetContextMethod = fragmentGetContextMethod,
                addRowMethod = addRowMethod,
                sheetItemsField = sheetItemsField,
                buttonItemClass = buttonItemClass,
                buttonItemIconField = buttonItemIconField,
                buttonItemClickField = buttonItemClickField,
                downloadOptionField = downloadOptionField,
                optionIconMethod = optionIconMethod,
                mediaCarouselMethod = mediaCarouselMethod,
                mediaVideoVersionsMethod = mediaVideoVersionsMethod,
                mediaImageInfoMethod = mediaImageInfoMethod,
                mediaTypeMethod = mediaTypeMethod,
                mediaOriginalWidthMethod = mediaOriginalWidthMethod,
                mediaOriginalHeightMethod = mediaOriginalHeightMethod,
                mediaIdMethod = mediaIdMethod,
                mediaCodeMethod = mediaCodeMethod,
                mediaFallbackImageField = mediaFallbackImageField,
                imageCandidatesMethod = imageCandidatesMethod,
                extendedImageUrlClass = extendedImageUrlClass,
                imageUrlMethod = imageUrlMethod,
                imageWidthMethod = imageWidthMethod,
                imageHeightMethod = imageHeightMethod,
                imageFallbackField = imageFallbackField,
                videoVersionIntfClass = videoVersionIntfClass,
                videoUrlMethod = videoUrlMethod,
                videoWidthMethod = videoWidthMethod,
                videoHeightMethod = videoHeightMethod,
            )
        }
    }
}

private const val UNSPECIFIED_ORIGINAL_AREA = Long.MAX_VALUE / 2
private val STP_DIMENSIONS_REGEX = Regex("""(\d+)x(\d+)""")

private fun extractQueryParam(rawQuery: String?, key: String): String? {
    if (rawQuery.isNullOrEmpty()) return null
    val prefix = "$key="
    for (part in rawQuery.split('&')) {
        if (part.startsWith(prefix)) {
            return part.substring(prefix.length)
        }
    }
    return null
}

private fun estimateImageArea(
    declaredWidth: Int,
    declaredHeight: Int,
    stp: String?,
    originalWidth: Int,
    originalHeight: Int,
): Long {
    val stpMatch = stp?.let { STP_DIMENSIONS_REGEX.find(it) }
    val stpW = stpMatch?.groupValues?.get(1)?.toIntOrNull() ?: -1
    val stpH = stpMatch?.groupValues?.get(2)?.toIntOrNull() ?: -1

    if (declaredWidth > 0 && declaredHeight > 0) {
        // ExtendedImageUrl.A05() copies parent width/height onto fallback when omitted;
        // guard against a fallback whose stp= explicitly caps to a smaller box.
        if (stpW > 0 && stpH > 0 && maxOf(stpW, stpH) < minOf(declaredWidth, declaredHeight)) {
            return stpW.toLong() * stpH.toLong()
        }
        return declaredWidth.toLong() * declaredHeight.toLong()
    }
    if (stpW > 0 && stpH > 0) {
        return stpW.toLong() * stpH.toLong()
    }
    if (originalWidth > 0 && originalHeight > 0) {
        return originalWidth.toLong() * originalHeight.toLong()
    }
    return UNSPECIFIED_ORIGINAL_AREA
}

/**
 * At equal pixel dimensions, prefer unresized/untranscoded assets or `dst-jpg` (`e35` JPEG
 * fallback) over mobile feed `dst-webp` / `dst-heic` / `dst-avif` transcodes.
 */
private fun scoreImageFormat(stp: String?): Int {
    val lower = stp?.lowercase() ?: return 6
    val unresizedBonus = if (STP_DIMENSIONS_REGEX.containsMatchIn(lower)) 0 else 1
    val codecRank = when {
        !lower.contains("dst-") -> 4
        lower.contains("dst-jpg") || lower.contains("dst-png") -> 2
        else -> 0
    }
    return codecRank + unresizedBonus
}

private fun parseHttpsMediaUri(rawUrl: String?): URI? = runCatching {
    val sanitized = rawUrl?.trim()?.substringBefore('#')?.takeIf { it.isNotEmpty() } ?: return null
    val uri = URI(sanitized)
    uri.takeIf { IgxMediaSaver.isAllowedMediaUri(it) && (it.path?.length ?: 0) > 1 }
}.getOrNull()

private class InstagramMediaDownloads(private val context: Context) {
    fun enqueue(target: DownloadTarget) {
        val kind = if (target.isVideo) MediaKind.VIDEO else MediaKind.IMAGE
        val folderLabel = kind.label
        IgxMediaSaver.enqueue(
            context = context,
            target = MediaSaveRequest(target.uri, kind, target.mediaId.orEmpty()),
            queuedToast = "正在下载，保存到 $folderLabel" to "Downloading to $folderLabel",
            doneToast = "已保存到 $folderLabel" to "Saved to $folderLabel",
            originalPhoto = target.originalPhoto,
        )
    }

    fun toast(chinese: String, english: String) {
        IgxMediaSaver.toast(context, chinese, english)
    }
}

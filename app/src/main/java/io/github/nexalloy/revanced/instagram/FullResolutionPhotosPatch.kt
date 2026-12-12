// Adapted from SysAdminDoc/HushGram (GPL-3.0): patches/src/main/kotlin/app/morphe/patches/instagram/feed/photos/FullResolutionPhotosPatch.kt
// and extensions/instagram/src/main/java/app/hushgram/extension/instagram/feed/FullResolution.java.
//
// HushGram injects a helper right after the feed photo address pick (a register-level injection at
// the MediaExtKt call site). An Xposed hook cannot inject between instructions, so this port hooks
// the two MediaExtKt size pickers that feed photo loading goes through on 457 and replaces their
// result with the largest same-shape candidate the server sent, following FullResolution.pick's
// rules (same class, same shape within 2 percent, no side over MAX_SIDE).
package io.github.nexalloy.revanced.instagram

import app.morphe.extension.shared.Logger
import io.github.nexalloy.patch
import io.github.nexalloy.hookMethod

/**
 * Loads photos in the largest size Instagram sends instead of the one picked for the screen.
 * The larger size is what the server already sent, so only the pixels loaded change, never the
 * view's layout. Fixed default: the largest candidate is capped at [MAX_SIDE] pixels on its
 * longer side (HushGram's fixed value) to bound memory.
 */
val InstagramFullResolutionPhotos = patch(
    name = "Full resolution photos",
    description = "Loads feed photos at the largest size Instagram sends instead of one picked for your screen. Uses more data.",
) {
    val versionName = installedVersionName
    if (versionName != IGX_SUPPORTED_INSTAGRAM_VERSION) {
        Logger.printInfo { "Full resolution photos: unsupported Instagram version $versionName, skipping" }
        return@patch
    }

    val bindings = runCatching { IgxFullResBindings.resolve(classLoader) }.getOrElse {
        Logger.printException(
            { "Full resolution photos: missing hook points on $versionName, installing nothing" },
            it,
        )
        return@patch
    }

    bindings.forContext?.hookMethod {
        after { param ->
            try {
                val media = param.args.getOrNull(1) ?: return@after
                val chosen = param.result ?: return@after
                param.result = igxLargestCandidate(
                    bindings,
                    igxImageCandidatesOfMedia(bindings, media),
                    chosen,
                ) ?: chosen
            } catch (t: Throwable) {
                Logger.printException({ "Full resolution photos: upgrade failed, keeping Instagram's size" }, t)
            }
        }
    }

    bindings.forWidth?.hookMethod {
        after { param ->
            try {
                val imageInfo = param.args.getOrNull(1) ?: return@after
                val chosen = param.args.getOrNull(0) ?: return@after
                val result = param.result ?: return@after
                val upgraded = igxLargestCandidate(
                    bindings,
                    igxImageCandidatesOfInfo(bindings, imageInfo),
                    chosen,
                )
                param.result = upgraded ?: result
            } catch (t: Throwable) {
                Logger.printException({ "Full resolution photos: upgrade failed, keeping Instagram's size" }, t)
            }
        }
    }

    Logger.printInfo { "Full resolution photos installed (Instagram $versionName)" }
}

/** The longer side, in pixels, of the largest size this picks; Instagram's own largest are 1440 wide. */
internal const val IGX_MAX_SIDE = 2048

/** The MediaExtKt size pickers of Instagram 457, resolved fail-closed before anything is hooked. */
internal class IgxFullResBindings(
    val forContext: java.lang.reflect.Method?,
    val forWidth: java.lang.reflect.Method?,
    val extendedImageUrlClass: Class<*>,
    val imageUrlMethod: java.lang.reflect.Method,
    val imageWidthMethod: java.lang.reflect.Method,
    val imageHeightMethod: java.lang.reflect.Method,
    val imageFallbackField: java.lang.reflect.Field?,
    val mediaImageInfoMethod: java.lang.reflect.Method,
    val mediaFallbackImageField: java.lang.reflect.Field?,
    val candidateMethods: List<java.lang.reflect.Method>,
) {
    companion object {
        fun resolve(loader: ClassLoader): IgxFullResBindings {
            val mediaExtKt = IgxReflect.clazz(loader, "com.instagram.feed.media.MediaExtKt")
            val mediaClass = IgxReflect.clazz(loader, "com.instagram.feed.media.Media")
            val imageInfoClass = IgxReflect.clazz(loader, "com.instagram.model.mediasize.ImageInfo")
            val extendedImageUrlClass = IgxReflect.clazz(loader, "com.instagram.model.mediasize.ExtendedImageUrl")
            val contextClass = android.content.Context::class.java
            val intClass = Int::class.javaPrimitiveType

            // com.instagram.feed.media.MediaExtKt.A0Q(Context, Media) -> ExtendedImageUrl
            val forContext = IgxReflect.methodOrNull(mediaExtKt, contextClass, mediaClass)
                ?.takeIf { it.returnType == extendedImageUrlClass }
            // com.instagram.feed.media.MediaExtKt.A0W(ExtendedImageUrl, ImageInfo, Integer, int) -> ExtendedImageUrl
            val forWidth = mediaExtKt.declaredMethods.singleOrNull {
                it.returnType == extendedImageUrlClass &&
                    it.parameterCount == 4 &&
                    it.parameterTypes[0] == extendedImageUrlClass &&
                    it.parameterTypes[1] == imageInfoClass &&
                    it.parameterTypes[2] == java.lang.Integer::class.java &&
                    it.parameterTypes[3] == intClass
            }?.apply { isAccessible = true }
            if (forContext == null && forWidth == null) {
                throw NoSuchMethodException("MediaExtKt size pickers not found")
            }

            val imageUrlMethod = extendedImageUrlClass.getDeclaredMethod("getUrl").apply { isAccessible = true }
            val imageWidthMethod = extendedImageUrlClass.getDeclaredMethod("getWidth").apply { isAccessible = true }
            val imageHeightMethod = extendedImageUrlClass.getDeclaredMethod("getHeight").apply { isAccessible = true }
            val imageFallbackField = runCatching {
                extendedImageUrlClass.getDeclaredField("A01").apply { isAccessible = true }
            }.getOrNull()
            val mediaImageInfoMethod = IgxReflect.method(mediaClass, "A3C")
                .takeIf { it.parameterCount == 0 && it.returnType == imageInfoClass }
                ?: throw NoSuchMethodException("Media.A3C")
            val mediaFallbackImageField = runCatching {
                mediaClass.getDeclaredField("A03").apply { isAccessible = true }
            }.getOrNull()
            val candidateMethods = imageInfoClass.declaredMethods.filter {
                it.parameterCount == 0 && it.returnType == List::class.java
            }.map { it.apply { isAccessible = true } }
            if (candidateMethods.isEmpty()) throw NoSuchMethodException("ImageInfo candidate readers")

            return IgxFullResBindings(
                forContext = forContext,
                forWidth = forWidth,
                extendedImageUrlClass = extendedImageUrlClass,
                imageUrlMethod = imageUrlMethod,
                imageWidthMethod = imageWidthMethod,
                imageHeightMethod = imageHeightMethod,
                imageFallbackField = imageFallbackField,
                mediaImageInfoMethod = mediaImageInfoMethod,
                mediaFallbackImageField = mediaFallbackImageField,
                candidateMethods = candidateMethods,
            )
        }
    }
}

/** Every candidate size [media]'s picture lists, from its image_versions2 and its fallback image. */
internal fun igxImageCandidatesOfMedia(bindings: IgxFullResBindings, media: Any?): List<Any> {
    if (media == null) return emptyList()
    val out = ArrayList<Any>(12)
    val imageInfo = IgxReflect.invokeOrNull(bindings.mediaImageInfoMethod, media)
    igxAddCandidates(out, bindings, imageInfo)
    val fallback = bindings.mediaFallbackImageField?.let { IgxReflect.get(media, it) }
    if (fallback != null && bindings.extendedImageUrlClass.isInstance(fallback)) {
        var current: Any? = fallback
        var depth = 0
        while (current != null && bindings.extendedImageUrlClass.isInstance(current) && depth < 3) {
            out.add(current)
            current = bindings.imageFallbackField?.let { IgxReflect.get(current, it) }
            depth++
        }
    }
    return out
}

/** Every candidate size an [ImageInfo] lists, through each of its candidate readers (BTg and DcR on 457). */
internal fun igxImageCandidatesOfInfo(bindings: IgxFullResBindings, imageInfo: Any?): List<Any> {
    if (imageInfo == null) return emptyList()
    val out = ArrayList<Any>(12)
    igxAddCandidates(out, bindings, imageInfo)
    return out
}

private fun igxAddCandidates(out: MutableList<Any>, bindings: IgxFullResBindings, imageInfo: Any?) {
    if (imageInfo == null) return
    for (reader in bindings.candidateMethods) {
        val candidates = IgxReflect.invokeOrNull(reader, imageInfo) as? Iterable<*> ?: continue
        for (candidate in candidates) {
            if (candidate != null && bindings.extendedImageUrlClass.isInstance(candidate) && out.none { it === candidate }) {
                out.add(candidate)
            }
        }
    }
}

/**
 * The largest candidate of the same picture as [chosen], or null when Instagram's pick should stay:
 * FullResolution.pick's rules — the pick must be listed among the candidates by address, candidates
 * must share the pick's class and shape (within 2 percent), and no side may exceed [IGX_MAX_SIDE].
 */
internal fun igxLargestCandidate(bindings: IgxFullResBindings, candidates: List<Any>, chosen: Any?): Any? {
    if (candidates.isEmpty() || chosen == null) return null
    val chosenUrl = IgxReflect.invokeOrNull(bindings.imageUrlMethod, chosen) as? String ?: return null
    val chosenWidth = IgxReflect.invokeInt(bindings.imageWidthMethod, chosen)
    val chosenHeight = IgxReflect.invokeInt(bindings.imageHeightMethod, chosen)
    if (chosenUrl.isBlank() || chosenWidth <= 0 || chosenHeight <= 0) return null

    var best: Any? = null
    var bestPixels = chosenWidth.toLong() * chosenHeight
    var listed = false
    for (candidate in candidates) {
        if (candidate == null || candidate.javaClass != chosen.javaClass) continue
        val url = IgxReflect.invokeOrNull(bindings.imageUrlMethod, candidate) as? String ?: continue
        if (url.isBlank()) continue
        if (url == chosenUrl) listed = true
        val width = IgxReflect.invokeInt(bindings.imageWidthMethod, candidate)
        val height = IgxReflect.invokeInt(bindings.imageHeightMethod, candidate)
        if (width <= 0 || height <= 0) continue
        if (maxOf(width, height) > IGX_MAX_SIDE) continue
        if (!igxSameShape(width, height, chosenWidth, chosenHeight)) continue
        val pixels = width.toLong() * height
        if (pixels > bestPixels) {
            best = candidate
            bestPixels = pixels
        }
    }
    // Only swap in a candidate of the same picture: the pick must be listed among these candidates,
    // or these are another record's sizes (a carousel page's, say) and Instagram's pick stays.
    if (best == null || !listed) return null
    val bestUrl = IgxReflect.invokeOrNull(bindings.imageUrlMethod, best) as? String
    return if (bestUrl == chosenUrl) null else best
}

/** Whether a [width]x[height] size has the shape of [otherWidth]x[otherHeight], within 2 percent. */
internal fun igxSameShape(width: Int, height: Int, otherWidth: Int, otherHeight: Int): Boolean {
    val one = width.toLong() * otherHeight
    val other = otherWidth.toLong() * height
    return kotlin.math.abs(one - other) * 50 <= maxOf(one, other)
}

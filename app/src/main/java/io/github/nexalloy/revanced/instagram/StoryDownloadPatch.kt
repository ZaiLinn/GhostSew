// Adapted from SysAdminDoc/HushGram (GPL-3.0): patches/src/main/kotlin/app/morphe/patches/instagram/download/story/DownloadStoryPatch.kt
// and extensions/instagram/src/main/java/app/hushgram/extension/instagram/download/StoryDownload.java.
//
// HushGram rewrites the story menu builders' label arrays and handlers register-by-register. An
// Xposed hook can't edit instructions, so this port hooks the same surface the HushGram patch
// identifies statically: the story menu helper class (X.0NnR, __redex_internal_original_name
// "ReelOptionsOverflowHelper" on 457) with its label builders and label handlers. The builders'
// return value is appended a "Download" row and the handlers get first say on the tapped label,
// saving the story's Media and skipping Instagram's own handling. Only the Download row ships;
// HushGram's extra rows (Loop this story, Playback speed, Copy text, ...) belong to patches outside
// this port's scope, and the "Download as photo"/"Download as video" pair for music-photo stories is
// simplified to the single Download row, which saves the media the story actually carries.
package io.github.nexalloy.revanced.instagram

import io.github.nexalloy.revanced.meta.download.IgxMediaSaver
import io.github.nexalloy.revanced.meta.download.MediaKind
import io.github.nexalloy.revanced.meta.download.MediaSaveRequest

import android.content.Context
import android.content.DialogInterface
import app.morphe.extension.shared.Logger
import io.github.nexalloy.hookMethod
import io.github.nexalloy.patch
import java.lang.reflect.Method
import java.lang.reflect.Modifier

/**
 * Download in the menu of anyone's story. Videos save at the highest resolution the story's Media
 * lists and photos at their largest listed size, into the same folders Instagram's own saves use
 * (Movies/Instagram and Pictures/Instagram). Fixed default: the row label is the English
 * "Download", matching the feed post Download row of NexAlloy's Download media patch.
 */
val InstagramDownloadStory = patch(
    name = "Download any story",
    description = "Adds a Download row to the menu of anyone's story, saving the story's video at " +
        "its best quality or its photo at the largest size Instagram sent.",
    supportedVersions = instagramVersions,
) {
    val versionName = installedVersionName
    val bindings = runCatching { IgxStoryBindings.resolve(classLoader) }.getOrElse { t ->
        Logger.printException({ "Download any story: missing hook points on $versionName, installing nothing" }, t)
        return@patch
    }

    bindings.builders.forEach { builder ->
        builder.hookMethod {
            after { param ->
                try {
                    @Suppress("UNCHECKED_CAST")
                    val labels = param.result as? Array<CharSequence> ?: return@after
                    param.result = igxAppendDownloadRow(labels)
                } catch (t: Throwable) {
                    Logger.printException({ "Download any story: could not append the Download row" }, t)
                }
            }
        }
    }

    bindings.listBuilders.forEach { builder ->
        builder.hookMethod {
            after { param ->
                try {
                    @Suppress("UNCHECKED_CAST")
                    val labels = (param.result ?: return@after) as? MutableList<Any?> ?: return@after
                    if (labels.none { IgxStoryBindings.DOWNLOAD_LABEL.contentEquals(it as? CharSequence) }) {
                        labels.add(IgxStoryBindings.DOWNLOAD_LABEL)
                    }
                } catch (t: Throwable) {
                    Logger.printException({ "Download any story: could not append the Download row" }, t)
                }
            }
        }
    }

    bindings.handlers.forEach { handler ->
        handler.hookMethod {
            before { param ->
                try {
                    val label = param.args.lastOrNull() as? CharSequence ?: return@before
                    if (!IgxStoryBindings.DOWNLOAD_LABEL.contentEquals(label)) return@before
                    val helper = param.args.firstOrNull { it != null && bindings.helperClass.isInstance(it) }
                        ?: return@before
                    if (!igxSaveStory(bindings, helper, appContext)) {
                        IgxMediaSaver.toast(appContext, "未找到可下载的媒体资源", "No downloadable media found")
                    }
                    // The sheet doesn't run the dismiss listener after a row tap, so run it here
                    // like HushGram does: the story plays again once the menu closes.
                    (param.args.firstOrNull { it is DialogInterface.OnDismissListener }
                        as? DialogInterface.OnDismissListener)?.let { listener ->
                        runCatching { listener.onDismiss(null) }
                    }
                    param.result = null
                } catch (t: Throwable) {
                    Logger.printException({ "Download any story: save failed, passing the tap on" }, t)
                }
            }
        }
    }

    Logger.printInfo {
        "Download any story installed (Instagram $versionName): " +
            "${bindings.builders.size}+${bindings.listBuilders.size} builders, ${bindings.handlers.size} handlers"
    }
}

/** The story menu surface of Instagram 457, resolved fail-closed before anything is hooked. */
internal class IgxStoryBindings(
    val helperClass: Class<*>,
    val reelItemField: java.lang.reflect.Field,
    val reelItemMediaField: java.lang.reflect.Field,
    val mediaTypeMethod: Method,
    val mediaIdMethod: Method?,
    val mediaCodeMethod: Method?,
    val videoVersionsMethod: Method,
    val videoVersionClass: Class<*>,
    val videoUrlMethod: Method,
    val videoWidthMethod: Method,
    val videoHeightMethod: Method,
    val imageBindings: IgxFullResBindings,
    val builders: List<Method>,
    val listBuilders: List<Method>,
    val handlers: List<Method>,
) {
    companion object {
        const val DOWNLOAD_LABEL = "Download"

        /** Instagram's media_type for a photo, which a story keeps as the type it was posted as. */
        const val MEDIA_TYPE_PHOTO = 1

        fun resolve(loader: ClassLoader): IgxStoryBindings {
            val modern = loader.isInstagram459
            val helperClass = IgxReflect.clazz(loader, if (modern) "X.0naz" else "X.0NnR")
            // Fail-closed: this class is bound by obfuscated name, so verify its original name too.
            val originalName = runCatching {
                helperClass.getDeclaredField("__redex_internal_original_name")
                    .apply { isAccessible = true }.get(null) as? String
            }.getOrNull()
            require(originalName == "ReelOptionsOverflowHelper") {
                "Unexpected story helper identity $originalName"
            }

            val reelItemClass = IgxReflect.clazz(loader, "com.instagram.model.reels.ReelItem")
            val mediaClass = IgxReflect.clazz(loader, if (modern) MEDIA_459 else "com.instagram.feed.media.Media")
            val reelItemField = IgxReflect.fieldOfType(helperClass, reelItemClass)
                ?: throw NoSuchFieldException("story menu helper's ReelItem field")
            // The menu handlers read the current story from A1B. ReelItem also has
            // a second field of the same type, so lookup by type alone is ambiguous.
            val reelItemMediaField = IgxReflect.field(reelItemClass, "A1B")
            check(reelItemMediaField.type == mediaClass) { "ReelItem.A1B is not Media" }

            // Media's getters are bound by the obfuscated names verified on 457.0.0.55.73; the whole
            // resolve runs inside runCatching, so a renamed getter skips this patch cleanly.
            val mediaTypeMethod = mediaClass.igGetter("A64")
            val mediaIdMethod = runCatching { IgxReflect.method(mediaClass, if (modern) "CNx" else "A82") }.getOrNull()
            val mediaCodeMethod = runCatching { mediaClass.igGetter("A72") }.getOrNull()
            val videoVersionsMethod = mediaClass.igGetter("AAM")
            val videoVersionClass = IgxReflect.clazz(loader, "com.instagram.api.schemas.VideoVersionIntf")
            val videoUrlMethod = videoVersionClass.getDeclaredMethod("getUrl").apply { isAccessible = true }
            val videoWidthMethod = videoVersionClass.getDeclaredMethod(if (modern) "Dvd" else "E8l").apply { isAccessible = true }
            val videoHeightMethod = videoVersionClass.getDeclaredMethod(if (modern) "C5x" else "CHg").apply { isAccessible = true }

            fun statics(): List<Method> = helperClass.declaredMethods.filter {
                Modifier.isStatic(it.modifiers)
            }.map { it.apply { isAccessible = true } }
            val builders = statics().filter {
                it.returnType == Array<CharSequence>::class.java && it.parameterTypes.contains(helperClass)
            }
            val listBuilders = statics().filter {
                it.returnType == java.util.ArrayList::class.java && it.parameterTypes.contains(helperClass)
            }
            val handlers = statics().filter {
                it.returnType == Void.TYPE && it.parameterTypes.isNotEmpty() &&
                    it.parameterTypes.last() == CharSequence::class.java &&
                    it.parameterTypes.dropLast(1).contains(helperClass)
            }
            if (builders.isEmpty() && listBuilders.isEmpty()) {
                throw NoSuchMethodException("story menu helper builds no menu from its labels")
            }
            if (handlers.isEmpty()) throw NoSuchMethodException("story menu helper handles no tapped label")

            return IgxStoryBindings(
                helperClass = helperClass,
                reelItemField = reelItemField,
                reelItemMediaField = reelItemMediaField,
                mediaTypeMethod = mediaTypeMethod,
                mediaIdMethod = mediaIdMethod,
                mediaCodeMethod = mediaCodeMethod,
                videoVersionsMethod = videoVersionsMethod,
                videoVersionClass = videoVersionClass,
                videoUrlMethod = videoUrlMethod,
                videoWidthMethod = videoWidthMethod,
                videoHeightMethod = videoHeightMethod,
                imageBindings = IgxFullResBindings.resolve(loader),
                builders = builders,
                listBuilders = listBuilders,
                handlers = handlers,
            )
        }
    }
}

/** [labels] with a Download row at the end, or [labels] itself when it has one already. */
internal fun igxAppendDownloadRow(labels: Array<CharSequence>): Array<CharSequence> {
    if (labels.any { IgxStoryBindings.DOWNLOAD_LABEL.contentEquals(it) }) return labels
    return labels + IgxStoryBindings.DOWNLOAD_LABEL
}

/**
 * Saves the story [helper]'s menu is open on, from the addresses its Media already holds: its video
 * at the largest listed resolution, else its picture at the largest listed size. Answers whether a
 * download started, so the caller can say so when it didn't.
 */
internal fun igxSaveStory(bindings: IgxStoryBindings, helper: Any, context: Context): Boolean {
    val reelItem = IgxReflect.get(helper, bindings.reelItemField) ?: return false
    val media = IgxReflect.get(reelItem, bindings.reelItemMediaField) ?: return false
    val baseName = igxStoryBaseName(bindings, media)
    val type = bindings.mediaTypeMethod.readIgField(media, "media_type") as? Int
    if (type == null || type != IgxStoryBindings.MEDIA_TYPE_PHOTO) {
        igxBestVideoUrl(bindings, media)?.let { url ->
            IgxMediaSaver.enqueue(
                context,
                MediaSaveRequest(url, MediaKind.VIDEO, baseName),
                queuedToast = "正在下载，保存到 Movies/Instagram" to "Downloading to Movies/Instagram",
                doneToast = "已保存到 Movies/Instagram" to "Saved to Movies/Instagram",
            )
            return true
        }
    }
    val imageInfo = bindings.imageBindings.mediaImageInfoMethod.readIgField(media, "image_versions2")
    val candidates = igxImageCandidatesOfInfo(bindings.imageBindings, imageInfo)
    val best = igxBestImage(bindings.imageBindings, candidates)
    if (best != null) {
        IgxMediaSaver.enqueue(
            context,
            MediaSaveRequest(best.first, MediaKind.IMAGE, baseName),
            queuedToast = "正在下载，保存到 Pictures/Instagram" to "Downloading to Pictures/Instagram",
            doneToast = "已保存到 Pictures/Instagram" to "Saved to Pictures/Instagram",
        )
        return true
    }
    return false
}

/** The story's media id (before its owner part) or its shortcode, for the saved file's name. */
private fun igxStoryBaseName(bindings: IgxStoryBindings, media: Any): String {
    val id = bindings.mediaIdMethod?.let { IgxReflect.invokeOrNull(it, media) as? String }
    if (!id.isNullOrBlank()) return id.substringBefore('_')
    val code = bindings.mediaCodeMethod?.readIgField(media, "code") as? String
    if (!code.isNullOrBlank()) return code
    return "story"
}

/** The story's video at the largest listed resolution, on Meta's media servers only. */
private fun igxBestVideoUrl(bindings: IgxStoryBindings, media: Any): java.net.URI? {
    val versions = bindings.videoVersionsMethod.readIgField(media, "video_versions") as? Iterable<*> ?: return null
    var best: java.net.URI? = null
    var bestArea = -1L
    for (version in versions) {
        if (version == null || !bindings.videoVersionClass.isInstance(version)) continue
        val url = IgxReflect.invokeOrNull(bindings.videoUrlMethod, version) as? String ?: continue
        if (!IgxMediaSaver.isAllowedMediaUrl(url)) continue
        val uri = runCatching { java.net.URI(url.trim()) }.getOrNull() ?: continue
        val width = IgxReflect.invokeInt(bindings.videoWidthMethod, version)
        val height = IgxReflect.invokeInt(bindings.videoHeightMethod, version)
        val area = if (width > 0 && height > 0) width.toLong() * height else Long.MAX_VALUE / 2
        if (best == null || area > bestArea) {
            best = uri
            bestArea = area
        }
    }
    return best
}

/** The largest listed picture size, on Meta's media servers only. */
private fun igxBestImage(bindings: IgxFullResBindings, candidates: List<Any>): Pair<java.net.URI, Long>? {
    var best: java.net.URI? = null
    var bestArea = -1L
    for (candidate in candidates) {
        if (!bindings.extendedImageUrlClass.isInstance(candidate)) continue
        val url = IgxReflect.invokeOrNull(bindings.imageUrlMethod, candidate) as? String ?: continue
        if (!IgxMediaSaver.isAllowedMediaUrl(url)) continue
        val uri = runCatching { java.net.URI(url.trim()) }.getOrNull() ?: continue
        val width = IgxReflect.invokeInt(bindings.imageWidthMethod, candidate)
        val height = IgxReflect.invokeInt(bindings.imageHeightMethod, candidate)
        val area = if (width > 0 && height > 0) width.toLong() * height else Long.MAX_VALUE / 2
        if (best == null || area > bestArea) {
            best = uri
            bestArea = area
        }
    }
    return best?.let { it to bestArea }
}

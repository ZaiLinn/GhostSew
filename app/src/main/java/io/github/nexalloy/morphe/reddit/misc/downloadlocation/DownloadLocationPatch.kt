package io.github.nexalloy.morphe.reddit.misc.downloadlocation

import android.app.DownloadManager
import android.content.ContentResolver
import android.content.ContentValues
import android.net.Uri
import app.morphe.extension.reddit.patches.DownloadLocationPatch
import app.morphe.extension.reddit.patches.DownloadLocationPatch.ImageDownloadParams
import app.morphe.extension.reddit.settings.Settings
import io.github.nexalloy.hookMethod
import io.github.nexalloy.morphe.setExtensionIsPatchIncluded
import io.github.nexalloy.patch
import io.github.nexalloy.scopedHook
import java.lang.reflect.Method
import java.util.concurrent.ConcurrentHashMap

val RedditDownloadLocation = patch(
    name = "Download location",
    description = "Customizes where Reddit saves media and how the files are named.",
) {
    val linkConstructor = DownloadLinkConstructorFingerprint.constructor
    val downloadImage = DownloadImageFingerprint.method
    val downloadVideo = DownloadVideoFingerprint.method
    val saveImage = SaveImageFingerprint.method
    val saveSharedImage = SaveToGalleryFingerprint.method
    val paramsField = ::imageDownloadParamsField.field.apply { isAccessible = true }
    val urlField = ::imageDownloadUrlField.field.apply { isAccessible = true }
    val modelField = ::imageDownloadModelField.field.apply { isAccessible = true }
    val subredditField = ::downloadModelSubreddit.field.apply { isAccessible = true }
    val authorField = ::downloadModelAuthor.field.apply { isAccessible = true }

    val linkClass = linkConstructor.declaringClass
    val getId = linkClass.getMethod("getId")
    val getUrl = linkClass.getMethod("getUrl")
    val getPreview = linkClass.getMethod("getPreview")
    val getPreviewImages = runCatching { getPreview.returnType.getMethod("getImages") }.getOrNull()
    val getGallery = runCatching { linkClass.getMethod("getGallery") }.getOrNull()
    val getGalleryItems = getGallery?.returnType?.let { runCatching { it.getMethod("getItems") }.getOrNull() }
    val getMedia = linkClass.getMethod("getMedia")
    val getSubreddit = linkClass.getMethod("getSubreddit")
    val getAuthor = linkClass.getMethod("getAuthor")
    val getVideo = getMedia.returnType.getMethod("getRedditVideo")
    val getDownloadUrl = getVideo.returnType.getMethod("getDownloadUrl")
    val isGif = getVideo.returnType.getMethod("isGif")

    val requestType = DownloadManager.Request::class.java
    val createRequest = requestType.getConstructor(Uri::class.java)
    val setDestination = requestType.getMethod(
        "setDestinationInExternalPublicDir", String::class.java, String::class.java,
    )
    val enqueue = DownloadManager::class.java.getMethod("enqueue", requestType)
    val insert = ContentResolver::class.java.getMethod(
        "insert", Uri::class.java, ContentValues::class.java,
    )

    linkConstructor.hookMethod {
        after {
            if (it.hasThrowable() || !hasDownloadOptions()) return@after
            val link = it.thisObject ?: return@after
            val postId = getId.invoke(link) as? String
            if (!postId.isNullOrEmpty()) {
                DownloadLocationPatch.recordImage(getUrl.invoke(link) as? String, postId, 0)
                val preview = getPreview.invoke(link)
                val images = if (preview != null && getPreviewImages != null) {
                    getPreviewImages.invoke(preview) as? List<*>
                } else {
                    null
                }
                if (images != null) {
                    for (image in images) {
                        val source = image?.let { img ->
                            val method = img.javaClass.cachedMethod(getSourceMethods, "getSource") ?: return@let null
                            runCatching { method.invoke(img) }.getOrNull()
                        }
                        val sourceUrl = source?.let { res ->
                            val method = res.javaClass.cachedMethod(getUrlMethods, "getUrl") ?: return@let null
                            runCatching { method.invoke(res) as? String }.getOrNull()
                        }
                        if (sourceUrl != null) {
                            DownloadLocationPatch.recordImage(sourceUrl, postId, 0)
                        }
                    }
                }
                val gallery = getGallery?.invoke(link)
                val items = if (gallery != null && getGalleryItems != null) {
                    getGalleryItems.invoke(gallery) as? List<*>
                } else {
                    null
                }
                if (items != null) {
                    val galleryUrls = ArrayList<String>(items.size)
                    for (item in items) {
                        val itemUrl = item?.let { entry ->
                            val method = entry.javaClass.cachedMethod(getUrlMethods, "getUrl") ?: return@let null
                            runCatching { method.invoke(entry) as? String }.getOrNull()
                        }?.trim()
                        if (!itemUrl.isNullOrEmpty()) {
                            galleryUrls.add(itemUrl)
                        }
                    }
                    val galleryCount = galleryUrls.size
                    for (i in 0 until galleryCount) {
                        DownloadLocationPatch.recordImage(
                            galleryUrls[i],
                            postId,
                            if (galleryCount > 1) i + 1 else 0,
                        )
                    }
                }
            }
            val media = getMedia.invoke(link)
            val video = media?.let { value -> getVideo.invoke(value) }
            DownloadLocationPatch.recordVideoPost(
                postId,
                video?.let { value -> getDownloadUrl.invoke(value) as? String },
                getSubreddit.invoke(link) as? String,
                getAuthor.invoke(link) as? String,
                video != null && isGif.invoke(video) == true,
            )
        }
    }

    downloadImage.hookMethod {
        before {
            if (!hasDownloadOptions()) return@before
            val receiver = it.thisObject ?: return@before
            val params = paramsField.get(receiver) ?: return@before
            val url = urlField.get(params) as? String ?: return@before
            DownloadLocationPatch.onImageSave(object : ImageDownloadParams {
                override fun patch_getUrl() = url
                override fun patch_getSubreddit() = modelField.get(params)?.let(subredditField::get) as? String
                override fun patch_getAuthor() = modelField.get(params)?.let(authorField::get) as? String
            })
        }
        after { DownloadLocationPatch.clearDownloadContext() }
    }

    downloadVideo.hookMethod(scopedHook(
        createRequest to {
            before {
                if (innerDepth == 0) DownloadLocationPatch.onVideoDownload(it.args.getOrNull(0) as? Uri)
            }
        },
        setDestination to {
            before {
                if (innerDepth != 0 || !hasDownloadOptions()) return@before
                val request = it.thisObject as? DownloadManager.Request ?: return@before
                val dirType = it.args.getOrNull(0) as? String ?: return@before
                val subPath = it.args.getOrNull(1) as? String ?: return@before
                it.result = DownloadLocationPatch.setDestinationInExternalPublicDir(
                    request,
                    dirType,
                    subPath,
                )
            }
        },
        enqueue to {
            before {
                if (innerDepth != 0 || !hasDownloadOptions()) return@before
                val manager = it.thisObject as? DownloadManager ?: return@before
                val request = it.args.getOrNull(0) as? DownloadManager.Request ?: return@before
                it.result = DownloadLocationPatch.enqueue(manager, request)
            }
        },
    ))

    saveImage.hookMethod(scopedHook(insert) {
        before {
            if (innerDepth != 0 || !hasDownloadOptions()) return@before
            val resolver = it.thisObject as? ContentResolver ?: return@before
            val uri = it.args.getOrNull(0) as? Uri ?: return@before
            val values = it.args.getOrNull(1) as? ContentValues ?: return@before
            it.result = DownloadLocationPatch.insertImage(resolver, uri, values)
        }
    })
    saveSharedImage.hookMethod(scopedHook(insert) {
        before {
            if (innerDepth != 0 || !hasDownloadOptions()) return@before
            val resolver = it.thisObject as? ContentResolver ?: return@before
            val uri = it.args.getOrNull(0) as? Uri ?: return@before
            val values = it.args.getOrNull(1) as? ContentValues ?: return@before
            it.result = DownloadLocationPatch.insertSharedImage(resolver, uri, values)
        }
    })
    setExtensionIsPatchIncluded(DownloadLocationPatch::class.java)
}

private class CachedMethod(val method: Method?)

private val getSourceMethods = ConcurrentHashMap<Class<*>, CachedMethod>()
private val getUrlMethods = ConcurrentHashMap<Class<*>, CachedMethod>()

private fun Class<*>.cachedMethod(cache: ConcurrentHashMap<Class<*>, CachedMethod>, name: String): Method? =
    cache.getOrPut(this) {
        CachedMethod(runCatching { getMethod(name) }.getOrNull())
    }.method

private fun hasDownloadOptions() = Settings.DOWNLOAD_FOLDER.get().isNotEmpty() ||
    Settings.DOWNLOAD_PATH_PATTERN.get().isNotEmpty() || Settings.DOWNLOAD_ACCOUNTS.get().isNotEmpty()

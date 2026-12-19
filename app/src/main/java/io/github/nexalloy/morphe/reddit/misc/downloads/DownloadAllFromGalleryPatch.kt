/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5193
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package io.github.nexalloy.morphe.reddit.misc.downloads

import android.app.Activity
import app.morphe.extension.reddit.patches.DownloadAllFromGalleryPatch
import app.morphe.extension.reddit.utils.PostMedia
import io.github.nexalloy.morphe.reddit.misc.downloadlocation.RedditDownloadLocation
import io.github.nexalloy.morphe.reddit.misc.settings.SettingsHook
import io.github.nexalloy.morphe.setExtensionIsPatchIncluded
import io.github.nexalloy.patch
import io.github.nexalloy.scopedHook

/**
 * Port of Morphe's `Download all from gallery` hooks from `DownloadsPatch` (#5193 / #6098).
 *
 * Kept alongside [RedditDownloadLocation] and [RedditAllowVideoDownloads] so existing user
 * SharedPreferences toggle keys are preserved without breaking existing settings.
 */
val RedditDownloadAllFromGallery = patch(
    name = "Download all from gallery",
    description = "Shows a chooser dialog when downloading a gallery post from the share sheet to save either the current item or all items in the gallery.",
) {
    dependsOn(SettingsHook, RedditDownloadLocation)

    val linkGetPromoted = ::shareSheetLinkGetPromotedMethod.method
    val linkClass = linkGetPromoted.declaringClass
    val getId = linkClass.getMethod("getId")
    val getSubreddit = linkClass.getMethod("getSubreddit")
    val getAuthor = linkClass.getMethod("getAuthor")
    val getCrossPostParentList = runCatching { linkClass.getMethod("getCrossPostParentList") }.getOrNull()
    val getGallery = runCatching { linkClass.getMethod("getGallery") }.getOrNull()
    val getGalleryItems = getGallery?.returnType?.let { runCatching { it.getMethod("getItems") }.getOrNull() }

    fun extractGalleryUrls(post: Any): List<String> {
        val gallery = getGallery?.invoke(post) ?: return emptyList()
        val items = getGalleryItems?.invoke(gallery) as? List<*> ?: return emptyList()
        val urls = ArrayList<String>(items.size)
        for (item in items) {
            val rawUrl = item?.let { entry ->
                runCatching { entry.javaClass.getMethod("getUrl").invoke(entry) as? String }.getOrNull()
            }?.trim()
            if (!rawUrl.isNullOrEmpty()) {
                urls.add(PostMedia.toDownloadUrl(rawUrl))
            }
        }
        return urls
    }

    ShareSheetLoadLinkFingerprint.hookMethod(
        scopedHook(linkGetPromoted) {
            before {
                if (innerDepth != 0) return@before
                val link = it.thisObject ?: return@before
                val sharePostId = getId.invoke(link) as? String
                val crossPosts = getCrossPostParentList?.invoke(link) as? List<*>
                val contentPost = crossPosts?.firstOrNull() ?: link
                val contentPostId = getId.invoke(contentPost) as? String
                val subreddit = getSubreddit.invoke(contentPost) as? String
                val author = getAuthor.invoke(contentPost) as? String
                val galleryUrls = extractGalleryUrls(contentPost)
                DownloadAllFromGalleryPatch.setShareSheetPost(
                    sharePostId,
                    contentPostId,
                    subreddit,
                    author,
                    galleryUrls,
                )
            }
        },
    )

    FbpActivityOnCreateFingerprint.hookMethod {
        before {
            val activity = it.thisObject as? Activity ?: return@before
            DownloadAllFromGalleryPatch.setMediaViewerActivity(activity)
        }
    }

    val launchMethod = ::shareActionLaunchCoroutineMethod.method.apply { isAccessible = true }
    val downloadMediaLambdaClass = DownloadMediaLambdaConstructorFingerprint.declaredClass
    val lambdaThis0Field = ::downloadMediaLambdaThis0Field.field.apply { isAccessible = true }
    val handlerArgsField = ::shareActionHandlerArgsField.field.apply { isAccessible = true }
    val argsShareableDataField = ::actionSheetArgsShareableDataField.field.apply { isAccessible = true }
    val postDataIdField = ::shareablePostDataIdField.field.apply { isAccessible = true }
    val shareablePostDataClass = postDataIdField.declaringClass

    ShareActionDownloadMediaFingerprint.hookMethod(
        scopedHook(launchMethod) {
            before {
                if (innerDepth != 0) return@before
                val block = it.args.getOrNull(3) ?: return@before
                if (!downloadMediaLambdaClass.isInstance(block)) return@before

                val handler = lambdaThis0Field.get(block) ?: return@before
                val args = handlerArgsField.get(handler) ?: return@before
                val shareableData = argsShareableDataField.get(args) ?: return@before
                if (!shareablePostDataClass.isInstance(shareableData)) return@before
                val postId = postDataIdField.get(shareableData) as? String

                val capturedArgs = it.args.copyOf()
                val handled = DownloadAllFromGalleryPatch.launchDownload(postId) {
                    launchMethod.invoke(null, *capturedArgs)
                }
                if (handled) {
                    it.result = null
                }
            }
        },
    )

    setExtensionIsPatchIncluded(DownloadAllFromGalleryPatch::class.java)
}

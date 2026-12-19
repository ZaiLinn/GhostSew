package io.github.nexalloy.revanced.facebook.download

import android.view.Menu
import android.view.View
import app.morphe.extension.shared.Utils
import io.github.nexalloy.hookMethod
import java.lang.reflect.Method
import java.net.URI

private const val POST_PHOTO_MENU_ID = 0x4e410501
private const val MAX_ATTACHMENT_DEPTH = 4

internal fun hookFacebookPostPhotoMenu(
    loader: ClassLoader,
    bindings: FacebookMenuBindings,
    downloadIcon: Int,
    builders: List<Method>,
    story: Class<*>,
    getStoryFlag: Method,
    models: FacebookPhotoModels,
    downloads: FacebookPhotoDownloads,
) {
    val props = builders.first().parameterTypes[2]
    val post = props.getField("A01")
    val sheetMenu = loader.loadClass(bindings.sheetMenu)
    val attachment = loader.loadClass("com.facebook.graphql.model.GraphQLStoryAttachment")
    val photos = FacebookPostPhotos(story, attachment, getStoryFlag, models)

    for (builder in builders) {
        builder.hookMethod {
            after { param ->
                if (param.hasThrowable()) return@after
                val menu = param.args[0] as? Menu ?: return@after
                if (!sheetMenu.isInstance(menu)) return@after
                val anchor = param.args[1] as? View ?: return@after
                val menuProps = param.args[2] ?: return@after
                runCatching {
                    if (menu.findItem(POST_PHOTO_MENU_ID) != null) return@runCatching
                    val sources = photos.sources(post.get(menuProps))
                    if (sources.isEmpty()) return@runCatching
                    val context = anchor.context
                    val title = when (sources.size) {
                        1 -> context.facebookPhotoText("下载图片", "Download photo")
                        MAX_FACEBOOK_PHOTOS -> context.facebookPhotoText(
                            "下载 ${sources.size} 张图片", "Download ${sources.size} photos",
                        )
                        else -> context.facebookPhotoText("下载全部图片", "Download all photos")
                    }
                    menu.add(Menu.NONE, POST_PHOTO_MENU_ID, Menu.NONE, title)
                        .setOnMenuItemClickListener {
                            if (!downloads.enqueue(sources)) {
                                Utils.showToastShort(
                                    context.facebookPhotoText("无法开始下载", "Couldn't start download"),
                                )
                            }
                            true
                        }
                        .setIcon(downloadIcon)
                }
            }
        }
    }
}

private class FacebookPostPhotos(
    private val story: Class<*>,
    private val attachment: Class<*>,
    private val getStoryFlag: Method,
    private val models: FacebookPhotoModels,
) {
    private val sharedStory = story.getMethod("A03")
    private val attachments = story.getMethod("A0n")
    private val media = attachment.getMethod("A01")
    private val subattachments = attachment.getMethod("A09")

    fun sources(post: Any?): List<URI> {
        val sources = LinkedHashSet<URI>()
        if (attachment.isInstance(post)) {
            collect(post, sources, 0)
        } else if (story.isInstance(post)) {
            var current = requireNotNull(post)
            for (depth in 0..MAX_ATTACHMENT_DEPTH) {
                if (!models.isTree(current) || getStoryFlag.invoke(current, STORY_DISALLOWS_SAVING) == true) {
                    return emptyList()
                }
                val shared = if (depth < MAX_ATTACHMENT_DEPTH) sharedStory.invoke(current) else null
                if (shared == null) {
                    for (entry in list(attachments, current)) {
                        collect(entry, sources, 0)
                        if (sources.size == MAX_FACEBOOK_PHOTOS) break
                    }
                    break
                }
                current = shared
            }
        }
        return sources.toList()
    }

    private fun collect(entry: Any?, sources: MutableSet<URI>, depth: Int) {
        if (!attachment.isInstance(entry) || !models.isTree(entry)) return
        val current = requireNotNull(entry)
        val children = list(subattachments, current)
        if (children.isNotEmpty() && depth < MAX_ATTACHMENT_DEPTH) {
            for (child in children) {
                collect(child, sources, depth + 1)
                if (sources.size == MAX_FACEBOOK_PHOTOS) break
            }
        } else {
            val model = media.invoke(current) ?: return
            models.postPhoto(model)?.let(sources::add)
        }
    }

    private fun list(getter: Method, receiver: Any): List<*> =
        getter.invoke(receiver) as? List<*> ?: emptyList<Any>()
}

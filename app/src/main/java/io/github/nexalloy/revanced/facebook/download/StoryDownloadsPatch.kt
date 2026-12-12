package io.github.nexalloy.revanced.facebook.download

import android.os.Build
import app.morphe.extension.shared.Logger
import app.morphe.extension.shared.Utils
import io.github.nexalloy.hookMethod
import io.github.nexalloy.patch
import java.lang.reflect.Field
import java.lang.reflect.Modifier

private const val SUPPORTED_VERSION = "588.0.0.42.55"
private const val TREE = "com.facebook.graphservice.tree.TreeJNI"
private const val STORY_CARD = "com.facebook.stories.model.StoryCard"
private const val STORY_ROW_ID = "nexalloy_download_story"

internal val FacebookDownloadStories = patch(
    name = "Download stories",
    description = "Add a Download row to the More menu of video and photo stories ($SUPPORTED_VERSION).",
    prewarmDexKit = false,
) {
    val version = installedVersionName
    if (version != SUPPORTED_VERSION || Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return@patch

    val models = FacebookMediaModels(classLoader.loadClass(TREE))
    val downloads = FacebookMediaDownloads(appContext)
    val photos = FacebookPhotoDownloads(appContext)
    var count = 0
    for (method in ::storyMenuRowBuilders.dexMethodList) {
        method.hookMethod {
            after { param ->
                if (param.hasThrowable()) return@after
                runCatching {
                    val card = storyCard(param.thisObject) ?: return@runCatching
                    addSheetRow(
                        param.args.getOrNull(3),
                        appContext.facebookPhotoText("下载故事", "Download story"),
                        STORY_ROW_ID,
                    ) {
                        val video = models.storyVideo(card)
                        val started = when {
                            video != null -> downloads.enqueue(listOf(video))
                            else -> models.storyPhoto(card)?.let { photos.enqueue(listOf(it)) } ?: false
                        }
                        if (!started) {
                            Utils.showToastShort(
                                appContext.facebookPhotoText("找不到故事媒体", "Couldn't find the story media"),
                            )
                        }
                    }
                }.onFailure { error ->
                    Logger.printException({ "NexAlloy story menu: keeping Facebook's rows" }, error)
                }
            }
        }
        count++
    }
    check(count > 0) { "No Facebook story More-menu hooks matched for $SUPPORTED_VERSION" }
}

private fun storyCard(receiver: Any?): Any? {
    receiver ?: return null
    val fields: Sequence<Field> = generateSequence(receiver.javaClass) { it.superclass }
        .takeWhile { it != null && it != Any::class.java }
        .flatMap { it.declaredFields.asSequence() }
    return fields.firstOrNull { !Modifier.isStatic(it.modifiers) && it.type.name == STORY_CARD }
        ?.let { field -> runCatching { field.apply { isAccessible = true }.get(receiver) }.getOrNull() }
}

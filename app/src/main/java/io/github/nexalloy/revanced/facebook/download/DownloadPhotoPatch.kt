package io.github.nexalloy.revanced.facebook.download

import android.content.Context
import android.os.Build
import android.view.Menu
import android.view.MenuItem
import de.robv.android.xposed.XposedBridge
import io.github.nexalloy.hookMethod
import io.github.nexalloy.patch

private const val SUPPORTED_VERSION = "588.0.0.42.55"
private const val SAVE_PHOTO_ID = 2005
internal const val SAVE_PHOTO_ICON = 0x7f1a02ef
internal const val MEDIA_CAN_SAVE = 0x001831a6
internal const val STORY_DISALLOWS_SAVING = 0x08d4d02f

internal val FacebookDownloadPhoto = patch(
    name = "Download photos",
    description = "Download photos from the viewer and post menus ($SUPPORTED_VERSION).",
    prewarmDexKit = false,
) {
    val version = installedVersionName
    if (version != SUPPORTED_VERSION) return@patch

    val helper = classLoader.loadClass("X.0Bjg")
    val builder = classLoader.loadClass("X.0D2m")
    val media = classLoader.loadClass("X.0DVU")
    val session = classLoader.loadClass("com.facebook.auth.usersession.FbUserSession")
    val story = classLoader.loadClass("com.facebook.graphql.model.GraphQLStory")
    val gallery = classLoader.loadClass("X.0fSC")
    val imageLoader = classLoader.loadClass("X.0Bjq")
    val tree = classLoader.loadClass("com.facebook.graphservice.tree.TreeJNI")
    val getTypeName = media.getMethod("getTypeName")
    val getImage = media.getMethod("EOx")
    val getMediaFlag = tree.getMethod("getBooleanValue", Int::class.javaPrimitiveType)
    val getStoryFlag = story.getMethod("getCachedBoolean", Int::class.javaPrimitiveType)
    val newBuilder = builder.getConstructor(session, helper)
    val createSaveAction = builder.getMethod("newSavePhotoAction", media)
    val addItem = builder.getDeclaredMethod(
        "A01", Menu::class.java, MenuItem.OnMenuItemClickListener::class.java,
        CharSequence::class.java, Int::class.javaPrimitiveType, Int::class.javaPrimitiveType,
    )
    val menuContext = helper.getField("A05")
    // The host listener captures the builder. Populate the same fields as the gallery.
    val builderArguments = listOf("A00", "A01", "A02", "A03", "A04", "A07", "A05", "A06")
        .map(builder::getField)
    val argumentIndices = listOf(0, 2, 3, 4, 5, 6, 7, 8)

    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        val downloads = FacebookPhotoDownloads(appContext)
        val models = FacebookPhotoModels(tree)
        createSaveAction.hookMethod {
            after { param ->
                if (param.hasThrowable()) return@after
                val original = param.result as? MenuItem.OnMenuItemClickListener ?: return@after
                val photo = param.args[0] ?: return@after
                param.result = MenuItem.OnMenuItemClickListener { item ->
                    val source = runCatching { models.bestPhoto(photo) }.getOrNull()
                    if (source != null && downloads.enqueue(listOf(source))) true
                    else original.onMenuItemClick(item)
                }
            }
        }
        runCatching {
            hookFacebookPostPhotoMenu(classLoader, story, getStoryFlag, models, downloads)
        }.onFailure { error ->
            XposedBridge.log("NexAlloy Facebook: post photo menu setup failed (${error.javaClass.simpleName})")
        }
    }

    helper.getDeclaredMethod(
        "A08", Menu::class.java, session, gallery, story, media, imageLoader,
        String::class.java, String::class.java, String::class.java, List::class.java,
    ).hookMethod {
        after { param ->
            if (param.hasThrowable()) return@after
            val menu = param.args[0] as? Menu ?: return@after
            val currentPhoto = param.args[4] ?: return@after
            if (getTypeName.invoke(currentPhoto) != "Photo") return@after
            val context = menuContext.get(param.thisObject) as Context
            val title = context.facebookPhotoText("下载图片", "Download photo")
            val existing = menu.findItem(SAVE_PHOTO_ID)
            if (existing != null) {
                existing.title = title
                return@after
            }

            if (getMediaFlag.invoke(currentPhoto, MEDIA_CAN_SAVE) != true) return@after
            val currentStory = param.args[3]
            if (currentStory != null && getStoryFlag.invoke(currentStory, STORY_DISALLOWS_SAVING) == true) {
                return@after
            }
            if (param.args[5] == null || getImage.invoke(currentPhoto) == null) return@after

            val actions = newBuilder.newInstance(param.args[1], param.thisObject)
            builderArguments.forEachIndexed { index, field ->
                field.set(actions, param.args[argumentIndices[index]])
            }
            val save = createSaveAction.invoke(actions, currentPhoto) as? MenuItem.OnMenuItemClickListener
                ?: return@after
            addItem.invoke(null, menu, save, title, SAVE_PHOTO_ID, SAVE_PHOTO_ICON)
        }
    }
}

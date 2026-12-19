package io.github.nexalloy.revanced.facebook.download

import android.content.Context
import android.os.Build
import android.view.Menu
import android.view.MenuItem
import de.robv.android.xposed.XposedBridge
import io.github.nexalloy.hookMethod
import io.github.nexalloy.patch

private const val SAVE_PHOTO_ID = 2005
internal const val MEDIA_CAN_SAVE = 0x001831a6
internal const val STORY_DISALLOWS_SAVING = 0x08d4d02f

internal val FacebookDownloadPhoto = patch(
    name = "Download photos",
    description = "Download photos from the viewer and post menus (Facebook 588 and 591).",
    prewarmDexKit = false,
    supportedVersions = facebookDownloadVersions,
) {

    val bindings = facebookMenuBindings(installedVersionName)
    val downloadIcon = resolveFacebookDownloadIcon(appContext, bindings.icon)
    val viewer = ::photoViewerMenus.dexMethodList.single().toMethod()
    val createSaveAction = ::photoSaveActions.dexMethodList.single().toMethod()
    val helper = viewer.declaringClass
    val builder = createSaveAction.declaringClass
    val media = viewer.parameterTypes[4]
    val session = viewer.parameterTypes[1]
    val story = viewer.parameterTypes[3]
    val tree = classLoader.loadClass("com.facebook.graphservice.tree.TreeJNI")
    val getTypeName = media.getMethod("getTypeName")
    val getImage = media.getMethod(bindings.imageGetter)
    val getMediaFlag = tree.getMethod("getBooleanValue", Int::class.javaPrimitiveType)
    val getStoryFlag = story.getMethod("getCachedBoolean", Int::class.javaPrimitiveType)
    val newBuilder = builder.getConstructor(session, helper)
    val addItem = builder.declaredMethods.singleOrNull {
        it.parameterTypes.contentEquals(
            arrayOf(
                Menu::class.java, MenuItem.OnMenuItemClickListener::class.java,
                CharSequence::class.java, Int::class.javaPrimitiveType, Int::class.javaPrimitiveType,
            ),
        )
    } ?: builder.getDeclaredMethod(
        "A01", Menu::class.java, MenuItem.OnMenuItemClickListener::class.java,
        CharSequence::class.java, Int::class.javaPrimitiveType, Int::class.javaPrimitiveType,
    )
    val menuContext = helper.fields.singleOrNull { it.type == Context::class.java }
        ?: helper.getField("A05")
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
            val builders = ::postPhotoMenus.dexMethodList.map { it.toMethod() }
            hookFacebookPostPhotoMenu(
                classLoader, bindings, downloadIcon, builders, story, getStoryFlag, models, downloads,
            )
        }.onFailure { error ->
            XposedBridge.log("NexAlloy Facebook: post photo menu setup failed (${error.javaClass.simpleName})")
        }
    }

    viewer.hookMethod {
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
            addItem.invoke(null, menu, save, title, SAVE_PHOTO_ID, downloadIcon)
        }
    }
}

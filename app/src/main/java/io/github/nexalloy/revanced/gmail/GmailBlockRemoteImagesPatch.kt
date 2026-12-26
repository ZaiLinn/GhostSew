package io.github.nexalloy.revanced.gmail

import de.robv.android.xposed.XposedBridge
import io.github.nexalloy.hookMethod
import io.github.nexalloy.patch

/** Value for "Ask before displaying external images" in com.android.mail.providers.Settings. */
private const val SHOW_IMAGES_ASK = 1

val GmailBlockRemoteImages = patch(
    name = "Block remote images",
    description = "Loads images in mail only when you tap Show pictures, so tracking pixels don't fire when you open it.",
) {
    val showImagesField = ::gmailSettingsShowImagesField.field.apply { isAccessible = true }
    val constructors = ::gmailSettingsShowImagesConstructors.dexMethodList.map { it.toConstructor() }
    require(constructors.isNotEmpty()) { "No Settings constructors writing show_images found" }

    for (ctor in constructors) {
        ctor.hookMethod {
            after { param ->
                showImagesField.setInt(param.thisObject, SHOW_IMAGES_ASK)
            }
        }
    }

    XposedBridge.log("GhostSew Gmail: Block remote images hooks installed (${constructors.size} constructors)")
}

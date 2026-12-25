// Adapted from SysAdminDoc/HushGram (GPL-3.0): patches/src/main/kotlin/app/morphe/patches/instagram/download/profile/SaveProfilePicturePatch.kt
// and extensions/instagram/src/main/java/app/hushgram/extension/instagram/download/ProfilePicture.java.
//
// On Instagram 457 both profile overflow variants build their sheet in X.0Bts.A01(View).
// Both pass the finished sheet to X.0Ztd before showing it. The profile's user comes
// from UserDetailFragment's update callback.
package io.github.nexalloy.revanced.instagram

import io.github.nexalloy.revanced.meta.download.IgxMediaSaver
import io.github.nexalloy.revanced.meta.download.MediaKind
import io.github.nexalloy.revanced.meta.download.MediaSaveRequest

import android.content.Context
import android.view.View
import app.morphe.extension.shared.Logger
import io.github.nexalloy.hookMethod
import io.github.nexalloy.patch
import java.lang.reflect.Constructor
import java.lang.reflect.Method
import java.util.WeakHashMap

/**
 * Save profile picture: adds a Save profile picture row to the menu on someone's profile. The
 * picture saves at the largest size Instagram has of it — the account's hd_profile_pic_url_info
 * when it exists, else the profile_pic_url the profile shows — into Pictures/Instagram. Fixed
 * default: the row label is the English "Save profile picture".
 */
val InstagramSaveProfilePicture = patch(
    name = "Save profile picture",
    description = "Adds a Save profile picture row to the menu on someone's profile, saving the " +
        "picture at the largest size Instagram has of it.",
    supportedVersions = instagramVersions,
) {
    val versionName = installedVersionName
    val bindings = runCatching { IgxProfilePictureBindings.resolve(classLoader) }.getOrElse { t ->
        Logger.printException({ "Save profile picture: missing hook points on $versionName, installing nothing" }, t)
        return@patch
    }

    // The profile fragment's own user-updated callback: remember each fragment's account, weakly.
    bindings.userUpdatedMethod.hookMethod {
        before { param ->
            try {
                val user = param.args.getOrNull(0) ?: return@before
                synchronized(bindings.usersByFragment) {
                    bindings.usersByFragment[param.thisObject] = user
                }
            } catch (t: Throwable) {
                Logger.printException({ "Save profile picture: could not remember the profile's account" }, t)
            }
        }
    }

    // Carry the active profile and view context while the overflow menu is being built.
    bindings.menuMethod.hookMethod {
        before { param ->
            val fragment = IgxReflect.get(param.thisObject, bindings.menuFragmentField)
            val user = synchronized(bindings.usersByFragment) { bindings.usersByFragment[fragment] }
            val context = (param.args.firstOrNull() as? View)?.context
            val menu = if (user != null && context != null) user to context else null
            param.setObjectExtra("nexalloyProfileMenu", bindings.activeMenu.get())
            bindings.activeMenu.set(menu)
        }
        after { param ->
            @Suppress("UNCHECKED_CAST")
            val previousMenu = param.getObjectExtra("nexalloyProfileMenu") as? Pair<Any, Context>
            if (previousMenu == null) bindings.activeMenu.remove()
            else bindings.activeMenu.set(previousMenu)
        }
    }

    bindings.sheetPresenterConstructor.hookMethod {
        before { param ->
            try {
                val (user, context) = bindings.activeMenu.get() ?: return@before
                val sheet = param.args.firstOrNull() ?: return@before
                val name = IgxReflect.get(sheet, bindings.sheetNameField)
                if (!IgxProfilePictureBindings.isProfileMenuName(name)) return@before
                if (!igxMarkSheetInjected(sheet)) return@before

                val click = View.OnClickListener { igxSaveProfilePicture(context, bindings, user) }
                IgxReflect.invoke(
                    bindings.addSaveRowMethod, sheet, context, click,
                    IgxProfilePictureBindings.ROW_LABEL, android.R.drawable.ic_menu_save,
                )
            } catch (t: Throwable) {
                Logger.printException({ "Save profile picture: could not add the row" }, t)
            }
        }
    }

    Logger.printInfo { "Save profile picture installed (Instagram $versionName)" }
}

internal class IgxProfilePictureBindings(
    val userUpdatedMethod: Method,
    val menuMethod: Method,
    val menuFragmentField: java.lang.reflect.Field,
    val sheetNameField: java.lang.reflect.Field,
    val sheetPresenterConstructor: Constructor<*>,
    val addSaveRowMethod: Method,
    val fullSizeMethod: Method,
    val shownMethod: Method,
    val urlMethods: Map<Class<*>, Method>,
    val widthMethods: Map<Class<*>, Method>,
    val heightMethods: Map<Class<*>, Method>,
    val usersByFragment: WeakHashMap<Any, Any> = WeakHashMap(),
    val activeMenu: ThreadLocal<Pair<Any, Context>?> = ThreadLocal(),
) {
    companion object {
        const val ROW_LABEL = "Save profile picture"
        private val MENU_NAMES = setOf("UserOptionsBottomSheetOverflowHelper", "UserOptionsOverflowHelper")

        fun resolve(loader: ClassLoader): IgxProfilePictureBindings {
            val modern = loader.isInstagram459
            val fragmentClass = IgxReflect.clazz(loader, "com.instagram.profile.fragment.UserDetailFragment")
            val userClass = IgxReflect.clazz(loader, if (modern) "X.02gr" else "com.instagram.user.model.User")

            // UserDetailFragment.A1L(User, long, boolean, boolean, boolean): the user-updated callback.
            val boolean = Boolean::class.javaPrimitiveType!!
            val userUpdatedMethod = IgxReflect.method(
                fragmentClass, if (modern) "A1Y" else "A1L", userClass, Long::class.javaPrimitiveType!!,
                boolean, boolean, boolean,
            )

            val menuClass = IgxReflect.clazz(loader, if (modern) "X.0Bm4" else "X.0Bts")
            val menuMethod = IgxReflect.method(menuClass, "A01", View::class.java)
            val menuFragmentField = IgxReflect.field(menuClass, "A07")
            check(menuFragmentField.type == fragmentClass) { "Profile menu fragment type changed" }

            val sheetClass = IgxReflect.clazz(loader, if (modern) "X.0lGo" else "X.0Zwh")
            val sheetNameField = IgxReflect.field(sheetClass, if (modern) "A0H" else "A0G")
            val sheetPresenterConstructor = IgxReflect.clazz(loader, if (modern) "X.0lFz" else "X.0Ztd")
                .getDeclaredConstructor(sheetClass)
            // A04 creates a listener row with the sheet's standard defaults.
            val addSaveRowMethod = IgxReflect.method(
                sheetClass, "A04", Context::class.java, View.OnClickListener::class.java,
                String::class.java, Int::class.javaPrimitiveType!!,
            )

            // User.A1D() is hd_profile_pic_url_info and User.A1k() is profile_pic_url, both verified
            // on 457 by the JSON keys their bodies read.
            val fullSizeInfoClass = IgxReflect.clazz(loader, "com.instagram.api.schemas.ProfilePicUrlInfo")
            val shownInfoClass = IgxReflect.clazz(loader, "com.instagram.common.typedurl.ImageUrl")
            val fullSizeMethod = userClass.igGetter("A1D")
            val shownMethod = userClass.igGetter("A1k")
            fun sizeMethods(infoClass: Class<*>): Triple<Method, Method, Method> = Triple(
                infoClass.getDeclaredMethod("getUrl").apply { isAccessible = true },
                infoClass.getDeclaredMethod("getWidth").apply { isAccessible = true },
                infoClass.getDeclaredMethod("getHeight").apply { isAccessible = true },
            )
            val (fullUrl, fullWidth, fullHeight) = sizeMethods(fullSizeInfoClass)
            val (shownUrl, shownWidth, shownHeight) = sizeMethods(shownInfoClass)

            return IgxProfilePictureBindings(
                userUpdatedMethod = userUpdatedMethod,
                menuMethod = menuMethod,
                menuFragmentField = menuFragmentField,
                sheetNameField = sheetNameField,
                sheetPresenterConstructor = sheetPresenterConstructor,
                addSaveRowMethod = addSaveRowMethod,
                fullSizeMethod = fullSizeMethod,
                shownMethod = shownMethod,
                urlMethods = mapOf(fullSizeInfoClass to fullUrl, shownInfoClass to shownUrl),
                widthMethods = mapOf(fullSizeInfoClass to fullWidth, shownInfoClass to shownWidth),
                heightMethods = mapOf(fullSizeInfoClass to fullHeight, shownInfoClass to shownHeight),
            )
        }

        fun isProfileMenuName(name: Any?): Boolean = name is String && name in MENU_NAMES
    }
}

private val igxSheetsInjected = WeakHashMap<Any, Boolean>()

/** Whether [sheet] gets its row added now: only the first adder call of a sheet does. */
private fun igxMarkSheetInjected(sheet: Any): Boolean {
    synchronized(igxSheetsInjected) {
        if (igxSheetsInjected.containsKey(sheet)) return false
        igxSheetsInjected[sheet] = true
        return true
    }
}

/**
 * Saves [user]'s profile picture at the largest size Instagram has of it: the full-size one when
 * it exists, else the one the profile shows.
 */
internal fun igxSaveProfilePicture(context: android.content.Context, bindings: IgxProfilePictureBindings, user: Any?) {
    if (user == null) {
        IgxMediaSaver.toast(context, "未找到资料头像", "No profile picture found")
        return
    }
    try {
        var best: java.net.URI? = null
        var bestArea = -1L
        var bestName = "profile"
        for ((method, kind) in listOf(bindings.fullSizeMethod to "full", bindings.shownMethod to "shown")) {
            val info = method.readIgField(user, if (kind == "full") "hd_profile_pic_url_info" else "profile_pic_url") ?: continue
            val infoType = bindings.urlMethods.keys.firstOrNull { it.isInstance(info) } ?: continue
            val url = IgxReflect.invokeOrNull(bindings.urlMethods[infoType], info) as? String
            if (!IgxMediaSaver.isAllowedMediaUrl(url)) continue
            val uri = url?.let { runCatching { java.net.URI(it.trim()) }.getOrNull() } ?: continue
            val width = bindings.widthMethods[infoType]?.let { IgxReflect.invokeInt(it, info) } ?: 0
            val height = bindings.heightMethods[infoType]?.let { IgxReflect.invokeInt(it, info) } ?: 0
            val area = if (width > 0 && height > 0) width.toLong() * height else Long.MAX_VALUE / 2
            if (best == null || area > bestArea) {
                best = uri
                bestArea = area
                bestName = if (kind == "full") "profile_hd" else "profile"
            }
        }
        val uri = best
        if (uri == null) {
            IgxMediaSaver.toast(context, "未找到资料头像", "No profile picture found")
            return
        }
        IgxMediaSaver.enqueue(
            context,
            MediaSaveRequest(uri, MediaKind.IMAGE, bestName),
            queuedToast = "正在下载，保存到 Pictures/Instagram" to "Downloading to Pictures/Instagram",
            doneToast = "已保存到 Pictures/Instagram" to "Saved to Pictures/Instagram",
        )
    } catch (t: Throwable) {
        Logger.printException({ "Save profile picture: save failed" }, t)
        IgxMediaSaver.toast(context, "保存失败，请重试", "Save failed. Please retry.")
    }
}

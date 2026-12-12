// Adapted from SysAdminDoc/HushThreads (GPL-3.0):
// patches/src/main/kotlin/app/morphe/patches/threads/download/SaveMediaPatch.kt and MediaBridges.kt,
// extensions/threads/src/main/java/app/morphe/extension/hushthreads/download/SaveMediaRow.java
// (runtime-hook port of the post menu's Save row).
//
// HushThreads writes a Save row into the post action menu's Compose lambda smali, built from the
// same row and modifier calls the Copy link row is built with, and writes model-reader stubs into
// an injected extension. An Xposed hook cannot edit instructions, so this port draws the row
// instead: the menu lambda (X.Slj on 450, found by its Compose note) marks the composition on the
// drawing thread, and the row composable it draws rows through (X.9wN.A0C on 450, the static
// (Composer, Modifier, shape, icon, label) row builder) is re-invoked once per composition with a
// Save row built from the app's own public modifier helpers: the clickable modifier builder
// X.024.A0a on the static base modifier X.04K.A02, with a dynamic proxy implementing the host's
// kotlin.jvm.functions.Function0 as the click. Tapping it saves the menu's post to the gallery
// through the reflection bindings in ThreadsSaveMediaSaver.kt. Not ported (degradations): the DASH
// rendition joining for videos (the largest progressive rendition is saved instead), the linked /
// quoted post video of a text post, and closing the menu after a save; the row also appears at the
// top of the menu rather than below Copy link, since a runtime hook can only draw after a row the
// app itself drew.
package io.github.nexalloy.revanced.threads

import android.content.Context
import app.morphe.extension.shared.Logger
import io.github.nexalloy.hookMethod
import io.github.nexalloy.morphe.findMethodDirect
import io.github.nexalloy.morphe.strings
import io.github.nexalloy.patch
import java.lang.ref.WeakReference
import java.lang.reflect.Field
import java.lang.reflect.Member
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import java.lang.reflect.Proxy

/**
 * Save in a post's menu. A tap saves the post's photo at its largest listed size, its video at the
 * largest progressive rendition Threads lists, or every page of a carousel, into Pictures/Threads
 * and Movies/Threads. Good for keeping posts you like.
 *
 * Fixed defaults: the row label is the English "Save media", the save folder is HushThreads' fixed
 * default ("Threads"), and the largest rendition is picked by pixel area (HushThreads' graph-wide
 * best-address search and DASH joining are not ported).
 */
val ThreadsSaveMedia = patch(
    name = "Save media",
    description = "Adds a Save media row to a post's menu. It saves the photo or video to your " +
        "gallery, every page of a carousel too.",
    use = false,
) {
    val versionName = installedVersionName
    if (versionName != THREADS_SUPPORTED_VERSION) {
        Logger.printInfo { "NexAlloy Threads save media: unsupported Threads version $versionName, skipping" }
        return@patch
    }

    val bindings = runCatching { ThreadsSaveBindings.resolve(classLoader) }.getOrElse { t ->
        Logger.printException({ "NexAlloy Threads save media: media model bindings missing on $versionName, installing nothing" }, t)
        return@patch
    }
    val menu = runCatching { ThreadsSaveMenuBindings.resolve(classLoader, ::threadsMenuLambda.memberOrNull, bindings.mediaClass) }.getOrElse { t ->
        Logger.printException({ "NexAlloy Threads save media: menu bindings missing on $versionName, installing nothing" }, t)
        return@patch
    }

    // The click: a proxy over the host's own Function0, so the app's modifier builder accepts it.
    val click = menu.saveClick(appContext, bindings)

    // The menu's composition, marked on the drawing thread so only this menu's rows get ours.
    menu.menuInvoke.hookMethod {
        before { param ->
            menu.inComposition.set(true)
            menu.rowsDrawn.set(0)
            menu.lastMenu = WeakReference(param.thisObject)
        }
        after { param ->
            menu.inComposition.set(false)
        }
    }

    // Every row drawn through the app's own row builder: ours goes in once, right after the first.
    menu.rowMethod.hookMethod {
        after { param ->
            if (menu.inComposition.get() != true) return@after
            if (menu.rowsDrawn.get() != 0) return@after
            menu.rowsDrawn.set(1)
            runCatching {
                val composer = param.args[0] ?: return@runCatching
                val shape = param.args[2]
                val icon = param.args[3]
                val modifier = menu.clickModifierMethod.invoke(
                    null,
                    menu.baseModifierField.get(null),
                    menu.paddingMethod.invoke(null, 0),
                    click,
                    null,
                    true,
                )
                menu.rowMethod.invoke(null, composer, modifier, shape, icon, THREADS_SAVE_ROW_LABEL)
            }.onFailure { t ->
                Logger.printException({ "NexAlloy Threads save media: could not draw the Save media row" }, t)
            }
        }
    }

    Logger.printInfo { "NexAlloy Threads save media installed (Threads $versionName)" }
}

/** The row's label, fixed like HushThreads' extension label. */
internal const val THREADS_SAVE_ROW_LABEL = "Save media"

/**
 * The post menu surface of Threads 450, resolved fail-closed before anything is hooked: the menu
 * lambda found by its Compose note, its post field, the row composable it draws rows through, and
 * the public modifier helpers the app builds clickable rows with.
 */
internal class ThreadsSaveMenuBindings(
    val menuInvoke: Method,
    val postField: Field,
    val rowMethod: Method,
    val clickModifierMethod: Method,
    val paddingMethod: Method,
    val baseModifierField: Field,
    val function0Class: Class<*>,
    val unitInstance: Any,
) {
    /** True while the post menu's composition runs on this thread; set by the menu lambda hook. */
    val inComposition = ThreadLocal<Boolean>()

    /** How many rows this composition has already had ours drawn after. */
    val rowsDrawn = ThreadLocal<Int>()

    /** The last menu lambda composed, whose post a tap saves; weak, so no menu is kept alive. */
    @Volatile
    var lastMenu: WeakReference<Any?> = WeakReference(null)

    /**
     * A proxy implementing the host's [function0Class] that saves the last menu's post on
     * invoke. A proxy, not a module Function0: the host casts the click to its own interface.
     */
    fun saveClick(context: Context, bindings: ThreadsSaveBindings): Any {
        val menu = this
        return Proxy.newProxyInstance(
            function0Class.classLoader,
            arrayOf(function0Class),
        ) { proxy, method, args ->
            when {
                method.declaringClass == Any::class.java && method.name == "equals" -> proxy === args?.firstOrNull()
                method.declaringClass == Any::class.java && method.name == "hashCode" -> System.identityHashCode(proxy)
                method.declaringClass == Any::class.java && method.name == "toString" -> "NexAlloyThreadsSaveClick"
                else -> {
                    runCatching {
                        threadsSavePost(menu, bindings, context.applicationContext)
                    }.onFailure { t ->
                        Logger.printException({ "NexAlloy Threads save media: save failed" }, t)
                    }
                    unitInstance
                }
            }
        }
    }

    companion object {
        /** The Compose note naming the post menu's row-drawing lambda (PostActionMenuSheet.kt:288 on 450). */
        internal const val MENU_NOTE =
            "com.instagram.barcelona.feed.post.actionmenu.PostActionMenuSheet.<anonymous> (PostActionMenuSheet.kt:288)"

        fun resolve(
            loader: ClassLoader,
            menuInvoke: Member?,
            mediaClass: Class<*>,
        ): ThreadsSaveMenuBindings {
            val invoke = menuInvoke as? Method ?: throw NoSuchMethodException("post action menu lambda not found")

            // The menu's post: the lambda's single Media field (X.Slj.A0G on 450).
            val postField = invoke.declaringClass.declaredFields
                .filter { !Modifier.isStatic(it.modifiers) && it.type == mediaClass }
                .singleOrNull()?.apply { isAccessible = true }
                ?: throw NoSuchFieldException("post menu's Media field")

            // The row builder: the static (Composer, Modifier, shape, icon, String) void row of
            // X.9wN (A0C on 450, whose twin A0B carries the same signature under another default
            // mask), shared by every sheet, so the menu hook scopes ours.
            val rowClass = ThreadsReflect.clazz(loader, "X.9wN")
            val rowMethod = rowClass.declaredMethods.filter {
                it.name == "A0C" && Modifier.isStatic(it.modifiers) && it.returnType == Void.TYPE &&
                    it.parameterCount == 5 && it.parameterTypes[4] == String::class.java
            }.singleOrNull()?.apply { isAccessible = true }
                ?: throw NoSuchMethodException("post menu row builder")
            val modifierClass = rowMethod.parameterTypes[1]

            // The clickable modifier builder: X.024.A0a (base, padding, click, label, enabled) on
            // 450, whose Function0 is the click itself (the Copy link row's click goes through it).
            val modifierHelpers = ThreadsReflect.clazz(loader, "X.024")
            val clickModifierMethod = modifierHelpers.declaredMethods.filter {
                it.name == "A0a" && Modifier.isStatic(it.modifiers) && it.parameterCount == 5 &&
                    it.parameterTypes[0] == modifierClass && it.parameterTypes[2] == Any::class.java &&
                    it.parameterTypes[3] == String::class.java && it.parameterTypes[4] == java.lang.Boolean.TYPE &&
                    it.returnType == modifierClass
            }.singleOrNull()?.apply { isAccessible = true }
                ?: throw NoSuchMethodException("clickable row modifier builder")

            // The row padding: X.024.A0q(int) on 450.
            val paddingMethod = modifierHelpers.declaredMethods.filter {
                it.name == "A0q" && Modifier.isStatic(it.modifiers) && it.parameterCount == 1 &&
                    it.parameterTypes[0] == Int::class.javaPrimitiveType
            }.singleOrNull()?.apply { isAccessible = true }
                ?: throw NoSuchMethodException("row padding builder")

            // The static base modifier every menu row builds on: X.04K.A02 on 450.
            val baseModifierField = ThreadsReflect.field(ThreadsReflect.clazz(loader, "X.04K"), "A02")
            check(Modifier.isStatic(baseModifierField.modifiers) && modifierClass.isAssignableFrom(baseModifierField.type)) {
                "Static base modifier does not implement ${modifierClass.name}"
            }

            val function0Class = ThreadsReflect.clazz(loader, "kotlin.jvm.functions.Function0")
            // Threads' own menu lambda returns this renamed Kotlin Unit singleton.
            val unitInstance = checkNotNull(ThreadsReflect.field(ThreadsReflect.clazz(loader, "X.BZK"), "A00").get(null))

            return ThreadsSaveMenuBindings(
                menuInvoke = invoke,
                postField = postField,
                rowMethod = rowMethod,
                clickModifierMethod = clickModifierMethod,
                paddingMethod = paddingMethod,
                baseModifierField = baseModifierField,
                function0Class = function0Class,
                unitInstance = unitInstance,
            )
        }
    }
}

/**
 * Saves the post [menu]'s menu is open on: every page of a carousel, else its video at the largest
 * listed rendition, else its photo at the largest listed size. Answers whether any download
 * started, so the caller can say so when it didn't.
 */
internal fun threadsSavePost(
    menu: ThreadsSaveMenuBindings,
    bindings: ThreadsSaveBindings,
    context: Context,
): Boolean {
    val menuInstance = menu.lastMenu.get() ?: return false
    val media = ThreadsReflect.get(menuInstance, menu.postField) ?: return false
    val baseName = ThreadsReflect.invokeString(bindings.mediaCodeMethod, media)?.takeIf { it.isNotBlank() } ?: "threads"

    var saved = false
    val carousel = ThreadsReflect.invokeOrNull(bindings.carouselMethod, media) as? Iterable<*>
    if (carousel != null) {
        for (page in carousel) {
            if (page != null && bindings.mediaClass.isInstance(page) && saveOneMedia(bindings, context, page, baseName)) {
                saved = true
            }
        }
        if (saved) return true
    }
    return saveOneMedia(bindings, context, media, baseName)
}

/** One post or carousel page: its video at the largest listed rendition, else its largest photo. */
private fun saveOneMedia(bindings: ThreadsSaveBindings, context: Context, media: Any, baseName: String): Boolean {
    threadsBestVideoUrl(bindings, media)?.let { url ->
        ThreadsMediaSaver.enqueue(
            context,
            ThreadsPending(url, isVideo = true, baseName = baseName),
            queuedToast = "正在下载，保存到 Movies/Threads" to "Downloading to Movies/Threads",
            doneToast = "已保存到 Movies/Threads" to "Saved to Movies/Threads",
        )
        return true
    }
    threadsBestImageUrl(bindings, media)?.let { url ->
        ThreadsMediaSaver.enqueue(
            context,
            ThreadsPending(url, isVideo = false, baseName = baseName),
            queuedToast = "正在下载，保存到 Pictures/Threads" to "Downloading to Pictures/Threads",
            doneToast = "已保存到 Pictures/Threads" to "Saved to Pictures/Threads",
        )
        return true
    }
    ThreadsMediaSaver.toast(context, "未找到可下载的媒体资源", "No downloadable media found")
    return false
}

/**
 * The post action menu's row-drawing lambda: the one (Object, Object) -> Object invoke holding the
 * Compose note of the post menu sheet's anonymous lambda (verified on 450.0.0.51.78 as
 * X.Slj.invoke; the note names the source file, so it survives Redex, and its line number pins it
 * to the builds this port's obfuscated bindings were verified against).
 */
internal val threadsMenuLambda = findMethodDirect {
    findMethod {
        matcher {
            name("invoke")
            strings(ThreadsSaveMenuBindings.MENU_NOTE)
            paramTypes("java.lang.Object", "java.lang.Object")
            returnType("java.lang.Object")
        }
    }.single()
}

/**
 * The Threads release the obfuscated bindings of this port were verified against (base.apk
 * 450.0.0.51.78); a different build must skip installation cleanly.
 */
private const val THREADS_SUPPORTED_VERSION = "450.0.0.51.78"

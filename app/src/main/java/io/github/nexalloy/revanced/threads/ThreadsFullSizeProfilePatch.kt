// Adapted from SysAdminDoc/HushThreads (GPL-3.0):
// patches/src/main/kotlin/app/morphe/patches/threads/profile/FullSizeProfilePicturePatch.kt
// and extensions/threads/src/main/java/app/morphe/extension/hushthreads/profile/{ProfilePicture,ProfileModel}.java
// (runtime-hook port: the build-time stub bodies become reflection bindings, and the injected
// first-thing call to ProfilePicture.open becomes a before-hook that skips the original).
//
// HushThreads injects a call first thing in the Compose function that draws Threads' enlarged
// profile picture, and skips the rest when the extension's viewer opens. This port hooks the same
// function (X.7zN.A00 on 450, found by its Compose note) before it runs, looks the picture up the
// way Threads' own circle does — the session out of the composition's UserSession local, the user
// cache for that session, the user by id, and the user's HD picture fields — and opens the module's
// own full screen viewer (ThreadsFullSizeProfileViewer.kt); when it shows, the original is skipped,
// and closing the viewer runs Threads' own dismiss callback, leaving the profile exactly as
// Threads' circle would have. Not ported (degradations): the viewer's Save row (the extension
// couples it to the Save media settings switch) and the regular profile picture fallback when the
// user carries no HD picture — a user without one is left to Threads' circle. The one regular
// picture getter bound below is the 450 mapping of the profile_pic_url field.
package io.github.nexalloy.revanced.threads

import app.morphe.extension.shared.Logger
import app.morphe.extension.shared.Utils
import io.github.nexalloy.hookMethod
import io.github.nexalloy.morphe.findMethodDirect
import io.github.nexalloy.morphe.strings
import io.github.nexalloy.patch
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.lang.reflect.Modifier

/**
 * Opens a profile picture full size when you tap it on a profile, so you can zoom in and save it,
 * instead of Threads' small circle. The picture shown is the largest size Threads holds for the
 * user, looked up the same way Threads' own circle looks it up. Whenever the viewer can't open —
 * no session, a user Threads hasn't loaded, a picture whose address isn't Meta's, or no screen to
 * show over — Threads draws its own circle as before.
 *
 * Fixed defaults: the picture is decoded no bigger than [ThreadsPictureViewer.MAX_SIDE] (4096,
 * HushThreads' fixed value) and the zoom caps at 8x.
 */
val ThreadsFullSizeProfilePictures = patch(
    name = "Full size profile pictures",
    description = "Opens a profile picture full size when you tap it on a profile, so you can " +
        "zoom in and save it, instead of Threads' small circle.",
    use = false,
) {
    val versionName = installedVersionName
    if (versionName != THREADS_SUPPORTED_VERSION) {
        Logger.printInfo { "NexAlloy Threads full size profile pictures: unsupported Threads version $versionName, skipping" }
        return@patch
    }

    val bindings = runCatching { ThreadsProfileBindings.resolve(classLoader) }.getOrElse { t ->
        Logger.printException(
            { "NexAlloy Threads full size profile pictures: bindings missing on $versionName, installing nothing" },
            t,
        )
        return@patch
    }

    val focused = ::threadsFocusedPicture.memberOrNull
    if (focused == null) {
        Logger.printException {
            "NexAlloy Threads full size profile pictures: enlarged profile picture function not found, installing nothing"
        }
        return@patch
    }

    focused.hookMethod {
        before { param ->
            try {
                // Threads asks again whenever it redraws; while the viewer covers it, keep skipping.
                if (ThreadsPictureViewer.isUp()) {
                    param.result = null
                    return@before
                }
                val composer = param.args[0] ?: return@before
                val userId = param.args[3] as? String ?: return@before
                val dismiss = param.args[4] ?: return@before
                if (userId.isBlank()) return@before

                val session = bindings.session(composer) ?: return@before
                val user = bindings.user(session, userId) ?: return@before
                val url = bindings.pictureUrl(user) ?: return@before
                if (!threadsIsMetaMediaUrl(url)) return@before
                val activity = Utils.getActivity() ?: return@before

                val opened = ThreadsPictureViewer.show(activity, url, bindings.username(user)) {
                    // Threads' own callback that puts its circle away; invoked by reflection: the
                    // host's Function0 is not the module's interface.
                    runCatching {
                        dismiss.javaClass.methods.firstOrNull {
                            it.name == "invoke" && it.parameterCount == 0
                        }?.invoke(dismiss)
                    }.onFailure {
                        Logger.printException({ "NexAlloy Threads full size profile pictures: dismiss failed" }, it)
                    }
                }
                if (opened) param.result = null
            } catch (t: Throwable) {
                Logger.printException(
                    { "NexAlloy Threads full size profile pictures: viewer failed, drawing Threads' circle" },
                    t,
                )
            }
        }
    }

    Logger.printInfo { "NexAlloy Threads full size profile pictures installed (Threads $versionName)" }
}

/**
 * Everything the port reads off Threads to open a profile picture full size, resolved fail-closed
 * before anything is hooked. The UserSession read (X.037.A0e on 450, reading the composition's
 * session local X.Cem.A00) and the User model's picture getters (A1D the HD picture, A1h the
 * regular one, A86 the username) are bound by their 450-verified obfuscated names; the user cache
 * reads are bound by signature alone, like the build-time patch bound them.
 */
internal class ThreadsProfileBindings(
    val sessionReadMethod: Method,
    val sessionLocalField: Field,
    val cacheForSessionMethod: Method,
    val userByIdMethod: Method,
    val usernameMethod: Method,
    val hdPictureMethod: Method,
    val hdUrlMethod: Method,
    val regularPictureMethod: Method,
    val regularUrlMethod: Method,
) {
    /** The signed-in account's session for the composition [composer] draws in, or null. */
    fun session(composer: Any): Any? {
        val local = runCatching { sessionLocalField.get(null) }.getOrNull() ?: return null
        return ThreadsReflect.invokeOrNull(sessionReadMethod, null, composer, local)
    }

    /** The user [cache] holds for [userId], or null when Threads hasn't loaded them. */
    fun user(session: Any, userId: String): Any? {
        val cache = ThreadsReflect.invokeOrNull(cacheForSessionMethod, null, session) ?: return null
        return ThreadsReflect.invokeOrNull(userByIdMethod, cache, userId)
    }

    /** The account's username for the viewer's bar, or null. */
    fun username(user: Any): String? = ThreadsReflect.invokeString(usernameMethod, user)

    /** The user's HD profile picture address, or their regular one, or null. */
    fun pictureUrl(user: Any): String? {
        ThreadsReflect.invokeOrNull(hdPictureMethod, user)?.let { hd ->
            ThreadsReflect.invokeString(hdUrlMethod, hd)?.takeIf { it.isNotBlank() }?.let { return it }
        }
        val regular = ThreadsReflect.invokeOrNull(regularPictureMethod, user) ?: return null
        return ThreadsReflect.invokeString(regularUrlMethod, regular)?.takeIf { it.isNotBlank() }
    }

    companion object {
        fun resolve(loader: ClassLoader): ThreadsProfileBindings {
            val userSessionClass = ThreadsReflect.clazz(loader, "com.instagram.common.session.UserSession")
            val userCacheClass = ThreadsReflect.clazz(loader, "com.instagram.user.model.UserCache")
            val userClass = ThreadsReflect.clazz(loader, "com.instagram.user.model.User")
            val hdClass = ThreadsReflect.clazz(loader, "com.instagram.api.schemas.ProfilePicUrlInfo")
            val imageUrlClass = ThreadsReflect.clazz(loader, "com.instagram.common.typedurl.ImageUrl")

            // The session read: the static (Composer, local) -> UserSession call of X.037 on 450.
            val sessionReadMethod = ThreadsReflect.clazz(loader, "X.037").declaredMethods
                .filter {
                    Modifier.isStatic(it.modifiers) && it.name == "A0e" &&
                        it.parameterCount == 2 && it.returnType == userSessionClass
                }.singleOrNull()?.apply { isAccessible = true }
                ?: throw NoSuchMethodException("session read")
            val localType = sessionReadMethod.parameterTypes[1]

            // The composition's UserSession local: the one static field of X.Cem whose type
            // implements it (A00 on 450).
            val sessionLocalField = ThreadsReflect.clazz(loader, "X.Cem").declaredFields
                .filter { Modifier.isStatic(it.modifiers) && localType.isAssignableFrom(it.type) }
                .singleOrNull()?.apply { isAccessible = true }
                ?: throw NoSuchFieldException("session local")

            // The user cache for a session, and the cached user for an id, by signature alone.
            val cacheForSessionMethod = userCacheClass.declaredMethods
                .filter {
                    Modifier.isStatic(it.modifiers) && it.parameterCount == 1 &&
                        it.parameterTypes[0] == userSessionClass && it.returnType == userCacheClass
                }.singleOrNull()?.apply { isAccessible = true }
                ?: throw NoSuchMethodException("user cache for a session")
            val userByIdMethod = userCacheClass.declaredMethods
                .filter {
                    !Modifier.isStatic(it.modifiers) && it.parameterCount == 1 &&
                        it.parameterTypes[0] == String::class.java && it.returnType == userClass
                }.singleOrNull()?.apply { isAccessible = true }
                ?: throw NoSuchMethodException("cached user for an id")

            fun userGetter(name: String, returns: Class<*>): Method =
                ThreadsReflect.noArgNamed(userClass, name)?.takeIf { it.returnType == returns }
                    ?: throw NoSuchMethodException("User.$name")

            // User's 450-verified picture readers: A1D the HD profile picture, A1h the regular
            // one, A86 the username.
            val hdPictureMethod = userGetter("A1D", hdClass)
            val regularPictureMethod = userGetter("A1h", imageUrlClass)
            val usernameMethod = userGetter("A86", String::class.java)

            val hdUrlMethod = hdClass.getDeclaredMethod("getUrl").apply { isAccessible = true }
            val regularUrlMethod = imageUrlClass.getDeclaredMethod("getUrl").apply { isAccessible = true }

            return ThreadsProfileBindings(
                sessionReadMethod = sessionReadMethod,
                sessionLocalField = sessionLocalField,
                cacheForSessionMethod = cacheForSessionMethod,
                userByIdMethod = userByIdMethod,
                usernameMethod = usernameMethod,
                hdPictureMethod = hdPictureMethod,
                hdUrlMethod = hdUrlMethod,
                regularPictureMethod = regularPictureMethod,
                regularUrlMethod = regularUrlMethod,
            )
        }
    }
}

/**
 * Threads' enlarged profile picture: the one static void method holding the Compose note of
 * FocusedProfilePictureScreen (verified on 450.0.0.51.78 as X.7zN.A00, taking the composer, the
 * picture's model state, the profile's user id and the callback that puts the circle away; the
 * note names the source file, so it survives Redex, and its line number pins it to the builds
 * this port's obfuscated bindings were verified against).
 */
private val threadsFocusedPicture = findMethodDirect {
    findMethod {
        matcher {
            strings("com.instagram.barcelona.profile.ui.FocusedProfilePictureScreen (FocusedProfilePictureScreen.kt:78)")
            returnType("void")
        }
    }.single()
}

/**
 * The Threads release the obfuscated bindings of this port were verified against (base.apk
 * 450.0.0.51.78); a different build must skip installation cleanly.
 */
private const val THREADS_SUPPORTED_VERSION = "450.0.0.51.78"

// Adapted from SysAdminDoc/HushGram (GPL-3.0): patches/instagram/media/hdr/KeepHdrOnPhotoUploadsPatch.kt
// and extensions/instagram/.../media/HdrPhotos.java.
// Runtime-hook port for NexAlloy: the bytecode patch wrapped the Ultra HDR gate's return and
// the renderer's color-gain-map flag; here both are hooked as ordinary methods. The original
// patch's third hook (the JPEG save-step notification) only logged diagnostics and is not
// ported.
package io.github.nexalloy.revanced.instagram

import android.os.Build
import app.morphe.extension.shared.Logger
import io.github.nexalloy.hookMethod
import io.github.nexalloy.patch

/** Instagram release the photo-HDR bindings were verified against. */
internal const val PHOTO_HDR_SUPPORTED_INSTAGRAM_VERSION = "457.0.0.55.73"

/**
 * Instagram's check for keeping Ultra HDR on photos: the one static (UserSession)Z method
 * that ThumbnailPreviewFragment.onResume calls on Android 14+ before putting the window in
 * HDR color mode. It answers yes only when one of two server flags is on for the account.
 */
private const val PHOTO_HDR_GATE_CLASS = "X.0RjC"
private const val PHOTO_HDR_GATE_METHOD = "A00"

/** Android 14, the first with gain maps in Bitmap and its JPEG encoder. */
private const val PHOTO_HDR_GAINMAP_SDK = 34

/**
 * The renderer's flag for gain maps in color: Instagram computes it once into a
 * memoized lazy provider held by the final-render settings object (its third server
 * flag, queried by its own lambda). A runtime hook cannot rewrite a local register, so
 * the provider is wrapped after construction: it delegates to Instagram's answer and
 * answers yes in its place on Android 14+ when Instagram answers no.
 */
private const val PHOTO_HDR_COLOR_OWNER_CLASS = "X.0SeO"
private const val PHOTO_HDR_COLOR_PROVIDER_FIELD = "A03"

/**
 * Installs the color gain-map flag hook, answering whether it went in. Fail-closed: any
 * missing binding only leaves the gain map in the one channel Instagram would render.
 */
internal object PhotoHdrColorFlag {
    fun install(loader: ClassLoader): Boolean {
        return runCatching {
            val owner = Class.forName(PHOTO_HDR_COLOR_OWNER_CLASS, false, loader)
            val providerField = owner.getDeclaredField(PHOTO_HDR_COLOR_PROVIDER_FIELD).apply {
                isAccessible = true
            }
            val providerType = providerField.type
            if (!providerType.isInterface) return false
            for (constructor in owner.declaredConstructors) {
                constructor.isAccessible = true
                constructor.hookMethod {
                    after { param ->
                        try {
                            val settings = param.thisObject ?: return@after
                            val original = providerField.get(settings) ?: return@after
                            val proxy = java.lang.reflect.Proxy.newProxyInstance(
                                loader,
                                arrayOf(providerType),
                            ) { _, method, args ->
                                val answer = method.invoke(original, *(args ?: arrayOfNulls<Any>(0)))
                                if (Build.VERSION.SDK_INT >= PHOTO_HDR_GAINMAP_SDK &&
                                    answer == false &&
                                    method.declaringClass != Any::class.java
                                ) {
                                    true
                                } else {
                                    answer
                                }
                            }
                            providerField.set(settings, proxy)
                        } catch (t: Throwable) {
                            Logger.printException({ "Keep HDR on photo uploads: color flag hook failed" }, t)
                        }
                    }
                }
            }
            true
        }.getOrElse {
            Logger.printException({ "Keep HDR on photo uploads: color gain-map flag not hooked" }, it)
            false
        }
    }
}


/**
 * Lets an Ultra HDR photo you post keep its HDR gain map on Android 14 and newer
 * (Instagram 457.0.0.55.73 only). Experimental.
 *
 * An Ultra HDR photo is a JPEG with a gain map beside the picture, which tells an HDR
 * screen how much brighter each part may go. Instagram keeps it only when one of two
 * server flags is on for the account; with them off, the editor reads the photo through
 * Instagram's own JPEG decoder, which has no gain map, and the photo it renders and
 * uploads is plain SDR. This patch answers that check yes on Android 14 and newer, so the
 * editor reads the photo with Android's decoder, renders the gain map beside the picture
 * and saves both with Android's JPEG encoder. A gain map in color (three channels rather
 * than one) needs a flag of its own in the renderer, which this patch also answers yes.
 * Instagram's own checks that the photo is an Ultra HDR JPEG at all still decide, so an
 * ordinary photo, a HEIC or a phone older than Android 14 goes up as before.
 */
val InstagramKeepHdrOnPhotoUploads = patch(
    name = "Keep HDR on photo uploads",
    description = "Lets an Ultra HDR photo you post keep its HDR gain map on Android 14 and newer. " +
        "Experimental. (Instagram $PHOTO_HDR_SUPPORTED_INSTAGRAM_VERSION only)",
) {
    val versionName = installedVersionName
    if (versionName != PHOTO_HDR_SUPPORTED_INSTAGRAM_VERSION) {
        Logger.printInfo {
            "Keep HDR on photo uploads: unsupported Instagram version $versionName, skipping"
        }
        return@patch
    }

    // The Ultra HDR gate.
    val gate = runCatching {
        val gateClass = Class.forName(PHOTO_HDR_GATE_CLASS, false, classLoader)
        gateClass.declaredMethods.single {
            it.name == PHOTO_HDR_GATE_METHOD && it.returnType == Boolean::class.javaPrimitiveType &&
                it.parameterCount == 1
        }.apply { isAccessible = true }
    }.getOrElse {
        Logger.printException({ "Keep HDR on photo uploads: no $PHOTO_HDR_GATE_CLASS.$PHOTO_HDR_GATE_METHOD, installing nothing" }, it)
        return@patch
    }

    gate.hookMethod {
        after { param ->
            try {
                if (Build.VERSION.SDK_INT >= PHOTO_HDR_GAINMAP_SDK && param.result == false) {
                    param.result = true
                }
            } catch (t: Throwable) {
                Logger.printException({ "Keep HDR on photo uploads: gate hook failed" }, t)
            }
        }
    }

    // The renderer's flag for gain maps in color.
    val colorFlagHooked = PhotoHdrColorFlag.install(classLoader)
    if (!colorFlagHooked) {
        Logger.printException {
            "Keep HDR on photo uploads: the color gain-map flag could not be found; " +
                "photos still keep a one-channel gain map"
        }
    }

    Logger.printInfo { "Keep HDR on photo uploads installed (Instagram $PHOTO_HDR_SUPPORTED_INSTAGRAM_VERSION)" }
}

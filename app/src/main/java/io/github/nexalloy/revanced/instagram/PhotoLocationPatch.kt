// Adapted from SysAdminDoc/HushGram (GPL-3.0): patches/.../instagram/misc/photolocation/KeepPhotoLocationsPatch.kt
// (runtime-hook port: the MediaStore ask is answered at the framework boundary instead of rerouting
// the permission test, and the two place readers answer null from before-hooks.)
package io.github.nexalloy.revanced.instagram

import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import io.github.nexalloy.hookMethod
import io.github.nexalloy.morphe.AccessFlags
import io.github.nexalloy.morphe.accessFlags
import io.github.nexalloy.morphe.findMethodDirect
import io.github.nexalloy.morphe.strings
import io.github.nexalloy.patch
import java.lang.reflect.Method
import java.lang.reflect.Modifier

/**
 * Stops Instagram from reading where the photos and videos in your gallery were taken (their EXIF
 * GPS coordinates). Instagram gets at that place three ways:
 *  - its image loader asks MediaStore for a gallery file's original bytes, location included, when
 *    it holds the media location permission; hooking MediaStore.setRequireOriginal to answer the
 *    plain Uri makes the file open with its location taken out —exactly what a permission-less
 *    ask gets— so the build-time permission-test reroute is not needed;
 *  - a gallery item works out its own place from a video's metadata or a photo's EXIF
 *    (com.instagram.common.gallery.Medium.A0B on 457.0.0.55.73, the one (ContentResolver)double[]
 *    method loading "Could not extract media location."); and
 *  - a file's EXIF tags are read for the place (X.0d3D.A04 on 457, the one static one-argument
 *    double[] method loading "GPSLatitude"; the writer of the camera's own location answers
 *    nothing and doesn't match).
 * Both readers answer their own "no place" answer (null) from a before-hook. Everything fails
 * open: on a binding error the original runs and Instagram reads what it could before.
 */
val InstagramKeepPhotoLocations = patch(
    name = "Keep photo locations from Instagram",
    description = "Stops Instagram from reading where the photos and videos in your gallery " +
        "were taken (EXIF GPS).",
    use = false,
) {
    // (a) The original ask: only available (and only needed) on API 29+, where the media location
    // permission exists. Handing the caller its own Uri back skips the ask, and MediaStore then
    // serves the file with the location redacted.
    runCatching { installMediaStoreHook() }.onFailure { t ->
        igWarn("GhostSew IG photo locations: MediaStore original-ask hook skipped", t)
    }

    // (b) The gallery item's own place reader: null is its answer for a file with no place.
    val galleryItemReader = ::photoLocationGalleryItemReader.memberOrNull
    if (galleryItemReader == null) {
        igWarn("GhostSew IG photo locations: gallery item place reader not found")
    } else {
        galleryItemReader.hookMethod { before { param -> param.result = null } }
    }

    // (c) The EXIF place reader: null is the reader's answer for tags with no place.
    val exifReader = ::photoLocationExifPlaceReader.memberOrNull
    if (exifReader == null) {
        igWarn("GhostSew IG photo locations: EXIF place reader not found")
    } else {
        exifReader.hookMethod { before { param -> param.result = null } }
    }
}

/**
 * MediaStore.setRequireOriginal(Uri) is a public static framework method on API 29+; resolving it
 * reflectively throws below 29 (or if it ever disappears), which the caller logs and skips.
 */
private fun installMediaStoreHook() {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
        throw NoSuchMethodException("MediaStore.setRequireOriginal needs API 29")
    }
    val method: Method = MediaStore::class.java.getDeclaredMethod("setRequireOriginal", Uri::class.java)
    if (!Modifier.isStatic(method.modifiers)) throw NoSuchMethodException("setRequireOriginal not static")
    method.hookMethod {
        before { param ->
            // The ask is skipped; the caller opens the uri it handed in, redacted.
            param.result = param.args[0]
        }
    }
}

/** The gallery item's place reader: the one instance (ContentResolver)double[] method loading the failure line. */
private val photoLocationGalleryItemReader = findMethodDirect {
    findMethod {
        matcher {
            strings("Could not extract media location.")
            paramTypes("android.content.ContentResolver")
            returnType("double[]")
        }
    }.single()
}

/** The EXIF place reader: the one static one-argument double[] method loading the tag name. */
private val photoLocationExifPlaceReader = findMethodDirect {
    findMethod {
        matcher {
            strings("GPSLatitude")
            accessFlags(AccessFlags.STATIC)
            paramCount(1)
            returnType("double[]")
        }
    }.single()
}

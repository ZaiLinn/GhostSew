// Adapted from SysAdminDoc/HushThreads (GPL-3.0):
// patches/src/main/kotlin/app/morphe/patches/threads/misc/screenshot/DisableScreenshotDetectionPatch.kt
// + extensions/threads/src/main/java/app/morphe/extension/hushthreads/misc/ScreenshotDetection.java
// (runtime-hook port: the injected first-thing ignoresChange()/ignoresScreenshotFile() checks
// become before-hooks that skip the two detectors before they look at the new picture, and the
// redirected Activity.registerScreenCaptureCallback calls become one hook on the framework
// method itself, which covers every caller at once.)
package io.github.nexalloy.revanced.threads

import android.app.Activity
import android.os.Build
import app.morphe.extension.shared.Logger
import io.github.nexalloy.FindMethodFunc
import io.github.nexalloy.hookMethod
import io.github.nexalloy.morphe.findMethodDirect
import io.github.nexalloy.morphe.parameters
import io.github.nexalloy.morphe.returns
import io.github.nexalloy.morphe.strings
import io.github.nexalloy.patch
import org.luckypray.dexkit.DexAccessFlags
import java.util.concurrent.Executor

/** Threads version the anchors below were verified against. */
private const val THREADS_SUPPORTED_VERSION = "450.0.0.51.78"

/**
 * Keeps Threads from learning that you took a screenshot.
 *
 * Threads runs one of two screenshot detectors, both from Instagram's shared code. One is a
 * ContentObserver on the phone's photo library: on each change it queries MediaStore for a new
 * picture named like a screenshot and passes it on. The other watches the screenshot folders with
 * FileObservers, and its report method reads the date out of a new file's name and tells each
 * screen that asked. While this patch is on, both return before they look at the picture. On
 * Android 14 and newer the feed also asks Android itself to report screenshots of it
 * (`Activity.registerScreenCaptureCallback`); that request is skipped too, so Threads never
 * hears about a screenshot from the system either. Threads' own cleanup of a callback Android
 * never saw is harmless and stays as it is.
 *
 * Runtime translation of the build-time patch, which put an extension call first thing in the
 * observer's onChange, in the folder watcher's report, and in place of each capture registration:
 * a before-hook that sets a void result to null skips the original method the same way, and the
 * one framework hook replaces every redirect the build patch had to find call-site by call-site.
 *
 * Both detectors are found by their string literals (verified on 450.0.0.51.78: the library
 * watcher's onChange(boolean, Uri) holding "'%screenshot%'", and the one static method holding
 * both "ig_android_screenshot_path_parse_fail" and "Reporting screenshot: %s -> %s"); a build
 * where either fingerprint no longer resolves skips just that detector, logged. The capture
 * hook needs Android 14 and is skipped with a log line below that.
 */
val ThreadsDisableScreenshotDetection = patch(
    name = "Disable screenshot detection",
    description = "Threads isn't told when you take a screenshot. It stops watching your photos " +
        "for new screenshots. Good if you want to screenshot without Threads noticing. " +
        "Threads $THREADS_SUPPORTED_VERSION.",
    use = false,
) {
    val versionName = installedVersionName
    if (versionName != THREADS_SUPPORTED_VERSION) {
        Logger.printInfo {
            "NexAlloy Threads screenshot detection: unsupported Threads version $versionName, skipping"
        }
        return@patch
    }

    // The photo library watcher's onChange: skipped before it queries MediaStore, so the new
    // picture is never looked up.
    val observer = ::threadsScreenshotLibraryObserver.memberOrNull
    if (observer == null) {
        Logger.printException {
            "NexAlloy Threads screenshot detection: photo library watcher not found, new pictures are still checked for screenshot names"
        }
    } else {
        observer.hookMethod { before { param -> param.result = null } }
        Logger.printInfo { "NexAlloy Threads screenshot detection: photo library watcher held" }
    }

    // The screenshot folder watcher's report: skipped before it reads the file's name or tells
    // anything about it.
    val report = ::threadsScreenshotFolderReport.memberOrNull
    if (report == null) {
        Logger.printException {
            "NexAlloy Threads screenshot detection: screenshot folder report not found, new files are still reported"
        }
    } else {
        report.hookMethod { before { param -> param.result = null } }
        Logger.printInfo { "NexAlloy Threads screenshot detection: screenshot folder report held" }
    }

    // Android 14+'s own screenshot report: the framework method is hooked once instead of the
    // build patch's call-site redirects, which covered the feed's requests.
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
        Logger.printInfo {
            "NexAlloy Threads screenshot detection: Android ${Build.VERSION.SDK_INT} has no screen capture callbacks, request skip not needed"
        }
        return@patch
    }
    runCatching {
        val register = Activity::class.java.getDeclaredMethod(
            "registerScreenCaptureCallback",
            Executor::class.java,
            Activity.ScreenCaptureCallback::class.java,
        )
        register.hookMethod { before { param -> param.result = null } }
        Logger.printInfo { "NexAlloy Threads screenshot detection: screen capture registration held" }
    }.onFailure {
        Logger.printException {
            "NexAlloy Threads screenshot detection: screen capture registration hook not installed, Threads can still ask Android about screenshots"
        }
    }
}

/**
 * The photo library watcher's onChange: the one instance (boolean, Uri) void method whose query
 * for a new picture looks for screenshot names. X.1Q6->onChange on 450, a ContentObserver
 * subclass.
 */
private val threadsScreenshotLibraryObserver: FindMethodFunc = findMethodDirect {
    findMethod {
        matcher {
            strings(THREADS_SCREENSHOT_SELECTION)
            parameters("Z", "Landroid/net/Uri;")
            returns("V")
        }
    }.filter { (it.accessFlags and DexAccessFlags.STATIC) == 0 }
        .singleOrNull()
        ?: error("expected one instance (boolean, Uri) void method querying MediaStore for screenshot names")
}

/**
 * The screenshot folder watcher's report: the one static void method taking its own detector,
 * the file's path and its sources that logs both the report line and the path-parse failure.
 * X.1uS->A01 on 450.
 */
private val threadsScreenshotFolderReport: FindMethodFunc = findMethodDirect {
    findMethod {
        matcher {
            strings(THREADS_SCREENSHOT_PATH_PARSE_FAIL, THREADS_SCREENSHOT_REPORTING)
            returns("V")
        }
    }.filter { method ->
        (method.accessFlags and DexAccessFlags.STATIC) != 0 &&
            method.paramTypes.map { it.descriptor }.let { types ->
                types.size == 3 && types[1] == "Ljava/lang/String;" && types[2] == "Ljava/util/List;"
            }
    }.singleOrNull()
        ?: error("expected one static (detector, String, List) void method reporting a screenshot file")
}

/** The photo library watcher's query for a new picture: its file name has "screenshot" in it. */
private const val THREADS_SCREENSHOT_SELECTION = "'%screenshot%'"

/** What the screenshot folder watcher's report logs as it tells Threads' screens of a screenshot. */
private const val THREADS_SCREENSHOT_REPORTING = "Reporting screenshot: %s -> %s"

/** What the same report logs when a file's name doesn't read as a screenshot's date. */
private const val THREADS_SCREENSHOT_PATH_PARSE_FAIL = "ig_android_screenshot_path_parse_fail"

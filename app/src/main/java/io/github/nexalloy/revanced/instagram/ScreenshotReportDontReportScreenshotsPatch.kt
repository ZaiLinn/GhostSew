// Adapted from SysAdminDoc/HushGram (GPL-3.0):
// patches/src/main/kotlin/app/morphe/patches/instagram/direct/screenshots/DontReportScreenshotsPatch.kt
// and extensions/instagram/src/main/java/app/hushgram/extension/instagram/direct/ScreenshotReports.java
package io.github.nexalloy.revanced.instagram

import app.morphe.extension.shared.Logger
import io.github.nexalloy.FindMethodFunc
import io.github.nexalloy.morphe.findMethodDirect
import io.github.nexalloy.morphe.parameters
import io.github.nexalloy.morphe.returns
import io.github.nexalloy.morphe.strings
import io.github.nexalloy.patch
import org.luckypray.dexkit.DexAccessFlags

/**
 * Don't report screenshots (Instagram 457.0.0.55.73).
 *
 * While it's open, Instagram looks for new screenshots one of two ways: by watching the phone's
 * media, or by scanning the screenshot folders. Either way a new one is handed to every screen
 * listening for them, and a chat with a disappearing photo or video tells the sender. HushGram
 * asked its extension first where each detector hands a screenshot on and returned early while
 * the switch was on, so no screen heard of it.
 *
 * Runtime port of both hold points, with the same discovery HushGram uses:
 *  - the media detector is the class of the method logging both `ScreenshotDetectorByContent`
 *    and `Started new screenshot session`; its one instance `(long, String, List)V` is the
 *    hand-off (verified `X.0GK9.AeO` on 457);
 *  - the folder detector's report is the one static method logging
 *    `Reporting screenshot: %s -> %s` whose parameters end with `(String, List)`
 *    (verified `X.00k0.A01` on 457).
 *
 * Both hooks fail open: with the shape missing on a build, each finder fails closed and that
 * part of the patch skips with a log line.
 */
val InstagramDontReportScreenshots = patch(
    name = "Don't report screenshots",
    description = "Stops Instagram from telling people when you take a screenshot of their " +
        "disappearing photo or video.",
    use = true,
) {
    var held = 0
    runCatching {
        ::screenshotReportContentHandOff.hookMethod { before { it.result = null } }
        held++
        Logger.printInfo { "Don't report screenshots: media detector held" }
    }.onFailure { t ->
        igWarn("Don't report screenshots: media detector not found, skipping that half", t)
    }
    runCatching {
        ::screenshotReportFolderReport.hookMethod { before { it.result = null } }
        held++
        Logger.printInfo { "Don't report screenshots: folder detector held" }
    }.onFailure { t ->
        igWarn("Don't report screenshots: folder report not found, skipping that half", t)
    }
    if (held > 0) {
        Logger.printInfo { "Don't report screenshots installed ($held/2 detectors held)" }
    }
}

private const val CONTENT_DETECTOR = "ScreenshotDetectorByContent"
private const val DETECTOR_SESSION = "Started new screenshot session"
private const val FOLDER_REPORT = "Reporting screenshot: %s -> %s"

/**
 * The media detector's hand-off: the unique instance method taking a found screenshot as
 * `(long, String, List)V` in the class of the session starter.
 */
internal val screenshotReportContentHandOff: FindMethodFunc = findMethodDirect {
    val session = findMethod { matcher { strings(CONTENT_DETECTOR, DETECTOR_SESSION) } }
        .singleOrNull()
        ?: error("found no screenshot session starter holding both \"$CONTENT_DETECTOR\" and its session line")
    val detector = session.declaredClass ?: error("screenshot session starter has no class")
    findMethod {
        searchInClass(listOf(detector))
        matcher {
            parameters("J", "Ljava/lang/String;", "Ljava/util/List;")
            returns("V")
        }
    }.filter { (it.accessFlags and DexAccessFlags.STATIC) == 0 }
        .singleOrNull()
        ?: error(
            "expected one instance (long, String, List)V screenshot hand-off in " +
                detector.descriptor,
        )
}

/**
 * The folder detector's static report: `(detector, path, list)` or `(path, list)`, the one
 * method logging [FOLDER_REPORT] with that parameter tail.
 */
internal val screenshotReportFolderReport: FindMethodFunc = findMethodDirect {
    findMethod {
        matcher { strings(FOLDER_REPORT); returns("V") }
    }.filter { method ->
        (method.accessFlags and DexAccessFlags.STATIC) != 0 &&
            method.paramTypes.map { it.descriptor }.let {
                it.size in 2..3 && it.takeLast(2) == listOf("Ljava/lang/String;", "Ljava/util/List;")
            }
    }.singleOrNull()
        ?: error("expected one static folder screenshot report logging \"$FOLDER_REPORT\"")
}

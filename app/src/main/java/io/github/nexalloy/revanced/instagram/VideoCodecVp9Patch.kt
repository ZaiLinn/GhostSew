// Adapted from SysAdminDoc/HushGram (GPL-3.0):
// patches/src/main/kotlin/app/morphe/patches/instagram/download/video/AskForVp9Patch.kt
// ("Ask for VP9 instead of AV1") and
// extensions/instagram/src/main/java/app/hushgram/extension/instagram/download/Vp9Video.java.
// The build-time patch wrapped each AV1 answer on its way into the device status map with the
// extension's hardwareAv1; the build-time patch has been rewritten as a runtime hook port, so
// both hardware-AV1 questions are answered "no" at their source instead — the decoder checks
// every AV1 answer in the status goes through. HushGram's second half (re-fetching a save whose
// manifest still comes as AV1 from Instagram's website) belongs to its download pipeline and is
// not part of this port (GPL-3.0).
package io.github.nexalloy.revanced.instagram

import app.morphe.extension.shared.Logger
import io.github.nexalloy.hookMethod
import io.github.nexalloy.morphe.findMethodDirect
import io.github.nexalloy.morphe.strings
import io.github.nexalloy.patch
import java.lang.reflect.Method
import java.lang.reflect.Modifier

/** The mime Instagram's own device status reports its AV1 decoders under (verified on 457). */
private const val IGX_AV1_MIME = "video/av01"

/** Whether the one-time claim has been logged. */
private var igxVp9ClaimLogged = false

/**
 * Tells Instagram this phone has no AV1 decoder, which takes a restart to apply.
 *
 * Instagram adds a device status to its reels, feed and story requests — hw_av1_dec,
 * 10bit_hw_av1_dec, hw_vp9_dec and the rest — built once a run, and the server picks the codec of
 * the video it serves from it. While this patch is on, both hardware AV1 answers say no: the two
 * decoder checks the answers are built from answer "no" whenever they are asked about AV1. The
 * VP9, HEVC and AVC answers are untouched, and so is anything else asking about another format.
 * Instagram doesn't always act on it: a server flag decides whether the status is sent at all,
 * and a phone answering no was still sent the same AV1-only manifests; stories can still be AV1.
 *
 * Pure switch, no runtime settings: while the patch is on, the AV1 answers are always no — the
 * extension's own "no" keeps each answer's type, and here the checks return booleans.
 *
 * The checks are found by the class's failure report ("DecoderCapabilityUtil" / "hardwareSupport
 * error", verified as direct string literals on Instagram 457.0.0.55.73) and by their shapes, not
 * by their obfuscated names, so no version guard is needed: a build where the fingerprint or the
 * shapes no longer resolve skips this patch with a log.
 */
val InstagramAskForVp9 = patch(
    name = "Ask for VP9 instead of AV1",
    description = "Tells Instagram this phone has no AV1 decoder, so its reels, feed and story " +
        "requests ask for VP9 instead. Takes an app restart to apply; a server flag can still " +
        "send AV1, and stories may still come as AV1.",
    use = false,
) {
    val reportedCheck = ::videoCodecDecoderCapabilityReport.memberOrNull
    if (reportedCheck == null) {
        Logger.printException {
            "Ask for VP9: the decoder capability check not found, installing nothing"
        }
        return@patch
    }
    val utilClass = reportedCheck.declaringClass
    // The check that answers a plain mime question, and the one that answers it for a set of
    // profile levels (the 10-bit question): both static, both answering a boolean.
    val mimeCheck = utilClass.declaredMethods.filter {
        Modifier.isStatic(it.modifiers) && it.parameterCount == 1 &&
            it.parameterTypes[0] == String::class.java && it.returnType == java.lang.Boolean.TYPE
    }.singleOrNull()?.apply { isAccessible = true }
    val profileCheck = utilClass.declaredMethods.filter {
        Modifier.isStatic(it.modifiers) && it.parameterCount == 2 &&
            it.parameterTypes[0] == String::class.java &&
            it.parameterTypes[1] == Set::class.java &&
            it.returnType == java.lang.Boolean.TYPE
    }.singleOrNull()?.apply { isAccessible = true }
    val checks = listOfNotNull(mimeCheck, profileCheck)
    if (checks.isEmpty()) {
        Logger.printException {
            "Ask for VP9: no hardware decoder checks found, installing nothing"
        }
        return@patch
    }

    checks.forEach { check: Method ->
        check.hookMethod {
            after { param ->
                try {
                    val mime = param.args.getOrNull(0) as? String
                    if (mime != IGX_AV1_MIME || param.result != true) return@after
                    param.result = false
                    if (!igxVp9ClaimLogged) {
                        igxVp9ClaimLogged = true
                        Logger.printInfo {
                            "Ask for VP9: telling Instagram this phone has no AV1 decoder"
                        }
                    }
                } catch (t: Throwable) {
                    Logger.printException({ "Ask for VP9: answering no failed, keeping Instagram's answer" }, t)
                }
            }
        }
    }

    Logger.printInfo { "Ask for VP9 installed (${checks.size} decoder checks answering no for AV1)" }
}

/**
 * A check of the phone's hardware decoders for one mime (X.097M.A01 on 457.0.0.55.73's
 * DecoderCapabilityUtil, the class the device status builds its answers from), found by the
 * failure report its exception path writes.
 */
private val videoCodecDecoderCapabilityReport = findMethodDirect {
    findMethod {
        matcher {
            strings("DecoderCapabilityUtil", "hardwareSupport error")
        }
    }.single()
}

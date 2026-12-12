// Adapted from SysAdminDoc/HushThreads (GPL-3.0):
// patches/src/main/kotlin/app/morphe/patches/threads/feed/imagequality/MaxImageQualityPatch.kt
// and extensions/threads/src/main/java/app/morphe/extension/hushthreads/feed/ImageQuality.java.
//
// HushThreads injects a call to ImageQuality.targetWidth(int) as the chooser's first instructions,
// replacing the width Threads aims at with one no photo reaches. An Xposed hook cannot inject
// between instructions, so this port hooks the same chooser (the one static
// (Integer, List, int) -> ExtendedImageUrl that measures each candidate with
// ExtendedImageUrl.getWidth/getHeight and Math.abs, verified on 450.0.0.51.78 as X.2uU.A02) at its
// entry and replaces the width argument instead. The shape rule, the tie rule and the fallback
// call (which passes the same width through) stay exactly as Threads wrote them, so a square crop
// stays square and the fallback still hands the replacement width back in.
package io.github.nexalloy.revanced.threads

import app.morphe.extension.shared.Logger
import io.github.nexalloy.hookMethod
import io.github.nexalloy.morphe.findMethodDirect
import io.github.nexalloy.patch
import java.lang.reflect.Modifier

/**
 * Loads photos at the largest size Threads has, instead of one picked for your screen.
 *
 * Fixed default: the width aimed at is [WIDEST] (HushThreads' fixed value), wider than any photo
 * Threads is sent and small enough that the chooser's own sum of it (width + width / 20) cannot
 * overflow. Avatars and video renditions are picked elsewhere and are not touched.
 */
val ThreadsMaxImageQuality = patch(
    name = "Max image quality",
    description = "Loads photos at the largest size Threads has, instead of one picked for your " +
        "screen. Photos look sharper but use more data.",
    use = false,
) {
    val chooser = ::threadsImageSizeChooser.memberOrNull
    if (chooser == null) {
        Logger.printException {
            "NexAlloy Threads max image quality: photo size chooser not found, photo sizes unchanged"
        }
        return@patch
    }
    if (!Modifier.isStatic(chooser.modifiers)) {
        Logger.printException {
            "NexAlloy Threads max image quality: photo size chooser is not static, photo sizes unchanged"
        }
        return@patch
    }

    chooser.hookMethod {
        before { param ->
            // The chooser aims a twentieth past its width parameter; one no photo reaches makes
            // the closest candidate the largest of the wanted shape. The recursive fallback hands
            // the same parameter back in, so the replacement holds for it too.
            param.args[2] = widestArgument
        }
    }

    Logger.printInfo { "NexAlloy Threads max image quality installed" }
}

/**
 * Wider than any photo Threads is sent, and small enough that Threads' own sum of it (its target
 * plus a twentieth of it) can't overflow. HushThreads' ImageQuality.WIDEST fixed value.
 */
private const val WIDEST = 1 shl 24
private val widestArgument: Any = WIDEST

/**
 * Threads' photo size chooser: the one method with its signature and measurements (verified on
 * 450.0.0.51.78). Found by kept types and calls, not by obfuscated names, so resolution failure is
 * the only guard needed.
 */
private val threadsImageSizeChooser = findMethodDirect {
    findMethod {
        matcher {
            paramTypes("java.lang.Integer", "java.util.List", "int")
            returnType("com.instagram.model.mediasize.ExtendedImageUrl")
            addInvoke("Lcom/instagram/model/mediasize/ExtendedImageUrl;->getWidth()I")
            addInvoke("Lcom/instagram/model/mediasize/ExtendedImageUrl;->getHeight()I")
            addInvoke("Ljava/lang/Math;->abs(I)I")
        }
    }.single()
}

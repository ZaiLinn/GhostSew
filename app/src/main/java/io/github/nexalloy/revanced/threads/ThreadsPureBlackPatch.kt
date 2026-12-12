// Adapted from SysAdminDoc/HushThreads (GPL-3.0):
// patches/src/main/kotlin/app/morphe/patches/threads/misc/theme/PureBlackPatch.kt
// + extensions/threads/src/main/java/app/morphe/extension/hushthreads/theme/PureBlack.java
// (runtime-hook port: the build-time patch wrapped each load of #101010 with PureBlack.argb(J)J
// and each dark-scheme constructor argument with PureBlack.color(J)J; a runtime hook cannot sit
// between two instructions, so the same values are caught at the two constructors they end up in,
// gated on being exactly Threads' gray.)
package io.github.nexalloy.revanced.threads

import app.morphe.extension.shared.Logger
import io.github.nexalloy.hookMethod
import io.github.nexalloy.patch

/**
 * Dark mode's background is pure black.
 *
 * Threads builds its Compose colors in its theme (BdsTheme). For dark mode it either takes the
 * ready dark color scheme its theme holder builds once (X.Crl's static initializer, from
 * #101010 where the light scheme has white) or, when TDS colors are off, builds the same dark
 * colors from literals in a helper (X.6PC.A00), whose background is #101010 too. Each place the
 * gray is loaded asks the build-time patch's extension first, and comes back black; the light
 * scheme's own #101010s — dark colors on light backgrounds, at other argument positions — and
 * the grays of menus and sheets stay as Threads draws them.
 *
 * Runtime translation: a hook cannot sit between an instruction that loads #101010 and the one
 * that uses it, so the value itself is caught where it arrives instead —
 *  - in the color scheme's constructor (X.Crm, whose only caller is the theme holder): the
 *    arguments at the two positions where the dark scheme passes #101010 and the light one passes
 *    white become black when they are still the gray (argument 6 → the field the theme hands the
 *    Chn as its background, argument 11 → the other background the theme copies through);
 *  - in the theme colors' constructor (X.Chn, the Compose palette the theme and its helper
 *    build): every argument that is still exactly #101010 becomes black. On 450 only the dark
 *    helper's background passes it, which is the one load the build patch wrapped; the light
 *    palette's build passes no #101010.
 * The two scheme builds are the constructor's only callers and run when the theme first composes,
 * after the patches are installed, so the rewrite happens before anything draws with the gray.
 *
 * Verified on 450.0.0.51.78 (decompiled): the dark scheme is X.Crl.A01 with #101010 at
 * constructor arguments 6 and 11 (the light X.Crl.A02 passes white there, and its own #101010s
 * at 19 and 26), and the helper X.6PC.A00 passes #101010 as the Chn's first argument. The
 * obfuscated names are why the patch carries the version guard.
 */
val ThreadsPureBlack = patch(
    name = "Pure black dark mode",
    description = "Makes Threads' dark mode truly black instead of dark gray behind your feed " +
        "and posts. It looks deeper and can save battery on OLED screens. " +
        "Threads $THREADS_SUPPORTED_VERSION.",
    use = false,
) {
    val versionName = installedVersionName
    if (versionName != THREADS_SUPPORTED_VERSION) {
        Logger.printInfo {
            "NexAlloy Threads pure black: unsupported Threads version $versionName, skipping"
        }
        return@patch
    }

    // The color scheme the theme reads: the dark build's two backgrounds become black, each only
    // while it is still Threads' gray, so the light build's white backgrounds pass untouched.
    runCatching {
        val scheme = classLoader.loadClass(THREADS_PURE_BLACK_SCHEME_CLASS)
        val constructor = scheme.declaredConstructors
            .filter { it.parameterTypes.all { type -> type == java.lang.Long.TYPE } }
            .singleOrNull()
            ?: error("$THREADS_PURE_BLACK_SCHEME_CLASS has no single all-long constructor")
        if (constructor.parameterTypes.size != THREADS_PURE_BLACK_SCHEME_COLORS) {
            error(
                "$THREADS_PURE_BLACK_SCHEME_CLASS's constructor takes ${constructor.parameterTypes.size} " +
                    "colors, not ${THREADS_PURE_BLACK_SCHEME_COLORS}",
            )
        }
        val blackened = java.util.concurrent.atomic.AtomicBoolean()
        constructor.hookMethod {
            before { param ->
                for (index in THREADS_PURE_BLACK_SCHEME_BACKGROUND_ARGUMENTS) {
                    if (param.args[index] == THREADS_PURE_BLACK_THREADS_DARK) {
                        param.args[index] = THREADS_PURE_BLACK_BLACK
                        if (blackened.compareAndSet(false, true)) {
                            Logger.printInfo { "NexAlloy Threads pure black: dark color scheme background made black" }
                        }
                    }
                }
            }
        }
        Logger.printInfo { "NexAlloy Threads pure black: dark color scheme held" }
    }.onFailure {
        Logger.printException {
            "NexAlloy Threads pure black: color scheme not found or changed shape, the dark scheme keeps Threads' gray"
        }
    }

    // The theme colors the theme and its dark-colors helper build: every color that is still
    // Threads' dark gray becomes black, which on 450 is the helper's background and nothing else.
    runCatching {
        val colors = classLoader.loadClass(THREADS_PURE_BLACK_COLORS_CLASS)
        val constructor = colors.declaredConstructors
            .filter { it.parameterTypes.all { type -> type == java.lang.Long.TYPE } }
            .singleOrNull()
            ?: error("$THREADS_PURE_BLACK_COLORS_CLASS has no single all-long constructor")
        val blackened = java.util.concurrent.atomic.AtomicBoolean()
        constructor.hookMethod {
            before { param ->
                for (index in param.args.indices) {
                    if (param.args[index] == THREADS_PURE_BLACK_THREADS_DARK) {
                        param.args[index] = THREADS_PURE_BLACK_BLACK
                        if (blackened.compareAndSet(false, true)) {
                            Logger.printInfo { "NexAlloy Threads pure black: theme palette dark gray made black" }
                        }
                    }
                }
            }
        }
        Logger.printInfo { "NexAlloy Threads pure black: theme palette held" }
    }.onFailure {
        Logger.printException {
            "NexAlloy Threads pure black: theme palette not found or changed shape, the helper's dark colors keep Threads' gray"
        }
    }
}

/** Threads version the anchors below were verified against. */
private const val THREADS_SUPPORTED_VERSION = "450.0.0.51.78"

/** The color scheme the theme reads: X.Crm on 450, built only by X.Crl's static initializer. */
private const val THREADS_PURE_BLACK_SCHEME_CLASS = "X.Crm"

/** How many colors the scheme's constructor takes on 450 (the build-time patch counted the same). */
private const val THREADS_PURE_BLACK_SCHEME_COLORS = 39

/**
 * The scheme constructor's arguments where the dark scheme passes #101010 and the light one
 * passes white: 6 (stored in A0N) and 11 (stored in A03, the theme's own background argument) on
 * 450.
 */
private val THREADS_PURE_BLACK_SCHEME_BACKGROUND_ARGUMENTS = intArrayOf(6, 11)

/** The theme colors (the Compose palette) the theme and its dark-colors helper build: X.Chn on 450. */
private const val THREADS_PURE_BLACK_COLORS_CLASS = "X.Chn"

/** Threads' dark background, #101010, as the Compose color the scheme and palette take. */
private val THREADS_PURE_BLACK_THREADS_DARK = 0xff101010L shl 32

/** Black as a Compose color: its ARGB in the top half, sRGB's color space (0) in the bottom. */
private val THREADS_PURE_BLACK_BLACK = 0xff000000L shl 32

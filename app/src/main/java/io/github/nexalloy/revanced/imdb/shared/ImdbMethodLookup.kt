// Adapted from JoFSlash/morphe-patches (GPL-3.0): patches/imdb/shared/MethodLookup.kt
package io.github.nexalloy.revanced.imdb.shared

import app.morphe.extension.shared.Logger
import de.robv.android.xposed.XC_MethodReplacement
import io.github.nexalloy.PatchExecutor
import io.github.nexalloy.hookMethod
import io.github.nexalloy.singletonOf
import java.lang.reflect.Method

/** The IMDb version the JoFSlash patches were verified against. */
internal const val IMDB_TARGET_VERSION = "9.3.7.109370600"

/**
 * The upstream patches bind to the tested target version. Fail this patch loudly (the executor
 * isolates failures, so the app's other patches still run) on any other version.
 */
internal fun PatchExecutor.checkImdbVersion() {
    val versionName = installedVersionName
    check(versionName == IMDB_TARGET_VERSION) {
        "IMDb patches are adapted for $IMDB_TARGET_VERSION only (installed: $versionName)"
    }
}

/**
 * The one method of [className] called [methodName], mirroring the build-time methodOf helper.
 * IMDb keeps its own class names (com.imdb.*), so classes load by name. Returns null (with a
 * log) when the class is missing or the name is ambiguous, so one failed lookup skips only
 * its own hook instead of the whole patch.
 */
internal fun PatchExecutor.imdbMethod(className: String, methodName: String): Method? =
    runCatching {
        val methods = classLoader.loadClass(className).declaredMethods.filter { it.name == methodName }
        check(methods.size == 1) { "expected one $className.$methodName, found ${methods.size}" }
        methods.single()
    }.getOrElse {
        Logger.printInfo({ "IMDb: $className.$methodName not found, skipping hook" }, it as? Exception)
        null
    }

/**
 * Runtime equivalent of the build-time returnEarly()/returnBoolean(false): replaces the method
 * so it returns at once. Void and object-returning methods return null (DO_NOTHING), booleans
 * return false and other primitives their zero value.
 */
internal fun Method.hookReturnEarly() {
    val replacement = when (returnType) {
        java.lang.Boolean.TYPE -> XC_MethodReplacement.returnConstant(false)
        java.lang.Integer.TYPE, java.lang.Byte.TYPE, java.lang.Short.TYPE ->
            XC_MethodReplacement.returnConstant(0)
        java.lang.Character.TYPE -> XC_MethodReplacement.returnConstant('\u0000')
        java.lang.Long.TYPE -> XC_MethodReplacement.returnConstant(0L)
        java.lang.Float.TYPE -> XC_MethodReplacement.returnConstant(0f)
        java.lang.Double.TYPE -> XC_MethodReplacement.returnConstant(0.0)
        else -> XC_MethodReplacement.DO_NOTHING // void and object returns: skip, return null
    }
    hookMethod(replacement)
}

/**
 * Runtime equivalent of the build-time returnUnit() for Kotlin suspend methods: replaces the
 * method with one returning the host's kotlin.Unit instance, so a suspend Unit method
 * completes at once and no coroutine body runs. Returning the host's Unit (loaded from the
 * host class loader) avoids a cross-classloader ClassCastException on the caller's checkcast.
 */
internal fun Method.hookReturnUnit(classLoader: ClassLoader) {
    val unit = runCatching {
        classLoader.loadClass("kotlin.Unit").singletonOf()
    }.getOrElse {
        Logger.printInfo({ "IMDb: kotlin.Unit not found, suspend Unit hook skipped" }, it as? Exception)
        return
    }
    hookMethod(XC_MethodReplacement.returnConstant(unit))
}

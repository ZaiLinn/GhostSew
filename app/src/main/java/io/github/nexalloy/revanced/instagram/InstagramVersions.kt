package io.github.nexalloy.revanced.instagram

internal const val INSTAGRAM_457 = "457.0.0.55.73"
internal const val INSTAGRAM_459 = "459.1.0.56.68"
internal val instagramVersions = setOf(INSTAGRAM_457, INSTAGRAM_459)

// 459 replaced Media's named getters with the Pando field reader. The APK scanner
// has no installed package, so identify the same class and method in its own bridge.
internal const val MEDIA_459 = "X.06ym"
internal val org.luckypray.dexkit.DexKitBridge.isInstagram459: Boolean
    get() = getClassData(MEDIA_459)?.methods?.any { it.name == "Bu7" } == true

internal val ClassLoader.isInstagram459: Boolean
    get() = runCatching { loadClass(MEDIA_459).getDeclaredMethod("Bu7", Integer.TYPE) }.isSuccess

internal fun java.lang.reflect.Method.readIgField(receiver: Any, key: String): Any? =
    if (parameterCount == 0) invoke(receiver) else invoke(receiver, key.hashCode())

internal fun Class<*>.igGetter(legacy: String): java.lang.reflect.Method =
    if (name == MEDIA_459 || name == "X.02gr") IgxReflect.method(this, "Bu7", Integer.TYPE)
    else IgxReflect.method(this, legacy)

internal fun Class<*>.imageInfoGetter(imageInfo: Class<*>, modern: Boolean): java.lang.reflect.Method {
    val reader = if (modern) IgxReflect.method(this, "Bu7", Integer.TYPE) else IgxReflect.method(this, "A3C")
    val expected = if (modern) Any::class.java else imageInfo
    if (reader.returnType != expected) throw NoSuchMethodException("$name.${reader.name} must return ${expected.name}")
    return reader
}

// Small fail-safe reflection helpers shared by the Instagram media and download ports.
// (Previously bundled inside StoryDownloadMediaSaver.kt; media saving itself now lives in
// meta/download/IgxMediaSaver.kt so every downloader shares one backend.)
package io.github.nexalloy.revanced.instagram

import java.lang.reflect.Field
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method

/** Small fail-safe reflection helpers shared by the Instagram download ports. */
internal object IgxReflect {
    fun classOrNull(loader: ClassLoader, name: String): Class<*>? =
        runCatching { Class.forName(name, false, loader) }.getOrNull()

    fun clazz(loader: ClassLoader, name: String): Class<*> =
        classOrNull(loader, name) ?: throw ClassNotFoundException(name)

    fun field(cls: Class<*>, name: String): Field =
        cls.getDeclaredField(name).apply { isAccessible = true }

    fun method(cls: Class<*>, name: String, vararg parameterTypes: Class<*>): Method =
        cls.getDeclaredMethod(name, *parameterTypes).apply { isAccessible = true }

    /** The single declared method of [cls] with the exact parameter types, or null when absent/ambiguous. */
    fun methodOrNull(cls: Class<*>, vararg parameterTypes: Class<*>): Method? =
        cls.declaredMethods.filter {
            it.parameterCount == parameterTypes.size && it.parameterTypes.contentEquals(parameterTypes)
        }.singleOrNull()?.apply { isAccessible = true }

    /** The single declared instance field of [cls] with [type], or null when absent/ambiguous. */
    fun fieldOfType(cls: Class<*>, type: Class<*>): Field? =
        cls.declaredFields.filter { !java.lang.reflect.Modifier.isStatic(it.modifiers) && it.type == type }
            .singleOrNull()?.apply { isAccessible = true }

    fun get(obj: Any?, field: Field): Any? = if (obj == null) null else runCatching { field.get(obj) }.getOrNull()

    /** Invokes [method], unwrapping [InvocationTargetException] so callers see the host's own throw. */
    fun invoke(method: Method, receiver: Any?, vararg args: Any?): Any? = try {
        method.invoke(receiver, *args)
    } catch (e: InvocationTargetException) {
        throw e.cause ?: e
    } catch (e: IllegalAccessException) {
        throw e
    }

    fun invokeOrNull(method: Method?, receiver: Any?, vararg args: Any?): Any? =
        if (method == null) null else runCatching { invoke(method, receiver, *args) }.getOrNull()

    fun invokeInt(method: Method?, receiver: Any?, vararg args: Any?): Int =
        (invokeOrNull(method, receiver, *args) as? Number)?.toInt() ?: 0
}


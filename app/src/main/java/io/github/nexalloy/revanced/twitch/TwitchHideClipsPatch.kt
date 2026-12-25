package io.github.nexalloy.revanced.twitch

import io.github.nexalloy.patch
import android.os.Bundle
import io.github.nexalloy.hookMethod
import io.github.nexalloy.common.changedFeedOrNull
import io.github.nexalloy.scopedHook
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Proxy
import java.util.Collections

internal fun wrapEnumEntriesProxy(loader: ClassLoader, iface: Class<*>, filtered: List<*>): Any =
    Proxy.newProxyInstance(loader, arrayOf(iface)) { proxy, method, values ->
        when (method.name) {
            "equals" -> {
                val other = values?.firstOrNull()
                proxy === other || filtered == other
            }
            "hashCode" -> filtered.hashCode()
            "toString" -> filtered.toString()
            else -> try {
                method.invoke(filtered, *(values ?: emptyArray()))
            } catch (error: InvocationTargetException) {
                throw error.targetException
            }
        }
    }

internal val TwitchHideClips = patch(
    "Hide Clips", "Hide native Home and profile Clips tabs while keeping direct clip links playable.",
    use = false, prewarmDexKit = false,
    supportedVersions = setOf(TWITCH_322),
) {
    val profilePager = classLoader.loadClass("qdv")
    val profileConstructor = profilePager.declaredConstructors.single { !it.isSynthetic }
    val entries = profilePager.getDeclaredField("e").apply { isAccessible = true }
    val homeProviders = listOf("o4i", "uao").map {
        classLoader.loadClass(it).getDeclaredMethod("b", Boolean::class.javaPrimitiveType)
    }
    val home = classLoader.loadClass("i3e")
    val homeConstructor = home.declaredConstructors.single { !it.isSynthetic }
    val homePager = classLoader.loadClass("h2e").declaredConstructors.single { !it.isSynthetic }
    val fragmentArguments = homePager.parameterTypes[0].getMethod("requireArguments")
    val rebuild = classLoader.loadClass("j2e").getDeclaredMethod("invoke", Any::class.java)
    val contextOwner = rebuild.declaringClass.getDeclaredField("b").apply { isAccessible = true }
    val homePage = classLoader.loadClass("tv.twitch.android.models.feed.DiscoveryFeedPage\$FeedLocationPage")
    val location = homePage.getMethod("getFeedLocation")
    val clipsLocations = listOf("Clips", "ClipsCategory").map {
        classLoader.loadClass("tv.twitch.android.models.feed.FeedLocation\$$it")
    }
    val homePages = home.getDeclaredField("J").apply { isAccessible = true }

    fun isClips(page: Any?): Boolean {
        if (!homePage.isInstance(page)) return false
        val feedLocation = location.invoke(page)
        return clipsLocations.any { it.isInstance(feedLocation) }
    }

    fun withoutClips(options: List<*>) = options.changedFeedOrNull { if (isClips(it)) null else it }

    for (provider in homeProviders) {
        homeConstructor.hookMethod(scopedHook(provider) {
            after { inner ->
                if (!isClips(outerParam.args[4])) {
                    val options = inner.result as? List<*> ?: return@after
                    val filtered = withoutClips(options) ?: return@after
                    if (filtered.isNotEmpty()) inner.result = filtered
                }
            }
        })
        homePager.hookMethod(scopedHook(provider) {
            after { inner ->
                val args = fragmentArguments.invoke(outerParam.args[0]) as? Bundle
                @Suppress("DEPRECATION")
                val requested = args?.get("DiscoveryFeedPage")
                if (!isClips(requested)) {
                    val options = inner.result as? List<*> ?: return@after
                    val filtered = withoutClips(options) ?: return@after
                    if (filtered.isNotEmpty()) inner.result = filtered
                }
            }
        })
        rebuild.hookMethod(scopedHook(provider) {
            after { inner ->
                val previous = homePages.get(contextOwner.get(outerParam.thisObject)) as? List<*>
                val options = inner.result as? List<*> ?: return@after
                if (previous?.any(::isClips) != true) {
                    val filtered = withoutClips(options) ?: return@after
                    if (filtered.isNotEmpty()) inner.result = filtered
                }
            }
        })
    }

    profileConstructor.hookMethod {
        after { param ->
            if (param.hasThrowable()) return@after
            val args = param.args[3] as? Bundle
            if (args?.getString("clipId") != null || args?.getString("contentType") == "clips_content" ||
                args?.getString("profileScope").equals("CLIPS", ignoreCase = true)
            ) return@after
            val original = entries.get(param.thisObject) as? List<*> ?: return@after
            val tabs = original.filterNot { (it as? Enum<*>)?.name.equals("CLIPS", ignoreCase = true) }
            if (tabs.isEmpty() || tabs.size == original.size) return@after
            val filtered = Collections.unmodifiableList(tabs)
            entries.set(param.thisObject, wrapEnumEntriesProxy(classLoader, entries.type, filtered))
        }
    }
}

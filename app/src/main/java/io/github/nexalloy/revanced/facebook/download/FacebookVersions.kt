package io.github.nexalloy.revanced.facebook.download

import android.content.Context
import java.lang.reflect.Method

internal const val FACEBOOK_588 = "588.0.0.42.55"
internal const val FACEBOOK_591 = "591.1.0.61.56"
internal val facebookDownloadVersions = setOf(FACEBOOK_588, FACEBOOK_591)

internal const val DOWNLOAD_ICON_NAME = "fb_ic_download_24"
private val FACEBOOK_DRAWABLE_TYPES = listOf("drawable", "drawable.3", "drawable.2", "drawable.1", "drawable.4")

internal data class FacebookMenuBindings(val icon: Int, val imageGetter: String, val sheetMenu: String)

internal fun facebookMenuBindings(version: String?): FacebookMenuBindings = when (version) {
    FACEBOOK_588 -> FacebookMenuBindings(0x7f1a02ef, "EOx", "X.0Rbr")
    FACEBOOK_591 -> FacebookMenuBindings(0x7f1a02fd, "Ehm", "X.0Rza")
    else -> error("Unsupported Facebook menu version $version")
}

/** Resolve the download icon by resource name across Redex split drawable tables before falling back. */
internal fun resolveFacebookDownloadIcon(context: Context, fallback: Int): Int {
    val resources = context.resources
    val pkg = context.packageName
    for (type in FACEBOOK_DRAWABLE_TYPES) {
        val id = resources.getIdentifier(DOWNLOAD_ICON_NAME, type, pkg)
        if (id != 0) return id
    }
    return fallback
}

/** Resolve the player manager's active-player getter and VideoPlayerParams getter by return-type shape. */
internal fun resolveReelPlayerGetters(manager: Class<*>, fallbackName: String): Pair<Method, Method> {
    val structural = manager.methods.mapNotNull { getter ->
        if (getter.parameterCount != 0) return@mapNotNull null
        val params = getter.returnType.declaredMethods.singleOrNull {
            it.parameterCount == 0 && it.returnType.name == VIDEO_PLAYER_PARAMS
        } ?: return@mapNotNull null
        getter to params
    }
    if (structural.size == 1) return structural.single()
    val active = manager.getMethod(fallbackName)
    val params = active.returnType.declaredMethods.single {
        it.parameterCount == 0 && it.returnType.name == VIDEO_PLAYER_PARAMS
    }
    return active to params
}

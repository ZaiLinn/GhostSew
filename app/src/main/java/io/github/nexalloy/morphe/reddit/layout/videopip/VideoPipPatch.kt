/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5699
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package io.github.nexalloy.morphe.reddit.layout.videopip

import android.app.Activity
import android.os.Parcel
import android.os.Parcelable
import app.morphe.extension.reddit.patches.VideoPipPatch
import io.github.nexalloy.morphe.reddit.interaction.media.mediaChromeVisibleField
import io.github.nexalloy.morphe.reddit.misc.settings.SettingsHook
import io.github.nexalloy.morphe.setExtensionIsPatchIncluded
import io.github.nexalloy.patch
import java.lang.reflect.Proxy
import java.util.WeakHashMap

/**
 * Port of Morphe's `Video picture-in-picture` patch (#5699) for LSPosed runtime.
 *
 * Runtime notes compared to APK-time patching:
 * - AndroidManifest.xml cannot be modified at runtime, so `FbpActivity` lacks
 *   `android:supportsPictureInPicture="true"` unless enabled at the system level;
 *   when `enterPictureInPictureMode` throws `IllegalStateException`, `VideoPipPatch`
 *   cleanly falls back to background audio playback if enabled.
 * - `VideoBackgroundService` is not manifest-declared, so it falls back to a runtime
 *   notification + dynamically registered pause receiver while keeping the player active.
 */
val RedditVideoPip = patch(
    name = "Video picture-in-picture",
    description = "Adds options to continue a playing full screen video in a small window or in the background when you leave the app.",
) {
    dependsOn(SettingsHook)

    val setActiveMethod = LegacyFullBleedSetActiveFingerprint.method.apply { isAccessible = true }
    val currentPageMethod = FullBleedCurrentPageFingerprint.method.apply { isAccessible = true }
    val chromeProducerField = ::fullBleedChromeProducerField.field.apply { isAccessible = true }
    val modificationCtor = ::chromeStateModificationConstructor.constructor.apply { isAccessible = true }
    val applyModificationMethod = ::chromeApplyModificationMethod.method.apply { isAccessible = true }

    val videoPageClass = VideoPageToStringFingerprint.declaredClass
    val metadataField = ::videoPageMetadataField.field.apply { isAccessible = true }
    val chromeField = ::videoPageChromeField.field.apply { isAccessible = true }
    val dimensionsField = ::videoMetadataDimensionsField.field.apply { isAccessible = true }
    val widthField = ::videoDimensionsWidthField.field.apply { isAccessible = true }
    val heightField = ::videoDimensionsHeightField.field.apply { isAccessible = true }
    val chromeVisibleField = ::mediaChromeVisibleField.field.apply { isAccessible = true }

    val legacyPostField = ::legacyVideoPagePostField.field.apply { isAccessible = true }
    val legacyNsfwField = ::legacyPostNsfwField.field.apply { isAccessible = true }

    val chromeStateClass = chromeVisibleField.declaringClass
    @Suppress("UNCHECKED_CAST")
    val chromeCreator = chromeStateClass.getDeclaredField("CREATOR")
        .apply { isAccessible = true }
        .get(null) as Parcelable.Creator<Any>
    val function1Class = classLoader.loadClass("kotlin.jvm.functions.Function1")

    // Reuse one Player adapter per FullBleedViewModel so VideoPipPatch's reference equality checks hold.
    val players = WeakHashMap<Any, VideoPipPatch.Player>()

    fun wrapChromeState(chrome: Any, videoPage: Any): VideoPipPatch.ChromeState =
        object : VideoPipPatch.ChromeState {
            override fun patch_isVisible(): Boolean = chromeVisibleField.getBoolean(chrome)

            override fun patch_isNsfw(): Boolean {
                val post = legacyPostField.get(videoPage) ?: return false
                return legacyNsfwField.get(post) == true
            }
        }

    fun wrapVideoPage(page: Any): VideoPipPatch.VideoPage =
        object : VideoPipPatch.VideoPage {
            override fun patch_getVideoMetadata(): Any? {
                val metadata = metadataField.get(page) ?: return null
                return object : VideoPipPatch.VideoMetadata {
                    override fun patch_getDimensions(): Any? {
                        val dimensions = dimensionsField.get(metadata) ?: return null
                        return object : VideoPipPatch.VideoDimensions {
                            override fun patch_getWidth(): Int = widthField.getInt(dimensions)
                            override fun patch_getHeight(): Int = heightField.getInt(dimensions)
                        }
                    }
                }
            }

            override fun patch_getChromeState(): Any? {
                val chrome = chromeField.get(page) ?: return null
                return wrapChromeState(chrome, page)
            }
        }

    fun toggleChromeModifier(): Any = Proxy.newProxyInstance(
        classLoader,
        arrayOf(function1Class),
    ) { proxy, method, args ->
        when (method.name) {
            "invoke" -> {
                val state = args?.firstOrNull() ?: return@newProxyInstance null
                if (!chromeStateClass.isInstance(state)) return@newProxyInstance state
                val parcel = Parcel.obtain()
                try {
                    (state as Parcelable).writeToParcel(parcel, 0)
                    parcel.setDataPosition(0)
                    val copy = chromeCreator.createFromParcel(parcel)
                    chromeVisibleField.setBoolean(copy, !chromeVisibleField.getBoolean(copy))
                    copy
                } finally {
                    parcel.recycle()
                }
            }
            "equals" -> proxy === args?.firstOrNull()
            "hashCode" -> System.identityHashCode(proxy)
            "toString" -> "ToggleChromeModifier"
            else -> null
        }
    }

    fun wrapPlayer(vm: Any): VideoPipPatch.Player = synchronized(players) {
        players.getOrPut(vm) {
            object : VideoPipPatch.Player {
                override fun patch_refreshActive() {
                    setActiveMethod.invoke(vm, VideoPipPatch.isAppActive())
                }

                override fun patch_getCurrentPage(): Any? {
                    val page = currentPageMethod.invoke(vm) ?: return null
                    return if (videoPageClass.isInstance(page)) wrapVideoPage(page) else page
                }

                override fun patch_toggleChrome() {
                    val producer = chromeProducerField.get(vm) ?: return
                    val modification = modificationCtor.newInstance(toggleChromeModifier())
                    applyModificationMethod.invoke(producer, modification)
                }
            }
        }
    }

    UserLeaveHintFingerprint.hookMethod {
        before {
            val activity = it.thisObject as? Activity ?: return@before
            VideoPipPatch.onUserLeaveHint(activity)
        }
    }

    PictureInPictureModeChangedFingerprint.hookMethod {
        before {
            val activity = it.thisObject as? Activity ?: return@before
            val isInPip = it.args.firstOrNull() as? Boolean ?: return@before
            VideoPipPatch.onPictureInPictureModeChanged(activity, isInPip)
        }
    }

    LegacyFullBleedSetActiveFingerprint.hookMethod {
        before {
            val vm = it.thisObject ?: return@before
            val active = it.args.firstOrNull() as? Boolean ?: return@before
            it.args[0] = VideoPipPatch.resolveActive(wrapPlayer(vm), active)
        }
    }

    VideoMediaStateConstructorFingerprint.hookMethod {
        after {
            if (it.hasThrowable()) return@after
            // Parameters: (key: L, snapshotTimestamp: J, hasCaptions: Z, playerState: L)
            VideoPipPatch.onVideoMediaState(it.args[0], it.args[3])
        }
    }

    setExtensionIsPatchIncluded(VideoPipPatch::class.java)
}

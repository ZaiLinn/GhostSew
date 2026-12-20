package io.github.nexalloy.morphe.youtube.misc.fix.backgroundaudio

import android.graphics.ImageFormat
import android.media.ImageReader
import android.media.MediaPlayer
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Surface
import android.view.SurfaceHolder
import app.morphe.extension.shared.Logger
import io.github.nexalloy.hookMethod
import io.github.nexalloy.patch
import java.util.Collections
import java.util.WeakHashMap

// YouTube serializes framework player operations on its MediaPlayerThread.
// A failed replacement must leave both original detach calls available.
internal class OutputHandoff<T : AutoCloseable> {
    private val pending = Collections.synchronizedMap(WeakHashMap<Any, T>())

    fun detach(key: Any, playingVideo: () -> Boolean, create: () -> T, attach: (T) -> Unit): Boolean {
        if (pending.containsKey(key)) return true
        if (!playingVideo()) return false
        val output = create()
        try {
            attach(output)
            pending[key] = output
        } catch (e: Exception) {
            output.close()
            throw e
        }
        return true
    }

    fun finish(key: Any) {
        pending.remove(key)?.close()
    }
}

internal val keepBackgroundAudio = patch(
    name = "Keep audio playing when hiding video",
    description = "Works around Android 15 MediaPlayer restarting when leaving picture-in-picture or locking the screen.",
) {
    if (Build.VERSION.SDK_INT != 35) return@patch
    val methods = ::frameworkVideoOutputs.dexMethodList.map { it.toMethod() }
    val owner = methods.map { it.declaringClass }.distinct().single()
    val field = owner.declaredFields.single { it.type == MediaPlayer::class.java }.apply { isAccessible = true }
    val release = methods.single { it.parameterCount == 0 }
    val outputs = listOf(Surface::class.java, SurfaceHolder::class.java).map { type ->
        methods.single { it.parameterTypes.singleOrNull() == type }
    }
    val handoff = OutputHandoff<ImageReader>()
    release.hookMethod {
        after { param -> param.thisObject?.let(handoff::finish) }
    }
    for (method in outputs) {
        method.hookMethod {
            before { param ->
                if (param.args[0] != null) return@before
                val key = param.thisObject ?: return@before
                val looper = Looper.myLooper() ?: return@before
                try {
                    val player = field.get(key) as? MediaPlayer ?: return@before
                    // On 21.45.82 the same message calls setSurface(null) then setDisplay(null).
                    // Keep a drainable video output through both calls, without retaining the UI.
                    if (handoff.detach(key, { player.isPlaying && player.videoWidth > 0 }, {
                            ImageReader.newInstance(2, 2, ImageFormat.PRIVATE, 3)
                        }, { reader ->
                            reader.setOnImageAvailableListener({
                                try {
                                    it.acquireLatestImage()?.close()
                                } catch (_: IllegalStateException) {
                                    // A queued notification raced with reattachment or release.
                                }
                            }, Handler(looper))
                            player.setSurface(reader.surface)
                            Logger.printDebug { "YouTube: retained framework video output for background audio" }
                        })) param.result = null
                } catch (e: Exception) {
                    Logger.printException({ "YouTube: failed to retain video output, using original detach" }, e)
                }
            }
            after { param ->
                if (param.args[0] != null && !param.hasThrowable()) param.thisObject?.let(handoff::finish)
            }
        }
    }
}

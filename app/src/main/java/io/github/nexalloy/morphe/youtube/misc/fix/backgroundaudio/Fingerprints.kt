package io.github.nexalloy.morphe.youtube.misc.fix.backgroundaudio

import io.github.nexalloy.morphe.findMethodListDirect

// Only the framework adapter forwards all three operations. The ExoPlayer adapter
// implements the same interface but does not call android.media.MediaPlayer.
internal val frameworkVideoOutputs = findMethodListDirect {
    val player = "Landroid/media/MediaPlayer;->"
    val surface = findMethod {
        matcher {
            addInvoke { descriptor = player + "setSurface(Landroid/view/Surface;)V" }
        }
    }.single { it.descriptor.endsWith("(Landroid/view/Surface;)V") }
    val owner = requireNotNull(surface.declaredClass)
    check(owner.fields.count { it.typeName == "android.media.MediaPlayer" } == 1)
    fun forwarder(name: String, signature: String) = owner.methods.single { method ->
        method.descriptor.endsWith(signature) &&
            method.invokes.any { it.descriptor == player + name + signature }
    }
    listOf(surface, forwarder("setDisplay", "(Landroid/view/SurfaceHolder;)V"), forwarder("release", "()V"))
}

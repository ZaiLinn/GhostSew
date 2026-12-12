// Adapted from SysAdminDoc/HushGram (GPL-3.0): patches/instagram/direct/calls/CallRecorderPatch.kt
// (record-calls bytecode patch) — translated to runtime hooks: instead of injecting the
// extension into constructor returns and rewriting the sink's superclass, the constructors
// of the engine's AudioApi proxy and CallModel are hooked after they run. The sink
// bridge resolves AudioSourceSink through the host class loader.
package io.github.nexalloy.revanced.instagram

import dalvik.system.PathClassLoader
import app.morphe.extension.shared.Logger
import de.robv.android.xposed.XposedBridge
import io.github.nexalloy.hookMethod
import io.github.nexalloy.modulePath
import io.github.nexalloy.patch
import java.lang.reflect.Constructor
import java.lang.reflect.Method
import java.util.function.Consumer

/** Instagram release the rsys call-engine bindings were verified against. */
internal const val CALL_RECORD_SUPPORTED_INSTAGRAM_VERSION = "457.0.0.55.73"

/** The call engine's audio API as Java holds it, a native proxy Instagram keeps by name. */
private const val AUDIO_API_PROXY = "com.facebook.rsys.audio.gen.AudioApi\$CProxy"

/** One state of a call, which the engine makes anew each time something about the call changes. */
private const val CALL_MODEL = "com.facebook.rsys.call.gen.CallModel"

/** What the engine hands a person's decoded sound to. */
private const val AUDIO_SOURCE_SINK = "com.facebook.rsys.audio.gen.AudioSourceSink"
private const val AUDIO_SINK_BRIDGE = "io.github.nexalloy.revanced.instagram.CallRecordAudioSink"

/**
 * Adds a record button to the Instagram call screen that saves both sides of the call as
 * an .m4a in Music/Instagram (Instagram 457.0.0.55.73 only).
 *
 * Instagram's calls run in its native call engine, which plays and records below Java,
 * so the recording taps the engine's own sinks instead: one per person on the call,
 * mixed at 48 kHz mono and encoded as AAC-LC. If the engine closes Instagram while
 * taking a recording's sinks (a crash some phones show), recording is refused for the
 * rest of the process so the next tap doesn't close it again.
 *
 * Recording calls may require everyone's consent and is regulated differently by
 * jurisdiction; use it lawfully.
 */
val InstagramCallRecorder = patch(
    name = "Record calls",
    description = "Adds a record button to the call screen that saves both sides of the call to Music/Instagram. " +
        "Recording calls may require consent and may be illegal where you live; comply with local laws. " +
        "(Instagram $CALL_RECORD_SUPPORTED_INSTAGRAM_VERSION only)",
) {
    val versionName = installedVersionName
    if (versionName != CALL_RECORD_SUPPORTED_INSTAGRAM_VERSION) {
        Logger.printInfo {
            "Record calls: unsupported Instagram version $versionName, skipping"
        }
        return@patch
    }

    val audioApiClass = runCatching { Class.forName(AUDIO_API_PROXY, false, classLoader) }
        .getOrElse {
            Logger.printException({ "Record calls: no $AUDIO_API_PROXY, installing nothing" }, it)
            return@patch
        }
    val callModelClass = runCatching { Class.forName(CALL_MODEL, false, classLoader) }
        .getOrElse {
            Logger.printException({ "Record calls: no $CALL_MODEL, installing nothing" }, it)
            return@patch
        }

    val sinkBindings = runCatching {
        CallRecordSinkBindings.resolve(classLoader, audioApiClass)
    }.getOrElse {
        XposedBridge.log("NexAlloy Instagram: recording sink binding failed: ${it.stackTraceToString()}")
        Logger.printException({ "Record calls: sink binding check failed, installing nothing" }, it)
        return@patch
    }

    // Any AudioApi$CProxy the engine makes is the call's audio API.
    runCatching {
        for (constructor in audioApiClass.declaredConstructors) {
            constructor.isAccessible = true
            constructor.hookMethod {
                after { param -> CallRecordEngine.onAudioApi(param.thisObject) }
            }
        }
    }.onFailure {
        Logger.printException({ "Record calls: audio API hook failed" }, it)
        return@patch
    }

    // Each state of a call the engine makes names the call's people.
    runCatching {
        for (constructor in callModelClass.declaredConstructors) {
            constructor.isAccessible = true
            constructor.hookMethod {
                after { param -> CallRecordEngine.onCallModel(param.thisObject) }
            }
        }
    }.onFailure {
        Logger.printException({ "Record calls: call model hook failed" }, it)
        return@patch
    }

    // The record pill goes on the call screen.
    runCatching {
        CallRecordEngine.sinkBindings = sinkBindings
        CallRecordEngine.checkCrashMark(appContext)
        appContext.registerActivityLifecycleCallbacks(CallRecordWatcher())
    }.onFailure {
        Logger.printException({ "Record calls: call screen watcher failed" }, it)
    }

    Logger.printInfo { "Record calls installed (Instagram $CALL_RECORD_SUPPORTED_INSTAGRAM_VERSION)" }
}

internal class CallRecordSinkBindings(
    val constructor: Constructor<*>,
    val add: Method,
    val remove: Method,
) {
    companion object {
        fun resolve(hostLoader: ClassLoader, audioApiClass: Class<*>): CallRecordSinkBindings {
            val sinkClass = Class.forName(AUDIO_SOURCE_SINK, false, hostLoader)
            // Load only the bridge with the host as parent. Its dependency on a
            // host superclass must resolve through the same loader as AudioApi.
            val bridgeLoader = PathClassLoader(modulePath, hostLoader)
            val bridge = Class.forName(AUDIO_SINK_BRIDGE, false, bridgeLoader).asSubclass(sinkClass)
            check(bridge.classLoader === bridgeLoader) { "Recording sink was loaded by an unexpected loader" }
            for (name in listOf("onFrame", "onEncodedPacket", "onPositionUpdate")) {
                val callback = sinkClass.declaredMethods.single { it.name == name }
                val override = bridge.getDeclaredMethod(name, *callback.parameterTypes)
                check(override.returnType == callback.returnType) { "Recording sink callback $name changed" }
            }

            val sinkArguments = arrayOf(String::class.java, Int::class.javaPrimitiveType!!, sinkClass)
            return CallRecordSinkBindings(
                bridge.getConstructor(Consumer::class.java),
                audioApiClass.getMethod("addSink", *sinkArguments),
                audioApiClass.getMethod("removeSink", *sinkArguments),
            )
        }
    }
}

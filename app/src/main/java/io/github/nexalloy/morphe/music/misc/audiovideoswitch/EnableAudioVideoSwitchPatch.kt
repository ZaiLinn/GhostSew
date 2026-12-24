package io.github.nexalloy.morphe.music.misc.audiovideoswitch

import android.content.SharedPreferences
import android.view.View
import de.robv.android.xposed.XposedHelpers
import app.morphe.extension.music.patches.AutoSongVersionPatch
import app.morphe.extension.music.patches.EnableAudioVideoSwitchPatch
import app.morphe.extension.music.patches.EnableAudioVideoSwitchPatch.QueueAccess
import app.morphe.extension.shared.Logger
import app.morphe.extension.music.shared.AudioVideoModeAccess
import io.github.nexalloy.createProxy
import io.github.nexalloy.morphe.music.interaction.crossfade.MusicAudioVideoToggleFingerprint
import io.github.nexalloy.morphe.music.interaction.crossfade.crossfadeBroadcasterField
import io.github.nexalloy.morphe.music.interaction.crossfade.crossfadeIsAudioModeMethod
import io.github.nexalloy.morphe.music.interaction.crossfade.crossfadeSetStateMethod
import io.github.nexalloy.morphe.music.interaction.crossfade.crossfadeSilentSetMethod
import io.github.nexalloy.morphe.music.interaction.crossfade.crossfadeStateGetter
import io.github.nexalloy.morphe.music.interaction.crossfade.crossfadeStateProviderField
import io.github.nexalloy.morphe.music.misc.mediasession.addSetMetadataWithSessionHook
import io.github.nexalloy.morphe.music.misc.mediasession.mediaSessionHookPatch
import io.github.nexalloy.scopedHook
import io.github.nexalloy.hookMethod
import io.github.nexalloy.morphe.music.misc.settings.PreferenceScreen
import io.github.nexalloy.morphe.music.video.information.musicVideoInformationPatch
import io.github.nexalloy.morphe.music.video.playerresponse.Hook
import io.github.nexalloy.morphe.music.video.playerresponse.PlayerResponseMethodHook
import io.github.nexalloy.morphe.music.video.playerresponse.addPlayerResponseMethodHook
import io.github.nexalloy.morphe.shared.misc.settings.preference.SwitchPreference
import io.github.nexalloy.morphe.shared.misc.settings.preference.noTitleUnsortedPreferenceCategory
import io.github.nexalloy.patch
import java.lang.ref.WeakReference
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.lang.reflect.Proxy
import java.util.concurrent.Executor

/**
 * Runtime port of the upstream "Enable audio/video switch" patch. The upstream patch generates
 * an ABI bridge class implementing the extension's [QueueAccess] interface on the host queue
 * manager, implements the host's queue lane listener interface in the extension's QueueListener,
 * and injects calls into four host entry points. This port resolves the same queue members with
 * the fingerprints of this package, captures the queue with a constructor hook, and provides the
 * bridge with reflection, so no code is generated.
 */
val enableAudioVideoSwitchPatch = patch(
    name = "Enable audio/video switch",
    description = "Adds an option to switch between the audio and the video version of a track " +
        "by redirecting videoId.",
) {
    dependsOn(
        // The switch reads the video id of the playing track, and the song version replacement
        // remembers the album of the player response.
        musicVideoInformationPatch,
        PlayerResponseMethodHook,
        mediaSessionHookPatch,
    )

    PreferenceScreen.PLAYER.addPreferences(
        noTitleUnsortedPreferenceCategory(
            SwitchPreference("morphe_music_enable_audio_video_switch", summary = true),
            SwitchPreference("morphe_music_background_audio_video_search", summary = true),
            SwitchPreference("morphe_music_background_audio_video_wifi_only", summary = true),
            SwitchPreference("morphe_music_auto_song_version", summary = true),
        )
    )

    // region Fail-closed helper.

    fun <T> hookRegion(name: String, block: () -> T): Result<T> {
        return runCatching(block).onFailure {
            Logger.printException({ "Audio/video switch hook failed: $name" }, it)
        }
    }

    // endregion

    // region Queue access bridge.

    // The queue members the bridge calls, resolved once. Every candidate is constrained by the
    // stable queue relationships of the upstream Jam patch and verified by the fingerprint tests.
    // Without the bridge only the watch deep link fallback of the extension remains, which the
    // upstream also falls back to when no queue exists. Do not hook the queue then.
    val members = hookRegion("queue abi") {
        require(::queueStorageModeMethod.method.returnType.isEnum) {
            "Audio/video switch queue mode is not an enum"
        }
        QueueMembers(
            classLoader = classLoader,
            enqueue = QueueEnqueueFingerprint.method,
            commandDefaultInstance = ::queueCommandDefaultInstanceField.field.get(null)!!,
            commandParser = ::queueCommandParser.method,
            commandRegistry = GeneratedRegistryFingerprint.method.invoke(null)!!,
            executorField = ::queueExecutorField.field,
            storageField = ::queueStorageField.field,
            itemsMethod = ::queueStorageItemsMethod.method,
            laneMethod = ::queueLaneMethod.method,
            currentIndexMethod = ::queueStorageCurrentIndexMethod.method,
            modeMethod = ::queueStorageModeMethod.method,
            localMode = ::queueLocalModeField.field.get(null)!!,
            laneMoveMethod = ::queueLaneMoveMethod.method,
            attachListenerMethod = ::queueListenerAttachMethod.method,
            removeMethod = ::queueRemoveMethod.method,
            videoIdMethod = ::queueItemVideoIdMethod.method,
            listenerInterface = ::queueLaneListenerClass.clazz,
        )
    }.getOrNull()

    // The queue manager has a single construction/capture point. The extension holds the bridge
    // weakly, so the captured queue never outlives the host's own reference.
    // Anchor (9.46.51): `Lifd;-><init>(...)V`.
    members?.let { bridge ->
        hookRegion("queue capture") {
            ::queueManagerConstructor.constructor.hookMethod {
                after { param ->
                    if (param.hasThrowable() || param.thisObject == null) return@after
                    val manager = param.thisObject ?: return@after
                    val access = manager.createProxy { reference -> MusicQueueAccess(reference, bridge) }
                    EnableAudioVideoSwitchPatch.capture(access)
                }
            }
        }
    }

    // endregion

    hookRegion("audio/video mode") {
        val provider = ::crossfadeStateProviderField.field.apply { isAccessible = true }
        val getMode = ::crossfadeStateGetter.method.apply { isAccessible = true }
        val isAudio = ::crossfadeIsAudioModeMethod.method.apply { isAccessible = true }
        val setMode = ::crossfadeSetStateMethod.method.apply { isAccessible = true }
        val broadcaster = ::crossfadeBroadcasterField.field.apply { isAccessible = true }
        val silent = runCatching { ::crossfadeSilentSetMethod.method.apply { isAccessible = true } }.getOrNull()
        val native = ::nativeAudioVideoSwitchAllowed.method.apply { isAccessible = true }
        val modes = checkNotNull(getMode.returnType.enumConstants) { "AudioVideoMode enum has no constants" }
        val audio = modes[0]
        val video = modes[1]

        val adapterKey = "nexalloyAudioVideoMode"
        fun bridge(host: Any): AudioVideoModeAccess {
            (XposedHelpers.getAdditionalInstanceField(host, adapterKey) as? AudioVideoModeAccess)?.let { return it }
            val reference = WeakReference(host)
            return object : AudioVideoModeAccess, EnableAudioVideoSwitchPatch.SwitchAccess {
                private fun hostObject() = checkNotNull(reference.get())
                private fun stateProvider() = provider.get(hostObject())
                override fun patch_canSwitchNatively() = native.invoke(hostObject()) as Boolean
                override fun patch_isAudioMode() = isAudio.invoke(null, getMode.invoke(stateProvider())) as Boolean
                override fun patch_forceAudioModeSilent() = setSilent(audio)
                override fun patch_restoreVideoModeSilent() = setSilent(video)
                override fun patch_setAudioMode() { setMode.invoke(stateProvider(), audio) }
                override fun patch_restoreVideoMode() { setMode.invoke(stateProvider(), video) }
                private fun setSilent(mode: Any) {
                    silent?.invoke(broadcaster.get(stateProvider()), mode)
                }
            }.also { XposedHelpers.setAdditionalInstanceField(host, adapterKey, it) }
        }

        MusicAudioVideoToggleFingerprint.hookMethod {
            before {
                if (EnableAudioVideoSwitchPatch.onSwitchClicked(bridge(it.thisObject))) it.result = null
            }
        }
        AudioVideoUnavailableFingerprint.hookMethod {
            before {
                if (EnableAudioVideoSwitchPatch.onSwitchUnavailable(bridge(it.thisObject))) it.result = null
            }
        }
    }

    hookRegion("background search indicator") {
        AudioVideoSwitchViewOnFinishInflateFingerprint.hookMethod {
            after {
                if (!it.hasThrowable()) EnableAudioVideoSwitchPatch.onSwitchViewInflated(it.thisObject as View)
            }
        }
        val switchView = AudioVideoSwitchViewOnFinishInflateFingerprint.declaredClass
        val setAlpha = View::class.java.getMethod("setAlpha", Float::class.javaPrimitiveType)
        AudioVideoSwitchSetAvailableFingerprint.hookMethod(scopedHook(setAlpha) {
            before {
                if (switchView.isInstance(it.thisObject) && EnableAudioVideoSwitchPatch.isSwitchAvailable(false)) {
                    it.args[0] = 1f
                }
            }
        })
    }
    addSetMetadataWithSessionHook(EnableAudioVideoSwitchPatch::setMediaSession)
    hookRegion("media transport") {
        ::audioVideoMediaTransportCallbacks.dexMethodList.forEach { method ->
            method.hookMethod { before { EnableAudioVideoSwitchPatch.onTransportCommand() } }
        }
    }

    // region Song version replacement.

    // Remembers the album being played so the song version replacement can prefer its tracks.
    // Anchor (9.46.51): the constructor of `Ljns;`, the account-scoped preferences wrapper.
    hookRegion("account preferences") {
        AccountPreferencesConstructorFingerprint.hookMethod {
            after { param ->
                if (param.hasThrowable()) return@after
                AutoSongVersionPatch.setAccountPreferences(param.thisObject as? SharedPreferences)
            }
        }
    }

    addPlayerResponseMethodHook(
        Hook.VideoIdAndPlaylistId { videoId, playlistId, playlistIndex ->
            AutoSongVersionPatch.trackPlaylist(videoId, playlistId, playlistIndex)
        }
    )

    // endregion
}

/**
 * The queue members the bridge calls, resolved once at patch time.
 */
private class QueueMembers(
    val classLoader: ClassLoader,
    val enqueue: Method,
    val commandDefaultInstance: Any,
    val commandParser: Method,
    val commandRegistry: Any,
    val executorField: Field,
    val storageField: Field,
    val itemsMethod: Method,
    val laneMethod: Method,
    val currentIndexMethod: Method,
    val modeMethod: Method,
    val localMode: Any,
    val laneMoveMethod: Method,
    val attachListenerMethod: Method,
    val removeMethod: Method,
    val videoIdMethod: Method,
    val listenerInterface: Class<*>,
)

/**
 * The queue of the host wrapped for the extension's [QueueAccess] interface, the same ABI the
 * upstream generates with patcher code. Every queue operation of the extension dispatches here,
 * so the bridge never changes what the host's own code observes.
 */
private class MusicQueueAccess(
    private val managerRef: WeakReference<Any>,
    private val members: QueueMembers,
) : QueueAccess {
    private val manager: Any get() = checkNotNull(managerRef.get())

    private val storage: Any
        get() = members.storageField.get(manager)
            ?: throw IllegalStateException("Audio/video switch queue storage is unavailable")

    override fun patch_atvEnqueue(command: ByteArray) {
        val parsed = members.commandParser.invoke(
            null, members.commandDefaultInstance, command, members.commandRegistry
        )
        members.enqueue.invoke(manager, parsed)
    }

    override fun patch_atvExecutor(): Executor? = members.executorField.get(manager) as? Executor

    override fun patch_atvCurrentIndex(): Int = members.currentIndexMethod.invoke(storage) as Int

    override fun patch_atvItems(): Array<Any?> {
        val items = members.itemsMethod.invoke(storage, 0) as? List<*> ?: return emptyArray()
        return items.toTypedArray()
    }

    override fun patch_atvVideoId(item: Any): String? = members.videoIdMethod.invoke(item) as? String

    override fun patch_atvRemove(item: Any) {
        members.removeMethod.invoke(manager, item)
    }

    override fun patch_atvMove(from: Int, to: Int) {
        members.laneMoveMethod.invoke(patch_atvPrimaryLane(), from, to)
    }

    override fun patch_atvPrimaryLane(): Any = members.laneMethod.invoke(storage, 0)!!

    /**
     * The lane the extension listens to. The extension passes its own QueueListener instance,
     * which the upstream implements with the host's listener interface; every callback of the
     * host interface only tells the extension the queue changed, which a proxy of the resolved
     * listener interface provides here.
     */
    override fun patch_atvAddListener(lane: Any, listener: Any) {
        val proxy = createQueueLaneListenerProxy(
            classLoader = members.classLoader,
            listenerInterface = members.listenerInterface,
        )
        members.attachListenerMethod.invoke(lane, proxy)
    }

    override fun patch_atvLocal(): Boolean = members.modeMethod.invoke(storage) == members.localMode
}

internal fun createQueueLaneListenerProxy(
    classLoader: ClassLoader?,
    listenerInterface: Class<*>,
    onQueueChanged: () -> Unit = AutoSongVersionPatch::onQueueChanged,
): Any = Proxy.newProxyInstance(
    classLoader,
    arrayOf(listenerInterface),
) { proxy, method, args ->
    if (method.declaringClass == Any::class.java) {
        when (method.name) {
            "equals" -> proxy === args?.firstOrNull()
            "hashCode" -> System.identityHashCode(proxy)
            "toString" -> "MusicQueueLaneListenerProxy@${Integer.toHexString(System.identityHashCode(proxy))}"
            else -> null
        }
    } else {
        onQueueChanged()
        null
    }
}

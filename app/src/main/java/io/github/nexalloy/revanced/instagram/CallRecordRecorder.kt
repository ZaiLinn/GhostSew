// Adapted from SysAdminDoc/HushGram (GPL-3.0):
// extensions/instagram/src/main/java/app/hushgram/extension/instagram/download/CallRecorder.java
// and CallAudioSink.java (call recording engine: sinks, resampling, AAC encode, MediaStore publish).
// The sink bridge calls this recorder through a platform Consumer.
package io.github.nexalloy.revanced.instagram

import io.github.nexalloy.revanced.meta.download.IgxMediaSaver
import io.github.nexalloy.revanced.meta.download.MediaKind

import android.content.ContentValues
import android.content.Context
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import android.provider.MediaStore
import app.morphe.extension.shared.Logger
import app.morphe.extension.shared.Utils
import java.io.File
import java.lang.ref.WeakReference
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import java.util.function.Consumer

/**
 * The call recording engine. The patch hands the engine's audio API and each call
 * state to [onAudioApi]/[onCallModel]; the pill starts and stops a [CallRecordRecording],
 * which adds one sink per person to the engine's addSink, mixes the frames at
 * [RATE] mono and encodes AAC into an .m4a published to MediaStore.
 */
internal object CallRecordEngine {
    /** The engine's stream type for a person's ordinary sound. */
    const val DEFAULT_STREAM = 1

    /** The file's sample rate, mono. */
    const val RATE = 48_000

    /** What a person's queue holds before it's mixed: 60 ms. */
    const val PRIME = RATE * 60 / 1000

    /** A queue past half a second runs behind the mix and is cut back to [KEEP]. */
    const val BACKLOG = RATE / 2
    const val KEEP = RATE / 10

    /** How long without a frame from anyone ends the recording. */
    const val QUIET_MS = 5_000L
    const val MIX_MS = 20L
    const val LOOK_MS = 1_000L
    const val BIT_RATE = 64_000
    const val ENCODER_WAIT_US = 10_000L

    /** A scratch file older than this is a recording the app didn't live to save. */
    const val LEFTOVER_MS = 6L * 60L * 60L * 1000L

    /**
     * A scratch file touched this recently is left alone: either another process is recording
     * into it right now, or its recording just ended and only the next launch should touch it.
     */
    const val RECENT_MS = 60_000L

    /** The sidecar file that carries a scratch recording's cross-process claim. */
    const val SCRATCH_LOCK_SUFFIX = ".lock"

    /** A mark left down while the engine takes a recording's sinks; a crash guard. */
    const val STARTING_MARK = "nexalloy-call-recorder-starting"

    /** How long after the engine takes a sink a crash still counts as the sink's. */
    const val MARK_MS = 3_000L

    /** The call engine's audio API, the latest made. Weak, so the engine goes when Instagram lets it. */
    private var engineAudio = WeakReference<Any>(null)

    /** The latest state of a call the engine made. */
    @Volatile
    private var latestModel: Any? = null

    /** The recording going on, touched on the main thread only. */
    private var recording: CallRecordRecording? = null

    /** Recording refused for this process after the last recording's start closed Instagram. */
    @Volatile
    var disabledByPreviousCrash = false
        private set

    private var main: Handler? = null
    var sinkBindings: CallRecordSinkBindings? = null

    /** Called as the call engine makes its audio API. Never throws. */
    fun onAudioApi(api: Any?) {
        if (api != null) engineAudio = WeakReference(api)
    }

    /** Called as the call engine makes each state of a call. Never throws. */
    fun onCallModel(model: Any?) {
        if (model != null) latestModel = model
    }

    /** Whether a recording is going on (the pill reads this on the main thread). */
    fun isRecording(): Boolean = recording != null

    /** The recording going on's length so far, for the pill. */
    fun recordedMs(): Long = recording?.recordedMs() ?: 0L

    private fun main(): Handler {
        var handler = main
        if (handler == null) {
            handler = Handler(Looper.getMainLooper())
            main = handler
        }
        return handler
    }

    /** Left-over start mark from a run the call engine closed: block recording for this process. */
    fun checkCrashMark(context: Context) {
        try {
            val mark = startingMark(context) ?: return
            if (mark.exists()) {
                if (mark.delete()) {
                    disabledByPreviousCrash = true
                    Logger.printInfo {
                        "Record calls: the last recording's start closed Instagram; recording is disabled until the next restart"
                    }
                } else {
                    Logger.printInfo { "Record calls: the start mark stayed behind" }
                }
            }
        } catch (t: Throwable) {
            igWarn("Record calls: crash mark check failed", t)
        }
    }

    /** Puts the mark down while [starting], and takes it away otherwise. Never throws. */
    fun markStarting(context: Context, starting: Boolean) {
        try {
            val mark = startingMark(context) ?: return
            if (starting) {
                if (!mark.exists()) mark.createNewFile()
            } else {
                if (mark.exists()) mark.delete()
            }
        } catch (t: Throwable) {
            igWarn("Record calls: start mark failed", t)
        }
    }

    private fun startingMark(context: Context): File? {
        return try {
            val folder = context.getNoBackupFilesDir() ?: return null
            File(folder, crashMarkFileName(currentProcessName(context)))
        } catch (t: Throwable) {
            null
        }
    }

    private fun currentProcessName(context: Context): String {
        val cmdline = runCatching {
            File("/proc/self/cmdline").inputStream().use { input ->
                val buffer = ByteArray(256)
                val count = input.read(buffer)
                if (count <= 0) ""
                else {
                    val end = (0 until count).firstOrNull { buffer[it].toInt() == 0 } ?: count
                    String(buffer, 0, end, Charsets.UTF_8)
                }
            }
        }.getOrDefault("").trim()
        return if (cmdline.isNotEmpty()) cmdline else context.packageName.orEmpty()
    }

    /**
     * The start mark belongs to one process: a helper process checking on startup must not
     * consume (or later write) the main call process's mark. The main process keeps the
     * original file name so marks left by an older build are still honored.
     */
    internal fun crashMarkFileName(processName: String): String {
        val colon = processName.indexOf(':')
        if (colon < 0 || colon == processName.length - 1) return STARTING_MARK
        val suffix = processName.substring(colon + 1)
            .replace(Regex("[^A-Za-z0-9._-]"), "_")
            .take(48)
        if (suffix.isEmpty()) return STARTING_MARK
        return "$STARTING_MARK.$suffix"
    }

    /** Starts or stops the recording, from the record pill on the main thread. */
    fun toggle(context: Context) {
        val current = recording
        if (current != null) {
            recording = null
            current.end(true)
        } else {
            start(context)
        }
    }

    private fun start(context: Context) {
        val app = context.applicationContext
        val api = engineAudio.get()
        val model = latestModel
        val sinks = sinkBindings
        var people: List<CallRecordPerson> = emptyList()
        var why: String? = null
        when {
            api == null -> why = "the call engine's audio isn't known"
            model == null -> why = "no call is known"
            sinks == null -> why = "no recording sink is available"
            disabledByPreviousCrash -> why = "recording is disabled for this launch"
            else -> {
                try {
                    people = people(model)
                    if (people.isEmpty()) why = "the call names nobody"
                } catch (t: Throwable) {
                    why = "the call's people couldn't be read: $t"
                }
            }
        }
        if (why != null) {
            Logger.printInfo { "Record calls: not recording: $why" }
            toast(app, "无法开始录制本次通话", "Couldn't start recording this call")
            return
        }
        val started = CallRecordRecording(app, api ?: return, people, sinks ?: return)
        recording = started
        started.begin()
    }

    /** From the recorder's thread: [ending] is over, so the pill goes back to Record. */
    internal fun over(ending: CallRecordRecording) {
        main().post {
            if (recording !== ending) return@post
            recording = null
            CallRecordPill.repaint()
        }
    }

    /** Adds anyone who joined the call after the recording started. Never throws on its own. */
    @Throws(ReflectiveOperationException::class)
    internal fun joinLate(recording: CallRecordRecording) {
        val model = latestModel ?: return
        for (person in people(model)) recording.join(person)
    }

    internal fun toast(context: Context, chinese: String, english: String) {
        val locales = context.resources.configuration.locales
        val language = if (locales.size() > 0) locales.get(0)?.language else null
        Utils.showToastShort(if (language == "zh") chinese else english)
    }

    // The engine's frames.

    /** A frame for [track], from its sink on the engine's audio thread. Never throws. */
    internal fun frame(track: CallRecordTrack, frame: Any) {
        if (track.closed) return
        try {
            val metadata = metadataCall.on(frame) ?: return
            val rate = (rateCall.on(metadata) as? Number)?.toInt() ?: return
            val channels = (channelsCall.on(metadata) as? Number)?.toInt() ?: return
            val samples = (samplesCall.on(metadata) as? Number)?.toInt() ?: return
            val total = shortsToRead(rate, channels, samples)
            if (total <= 0) {
                track.odd(rate, channels, samples)
                return
            }
            var pcm: ShortArray? = null
            if (!(mutedCall.on(metadata) as? Boolean ?: false)) {
                val data = audioDataCall.on(frame) ?: return
                pcm = shortsCall.on(data, total) as? ShortArray ?: return
            }
            track.push(rate, channels, pcm, total)
        } catch (t: Throwable) {
            track.failed(t)
        }
    }

    /**
     * How many samples a frame holds, all channels together, or 0 for one that's no
     * 10 ms frame of sound. The engine's count is per channel for a 10 ms frame of
     * more than one, and the whole buffer otherwise.
     */
    internal fun shortsToRead(rate: Int, channels: Int, samples: Int): Int {
        if (rate < 8_000 || rate > 96_000 || channels < 1 || channels > 8 || samples < 1) return 0
        val total = if (channels > 1 && samples == rate / 100) samples * channels else samples
        return if (total > rate / 10 * channels) 0 else total
    }

    /** [length] mono samples from interleaved [pcm] of [channels], as -1 to 1; silence where there's none. */
    internal fun downmix(pcm: ShortArray?, length: Int, channels: Int, into: FloatArray) {
        if (pcm == null) {
            java.util.Arrays.fill(into, 0, length, 0f)
            return
        }
        val have = pcm.size / channels
        val scale = 32768f * channels
        for (index in 0 until length) {
            if (index >= have) {
                into[index] = 0f
                continue
            }
            var sum = 0
            for (channel in 0 until channels) sum += pcm[index * channels + channel]
            into[index] = sum / scale
        }
    }

    /** A mixed sample as 16-bit, held to full scale. */
    internal fun clip(value: Float): Short {
        if (value >= 1f) return Short.MAX_VALUE
        if (value <= -1f) return (-Short.MAX_VALUE).toShort()
        return Math.round(value * Short.MAX_VALUE).toShort()
    }

    /**
     * One of the engine's frame methods, found once per concrete frame class:
     * the engine hands frames of its own proxy classes, each overriding its abstract parent.
     * Keying by the concrete class keeps alternating proxy subclasses from evicting each other
     * every 10 ms frame, and 0-arg lookups skip array copies.
     */
    internal class Call(val name: String, val parameters: Array<Class<*>>) {
        private val methods = java.util.concurrent.ConcurrentHashMap<Class<*>, Method>()

        private fun methodFor(type: Class<*>): Method {
            return methods[type] ?: topmost(type, name, *parameters).also { methods.putIfAbsent(type, it) }
        }

        @Throws(ReflectiveOperationException::class)
        fun on(target: Any): Any? = methodFor(target.javaClass).invoke(target)

        @Throws(ReflectiveOperationException::class)
        fun on(target: Any, argument: Int): Any? = methodFor(target.javaClass).invoke(target, argument)
    }

    private val metadataCall = Call("getMetadata", emptyArray())
    private val audioDataCall = Call("getAudioData", emptyArray())
    private val rateCall = Call("getSampleRate", emptyArray())
    private val channelsCall = Call("getNumberOfChannels", emptyArray())
    private val samplesCall = Call("getNumberOfSamples", emptyArray())
    private val mutedCall = Call("getIsMuted", emptyArray())
    private val shortsCall = Call("getAudioData", arrayOf(Int::class.javaPrimitiveType!!))

    /**
     * The public [name] declared highest above [type], so one lookup serves every
     * subclass of the engine's proxy classes.
     */
    @Throws(NoSuchMethodException::class)
    internal fun topmost(type: Class<*>, name: String, vararg parameters: Class<*>): Method {
        var found: Method? = null
        var at: Class<*>? = type
        while (at != null && at != Any::class.java) {
            try {
                val declared = at.getDeclaredMethod(name, *parameters)
                if (Modifier.isPublic(declared.modifiers)) found = declared
            } catch (_: NoSuchMethodException) {
                // Declared further up, or not at all.
            }
            at = at.superclass
        }
        return found ?: throw NoSuchMethodException(type.name + "." + name)
    }

    // The call's people.

    /** You, then everyone else on the call, each once; the engine's service participant isn't a person. */
    @Throws(ReflectiveOperationException::class)
    internal fun people(model: Any): List<CallRecordPerson> {
        val people = ArrayList<CallRecordPerson>()
        val seen = HashSet<String>()
        addPerson(people, seen, field(model, "selfParticipant"), true)
        val others = field(model, "remoteParticipants")
        if (others is List<*>) {
            for (participant in ArrayList(others)) {
                addPerson(people, seen, participant, false)
            }
        }
        return people
    }

    @Throws(ReflectiveOperationException::class)
    private fun addPerson(people: MutableList<CallRecordPerson>, seen: MutableSet<String>, participant: Any?, self: Boolean) {
        if (participant == null || field(participant, "isService") as? Boolean == true) return
        val id = field(participant, "userId") as? String
        if (id.isNullOrEmpty() || !seen.add(id)) return
        val name = field(participant, "username") as? String
        people.add(CallRecordPerson(id, name?.takeIf { it.isNotEmpty() }, self))
    }

    @Throws(ReflectiveOperationException::class)
    private fun field(owner: Any, name: String): Any? {
        return owner.javaClass.getField(name).get(owner)
    }

    /** A new scratch file for a recording. Leftovers from earlier runs are [recover]'s. */
    @Throws(java.io.IOException::class)
    internal fun scratch(app: Context): File {
        val folder = File(app.cacheDir, "nexalloy-calls")
        if (!folder.mkdirs() && !folder.isDirectory) throw java.io.IOException("no scratch folder")
        return File(folder, "call-${System.currentTimeMillis()}.m4a")
    }

    /**
     * Saves the recordings an earlier run left behind — a save that failed, or an app that died
     * mid-recording — into Music/Instagram, and drops the ones nothing can play. Runs off the main
     * thread at install; never throws.
     */
    fun recover(app: Context) {
        try {
            val folder = File(app.cacheDir, "nexalloy-calls")
            val saved = recoverLeftovers(folder) { leftover ->
                runCatching {
                    publish(app, leftover, null)
                    Logger.printInfo { "Record calls: saved a left-over recording of ${leftover.length()} bytes" }
                    true
                }.getOrElse { failure ->
                    igWarn("Record calls: couldn't save a left-over recording", failure)
                    false
                }
            }
            if (saved > 0) Logger.printInfo { "Record calls: recovered $saved left-over recording(s)" }
        } catch (t: Throwable) {
            igWarn("Record calls: left-over recovery failed", t)
        }
    }

    /**
     * Publishes every recording in [folder] through [publish], answering how many it saved.
     *
     * Every process installs the patch, so each one runs this: a file is claimed with an exclusive
     * lock before anything is done to it, and a file another process holds (a recorder still
     * writing it, or another recovery publishing it) is skipped. A finished file goes to the phone
     * and its scratch copy goes away, a corrupt one (no `moov` box at the top level, so nothing can
     * play it) is dropped, and one that couldn't be read or saved is kept for a later attempt until
     * it is [LEFTOVER_MS] old. [RECENT_MS] skips the newest files before the lock is even tried.
     */
    internal fun recoverLeftovers(folder: File, publish: (File) -> Boolean): Int {
        val leftovers = folder.listFiles() ?: return 0
        var saved = 0
        for (leftover in leftovers) {
            if (!leftover.isFile) continue
            if (leftover.name.endsWith(SCRATCH_LOCK_SUFFIX)) {
                // A claim whose recording is gone (published, or deleted) is only clutter.
                val recording = File(folder, leftover.name.removeSuffix(SCRATCH_LOCK_SUFFIX))
                if (!recording.isFile && System.currentTimeMillis() - leftover.lastModified() > RECENT_MS) {
                    leftover.delete()
                }
                continue
            }
            if (System.currentTimeMillis() - leftover.lastModified() < RECENT_MS) continue
            val claimed = lockForWriting(leftover) ?: continue
            try {
                // Another process may have published and deleted it between the listing and the lock.
                if (!leftover.isFile) continue
                when (mp4Check(leftover)) {
                    Mp4Check.UNREADABLE -> Logger.printInfo {
                        "Record calls: a left-over couldn't be read, keeping it"
                    }
                    Mp4Check.CORRUPT -> {
                        Logger.printInfo {
                            "Record calls: dropped a left-over of ${leftover.length()} bytes with no top-level moov"
                        }
                        leftover.delete()
                    }
                    Mp4Check.PLAYABLE -> {
                        if (runCatching { publish(leftover) }.getOrDefault(false)) {
                            leftover.delete()
                            saved++
                        } else if (System.currentTimeMillis() - leftover.lastModified() > LEFTOVER_MS) {
                            leftover.delete()
                        }
                    }
                }
            } finally {
                claimed.close()
            }
        }
        return saved
    }

    /**
     * An exclusive claim on [file], held for as long as the closer is open: a recorder holds one
     * while it writes, and a recovery holds one while it publishes. The lock lives in a sidecar
     * file, because publishing the recording opens and closes the recording itself, and closing any
     * descriptor drops this process's POSIX locks on it — a lock on the recording would be gone
     * halfway through the publish, letting a second process publish it too.
     *
     * Claims this process already holds are refused from [heldClaims] before the sidecar is opened
     * at all: a second `FileLock` request here throws `OverlappingFileLockException`, and closing
     * the descriptor that raised it releases the lock this process already held, which would let
     * another process take it while the first still believes it has it.
     *
     * Answers null when another process (or another thread here) holds the claim, which is how a
     * live recording is protected even when its bytes haven't changed for a while. A process that
     * dies releases the lock with it; the sidecar it leaves behind is reused, never mistaken for a
     * recording.
     */
    internal fun lockForWriting(file: File): java.io.Closeable? {
        val sidecar = File(file.parentFile, file.name + SCRATCH_LOCK_SUFFIX)
        val key = runCatching { sidecar.canonicalPath }.getOrDefault(sidecar.absolutePath)
        if (!heldClaims.add(key)) return null

        // A descriptor parked after an overlap this process didn't track. Closing it would release
        // the lock that caused the overlap, so it is reused — one per path, however many times the
        // overlap happens — and taking the claim through it becomes possible once that lock is gone.
        val parked = parkedClaims.remove(key)
        if (parked != null) {
            var dropDeadChannel = false
            val lock = try {
                parked.random.channel.tryLock()
            } catch (_: java.nio.channels.OverlappingFileLockException) {
                parkedClaims[key] = parked
                heldClaims.remove(key)
                return null
            } catch (_: java.nio.channels.ClosedChannelException) {
                dropDeadChannel = true
                null
            } catch (_: Throwable) {
                if (!parked.random.channel.isOpen) {
                    dropDeadChannel = true
                    null
                } else {
                    Logger.printInfo { "Record calls: this file system can't lock a scratch recording" }
                    parkedClaims[key] = parked
                    heldClaims.remove(key)
                    return java.io.Closeable { }
                }
            }
            if (!dropDeadChannel) {
                if (lock == null) {
                    parkedClaims[key] = parked
                    heldClaims.remove(key)
                    return null
                }
                if (matchesLiveSidecar(sidecar, parked.fileKey)) {
                    return ScratchLock(key, sidecar, parked.random, lock)
                }
                // The foreign lock is gone (tryLock succeeded), so closing this stale/unlinked
                // descriptor can't release another holder's lock; reopen the live sidecar below.
                runCatching { lock.release() }
                runCatching { parked.random.close() }
            }
        }

        val random = try {
            java.io.RandomAccessFile(sidecar, "rw")
        } catch (_: java.io.IOException) {
            heldClaims.remove(key)
            return null
        }
        val lock = try {
            random.channel.tryLock()
        } catch (_: java.nio.channels.OverlappingFileLockException) {
            // A lock this registry didn't know about. Closing our descriptor would release theirs
            // too, so one is parked per path for the life of the process.
            parkedClaims[key] = ParkedClaim(random, fileKeyOf(sidecar))
            heldClaims.remove(key)
            return null
        } catch (t: Throwable) {
            // A file system without locks. Publishing without a claim risks a duplicate, but
            // refusing outright would strand the recording on the phone forever.
            Logger.printInfo { "Record calls: this file system can't lock a scratch recording" }
            runCatching { random.close() }
            heldClaims.remove(key)
            return java.io.Closeable { }
        }
        if (lock == null) {
            runCatching { random.close() }
            heldClaims.remove(key)
            return null
        }
        return ScratchLock(key, sidecar, random, lock)
    }

    private fun fileKeyOf(file: File): Any? = runCatching {
        java.nio.file.Files.readAttributes(
            file.toPath(),
            java.nio.file.attribute.BasicFileAttributes::class.java,
        ).fileKey()
    }.getOrNull()

    private fun matchesLiveSidecar(sidecar: File, parkedKey: Any?): Boolean {
        if (!sidecar.exists()) return false
        val liveKey = fileKeyOf(sidecar)
        return if (parkedKey == null && liveKey == null) true else parkedKey == liveKey
    }

    private class ParkedClaim(
        val random: java.io.RandomAccessFile,
        val fileKey: Any?,
    )

    /**
     * The claims this process holds, by sidecar path. Checked before the sidecar is opened: a
     * repeated request in this process must not open (and then close) a second descriptor for it.
     */
    private val heldClaims: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()

    /**
     * Descriptors whose close would have released a lock this process doesn't own — one per path,
     * reused rather than closed. Bounded by the number of such paths, not by how often it happens.
     */
    private val parkedClaims = java.util.concurrent.ConcurrentHashMap<String, ParkedClaim>()

    /** How many descriptors are parked; a test reads it to keep parking bounded. */
    internal fun parkedClaimCount(): Int = parkedClaims.size

    /** One claim on a scratch recording; closing it lets the sidecar go with it. */
    private class ScratchLock(
        private val key: String,
        private val sidecar: File,
        private val random: java.io.RandomAccessFile,
        private val lock: java.nio.channels.FileLock,
    ) : java.io.Closeable {
        override fun close() {
            // Take the sidecar away first: a process that opens it after this only finds the
            // recording gone and stops.
            runCatching { sidecar.delete() }
            runCatching { lock.release() }
            runCatching { random.close() }
            CallRecordEngine.heldClaims.remove(key)
        }
    }

    /**
     * What [file] holds for a player: the muxer finishes an MP4 by writing a top-level `moov` box,
     * so a recording interrupted before that has none, and an index over no media or media with no
     * index is not a file a player opens. The boxes are walked by their sizes, not searched for as
     * bytes: an `mdat` payload can spell `moov` without being one, and a 64-bit size is compared
     * against the bytes left so it can't overflow into looking valid. A file that can't be read
     * answers [Mp4Check.UNREADABLE], which recovery keeps — a transient read error must never cost
     * a recording.
     */
    internal fun mp4Check(file: File): Mp4Check {
        val length = file.length()
        try {
            java.io.RandomAccessFile(file, "r").use { input ->
                var offset = 0L
                var sawMedia = false
                var sawIndex = false
                while (offset + 8 <= length) {
                    input.seek(offset)
                    var size = input.readInt().toLong() and 0xFFFFFFFFL
                    val type = String(ByteArray(4).also { input.readFully(it) }, Charsets.US_ASCII)
                    var header = 8L
                    if (size == 1L) {
                        // 64-bit size after the type; without it the header is incomplete.
                        if (length - offset < 16) return Mp4Check.CORRUPT
                        size = input.readLong()
                        header = 16
                    } else if (size == 0L) {
                        // A box that runs to the end of the file.
                        size = length - offset
                    }
                    // Compare against what's left rather than offset + size: a 64-bit size can
                    // overflow the sum and look like it fits.
                    if (size < header || size > length - offset) return Mp4Check.CORRUPT
                    val holdsBytes = size > header
                    if (type == "mdat" && holdsBytes) sawMedia = true
                    if (type == "moov" && holdsBytes) sawIndex = true
                    offset += size
                }
                // An index over no media, or media with no index, is not a recording a player opens.
                return if (sawMedia && sawIndex) Mp4Check.PLAYABLE else Mp4Check.CORRUPT
            }
        } catch (_: java.io.IOException) {
            return Mp4Check.UNREADABLE
        }
    }

    /**
     * Publishes the finished recording, answering the saved file's size. Uses MediaStore with
     * IS_PENDING on API 29+ and a plain Music/Instagram file with a media scan on API 27-28
     * (where RELATIVE_PATH and VOLUME_EXTERNAL_PRIMARY do not exist). Throws on failure so the
     * caller keeps the scratch recording instead of deleting it.
     */
    @Throws(java.io.IOException::class)
    internal fun publish(app: Context, file: File, username: String?): Long {
        // Shares the single SDK-split MediaStore/legacy publisher with every other media download.
        file.inputStream().use { input ->
            IgxMediaSaver.saveToLibrary(
                context = app,
                input = input,
                expectedBytes = file.length(),
                fileName = buildName(username),
                mimeType = "audio/mp4",
                kind = MediaKind.AUDIO,
            )
        }
        return file.length()
    }


    private fun buildName(username: String?): String {
        val who = username?.replace(Regex("[^a-zA-Z0-9_-]"), "_")?.take(40)
        return if (who.isNullOrEmpty()) {
            "IG_call_${System.currentTimeMillis()}.m4a"
        } else {
            "IG_call_${who}_${System.currentTimeMillis()}.m4a"
        }
    }
}

/** One of the call's people: the engine's stream id, a name for the file, and whether it's you. */
internal class CallRecordPerson(val id: String, val username: String?, val self: Boolean)

/** What a scratch recording holds for a player, as [CallRecordEngine.mp4Check] reads it. */
internal enum class Mp4Check { PLAYABLE, CORRUPT, UNREADABLE }

/**
 * Linear resampling to [CallRecordEngine.RATE], carried across frames: the position runs
 * in steps of the input rate over a 48 kHz grid, so no frame boundary drifts, and the last
 * sample of a frame leads into the next.
 */
internal class CallRecordResampler {
    private var rate = 0
    private var at = 0L
    private var last = 0f
    private var started = false

    /** The most samples [length] at [rate] makes. */
    internal fun most(length: Int, rate: Int): Int = (length.toLong() * CallRecordEngine.RATE / rate).toInt() + 2

    internal fun process(input: FloatArray, length: Int, rate: Int, out: FloatArray): Int {
        if (length <= 0 || rate <= 0) return 0
        if (rate != this.rate) {
            this.rate = rate
            at = 0L
            started = false
        }
        var count = 0
        val end = (length - 1).toLong() * CallRecordEngine.RATE
        while (at <= end) {
            val whole = Math.floorDiv(at, CallRecordEngine.RATE.toLong())
            val index = whole.toInt()
            val part = (at - whole * CallRecordEngine.RATE).toFloat() / CallRecordEngine.RATE
            val from = if (index < 0) (if (started) last else input[0]) else input[index]
            val to = if (index + 1 < length) input[index + 1] else input[length - 1]
            out[count++] = from + (to - from) * part
            at += rate.toLong()
        }
        at -= length.toLong() * CallRecordEngine.RATE
        last = input[length - 1]
        started = true
        return count
    }
}

/**
 * One person's frames, at [CallRecordEngine.RATE] mono, waiting for the mix. The engine's
 * thread pushes them and the recorder's takes them, so both go through this lock.
 */
internal class CallRecordTrack(val id: String, sinks: CallRecordSinkBindings) {
    val sink: Any = sinks.constructor.newInstance(Consumer<Any> { frame -> CallRecordEngine.frame(this, frame) })
    private val resampler = CallRecordResampler()
    private val queue = FloatArray(CallRecordEngine.RATE * 2)
    private var head = 0
    private var size = 0
    private var primed = false
    private var mono = FloatArray(0)
    private var made = FloatArray(0)

    @Volatile
    var frames = 0L
        private set

    @Volatile
    var heardAt = 0L
        private set

    @Volatile
    var closed = false

    private var reportedOdd = false
    private var reportedFailure = false

    @Synchronized
    fun push(rate: Int, channels: Int, pcm: ShortArray?, total: Int) {
        val length = total / channels
        if (length <= 0) return
        if (mono.size < length) mono = FloatArray(length)
        CallRecordEngine.downmix(pcm, length, channels, mono)
        val most = resampler.most(length, rate)
        if (made.size < most) made = FloatArray(most)
        val count = resampler.process(mono, length, rate, made)
        for (index in 0 until count) {
            if (size == queue.size) {
                head = (head + 1) % queue.size
                size--
            }
            queue[(head + size) % queue.size] = made[index]
            size++
        }
        frames++
        heardAt = SystemClock.elapsedRealtime()
    }

    /** Whether this person has sound ready to mix. */
    @Synchronized
    fun ready(): Boolean = primed || size >= CallRecordEngine.PRIME

    /**
     * Adds up to [length] of this person's samples into [mix]. A queue fills to
     * [CallRecordEngine.PRIME] before it's mixed, and one that runs dry leaves the
     * rest silent and fills again.
     */
    @Synchronized
    fun take(mix: FloatArray, length: Int) {
        if (!primed) {
            if (size < CallRecordEngine.PRIME) return
            primed = true
        }
        if (size > CallRecordEngine.BACKLOG) {
            val drop = size - CallRecordEngine.KEEP
            head = (head + drop) % queue.size
            size -= drop
        }
        val count = minOf(length, size)
        for (index in 0 until count) {
            mix[index] += queue[(head + index) % queue.size]
        }
        head = (head + count) % queue.size
        size -= count
        if (count < length) primed = false
    }

    internal fun odd(rate: Int, channels: Int, samples: Int) {
        if (reportedOdd) return
        reportedOdd = true
        Logger.printInfo {
            "Record calls: skipped a frame of $samples samples, $channels channels at $rate Hz"
        }
    }

    internal fun failed(failure: Throwable) {
        if (reportedFailure) return
        reportedFailure = true
        igWarn("Record calls: couldn't read a call frame", failure)
    }
}

/**
 * One recording: its people's sinks, the mix and the encoder, all on its own thread.
 */
internal class CallRecordRecording(
    private val app: Context,
    private val api: Any,
    private val people: List<CallRecordPerson>,
    private val sinks: CallRecordSinkBindings,
) {
    private val since = SystemClock.elapsedRealtime()
    private val thread = HandlerThread("GhostSew CallRecorder", Process.THREAD_PRIORITY_AUDIO)
    private val handler: Handler
    private val tracks = ArrayList<CallRecordTrack>()
    private val mix = FloatArray(CallRecordEngine.RATE / 10)
    private val pcm = ShortArray(CallRecordEngine.RATE / 10)

    @Volatile
    private var written = 0L

    private var encoder: CallRecordEncoder? = null
    private var file: File? = null
    // Held while the recording is being written, so no other process's recovery touches the file.
    private var fileLock: java.io.Closeable? = null
    private var ended = false
    private var username: String? = null
    private var markedAt = -1L

    init {
        thread.start()
        handler = Handler(thread.looper)
    }

    fun recordedMs(): Long = written * 1000L / CallRecordEngine.RATE

    fun begin() {
        handler.post(::open)
    }

    fun end(save: Boolean) {
        handler.post { close(save) }
    }

    private fun open() {
        try {
            val scratch = CallRecordEngine.scratch(app)
            file = scratch
            // Claim the scratch file before it holds audio: another process's recovery skips a
            // file it can't lock, so a quiet stretch of this call can't look like a leftover.
            fileLock = CallRecordEngine.lockForWriting(scratch)
            if (fileLock == null) {
                Logger.printInfo { "Record calls: the scratch file couldn't be locked, recording anyway" }
            }
            encoder = CallRecordEncoder(scratch)
            for (person in people) join(person)
            if (tracks.isEmpty()) throw IllegalStateException("the engine took no sink")
            Logger.printInfo { "Record calls: recording ${tracks.size} of ${people.size} people" }
            handler.postDelayed(mixing, CallRecordEngine.MIX_MS)
            handler.postDelayed(looking, CallRecordEngine.LOOK_MS)
        } catch (t: Throwable) {
            igWarn("Record calls: couldn't start recording", t)
            CallRecordEngine.toast(app, "无法开始录制本次通话", "Couldn't start recording this call")
            close(false)
        }
    }

    /** A sink for [person], unless they have one. One the engine refuses is logged and skipped. */
    internal fun join(person: CallRecordPerson) {
        for (track in tracks) if (track.id == person.id) return
        if (username == null && !person.self) username = person.username
        var track: CallRecordTrack? = null
        try {
            val newTrack = CallRecordTrack(person.id, sinks)
            track = newTrack
            CallRecordEngine.markStarting(app, true)
            markedAt = SystemClock.elapsedRealtime()
            sinks.add.invoke(api, person.id, CallRecordEngine.DEFAULT_STREAM, newTrack.sink)
            tracks.add(newTrack)
        } catch (t: Throwable) {
            track?.closed = true
            igWarn("Record calls: the engine refused a sink for ${if (person.self) "you" else "a person on the call"}", t)
        }
    }

    private val mixing = object : Runnable {
        override fun run() {
            if (ended) return
            if (markedAt >= 0L && SystemClock.elapsedRealtime() - markedAt > CallRecordEngine.MARK_MS) {
                markedAt = -1L
                CallRecordEngine.markStarting(app, false)
            }
            try {
                mixDue()
            } catch (t: Throwable) {
                igWarn("Record calls: the mix stopped", t)
                close(true)
                return
            }
            handler.postDelayed(this, CallRecordEngine.MIX_MS)
        }
    }

    /** Each person's new frames, mixed and encoded, while anyone has some. */
    private fun mixDue() {
        for (blocks in 0 until 10) {
            var anyone = false
            for (track in tracks) anyone = anyone or track.ready()
            if (!anyone) return
            val length = minOf(mix.size, (CallRecordEngine.RATE * CallRecordEngine.MIX_MS / 1000L).toInt())
            java.util.Arrays.fill(mix, 0, length, 0f)
            for (track in tracks) track.take(mix, length)
            for (index in 0 until length) pcm[index] = CallRecordEngine.clip(mix[index])
            encoder?.write(pcm, length)
            written += length
        }
    }

    private val looking = object : Runnable {
        override fun run() {
            if (ended) return
            var heard = since
            for (track in tracks) heard = maxOf(heard, track.heardAt)
            if (SystemClock.elapsedRealtime() - heard > CallRecordEngine.QUIET_MS) {
                close(true)
                return
            }
            try {
                CallRecordEngine.joinLate(this@CallRecordRecording)
            } catch (t: Throwable) {
                // The call's people couldn't be re-read; keep recording who's already joined.
            }
            handler.postDelayed(this, CallRecordEngine.LOOK_MS)
        }
    }

    /** Ends the recording: the sinks come off, the file's finished and, when [save], goes to the phone. */
    private fun close(save: Boolean) {
        if (ended) return
        ended = true
        if (markedAt >= 0L) {
            markedAt = -1L
            CallRecordEngine.markStarting(app, false)
        }
        handler.removeCallbacks(mixing)
        handler.removeCallbacks(looking)
        CallRecordEngine.over(this)
        var frames = 0L
        // Whether the scratch recording stays for the next launch's recovery to save.
        var kept = false
        for (track in tracks) {
            frames += track.frames
            track.closed = true
            try {
                sinks.remove.invoke(api, track.id, CallRecordEngine.DEFAULT_STREAM, track.sink)
            } catch (t: Throwable) {
                igWarn("Record calls: couldn't take a sink off", t)
            }
        }
        try {
            val enc = encoder
            val playable = enc != null && enc.finish()
            encoder = null
            if (!save) return
            if (frames == 0L || !playable) {
                Logger.printInfo { "Record calls: nothing to save: $frames frames" }
                CallRecordEngine.toast(app, "没有录到内容", "Nothing was recorded")
                return
            }
            val saved = file ?: return
            CallRecordEngine.publish(app, saved, username)
            Logger.printInfo {
                "Record calls: saved ${clock(recordedMs())} of the call"
            }
            CallRecordEngine.toast(app, "已保存通话录音到 Music/Instagram", "Saved the call recording to Music/Instagram")
        } catch (t: Throwable) {
            igWarn("Record calls: couldn't finish the recording", t)
            if (save) {
                kept = file?.let { it.exists() && it.length() > 0L && frames > 0L } == true
                if (kept) {
                    CallRecordEngine.toast(
                        app,
                        "无法保存通话录音，已保留，下次打开会重试保存",
                        "Couldn't save the call recording; it was kept and will be retried on the next launch",
                    )
                } else {
                    CallRecordEngine.toast(app, "无法保存通话录音", "Couldn't save the call recording")
                }
            }
        } finally {
            encoder?.abandon()
            if (!kept) file?.let { if (it.exists()) it.delete() }
            // The file is published or gone; the claim on it goes with the recording.
            runCatching { fileLock?.close() }
            fileLock = null
            thread.quitSafely()
        }
    }
}

/** A length as the call screen shows one: 1:05, or 1:02:05 past an hour. */
internal fun clock(ms: Long): String {
    val seconds = maxOf(0L, ms / 1000L)
    val hours = seconds / 3600L
    val minutes = seconds / 60L % 60L
    val rest = seconds % 60L
    return if (hours > 0) {
        String.format(Locale.ROOT, "%d:%02d:%02d", hours, minutes, rest)
    } else {
        String.format(Locale.ROOT, "%d:%02d", minutes, rest)
    }
}

/**
 * AAC-LC at [CallRecordEngine.RATE] mono into an MPEG-4 file.
 */
internal class CallRecordEncoder(file: File) {
    private val codec: MediaCodec
    private val muxer: MediaMuxer
    private val info = MediaCodec.BufferInfo()
    private var track = -1
    private var muxing = false
    private var wrote = false
    private var samples = 0L

    init {
        val format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, CallRecordEngine.RATE, 1).apply {
            setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            setInteger(MediaFormat.KEY_BIT_RATE, CallRecordEngine.BIT_RATE)
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, CallRecordEngine.RATE / 10 * 2)
        }
        val made = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
        val into: MediaMuxer
        try {
            made.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            made.start()
            into = MediaMuxer(file.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        } catch (failure: Exception) {
            made.release()
            throw failure
        }
        codec = made
        muxer = into
    }

    fun write(pcm: ShortArray, length: Int) {
        var offset = 0
        var waits = 0
        while (offset < length) {
            val index = codec.dequeueInputBuffer(CallRecordEngine.ENCODER_WAIT_US)
            if (index < 0) {
                drain(false)
                if (++waits > 50) throw IllegalStateException("the encoder took no sound for half a second")
                continue
            }
            val buffer = codec.getInputBuffer(index)
                ?: throw IllegalStateException("the encoder gave no input buffer")
            buffer.clear()
            buffer.order(ByteOrder.nativeOrder())
            val count = minOf(length - offset, buffer.remaining() / 2)
            if (count <= 0) throw IllegalStateException("the encoder's input buffer holds no sample")
            buffer.asShortBuffer().put(pcm, offset, count)
            codec.queueInputBuffer(index, 0, count * 2, samples * 1_000_000L / CallRecordEngine.RATE, 0)
            samples += count
            offset += count
            drain(false)
        }
    }

    private fun drain(end: Boolean) {
        var idle = 0
        while (true) {
            val index = codec.dequeueOutputBuffer(info, if (end) CallRecordEngine.ENCODER_WAIT_US else 0L)
            if (index == MediaCodec.INFO_TRY_AGAIN_LATER) {
                if (!end || ++idle > 100) return
                continue
            }
            if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                if (muxing) throw IllegalStateException("the encoder changed its format twice")
                track = muxer.addTrack(codec.outputFormat)
                muxer.start()
                muxing = true
                continue
            }
            if (index < 0) {
                if (++idle > 100) return
                continue
            }
            val out = codec.getOutputBuffer(index)
            val config = info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0
            if (!config && info.size > 0 && muxing && out != null) {
                out.position(info.offset)
                out.limit(info.offset + info.size)
                muxer.writeSampleData(track, out, info)
                wrote = true
            }
            codec.releaseOutputBuffer(index, false)
            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
        }
    }

    /** Ends the stream and the file. Whether the file holds any sound to play. */
    fun finish(): Boolean {
        try {
            var index = -1
            var tries = 0
            while (index < 0 && tries < 50) {
                index = codec.dequeueInputBuffer(CallRecordEngine.ENCODER_WAIT_US)
                if (index < 0) drain(false)
                tries++
            }
            if (index >= 0) {
                codec.queueInputBuffer(index, 0, 0, samples * 1_000_000L / CallRecordEngine.RATE, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                drain(true)
            }
        } catch (t: IllegalStateException) {
            igWarn("Record calls: the encoder didn't finish", t)
        }
        stopCodec()
        var finished = false
        try {
            if (muxing && wrote) {
                muxer.stop()
                finished = true
            }
        } catch (t: IllegalStateException) {
            igWarn("Record calls: the file didn't finish", t)
        } finally {
            muxer.release()
        }
        return finished
    }

    fun abandon() {
        stopCodec()
        muxer.release()
    }

    private fun stopCodec() {
        try {
            codec.stop()
        } catch (_: IllegalStateException) {
            // Released or failed already; release() below is what frees it.
        }
        codec.release()
    }
}

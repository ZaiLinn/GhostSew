package io.github.nexalloy.revanced.twitch

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** Keep only the fields needed to render chat, not complete third-party profile responses. */
internal class EmoteSetCache(
    cache: File,
    private val request: (EmoteProvider, String) -> Map<String, ChatEmote> = EmoteProvider::fetch,
) {
    private val directory = File(cache, "nexalloy-emote-sets-v3")
    private val ttl = TimeUnit.MINUTES.toMillis(30)

    private val maxAge = TimeUnit.DAYS.toMillis(1)

    fun obtain(
        provider: EmoteProvider,
        room: String,
        onStale: (Map<String, ChatEmote>) -> Unit = {},
    ): Map<String, ChatEmote> {
        require(room.length <= 20 && room.all { it in '0'..'9' })
        val file = File(directory, "${provider.name}-$room")
        val age = System.currentTimeMillis() - file.lastModified()
        if (file.isFile && age in 0 until maxAge) {
            runCatching {
                DataInputStream(file.inputStream().buffered()).use { data ->
                    val count = data.readInt()
                    require(count in 0..20000)
                    buildMap {
                        repeat(count) {
                            val name = data.readUTF()
                            put(name, ChatEmote(
                                data.readUTF(), data.readUTF(), data.readUTF(), name,
                                data.readUTF().ifEmpty { null }, data.readUTF().ifEmpty { null }, room.isEmpty(),
                                data.readFloat().also { require(it in 0.25f..4f) }, data.readBoolean(),
                            ))
                        }
                    }
                }
            }.getOrNull()?.let {
                if (age < ttl) return it
                onStale(it)
            }
        }
        val entries = request(provider, room)
        runCatching {
            directory.mkdirs()
            val temporary = File.createTempFile("set", ".tmp", directory)
            try {
                DataOutputStream(temporary.outputStream().buffered()).use { data ->
                    data.writeInt(entries.size)
                    for ((name, item) in entries) {
                        data.writeUTF(name)
                        data.writeUTF(item.id)
                        data.writeUTF(item.still)
                        data.writeUTF(item.animated)
                        data.writeUTF(item.originalName.orEmpty())
                        data.writeUTF(item.owner.orEmpty())
                        data.writeFloat(item.aspect)
                        data.writeBoolean(item.zeroWidth)
                    }
                }
                try {
                    Files.move(temporary.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
                } catch (_: AtomicMoveNotSupportedException) {
                    Files.move(temporary.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
                }
            } finally {
                temporary.delete()
            }
            val expiry = System.currentTimeMillis() - maxAge
            directory.listFiles()?.filterNot { it.name.endsWith(".tmp") }?.sortedByDescending { it.lastModified() }
                ?.forEachIndexed { i, entry -> if (i >= 36 || entry.lastModified() < expiry) entry.delete() }
        }
        return entries
    }
}

internal class RecentEmoteStore(
    private val file: File,
    private val async: Boolean = true,
) {
    private val writer by lazy {
        Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "nexalloy-recent-emotes").apply { isDaemon = true }
        }
    }

    fun load(): List<ChatEmote> {
        if (!file.isFile) return emptyList()
        return runCatching {
            DataInputStream(file.inputStream().buffered()).use { data ->
                val count = data.readInt()
                require(count >= 0 && count <= file.length() / 18)
                List(count) {
                    val name = data.readUTF()
                    ChatEmote(
                        id = data.readUTF(),
                        still = data.readUTF(),
                        animated = data.readUTF(),
                        name = name,
                        originalName = data.readUTF().ifEmpty { null },
                        owner = data.readUTF().ifEmpty { null },
                        global = data.readBoolean(),
                        aspect = data.readFloat().also { require(it in 0.25f..4f) },
                        zeroWidth = data.readBoolean(),
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    fun save(items: List<ChatEmote>) {
        val snapshot = items.toList()
        val task = Runnable { write(snapshot) }
        if (async) writer.execute(task) else task.run()
    }

    private fun write(items: List<ChatEmote>) {
        runCatching {
            val dir = file.parentFile ?: return
            dir.mkdirs()
            val temporary = File.createTempFile("recent", ".tmp", dir)
            try {
                DataOutputStream(temporary.outputStream().buffered()).use { data ->
                    data.writeInt(items.size)
                    for (item in items) {
                        data.writeUTF(item.name)
                        data.writeUTF(item.id)
                        data.writeUTF(item.still)
                        data.writeUTF(item.animated)
                        data.writeUTF(item.originalName.orEmpty())
                        data.writeUTF(item.owner.orEmpty())
                        data.writeBoolean(item.global)
                        data.writeFloat(item.ratio)
                        data.writeBoolean(item.zeroWidth)
                    }
                }
                try {
                    Files.move(temporary.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
                } catch (_: AtomicMoveNotSupportedException) {
                    Files.move(temporary.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
                }
            } finally {
                temporary.delete()
            }
        }
    }
}

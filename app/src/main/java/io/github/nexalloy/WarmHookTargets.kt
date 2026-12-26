package io.github.nexalloy

import org.luckypray.dexkit.wrap.DexClass
import org.luckypray.dexkit.wrap.DexField
import org.luckypray.dexkit.wrap.DexMethod
import java.lang.reflect.Member
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * One startup, one host loader. Only resolve descriptors already validated by
 * the cache revision check. Never run a finder, initialize a host class or install a
 * hook here. The patch thread still checks fingerprint contracts and hookability.
 */
internal class WarmHookTargets(private val loader: ClassLoader) {
    private val methods = ConcurrentHashMap<String, DexMethod>()
    private val fields = ConcurrentHashMap<String, DexField>()
    private val members = ConcurrentHashMap<Any, Member>()
    private val classes = ConcurrentHashMap<String, Class<*>>()
    val used = AtomicInteger()

    fun method(raw: String) = methods[raw] ?: DexMethod(raw)
    fun field(raw: String) = fields[raw] ?: DexField(raw)
    fun clazz(typeName: String): Class<*>? = classes[typeName]?.also { used.incrementAndGet() }

    // Hand off each mutable AccessibleObject once, with no wait on an in-flight lookup.
    fun take(target: Any): Member? = members.remove(target)?.also { used.incrementAndGet() }

    fun prepare(keys: Collection<String>, active: () -> Boolean, read: (String) -> String?) {
        val remaining = AtomicInteger(MAX_TARGETS)
        for (key in keys) {
            if (remaining.get() <= 0 || !active()) break
            prepareKey(key, remaining, active, read)
        }
    }

    fun prepareParallel(
        keys: List<String>,
        concurrency: Int,
        active: () -> Boolean,
        read: (String) -> String?,
    ) {
        val workers = concurrency.coerceIn(1, 2)
        if (workers == 1 || keys.size < 64) {
            Thread({ prepare(keys, active, read) }, "GhostSew-WarmTargets").apply {
                isDaemon = true
                start()
            }
            return
        }
        val cursor = AtomicInteger(0)
        val remaining = AtomicInteger(MAX_TARGETS)
        for (i in 0 until workers) {
            Thread({
                while (remaining.get() > 0 && active()) {
                    val idx = cursor.getAndIncrement()
                    if (idx >= keys.size) break
                    prepareKey(keys[idx], remaining, active, read)
                }
            }, "GhostSew-WarmTargets-$i").apply {
                isDaemon = true
                start()
            }
        }
    }

    private fun prepareKey(
        key: String,
        remaining: AtomicInteger,
        active: () -> Boolean,
        read: (String) -> String?,
    ) {
        val kind = when {
            key.startsWith("dkcb::m:s:user:") -> KIND_METHOD
            key.startsWith("dkcb::f:s:user:") -> KIND_FIELD
            key.startsWith("dkcb::c:s:user:") -> KIND_CLASS
            key.startsWith("dkcb::m:l:user:") -> KIND_METHOD_LIST
            key.startsWith("dkcb::f:l:user:") -> KIND_FIELD_LIST
            else -> return
        }
        val raw = read(key) ?: return
        if (raw.isEmpty()) return
        when (kind) {
            KIND_METHOD -> resolveSingleMethod(raw, remaining)
            KIND_FIELD -> resolveSingleField(raw, remaining)
            KIND_CLASS -> resolveSingleClass(raw, remaining)
            KIND_METHOD_LIST -> {
                for (item in raw.split('|')) {
                    if (remaining.get() <= 0 || !active()) break
                    if (item.isNotEmpty()) resolveSingleMethod(item, remaining)
                }
            }
            KIND_FIELD_LIST -> {
                for (item in raw.split('|')) {
                    if (remaining.get() <= 0 || !active()) break
                    if (item.isNotEmpty()) resolveSingleField(item, remaining)
                }
            }
        }
    }

    private fun resolveSingleMethod(raw: String, remaining: AtomicInteger) {
        if (remaining.decrementAndGet() < 0) return
        try {
            val dex = DexMethod(raw)
            if (methods.putIfAbsent(raw, dex) != null) return
            when {
                dex.isMethod -> members[dex] = dex.resolveMethod(loader)
                dex.isConstructor -> members[dex] = dex.resolveConstructor(loader)
            }
        } catch (_: Exception) {
            // Let the regular on-demand path handle missing targets and report failures.
        } catch (_: LinkageError) {
            // Includes malformed DexKit descriptors and unavailable host dependencies.
        }
    }

    private fun resolveSingleField(raw: String, remaining: AtomicInteger) {
        if (remaining.decrementAndGet() < 0) return
        try {
            val dex = DexField(raw)
            if (fields.putIfAbsent(raw, dex) == null) members[dex] = dex.resolveField(loader)
        } catch (_: Exception) {
        } catch (_: LinkageError) {
        }
    }

    private fun resolveSingleClass(raw: String, remaining: AtomicInteger) {
        if (remaining.decrementAndGet() < 0) return
        try {
            val dex = DexClass(raw)
            val key = dex.typeName
            if (!classes.containsKey(key)) {
                classes.putIfAbsent(key, dex.getInstance(loader))
            }
        } catch (_: Exception) {
        } catch (_: LinkageError) {
        }
    }

    companion object {
        private const val MAX_TARGETS = 1800
        private const val KIND_METHOD = 1
        private const val KIND_FIELD = 2
        private const val KIND_CLASS = 3
        private const val KIND_METHOD_LIST = 4
        private const val KIND_FIELD_LIST = 5
    }
}

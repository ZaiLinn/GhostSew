package io.github.nexalloy

import org.luckypray.dexkit.wrap.DexField
import org.luckypray.dexkit.wrap.DexMethod
import java.lang.reflect.Member
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * One startup, one host loader. Only resolve single descriptors already validated by
 * the cache revision check. Never run a finder, initialize a host class or install a
 * hook here. The patch thread still checks fingerprint contracts and hookability.
 */
internal class WarmHookTargets(private val loader: ClassLoader) {
    private val methods = ConcurrentHashMap<String, DexMethod>()
    private val fields = ConcurrentHashMap<String, DexField>()
    private val members = ConcurrentHashMap<Any, Member>()
    val used = AtomicInteger()

    fun method(raw: String) = methods[raw] ?: DexMethod(raw)
    fun field(raw: String) = fields[raw] ?: DexField(raw)

    // Hand off each mutable AccessibleObject once, with no wait on an in-flight lookup.
    fun take(target: Any): Member? = members.remove(target)?.also { used.incrementAndGet() }

    fun prepare(keys: Collection<String>, active: () -> Boolean, read: (String) -> String?) {
        var remaining = 900
        for (key in keys) {
            if (remaining == 0 || !active()) break
            val method = key.startsWith("dkcb::m:s:user:")
            if (!method && !key.startsWith("dkcb::f:s:user:")) continue
            val raw = read(key) ?: continue
            remaining--
            try {
                if (method) {
                    val dex = DexMethod(raw)
                    if (methods.putIfAbsent(raw, dex) != null) continue
                    when {
                        dex.isMethod -> members[dex] = dex.resolveMethod(loader)
                        dex.isConstructor -> members[dex] = dex.resolveConstructor(loader)
                    }
                } else {
                    val dex = DexField(raw)
                    if (fields.putIfAbsent(raw, dex) == null) members[dex] = dex.resolveField(loader)
                }
            } catch (_: Exception) {
                // Let the regular on-demand path handle missing targets and report failures.
            } catch (_: LinkageError) {
                // Includes malformed DexKit descriptors and unavailable host dependencies.
            }
        }
    }
}

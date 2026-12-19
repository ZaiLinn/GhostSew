package io.github.nexalloy.common

import java.lang.ref.WeakReference
import java.util.WeakHashMap

/** Keep adapter identity stable without letting the value retain the weak key. */
internal class WeakHostAdapters<T : Any>(private val create: (WeakReference<Any>) -> T) {
    private val adapters = WeakHashMap<Any, T>()

    @Synchronized
    operator fun get(host: Any): T =
        adapters.getOrPut(host) { create(WeakReference(host)) }
}

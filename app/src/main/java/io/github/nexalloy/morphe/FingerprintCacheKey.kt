package io.github.nexalloy.morphe

import kotlin.jvm.internal.CallableReference
import kotlin.jvm.internal.ClassBasedDeclarationContainer
import kotlin.reflect.KProperty0

// Increment when persisted query identities or their encoding change.
internal const val FINGERPRINT_CACHE_SCHEMA = 5

/** Shared by registration, prefetch and on-demand resolution. */
internal val Fingerprint.cacheKey: String
    get() {
        check(!javaClass.isAnonymousClass) { "Anonymous Fingerprint has no cache key" }
        return "fingerprint:${javaClass.name}"
    }

/** The argument must identify all variable parts of this query within its class. */
internal interface ParameterizedFingerprintKey {
    val cacheArgument: String
}

// A class name identifies a singleton, but cannot distinguish instances created
// by a factory. Unknown dynamic queries use only the per-bridge query cache.
internal val Fingerprint.persistentKey: String?
    get() = when {
        this is ParameterizedFingerprintKey -> "parameterized:${javaClass.name}#$cacheArgument"
        javaClass.isAnonymousClass -> null
        FingerprintRegistry.isRegistered(this) -> cacheKey
        else -> null
    }

/** Include the declaring JVM class (including the file facade for top-level properties).
 * CallableReference exposes it through the stdlib, without requiring kotlin-reflect.
 */
internal val KProperty0<*>.cacheKey: String
    get() {
        val owner = (this as? CallableReference)?.owner as? ClassBasedDeclarationContainer
            ?: error("Finder $name has no declaring JVM class")
        return "finder:${owner.jClass.name}#$name"
    }

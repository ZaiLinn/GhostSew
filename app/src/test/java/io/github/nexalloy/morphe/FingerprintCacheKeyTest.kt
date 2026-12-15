package io.github.nexalloy.morphe

import io.github.nexalloy.morphe.reddit.interaction.redgifs.DownloadVideoFingerprint as RedgifsDownload
import io.github.nexalloy.morphe.reddit.misc.downloadlocation.DownloadVideoFingerprint as LocationDownload
import io.github.nexalloy.morphe.cachefixture.first.duplicateFinder as firstFinder
import io.github.nexalloy.morphe.cachefixture.second.duplicateFinder as secondFinder
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertSame
import kotlin.test.assertFalse

class FingerprintCacheKeyTest {
    private class ParameterizedFingerprint(name: String) : Fingerprint(name = name)

    private object FirstOwner {
        val duplicateFinder: Nothing get() = error("Key generation must not evaluate the finder")
    }

    private object SecondOwner {
        val duplicateFinder: Nothing get() = error("Key generation must not evaluate the finder")
    }

    @Test
    fun `same named Reddit fingerprints coexist in registry and cache`() {
        assertEquals(RedgifsDownload.javaClass.simpleName, LocationDownload.javaClass.simpleName)
        assertNotEquals(RedgifsDownload.cacheKey, LocationDownload.cacheKey)

        // Re-registering either object must never remove or replace the other.
        repeat(2) {
            FingerprintRegistry.register(LocationDownload)
            FingerprintRegistry.register(RedgifsDownload)
        }
        val registered = FingerprintRegistry.all.associateBy { it.cacheKey }
        assertSame(RedgifsDownload, registered[RedgifsDownload.cacheKey])
        assertSame(LocationDownload, registered[LocationDownload.cacheKey])

        val cached = mutableMapOf(RedgifsDownload.cacheKey to "redgifs method")
        cached[LocationDownload.cacheKey] = "location method"
        assertEquals("redgifs method", cached[RedgifsDownload.cacheKey])
        assertEquals("location method", cached[LocationDownload.cacheKey])
    }

    @Test
    fun `top level finders include file owner even when facade names match`() {
        assertEquals((::firstFinder).name, (::secondFinder).name)
        assertNotEquals((::firstFinder).cacheKey, (::secondFinder).cacheKey)
        assertEquals((::firstFinder).cacheKey, (::firstFinder).cacheKey)
    }

    @Test
    fun `member finders include declaring owner without evaluating property`() {
        assertNotEquals(FirstOwner::duplicateFinder.cacheKey, SecondOwner::duplicateFinder.cacheKey)
        assertNotEquals(FirstOwner::duplicateFinder.cacheKey, (::firstFinder).cacheKey)
    }

    @Test
    fun `parameterized query instances are not registered under a shared class name`() {
        val queries = listOf(
            Fingerprint(name = "first"), Fingerprint(name = "second"),
            ParameterizedFingerprint("first"), ParameterizedFingerprint("second")
        )
        queries.forEach { assertEquals(null, it.persistentKey) }
        assertEquals(RedgifsDownload.cacheKey, RedgifsDownload.persistentKey)
        assertFalse(FingerprintRegistry.all.any { registered -> queries.any { it === registered } })
    }
}

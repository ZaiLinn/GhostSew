package io.github.nexalloy.morphe.youtube.layout.captions.core

import kotlin.jvm.internal.Intrinsics
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class CaptionTrackCaptureProxyTest {

    internal interface FakeNativeCaptionCallback {
        fun onSuccess(request: Any?, result: Any?)
        fun onFailure(request: Any?, error: Exception?)
        fun onOther(singleArg: Any?)
    }

    @Test
    fun `native caption callback proxy handles Object methods without invoking callbacks`() {
        val results = mutableListOf<Any?>()
        val errors = mutableListOf<Exception?>()
        val proxy = createNativeCaptionCallbackProxy(
            callbackInterface = FakeNativeCaptionCallback::class.java,
            onResult = { results.add(it) },
            onError = { errors.add(it) },
        )
        val other = createNativeCaptionCallbackProxy(
            callbackInterface = FakeNativeCaptionCallback::class.java,
            onResult = { results.add(it) },
            onError = { errors.add(it) },
        )

        assertTrue(proxy.equals(proxy))
        assertTrue(Intrinsics.areEqual(proxy, proxy))
        assertFalse(proxy.equals(other))
        assertFalse(proxy.equals(Any()))
        assertFalse(proxy.equals(null))
        assertEquals(System.identityHashCode(proxy), proxy.hashCode())
        val text = proxy.toString()
        assertNotNull(text)
        assertTrue(text.isNotEmpty())
        assertTrue(results.isEmpty())
        assertTrue(errors.isEmpty())
    }

    @Test
    fun `native caption callback proxy dispatches result and error callbacks`() {
        val results = mutableListOf<Any?>()
        val errors = mutableListOf<Exception?>()
        val proxy = createNativeCaptionCallbackProxy(
            callbackInterface = FakeNativeCaptionCallback::class.java,
            onResult = { results.add(it) },
            onError = { errors.add(it) },
        ) as FakeNativeCaptionCallback

        val payload = Any()
        proxy.onSuccess("request", payload)
        assertEquals(1, results.size)
        assertSame(payload, results.single())
        assertTrue(errors.isEmpty())

        val error = IllegalStateException("caption fetch failed")
        proxy.onFailure("request", error)
        assertEquals(1, errors.size)
        assertSame(error, errors.single())
        assertEquals(1, results.size)

        proxy.onOther("ignored")
        assertEquals(1, results.size)
        assertEquals(1, errors.size)
    }
}

package io.github.nexalloy.morphe.music.misc.audiovideoswitch

import kotlin.jvm.internal.Intrinsics
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class EnableAudioVideoSwitchProxyTest {

    internal interface FakeQueueLaneListener {
        fun onQueueUpdated()
        fun onItemMoved(from: Int, to: Int)
    }

    @Test
    fun `queue lane listener proxy handles Object methods without triggering callback`() {
        var callbackCount = 0
        val proxy = createQueueLaneListenerProxy(
            classLoader = FakeQueueLaneListener::class.java.classLoader,
            listenerInterface = FakeQueueLaneListener::class.java,
            onQueueChanged = { callbackCount++ },
        )
        val other = createQueueLaneListenerProxy(
            classLoader = FakeQueueLaneListener::class.java.classLoader,
            listenerInterface = FakeQueueLaneListener::class.java,
            onQueueChanged = { callbackCount++ },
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
        assertEquals(0, callbackCount)
    }

    @Test
    fun `queue lane listener proxy invokes callback for listener methods`() {
        var callbackCount = 0
        val proxy = createQueueLaneListenerProxy(
            classLoader = FakeQueueLaneListener::class.java.classLoader,
            listenerInterface = FakeQueueLaneListener::class.java,
            onQueueChanged = { callbackCount++ },
        ) as FakeQueueLaneListener

        proxy.onQueueUpdated()
        assertEquals(1, callbackCount)

        proxy.onItemMoved(0, 2)
        assertEquals(2, callbackCount)
    }
}

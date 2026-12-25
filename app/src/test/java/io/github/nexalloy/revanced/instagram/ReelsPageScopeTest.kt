package io.github.nexalloy.revanced.instagram

import java.lang.reflect.Method
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The Reels page filters hang a scoped hook on the viewer's network callback: only that call opens
 * the scope, and the page fetchers it calls answer inside it with the list to filter. Registering
 * the two the other way round leaves every fetcher an entry point of its own and filters nothing,
 * which is silent — the patches then install and log as if they worked.
 */
class ReelsPageScopeTest {
    private class FakeCallback {
        fun onPage(fetchers: Any): Any = fetchers
    }

    private class FakeFetchers {
        fun page(): List<Any> = emptyList()
        fun fallback(): List<Any> = emptyList()
    }

    private fun method(type: Class<*>, name: String, vararg parameters: Class<*>): Method =
        type.getDeclaredMethod(name, *parameters)

    @Test
    fun callbackOpensTheScopeAndFetchersAnswerInsideIt() {
        val callback = method(FakeCallback::class.java, "onPage", Any::class.java)
        val fetchers = listOf(
            method(FakeFetchers::class.java, "page"),
            method(FakeFetchers::class.java, "fallback"),
        )

        val scope = ReelsPageScope(callback = callback, fetchers = fetchers)

        assertEquals(listOf(callback), scope.outers, "the network callback is the only outer call")
        assertEquals(fetchers, scope.inners, "the page fetchers are the inner calls")
        assertTrue(callback !in scope.inners, "the callback must never be registered as an inner call")
    }

    @Test
    fun repeatedFetchersAreRegisteredOnceAndTheCallbackStaysOut() {
        val callback = method(FakeCallback::class.java, "onPage", Any::class.java)
        val page = method(FakeFetchers::class.java, "page")
        val fallback = method(FakeFetchers::class.java, "fallback")

        // Each fetcher is declared on the interface and on every implementing class.
        val scope = ReelsPageScope(callback = callback, fetchers = listOf(page, page, fallback, callback))

        assertEquals(listOf(page, fallback), scope.inners)
        assertEquals(listOf(callback), scope.outers)
    }
}
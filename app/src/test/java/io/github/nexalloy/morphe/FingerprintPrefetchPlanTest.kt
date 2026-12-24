package io.github.nexalloy.morphe

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FingerprintPrefetchPlanTest {
    private val root = "io.github.nexalloy.morphe."

    @Test
    fun `only enabled patch dependencies are selected in first use order`() {
        val first = "${root}music.FirstFingerprint"
        val shared = "${root}shared.CommonFingerprint"
        val plans = mapOf(
            "enabled" to listOf(first, shared, first, "${root}reddit.ForeignFingerprint"),
            "disabled" to listOf("${root}music.DisabledFingerprint"),
            "also enabled" to listOf(shared, "${root}music.SecondFingerprint")
        )
        assertEquals(listOf(first, shared, "${root}music.SecondFingerprint"),
            FingerprintPrefetchPlan.select("com.google.android.apps.youtube.music",
                listOf("enabled", "also enabled")) { plans[it]?.joinToString("|") })
        assertTrue(FingerprintPrefetchPlan.select("com.google.android.apps.youtube.music", listOf("new patch")) { plans[it]?.joinToString("|") }.isEmpty())
    }

    @Test
    fun `speculative work is capped and unknown hosts do not prefetch`() {
        val names = (0..FingerprintPrefetchPlan.MAX_QUERIES + 100).map { "${root}youtube.Fingerprint$it" }
        val selected = FingerprintPrefetchPlan.select("com.google.android.youtube", listOf("patch", "later")) {
            assertEquals("patch", it, "Do not read plans after the cap is reached")
            names.joinToString("|")
        }
        assertEquals(names.take(FingerprintPrefetchPlan.MAX_QUERIES), selected)
        assertTrue(FingerprintPrefetchPlan.select("com.instagram.android", listOf("patch")) {
            error("Unsupported hosts should not read plans")
        }.isEmpty())
    }

    @Test
    fun `budget expires even while previous native query was running`() {
        var now = 50L
        val budget = PrefetchBudget(clock = { now }, durationMs = 10)
        assertTrue(budget.hasTime())
        now += 10_000_000
        assertFalse(budget.hasTime())
        now += 100_000_000
        assertFalse(budget.hasTime())
    }

    @Test
    fun `warm cache hits do not erase dependencies observed inside cold finder bodies`() {
        val cold = "cold.Parent|warm.Leaf"
        assertEquals(cold, FingerprintPrefetchPlan.merge(null, linkedSetOf("cold.Parent", "warm.Leaf")))
        assertNull(FingerprintPrefetchPlan.merge(cold, emptySet()))
        assertNull(FingerprintPrefetchPlan.merge(cold, linkedSetOf("cold.Parent", "warm.Leaf")))
        assertNull(FingerprintPrefetchPlan.merge(cold, setOf("warm.Leaf")))
        assertEquals("$cold|new.Dependency",
            FingerprintPrefetchPlan.merge(cold, linkedSetOf("warm.Leaf", "new.Dependency")))
    }
}

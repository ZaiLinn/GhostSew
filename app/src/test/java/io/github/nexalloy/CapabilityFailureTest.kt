package io.github.nexalloy

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CapabilityFailureTest {
    @Test
    fun `a host that lacks the target makes the capability unavailable`() {
        assertTrue(CapabilityFailure.isUnavailable(HookTargetNotFound("fingerprint x")))
        assertTrue(CapabilityFailure.isUnavailable(HookTargetMismatch("int", "String")))
        assertTrue(CapabilityFailure.isUnavailable(ClassNotFoundException("a.b.C")))
        assertTrue(CapabilityFailure.isUnavailable(NoSuchMethodException("m")))
        assertTrue(CapabilityFailure.isUnavailable(NoSuchFieldException("f")))
        assertTrue(CapabilityFailure.isUnavailable(NoClassDefFoundError("a.b.C")))
    }

    @Test
    fun `an unavailable capability is still recognized when wrapped`() {
        assertTrue(
            CapabilityFailure.isUnavailable(
                DependedHookFailedException("<dep>", HookTargetNotFound("fingerprint x"))
            )
        )
        assertTrue(
            CapabilityFailure.isUnavailable(
                RuntimeException("outer", IllegalStateException("inner", ClassNotFoundException("a.b.C")))
            )
        )
    }

    @Test
    fun `a defect is not an unavailable capability`() {
        assertFalse(CapabilityFailure.isUnavailable(NullPointerException()))
        assertFalse(CapabilityFailure.isUnavailable(IllegalStateException("bug")))
        assertFalse(CapabilityFailure.isUnavailable(ClassCastException("bug")))
        assertFalse(CapabilityFailure.isUnavailable(AssertionError()))
        assertFalse(
            CapabilityFailure.isUnavailable(RuntimeException("outer", IllegalStateException("inner")))
        )
    }

    @Test
    fun `a cause cycle cannot loop forever`() {
        val first = RuntimeException("first")
        val second = RuntimeException("second", first)
        first.initCause(second)
        assertFalse(CapabilityFailure.isUnavailable(first))
    }

    @Test
    fun `the reason comes from the cause that made the capability unavailable`() {
        assertEquals(
            "Incompatible hook target. Expected fingerprint x, found no match",
            CapabilityFailure.reason(HookTargetNotFound("fingerprint x")),
        )
        assertEquals("a.b.C", CapabilityFailure.reason(RuntimeException("outer", ClassNotFoundException("a.b.C"))))
        assertEquals("NoSuchMethodException", CapabilityFailure.reason(NoSuchMethodException()))
        assertEquals("boom", CapabilityFailure.reason(IllegalStateException("boom")))
    }

    @Test
    fun `a target that is not found is a mismatch for callers that treat mismatches as optional`() {
        assertTrue(HookTargetMismatch::class.java.isAssignableFrom(HookTargetNotFound::class.java))
        assertTrue(IllegalArgumentException::class.java.isAssignableFrom(HookTargetNotFound::class.java))
    }
}

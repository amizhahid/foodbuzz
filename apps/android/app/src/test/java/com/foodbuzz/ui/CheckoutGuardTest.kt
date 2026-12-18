package com.foodbuzz.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Phase 8 checkout hardening: synchronous re-entry guard, idempotency-key
 * retention across retries, and ambiguous cart_empty classification.
 * (On-device tap/navigation behaviour itself is verified manually —
 * see the Phase 8 device checklist; these tests pin the guard logic
 * the UI wiring relies on.)
 */
class CheckoutGuardTest {

    @Test
    fun rapidRepeatedTapsOnlyFirstBegins() {
        val guard = CheckoutSubmissionGuard()
        assertTrue(guard.tryBegin())
        // Same-frame repeated taps before recomposition: all ignored.
        repeat(5) { assertFalse(guard.tryBegin()) }
        assertTrue(guard.inFlight)
    }

    @Test
    fun definitiveFailureResetsGuardAndRetainsKey() {
        val guard = CheckoutSubmissionGuard()
        val key = guard.idempotencyKey
        assertTrue(guard.tryBegin())
        guard.onDefinitiveFailure()
        assertFalse(guard.inFlight)
        // Retry after a definitive backend failure reuses the SAME key,
        // so the server dedupes if the first attempt actually landed.
        assertTrue(guard.tryBegin())
        assertEquals(key, guard.idempotencyKey)
    }

    @Test
    fun expiredWalletReservationRotatesKeyAndClearsAmbiguity() {
        val guard = CheckoutSubmissionGuard()
        val oldKey = guard.idempotencyKey
        assertTrue(guard.tryBegin())
        guard.onAmbiguousFailure()
        assertTrue(guard.ambiguous)

        guard.onWalletReservationExpired()
        assertFalse(guard.inFlight)
        assertFalse(guard.ambiguous)
        assertNotEquals(oldKey, guard.idempotencyKey)
        assertTrue(guard.tryBegin())
    }

    @Test
    fun ambiguousFailureMarksFlagAndRetainsKey() {
        val guard = CheckoutSubmissionGuard()
        val key = guard.idempotencyKey
        assertTrue(guard.tryBegin())
        guard.onAmbiguousFailure()
        assertFalse(guard.inFlight)
        assertTrue(guard.ambiguous)
        assertEquals(key, guard.idempotencyKey)
        assertTrue(guard.tryBegin())
        assertEquals(key, guard.idempotencyKey)
    }

    @Test
    fun cartEmptyIsAmbiguousOnlyAfterAmbiguousAttempt() {
        val guard = CheckoutSubmissionGuard()
        assertTrue(guard.tryBegin())
        guard.onAmbiguousFailure()
        assertTrue(guard.isAmbiguousCartEmpty("cart_empty"))
        assertFalse(guard.isAmbiguousCartEmpty("restaurant_closed"))
        assertFalse(guard.isAmbiguousCartEmpty(null))
    }

    @Test
    fun cartEmptyAfterDefinitiveFailureIsNotAmbiguous() {
        val guard = CheckoutSubmissionGuard()
        assertTrue(guard.tryBegin())
        guard.onDefinitiveFailure()
        // No lost response happened: plain cart_empty handling applies.
        assertFalse(guard.isAmbiguousCartEmpty("cart_empty"))
    }

    @Test
    fun successClearsGuardAndAmbiguity() {
        val guard = CheckoutSubmissionGuard()
        assertTrue(guard.tryBegin())
        guard.onAmbiguousFailure()
        assertTrue(guard.tryBegin())
        guard.onSuccess()
        assertFalse(guard.inFlight)
        assertFalse(guard.ambiguous)
        assertFalse(guard.isAmbiguousCartEmpty("cart_empty"))
    }

    @Test
    fun keyStableAcrossMixedFailureSequences() {
        val guard = CheckoutSubmissionGuard()
        val key = guard.idempotencyKey
        assertTrue(guard.tryBegin())
        guard.onAmbiguousFailure()
        assertTrue(guard.tryBegin())
        guard.onDefinitiveFailure()
        assertTrue(guard.tryBegin())
        guard.onAmbiguousFailure()
        assertEquals(key, guard.idempotencyKey)
        assertTrue(guard.ambiguous)
    }

    @Test
    fun freshGuardMintsFreshKey() {
        // New Checkout composition (genuinely new checkout intent, e.g.
        // after success or process recreation) gets a new key. Server-side
        // cart consumption still prevents duplicates from a stale attempt.
        val a = CheckoutSubmissionGuard()
        val b = CheckoutSubmissionGuard()
        assertNotEquals(a.idempotencyKey, b.idempotencyKey)
        assertFalse(b.ambiguous)
        assertFalse(b.inFlight)
    }
}

package com.foodbuzz.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure loyalty presentation rules behind the rewards screen (Test 23):
 * plan button states honor the server's single-active-subscription rule,
 * and wallet-funded purchase errors get subscription-specific wording.
 */
class LoyaltyLogicTest {

    @Test
    fun planButtonLabels() {
        assertEquals("Subscribe", loyaltyPlanButtonLabel("plan-a", null))
        assertEquals("Current plan", loyaltyPlanButtonLabel("plan-a", "plan-a"))
        assertEquals("Plan already active", loyaltyPlanButtonLabel("plan-b", "plan-a"))
    }

    @Test
    fun subscribeEnabledOnlyWithoutActivePlanAndIdle() {
        assertTrue(loyaltySubscribeEnabled(null, busy = false))
        assertFalse(loyaltySubscribeEnabled(null, busy = true))
        assertFalse(loyaltySubscribeEnabled("plan-a", busy = false))
        assertFalse(loyaltySubscribeEnabled("plan-a", busy = true))
    }

    @Test
    fun historyLabelsAndSignedPoints() {
        assertEquals("Earned on delivery", loyaltyHistoryLabel("earn"))
        assertEquals("Redeemed to wallet", loyaltyHistoryLabel("redeem"))
        assertEquals("+120 pts", loyaltyHistoryPointsText(120))
        assertEquals("−80 pts", loyaltyHistoryPointsText(-80))
        assertEquals("+0 pts", loyaltyHistoryPointsText(0))
    }

    @Test
    fun deliveryUsesAndVoucherStatusLabels() {
        assertEquals("1 of 3 used this period", membershipDeliveryUsesText(1, 3))
        assertEquals("10 of 10 used this period", membershipDeliveryUsesText(10, 10))
        assertEquals("Available", membershipVoucherStatusLabel("available"))
        assertEquals("Used", membershipVoucherStatusLabel("used"))
        assertEquals("Expired", membershipVoucherStatusLabel("expired"))
    }

    @Test
    fun subscribeErrorsAreSubscriptionSpecific() {
        val insufficient = loyaltySubscribeError("insufficient_wallet_balance")
        assertTrue(insufficient.contains("Insufficient wallet balance for this plan"))
        // No misleading "choose another payment method" for wallet-only plans.
        assertFalse(insufficient.contains("another payment method"))
        assertEquals(
            "You already have an active plan. Wait for it to expire before subscribing again.",
            loyaltySubscribeError("active_subscription_exists"),
        )
    }
}

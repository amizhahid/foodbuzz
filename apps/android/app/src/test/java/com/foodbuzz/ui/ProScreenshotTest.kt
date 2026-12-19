package com.foodbuzz.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import app.cash.paparazzi.DeviceConfig
import app.cash.paparazzi.Paparazzi
import com.foodbuzz.data.LoyaltyMe
import com.foodbuzz.data.LoyaltyPlan
import com.foodbuzz.data.LoyaltySubscription
import com.foodbuzz.data.MembershipBenefits
import com.foodbuzz.data.MembershipInfo
import com.foodbuzz.data.MembershipVoucher
import org.junit.Rule
import org.junit.Test

/**
 * FoodBuzz Pro renders (Test 24/25): premium hero, active-membership state
 * with delivery usage + birthday claim, distinct Plus/Pro plan cards with
 * server-driven benefit lines, comparison, vouchers, and wallet info.
 * Fixtures mirror the server-seeded entitlements (migration 0033 values).
 */
class ProScreenshotTest {
    @get:Rule
    val paparazzi = Paparazzi(deviceConfig = DeviceConfig.PIXEL_6.copy(screenHeight = 3400))

    private val plusBenefits = MembershipBenefits(
        restaurantDiscountPct = 5, restaurantDiscountCapPoisha = 5000, restaurantMinOrderPoisha = 0,
        groceryDiscountPct = 3, groceryDiscountCapPoisha = 3000,
        deliveryDiscountCount = 3, deliveryDiscountCapPoisha = 6000,
        monthlyVoucherCount = 2, voucherValuePoisha = 5000, voucherMinOrderPoisha = 30000,
        birthdayRewardPoints = 100, prioritySupport = false, memberDealsEnabled = true, earlyAccessEnabled = true,
    )
    private val proBenefits = MembershipBenefits(
        restaurantDiscountPct = 10, restaurantDiscountCapPoisha = 15000, restaurantMinOrderPoisha = 0,
        groceryDiscountPct = 7, groceryDiscountCapPoisha = 7500,
        deliveryDiscountCount = 10, deliveryDiscountCapPoisha = 6000,
        monthlyVoucherCount = 4, voucherValuePoisha = 7500, voucherMinOrderPoisha = 30000,
        birthdayRewardPoints = 250, prioritySupport = true, memberDealsEnabled = true, earlyAccessEnabled = true,
    )

    private val plans = listOf(
        LoyaltyPlan("plan-plus", "FoodBuzz Plus", 19900, 30, 150, false, plusBenefits),
        LoyaltyPlan("plan-pro", "FoodBuzz Pro", 49900, 30, 200, false, proBenefits),
    )

    @Test
    fun proContentNoActiveMembership() {
        val me = LoyaltyMe(
            pointsBalance = 340,
            redeemablePoints = 300,
            redeemValuePoisha = 300,
            subscription = null,
            plans = plans,
            history = emptyList(),
        )
        paparazzi.snapshot {
            MaterialTheme(colorScheme = lightColorScheme(primary = Color(0xFF780020))) {
                Column(modifier = Modifier.fillMaxSize().background(CreamBg)) {
                    FoodBuzzAppHeader(
                        title = "FoodBuzz Pro",
                        titleIcon = FoodBuzzIcons.Crown,
                        onBack = {},
                    )
                    ProContent(
                        me = me,
                        walletAvailablePoisha = 125050,
                        busy = false,
                        message = null,
                        onSubscribe = {},
                        onClaimBirthday = {},
                        onOpenWallet = {},
                    )
                }
            }
        }
    }

    @Test
    fun proContentActiveProMembership() {
        val me = LoyaltyMe(
            pointsBalance = 340,
            redeemablePoints = 300,
            redeemValuePoisha = 300,
            subscription = LoyaltySubscription(
                id = "sub-1", planId = "plan-pro", planName = "FoodBuzz Pro",
                startsAt = 1797000000000L, endsAt = 1799600000000L, earnMultiplierX100 = 200,
            ),
            plans = plans,
            history = emptyList(),
            membership = MembershipInfo(
                subscriptionId = "sub-1", planId = "plan-pro", planName = "FoodBuzz Pro",
                startsAt = 1797000000000L, endsAt = 1799600000000L,
                benefits = proBenefits,
                deliveryDiscountsUsed = 2, deliveryDiscountsTotal = 10,
                birthdayClaimedThisYear = false, birthdayRewardPoints = 250,
                vouchers = listOf(
                    MembershipVoucher("v1", "FBPRO-TESTCODE01", 7500, 30000, "available", 1799600000000L),
                    MembershipVoucher("v2", "FBPRO-TESTCODE02", 7500, 30000, "used", 1799600000000L),
                ),
            ),
        )
        paparazzi.snapshot {
            MaterialTheme(colorScheme = lightColorScheme(primary = Color(0xFF780020))) {
                Column(modifier = Modifier.fillMaxSize().background(CreamBg)) {
                    FoodBuzzAppHeader(
                        title = "FoodBuzz Pro",
                        titleIcon = FoodBuzzIcons.Crown,
                        onBack = {},
                    )
                    ProContent(
                        me = me,
                        walletAvailablePoisha = 125050,
                        busy = false,
                        message = "Welcome to FoodBuzz Pro — paid from your wallet balance.",
                        onSubscribe = {},
                        onClaimBirthday = {},
                        onOpenWallet = {},
                    )
                }
            }
        }
    }
}

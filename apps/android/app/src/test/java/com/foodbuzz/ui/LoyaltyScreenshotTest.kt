package com.foodbuzz.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import app.cash.paparazzi.DeviceConfig
import app.cash.paparazzi.Paparazzi
import com.foodbuzz.data.LoyaltyHistoryEntry
import com.foodbuzz.data.LoyaltyMe
import com.foodbuzz.data.LoyaltyPlan
import com.foodbuzz.data.LoyaltySubscription
import org.junit.Rule
import org.junit.Test

/**
 * Rewards-only renders (Test 24 separation): Account rows show the live
 * rewards balance and the Become-a-pro entry; the Rewards content shows
 * points/redeem/history and NO subscription plans — the fixture carries
 * plans + an active subscription to prove they are not rendered here.
 */
class LoyaltyScreenshotTest {
    @get:Rule
    val paparazzi = Paparazzi(deviceConfig = DeviceConfig.PIXEL_6.copy(screenHeight = 2600))

    @Test
    fun accountRewardsRows() {
        paparazzi.snapshot {
            MaterialTheme(colorScheme = lightColorScheme(primary = Color(0xFF780020))) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(CreamBg)
                        .padding(16.dp),
                ) {
                    AccountPerkRowWithSubtitle(
                        iconRes = FoodBuzzIcons.Crown,
                        title = "Become a pro",
                        subtitle = "Plus & Pro plans from ৳199.00",
                        onClick = {},
                    )
                    AccountPerkRowWithSubtitle(
                        iconRes = FoodBuzzIcons.Star,
                        title = "FoodBuzz rewards",
                        subtitle = "340 points · tap to redeem & view history",
                        onClick = {},
                    )
                    Spacer(Modifier.height(8.dp))
                }
            }
        }
    }

    @Test
    fun rewardsContentPointsAndHistoryOnly() {
        val me = LoyaltyMe(
            pointsBalance = 340,
            redeemablePoints = 300,
            redeemValuePoisha = 300,
            // Present in the fixture on purpose: RewardsContent must ignore
            // subscription/plans entirely (they live on FoodBuzz Pro).
            subscription = LoyaltySubscription(
                id = "sub-1", planId = "plan-pro", planName = "FoodBuzz Pro",
                startsAt = 1797000000000L, endsAt = 1799600000000L, earnMultiplierX100 = 200,
            ),
            plans = listOf(
                LoyaltyPlan("plan-plus", "FoodBuzz Plus", 19900, 30, 150, false),
                LoyaltyPlan("plan-pro", "FoodBuzz Pro", 49900, 30, 200, false),
            ),
            history = listOf(
                LoyaltyHistoryEntry("h1", "earn", 120, orderId = "order-1", createdAt = 1797000000000L),
                LoyaltyHistoryEntry("h2", "redeem", -100, createdAt = 1796900000000L),
                LoyaltyHistoryEntry("h3", "earn", 220, parentOrderId = "parent-1", createdAt = 1796800000000L),
            ),
        )
        paparazzi.snapshot {
            MaterialTheme(colorScheme = lightColorScheme(primary = Color(0xFF780020))) {
                Column(modifier = Modifier.fillMaxSize().background(CreamBg)) {
                    FoodBuzzAppHeader(
                        title = "FoodBuzz rewards",
                        titleIcon = FoodBuzzIcons.Star,
                        onBack = {},
                    )
                    RewardsContent(
                        me = me,
                        walletAvailablePoisha = 125050,
                        busy = false,
                        message = null,
                        onRedeem = {},
                        onOpenWallet = {},
                    )
                }
            }
        }
    }
}

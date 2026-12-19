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
 * Renders the rewards experience with fixture data (test-only): Account
 * rewards/subscription rows with live-style subtitles, and the loyalty
 * screen content (points card, plans incl. single-active state, history).
 */
class LoyaltyScreenshotTest {
    @get:Rule
    val paparazzi = Paparazzi(deviceConfig = DeviceConfig.PIXEL_6.copy(screenHeight = 2800))

    @Test
    fun accountRewardsAndSubscriptionRows() {
        paparazzi.snapshot {
            MaterialTheme(colorScheme = lightColorScheme(primary = Color(0xFF780020))) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(CreamBg)
                        .padding(16.dp),
                ) {
                    AccountPerkRowWithSubtitle(
                        iconRes = FoodBuzzIcons.Star,
                        title = "FoodBuzz rewards",
                        subtitle = "340 points · tap to redeem & view history",
                        onClick = {},
                    )
                    AccountPerkRowWithSubtitle(
                        iconRes = FoodBuzzIcons.Crown,
                        title = "FoodBuzz subscription",
                        subtitle = "Active: Plus until 20 Jan 2027",
                        onClick = {},
                    )
                    Spacer(Modifier.height(8.dp))
                }
            }
        }
    }

    @Test
    fun loyaltyContentWithHistoryAndPlans() {
        val me = LoyaltyMe(
            pointsBalance = 340,
            redeemablePoints = 300,
            redeemValuePoisha = 300,
            subscription = LoyaltySubscription(
                id = "sub-1", planId = "plus", planName = "Plus",
                startsAt = 1797000000000L, endsAt = 1799600000000L, earnMultiplierX100 = 150,
            ),
            plans = listOf(
                LoyaltyPlan("plus", "Plus", 29900, 30, 150, false),
                LoyaltyPlan("premium", "Premium", 59900, 30, 200, true),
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
                    LoyaltyContent(
                        me = me,
                        walletAvailablePoisha = 125050,
                        busy = false,
                        message = null,
                        onSubscribe = {},
                        onRedeem = {},
                        onOpenWallet = {},
                    )
                }
            }
        }
    }
}

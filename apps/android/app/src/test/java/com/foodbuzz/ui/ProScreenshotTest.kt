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
import org.junit.Rule
import org.junit.Test

/**
 * FoodBuzz Pro renders (Test 24): premium hero, active-membership state,
 * distinct Plus/Pro plan cards with data-driven benefits, comparison, and
 * wallet payment info. Fixture plans mirror the server-seeded values
 * (Plus ৳199/30d 1.5x, Pro ৳499/30d 2x, free delivery not included).
 */
class ProScreenshotTest {
    @get:Rule
    val paparazzi = Paparazzi(deviceConfig = DeviceConfig.PIXEL_6.copy(screenHeight = 3400))

    private val plans = listOf(
        LoyaltyPlan("plan-plus", "FoodBuzz Plus", 19900, 30, 150, false),
        LoyaltyPlan("plan-pro", "FoodBuzz Pro", 49900, 30, 200, false),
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
                        onOpenWallet = {},
                    )
                }
            }
        }
    }
}

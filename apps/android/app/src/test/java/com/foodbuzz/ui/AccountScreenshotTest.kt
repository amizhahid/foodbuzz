package com.foodbuzz.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import app.cash.paparazzi.DeviceConfig
import app.cash.paparazzi.Paparazzi
import com.foodbuzz.data.LoyaltyMe
import com.foodbuzz.data.Me
import org.junit.Rule
import org.junit.Test

/**
 * Renders the redesigned Account list content with fixture data (offline —
 * no network calls in the stateless content). Guards the reference layout:
 * profile card, Pro banner, shortcuts, Wallet, Email verification,
 * Perks (Become a Pro / Rewards / Vouchers / Invite), four-column General,
 * Logout.
 */
class AccountScreenshotTest {
    @get:Rule
    val paparazzi = Paparazzi(deviceConfig = DeviceConfig.PIXEL_6.copy(screenHeight = 3400))

    @Test
    fun accountContentFull() {
        val me = Me(email = "arif@example.test", displayName = "Ariful Islam", phone = null, role = "customer", emailVerified = false)
        val loyaltyMe = LoyaltyMe(
            pointsBalance = 340,
            redeemablePoints = 300,
            redeemValuePoisha = 300,
            subscription = null,
            plans = emptyList(),
            history = emptyList(),
        )
        paparazzi.snapshot {
            MaterialTheme(colorScheme = lightColorScheme(primary = Color(0xFF780020))) {
                androidx.compose.foundation.layout.Column(
                    modifier = Modifier.fillMaxSize().background(CreamBg),
                ) {
                    FoodBuzzAppHeader(
                        title = "Account",
                        titleIcon = FoodBuzzIcons.Account,
                        onBellClick = {},
                        onAvatarClick = null,
                        collapseProgress = 0f,
                    )
                    AccountContent(
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                        email = "arif@example.test",
                        displayName = "Ariful Islam",
                        avatarUrl = null,
                        me = me,
                        walletAvailable = 125050,
                        loyaltyMe = loyaltyMe,
                        error = null,
                        onOpenOrders = {},
                        onOpenFavourites = {},
                        onOpenAddresses = {},
                        onLogout = {},
                        onOpenWallet = {},
                        onOpenRewards = {},
                        onOpenPro = {},
                        onOpenProfileSettings = {},
                    )
                }
            }
        }
    }

    @Test
    fun accountContentVerifiedEmailAndPartnerRole() {
        val me = Me(email = "partner@example.test", displayName = "City Kitchen", phone = null, role = "restaurant", emailVerified = true)
        paparazzi.snapshot {
            MaterialTheme(colorScheme = lightColorScheme(primary = Color(0xFF780020))) {
                androidx.compose.foundation.layout.Column(
                    modifier = Modifier.fillMaxSize().background(CreamBg),
                ) {
                    FoodBuzzAppHeader(
                        title = "Account",
                        titleIcon = FoodBuzzIcons.Account,
                        onBellClick = {},
                        onAvatarClick = null,
                        collapseProgress = 0f,
                    )
                    AccountContent(
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                        email = "partner@example.test",
                        displayName = "City Kitchen",
                        avatarUrl = null,
                        me = me,
                        walletAvailable = null,
                        loyaltyMe = null,
                        error = null,
                        onOpenOrders = {},
                        onOpenFavourites = {},
                        onOpenAddresses = {},
                        onLogout = {},
                        onOpenWallet = {},
                        onOpenRewards = {},
                        onOpenPro = {},
                        onOpenProfileSettings = {},
                    )
                }
            }
        }
    }
}

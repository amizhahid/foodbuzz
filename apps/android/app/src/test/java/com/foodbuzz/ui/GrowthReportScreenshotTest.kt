package com.foodbuzz.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.cash.paparazzi.DeviceConfig
import app.cash.paparazzi.Paparazzi
import com.foodbuzz.data.AdminGrowth
import com.foodbuzz.data.GrowthBusiness
import com.foodbuzz.data.GrowthCustomer
import com.foodbuzz.data.GrowthFunnel
import com.foodbuzz.data.GrowthPromo
import com.foodbuzz.data.GrowthRevenue
import com.foodbuzz.data.GrowthRider
import org.junit.Rule
import org.junit.Test

class GrowthReportScreenshotTest {
    @get:Rule val paparazzi = Paparazzi(
        deviceConfig = DeviceConfig.PIXEL_6.copy(screenHeight = 2700),
    )

    @Test fun growthReport() = renderGrowth(paparazzi)
}

class BanglaGrowthReportScreenshotTest {
    @get:Rule val paparazzi = Paparazzi(
        deviceConfig = DeviceConfig.PIXEL_6.copy(screenWidth = 920, screenHeight = 3000, locale = "bn", fontScale = 1.1f),
    )

    @Test fun growthReport() = renderGrowth(paparazzi)
}

private fun renderGrowth(paparazzi: Paparazzi) {
    try {
        val growth = AdminGrowth(
            days = 1,
            revenue = GrowthRevenue(
                gmvPoisha = 47310, subtotalPoisha = 46660, discountsPoisha = 50,
                deliveryFeesPoisha = 700, commissionPoisha = 6999,
                partnerEarningsPoisha = 39661, paidRevenuePoisha = 47310,
                deliveredOrders = 3, takeRatePercent = 15.0,
                previousGmvPoisha = 350, previousCommissionPoisha = 50,
            ),
            funnel = GrowthFunnel(
                browseDays = 12, browseToCartPercent = 41.7, cartsCreated = 5,
                placed = 6, delivered = 3, rejected = 1, cancelled = 2,
                cartToOrderPercent = 60.0, deliveredPercent = 50.0,
            ),
            newCustomers = 4, repeatCustomers = 2,
            topCustomers = listOf(GrowthCustomer("c1", "Md Zahidul Islam", null, 6, 46657)),
            businesses = listOf(
                GrowthBusiness(
                    id = "b1", name = "Kacchi Dine - Chandpur", kind = "restaurant",
                    salesPoisha = 759186, orders = 1,
                    commissionPoisha = 113878, earningsPoisha = 645308,
                    commissionPercent = 15.0, ratingAvg = 4.5, ratingCount = 12,
                ),
            ),
            riders = listOf(
                GrowthRider("r1", "Rahim U.", 11, 58283, 1041627, 9, 20, 2, 90.0, 149),
            ),
            promos = listOf(GrowthPromo("EID20", "percent", 3, 5000, 3, 250000)),
            membershipActiveNow = 18, membershipNewInPeriod = 3,
            membershipBenefitCostPoisha = 4200, memberOrdersInPeriod = 9,
            memberAvgOrderPoisha = 85000,
            walletOutstandingPoisha = 25000, pointsOutstanding = 1500,
            pointsValuePoisha = 15, refundDueCount = 1, refundDuePoisha = 5900,
            pendingClaimsOver24h = 1, zeroOrderBusinesses = 4, inactiveVerifiedRiders = 2,
        )
        paparazzi.snapshot {
            displayResources = LocalContext.current.resources
            FoodBuzzTheme {
                Surface(color = CreamBg) {
                    Column(
                        Modifier.fillMaxSize().verticalScroll(rememberScrollState())
                            .background(CreamBg).padding(16.dp),
                    ) {
                        AdminGrowthContent(
                            growth = growth, onRefresh = {}, selectedDays = 1,
                            onRangeChange = {}, onOpenBusinesses = {},
                            onOpenRiders = {}, onOpenCustomers = {}, onOpenCoupons = {},
                        )
                    }
                }
            }
        }
    } finally {
        displayResources = null
    }
}

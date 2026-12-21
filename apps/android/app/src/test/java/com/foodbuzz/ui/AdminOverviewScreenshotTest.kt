package com.foodbuzz.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.cash.paparazzi.DeviceConfig
import app.cash.paparazzi.Paparazzi
import com.foodbuzz.data.AdminStats
import com.foodbuzz.data.Order
import org.junit.Rule
import org.junit.Test

private fun adminFakeOrder(
    id: String,
    code: String,
    status: String,
    restaurant: String,
    riderId: String?,
    riderName: String?,
    totalPoisha: Int,
    placedAt: Long,
) = Order(
    id = id, orderCode = code, status = status, paymentMethod = "cod", paymentStatus = "cod_due",
    deliveryType = "platform", restaurantName = restaurant, customerName = "Zahid",
    customerPhone = "01890853777", addressText = "Gazi Sorok", lat = null, lng = null,
    subtotalPoisha = totalPoisha, discountPoisha = 0, deliveryFeePoisha = 0, totalPoisha = totalPoisha,
    promoCode = null, scheduledAt = null, riderId = riderId, restaurantRiderName = null,
    restaurantRiderPhone = null, items = emptyList(), events = emptyList(), paymentClaim = null,
    placedAt = placedAt, riderName = riderName,
)

class AdminOverviewScreenshotTest {
    @get:Rule val paparazzi = Paparazzi(deviceConfig = DeviceConfig.PIXEL_6)

    @Test fun overview() {
        val now = System.currentTimeMillis()
        val stats = AdminStats(
            ordersToday = 132, pendingClaims = 4, activeOrders = 18, ridersOnline = 14,
            paidRevenuePoisha = 4_825_000, codDuePoisha = 1_250_000,
        )
        val orders = listOf(
            adminFakeOrder("o1", "FB-JC8X2", "on_the_way", "Cafe FoodBuzz", "r1", "Rahim U.", 85_000, now - 120_000),
            adminFakeOrder("o2", "FB-9QM2K", "placed", "Burger House", null, null, 62_000, now - 1_200_000),
            adminFakeOrder("o3", "FB-77K1P", "preparing", "Fresh Mart", null, null, 124_000, now - 900_000),
        )
        paparazzi.snapshot {
            FoodBuzzTheme {
                Surface(color = CreamBg) {
                    Column(
                        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
                    ) {
                        AdminOverviewContent(
                            stats = stats,
                            orders = orders,
                            fundingPending = 2,
                            onOpenOrders = {},
                            onOpenPayments = {},
                            onOpenRiders = {},
                        )
                    }
                }
            }
        }
    }

    @Test fun manageList() = paparazzi.snapshot {
        FoodBuzzTheme {
            Surface(color = CreamBg) {
                Column(
                    Modifier.fillMaxSize().background(CreamBg).padding(16.dp),
                ) {
                    AdminManageList(onOpen = {})
                }
            }
        }
    }
}

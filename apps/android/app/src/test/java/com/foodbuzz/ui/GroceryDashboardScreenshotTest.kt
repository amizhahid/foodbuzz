package com.foodbuzz.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import app.cash.paparazzi.DeviceConfig
import app.cash.paparazzi.Paparazzi
import com.foodbuzz.data.Order
import com.foodbuzz.data.OrderItem
import org.junit.Rule
import org.junit.Test

private fun fakeGroceryOrder(
    id: String,
    code: String,
    status: String,
    total: Int,
    items: List<OrderItem>,
    parentId: String? = null,
    riderId: String? = null,
    placedAt: Long = 1797000000000L,
) = Order(
    id = id, orderCode = code, status = status, paymentMethod = "cod", paymentStatus = "cod_due",
    deliveryType = "platform", restaurantName = "FoodBuzz Mart", customerName = "Zahid",
    customerPhone = "01890853777", addressText = "Gazi Sorok, Chandpur",
    lat = 23.24, lng = 90.67,
    subtotalPoisha = total, discountPoisha = 0, deliveryFeePoisha = 0, totalPoisha = total,
    promoCode = null, scheduledAt = null, riderId = riderId,
    restaurantRiderName = null, restaurantRiderPhone = null,
    items = items, events = emptyList(), paymentClaim = null, placedAt = placedAt,
    parentOrderId = parentId,
    distanceKm = 2.4,
    deliveryInstructions = "Call on arrival",
)

private fun fakeGroceryOrders(): List<Order> = listOf(
    fakeGroceryOrder(
        id = "sub-1", code = "FB-GR9M2K-1", status = "ready", total = 82000,
        items = listOf(
            OrderItem(name = "Bashundhara Rice (5 kg)", imageUrl = null, unitPricePoisha = 65000, qty = 1, modifiers = emptyList(), note = null, lineTotalPoisha = 65000),
            OrderItem(name = "Fresh Soyabean Oil (1 L)", imageUrl = null, unitPricePoisha = 17000, qty = 1, modifiers = emptyList(), note = null, lineTotalPoisha = 17000),
        ),
        parentId = "parent-1", riderId = "rider-1",
    ),
    fakeGroceryOrder(
        id = "ord-2", code = "FB-GR9M2K-2", status = "preparing", total = 34000,
        items = listOf(
            OrderItem(name = "Farm Eggs (12 pcs)", imageUrl = null, unitPricePoisha = 17000, qty = 2, modifiers = emptyList(), note = "Handle with care", lineTotalPoisha = 34000),
        ),
    ),
    fakeGroceryOrder(
        id = "ord-3", code = "FB-GR9M2K-3", status = "delivered", total = 12000,
        items = listOf(
            OrderItem(name = "Full Cream Milk (1 L)", imageUrl = null, unitPricePoisha = 12000, qty = 1, modifiers = emptyList(), note = null, lineTotalPoisha = 12000),
        ),
        placedAt = System.currentTimeMillis(),
    ),
)

@Composable
private fun GroceryDashboardPreview() {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(CreamBg)
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
    ) {
        GroceryDashboardScreen(
            shopName = "FoodBuzz Mart",
            shopImageUrl = null,
            isOpen = true,
            onToggleOpen = {},
            commissionPercent = 10.0,
            deliveryMode = "both",
            ratingAvg = 4.8,
            ratingCount = 23,
            totalProducts = 120,
            orders = fakeGroceryOrders(),
            busyId = null,
            onOrderAction = { _, _ -> },
            onAssignRider = { _, _, _ -> },
            onRefresh = {},
        )
    }
}

class GroceryDashboardScreenshotTest {
    @get:Rule
    val paparazzi = Paparazzi(deviceConfig = DeviceConfig.PIXEL_6.copy(screenHeight = 3400))

    @Test
    fun groceryDashboard() {
        paparazzi.snapshot {
            MaterialTheme(colorScheme = lightColorScheme(primary = Color(0xFF780020))) {
                GroceryDashboardPreview()
            }
        }
    }

    @Test
    fun groceryOrderCard() {
        paparazzi.snapshot {
            MaterialTheme(colorScheme = lightColorScheme(primary = Color(0xFF780020))) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(CreamBg)
                        .padding(16.dp),
                ) {
                    PartnerOrderCard(
                        order = fakeGroceryOrders().first(),
                        busy = false,
                        riderName = "",
                        riderPhone = "",
                        onRiderChange = { _, _ -> },
                        trackingLink = null,
                        onAction = {},
                        onAssignRider = { _, _ -> },
                        onTrackingLink = {},
                        showItemThumbs = true,
                        groceryStyle = true,
                    )
                }
            }
        }
    }
}

class RestaurantOrderCardScreenshotTest {
    @get:Rule
    val paparazzi = Paparazzi(deviceConfig = DeviceConfig.PIXEL_6.copy(screenHeight = 2400))

    @Test fun multiStoreCashOrder() = checkBadgeHeight(360, 1f)
    @Test fun narrowMultiStoreCashOrder() = checkBadgeHeight(320, 1.3f)

    private fun checkBadgeHeight(width: Int, scale: Float) {
        val order = fakeGroceryOrders().first().copy(status = "placed", riderId = null)
        fun height(multiStore: Boolean): Float {
            var measured = 0f
            paparazzi.snapshot(name = if (multiStore) "multi" else "single") {
                val density = androidx.compose.ui.unit.Density(LocalDensity.current.density, scale)
                androidx.compose.runtime.CompositionLocalProvider(LocalDensity provides density) {
                    MaterialTheme {
                        Column(Modifier.width(width.dp).background(CreamBg).verticalScroll(rememberScrollState())) {
                            Column(Modifier.padding(16.dp).onSizeChanged { measured = it.height / density.density }) {
                                PartnerOrderCard(
                                    order = if (multiStore) order else order.copy(parentOrderId = null),
                                    busy = false, riderName = "", riderPhone = "", onRiderChange = { _, _ -> },
                                    trackingLink = null, onAction = {}, onAssignRider = { _, _ -> }, onTrackingLink = {},
                                )
                            }
                        }
                    }
                }
            }
            check(measured > 0)
            return measured
        }
        // The extra badge may add one line, never a column of individual letters.
        val single = height(false)
        val multi = height(true)
        check(multi <= single + 48f) { "Multi-store badge stretched card from $single to $multi dp" }
    }
}

class GroceryDashboardSmallScreenshotTest {
    @get:Rule
    // ~320dp-wide small phone at PIXEL_6 density (420dpi ≈ 2.625x): 840x1680px.
    val paparazzi = Paparazzi(deviceConfig = DeviceConfig.PIXEL_6.copy(screenWidth = 840, screenHeight = 1680))

    @Test
    fun groceryDashboardSmall() {
        paparazzi.snapshot {
            MaterialTheme(colorScheme = lightColorScheme(primary = Color(0xFF780020))) {
                GroceryDashboardPreview()
            }
        }
    }
}

package com.foodbuzz.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.unit.dp
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import app.cash.paparazzi.DeviceConfig
import app.cash.paparazzi.Paparazzi
import com.foodbuzz.data.CartBusiness
import com.foodbuzz.data.CartItem
import com.foodbuzz.data.Order
import com.foodbuzz.data.OrderItem
import com.foodbuzz.data.ParentBundle
import com.foodbuzz.data.ParentInfo
import com.foodbuzz.data.ParentSubMeta
import org.junit.Rule
import org.junit.Test

private fun fakeSub(id: String, biz: String, addr: String, status: String, seq: Int) = ParentSubMeta(
    id = id, orderCode = "FB-MV1-$seq", businessId = "biz-$seq", businessType = if (seq == 3) "grocery" else "restaurant",
    businessName = biz, pickupAddress = addr, pickupLat = null, pickupLng = null,
    pickupSequence = seq, status = status, subtotalPoisha = 20000, discountPoisha = 0,
    totalPoisha = 20000, paymentStatus = "cod_due",
    items = listOf(OrderItem(name = "Chicken Biryani", unitPricePoisha = 20000, qty = 1, modifiers = emptyList(), note = null, lineTotalPoisha = 20000)),
)

private fun fakeBundle() = ParentBundle(
    order = Order(
        id = "parent-1", orderCode = "FB-MV1", status = "ready", paymentMethod = "cod", paymentStatus = "cod_due",
        deliveryType = "platform", restaurantName = "3 stores", customerName = "Ariful Islam",
        customerPhone = "01812345678", addressText = "House 12, Road 5, Chandpur", lat = null, lng = null,
        subtotalPoisha = 80000, discountPoisha = 0, deliveryFeePoisha = 4500, totalPoisha = 84500,
        promoCode = null, scheduledAt = null, riderId = "rider-1", restaurantRiderName = null, restaurantRiderPhone = null,
        items = emptyList(), events = emptyList(), paymentClaim = null, placedAt = 1797000000000L,
        parentOrderId = "parent-1",
    ),
    parent = ParentInfo(
        id = "parent-1", orderCode = "FB-MV1", status = "ready", subtotalPoisha = 80000, discountPoisha = 0,
        deliveryFeePoisha = 4500, totalPoisha = 84500, promoCode = null, paymentMethod = "cod",
        paymentStatus = "cod_due", riderId = "rider-1", routeDistanceKm = 5.4, placedAt = 1797000000000L,
        subs = listOf(
            fakeSub("sub-1", "Chandpur Kitchen", "Hajiganj Road, Chandpur", "ready", 1),
            fakeSub("sub-2", "Burger House", "Station Road, Chandpur", "picked_up", 2),
            fakeSub("sub-3", "Fresh Mart", "Bazar Road, Chandpur", "preparing", 3),
        ),
    ),
    subOrders = emptyList(),
)

private fun fakeReferenceBundle() = ParentBundle(
    order = Order(
        id = "parent-ref", orderCode = "FB-JC8XZS", status = "ready", paymentMethod = "cod", paymentStatus = "cod_due",
        deliveryType = "platform", restaurantName = "4 stores", customerName = "Zahid",
        customerPhone = "01890853777", addressText = "Gazi Sorok", lat = null, lng = null,
        subtotalPoisha = 40044, discountPoisha = 0, deliveryFeePoisha = 0, totalPoisha = 40044,
        promoCode = null, scheduledAt = null, riderId = "rider-1", restaurantRiderName = null, restaurantRiderPhone = null,
        items = emptyList(), events = emptyList(), paymentClaim = null, placedAt = 1797000000000L,
        parentOrderId = "parent-ref",
    ),
    parent = ParentInfo(
        id = "parent-ref", orderCode = "FB-JC8XZS", status = "ready", subtotalPoisha = 40044, discountPoisha = 0,
        deliveryFeePoisha = 0, totalPoisha = 40044, promoCode = null, paymentMethod = "cod",
        paymentStatus = "cod_due", riderId = "rider-1", routeDistanceKm = 5.4, placedAt = 1797000000000L,
        subs = listOf(
            ParentSubMeta(
                id = "ref-1", orderCode = "FB-JC8XZS-1", businessId = "biz-1", businessType = "restaurant",
                businessName = "Cafe FoodBuzz", pickupAddress = "Natun Bazar", pickupLat = null, pickupLng = null,
                pickupSequence = 0, status = "ready", subtotalPoisha = 40044, discountPoisha = 0,
                totalPoisha = 40044, paymentStatus = "cod_due",
                items = listOf(OrderItem(name = "Kacchi Biryani", unitPricePoisha = 40044, qty = 1, modifiers = emptyList(), note = null, lineTotalPoisha = 40044)),
            ),
            ParentSubMeta(
                id = "ref-2", orderCode = "FB-JC8XZS-2", businessId = "biz-2", businessType = "restaurant",
                businessName = "Kacchi Lovers", pickupAddress = "Govt. College, Shaheed Raju Chatwar West Gate, Chandpur 3600", pickupLat = null, pickupLng = null,
                pickupSequence = 1, status = "rejected", subtotalPoisha = 30000, discountPoisha = 0,
                totalPoisha = 30000, paymentStatus = "cod_due",
                items = listOf(OrderItem(name = "Kacchi Biryani (Beef)", unitPricePoisha = 30000, qty = 1, modifiers = emptyList(), note = null, lineTotalPoisha = 30000)),
            ),
            ParentSubMeta(
                id = "ref-3", orderCode = "FB-JC8XZS-3", businessId = "biz-3", businessType = "restaurant",
                businessName = "Taj Hotel & Restaurant", pickupAddress = "Chandpur 3600 (Shahid Muktijoddha Rd area)", pickupLat = null, pickupLng = null,
                pickupSequence = 2, status = "rejected", subtotalPoisha = 25000, discountPoisha = 0,
                totalPoisha = 25000, paymentStatus = "cod_due",
                items = listOf(OrderItem(name = "Bengali Thali", unitPricePoisha = 25000, qty = 1, modifiers = emptyList(), note = null, lineTotalPoisha = 25000)),
            ),
            ParentSubMeta(
                id = "ref-4", orderCode = "FB-JC8XZS-4", businessId = "biz-4", businessType = "restaurant",
                businessName = "Kacchi Dine - Chandpur", pickupAddress = "Chandpur 3600", pickupLat = null, pickupLng = null,
                pickupSequence = 3, status = "cancelled", subtotalPoisha = 28000, discountPoisha = 0,
                totalPoisha = 28000, paymentStatus = "cod_due",
                items = listOf(OrderItem(name = "Chicken Roast", unitPricePoisha = 28000, qty = 1, modifiers = emptyList(), note = null, lineTotalPoisha = 28000)),
            ),
        ),
    ),
    subOrders = emptyList(),
)

class RiderParentScreenshotTest {
    @get:Rule
    val paparazzi = Paparazzi(deviceConfig = DeviceConfig.PIXEL_6.copy(screenHeight = 3400))

    @Test
    fun parentDetail() {
        paparazzi.snapshot {
            MaterialTheme(colorScheme = lightColorScheme(primary = Color(0xFF780020))) {
                RiderParentDetailContent(
                    bundle = fakeBundle(),
                    liveFix = null,
                    gpsOff = false,
                    busyAction = null,
                    onBack = {},
                    onConfirmPickup = {},
                    onSubPrep = { _, _ -> },
                    onDepart = {},
                    onDeliver = {},
                    onNavigateStop = {},
                    onCallCustomer = {},
                    onNavigateCustomer = {},
                )
            }
        }
    }

    @Test
    fun cartBusinessHeaders() {
        val item = CartItem(
            id = "ci-1", menuItemId = "mi-1", name = "Chicken Biryani", unitPricePoisha = 20000,
            qty = 1, note = null, modifiers = emptyList(), lineTotalPoisha = 20000,
        )
        paparazzi.snapshot {
            MaterialTheme(colorScheme = lightColorScheme(primary = Color(0xFF780020))) {
                Column(
                    modifier = Modifier.fillMaxSize().background(Color(0xFFFFF9F2)).padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    CartBusinessHeader(
                        CartBusiness(
                            restaurantId = "biz-1", name = "Chandpur Kitchen", deliveryMode = "platform",
                            businessType = "restaurant", items = listOf(item), subtotalPoisha = 20000,
                        ),
                    )
                    CartBusinessHeader(
                        CartBusiness(
                            restaurantId = "biz-3", name = "Fresh Mart", deliveryMode = "both",
                            businessType = "grocery", items = listOf(item.copy(id = "ci-2")), subtotalPoisha = 20000,
                        ),
                    )
                    ParentProgressContent(fakeBundle())
                }
            }
        }
    }

    @Test
    fun parentDetailReference() {
        paparazzi.snapshot {
            MaterialTheme(colorScheme = lightColorScheme(primary = Color(0xFF780020))) {
                RiderParentDetailContent(
                    bundle = fakeReferenceBundle(),
                    liveFix = null,
                    gpsOff = false,
                    busyAction = null,
                    onBack = {},
                    onConfirmPickup = {},
                    onSubPrep = { _, _ -> },
                    onDepart = {},
                    onDeliver = {},
                    onNavigateStop = {},
                    onCallCustomer = {},
                    onNavigateCustomer = {},
                )
            }
        }
    }

    @Test
    fun pricingCard() {
        paparazzi.snapshot {
            MaterialTheme(colorScheme = lightColorScheme(primary = Color(0xFF780020))) {
                Box(modifier = Modifier.fillMaxSize().background(Color(0xFFFFF9F2))) {
                    DeliveryPricingCard()
                }
            }
        }
    }
}

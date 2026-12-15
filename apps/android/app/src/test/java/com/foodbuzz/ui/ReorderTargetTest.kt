package com.foodbuzz.ui

import com.foodbuzz.data.Order
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Regression tests for the on-device Buy Again "Order not found" bug:
 * single orders carry JSON-null parentOrderId, which org.json optString
 * surfaces as the literal string "null". The detail screen sent that as
 * the reorder target (POST /v1/orders/null/reorder → 404). The target
 * must always be a database id: parent bundle id for subs/parents, the
 * order's own id otherwise — never the display order code.
 */
class ReorderTargetTest {

    private fun order(
        id: String = "38c8a007-8931-4507-afa7-1d3c9fb28eef",
        orderCode: String = "FB-A7E2UG",
        parentOrderId: String? = null,
    ) = Order(
        id = id,
        orderCode = orderCode,
        status = "delivered",
        paymentMethod = "cod",
        paymentStatus = "paid",
        deliveryType = "platform",
        restaurantName = "Kacchi Lovers",
        customerName = "Test",
        customerPhone = "01712345678",
        addressText = "College Road",
        lat = 23.229,
        lng = 90.659,
        subtotalPoisha = 60000,
        discountPoisha = 0,
        deliveryFeePoisha = 4000,
        totalPoisha = 64000,
        promoCode = null,
        scheduledAt = null,
        riderId = null,
        restaurantRiderName = null,
        restaurantRiderPhone = null,
        items = emptyList(),
        events = emptyList(),
        paymentClaim = null,
        placedAt = 1_700_000_000_000L,
        parentOrderId = parentOrderId,
    )

    private val parentId = "11111111-2222-3333-4444-555555555555"

    @Test
    fun singleOrderUsesOwnDatabaseId() {
        assertEquals(
            "38c8a007-8931-4507-afa7-1d3c9fb28eef",
            reorderTargetId(order(parentOrderId = null)),
        )
    }

    @Test
    fun legacyNullStringParentFallsBackToOwnId() {
        // The exact on-device failure: JSON-null parsed via optString.
        assertEquals(
            "38c8a007-8931-4507-afa7-1d3c9fb28eef",
            reorderTargetId(order(parentOrderId = "null")),
        )
        assertEquals(
            "38c8a007-8931-4507-afa7-1d3c9fb28eef",
            reorderTargetId(order(parentOrderId = "  ")),
        )
        assertEquals(
            "38c8a007-8931-4507-afa7-1d3c9fb28eef",
            reorderTargetId(order(parentOrderId = "undefined")),
        )
    }

    @Test
    fun subOrderTargetsParentBundle() {
        assertEquals(
            parentId,
            reorderTargetId(order(parentOrderId = parentId)),
        )
    }

    @Test
    fun parentPseudoOrderTargetsItself() {
        // serializeParentAsOrder sets parentOrderId = own id.
        val pseudo = order(id = parentId, orderCode = "FB-PARENT", parentOrderId = parentId)
        assertEquals(parentId, reorderTargetId(pseudo))
    }

    @Test
    fun displayOrderCodeIsNeverTheTarget() {
        val target = reorderTargetId(order(parentOrderId = null))
        assertEquals("38c8a007-8931-4507-afa7-1d3c9fb28eef", target)
        assertEquals(false, target.startsWith("FB-"))
    }
}

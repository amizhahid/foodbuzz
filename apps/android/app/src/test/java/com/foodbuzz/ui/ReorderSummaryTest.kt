package com.foodbuzz.ui

import com.foodbuzz.data.ReorderAddedItem
import com.foodbuzz.data.ReorderSkippedItem
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Pure formatting rules for the Buy Again summary. The server is
 * authoritative for resolution/pricing; these tests pin the customer-
 * facing wording for added/skipped lines and every skip reason.
 */
class ReorderSummaryTest {

    private fun added(
        name: String = "Chicken Biryani",
        qty: Int = 2,
        requestedQty: Int = qty,
        previous: Int = 30000,
        current: Int = 30000,
    ) = ReorderAddedItem(
        menuItemId = "mi1",
        name = name,
        restaurantId = "r1",
        restaurantName = "Kacchi Lovers",
        qty = qty,
        requestedQty = requestedQty,
        previousUnitPricePoisha = previous,
        currentUnitPricePoisha = current,
    )

    @Test
    fun plainAddedLine() {
        assertEquals("Chicken Biryani × 2", reorderAddedLine(added()))
    }

    @Test
    fun priceChangeLineShowsPreviousAndCurrent() {
        assertEquals(
            "Chicken Biryani × 2 (was ৳300 → now ৳320)",
            reorderAddedLine(added(previous = 30000, current = 32000)),
        )
    }

    @Test
    fun clampedQtyLineNotesAvailability() {
        assertEquals(
            "Eggs × 2 (only 2 of 5 available)",
            reorderAddedLine(added(name = "Eggs", qty = 2, requestedQty = 5)),
        )
    }

    @Test
    fun priceChangeAndClampCombine() {
        assertEquals(
            "Apple × 1 (was ৳350 → now ৳360) (only 1 of 3 available)",
            reorderAddedLine(added(name = "Apple", qty = 1, requestedQty = 3, previous = 35000, current = 36000)),
        )
    }

    @Test
    fun everySkipReasonHasCustomerWording() {
        val cases = mapOf(
            "product_deleted" to "no longer available",
            "product_unavailable" to "currently unavailable",
            "restaurant_inactive" to "restaurant unavailable",
            "restaurant_closed" to "temporarily closed",
            "out_of_stock" to "out of stock",
            "modifier_unavailable" to "options no longer available",
            "qty_limit" to "quantity limit reached",
        )
        for ((reason, label) in cases) {
            assertEquals(label, reorderReasonLabel(reason))
        }
        assertEquals("currently unavailable", reorderReasonLabel("something_new"))
    }

    @Test
    fun skippedLineFormat() {
        val item = ReorderSkippedItem(
            menuItemId = "mi9",
            name = "Beef Burger",
            restaurantName = "Cafe Corner",
            reason = "out_of_stock",
        )
        assertEquals("Beef Burger — out of stock", reorderSkippedLine(item))
    }
}

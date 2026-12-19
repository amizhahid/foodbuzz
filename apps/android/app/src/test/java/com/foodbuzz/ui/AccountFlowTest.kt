package com.foodbuzz.ui

import com.foodbuzz.data.FavoriteProduct
import com.foodbuzz.data.Me
import com.foodbuzz.data.RestaurantSummary
import org.junit.Assert.*
import org.junit.Test

class AccountFlowTest {
    @Test fun verifiedNoticeIsPerAccountAndSurvivesLogout() {
        val seen = mutableSetOf<String>()
        val a = Me(" A@example.test ", null, null)
        val b = a.copy(email = "b@example.test", emailVerified = true)
        assertFalse(showVerificationCard(null, true, seen::contains))
        assertTrue(showVerificationCard(a, true, seen::contains))
        assertFalse(showVerificationCard(b, false, seen::contains))
        assertTrue(showVerificationCard(a.copy(emailVerified = true), true, seen::contains))
        seen.add(verifiedNoticeKey(a.email))
        assertTrue(showVerificationCard(b, true, seen::contains))
        assertFalse(showVerificationCard(a.copy(email = "a@example.test", emailVerified = true), true, seen::contains))
        assertTrue(showVerificationCard(a, true, seen::contains))
    }

    @Test fun favouritesSearchAndSortLiveResults() {
        val store = RestaurantSummary("r", "City Kitchen", "Biryani", null, addressText = null, deliveryMode = "both",
            ratingAvg = 3.1, ratingCount = 3, minOrderPoisha = 0)
        val shops = listOf(store, store.copy(id = "r2", name = "Dhaka", ratingAvg = 4.9))
        assertEquals("r2", shops.matchingStores("biryani", "rating").first().id)
        assertEquals(listOf(store), shops.matchingStores("CITY", "recent"))
        val food = FavoriteProduct("a", "food", "Rice", null, 12500, null, null, true,
            "in_stock", "r", "City Kitchen", null, true)
        val products = listOf(food, food.copy(id = "b", name = "Dal", pricePoisha = 9000))
        assertEquals("b", products.matchingProducts(" kitchen ", "price_asc").first().id)
        assertEquals("a", products.matchingProducts("", "price_desc").first().id)
        assertEquals(listOf(food), products.matchingProducts("RICE", "recent"))
        assertTrue(products.matchingProducts("absent", "recent").isEmpty())
    }

    @Test fun supportRefundUsesExactPoisha() {
        assertEquals(115, requestedPoisha("1.15"))
        assertNull(requestedPoisha("0.001"))
        assertNull(requestedPoisha("0"))
        assertNull(requestedPoisha("1000000.01"))
    }
}

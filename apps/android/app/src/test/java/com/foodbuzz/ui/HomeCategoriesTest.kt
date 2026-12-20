package com.foodbuzz.ui

import com.foodbuzz.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Home category grid registry: every chip unique, Street Foods present once. */
class HomeCategoriesTest {
    @Test fun banglaMenusUseTheExistingFoodIllustrations() {
        assertEquals(R.drawable.ic_cat_biryani, dishIconRes("কাচ্চি বিরিয়ানি"))
        assertEquals(R.drawable.ic_cat_fish, dishIconRes("সরষে ইলিশ"))
        assertEquals(R.drawable.ic_cat_street, dishIconRes("ফুচকা"))
        assertEquals(R.drawable.ic_cat_drinks, dishIconRes("বোরহানি"))
        assertEquals(R.drawable.ic_cat_dessert, dishIconRes("মিষ্টি দই"))
    }

    @Test
    fun streetFoodsChipPresentExactlyOnce() {
        val matches = HOME_CATEGORIES.filter { it.label == "Street Foods" }
        assertEquals(1, matches.size)
        assertEquals("street", matches.single().keyword)
        assertEquals(R.drawable.ic_cat_street, matches.single().iconRes)
    }

    @Test
    fun allLabelsAndKeywordsUnique() {
        assertEquals(
            HOME_CATEGORIES.size,
            HOME_CATEGORIES.map { it.label }.toSet().size,
        )
        assertEquals(
            HOME_CATEGORIES.size,
            HOME_CATEGORIES.map { it.keyword }.toSet().size,
        )
    }

    @Test
    fun existingCategoriesPreserved() {
        val labels = HOME_CATEGORIES.map { it.label }
        listOf(
            "Biryani", "Grill & Kebab", "Burgers", "Pizza", "Bengali", "Haleem",
            "Tea & Coffee", "Healthy", "Drinks", "Desserts", "Chicken", "Beef",
            "Fish", "Snacks",
        ).forEach { assertTrue("missing preserved category: $it", it in labels) }
        assertEquals(15, HOME_CATEGORIES.size)
    }

    @Test
    fun streetTextMapsToStreetIcon() {
        assertEquals(R.drawable.ic_cat_street, categoryIconResForText("Street chaat corner"))
        assertEquals(R.drawable.ic_cat_street, dishIconRes("Fuchka - street classic"))
    }
}

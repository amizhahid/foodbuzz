package com.foodbuzz.ui

import com.foodbuzz.data.GlobalCategory
import com.foodbuzz.data.MenuCategory
import com.foodbuzz.data.MenuItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Regression tests for the shop-detail category pipeline that collapsed
 * FoodBuzz Mart's products into a single "Other" filter on device:
 *
 * - Mart items have local category_ids (Fruits / Dairy & Eggs / Vegetables)
 *   and NULL global_category_id. org.json optString used to surface that
 *   JSON-null as the literal string "null", so every item took the
 *   leftover-global branch and grouped under "Other" (parser fixed to
 *   optStr; grouping here also normalizes such ids defensively).
 * - Grocery partner products were stored is_veg=0 because the grocery form
 *   never sent isVeg; grouping must pass item classification through
 *   unchanged for both grocery and restaurant items.
 */
class MenuSectionsTest {

    private fun item(
        id: String,
        name: String,
        categoryId: String? = null,
        globalCategoryId: String? = null,
        globalCategoryName: String? = null,
        isVeg: Boolean = true,
    ) = MenuItem(
        id = id,
        categoryId = categoryId,
        name = name,
        description = null,
        pricePoisha = 1000,
        imageUrl = null,
        isVeg = isVeg,
        isAvailable = true,
        modifiers = emptyList(),
        globalCategoryId = globalCategoryId,
        globalCategoryName = globalCategoryName,
    )

    private val dairy = MenuCategory(id = "cat-dairy", name = "Dairy & Eggs")
    private val fruits = MenuCategory(id = "cat-fruits", name = "Fruits")
    private val grains = MenuCategory(id = "cat-grains", name = "Rice & Grains")
    private val vegs = MenuCategory(id = "cat-vegs", name = "Vegetables")
    private val localCategories = listOf(dairy, fruits, grains, vegs)

    private fun names(section: Pair<String, List<MenuItem>>) = section.second.map { it.name }

    @Test
    fun groceryLocalCategoriesGroupByLocalCategory() {
        val items = listOf(
            item("1", "Apple", categoryId = fruits.id, isVeg = true),
            item("2", "Banana", categoryId = fruits.id, isVeg = true),
            item("3", "Eggs", categoryId = dairy.id, isVeg = false),
            item("4", "Potato", categoryId = vegs.id, isVeg = true),
        )
        val sections = menuSections(items, localCategories, emptyList())
        // Local-category order preserved; empty Rice & Grains produces no section/chip.
        assertEquals(listOf("Dairy & Eggs", "Fruits", "Vegetables"), sections.map { it.first })
        assertEquals(listOf("Eggs"), names(sections[0]))
        assertEquals(listOf("Apple", "Banana"), names(sections[1]))
        assertEquals(listOf("Potato"), names(sections[2]))
        assertTrue(sections.none { it.first == "Other" })
    }

    @Test
    fun literalNullGlobalIdFallsThroughToLocalCategory() {
        // Regression: JSON-null global_category_id parsed via optString
        // arrives as the literal string "null" and must count as absent.
        val items = listOf(
            item("1", "Apple", categoryId = fruits.id, globalCategoryId = "null", globalCategoryName = null),
        )
        val sections = menuSections(items, localCategories, listOf(GlobalCategory(id = "healthy", name = "Healthy")))
        assertEquals(listOf("Fruits" to listOf("Apple")), sections.map { it.first to names(it) })
    }

    @Test
    fun globalAssignmentWinsOverLocalCategory() {
        val items = listOf(
            item("1", "Salad", categoryId = fruits.id, globalCategoryId = "healthy", globalCategoryName = "Healthy"),
            item("2", "Apple", categoryId = fruits.id),
        )
        val sections = menuSections(
            items,
            localCategories,
            listOf(GlobalCategory(id = "healthy", name = "Healthy")),
        )
        assertEquals(listOf("Healthy", "Fruits"), sections.map { it.first })
        assertEquals(listOf("Salad"), names(sections[0]))
        assertEquals(listOf("Apple"), names(sections[1]))
    }

    @Test
    fun leftoverGlobalUsesPayloadNameOrOtherFallback() {
        val items = listOf(
            item("1", "Old Special", globalCategoryId = "retired-1", globalCategoryName = "Chef Specials"),
            item("2", "Mystery", globalCategoryId = "retired-2", globalCategoryName = null),
            item("3", "BlankName", globalCategoryId = "retired-3", globalCategoryName = "  "),
        )
        val sections = menuSections(items, emptyList(), emptyList())
        assertEquals(listOf("Old Special"), names(sections[0]))
        // Both nameless leftovers group under the single "Other" fallback.
        assertEquals("Other", sections[1].first)
        assertEquals(listOf("Mystery", "BlankName"), names(sections[1]))
        assertEquals(2, sections.size)
    }

    @Test
    fun unknownAndNullLocalCategoryFallBackToPopular() {
        val items = listOf(
            item("1", "Apple", categoryId = fruits.id),
            item("2", "Ghost", categoryId = "cat-deleted"),
            item("3", "Loose", categoryId = null),
        )
        val sections = menuSections(items, localCategories, emptyList())
        assertEquals(listOf("Fruits", "Popular"), sections.map { it.first })
        assertEquals(listOf("Ghost", "Loose"), names(sections[1]))
    }

    @Test
    fun categoryFilteringAllAndSpecific() {
        val items = listOf(
            item("1", "Apple", categoryId = fruits.id),
            item("2", "Eggs", categoryId = dairy.id),
        )
        val sections = menuSections(items, localCategories, emptyList())
        // All: every section visible.
        assertEquals(sections, visibleMenuSections(sections, null))
        // Specific category: only its products.
        val fruitsOnly = visibleMenuSections(sections, "Fruits")
        assertEquals(1, fruitsOnly.size)
        assertEquals(listOf("Apple"), names(fruitsOnly[0]))
        // Unknown selection: nothing (no stale cross-category leakage).
        assertTrue(visibleMenuSections(sections, "Rice & Grains").isEmpty())
    }

    @Test
    fun vegClassificationPassesThroughUnchanged() {
        // Grocery-shaped: plant products veg, eggs non-veg (stored policy).
        val grocery = listOf(
            item("1", "Apple", categoryId = fruits.id, isVeg = true),
            item("2", "Eggs", categoryId = dairy.id, isVeg = false),
        )
        val gSections = menuSections(grocery, localCategories, emptyList())
        val gByName = gSections.flatMap { it.second }.associateBy { it.name }
        assertEquals(true, gByName["Apple"]?.isVeg)
        assertEquals(false, gByName["Eggs"]?.isVeg)

        // Restaurant-shaped: meat dish non-veg in a local category, drink veg
        // under a global assignment — classification untouched either way.
        val restaurant = listOf(
            item("3", "Chicken Biryani", categoryId = "cat-kl-a", isVeg = false),
            item("4", "Borhani", globalCategoryId = "drinks", globalCategoryName = "Drinks", isVeg = true),
        )
        val rSections = menuSections(
            restaurant,
            listOf(MenuCategory(id = "cat-kl-a", name = "Biryani")),
            listOf(GlobalCategory(id = "drinks", name = "Drinks")),
        )
        val rByName = rSections.flatMap { it.second }.associateBy { it.name }
        assertEquals(false, rByName["Chicken Biryani"]?.isVeg)
        assertEquals(true, rByName["Borhani"]?.isVeg)
        assertEquals(listOf("Drinks", "Biryani"), rSections.map { it.first })
    }

    @Test
    fun emptyMenuProducesNoSections() {
        assertTrue(menuSections(emptyList(), localCategories, emptyList()).isEmpty())
        assertTrue(visibleMenuSections(emptyList(), null).isEmpty())
    }
}

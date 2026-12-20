package com.foodbuzz.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.cash.paparazzi.DeviceConfig
import app.cash.paparazzi.Paparazzi
import com.foodbuzz.data.DiscoveryProduct
import com.foodbuzz.data.CartItem
import com.foodbuzz.data.CartState
import com.foodbuzz.data.MenuItem
import com.foodbuzz.data.RestaurantSummary
import com.foodbuzz.data.FavoriteProduct
import com.foodbuzz.data.FavoritesData
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

private val biryani = FavoriteProduct(
    "food-1", "food", "Kacchi Biriyani", null, 30000, null, null, true,
    "in_stock", "store-1", "Buzz Kitchen", null, true,
)

private fun saved(include: Boolean) = FavoritesData(
    emptyList(), if (include) listOf(biryani) else emptyList(), emptyList(),
)

class ProductFavoritesTest {
    @Test fun navigationAndFreshSessionReadServerSaves() = runBlocking {
        var server = false
        fun session() = ProductFavorites(this, { error(it) }, { saved(server) }) { type, id, value ->
            assertEquals("food", type)
            assertEquals(biryani.id, id)
            server = value
        }
        val home = session()
        home.refresh()
        yield()
        home.toggle("food", biryani.id)
        assertTrue(biryani.id in home.ids)
        yield()
        home.refresh()
        yield()
        assertEquals(listOf(biryani), home.data!!.food)
        val restarted = session()
        restarted.refresh()
        yield()
        assertTrue(biryani.id in restarted.ids)
        restarted.toggle("food", biryani.id)
        assertFalse(biryani.id in restarted.ids)
        yield()
        assertFalse(server)
    }

    @Test fun staleRefreshCannotUndoTapAndRapidReversalWaitsForSave() = runBlocking {
        val slowRead = CompletableDeferred<FavoritesData>()
        val firstWrite = CompletableDeferred<Unit>()
        val writes = mutableListOf<Boolean>()
        var reads = 0
        val state = ProductFavorites(this, { error(it) }, {
            if (++reads == 1) saved(false) else slowRead.await()
        }) { _, _, value ->
            writes += value
            firstWrite.await()
        }
        state.refresh()
        yield()
        state.refresh()
        yield()
        state.toggle("food", biryani.id)
        slowRead.complete(saved(false))
        yield()
        assertTrue(biryani.id in state.ids)
        state.toggle("food", biryani.id)
        assertFalse(biryani.id in state.ids)
        assertEquals(listOf(true), writes)
        firstWrite.complete(Unit)
        yield()
        assertEquals(listOf(true, false), writes)
        assertFalse(state.writing)
    }

    @Test fun earlyTapDoesNotDuplicateSaveAndFailedRemovalRollsBack() = runBlocking {
        var errors = 0
        var writes = 0
        val state = ProductFavorites(this, { errors++ }, { saved(true) }) { _, _, _ ->
            writes++
            throw java.io.IOException()
        }
        state.refresh()
        state.toggle("food", biryani.id)
        assertTrue(biryani.id in state.ids)
        yield()
        assertEquals(0, writes)
        state.toggle("food", biryani.id)
        assertFalse(biryani.id in state.ids)
        yield()
        assertTrue(biryani.id in state.ids)
        assertEquals(1, errors)
        assertEquals(1, writes)
    }
}

class ProductFavoritesScreenshotTest {
    @get:Rule val paparazzi = Paparazzi(deviceConfig = DeviceConfig.PIXEL_6)

    @Test fun groceryFeaturedControls() {
        val shop = RestaurantSummary("mart", "FoodBuzz Mart", null, null, businessType = "grocery",
            addressText = null, deliveryMode = "both", ratingAvg = 0.0, ratingCount = 0, minOrderPoisha = 0)
        val apple = MenuItem("apple", null, "Apple", null, 35000, null, true, true, emptyList())
        val banana = apple.copy(id = "banana", name = "Banana", pricePoisha = 1000)
        val section = groceryFeaturedSection(shop, listOf(apple, banana))
        val line = CartItem(apple.id + "-line", apple.id, apple.name, unitPricePoisha = apple.pricePoisha,
            qty = 5, note = null, modifiers = emptyList(), lineTotalPoisha = 175000)
        val cart = CartState(shop.id, shop.name, promoCode = null, items = listOf(line),
            itemCount = 5, subtotalPoisha = line.lineTotalPoisha, discountPoisha = 0)
        val scope = CoroutineScope(Dispatchers.Unconfined)
        val favorites = ProductFavorites(scope, { error(it) }, { saved(false) }) { _, _, _ -> }
        favorites.refresh()
        favorites.toggle("grocery", apple.id)
        paparazzi.snapshot {
            CompositionLocalProvider(LocalProductFavorites provides favorites) {
                FoodBuzzTheme {
                    DiscoverySectionBlock(section, {}, {}, Modifier.background(CreamBg).padding(12.dp),
                        cartState = cart, grocery = true)
                }
            }
        }
        scope.cancel()
    }

    @Test fun sharedControls() {
        val scope = CoroutineScope(Dispatchers.Unconfined)
        val state = ProductFavorites(scope, { error(it) }, { saved(true) }) { _, _, _ -> }
        state.refresh()
        val item = DiscoveryProduct(
            biryani.id, biryani.name, null, biryani.pricePoisha, null, false, true,
            "in_stock", 15, emptyList(), biryani.storeId, biryani.storeName,
        )
        paparazzi.snapshot {
            CompositionLocalProvider(LocalProductFavorites provides state) {
                FoodBuzzTheme {
                    Column(Modifier.fillMaxSize().background(CreamBg).padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            DiscoveryProductCard(item, 0, {}, {}, {}, {})
                            DiscoveryProductCard(item.copy(id = "other"), 1, {}, {}, {}, {})
                        }
                        FavoriteProductCard(biryani, false, 0, {}, {}, {})
                        FavoriteProductCard(biryani, false, 2, {}, {}, {})
                        FavoriteProductCard(biryani.copy(storeOpen = false), false, 0, {}, {}, {})
                    }
                }
            }
        }
        scope.cancel()
    }
}

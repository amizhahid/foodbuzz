package com.foodbuzz.ui

import androidx.compose.foundation.lazy.LazyListState
import app.cash.paparazzi.DeviceConfig
import app.cash.paparazzi.Paparazzi
import com.foodbuzz.data.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class WalletScrollTest {
    @get:Rule val paparazzi = Paparazzi(deviceConfig = DeviceConfig.PIXEL_6.copy(screenHeight = 1550))

    @Test fun transactionsReachableBelowRewards() {
        val rows = List(12) {
            WalletTransaction("txn-$it", "manual_adjustment", 10000, "credited", null, null, null,
                null, null, "Add funds: office", 10000, 1797000000000L)
        }
        val rewards = LoyaltyMe(7500, 7500, 7500, LoyaltySubscription("id", "pro", "Pro", 0, 1797000000000L, 200),
            emptyList(), history = List(3) { LoyaltyHistoryEntry("$it", "earn", 250) })
        val state = LazyListState()
        fun render(name: String) = paparazzi.snapshot(name) {
            FoodBuzzTheme {
                WalletContent(WalletSummary(130100, 0), rows, rewards, false, null, false, null,
                    {}, {}, {}, {}, {}, {}, state)
            }
        }
        render("start")
        assertTrue(state.canScrollForward)
        state.requestScrollToItem(state.layoutInfo.totalItemsCount - 1)
        render("end")
        assertTrue(state.firstVisibleItemIndex > 0)
        assertEquals(rows.last().id, state.layoutInfo.visibleItemsInfo.last().key)
        assertFalse(state.canScrollForward)
    }
}

package com.foodbuzz.ui

import androidx.compose.ui.platform.LocalContext
import app.cash.paparazzi.DeviceConfig
import app.cash.paparazzi.Paparazzi
import com.foodbuzz.data.ChatMessage
import com.foodbuzz.data.ChatVendor
import org.junit.After
import org.junit.Rule
import org.junit.Test

class BanglaChatScreenshotTest {
    @get:Rule val paparazzi = Paparazzi(
        deviceConfig = DeviceConfig.PIXEL_6.copy(screenWidth = 960, screenHeight = 2200, locale = "bn", fontScale = 1.1f),
    )

    @After fun resetResources() { displayResources = null }

    @Test fun groceryConversation() = paparazzi.snapshot {
        displayResources = LocalContext.current.resources
        check("approved".pretty() == "অনুমোদিত")
        FoodBuzzTheme {
            val shop = ChatVendor("s", "shop", "চাঁদপুর বাজার", "preparing")
            val messages = listOf(
                ChatMessage("1", "c", "customer", "আমার অর্ডার কি প্রস্তুত?", 1797000000000L, true),
                ChatMessage("2", "s", "restaurant", "জি, আপনার বাজার প্রস্তুত।", 1797000060000L, false),
            ).map { it.copy(vendorOrderId = "s", vendorName = shop.restaurantName) }
            OrderChatContent("FB-123", {}, null, messages, null, listOf(shop), "s", {},
                "", {}, {}, false, false, null, {})
        }
    }
}

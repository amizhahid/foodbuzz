package com.foodbuzz.ui

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.union
import androidx.compose.ui.unit.dp
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import app.cash.paparazzi.DeviceConfig
import app.cash.paparazzi.Paparazzi
import com.foodbuzz.data.ChatMessage
import com.foodbuzz.data.ChatVendor
import org.junit.Rule
import org.junit.Test

/**
 * Renders the stateless chat layout with fixture data: unified header,
 * scrollable vendor chips, bottom-anchored messages next to the composer,
 * and the empty state. Guards the Test 22 field defects (custom header,
 * clipped chips, dead space, obscured composer).
 */
class ChatScreenshotTest {
    @get:Rule
    val paparazzi = Paparazzi(deviceConfig = DeviceConfig.PIXEL_6.copy(screenHeight = 2400))

    private val vendors = listOf(
        ChatVendor("sub-1", "biz-1", "Chandpur Kitchen And Biryani House", "preparing"),
        ChatVendor("sub-2", "biz-2", "Fresh Mart Grocery", "ready"),
        ChatVendor("sub-3", "biz-3", "Burger House", "on_the_way"),
    )

    private val messages = listOf(
        ChatMessage(
            id = "m1", senderUserId = "rider-1", senderRole = "rider",
            body = "I have picked up your order from Chandpur Kitchen.",
            createdAt = 1797000000000L, isMine = false,
        ),
        ChatMessage(
            id = "m2", senderUserId = "me", senderRole = "customer",
            body = "Thanks! Please come to the office gate.",
            createdAt = 1797000060000L, isMine = true,
        ),
        ChatMessage(
            id = "m3", senderUserId = "owner-2", senderRole = "restaurant",
            body = "Your drinks are ready with the rider.",
            createdAt = 1797000120000L, isMine = false,
            threadKind = "vendor", threadId = "sub-2", vendorOrderId = "sub-2", vendorName = "Fresh Mart Grocery",
        ),
    )

    @Test
    fun chatKeyboardAndNavigationOverlap() {
        paparazzi.snapshot {
            MaterialTheme {
                OrderChatContent(
                    orderCode = "FB-KEYBOARD", onBack = {}, note = null, messages = messages,
                    optimistic = null, vendors = vendors, selectedVendorOrderId = null, onSelectVendor = {},
                    input = "On my way down", onInputChange = {}, onSend = {}, sending = false,
                    loading = false, error = null, onRetry = {},
                    bottomInsets = WindowInsets(bottom = 300.dp).union(WindowInsets(bottom = 48.dp)),
                )
            }
        }
    }

    @Test
    fun chatWithVendorsAndMessages() {
        paparazzi.snapshot {
            MaterialTheme(colorScheme = lightColorScheme(primary = Color(0xFF780020))) {
                OrderChatContent(
                    orderCode = "FB-YK34DF",
                    onBack = {},
                    note = "Delivery updates are shared with your rider. Restaurant messages marked Private go only to that shop.",
                    messages = messages,
                    optimistic = null,
                    vendors = vendors,
                    selectedVendorOrderId = null,
                    onSelectVendor = {},
                    input = "On my way down",
                    onInputChange = {},
                    onSend = {},
                    sending = false,
                    loading = false,
                    error = null,
                    onRetry = {},
                )
            }
        }
    }

    @Test
    fun chatEmptyState() {
        paparazzi.snapshot {
            MaterialTheme(colorScheme = lightColorScheme(primary = Color(0xFF780020))) {
                OrderChatContent(
                    orderCode = "FB-YK34DF",
                    onBack = {},
                    note = null,
                    messages = emptyList(),
                    optimistic = null,
                    vendors = emptyList(),
                    selectedVendorOrderId = null,
                    onSelectVendor = {},
                    input = "",
                    onInputChange = {},
                    onSend = {},
                    sending = false,
                    loading = false,
                    error = null,
                    onRetry = {},
                )
            }
        }
    }

    @Test
    fun chatLoadErrorWithRetry() {
        paparazzi.snapshot {
            MaterialTheme(colorScheme = lightColorScheme(primary = Color(0xFF780020))) {
                OrderChatContent(
                    orderCode = "FB-YK34DF",
                    onBack = {},
                    note = null,
                    messages = emptyList(),
                    optimistic = null,
                    vendors = emptyList(),
                    selectedVendorOrderId = null,
                    onSelectVendor = {},
                    input = "",
                    onInputChange = {},
                    onSend = {},
                    sending = false,
                    loading = false,
                    error = "Couldn't reach the server — check your connection and try again.",
                    onRetry = {},
                )
            }
        }
    }
}

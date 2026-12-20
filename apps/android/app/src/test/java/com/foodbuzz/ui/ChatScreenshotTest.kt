package com.foodbuzz.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.cash.paparazzi.DeviceConfig
import app.cash.paparazzi.Paparazzi
import com.foodbuzz.data.ChatMessage
import com.foodbuzz.data.ChatVendor
import org.junit.Rule
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Renders the stateless chat layout with fixture data: unified header,
 * scrollable vendor chips, full-height message list, insets and composer,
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
    fun sameAccountDifferentWorkspaces() {
        val thread = listOf(
            messages[1].copy(id = "hello", body = "Hello, have you arrived?"),
            messages[0].copy(id = "reply", body = "I'm at the gate."),
            messages[1].copy(id = "thanks", body = "Thanks, coming down now."),
        ).mapIndexed { i, row ->
            row.copy(senderUserId = "shared", isMine = true, createdAt = 1797000000000L + i * 60000L)
        }
        for (workspace in listOf(ChatWorkspace.Rider, ChatWorkspace.Customer)) {
            paparazzi.snapshot(workspace.role) {
                FoodBuzzTheme {
                    OrderChatContent("FB-DELIVERY", {}, null, thread, null, emptyList(), null, {},
                        "", {}, {}, false, false, null, {}, workspace = workspace)
                }
            }
        }
    }

    @Test
    fun readerKeepsPositionOnArrival() = arrivalWhileReading(8)

    @Test
    fun newestFollowsArrival() = arrivalWhileReading(0)

    private fun arrivalWhileReading(start: Int) {
        val history = List(30) { messages[it % 2].copy(id = "m$it", body = "Message $it", createdAt = 1797000000000L + it * 60000L) }
        val state = LazyListState(start)
        fun render(arrived: Boolean) {
            paparazzi.snapshot(if (arrived) "after" else "before") {
                FoodBuzzTheme {
                    OrderChatContent(
                        "FB-ARRIVAL", {}, null, if (arrived) history else history.dropLast(1),
                        null, emptyList(), null, {}, "", {}, {}, false, false, null, {},
                        bottomInsets = WindowInsets(bottom = if (arrived) 24.dp else 300.dp), listState = state,
                    )
                }
            }
        }
        // Content padding can also expose a sliver of the adjacent row.
        fun anchor() = state.layoutInfo.visibleItemsInfo.first { it.index == state.firstVisibleItemIndex }.key
        render(false)
        assertEquals("m${28 - start}", anchor())
        render(true)
        assertEquals(if (start == 0) "m29" else "m${28 - start}", anchor())
    }

    @Test
    fun supportAcrossDates() {
        paparazzi.snapshot {
            FoodBuzzTheme {
                OrderChatContent(
                    "FB-SUP-1042", {}, "Order assistance",
                    listOf(
                        messages[0].copy(senderRole = "admin", body = "Welcome to FoodBuzz! How can I help you today?"),
                        messages[1].copy(body = "I’m missing a drink from my order.\nCould you check it for me?"),
                        messages[2].copy(senderRole = "admin", vendorOrderId = null, createdAt = 1797086520000L,
                            body = "Of course. I’ve contacted the restaurant and will update you here."),
                    ), null, emptyList(), null, {}, "", {}, {}, false, false, null, {},
                    bottomInsets = WindowInsets(bottom = 24.dp),
                )
            }
        }
    }

    @Test
    fun longHistoryAndMultilineKeyboard() {
        paparazzi.snapshot {
            FoodBuzzTheme {
                OrderChatContent(
                    "FB-SUP-1042", {}, null,
                    List(30) { messages[it % 2].copy(id = "m$it", createdAt = 1797000000000L + it * 60000L,
                        body = if (it == 28) "Delivery instructions ".repeat(35) else "Message $it") },
                    null, emptyList(), null, {}, "First line\nSecond line\nThird line\nFourth line\nFifth line",
                    {}, {}, false, false, null, {},
                    bottomInsets = WindowInsets(bottom = 320.dp).union(WindowInsets(bottom = 48.dp)),
                )
            }
        }
    }

    @Test
    fun singleMessageWithGestureBar() {
        paparazzi.snapshot {
            FoodBuzzTheme {
                Box(Modifier.size(360.dp, 800.dp)) {
                    OrderChatContent(
                        "FB-CHAT", {}, null, listOf(messages[1].copy(body = "hi")),
                        null, emptyList(), null, {}, "", {}, {}, false, false, null, {},
                        bottomInsets = WindowInsets(top = 35.dp, bottom = 24.dp),
                    )
                }
            }
        }
    }

    @Test fun selectedShopOnly() {
        val state = LazyListState()
        paparazzi.snapshot {
            FoodBuzzTheme {
                OrderChatContent("FB-SHOPS", {}, null, messages + messages[1].copy(id = "other", vendorOrderId = "sub-1"),
                    null, vendors, "sub-2", {}, "", {}, {}, false, false, null, {}, listState = state)
            }
        }
        assertEquals(listOf("m3"), state.layoutInfo.visibleItemsInfo.map { it.key })
    }

    @Test
    fun chatKeyboardAndNavigationOverlap() {
        paparazzi.snapshot {
            FoodBuzzTheme {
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
            FoodBuzzTheme {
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
            FoodBuzzTheme {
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
            FoodBuzzTheme {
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

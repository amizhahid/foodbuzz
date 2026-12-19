package com.foodbuzz.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.foodbuzz.data.ApiClient
import com.foodbuzz.data.ApiException
import com.foodbuzz.data.ChatMessage
import com.foodbuzz.data.ChatVendor
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private fun chatRoleLabel(role: String): String = when (role) {
    "customer" -> "Customer"
    "rider" -> "Rider"
    "restaurant" -> "Restaurant"
    "admin" -> "FoodBuzz support"
    else -> role
}

/**
 * In-memory conversation cache (Test 23): navigating away and returning to
 * the same order chat restores the last loaded messages/vendors instantly
 * and refreshes incrementally from the existing cursor, instead of showing
 * an empty state while the full history reloads.
 */
private object ChatConversationCache {
    val byTarget = mutableMapOf<String, Pair<List<ChatMessage>, List<ChatVendor>>>()
}

@Composable
private fun ChatTargetChip(label: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(if (selected) Maroon else Color.White)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 7.dp),
    ) {
        Text(
            label,
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold,
            color = if (selected) Color.White else Color(0xFF4A4450),
            maxLines = 1,
        )
    }
}

/**
 * Full-screen order chat host (Item 7). [targetId] is a single order id, a
 * sub-order id (vendor thread), or a parent (multi-vendor) order id
 * (delivery thread for customer/rider/admin; restaurants use their sub id).
 * Null hides the dialog. Rendered as a Dialog so host screens need no
 * navigation changes: polls every 5s while open AND this workspace is
 * active AND resumed (AI1 M5/P5), sends append immediately (deduped by id),
 * and for a merged parent conversation lets the customer/rider reply either
 * to delivery updates or privately to a specific vendor thread.
 * [note] optionally discloses the conversation/privacy model under the
 * header (P5).
 */
@Composable
fun OrderChatDialog(
    targetId: String?,
    orderCode: String,
    onDismiss: () -> Unit,
    note: String? = null,
    isActive: Boolean = true,
) {
    // Hidden preserved workspaces keep the dialog out of composition and
    // cancel its poll. When the workspace becomes active again it reloads.
    if (targetId == null || !isActive) return
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        OrderChatScreen(
            targetId = targetId,
            orderCode = orderCode,
            onBack = onDismiss,
            note = note,
            isActive = isActive,
        )
    }
}

@Composable
fun OrderChatScreen(
    targetId: String,
    orderCode: String,
    onBack: () -> Unit,
    note: String? = null,
    isActive: Boolean = true,
) {
    val scope = rememberCoroutineScope()
    val cached = remember(targetId) { ChatConversationCache.byTarget[targetId] }
    var messages by remember(targetId) { mutableStateOf(cached?.first ?: emptyList()) }
    var vendors by remember(targetId) { mutableStateOf(cached?.second ?: emptyList()) }
    var selectedVendorOrderId by remember(targetId) { mutableStateOf<String?>(null) }
    var loading by remember(targetId) { mutableStateOf(cached == null) }
    var error by remember(targetId) { mutableStateOf<String?>(null) }
    var input by remember(targetId) { mutableStateOf("") }
    var sending by remember(targetId) { mutableStateOf(false) }
    var hasLoaded by remember(targetId) { mutableStateOf(cached != null) }
    // Optimistic outgoing bubble (Test 23): shown immediately on Send with a
    // Sending…/Not-sent caption until the server confirms (then replaced by
    // the real message) — the draft text is retained on failure for retry.
    var optimistic by remember(targetId) { mutableStateOf<ChatMessage?>(null) }
    // Bumped by Retry to restart the load effect with a fresh full fetch.
    var reloadTick by remember(targetId) { mutableStateOf(0) }
    // AI1 M3: retained client send key for the current draft text/thread;
    // reused across ambiguous retries until the server confirms the message.
    var pendingClientId by remember(targetId) { mutableStateOf<String?>(null) }
    var pendingClientText by remember(targetId) { mutableStateOf("") }
    var pendingClientVendorId by remember(targetId) { mutableStateOf<String?>(null) }
    val isActiveNow = rememberUpdatedState(isActive)

    // Persist every loaded snapshot so returning to this chat is instant.
    LaunchedEffect(messages, vendors, targetId) {
        ChatConversationCache.byTarget[targetId] = messages to vendors
    }

    fun appendFresh(fresh: List<ChatMessage>) {
        if (fresh.isEmpty()) return
        val known = messages.map { it.id }.toSet()
        messages = messages + fresh.filter { it.id !in known }
    }

    fun applyVendors(fresh: List<ChatVendor>) {
        vendors = fresh
        val selected = selectedVendorOrderId
        if (selected != null && fresh.none { it.vendorOrderId == selected }) {
            selectedVendorOrderId = null
        }
    }

    // AI1 M5/P5: poll only while this workspace is active AND RESUMED
    // (repeatOnLifecycle cancels the loop and any in-flight fetch when
    // hidden in a preserved workspace or backgrounded); composite cursor
    // (M4) passes the last message id so same-millisecond neighbours survive.
    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(targetId, lifecycleOwner, isActive, reloadTick) {
        if (!isActive) return@LaunchedEffect
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            if (!hasLoaded) {
                try {
                    val snapshot = ApiClient.fetchChatMessages(targetId, after = 0L)
                    messages = snapshot.messages
                    applyVendors(snapshot.vendors)
                    error = null
                    hasLoaded = true
                } catch (e: ApiException) {
                    error = friendlyError(e.code)
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    error = friendlyNetworkError(e)
                } finally {
                    loading = false
                }
            } else {
                // Returning to this workspace/resume: refresh immediately
                // using the existing cursor so new messages appear at once.
                try {
                    val last = messages.lastOrNull()
                    val snapshot = ApiClient.fetchChatMessages(
                        targetId,
                        after = last?.createdAt ?: 0L,
                        afterId = last?.id ?: "",
                    )
                    applyVendors(snapshot.vendors)
                    appendFresh(snapshot.messages)
                    error = null
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // Keep the loaded conversation on a failed refresh.
                }
            }
            while (isActiveNow.value) {
                delay(5_000L)
                if (!isActiveNow.value) break
                try {
                    val last = messages.lastOrNull()
                    val snapshot = ApiClient.fetchChatMessages(
                        targetId,
                        after = last?.createdAt ?: 0L,
                        afterId = last?.id ?: "",
                    )
                    applyVendors(snapshot.vendors)
                    appendFresh(snapshot.messages)
                    error = null
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // Poll failures stay silent: the conversation on screen is
                    // kept and the next tick retries.
                }
            }
        }
    }

    val selectedVendor = vendors.firstOrNull { it.vendorOrderId == selectedVendorOrderId }

    fun send() {
        val text = input.trim()
        if (text.isEmpty() || sending) return
        sending = true
        val vendorTarget = selectedVendorOrderId
        val clientId = if (
            pendingClientId != null && pendingClientText == text && pendingClientVendorId == vendorTarget
        ) {
            pendingClientId!!
        } else {
            java.util.UUID.randomUUID().toString().also {
                pendingClientId = it
                pendingClientText = text
                pendingClientVendorId = vendorTarget
            }
        }
        // Optimistic bubble first (Test 23): the sender sees their message
        // immediately; it is replaced by the server message on confirmation.
        optimistic = ChatMessage(
            id = "pending-$clientId",
            senderUserId = "",
            senderRole = "",
            body = text,
            createdAt = System.currentTimeMillis(),
            isMine = true,
            threadKind = if (vendorTarget != null) "vendor" else "order",
            vendorOrderId = vendorTarget,
            vendorName = selectedVendor?.restaurantName,
        )
        scope.launch {
            try {
                val sent = ApiClient.sendChatMessage(
                    targetId = targetId,
                    body = text,
                    clientMessageId = clientId,
                    vendorOrderId = vendorTarget,
                )
                pendingClientId = null
                pendingClientText = ""
                pendingClientVendorId = null
                optimistic = null
                appendFresh(listOf(sent))
                input = ""
                error = null
            } catch (e: ApiException) {
                // Keep the optimistic bubble + draft; caption switches to
                // "Not sent" and Send retries with the same client key.
                error = friendlyError(e.code)
            } catch (e: kotlinx.coroutines.CancellationException) {
                optimistic = null
                throw e
            } catch (e: Exception) {
                error = friendlyNetworkError(e)
            } finally {
                sending = false
            }
        }
    }

    key(targetId) {
        OrderChatContent(
            orderCode = orderCode,
            onBack = onBack,
            note = note,
            messages = messages,
            optimistic = optimistic,
            vendors = vendors,
            selectedVendorOrderId = selectedVendorOrderId,
            onSelectVendor = { selectedVendorOrderId = it },
            input = input,
            onInputChange = { input = it },
            onSend = { send() },
            sending = sending,
            loading = loading,
            error = error,
            onRetry = {
                loading = true
                error = null
                hasLoaded = false
                reloadTick++
            },
        )
    }
}

/**
 * Stateless chat layout (screenshot-tested): the shared unified
 * [FoodBuzzAppHeader], scrollable vendor chips, bottom-anchored messages
 * (latest message sits just above the composer with no dead space), and a
 * composer padded for IME + system navigation bars.
 */
@Composable
internal fun OrderChatContent(
    orderCode: String,
    onBack: () -> Unit,
    note: String?,
    messages: List<ChatMessage>,
    optimistic: ChatMessage?,
    vendors: List<ChatVendor>,
    selectedVendorOrderId: String?,
    onSelectVendor: (String?) -> Unit,
    input: String,
    onInputChange: (String) -> Unit,
    onSend: () -> Unit,
    sending: Boolean,
    loading: Boolean,
    error: String?,
    onRetry: () -> Unit,
    bottomInsets: WindowInsets = WindowInsets.ime.union(WindowInsets.navigationBars),
) {
    val listState = rememberLazyListState()
    val selectedVendor = vendors.firstOrNull { it.vendorOrderId == selectedVendorOrderId }
    val displayMessages = messages + listOfNotNull(optimistic)

    // Latest message stays visible whenever content grows.
    LaunchedEffect(displayMessages.size) {
        if (displayMessages.isNotEmpty()) {
            listState.animateScrollToItem(displayMessages.lastIndex)
        }
    }

    Surface(modifier = Modifier.fillMaxSize(), color = Color(0xFFF7F3EE)) {
        Column(modifier = Modifier.fillMaxSize().statusBarsPadding().windowInsetsPadding(bottomInsets)) {
            // Exact shared unified header (same component as every other
            // screen) — burgundy branding, back affordance, order context.
            FoodBuzzAppHeader(
                title = "Chat",
                titleIcon = FoodBuzzIcons.Chat,
                subtitle = orderCode,
                onBack = onBack,
            )
            note?.let {
                Text(
                    it,
                    fontSize = 11.5.sp,
                    color = Color(0xFF756B78),
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                )
            }
            if (vendors.isNotEmpty()) {
                Column(modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
                    Text(
                        if (selectedVendor != null) {
                            "Replying privately to ${selectedVendor.restaurantName?.takeIf { it.isNotBlank() } ?: "restaurant"}"
                        } else {
                            "Replying to delivery updates"
                        },
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = Color(0xFF756B78),
                        modifier = Modifier.padding(horizontal = 16.dp),
                    )
                    Spacer(Modifier.height(6.dp))
                    // Horizontally scrollable chips: LazyRow lays them out
                    // off-screen instead of clipping at the padding edge.
                    LazyRow(
                        modifier = Modifier.fillMaxWidth(),
                        contentPadding = PaddingValues(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        item(key = "delivery") {
                            ChatTargetChip(
                                label = "Delivery updates",
                                selected = selectedVendorOrderId == null,
                                onClick = { onSelectVendor(null) },
                            )
                        }
                        items(vendors, key = { it.vendorOrderId }) { vendor ->
                            ChatTargetChip(
                                label = vendor.restaurantName?.takeIf { it.isNotBlank() } ?: "Restaurant",
                                selected = selectedVendorOrderId == vendor.vendorOrderId,
                                onClick = { onSelectVendor(vendor.vendorOrderId) },
                            )
                        }
                    }
                }
            }
            when {
                loading && messages.isEmpty() && optimistic == null -> Box(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    contentAlignment = Alignment.Center,
                ) {
                    BrandLoader()
                }

                error != null && messages.isEmpty() && optimistic == null -> Column(
                    modifier = Modifier.weight(1f).fillMaxWidth().padding(horizontal = 32.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Text(
                        "Couldn't load this conversation",
                        fontSize = 16.sp,
                        fontWeight = FontWeight.ExtraBold,
                        color = Color(0xFF390014),
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(error, fontSize = 13.5.sp, color = Color(0xFF756B78))
                    Spacer(Modifier.height(10.dp))
                    TextButton(onClick = onRetry) {
                        Text("Retry", fontWeight = FontWeight.Bold, color = Maroon)
                    }
                }

                displayMessages.isEmpty() -> Box(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        "No messages yet. Say hello — the other side replies here.",
                        fontSize = 14.sp,
                        color = Color(0xFF756B78),
                        modifier = Modifier.padding(horizontal = 32.dp),
                    )
                }

                else -> {
                    if (error != null) {
                        ErrorText(error)
                    }
                    // Bottom-anchored conversation (Test 23): the spacer
                    // absorbs dead space above short histories so the latest
                    // message sits directly above the composer; long threads
                    // scroll inside the LazyColumn as before.
                    Column(
                        modifier = Modifier.weight(1f).fillMaxWidth().padding(horizontal = 12.dp),
                    ) {
                        Spacer(Modifier.weight(1f))
                        LazyColumn(
                            state = listState,
                            modifier = Modifier.fillMaxWidth().weight(1f, fill = false),
                            contentPadding = PaddingValues(vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                        items(displayMessages, key = { it.id }) { message ->
                            val mine = message.isMine
                            val isPending = message.id.startsWith("pending-")
                            val vendorThread = message.threadKind == "vendor" && !message.vendorOrderId.isNullOrBlank()
                            val vendorLabel = message.vendorName?.takeIf { it.isNotBlank() } ?: "Restaurant"
                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalAlignment = if (mine) Alignment.End else Alignment.Start,
                            ) {
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(16.dp))
                                        .background(if (mine) Maroon else Color.White)
                                        .padding(horizontal = 13.dp, vertical = 9.dp),
                                ) {
                                    Text(
                                        message.body,
                                        fontSize = 14.5.sp,
                                        lineHeight = 19.sp,
                                        color = if (mine) Color.White else Color(0xFF24152A),
                                    )
                                }
                                Spacer(Modifier.height(3.dp))
                                Text(
                                    if (isPending) {
                                        if (sending) "Sending…" else "Not sent — tap Send to retry"
                                    } else {
                                        listOfNotNull(
                                            chatRoleLabel(message.senderRole),
                                            if (vendorThread) "Private · $vendorLabel" else null,
                                            formatTime(message.createdAt),
                                        ).joinToString(" · ")
                                    },
                                    fontSize = 11.sp,
                                    color = if (isPending && !sending) Color(0xFFB3261E) else Color(0xFF756B78),
                                )
                                if (!isPending && vendorThread && selectedVendorOrderId != message.vendorOrderId) {
                                    Text(
                                        "↩ Reply privately to $vendorLabel",
                                        fontSize = 11.5.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = Maroon,
                                        modifier = Modifier
                                            .padding(top = 1.dp)
                                            .clip(RoundedCornerShape(8.dp))
                                            .clickable { onSelectVendor(message.vendorOrderId) }
                                            .padding(horizontal = 6.dp, vertical = 3.dp),
                                    )
                                }
                            }
                        }
                        }
                    }
                }
            }
            // Composer: lifted above the keyboard (IME) and the system
            // navigation bar so it is never obscured (Test 23 field report).
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color.White)
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = input,
                    onValueChange = onInputChange,
                    modifier = Modifier.weight(1f),
                    placeholder = {
                        Text(
                            when {
                                selectedVendor != null ->
                                    "Message ${selectedVendor.restaurantName?.takeIf { it.isNotBlank() } ?: "restaurant"} privately…"
                                vendors.isNotEmpty() -> "Message delivery updates…"
                                else -> "Type a message…"
                            },
                        )
                    },
                    maxLines = 3,
                )
                Box(
                    modifier = Modifier
                        .height(48.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .background(Maroon)
                        .clickable(enabled = !sending && input.isNotBlank()) { onSend() }
                        .padding(horizontal = 18.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(if (sending) "…" else "Send", fontSize = 14.5.sp, fontWeight = FontWeight.Bold, color = Color.White)
                }
            }
        }
    }
}

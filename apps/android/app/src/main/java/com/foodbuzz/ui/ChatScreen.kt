package com.foodbuzz.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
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
    val listState = rememberLazyListState()
    var messages by remember(targetId) { mutableStateOf<List<ChatMessage>>(emptyList()) }
    var vendors by remember(targetId) { mutableStateOf<List<ChatVendor>>(emptyList()) }
    var selectedVendorOrderId by remember(targetId) { mutableStateOf<String?>(null) }
    var loading by remember(targetId) { mutableStateOf(true) }
    var error by remember(targetId) { mutableStateOf<String?>(null) }
    var input by remember(targetId) { mutableStateOf("") }
    var sending by remember(targetId) { mutableStateOf(false) }
    var hasLoaded by remember(targetId) { mutableStateOf(false) }
    // AI1 M3: retained client send key for the current draft text/thread;
    // reused across ambiguous retries until the server confirms the message.
    var pendingClientId by remember(targetId) { mutableStateOf<String?>(null) }
    var pendingClientText by remember(targetId) { mutableStateOf("") }
    var pendingClientVendorId by remember(targetId) { mutableStateOf<String?>(null) }
    val isActiveNow = rememberUpdatedState(isActive)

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
    LaunchedEffect(targetId, lifecycleOwner, isActive) {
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

    LaunchedEffect(messages.size) {
        if (messages.isNotEmpty()) {
            listState.animateScrollToItem(messages.lastIndex)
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
                appendFresh(listOf(sent))
                input = ""
                error = null
            } catch (e: ApiException) {
                error = friendlyError(e.code)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                error = friendlyNetworkError(e)
            } finally {
                sending = false
            }
        }
    }

    Surface(modifier = Modifier.fillMaxSize(), color = Color(0xFFF7F3EE)) {
        Column(modifier = Modifier.fillMaxSize()) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .size(42.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .clickable { onBack() },
                    contentAlignment = Alignment.Center,
                ) {
                    FoodBuzzIcon(FoodBuzzIcons.Back, tint = Maroon, size = 21.dp)
                }
                Spacer(Modifier.width(4.dp))
                Column {
                    Text("Chat", fontSize = 18.sp, fontWeight = FontWeight.ExtraBold, color = Color(0xFF24152A))
                    Text(orderCode, fontSize = 13.sp, color = Color(0xFF756B78))
                    note?.let {
                        Text(it, fontSize = 11.5.sp, color = Color(0xFF756B78), modifier = Modifier.padding(top = 2.dp))
                    }
                }
            }
            if (vendors.isNotEmpty()) {
                Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)) {
                    Text(
                        if (selectedVendor != null) {
                            "Replying privately to ${selectedVendor.restaurantName?.takeIf { it.isNotBlank() } ?: "restaurant"}"
                        } else {
                            "Replying to delivery updates"
                        },
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = Color(0xFF756B78),
                    )
                    Spacer(Modifier.height(6.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        ChatTargetChip(
                            label = "Delivery updates",
                            selected = selectedVendorOrderId == null,
                            onClick = { selectedVendorOrderId = null },
                        )
                        vendors.forEach { vendor ->
                            ChatTargetChip(
                                label = vendor.restaurantName?.takeIf { it.isNotBlank() } ?: "Restaurant",
                                selected = selectedVendorOrderId == vendor.vendorOrderId,
                                onClick = { selectedVendorOrderId = vendor.vendorOrderId },
                            )
                        }
                    }
                }
            }
            ErrorText(error)
            if (loading) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    BrandLoader()
                }
            } else if (messages.isEmpty()) {
                Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Text(
                        "No messages yet. Say hello — the other side replies here.",
                        fontSize = 14.sp,
                        color = Color(0xFF756B78),
                        modifier = Modifier.padding(horizontal = 32.dp),
                    )
                }
            } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.weight(1f).fillMaxWidth().padding(horizontal = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(messages, key = { it.id }) { message ->
                        val mine = message.isMine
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
                                listOfNotNull(
                                    chatRoleLabel(message.senderRole),
                                    if (vendorThread) "Private · $vendorLabel" else null,
                                    formatTime(message.createdAt),
                                ).joinToString(" · "),
                                fontSize = 11.sp,
                                color = Color(0xFF756B78),
                            )
                            if (vendorThread && selectedVendorOrderId != message.vendorOrderId) {
                                Text(
                                    "↩ Reply privately to $vendorLabel",
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = Maroon,
                                    modifier = Modifier
                                        .padding(top = 1.dp)
                                        .clip(RoundedCornerShape(8.dp))
                                        .clickable { selectedVendorOrderId = message.vendorOrderId }
                                        .padding(horizontal = 6.dp, vertical = 3.dp),
                                )
                            }
                        }
                    }
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = input,
                    onValueChange = { input = it },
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
                        .clickable(enabled = !sending && input.isNotBlank()) { send() }
                        .padding(horizontal = 18.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(if (sending) "…" else "Send", fontSize = 14.5.sp, fontWeight = FontWeight.Bold, color = Color.White)
                }
            }
        }
    }
}

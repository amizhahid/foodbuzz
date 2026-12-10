package com.foodbuzz.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.material3.AlertDialog
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.foodbuzz.data.ApiClient
import com.foodbuzz.data.ApiException
import com.foodbuzz.data.Order
import com.foodbuzz.data.PartnerMenuItem
import com.foodbuzz.data.PartnerRestaurant
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Restaurant partner mobile app: order board (with payment gate), own-rider
 * assignment + tracking links, menu availability, open/closed toggle.
 * Uses the same /v1/partner APIs as the web dashboard.
 */
@Composable
fun RestaurantMobileScreen(
    email: String,
    onLogout: () -> Unit,
    onSwitchWorkspace: (() -> Unit)? = null,
) {
    var restaurant by remember { mutableStateOf<PartnerRestaurant?>(null) }
    var notPartner by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var orders by remember { mutableStateOf<List<Order>>(emptyList()) }
    var deliveredTotal by remember { mutableStateOf(0) }
    var editingItem by remember { mutableStateOf<PartnerMenuItem?>(null) }
    var priceText by remember { mutableStateOf("") }
    var showHistory by remember { mutableStateOf(false) }
    var menuItems by remember { mutableStateOf<List<PartnerMenuItem>>(emptyList()) }
    var busyId by remember { mutableStateOf<String?>(null) }
    var riderInputs by remember { mutableStateOf<Map<String, Pair<String, String>>>(emptyMap()) }
    var trackingLinks by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    val scope = rememberCoroutineScope()

    suspend fun loadOrders() {
        runCatching {
            orders = ApiClient.fetchPartnerOrders(if (showHistory) "history" else "active")
        }
    }

    suspend fun loadAll() {
        error = null
        try {
            restaurant = ApiClient.fetchPartnerRestaurant()
            notPartner = false
            loadOrders()
            runCatching { deliveredTotal = ApiClient.fetchPartnerOrders("history").size }
            runCatching { menuItems = ApiClient.fetchPartnerMenu().items }
        } catch (e: ApiException) {
            if (e.code == "not_a_partner") notPartner = true else error = friendlyError(e.code)
        } catch (e: Exception) {
            error = e.message ?: "Couldn't load your restaurant"
        } finally {
            loading = false
        }
    }

    LaunchedEffect(Unit) { loadAll() }
    LaunchedEffect(showHistory) {
        if (restaurant != null) loadOrders()
    }
    // Gentle polling for new orders while the board is open.
    LaunchedEffect(Unit) {
        while (true) {
            delay(20_000)
            if (restaurant != null) loadOrders()
        }
    }

    fun transition(orderId: String, action: String, riderName: String? = null, riderPhone: String? = null) {
        busyId = orderId
        error = null
        scope.launch {
            try {
                ApiClient.partnerTransition(
                    orderId = orderId,
                    action = action,
                    prepTimeMin = if (action == "accept") 25 else null,
                    riderName = riderName,
                    riderPhone = riderPhone,
                )
                loadOrders()
            } catch (e: ApiException) {
                error = when (e.code) {
                    "payment_not_verified" -> "Waiting for the customer's bKash/Nagad payment to be verified by admin."
                    else -> friendlyError(e.code)
                }
            } catch (e: Exception) {
                error = e.message ?: "Action failed"
            } finally {
                busyId = null
            }
        }
    }

    Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Column {
                LogoWordmark(subtitle = "Restaurant partner • $email", markSize = 38.dp)
            }
            if (onSwitchWorkspace != null) {
                TextButton(onClick = onSwitchWorkspace) { Text("Workspaces") }
            }
            TextButton(onClick = onLogout) { Text("Logout") }
        }
        Spacer(Modifier.height(8.dp))
        ErrorText(error)

        when {
            loading -> CircularProgressIndicator()
            notPartner -> Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text("No restaurant linked", fontWeight = FontWeight.Bold)
                    Text("This account isn't the owner of a FoodBuzz restaurant yet. Ask FoodBuzz ops to link your restaurant, then sign in again.")
                }
            }
            restaurant != null -> {
                val rest = restaurant!!
                LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    item {
                        Card(modifier = Modifier.fillMaxWidth()) {
                            Column(modifier = Modifier.padding(16.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(rest.name, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                                        Text(
                                            "${rest.deliveryMode} delivery • commission ${rest.commissionPercent}%",
                                            fontSize = 13.sp,
                                        )
                                        Text(if (rest.isOpen) "Open now" else "Closed", fontSize = 13.sp)
                                    }
                                    Switch(
                                        checked = rest.isOpen,
                                        onCheckedChange = { checked ->
                                            scope.launch {
                                                runCatching { restaurant = ApiClient.setPartnerOpen(checked) }
                                                    .onFailure { e ->
                                                        error = (e as? ApiException)?.let { friendlyError(it.code) } ?: e.message
                                                    }
                                            }
                                        },
                                    )
                                }
                                Spacer(Modifier.height(14.dp))
                                Row(modifier = Modifier.fillMaxWidth()) {
                                    Column(
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        modifier = Modifier.weight(1f),
                                    ) {
                                        Text(if (showHistory) "—" else "${orders.size}", fontSize = 19.sp, fontWeight = FontWeight.ExtraBold)
                                        Text("Active orders", fontSize = 11.5.sp, color = Color(0xFF756B78))
                                    }
                                    Column(
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        modifier = Modifier.weight(1f),
                                    ) {
                                        Text("$deliveredTotal", fontSize = 19.sp, fontWeight = FontWeight.ExtraBold)
                                        Text("Delivered", fontSize = 11.5.sp, color = Color(0xFF756B78))
                                    }
                                    Column(
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        modifier = Modifier.weight(1f),
                                    ) {
                                        Text("${menuItems.size}", fontSize = 19.sp, fontWeight = FontWeight.ExtraBold)
                                        Text("Menu items", fontSize = 11.5.sp, color = Color(0xFF756B78))
                                    }
                                }
                            }
                        }
                    }
                    item {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(enabled = showHistory, onClick = { showHistory = false }) { Text("Active orders") }
                            Button(enabled = !showHistory, onClick = { showHistory = true }) { Text("History") }
                            TextButton(onClick = { scope.launch { loadAll() } }) { Text("Refresh") }
                        }
                    }
                    if (orders.isEmpty()) {
                        item { Text(if (showHistory) "No past orders." else "No active orders right now.") }
                    }
                    items(orders, key = { it.id }) { order ->
                        PartnerOrderCard(
                            order = order,
                            busy = busyId == order.id,
                            riderName = riderInputs[order.id]?.first ?: order.restaurantRiderName.orEmpty(),
                            riderPhone = riderInputs[order.id]?.second ?: order.restaurantRiderPhone.orEmpty(),
                            onRiderChange = { name, phone ->
                                riderInputs = riderInputs + (order.id to (name to phone))
                            },
                            trackingLink = trackingLinks[order.id],
                            onAction = { action -> transition(order.id, action) },
                            onAssignRider = { name, phone ->
                                transition(order.id, "assign-rider", name, phone)
                            },
                            onTrackingLink = {
                                scope.launch {
                                    runCatching { ApiClient.generateTrackingLink(order.id) }
                                        .onSuccess { path -> trackingLinks = trackingLinks + (order.id to path) }
                                        .onFailure { e ->
                                            error = (e as? ApiException)?.let { friendlyError(it.code) } ?: e.message
                                        }
                                }
                            },
                        )
                    }
                    item {
                        Spacer(Modifier.height(4.dp))
                        Text("Menu", fontSize = 18.sp, fontWeight = FontWeight.Bold)
                    }
                    if (menuItems.isEmpty()) {
                        item { Text("No menu items yet — add them from the web dashboard.") }
                    }
                    items(menuItems, key = { it.id }) { item ->
                        Card(modifier = Modifier.fillMaxWidth()) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(12.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(item.name, fontWeight = FontWeight.Bold)
                                    TextButton(onClick = {
                                        editingItem = item
                                        priceText = (item.pricePoisha / 100).toString()
                                    }) {
                                        Text("✎ ${formatTaka(item.pricePoisha)}", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = PandaPink)
                                    }
                                }
                                Text(if (item.isAvailable) "Available" else "Hidden", fontSize = 13.sp)
                                Switch(
                                    checked = item.isAvailable,
                                    onCheckedChange = { checked ->
                                        scope.launch {
                                            runCatching {
                                                ApiClient.setPartnerItemAvailable(item.id, checked)
                                                menuItems = ApiClient.fetchPartnerMenu().items
                                            }.onFailure { e ->
                                                error = (e as? ApiException)?.let { friendlyError(it.code) } ?: e.message
                                            }
                                        }
                                    },
                                )
                            }
                        }
                    }
                    item { Spacer(Modifier.height(16.dp)) }
                }
            }
        }
    }

    editingItem?.let { item ->
        AlertDialog(
            onDismissRequest = { editingItem = null },
            title = { Text("Edit price") },
            text = {
                Column {
                    Text(item.name, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(10.dp))
                    OutlinedTextField(
                        value = priceText,
                        onValueChange = { priceText = it },
                        label = { Text("Price (taka)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val poisha = Math.round((priceText.trim().toDoubleOrNull() ?: 0.0) * 100).toInt()
                    if (poisha <= 0) {
                        error = "Please enter a valid price in taka, e.g. 350 or 349.50."
                    } else {
                        scope.launch {
                            try {
                                ApiClient.patchPartnerMenuItemPrice(item.id, poisha)
                                editingItem = null
                                menuItems = ApiClient.fetchPartnerMenu().items
                            } catch (e: ApiException) {
                                error = friendlyError(e.code)
                            } catch (e: Exception) {
                                error = e.message ?: "Couldn't update price"
                            }
                        }
                    }
                }) { Text("Save") }
            },
            dismissButton = {
                TextButton(onClick = { editingItem = null }) { Text("Cancel") }
            },
        )
    }
}

@Composable
private fun PartnerOrderCard(
    order: Order,
    busy: Boolean,
    riderName: String,
    riderPhone: String,
    onRiderChange: (String, String) -> Unit,
    trackingLink: String?,
    onAction: (String) -> Unit,
    onAssignRider: (String, String) -> Unit,
    onTrackingLink: () -> Unit,
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(order.orderCode, fontWeight = FontWeight.Bold)
                Text(formatTaka(order.totalPoisha), fontWeight = FontWeight.Bold)
            }
            Text("${order.customerName ?: "Customer"} • ${order.customerPhone ?: ""}", fontSize = 13.sp)
            Text("${orderStatusLabel(order.status)} • ${paymentStatusLabel(order.paymentStatus)}", fontSize = 13.sp)
            Text(formatTime(order.placedAt), fontSize = 12.sp)
            for (item in order.items) {
                Text("${item.qty} × ${item.name} — ${formatTaka(item.lineTotalPoisha)}", fontSize = 14.sp)
            }
            order.addressText?.let { Text(it, fontSize = 13.sp) }

            if (order.status == "ready" && order.deliveryType == "restaurant") {
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = riderName,
                    onValueChange = { onRiderChange(it, riderPhone) },
                    label = { Text("Your rider's name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(6.dp))
                OutlinedTextField(
                    value = riderPhone,
                    onValueChange = { onRiderChange(riderName, it) },
                    label = { Text("Rider phone") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(
                        enabled = !busy && riderName.isNotBlank() && riderPhone.isNotBlank(),
                        onClick = { onAssignRider(riderName.trim(), riderPhone.trim()) },
                    ) { Text("Assign rider") }
                    TextButton(enabled = !busy, onClick = onTrackingLink) { Text("Tracking link") }
                }
                trackingLink?.let { Text("Send rider: $it", fontSize = 13.sp) }
                if (order.restaurantRiderName != null) {
                    Text("Rider: ${order.restaurantRiderName}", fontSize = 13.sp)
                }
            }
            if (order.status == "ready" && order.deliveryType == "platform") {
                Text(
                    if (order.riderId != null) "FoodBuzz rider assigned — they'll pick up from you."
                    else "Waiting for FoodBuzz dispatch…",
                    fontSize = 13.sp,
                )
            }

            val awaitingPayment = order.paymentMethod != "cod" && order.paymentStatus != "paid"
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                when (order.status) {
                    "placed" -> {
                        Button(enabled = !busy && !awaitingPayment, onClick = { onAction("accept") }) { Text("Accept") }
                        TextButton(enabled = !busy, onClick = { onAction("reject") }) { Text("Reject") }
                    }
                    "accepted" -> Button(enabled = !busy, onClick = { onAction("preparing") }) { Text("Start preparing") }
                    "preparing" -> Button(enabled = !busy, onClick = { onAction("ready") }) { Text("Mark ready") }
                    "ready" -> if (order.deliveryType == "restaurant") {
                        Button(
                            enabled = !busy && order.restaurantRiderName != null,
                            onClick = { onAction("handover") },
                        ) { Text("Hand over to rider") }
                    }
                    "picked_up" -> Button(enabled = !busy, onClick = { onAction("on-the-way") }) { Text("On the way") }
                    "on_the_way" -> Button(enabled = !busy, onClick = { onAction("delivered") }) { Text("Mark delivered") }
                }
            }
            if (order.status == "placed" && awaitingPayment) {
                Text("Waiting for admin to verify the customer's ${order.paymentMethod.uppercase()} payment.", fontSize = 13.sp)
            }
        }
    }
}

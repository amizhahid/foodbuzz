package com.foodbuzz.ui

import com.foodbuzz.data.AdminUser
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.foodbuzz.data.AdminPaymentClaim
import com.foodbuzz.data.AdminRider
import com.foodbuzz.data.AdminRestaurant
import com.foodbuzz.data.AdminStats
import com.foodbuzz.data.ApiClient
import com.foodbuzz.data.ApiException
import com.foodbuzz.data.Order
import kotlinx.coroutines.launch

private enum class AdminTab { Payments, Orders, Riders, Restaurants, Customers }

/**
 * Admin mobile app: payment verification, dispatch, rider verification.
 * Uses the same /v1/admin APIs as the web console. Requires role=admin.
 */
@Composable
fun AdminMobileScreen(
    email: String,
    onLogout: () -> Unit,
    onSwitchWorkspace: (() -> Unit)? = null,
) {
    var stats by remember { mutableStateOf<AdminStats?>(null) }
    var claims by remember { mutableStateOf<List<AdminPaymentClaim>>(emptyList()) }
    var orders by remember { mutableStateOf<List<Order>>(emptyList()) }
    var riders by remember { mutableStateOf<List<AdminRider>>(emptyList()) }
    var restaurants by remember { mutableStateOf<List<AdminRestaurant>>(emptyList()) }
    var users by remember { mutableStateOf<List<AdminUser>>(emptyList()) }
    var searchQuery by remember { mutableStateOf("") }
    var tab by remember { mutableStateOf(AdminTab.Payments) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var busyId by remember { mutableStateOf<String?>(null) }
    var confirmCancelId by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    suspend fun loadAll() {
        error = null
        try {
            stats = ApiClient.fetchAdminStats()
            claims = ApiClient.fetchAdminPaymentClaims()
            orders = ApiClient.fetchAdminOrders()
            riders = ApiClient.fetchAdminRiders()
            restaurants = ApiClient.fetchAdminRestaurants()
            runCatching { users = ApiClient.fetchAdminUsers(searchQuery) }
        } catch (e: ApiException) {
            error = if (e.code == "admin_only") {
                "This account is not an admin. Sign in with an admin email (role=admin)."
            } else {
                friendlyError(e.code)
            }
        } catch (e: Exception) {
            error = e.message ?: "Couldn't load admin data"
        } finally {
            loading = false
        }
    }

    LaunchedEffect(Unit) { loadAll() }

    fun act(id: String, block: suspend () -> Unit) {
        busyId = id
        error = null
        scope.launch {
            try {
                block()
                loadAll()
            } catch (e: ApiException) {
                error = friendlyError(e.code)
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
                LogoWordmark(subtitle = "Admin workspace • $email", markSize = 38.dp)
            }
            if (onSwitchWorkspace != null) {
                TextButton(onClick = onSwitchWorkspace) { Text("Workspaces") }
            }
            TextButton(onClick = onLogout) { Text("Logout") }
        }
        Spacer(Modifier.height(8.dp))
        ErrorText(error)

        if (loading) {
            CircularProgressIndicator()
            return@Column
        }

        stats?.let { s ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                StatMini(modifier = Modifier.weight(1f), label = "Orders 24h", value = "${s.ordersToday}")
                StatMini(modifier = Modifier.weight(1f), label = "To verify", value = "${s.pendingClaims}")
                StatMini(modifier = Modifier.weight(1f), label = "Active", value = "${s.activeOrders}")
                StatMini(modifier = Modifier.weight(1f), label = "Riders on", value = "${s.ridersOnline}")
            }
            Spacer(Modifier.height(4.dp))
            Text(
                "Paid revenue ${formatTaka(s.paidRevenuePoisha)} • COD outstanding ${formatTaka(s.codDuePoisha)}",
                fontSize = 13.sp,
            )
        }

        if (orders.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Text("Recent orders by status", fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(6.dp))
                    for ((status, group) in orders.groupBy { it.status }.entries.sortedByDescending { it.value.size }) {
                        Row(modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
                            Text(orderStatusLabel(status), modifier = Modifier.weight(1f), fontSize = 13.5.sp)
                            Text("${group.size}", fontWeight = FontWeight.Bold, fontSize = 13.5.sp)
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
            for (t in AdminTab.entries) {
                Button(
                    onClick = { tab = t },
                    enabled = tab != t,
                    modifier = Modifier.weight(1f),
                ) { Text(t.name, fontSize = 12.sp) }
            }
        }
        Spacer(Modifier.height(6.dp))
        TextButton(onClick = { scope.launch { loading = true; loadAll() } }) { Text("Refresh") }

        if (tab == AdminTab.Riders || tab == AdminTab.Restaurants || tab == AdminTab.Customers) {
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    label = { Text("Search name or email") },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
                Button(onClick = {
                    scope.launch {
                        loadAll()
                    }
                }) { Text("Search") }
            }
        }

        val visibleRiders = if (searchQuery.isBlank()) {
            riders
        } else {
            riders.filter {
                it.name?.contains(searchQuery, ignoreCase = true) == true ||
                    it.email.contains(searchQuery, ignoreCase = true)
            }
        }
        val visibleRestaurants = if (searchQuery.isBlank()) {
            restaurants
        } else {
            restaurants.filter {
                it.name.contains(searchQuery, ignoreCase = true) ||
                    it.ownerEmail?.contains(searchQuery, ignoreCase = true) == true
            }
        }

        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            when (tab) {
                AdminTab.Payments -> {
                    if (claims.isEmpty()) {
                        item { Text("No payments waiting for verification. 🎉") }
                    }
                    items(claims, key = { it.id }) { claim ->
                        Card(modifier = Modifier.fillMaxWidth()) {
                            Column(modifier = Modifier.padding(12.dp)) {
                                Text("${claim.orderCode} • ${claim.method.uppercase()} • ${formatTaka(claim.amountPoisha)}", fontWeight = FontWeight.Bold)
                                Text("TrxID: ${claim.trxId} • From: ${claim.senderNumber ?: "—"}", fontSize = 13.sp)
                                Text("${claim.customerEmail ?: ""} • ${claim.restaurantName}", fontSize = 13.sp)
                                Text(formatTime(claim.createdAt), fontSize = 12.sp)
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Button(
                                        enabled = busyId != claim.id,
                                        onClick = { act(claim.id) { ApiClient.verifyPaymentClaim(claim.id) } },
                                    ) { Text("Verify") }
                                    Button(
                                        enabled = busyId != claim.id,
                                        onClick = { act(claim.id) { ApiClient.rejectPaymentClaim(claim.id) } },
                                    ) { Text("Reject") }
                                }
                            }
                        }
                    }
                }
                AdminTab.Orders -> {
                    if (orders.isEmpty()) {
                        item { Text("No orders loaded.") }
                    }
                    items(orders, key = { it.id }) { order ->
                        Card(modifier = Modifier.fillMaxWidth()) {
                            Column(modifier = Modifier.padding(12.dp)) {
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                    Text(order.orderCode, fontWeight = FontWeight.Bold)
                                    Text(formatTaka(order.totalPoisha), fontWeight = FontWeight.Bold)
                                }
                                Text(order.restaurantName, fontSize = 13.sp)
                                Text(orderStatusLabel(order.status), fontSize = 13.sp)
                                Text(
                                    "${order.deliveryType} • ${order.paymentMethod.uppercase()}/${order.paymentStatus}" +
                                        (if (order.riderId != null) " • rider assigned" else ""),
                                    fontSize = 13.sp,
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    if (order.deliveryType == "platform" &&
                                        order.status in listOf("accepted", "preparing", "ready") &&
                                        order.riderId == null
                                    ) {
                                        Button(
                                            enabled = busyId != order.id,
                                            onClick = { act(order.id) { ApiClient.autoDispatch(order.id) } },
                                        ) { Text("Auto-dispatch") }
                                    }
                                    if (order.status !in listOf("delivered", "cancelled", "rejected")) {
                                        TextButton(
                                            enabled = busyId != order.id,
                                            onClick = {
                                                if (confirmCancelId == order.id) {
                                                    act(order.id) { ApiClient.cancelAdminOrder(order.id) }
                                                    confirmCancelId = null
                                                } else {
                                                    confirmCancelId = order.id
                                                }
                                            },
                                        ) {
                                            Text(if (confirmCancelId == order.id) "Tap again to cancel" else "Cancel")
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                AdminTab.Riders -> {
                    if (riders.isEmpty()) {
                        item { Text("No riders registered yet.") }
                    }
                    items(visibleRiders, key = { it.id }) { rider ->
                        Card(modifier = Modifier.fillMaxWidth()) {
                            Column(modifier = Modifier.padding(12.dp)) {
                                Text(rider.name ?: rider.email, fontWeight = FontWeight.Bold)
                                Text("${rider.email} • ${rider.phone ?: ""}", fontSize = 13.sp)
                                Text(
                                    "${rider.vehicleType ?: "Vehicle"} ${rider.vehicleNumber ?: ""} • " +
                                        "${if (rider.isOnline) "Online" else "Offline"} • " +
                                        "${if (rider.isVerified) "Verified" else "Unverified"}" +
                                        if (!rider.isActive) " • Inactive" else "",
                                    fontSize = 13.sp,
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    TextButton(
                                        enabled = busyId != rider.id,
                                        onClick = { act(rider.id) { ApiClient.patchAdminRider(rider.id, isVerified = !rider.isVerified) } },
                                    ) { Text(if (rider.isVerified) "Unverify" else "Verify") }
                                    TextButton(
                                        enabled = busyId != rider.id,
                                        onClick = { act(rider.id) { ApiClient.patchAdminRider(rider.id, isActive = !rider.isActive) } },
                                    ) { Text(if (rider.isActive) "Deactivate" else "Activate") }
                                }
                            }
                        }
                    }
                }
                AdminTab.Customers -> {
                    if (users.isEmpty()) {
                        item { Text("No customers found.") }
                    }
                    items(users, key = { it.id }) { user ->
                        Card(modifier = Modifier.fillMaxWidth()) {
                            Column(modifier = Modifier.padding(12.dp)) {
                                Row(modifier = Modifier.fillMaxWidth()) {
                                    Text(
                                        user.name ?: user.email,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.weight(1f),
                                    )
                                    Text(
                                        user.role.replaceFirstChar { it.uppercase() },
                                        fontSize = 12.5.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = PandaPink,
                                    )
                                }
                                Text(user.email, fontSize = 13.sp, color = androidx.compose.ui.graphics.Color(0xFF756B78))
                                user.phone?.let { Text(it, fontSize = 13.sp) }
                                Text(
                                    "${if (user.emailVerified) "Email verified" else "Email not verified"} • " +
                                        "${if (user.isActive) "Active" else "Inactive"} • since ${formatTime(user.createdAt)}",
                                    fontSize = 12.5.sp,
                                    color = androidx.compose.ui.graphics.Color(0xFF756B78),
                                )
                            }
                        }
                    }
                }
                AdminTab.Restaurants -> {
                    if (restaurants.isEmpty()) {
                        item { Text("No restaurants loaded.") }
                    }
                    items(visibleRestaurants, key = { it.id }) { restaurant ->
                        Card(modifier = Modifier.fillMaxWidth()) {
                            Column(modifier = Modifier.padding(12.dp)) {
                                Text(restaurant.name, fontWeight = FontWeight.Bold)
                                Text(
                                    "${restaurant.deliveryMode} • commission ${restaurant.commissionPercent}% • " +
                                        if (restaurant.isOpen && restaurant.isActive) "Open" else "Closed",
                                    fontSize = 13.sp,
                                )
                                restaurant.ownerEmail?.let { Text("Owner: $it", fontSize = 13.sp) }
                                TextButton(
                                    enabled = busyId != restaurant.id,
                                    onClick = { act(restaurant.id) { ApiClient.patchAdminRestaurant(restaurant.id, !restaurant.isOpen) } },
                                ) { Text(if (restaurant.isOpen) "Close restaurant" else "Open restaurant") }
                            }
                        }
                    }
                }
            }
            item { Spacer(Modifier.height(16.dp)) }
        }
    }
}

@Composable
private fun StatMini(modifier: Modifier = Modifier, label: String, value: String) {
    Card(modifier = modifier) {
        Column(modifier = Modifier.padding(10.dp)) {
            Text(value, fontWeight = FontWeight.Bold, fontSize = 17.sp)
            Text(label, fontSize = 12.sp)
        }
    }
}

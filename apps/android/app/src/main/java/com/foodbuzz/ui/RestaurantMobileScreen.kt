package com.foodbuzz.ui

import androidx.compose.ui.layout.ContentScale
import coil.compose.AsyncImage
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.material3.AlertDialog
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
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

private fun partnerModeLabel(mode: String): String = when (mode) {
    "platform" -> "FoodBuzz riders (Delivery)"
    "restaurant" -> "Your own riders (Delivery)"
    else -> "Both (Delivery & Takeaway)"
}

/**
 * Restaurant partner mobile app (maroon workspace UI): maroon restaurant
 * card with open toggle, stat tiles, order board (with payment gate),
 * own-rider assignment + tracking links, menu availability, reports.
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
    var activeOrdersCount by remember { mutableStateOf(0) }
    var editingItem by remember { mutableStateOf<PartnerMenuItem?>(null) }
    var priceText by remember { mutableStateOf("") }
    var showHistory by remember { mutableStateOf(false) }
    var menuItems by remember { mutableStateOf<List<PartnerMenuItem>>(emptyList()) }
    var busyId by remember { mutableStateOf<String?>(null) }
    var riderInputs by remember { mutableStateOf<Map<String, Pair<String, String>>>(emptyMap()) }
    var trackingLinks by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var tab by remember { mutableStateOf(0) }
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
            runCatching { activeOrdersCount = ApiClient.fetchPartnerOrders("active").size }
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

    fun setOpen(checked: Boolean) {
        scope.launch {
            runCatching { restaurant = ApiClient.setPartnerOpen(checked) }
                .onFailure { e ->
                    error = (e as? ApiException)?.let { friendlyError(it.code) } ?: e.message
                }
        }
    }

    Column(modifier = Modifier.fillMaxSize().background(CreamBg)) {
        MaroonHeader(subtitle = "Restaurant Partner")
        AccountHeaderCard(
            email = email,
            roleLabel = "Restaurant partner",
            avatarEmoji = "👤",
            trailing = {
                if (onSwitchWorkspace != null) SwitchWorkspacePill(onSwitchWorkspace) else LogoutPill(onLogout)
            },
        )
        Box(modifier = Modifier.padding(horizontal = 16.dp)) { ErrorText(error) }

        when {
            loading -> Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                BrandLoader()
            }
            notPartner -> Column(modifier = Modifier.weight(1f).padding(16.dp)) {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(20.dp),
                    colors = CardDefaults.cardColors(containerColor = Color.White),
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text("No restaurant linked", fontWeight = FontWeight.Bold)
                        Text("This account isn't the owner of a FoodBuzz restaurant yet. Ask FoodBuzz ops to link your restaurant, then sign in again.")
                    }
                }
            }
            restaurant != null -> {
                val rest = restaurant!!

                @Composable
                fun OrdersTabsRow() {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        Box(
                            modifier = Modifier
                                .weight(1.15f)
                                .clip(RoundedCornerShape(999.dp))
                                .background(if (!showHistory) Maroon else Color.White)
                                .clickable { showHistory = false }
                                .padding(vertical = 12.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                "📋 Active Orders",
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.Bold,
                                color = if (!showHistory) Color.White else Color(0xFF4A4450),
                            )
                        }
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(999.dp))
                                .background(if (showHistory) Maroon else Color.White)
                                .clickable { showHistory = true }
                                .padding(vertical = 12.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                "↺ History",
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.Bold,
                                color = if (showHistory) Color.White else Color(0xFF4A4450),
                            )
                        }
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(Color.White)
                                .clickable { scope.launch { loading = true; loadAll() } }
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                        ) {
                            Text("↻ Refresh", fontSize = 12.5.sp, fontWeight = FontWeight.Bold, color = Color(0xFFD97706))
                        }
                    }
                }

                @Composable
                fun OrdersList() {
                    if (orders.isEmpty()) {
                        EmptyState(
                            emoji = if (showHistory) "🧾" else "🏪",
                            title = if (showHistory) "No past orders yet." else "No active orders right now.",
                            subtitle = if (showHistory) "Completed and cancelled orders will show up here."
                            else "New orders will appear here when customers place them.",
                        )
                    } else {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            orders.forEach { order ->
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
                        }
                    }
                }

                LazyColumn(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    when (tab) {
                        0 -> {
                            item {
                                // ── Maroon restaurant card ───────────────────
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(24.dp))
                                        .background(MaroonGradient)
                                        .padding(14.dp),
                                ) {
                                    Text(
                                        "🍴",
                                        fontSize = 52.sp,
                                        color = Color.White.copy(alpha = 0.22f),
                                        modifier = Modifier.align(Alignment.BottomEnd),
                                    )
                                    Row(verticalAlignment = Alignment.Top) {
                                        Box(
                                            modifier = Modifier
                                                .size(92.dp)
                                                .clip(RoundedCornerShape(16.dp))
                                                .background(Brush.horizontalGradient(listOf(Color(0xFF5B21B6), Color(0xFF7C2D12)))),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Text("🍽️", fontSize = 38.sp)
                                            if (!rest.imageUrl.isNullOrBlank()) {
                                                AsyncImage(
                                                    model = rest.imageUrl,
                                                    contentDescription = rest.name,
                                                    contentScale = ContentScale.Crop,
                                                    modifier = Modifier.fillMaxSize(),
                                                )
                                            }
                                        }
                                        Spacer(Modifier.width(12.dp))
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(rest.name, fontSize = 20.sp, fontWeight = FontWeight.ExtraBold, color = Color.White)
                                            Spacer(Modifier.height(4.dp))
                                            Row(verticalAlignment = Alignment.CenterVertically) {
                                                Box(
                                                    modifier = Modifier
                                                        .clip(RoundedCornerShape(999.dp))
                                                        .background(if (rest.isOpen) Color(0xFFD9F5E3) else Color(0xFFFDE3E5))
                                                        .padding(horizontal = 10.dp, vertical = 4.dp),
                                                ) {
                                                    Text(
                                                        "● ${if (rest.isOpen) "Open" else "Closed"}",
                                                        fontSize = 12.sp,
                                                        fontWeight = FontWeight.Bold,
                                                        color = if (rest.isOpen) Color(0xFF15803D) else Color(0xFFB4232E),
                                                    )
                                                }
                                            }
                                            Spacer(Modifier.height(8.dp))
                                            Text(
                                                "🛵 Delivery: ${if (rest.deliveryMode == "restaurant") "Your riders" else "On"}",
                                                fontSize = 13.sp,
                                                color = Color.White.copy(alpha = 0.92f),
                                            )
                                            Text(
                                                "🪙 Commission: ${rest.commissionPercent}%",
                                                fontSize = 13.sp,
                                                color = Color.White.copy(alpha = 0.92f),
                                            )
                                            Text(
                                                "🏪 ${partnerModeLabel(rest.deliveryMode)}",
                                                fontSize = 13.sp,
                                                color = Color.White.copy(alpha = 0.92f),
                                            )
                                        }
                                        Switch(
                                            checked = rest.isOpen,
                                            onCheckedChange = { setOpen(it) },
                                            colors = SwitchDefaults.colors(
                                                checkedTrackColor = Color(0xFF22C55E),
                                                checkedThumbColor = Color.White,
                                                uncheckedTrackColor = Color.White.copy(alpha = 0.35f),
                                                uncheckedThumbColor = Color.White,
                                            ),
                                        )
                                    }
                                }
                            }
                            item {
                                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                                    StatTile(
                                        modifier = Modifier.weight(1f),
                                        icon = "📦",
                                        value = "$activeOrdersCount",
                                        label = "Active orders",
                                        background = Color(0xFFFDECEC),
                                        iconBackground = Color(0xFFF8CDD2),
                                    )
                                    StatTile(
                                        modifier = Modifier.weight(1f),
                                        icon = "✅",
                                        value = "$deliveredTotal",
                                        label = "Delivered",
                                        background = Color(0xFFE3F7EC),
                                        iconBackground = Color(0xFFBDEBCB),
                                    )
                                    StatTile(
                                        modifier = Modifier.weight(1f),
                                        icon = "🔔",
                                        value = "${menuItems.size}",
                                        label = "Menu items",
                                        background = Color(0xFFFFF3D9),
                                        iconBackground = Color(0xFFFCE3AC),
                                    )
                                }
                            }
                            item { OrdersTabsRow() }
                            item { OrdersList() }
                            item {
                                // ── Menu promo card ──────────────────────────
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(20.dp))
                                        .background(Color(0xFFFFF1DE))
                                        .padding(16.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text("📋", fontSize = 54.sp)
                                    Spacer(Modifier.width(14.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text("Menu", fontSize = 17.sp, fontWeight = FontWeight.ExtraBold)
                                        Text(
                                            if (menuItems.isEmpty()) "No menu items yet — add them from the web dashboard."
                                            else "${menuItems.size} items live — tap Menu below to manage prices & availability.",
                                            fontSize = 13.sp,
                                            color = Color(0xFF756B78),
                                            lineHeight = 18.sp,
                                        )
                                        Spacer(Modifier.height(10.dp))
                                        Box(
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(999.dp))
                                                .background(Maroon)
                                                .clickable { tab = 2 }
                                                .padding(horizontal = 16.dp, vertical = 11.dp),
                                        ) {
                                            Text(
                                                if (menuItems.isEmpty()) "⊕ Add Menu Items" else "Manage Menu",
                                                fontSize = 13.sp,
                                                fontWeight = FontWeight.Bold,
                                                color = Color.White,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                        1 -> {
                            item { OrdersTabsRow() }
                            item { OrdersList() }
                        }
                        2 -> {
                            item {
                                Column {
                                    SectionHeading("📋", "Menu")
                                    Spacer(Modifier.height(4.dp))
                                    Text(
                                        "${menuItems.size} items • tap the price to edit, switch to hide an item.",
                                        fontSize = 12.5.sp,
                                        color = Color(0xFF756B78),
                                    )
                                }
                            }
                            if (menuItems.isEmpty()) {
                                item {
                                    EmptyState(
                                        emoji = "📋",
                                        title = "No menu items yet.",
                                        subtitle = "Add items from the web dashboard — they'll appear here for price and availability changes.",
                                    )
                                }
                            }
                            items(menuItems, key = { it.id }) { item ->
                                Card(
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(18.dp),
                                    colors = CardDefaults.cardColors(containerColor = Color.White),
                                    elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
                                ) {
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
                                                Text("✎ ${formatTaka(item.pricePoisha)}", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Color(0xFFD97706))
                                            }
                                        }
                                        Text(
                                            if (item.isAvailable) "Available" else "Hidden",
                                            fontSize = 12.5.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = if (item.isAvailable) Color(0xFF15803D) else Color(0xFF9A909D),
                                        )
                                        Spacer(Modifier.width(8.dp))
                                        Switch(
                                            checked = item.isAvailable,
                                            colors = SwitchDefaults.colors(
                                                checkedTrackColor = Color(0xFF22C55E),
                                                uncheckedTrackColor = Color(0xFFE5E0DC),
                                            ),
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
                        }
                        3 -> {
                            item {
                                Card(
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(20.dp),
                                    colors = CardDefaults.cardColors(containerColor = Color.White),
                                    elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
                                ) {
                                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                        SectionHeading("📊", "Reports")
                                        ReportRow("Active orders", "$activeOrdersCount")
                                        ReportRow("Delivered (all time)", "$deliveredTotal")
                                        ReportRow("Menu items", "${menuItems.size}")
                                        ReportRow("Commission", "${rest.commissionPercent}%")
                                        ReportRow("Delivery", partnerModeLabel(rest.deliveryMode))
                                        ReportRow("Status", if (rest.isOpen) "Open now" else "Closed")
                                    }
                                }
                            }
                            item {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(18.dp))
                                        .background(Color(0xFFFFF1DE))
                                        .padding(14.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text("💡", fontSize = 22.sp)
                                    Spacer(Modifier.width(10.dp))
                                    Text(
                                        "Delivered orders are counted automatically as you complete them. Detailed revenue reports live in the web dashboard.",
                                        fontSize = 13.sp,
                                        color = Color(0xFF756B78),
                                        lineHeight = 18.sp,
                                    )
                                }
                            }
                        }
                        else -> {
                            item {
                                Card(
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(20.dp),
                                    colors = CardDefaults.cardColors(containerColor = Color.White),
                                    elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
                                ) {
                                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                        SectionHeading("⚙️", "Settings")
                                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(rest.name, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                                                Text(partnerModeLabel(rest.deliveryMode), fontSize = 13.sp, color = Color(0xFF756B78))
                                                Text("Commission ${rest.commissionPercent}%", fontSize = 13.sp, color = Color(0xFF756B78))
                                            }
                                            Switch(
                                                checked = rest.isOpen,
                                                onCheckedChange = { setOpen(it) },
                                                colors = SwitchDefaults.colors(
                                                    checkedTrackColor = Color(0xFF22C55E),
                                                    uncheckedTrackColor = Color(0xFFE5E0DC),
                                                ),
                                            )
                                        }
                                        Text(
                                            if (rest.isOpen) "Your restaurant is open — customers can place orders."
                                            else "Your restaurant is closed — it won't appear as orderable.",
                                            fontSize = 13.sp,
                                            color = Color(0xFF756B78),
                                        )
                                    }
                                }
                            }
                            if (onSwitchWorkspace != null) {
                                item {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(999.dp))
                                            .background(Maroon)
                                            .clickable(onClick = onSwitchWorkspace)
                                            .padding(vertical = 14.dp),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Text("⇄ Switch Workspace", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = Color.White)
                                    }
                                }
                            }
                            item {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(999.dp))
                                        .background(Color.White)
                                        .clickable(onClick = onLogout)
                                        .padding(vertical = 14.dp),
                                        contentAlignment = Alignment.Center,
                                ) {
                                    Text("Logout", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = Color(0xFFDC2626))
                                }
                            }
                        }
                    }
                }

                WorkspaceBottomNav(
                    items = listOf(
                        BottomNavItem("⌂", "Home"),
                        BottomNavItem("📋", "Orders"),
                        BottomNavItem("🍴", "Menu"),
                        BottomNavItem("📊", "Reports"),
                        BottomNavItem("⚙️", "Settings"),
                    ),
                    selected = tab,
                    onSelect = { tab = it },
                )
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
private fun ReportRow(label: String, value: String) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, fontSize = 14.sp, color = Color(0xFF756B78))
        Text(value, fontSize = 14.sp, fontWeight = FontWeight.Bold, color = Color(0xFF24132F))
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
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = Color.White),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text(order.orderCode, fontWeight = FontWeight.ExtraBold, fontSize = 16.sp)
                Text(formatTaka(order.totalPoisha), fontWeight = FontWeight.ExtraBold, color = Maroon)
            }
            Spacer(Modifier.height(3.dp))
            Text("${order.customerName ?: "Customer"} • ${order.customerPhone ?: ""}", fontSize = 13.sp)
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 4.dp)) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(Color(0xFFFFF3D9))
                        .padding(horizontal = 9.dp, vertical = 3.dp),
                ) {
                    Text(orderStatusLabel(order.status), fontSize = 11.sp, color = Color(0xFF92400E), fontWeight = FontWeight.SemiBold)
                }
                Spacer(Modifier.width(8.dp))
                Text(paymentStatusLabel(order.paymentStatus), fontSize = 12.sp, color = Color(0xFF756B78))
            }
            Text(formatTime(order.placedAt), fontSize = 12.sp, color = Color(0xFF9A909D))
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
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 6.dp)) {
                val btnColors = ButtonDefaults.buttonColors(containerColor = Maroon)
                when (order.status) {
                    "placed" -> {
                        Button(enabled = !busy && !awaitingPayment, onClick = { onAction("accept") }, colors = btnColors) { Text("Accept") }
                        TextButton(enabled = !busy, onClick = { onAction("reject") }) { Text("Reject") }
                    }
                    "accepted" -> Button(enabled = !busy, onClick = { onAction("preparing") }, colors = btnColors) { Text("Start preparing") }
                    "preparing" -> Button(enabled = !busy, onClick = { onAction("ready") }, colors = btnColors) { Text("Mark ready") }
                    "ready" -> if (order.deliveryType == "restaurant") {
                        Button(
                            enabled = !busy && order.restaurantRiderName != null,
                            onClick = { onAction("handover") },
                            colors = btnColors,
                        ) { Text("Hand over to rider") }
                    }
                    "picked_up" -> Button(enabled = !busy, onClick = { onAction("on-the-way") }, colors = btnColors) { Text("On the way") }
                    "on_the_way" -> Button(enabled = !busy, onClick = { onAction("delivered") }, colors = btnColors) { Text("Mark delivered") }
                }
            }
            if (order.status == "placed" && awaitingPayment) {
                Text("Waiting for admin to verify the customer's ${order.paymentMethod.uppercase()} payment.", fontSize = 13.sp)
            }
        }
    }
}

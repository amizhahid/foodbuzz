package com.foodbuzz.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.Alignment
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CardDefaults
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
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
import com.foodbuzz.data.AdminPromo
import com.foodbuzz.data.AdminRider
import com.foodbuzz.data.AdminRestaurant
import com.foodbuzz.data.AdminStats
import com.foodbuzz.data.ApiClient
import com.foodbuzz.data.ApiException
import com.foodbuzz.data.HomeBanner
import com.foodbuzz.data.Order
import kotlinx.coroutines.launch

private enum class AdminTab { Payments, Orders, Riders, Restaurants, Customers, Banners, Coupons }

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
    var banners by remember { mutableStateOf<List<HomeBanner>>(emptyList()) }
    var promos by remember { mutableStateOf<List<AdminPromo>>(emptyList()) }
    var confirmDeleteBannerId by remember { mutableStateOf<String?>(null) }
    var confirmDeletePromoId by remember { mutableStateOf<String?>(null) }
    // Banner form
    var editingBannerId by remember { mutableStateOf<String?>(null) }
    var bTitle by remember { mutableStateOf("") }
    var bSubtitle by remember { mutableStateOf("") }
    var bImageUrl by remember { mutableStateOf("") }
    var bCta by remember { mutableStateOf("") }
    var bTargetType by remember { mutableStateOf("none") }
    var bTargetValue by remember { mutableStateOf("") }
    var bSort by remember { mutableStateOf("1") }
    var bActive by remember { mutableStateOf(true) }
    // Coupon form
    var editingPromoId by remember { mutableStateOf<String?>(null) }
    var cCode by remember { mutableStateOf("") }
    var cDesc by remember { mutableStateOf("") }
    var cType by remember { mutableStateOf("percent") }
    var cValue by remember { mutableStateOf("") }
    var cMaxDisc by remember { mutableStateOf("") }
    var cMinOrder by remember { mutableStateOf("") }
    var cActive by remember { mutableStateOf(true) }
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
            runCatching { banners = ApiClient.fetchAdminBanners() }
            runCatching { promos = ApiClient.fetchAdminPromos() }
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
        Column {
            LogoWordmark(subtitle = email, markSize = 44.dp)
            Spacer(Modifier.height(4.dp))
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                if (onSwitchWorkspace != null) {
                    TextButton(onClick = onSwitchWorkspace) { Text("Workspaces") }
                }
                Spacer(Modifier.weight(1f))
                TextButton(onClick = onLogout) { Text("Logout") }
            }
        }
        Spacer(Modifier.height(8.dp))
        ErrorText(error)

        if (loading) {
            BrandLoader()
            return@Column
        }

        stats?.let { s ->
            Column {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                    StatMini(modifier = Modifier.weight(1f), label = "Orders today", value = "${s.ordersToday}")
                    StatMini(modifier = Modifier.weight(1f), label = "Payments to verify", value = "${s.pendingClaims}")
                }
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                    StatMini(modifier = Modifier.weight(1f), label = "Active orders", value = "${s.activeOrders}")
                    StatMini(modifier = Modifier.weight(1f), label = "Riders online", value = "${s.ridersOnline}")
                }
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
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(AdminTab.entries, key = { it.name }) { t ->
                val selected = tab == t
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(if (selected) PandaPinkDark else Color.White)
                        .border(
                            1.dp,
                            if (selected) PandaPinkDark else Color(0xFFE9E0D4),
                            RoundedCornerShape(999.dp),
                        )
                        .clickable { tab = t }
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                ) {
                    Text(
                        t.name,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (selected) Color.White else Color(0xFF756B78),
                    )
                }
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
                AdminTab.Banners -> {
                    item {
                        Card(modifier = Modifier.fillMaxWidth()) {
                            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(
                                    if (editingBannerId == null) "➕ New slider banner" else "✏️ Editing banner",
                                    fontWeight = FontWeight.Bold,
                                )
                                OutlinedTextField(value = bTitle, onValueChange = { bTitle = it }, label = { Text("Title *") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                                OutlinedTextField(value = bSubtitle, onValueChange = { bSubtitle = it }, label = { Text("Subtitle") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                                OutlinedTextField(value = bImageUrl, onValueChange = { bImageUrl = it }, label = { Text("Photo URL (https://…)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                                OutlinedTextField(value = bCta, onValueChange = { bCta = it }, label = { Text("Button text (e.g. Order now)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Text("Tap opens:", fontSize = 13.sp)
                                    TextButton(onClick = {
                                        val types = listOf("none", "category", "restaurant", "promo")
                                        bTargetType = types[(types.indexOf(bTargetType) + 1).mod(types.size)]
                                    }) { Text(bTargetType.uppercase(), fontWeight = FontWeight.Bold) }
                                    Text("Active:", fontSize = 13.sp)
                                    TextButton(onClick = { bActive = !bActive }) {
                                        Text(if (bActive) "Yes" else "No", fontWeight = FontWeight.Bold, color = if (bActive) PandaPink else Color.Gray)
                                    }
                                }
                                if (bTargetType != "none") {
                                    OutlinedTextField(
                                        value = bTargetValue,
                                        onValueChange = { bTargetValue = it },
                                        label = { Text(when (bTargetType) { "category" -> "Category keyword (e.g. biryani, kebab)"; "restaurant" -> "Restaurant ID"; else -> "Promo code" }) },
                                        singleLine = true,
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                }
                                OutlinedTextField(value = bSort, onValueChange = { bSort = it.filter { ch -> ch.isDigit() } }, label = { Text("Order (lower = first)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Button(
                                        enabled = bTitle.isNotBlank() && busyId != "save-banner",
                                        onClick = {
                                            val sort = bSort.toIntOrNull() ?: 0
                                            act("save-banner") {
                                                val id = editingBannerId
                                                if (id == null) {
                                                    ApiClient.createAdminBanner(bTitle.trim(), bSubtitle.ifBlank { null }, bImageUrl.ifBlank { null }, bCta.ifBlank { null }, bTargetType, bTargetValue.ifBlank { null }, sort, bActive)
                                                } else {
                                                    ApiClient.patchAdminBanner(id, title = bTitle.trim(), subtitle = bSubtitle, imageUrl = bImageUrl, ctaLabel = bCta, targetType = bTargetType, targetValue = bTargetValue, sortOrder = sort, isActive = bActive)
                                                }
                                                editingBannerId = null
                                                bTitle = ""; bSubtitle = ""; bImageUrl = ""; bCta = ""; bTargetType = "none"; bTargetValue = ""; bSort = "1"; bActive = true
                                            }
                                        },
                                    ) { Text(if (editingBannerId == null) "Add banner" else "Save changes") }
                                    if (editingBannerId != null) {
                                        TextButton(onClick = {
                                            editingBannerId = null
                                            bTitle = ""; bSubtitle = ""; bImageUrl = ""; bCta = ""; bTargetType = "none"; bTargetValue = ""; bSort = "1"; bActive = true
                                        }) { Text("Cancel edit") }
                                    }
                                }
                                Text("Tip: active banners appear in the app homepage slider, lowest order first.", fontSize = 11.5.sp, color = Color(0xFF756B78))
                            }
                        }
                    }
                    if (banners.isEmpty()) {
                        item { Text("No banners yet — add your first one above.") }
                    }
                    items(banners, key = { it.id }) { banner ->
                        Card(modifier = Modifier.fillMaxWidth()) {
                            Column(modifier = Modifier.padding(12.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(banner.title, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                                    Text(
                                        if (banner.isActive) "● Live" else "○ Off",
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = if (banner.isActive) Color(0xFF23845D) else Color.Gray,
                                    )
                                }
                                banner.subtitle?.let { Text(it, fontSize = 13.sp) }
                                Text(
                                    "Order ${banner.sortOrder} • tap: ${banner.targetType}" +
                                        (banner.targetValue?.let { " ($it)" } ?: "") +
                                        (banner.ctaLabel?.let { " • button \"$it\"" } ?: ""),
                                    fontSize = 12.5.sp,
                                    color = Color(0xFF756B78),
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    TextButton(onClick = {
                                        editingBannerId = banner.id
                                        bTitle = banner.title
                                        bSubtitle = banner.subtitle.orEmpty()
                                        bImageUrl = banner.imageUrl.orEmpty()
                                        bCta = banner.ctaLabel.orEmpty()
                                        bTargetType = banner.targetType
                                        bTargetValue = banner.targetValue.orEmpty()
                                        bSort = banner.sortOrder.toString()
                                        bActive = banner.isActive
                                    }) { Text("Edit") }
                                    TextButton(
                                        enabled = busyId != banner.id,
                                        onClick = { act(banner.id) { ApiClient.patchAdminBanner(banner.id, isActive = !banner.isActive) } },
                                    ) { Text(if (banner.isActive) "Hide" else "Show") }
                                    TextButton(
                                        enabled = busyId != banner.id,
                                        onClick = {
                                            if (confirmDeleteBannerId == banner.id) {
                                                confirmDeleteBannerId = null
                                                act(banner.id) { ApiClient.deleteAdminBanner(banner.id) }
                                            } else confirmDeleteBannerId = banner.id
                                        },
                                    ) { Text(if (confirmDeleteBannerId == banner.id) "Tap again to delete" else "Delete", color = Color(0xFFB91C1C)) }
                                }
                            }
                        }
                    }
                }
                AdminTab.Coupons -> {
                    item {
                        Card(modifier = Modifier.fillMaxWidth()) {
                            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(
                                    if (editingPromoId == null) "🎟 New coupon code" else "✏️ Editing coupon",
                                    fontWeight = FontWeight.Bold,
                                )
                                OutlinedTextField(value = cCode, onValueChange = { cCode = it.uppercase() }, label = { Text("Code * (e.g. EID50)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                                OutlinedTextField(value = cDesc, onValueChange = { cDesc = it }, label = { Text("Description shown on homepage") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Text("Type:", fontSize = 13.sp)
                                    TextButton(onClick = {
                                        val types = listOf("percent", "flat", "free_delivery")
                                        cType = types[(types.indexOf(cType) + 1).mod(types.size)]
                                    }) { Text(cType.replace("_", " ").uppercase(), fontWeight = FontWeight.Bold) }
                                    Text("Active:", fontSize = 13.sp)
                                    TextButton(onClick = { cActive = !cActive }) {
                                        Text(if (cActive) "Yes" else "No", fontWeight = FontWeight.Bold, color = if (cActive) PandaPink else Color.Gray)
                                    }
                                }
                                if (cType != "free_delivery") {
                                    OutlinedTextField(
                                        value = cValue,
                                        onValueChange = { cValue = it.filter { ch -> ch.isDigit() } },
                                        label = { Text(if (cType == "percent") "Discount % * (e.g. 10)" else "Discount ৳ * (e.g. 100)") },
                                        singleLine = true,
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                }
                                if (cType == "percent") {
                                    OutlinedTextField(value = cMaxDisc, onValueChange = { cMaxDisc = it.filter { ch -> ch.isDigit() } }, label = { Text("Max discount ৳ (blank = no cap)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                                }
                                OutlinedTextField(value = cMinOrder, onValueChange = { cMinOrder = it.filter { ch -> ch.isDigit() } }, label = { Text("Minimum order ৳ (blank = 0)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Button(
                                        enabled = cCode.isNotBlank() && (cType == "free_delivery" || cValue.isNotBlank()) && busyId != "save-coupon",
                                        onClick = {
                                            val raw = cValue.toIntOrNull() ?: 0
                                            val value = when (cType) { "percent" -> raw; "flat" -> raw * 100; else -> 0 }
                                            val maxDisc = cMaxDisc.toIntOrNull()?.let { it * 100 }
                                            val minOrder = (cMinOrder.toIntOrNull() ?: 0) * 100
                                            act("save-coupon") {
                                                val id = editingPromoId
                                                if (id == null) {
                                                    ApiClient.createAdminPromo(cCode.trim(), cDesc.ifBlank { null }, cType, value, maxDisc, minOrder, cActive)
                                                } else {
                                                    ApiClient.patchAdminPromo(id, code = cCode.trim(), description = cDesc, type = cType, value = value, maxDiscountPoisha = maxDisc, clearMaxDiscount = maxDisc == null, minOrderPoisha = minOrder, isActive = cActive)
                                                }
                                                editingPromoId = null
                                                cCode = ""; cDesc = ""; cType = "percent"; cValue = ""; cMaxDisc = ""; cMinOrder = ""; cActive = true
                                            }
                                        },
                                    ) { Text(if (editingPromoId == null) "Create coupon" else "Save changes") }
                                    if (editingPromoId != null) {
                                        TextButton(onClick = {
                                            editingPromoId = null
                                            cCode = ""; cDesc = ""; cType = "percent"; cValue = ""; cMaxDisc = ""; cMinOrder = ""; cActive = true
                                        }) { Text("Cancel edit") }
                                    }
                                }
                                Text("Active coupons appear under “Deals for you” on the app homepage. Customers apply the code in their cart.", fontSize = 11.5.sp, color = Color(0xFF756B78))
                            }
                        }
                    }
                    if (promos.isEmpty()) {
                        item { Text("No coupons yet — create your first one above.") }
                    }
                    items(promos, key = { it.id }) { promo ->
                        val valueText = when (promo.type) {
                            "percent" -> "${promo.value}% off" + (promo.maxDiscountPoisha?.let { " up to ${formatTaka(it)}" } ?: "")
                            "free_delivery" -> "Free delivery"
                            else -> "${formatTaka(promo.value)} off"
                        }
                        Card(modifier = Modifier.fillMaxWidth()) {
                            Column(modifier = Modifier.padding(12.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text("🎟 ${promo.code}", fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                                    Text(
                                        if (promo.isActive) "● Live" else "○ Off",
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = if (promo.isActive) Color(0xFF23845D) else Color.Gray,
                                    )
                                }
                                Text("$valueText • min order ${formatTaka(promo.minOrderPoisha)} • used ${promo.usedCount}x", fontSize = 13.sp)
                                promo.description?.let { Text(it, fontSize = 12.5.sp, color = Color(0xFF756B78)) }
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    TextButton(onClick = {
                                        editingPromoId = promo.id
                                        cCode = promo.code
                                        cDesc = promo.description.orEmpty()
                                        cType = promo.type
                                        cValue = when (promo.type) { "percent" -> promo.value.toString(); "flat" -> (promo.value / 100).toString(); else -> "" }
                                        cMaxDisc = promo.maxDiscountPoisha?.let { (it / 100).toString() } ?: ""
                                        cMinOrder = if (promo.minOrderPoisha > 0) (promo.minOrderPoisha / 100).toString() else ""
                                        cActive = promo.isActive
                                    }) { Text("Edit") }
                                    TextButton(
                                        enabled = busyId != promo.id,
                                        onClick = { act(promo.id) { ApiClient.patchAdminPromo(promo.id, isActive = !promo.isActive) } },
                                    ) { Text(if (promo.isActive) "Disable" else "Enable") }
                                    TextButton(
                                        enabled = busyId != promo.id,
                                        onClick = {
                                            if (confirmDeletePromoId == promo.id) {
                                                confirmDeletePromoId = null
                                                act(promo.id) { ApiClient.deleteAdminPromo(promo.id) }
                                            } else confirmDeletePromoId = promo.id
                                        },
                                    ) { Text(if (confirmDeletePromoId == promo.id) "Tap again to delete" else "Delete", color = Color(0xFFB91C1C)) }
                                }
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
    Card(
        modifier = modifier.height(92.dp),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = Color.White),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Text(value, fontWeight = FontWeight.ExtraBold, fontSize = 20.sp, color = Color(0xFF24132F))
            Spacer(Modifier.height(4.dp))
            Text(label, fontSize = 12.sp, color = Color(0xFF756B78), maxLines = 2)
        }
    }
}

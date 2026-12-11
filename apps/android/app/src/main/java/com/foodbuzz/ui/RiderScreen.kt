package com.foodbuzz.ui

import com.foodbuzz.ui.profile.ProfileUi

import com.foodbuzz.ui.profile.ProfileRepository

import com.foodbuzz.ui.profile.FoodBuzzProfileSettings

import androidx.compose.material3.MaterialTheme
import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.LocationManager
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.foodbuzz.data.ApiClient
import com.foodbuzz.data.ApiException
import com.foodbuzz.data.Order
import com.foodbuzz.data.RiderEarnings
import com.foodbuzz.data.RiderInfo
import com.foodbuzz.data.RiderOffer
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

internal fun deviceLastLocation(context: Context): Pair<Double, Double>? {
    val manager = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return null
    val best = listOf(
        LocationManager.GPS_PROVIDER,
        LocationManager.NETWORK_PROVIDER,
        LocationManager.PASSIVE_PROVIDER,
    ).mapNotNull { provider ->
        runCatching { manager.getLastKnownLocation(provider) }.getOrNull()
    }.maxByOrNull { it.time }
    return best?.let { it.latitude to it.longitude }
}

internal fun hasLocationPermission(context: Context): Boolean =
    ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) ==
        PackageManager.PERMISSION_GRANTED ||
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED

/**
 * Rider panel (maroon workspace UI): verified/online status card, earnings
 * snapshot tiles, active/completed orders with live-tracking detail.
 */
@Composable
fun RiderScreen(
    email: String,
    onLogout: () -> Unit,
    onSwitchWorkspace: (() -> Unit)? = null,
    isActive: Boolean = true,
) {
    val isActiveNow = androidx.compose.runtime.rememberUpdatedState(isActive)
    val context = LocalContext.current
    var rider by remember { mutableStateOf<RiderInfo?>(null) }
    var notRegistered by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var vehicleType by remember { mutableStateOf("Motorbike") }
    var vehicleNumber by remember { mutableStateOf("") }
    var orders by remember { mutableStateOf<List<Order>>(emptyList()) }
    var offers by remember { mutableStateOf<List<RiderOffer>>(emptyList()) }
    var respondingOfferId by remember { mutableStateOf<String?>(null) }
    var offerNowMs by remember { mutableStateOf(0L) }
    var showHistory by remember { mutableStateOf(false) }
    var earnings by remember { mutableStateOf<RiderEarnings?>(null) }
    var todayDelivered by remember { mutableStateOf(0) }
    var todayCodPoisha by remember { mutableStateOf(0) }
    var selectedOrderId by remember { mutableStateOf<String?>(null) }
    var hasPermission by remember { mutableStateOf(hasLocationPermission(context)) }
    var tab by remember { mutableStateOf(0) }
    val scope = rememberCoroutineScope()

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted -> hasPermission = granted }

    suspend fun loadOrders() {
        runCatching { orders = ApiClient.fetchRiderOrders(showHistory) }
    }

    suspend fun loadAll() {
        try {
            // Independent fetches in parallel; shell unblocks after rider
            // identity resolves, earnings/history/active fill in behind it.
            coroutineScope {
                val riderD = async { ApiClient.fetchRiderMe() }
                val earningsD = async { runCatching { ApiClient.fetchRiderEarnings() } }
                val historyD = async { runCatching { ApiClient.fetchRiderOrders(true) } }
                val activeD = async { runCatching { ApiClient.fetchRiderOrders(false) } }
                rider = riderD.await()
                notRegistered = false
                loading = false
                earningsD.await().onSuccess { earnings = it }
                historyD.await().onSuccess { history ->
                    val nowCal = java.util.Calendar.getInstance()
                    val todayItems = history.filter { order ->
                        val c = java.util.Calendar.getInstance()
                        c.timeInMillis = order.placedAt
                        c.get(java.util.Calendar.YEAR) == nowCal.get(java.util.Calendar.YEAR) &&
                            c.get(java.util.Calendar.DAY_OF_YEAR) == nowCal.get(java.util.Calendar.DAY_OF_YEAR)
                    }
                    todayDelivered = todayItems.size
                    todayCodPoisha = todayItems.filter { it.paymentMethod == "cod" }.sumOf { it.totalPoisha }
                    if (showHistory) orders = history
                }
                activeD.await().onSuccess { if (!showHistory) orders = it }
            }
        } catch (e: ApiException) {
            if (e.code == "not_registered_as_rider") {
                notRegistered = true
            } else {
                error = friendlyError(e.code)
            }
        } catch (e: Exception) {
            error = e.message ?: "Couldn't load rider profile"
        } finally {
            loading = false
        }
    }

    fun setOnline(checked: Boolean) {
        scope.launch {
            try {
                val loc = if (hasPermission) deviceLastLocation(context) else null
                rider = ApiClient.setRiderStatus(checked, loc?.first, loc?.second)
            } catch (e: ApiException) {
                error = friendlyError(e.code)
            } catch (e: Exception) {
                error = e.message ?: "Couldn't update status"
            }
        }
    }

    fun respondOffer(offer: RiderOffer, accept: Boolean) {
        if (respondingOfferId != null) return
        respondingOfferId = offer.id
        scope.launch {
            try {
                if (accept) ApiClient.acceptRiderOffer(offer.id) else ApiClient.declineRiderOffer(offer.id)
                offers = offers.filter { it.id != offer.id }
                loadAll()
            } catch (e: ApiException) {
                error = when (e.code) {
                    "offer_expired" -> "That offer expired. A new assignment is being arranged."
                    "offer_not_active" -> "That offer is no longer active."
                    "order_already_assigned" -> "That order was just assigned to another rider."
                    "rider_busy" -> "You already have an active delivery in progress."
                    else -> friendlyError(e.code)
                }
                runCatching { offers = ApiClient.fetchRiderOffers() }
            } catch (e: Exception) {
                error = e.message ?: "Couldn't respond to the offer"
            } finally {
                respondingOfferId = null
            }
        }
    }

    // Hybrid assignment offers: fetch now + every 15s while this workspace is
    // the active layer; the 1s ticks drive the countdown locally.
    LaunchedEffect(rider?.id, isActive) {
        if (rider?.id == null || !isActive) return@LaunchedEffect
        while (true) {
            runCatching { offers = ApiClient.fetchRiderOffers() }
            offerNowMs = System.currentTimeMillis()
            repeat(15) {
                delay(1000)
                offerNowMs = System.currentTimeMillis()
            }
        }
    }

    LaunchedEffect(Unit) { loadAll() }
    LaunchedEffect(showHistory) {
        if (rider != null) loadOrders()
    }

    val selectedId = selectedOrderId
    if (selectedId != null) {
        RiderOrderDetail(
            orderId = selectedId,
            isActive = isActive,
            onBack = {
                selectedOrderId = null
                scope.launch { loadAll() }
            },
        )
        return
    }

    val headerListState = rememberLazyListState()
    val headerCollapse = rememberHeaderCollapseProgress(headerListState)
    var unifiedProfile by remember { mutableStateOf<ProfileUi?>(null) }
    LaunchedEffect(Unit) { runCatching { unifiedProfile = ProfileRepository.load(email) } }

    Column(modifier = Modifier.fillMaxSize().background(CreamBg)) {
        MaroonHeader(subtitle = "Rider Panel", collapseProgress = headerCollapse)
        AccountHeaderCard(
            email = email,
            roleLabel = "Rider workspace",
            avatarIconRes = FoodBuzzIcons.Scooter,
            avatarUrl = unifiedProfile?.avatarUrl,
            avatarName = unifiedProfile?.displayName,
            avatarBackground = Color(0xFFF59E0B),
            trailing = {
                if (onSwitchWorkspace != null) SwitchWorkspacePill(onSwitchWorkspace) else LogoutPill(onLogout)
            },
        )
        Box(modifier = Modifier.padding(horizontal = 16.dp)) { ErrorText(error) }

        when {
            loading -> Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                BrandLoader()
            }
            notRegistered -> Column(modifier = Modifier.weight(1f).padding(16.dp)) {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(20.dp),
                    colors = CardDefaults.cardColors(containerColor = Color.White),
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text("Register as a rider", fontWeight = FontWeight.Bold, fontSize = 17.sp)
                        Text("An admin verifies riders before they can be dispatched.")
                        Spacer(Modifier.height(8.dp))
                        OutlinedTextField(
                            value = vehicleType,
                            onValueChange = { vehicleType = it },
                            label = { Text("Vehicle type") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Spacer(Modifier.height(8.dp))
                        OutlinedTextField(
                            value = vehicleNumber,
                            onValueChange = { vehicleNumber = it },
                            label = { Text("Vehicle number") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Spacer(Modifier.height(12.dp))
                        Button(
                            enabled = vehicleNumber.isNotBlank(),
                            colors = ButtonDefaults.buttonColors(containerColor = Maroon),
                            onClick = {
                                scope.launch {
                                    try {
                                        ApiClient.registerRider(vehicleType.trim(), vehicleNumber.trim())
                                        loadAll()
                                    } catch (e: ApiException) {
                                        error = friendlyError(e.code)
                                    } catch (e: Exception) {
                                        error = e.message ?: "Registration failed"
                                    }
                                }
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text("Register") }
                    }
                }
            }
            rider != null -> {
                val currentRider = rider!!

                @Composable
                fun EarningsCard() {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(22.dp),
                        colors = CardDefaults.cardColors(containerColor = Color.White),
                        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
                    ) {
                        Column(modifier = Modifier.padding(16.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                                SectionHeading(FoodBuzzIcons.Chart, "Earnings snapshot")
                                Spacer(Modifier.weight(1f))
                                Row(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(999.dp))
                                        .background(Color(0xFFF6EFE9))
                                        .clickable { scope.launch { loadAll() } }
                                        .padding(horizontal = 12.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    FoodBuzzIcon(FoodBuzzIcons.Calendar, tint = Maroon, size = 15.dp)
                                    Spacer(Modifier.width(6.dp))
                                    Text("Today ⌄", fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = Color(0xFF4A4450))
                                }
                            }
                            Spacer(Modifier.height(12.dp))
                            val earn = earnings
                            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                                    StatTile(
                                        modifier = Modifier.weight(1f),
                                        iconRes = FoodBuzzIcons.Bag,
                                        value = "${earn?.deliveredCount ?: 0}",
                                        label = "Delivered orders",
                                        background = Color(0xFFFDECEC),
                                        iconBackground = Color(0xFFF8CDD2),
                                    )
                                    StatTile(
                                        modifier = Modifier.weight(1f),
                                        iconRes = FoodBuzzIcons.Coins, iconTint = Color(0xFFD97706),
                                        value = formatTaka(earn?.deliveryFeePoisha ?: 0),
                                        label = "Delivery fees\n(all time)",
                                        background = Color(0xFFFFF3D9),
                                        iconBackground = Color(0xFFFCE3AC),
                                    )
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                                    StatTile(
                                        modifier = Modifier.weight(1f),
                                        iconRes = FoodBuzzIcons.Wallet,
                                        value = formatTaka(earn?.codCollectedPoisha ?: 0),
                                        label = "COD collected\n(all time)",
                                        background = Color(0xFFE8F1FD),
                                        iconBackground = Color(0xFFC7DFFB),
                                    )
                                    StatTile(
                                        modifier = Modifier.weight(1f),
                                        iconRes = FoodBuzzIcons.Clock,
                                        value = "$todayDelivered delivered",
                                        label = "${formatTaka(todayCodPoisha)} COD collected today",
                                        background = Color(0xFFE3F7EC),
                                        iconBackground = Color(0xFFBDEBCB),
                                    )
                                }
                            }
                        }
                    }
                }

                @Composable
                fun OffersSection() {
                    val liveOffers = offers.filter { it.expiresAt > offerNowMs }
                    if (liveOffers.isEmpty()) return
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        SectionHeading(FoodBuzzIcons.Scooter, "New delivery offer")
                        liveOffers.forEach { offer ->
                            val secondsLeft = ((offer.expiresAt - offerNowMs) / 1000).coerceAtLeast(0)
                            Card(
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(20.dp),
                                colors = CardDefaults.cardColors(containerColor = Color.White),
                                elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
                            ) {
                                Column(modifier = Modifier.padding(14.dp)) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Text(offer.orderCode, fontWeight = FontWeight.ExtraBold)
                                        Text(
                                            "⏱ ${secondsLeft / 60}:${"%02d".format(secondsLeft % 60)}",
                                            fontWeight = FontWeight.ExtraBold,
                                            color = if (secondsLeft <= 10) Color(0xFFB4232E) else Maroon,
                                        )
                                    }
                                    Text(offer.restaurantName, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                                    offer.pickupAddress?.takeIf { it.isNotBlank() }?.let {
                                        Text("Pickup: $it", fontSize = 13.sp, color = Color(0xFF756B78))
                                    }
                                    offer.deliveryAddress?.takeIf { it.isNotBlank() }?.let {
                                        Text("Deliver to: $it", fontSize = 13.sp, color = Color(0xFF756B78))
                                    }
                                    val distText = listOfNotNull(
                                        offer.distanceKm?.let { "Pickup ~${"%.1f".format(it)} km" },
                                        offer.deliveryDistanceKm?.let { "Delivery ~${"%.1f".format(it)} km" },
                                    ).joinToString(" • ")
                                    if (distText.isNotBlank()) {
                                        Text(distText, fontSize = 13.sp, color = Color(0xFF756B78))
                                    }
                                    Text(
                                        "You earn ${formatTaka(offer.estimatedEarningsPoisha)} delivery fee",
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = Color(0xFF15803D),
                                    )
                                    Spacer(Modifier.height(10.dp))
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                                        OutlinedButton(
                                            enabled = respondingOfferId == null,
                                            onClick = { respondOffer(offer, accept = false) },
                                            modifier = Modifier.weight(1f),
                                        ) { Text("Decline") }
                                        Button(
                                            enabled = respondingOfferId == null,
                                            colors = ButtonDefaults.buttonColors(containerColor = Maroon),
                                            onClick = { respondOffer(offer, accept = true) },
                                            modifier = Modifier.weight(1f),
                                        ) { Text(if (respondingOfferId == offer.id) "Accepting…" else "Accept") }
                                    }
                                }
                            }
                        }
                    }
                }

                @Composable
                fun OrdersSection() {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        SegmentedPills(
                            labels = listOf("Active Orders", "Completed Orders"),
                            selected = if (showHistory) 1 else 0,
                            onSelect = { showHistory = it == 1 },
                        )
                        if (orders.isEmpty()) {
                            EmptyState(
                                iconRes = FoodBuzzIcons.Package,
                                title = if (showHistory) "No delivered orders yet." else "No assigned orders yet.",
                                subtitle = if (showHistory) "Delivered orders will appear here once you complete them."
                                else "Your active orders will appear here once dispatch assigns them. Stay online!",
                            )
                        } else {
                            orders.forEach { order ->
                                Card(
                                    modifier = Modifier.fillMaxWidth().clickable { selectedOrderId = order.id },
                                    shape = RoundedCornerShape(20.dp),
                                    colors = CardDefaults.cardColors(containerColor = Color.White),
                                    elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
                                ) {
                                    Column(modifier = Modifier.padding(14.dp)) {
                                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                            Text(order.orderCode, fontWeight = FontWeight.ExtraBold)
                                            Text(formatTaka(order.totalPoisha), fontWeight = FontWeight.ExtraBold, color = Maroon)
                                        }
                                        Text(order.restaurantName, fontSize = 13.sp)
                                        Text(orderStatusLabel(order.status), fontSize = 13.sp, color = Color(0xFF756B78))
                                        if (order.paymentMethod == "cod" && !showHistory) {
                                            Text("Collect ${formatTaka(order.totalPoisha)} cash on delivery", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Color(0xFF15803D))
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                LazyColumn(
                    state = headerListState,
                    modifier = Modifier.weight(1f).fillMaxWidth().imePadding(),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    when (tab) {
                        0 -> {
                            item {
                                // ── Maroon rider status card ─────────────────
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(24.dp))
                                        .background(MaroonGradient)
                                        .padding(16.dp),
                                ) {
                                    FoodBuzzIcon(
                                        FoodBuzzIcons.Scooter,
                                        tint = Color.White.copy(alpha = 0.35f),
                                        size = 88.dp,
                                        modifier = Modifier.align(Alignment.BottomEnd),
                                    )
                                    Column(modifier = Modifier.fillMaxWidth()) {
                                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                                            Text(
                                                if (currentRider.isVerified) "Verified rider" else "Waiting for verification",
                                                fontSize = 20.sp,
                                                fontWeight = FontWeight.ExtraBold,
                                                color = Color.White,
                                                modifier = Modifier.weight(1f),
                                            )
                                            // Online pill toggle (custom, screenshot-style)
                                            Row(
                                                modifier = Modifier
                                                    .clip(RoundedCornerShape(999.dp))
                                                    .background(if (currentRider.isOnline) Color(0xFF22C55E) else Color(0xFF6B7280))
                                                    .clickable(enabled = currentRider.isVerified) {
                                                        setOnline(!currentRider.isOnline)
                                                    }
                                                    .padding(horizontal = 12.dp, vertical = 6.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                            ) {
                                                Text(
                                                    if (currentRider.isOnline) "Online" else "Offline",
                                                    fontSize = 12.5.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    color = Color.White,
                                                )
                                                Spacer(Modifier.width(8.dp))
                                                Box(
                                                    modifier = Modifier.size(22.dp).clip(CircleShape).background(Color.White),
                                                )
                                            }
                                        }
                                        if (currentRider.isVerified) {
                                            Spacer(Modifier.height(2.dp))
                                            Box(
                                                modifier = Modifier
                                                    .clip(RoundedCornerShape(999.dp))
                                                    .background(Color(0xFFFBBF24))
                                                    .padding(horizontal = 8.dp, vertical = 2.dp),
                                            ) {
                                                Text("✓ Verified", fontSize = 11.sp, fontWeight = FontWeight.ExtraBold, color = Color(0xFF24132F))
                                            }
                                        }
                                        Spacer(Modifier.height(10.dp))
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            FoodBuzzIcon(FoodBuzzIcons.Scooter, tint = BrandGold, size = 16.dp)
                                            Spacer(Modifier.width(6.dp))
                                            Text(
                                                "${currentRider.vehicleType ?: "Vehicle"} • ${currentRider.vehicleNumber ?: ""}",
                                                fontSize = 14.sp,
                                                color = Color.White.copy(alpha = 0.95f),
                                            )
                                        }
                                        Spacer(Modifier.height(6.dp))
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Box(
                                                modifier = Modifier
                                                    .size(10.dp)
                                                    .clip(CircleShape)
                                                    .background(if (currentRider.isOnline) Color(0xFF22C55E) else Color(0xFF9CA3AF)),
                                            )
                                            Spacer(Modifier.width(8.dp))
                                            Text(
                                                if (currentRider.isOnline) "You are online — waiting for orders." else "You are offline. Go online to receive deliveries.",
                                                fontSize = 13.5.sp,
                                                color = Color.White.copy(alpha = 0.95f),
                                            )
                                        }
                                        if (!hasPermission) {
                                            Spacer(Modifier.height(8.dp))
                                            Text("Location permission is needed for live tracking during deliveries.", fontSize = 12.5.sp, color = Color.White.copy(alpha = 0.8f))
                                            TextButton(onClick = {
                                                permissionLauncher.launch(Manifest.permission.ACCESS_FINE_LOCATION)
                                            }) { Text("Allow location", color = BrandOrangeHi, fontWeight = FontWeight.Bold) }
                                        }
                                    }
                                }
                            }
                            item { OffersSection() }
                            item { EarningsCard() }
                            item { OrdersSection() }
                        }
                        1 -> item { OrdersSection() }
                        2 -> item { EarningsCard() }
                        3 -> item {
                            Card(
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(20.dp),
                                colors = CardDefaults.cardColors(containerColor = Color.White),
                                elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
                            ) {
                                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                    SectionHeading(FoodBuzzIcons.Person, "Profile")
                                    unifiedProfile?.let { prof ->
                                        FoodBuzzProfileSettings(
                                            profile = prof,
                                            onProfileChanged = { scope.launch { runCatching { unifiedProfile = ProfileRepository.load(email, force = true) } } },
                                        )
                                    }
                                    ProfileRow("Email", email)
                                    ProfileRow("Vehicle", "${currentRider.vehicleType ?: "Vehicle"} • ${currentRider.vehicleNumber ?: ""}")
                                    ProfileRow("Verified", if (currentRider.isVerified) "Yes ✓" else "Waiting for admin")
                                    ProfileRow("Status", if (currentRider.isOnline) "Online" else "Offline")
                                    ProfileRow("Location permission", if (hasPermission) "Granted" else "Not granted")
                                    if (!hasPermission) {
                                        Button(
                                            colors = ButtonDefaults.buttonColors(containerColor = Maroon),
                                            onClick = { permissionLauncher.launch(Manifest.permission.ACCESS_FINE_LOCATION) },
                                            modifier = Modifier.fillMaxWidth(),
                                        ) { Text("Allow location") }
                                    }
                                }
                            }
                        }
                        else -> item {
                            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                if (onSwitchWorkspace != null) {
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
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(999.dp))
                                        .background(Color.White)
                                        .clickable { scope.launch { loading = true; loadAll() } }
                                        .padding(vertical = 14.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text("↻ Refresh", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = Color(0xFFD97706))
                                }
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
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(18.dp))
                                        .background(Color(0xFFFFF1DE))
                                        .padding(14.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    FoodBuzzIcon(FoodBuzzIcons.Info, tint = Color(0xFFD97706), size = 22.dp)
                                    Spacer(Modifier.width(10.dp))
                                    Text(
                                        "While a delivery is active, your location is shared with the customer every 20 seconds so they can follow you live.",
                                        fontSize = 13.sp,
                                        color = Color(0xFF756B78),
                                        lineHeight = 18.sp,
                                    )
                                }
                            }
                        }
                    }
                }

                WorkspaceBottomNav(
                    items = listOf(
                        BottomNavItem(FoodBuzzIcons.Food, "Home"),
                        BottomNavItem(FoodBuzzIcons.Receipt, "Orders"),
                        BottomNavItem(FoodBuzzIcons.Coins, "Earnings"),
                        BottomNavItem(FoodBuzzIcons.Person, "Profile"),
                        BottomNavItem(FoodBuzzIcons.More, "More"),
                    ),
                    selected = tab,
                    onSelect = { tab = it },
                )
            }
        }
    }
}

@Composable
private fun ProfileRow(label: String, value: String) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, fontSize = 14.sp, color = Color(0xFF756B78))
        Text(value, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = Color(0xFF24132F))
    }
}

@Composable
private fun RiderOrderDetail(orderId: String, onBack: () -> Unit, isActive: Boolean = true) {
    val isActiveNow = androidx.compose.runtime.rememberUpdatedState(isActive)
    val context = LocalContext.current
    var order by remember { mutableStateOf<Order?>(null) }
    var lastLoc by remember { mutableStateOf<Pair<Double, Double>?>(null) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var hasPermission by remember { mutableStateOf(hasLocationPermission(context)) }
    val scope = rememberCoroutineScope()

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted -> hasPermission = granted }

    fun reload() {
        scope.launch {
            try {
                order = ApiClient.fetchRiderOrder(orderId)
            } catch (e: ApiException) {
                error = friendlyError(e.code)
            } catch (e: Exception) {
                error = e.message ?: "Couldn't load order"
            } finally {
                loading = false
            }
        }
    }

    LaunchedEffect(Unit) { reload() }

    // Share GPS with the customer while the delivery is active (app-open Phase 2;
    // a background foreground service is the Phase 3 upgrade).
    val status = order?.status
    LaunchedEffect(orderId, status) {
        if (status == "ready" || status == "picked_up" || status == "on_the_way") {
            while (true) {
                if (hasPermission && isActiveNow.value) {
                    val loc = deviceLastLocation(context)
                    if (loc != null) {
                        lastLoc = loc
                        runCatching { ApiClient.postRiderLocation(loc.first, loc.second, orderId) }
                    }
                }
                delay(20_000)
            }
        }
    }

    fun transition(action: String) {
        busy = true
        error = null
        scope.launch {
            try {
                order = ApiClient.riderTransition(orderId, action)
            } catch (e: ApiException) {
                error = friendlyError(e.code)
            } catch (e: Exception) {
                error = e.message ?: "Couldn't update order"
            } finally {
                busy = false
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .navigationBarsPadding()
            .padding(16.dp)
            .verticalScroll(rememberScrollState()),
    ) {
        TextButton(onClick = onBack) { Text("← Back") }
        val current = order
        when {
            loading -> Box(modifier = Modifier.fillMaxWidth().height(380.dp), contentAlignment = Alignment.Center) { BrandLoader() }
            current == null -> {
                ErrorText(error)
                Text("Order not found.")
            }
            else -> {
                Text(current.orderCode, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                Text(current.restaurantName)
                Text(orderStatusLabel(current.status), fontWeight = FontWeight.Bold)
                ErrorText(error)
                Spacer(Modifier.height(12.dp))

                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Text("Customer", fontWeight = FontWeight.Bold)
                        Text(current.customerName ?: "Customer")
                        current.customerPhone?.let { Text(it) }
                        current.addressText?.let { Text(it, fontSize = 13.sp) }
                        Spacer(Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            current.customerPhone?.let { phone ->
                                Button(onClick = {
                                    runCatching {
                                        context.startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:$phone")))
                                    }
                                }) { Text("Call") }
                            }
                            if (current.lat != null && current.lng != null) {
                                Button(onClick = {
                                    val navUri = Uri.parse("google.navigation:q=${current.lat},${current.lng}&mode=driving")
                                    val webUri = Uri.parse("https://www.google.com/maps/search/?api=1&query=${current.lat},${current.lng}")
                                    runCatching {
                                        context.startActivity(Intent(Intent.ACTION_VIEW, navUri))
                                    }.onFailure {
                                        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, webUri)) }
                                    }
                                }) { Text("Navigate") }
                            }
                        }
                        if (!hasPermission) {
                            Spacer(Modifier.height(8.dp))
                            Text("Live tracking is off — location permission needed so the customer can follow you.", fontSize = 13.sp)
                            TextButton(onClick = {
                                permissionLauncher.launch(Manifest.permission.ACCESS_FINE_LOCATION)
                            }) { Text("Allow location sharing") }
                        } else {
                            Text("Sharing your location with the customer every 20s while this delivery is active.", fontSize = 13.sp)
                        }
                    }
                }

                lastLoc?.let { loc ->
                    val custLat = current.lat
                    val custLng = current.lng
                    if (custLat != null && custLng != null) {
                        Spacer(Modifier.height(12.dp))
                        TrackingMapView(
                            riderLat = loc.first,
                            riderLng = loc.second,
                            customerLat = custLat,
                            customerLng = custLng,
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "Customer location — tap Navigate for turn-by-turn directions.",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                Spacer(Modifier.height(12.dp))
                Text("Items", fontWeight = FontWeight.Bold, fontSize = 17.sp)
                for (item in current.items) {
                    Text("${item.qty} × ${item.name} — ${formatTaka(item.lineTotalPoisha)}")
                }
                Spacer(Modifier.height(8.dp))
                Text("Total: ${formatTaka(current.totalPoisha)}")
                if (current.paymentMethod == "cod") {
                    Text("Cash to collect: ${formatTaka(current.totalPoisha)}", fontWeight = FontWeight.Bold)
                } else {
                    Text("Paid online (${current.paymentMethod}) — no cash to collect.")
                }

                Spacer(Modifier.height(16.dp))
                if (busy) {
                    Box(modifier = Modifier.fillMaxWidth().padding(vertical = 16.dp), contentAlignment = Alignment.Center) {
                        BrandLoader()
                    }
                } else {
                    when (current.status) {
                        "ready" -> Button(onClick = { transition("pickup") }, modifier = Modifier.fillMaxWidth()) {
                            Text("Picked up from restaurant")
                        }
                        "picked_up" -> Button(onClick = { transition("on-the-way") }, modifier = Modifier.fillMaxWidth()) {
                            Text("Start delivery (on the way)")
                        }
                        "on_the_way" -> Button(onClick = { transition("deliver") }, modifier = Modifier.fillMaxWidth()) {
                            Text(
                                if (current.paymentMethod == "cod") {
                                    "Mark delivered — collected ${formatTaka(current.totalPoisha)}"
                                } else {
                                    "Mark delivered"
                                },
                            )
                        }
                        "delivered" -> Text("Delivered ✓")
                        else -> Text("Waiting for status: ${current.status}")
                    }
                }
                Spacer(Modifier.height(24.dp))
            }
        }
    }
}

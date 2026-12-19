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
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.statusBarsPadding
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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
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
import androidx.compose.ui.layout.ContentScale
import coil.compose.AsyncImage
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle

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

/** True when device Location Services (GPS/network) are currently enabled. */
internal fun isDeviceLocationEnabled(context: Context): Boolean {
    val manager = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return false
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        manager.isLocationEnabled
    } else {
        runCatching { manager.isProviderEnabled(LocationManager.GPS_PROVIDER) }.getOrDefault(false) ||
            runCatching { manager.isProviderEnabled(LocationManager.NETWORK_PROVIDER) }.getOrDefault(false)
    }
}

/** Android rationale state for the fine-location permission (false after "don't ask again"). */
internal fun shouldShowLocationRationale(context: Context): Boolean {
    val activity = context as? android.app.Activity ?: return false
    return androidx.core.app.ActivityCompat.shouldShowRequestPermissionRationale(
        activity,
        Manifest.permission.ACCESS_FINE_LOCATION,
    )
}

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
    var selectedParentId by remember { mutableStateOf<String?>(null) }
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
        } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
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
                if (!checked && orders.none { it.status == "on_the_way" }) {
                    RiderLocationService.stop(context)
                }
            } catch (e: ApiException) {
                error = friendlyError(e.code)
            } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
                error = e.message ?: "Couldn't update status"
            }
        }
    }

    // Availability mode: while online, keep dispatch freshness alive with
    // periodic location pings (service), and re-post online status once
    // when this dashboard (re)appears already-online so the backend kicks
    // matching for orders placed while the rider looked stale/offline.
    LaunchedEffect(rider?.isOnline) {
        if (rider?.isOnline == true) {
            if (hasPermission) {
                RiderLocationService.startAvailability(context)
                val loc = deviceLastLocation(context)
                runCatching { ApiClient.setRiderStatus(true, loc?.first, loc?.second) }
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
            } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
                error = e.message ?: "Couldn't respond to the offer"
            } finally {
                respondingOfferId = null
            }
        }
    }

    // Hybrid assignment offers: fetch now + every 15s while this workspace is
    // the active layer AND RESUMED (hidden preserved workspaces or a
    // backgrounded app cancel the loop + any in-flight fetch); the 1s ticks
    // drive the countdown locally.
    val offerLifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(rider?.id, isActive, offerLifecycleOwner) {
        if (rider?.id == null || !isActive) return@LaunchedEffect
        offerLifecycleOwner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                try {
                    offers = ApiClient.fetchRiderOffers()
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // Keep the current offer list; the next 15s tick retries.
                }
                offerNowMs = System.currentTimeMillis()
                repeat(15) {
                    delay(1000)
                    offerNowMs = System.currentTimeMillis()
                }
            }
        }
    }

    LaunchedEffect(Unit) { loadAll() }
    LaunchedEffect(showHistory) {
        if (rider != null) loadOrders()
    }

    // System Back for the rider workspace (active layer only), registered
    // BEFORE the detail early-returns below: parent/single order detail
    // first, then back to the Home tab; at the Home root Back follows the
    // system default. Detail dialogs (location prompts) compose later and
    // win via LIFO (they dismiss themselves first).
    BackHandler(
        enabled = isActive && (selectedParentId != null || selectedOrderId != null || tab != 0),
    ) {
        when {
            selectedParentId != null -> selectedParentId = null
            selectedOrderId != null -> selectedOrderId = null
            else -> tab = 0
        }
    }

    val selectedParent = selectedParentId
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
            selectedParent != null -> Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                RiderParentDetailScreen(
                    parentId = selectedParent,
                    onBack = {
                        selectedParentId = null
                        scope.launch { loadAll() }
                    },
                    isActive = isActive,
                )
            }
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
                            modifier = Modifier.fillMaxWidth().bringFocusedIntoView(),
                        )
                        Spacer(Modifier.height(8.dp))
                        OutlinedTextField(
                            value = vehicleNumber,
                            onValueChange = { vehicleNumber = it },
                            label = { Text("Vehicle number") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth().bringFocusedIntoView(),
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
                                    } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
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
                                    val offerPickups = offer.pickups
                                    if (offer.parentOrderId != null && !offerPickups.isNullOrEmpty()) {
                                        Spacer(Modifier.height(6.dp))
                                        Text(
                                            "Multi-store pickup · ${offerPickups.size} stores · one delivery",
                                            fontSize = 13.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = Maroon,
                                        )
                                        offerPickups.forEachIndexed { pIndex, stop ->
                                            Text(
                                                "${(stop.pickupSequence ?: (pIndex + 1))}. ${stop.businessName}" +
                                                    (stop.pickupAddress?.takeIf { it.isNotBlank() }?.let { " — $it" } ?: ""),
                                                fontSize = 13.sp,
                                                color = Color(0xFF24152A),
                                            )
                                            val stopItems = stop.items.joinToString(", ") { "${it.qty} × ${it.name}" }
                                            if (stopItems.isNotBlank()) {
                                                Text("    $stopItems", fontSize = 12.5.sp, color = Color(0xFF756B78))
                                            }
                                        }
                                    } else {
                                        offer.pickupAddress?.takeIf { it.isNotBlank() }?.let {
                                            Text("Pickup: $it", fontSize = 13.sp, color = Color(0xFF756B78))
                                        }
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
                                    modifier = Modifier.fillMaxWidth().clickable {
                                        // Multi-vendor entries route by PARENT id
                                        // (parentOrderId), never the sub-order's own
                                        // id — opening a sub id in the parent detail
                                        // screen 404s ("Order not found").
                                        order.parentOrderId?.let { selectedParentId = it }
                                            ?: run { selectedOrderId = order.id }
                                    },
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
                    modifier = Modifier.weight(1f).fillMaxWidth(),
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
                    onSelect = { idx ->
                        if (selectedParentId != null) selectedParentId = null
                        tab = idx
                    },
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

/** Gold-circle icon chip used by the rider detail card headings. */
@Composable
private fun RiderDetailIconChip(iconRes: Int) {
    Box(
        modifier = Modifier.size(36.dp).clip(CircleShape).background(Color(0xFFFFF3D9)),
        contentAlignment = Alignment.Center,
    ) {
        FoodBuzzIcon(iconRes, tint = Maroon, size = 20.dp)
    }
}

/** Cream status badge with scooter icon (reference treatment; label follows the real order status). */
@Composable
private fun RiderStatusBadge(status: String) {
    val label = when (status) {
        "placed" -> "Order Placed"
        "accepted" -> "Accepted"
        "preparing" -> "Preparing"
        "ready" -> "Ready for Pickup"
        "picked_up" -> "Picked Up"
        "on_the_way" -> "On the Way"
        "delivered" -> "Delivered"
        "cancelled" -> "Cancelled"
        "rejected" -> "Rejected"
        else -> orderStatusLabel(status)
    }
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(Color(0xFFFFF3D9))
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FoodBuzzIcon(FoodBuzzIcons.Scooter, tint = BrandOrangeSolid, size = 18.dp)
        Spacer(Modifier.width(6.dp))
        Text(label, fontSize = 13.5.sp, fontWeight = FontWeight.Bold, color = Maroon, maxLines = 1)
    }
}

/** Vertical icon-over-label action button (Call / Navigate reference treatment). */
@Composable
private fun RiderDetailActionButton(
    iconRes: Int,
    label: String,
    containerColor: Color,
    contentColor: Color,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(width = 84.dp, height = 80.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(containerColor)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            FoodBuzzIcon(iconRes, tint = contentColor, size = 24.dp)
            Spacer(Modifier.height(5.dp))
            Text(label, fontSize = 13.5.sp, fontWeight = FontWeight.Bold, color = contentColor)
        }
    }
}

/**
 * Primary transition for the assigned rider at each order status, shared
 * preparation included: placed→accept, accepted→preparing,
 * preparing→ready, ready→pickup, picked_up→on-the-way,
 * on_the_way→deliver. Null when no rider action applies (terminal or
 * unknown states). The server enforces assignment + state machine; this
 * only drives button visibility.
 */
internal fun riderPrimaryAction(status: String): String? = when (status) {
    "placed" -> "accept"
    "accepted" -> "preparing"
    "preparing" -> "ready"
    "ready" -> "pickup"
    "picked_up" -> "on-the-way"
    "on_the_way" -> "deliver"
    else -> null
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
    // Pre-departure location gate state ("On the way" pending checks).
    var pendingGoOnTheWay by remember { mutableStateOf(false) }
    var showLocationOffDialog by remember { mutableStateOf(false) }
    var showPermDeniedDialog by remember { mutableStateOf(false) }
    var permPermanentlyDenied by remember { mutableStateOf(false) }
    var showChat by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        hasPermission = granted
        if (!granted && pendingGoOnTheWay) {
            permPermanentlyDenied = !shouldShowLocationRationale(context)
            showPermDeniedDialog = true
        }
        // Granted while a departure is pending: the continuation effect below departs.
    }

    fun reload() {
        scope.launch {
            try {
                order = ApiClient.fetchRiderOrder(orderId)
            } catch (e: ApiException) {
                error = friendlyError(e.code)
            } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
                error = e.message ?: "Couldn't load order"
            } finally {
                loading = false
            }
        }
    }

    LaunchedEffect(Unit) { reload() }

    // Live GPS sharing starts ONLY when the rider confirms "On the way"
    // (status on_the_way) — never when merely assigned or picked up. The
    // foreground RiderLocationService keeps collecting while the app is
    // backgrounded; it stops when the order leaves on_the_way (delivered /
    // cancelled), observed here via the status effect. Leaving this screen
    // does NOT stop tracking mid-delivery (no dispose-stop).
    val status = order?.status
    LaunchedEffect(orderId, status, hasPermission) {
        if (status == "on_the_way") {
            if (hasPermission) {
                RiderLocationService.start(context, orderId)
            } else {
                permissionLauncher.launch(Manifest.permission.ACCESS_FINE_LOCATION)
            }
        } else if (status != null && status !in listOf("delivered", "cancelled", "rejected")) {
            // Pre-departure stages: keep availability pinging so dispatch
            // ranking stays fresh for the NEXT offer while this order waits.
            if (hasPermission) {
                RiderLocationService.startAvailability(context)
            }
        } else if (status != null) {
            RiderLocationService.stop(context)
        }
    }
    LaunchedEffect(Unit) {
        RiderLocationService.latestFix.collect { fix ->
            if (fix != null) lastLoc = fix
        }
    }

    fun transition(action: String) {
        if (busy) return // repeated taps while a transition is in flight are ignored
        if (action == "on-the-way") {
            // Never depart (or start customer-visible tracking) until device
            // location services are ON and permission is granted. Cancelling
            // either dialog leaves the order picked_up for a safe retry.
            if (!isDeviceLocationEnabled(context)) {
                pendingGoOnTheWay = true
                showLocationOffDialog = true
                return
            }
            if (!hasPermission) {
                pendingGoOnTheWay = true
                permissionLauncher.launch(Manifest.permission.ACCESS_FINE_LOCATION)
                return
            }
        }
        busy = true
        error = null
        scope.launch {
            try {
                order = ApiClient.riderTransition(orderId, action)
            } catch (e: ApiException) {
                error = friendlyError(e.code)
            } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
                error = e.message ?: "Couldn't update order"
            } finally {
                busy = false
            }
        }
    }

    // Permission granted (prompt / returning from Settings) while a departure
    // is pending: re-verify services, then depart exactly once.
    LaunchedEffect(pendingGoOnTheWay, hasPermission, status) {
        if (pendingGoOnTheWay && hasPermission && status == "picked_up" && isDeviceLocationEnabled(context)) {
            pendingGoOnTheWay = false
            transition("on-the-way")
        }
    }

    // Returning from Location Settings re-runs the checks automatically.
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, status) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME && pendingGoOnTheWay && status == "picked_up") {
                when {
                    !isDeviceLocationEnabled(context) -> showLocationOffDialog = true
                    !hasPermission -> permissionLauncher.launch(Manifest.permission.ACCESS_FINE_LOCATION)
                    else -> {
                        pendingGoOnTheWay = false
                        transition("on-the-way")
                    }
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(CreamBg)
            .navigationBarsPadding(),
    ) {
        // Shared brand header (logo, wordmark, slogan, bell, avatar, circular
        // back + title, wave bottom edge) — same component as every other page.
        FoodBuzzAppHeader(title = "Order Details", onBack = onBack)
        val current = order
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                when {
                    loading -> Box(
                        modifier = Modifier.fillMaxWidth().height(380.dp),
                        contentAlignment = Alignment.Center,
                    ) { BrandLoader() }
                    current == null -> {
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(20.dp),
                            colors = CardDefaults.cardColors(containerColor = Color.White),
                            elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
                        ) {
                            Column(modifier = Modifier.padding(16.dp)) {
                                ErrorText(error)
                                Text(
                                    "Order not found.",
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = Color(0xFF24152A),
                                )
                            }
                        }
                    }
                    else -> {
                        // ── Order information card ──
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(20.dp),
                            colors = CardDefaults.cardColors(containerColor = Color.White),
                            elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(16.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(
                                            current.orderCode,
                                            fontSize = 19.sp,
                                            fontWeight = FontWeight.ExtraBold,
                                            color = Color(0xFF24152A),
                                            maxLines = 1,
                                        )
                                        Spacer(Modifier.width(6.dp))
                                        FoodBuzzIcon(FoodBuzzIcons.Receipt, tint = Maroon, size = 18.dp)
                                    }
                                    Spacer(Modifier.height(4.dp))
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        FoodBuzzIcon(FoodBuzzIcons.Store, tint = Maroon, size = 16.dp)
                                        Spacer(Modifier.width(5.dp))
                                        Text(
                                            current.restaurantName,
                                            fontSize = 14.5.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = Color(0xFF24152A),
                                            maxLines = 2,
                                        )
                                    }
                                }
                                Spacer(Modifier.width(10.dp))
                                RiderStatusBadge(current.status)
                            }
                        }
                        if (!error.isNullOrBlank()) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(Color.White)
                                    .padding(horizontal = 14.dp, vertical = 10.dp),
                            ) { ErrorText(error) }
                        }

                        // ── Customer card ──
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(20.dp),
                            colors = CardDefaults.cardColors(containerColor = Color.White),
                            elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
                        ) {
                            Column(modifier = Modifier.padding(16.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    RiderDetailIconChip(FoodBuzzIcons.Person)
                                    Spacer(Modifier.width(10.dp))
                                    Text("Customer", fontSize = 18.sp, fontWeight = FontWeight.ExtraBold, color = Color(0xFF24152A))
                                }
                                Spacer(Modifier.height(12.dp))
                                Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            current.customerName ?: "Customer",
                                            fontSize = 18.sp,
                                            fontWeight = FontWeight.ExtraBold,
                                            color = Color(0xFF24152A),
                                            maxLines = 2,
                                        )
                                        current.customerPhone?.let { phone ->
                                            Spacer(Modifier.height(8.dp))
                                            Row(verticalAlignment = Alignment.CenterVertically) {
                                                FoodBuzzIcon(FoodBuzzIcons.Phone, tint = Maroon, size = 17.dp)
                                                Spacer(Modifier.width(8.dp))
                                                Text(
                                                    phone,
                                                    fontSize = 14.5.sp,
                                                    fontWeight = FontWeight.Medium,
                                                    color = Color(0xFF24152A),
                                                    maxLines = 1,
                                                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                                                )
                                            }
                                        }
                                        current.addressText?.let { address ->
                                            Spacer(Modifier.height(6.dp))
                                            Row(verticalAlignment = Alignment.Top) {
                                                FoodBuzzIcon(FoodBuzzIcons.Pin, tint = Maroon, size = 17.dp)
                                                Spacer(Modifier.width(8.dp))
                                                Text(
                                                    address,
                                                    fontSize = 14.5.sp,
                                                    fontWeight = FontWeight.Medium,
                                                    color = Color(0xFF24152A),
                                                    lineHeight = 19.sp,
                                                )
                                            }
                                        }
                                    }
                                    if (current.customerPhone != null || (current.lat != null && current.lng != null)) {
                                        Spacer(Modifier.width(12.dp))
                                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                            current.customerPhone?.let { phone ->
                                                RiderDetailActionButton(
                                                    iconRes = FoodBuzzIcons.Phone,
                                                    label = "Call",
                                                    containerColor = Color(0xFFFDECEC),
                                                    contentColor = Maroon,
                                                    onClick = {
                                                        runCatching {
                                                            context.startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:$phone")))
                                                        }
                                                    },
                                                )
                                            }
                                            if (current.lat != null && current.lng != null) {
                                                RiderDetailActionButton(
                                                    iconRes = FoodBuzzIcons.Pin,
                                                    label = "Navigate",
                                                    containerColor = Maroon,
                                                    contentColor = Color.White,
                                                    onClick = {
                                                        val navUri = Uri.parse("google.navigation:q=${current.lat},${current.lng}&mode=driving")
                                                        val webUri = Uri.parse("https://www.google.com/maps/search/?api=1&query=${current.lat},${current.lng}")
                                                        runCatching {
                                                            context.startActivity(Intent(Intent.ACTION_VIEW, navUri))
                                                        }.onFailure {
                                                            runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, webUri)) }
                                                        }
                                                    },
                                                )
                                            }
                                        }
                                    }
                                }
                                Spacer(Modifier.height(12.dp))
                                // Live-tracking panel (real GPS sharing unchanged).
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(14.dp))
                                        .background(Color(0xFFFDECEC))
                                        .padding(12.dp),
                                ) {
                                    Row(verticalAlignment = Alignment.Top) {
                                        FoodBuzzIcon(FoodBuzzIcons.Target, tint = Maroon, size = 22.dp)
                                        Spacer(Modifier.width(10.dp))
                                        Column {
                                            val liveFix by RiderLocationService.acceptedFix.collectAsState()
                                            val gpsOffNow by RiderLocationService.gpsDisabled.collectAsState()
                                            when {
                                                status == "on_the_way" && gpsOffNow -> Text(
                                                    "Device location is turned off — the customer can't see you. Turn on location to resume sharing.",
                                                    fontSize = 13.5.sp,
                                                    fontWeight = FontWeight.SemiBold,
                                                    color = Color(0xFFB4232E),
                                                    lineHeight = 18.sp,
                                                )
                                                status == "on_the_way" && liveFix != null -> Row(verticalAlignment = Alignment.CenterVertically) {
                                                    Box(
                                                        modifier = Modifier
                                                            .size(9.dp)
                                                            .clip(CircleShape)
                                                            .background(Color(0xFF16A34A)),
                                                    )
                                                    Spacer(Modifier.width(7.dp))
                                                    Text(
                                                        "Live location sharing with customer",
                                                        fontSize = 13.5.sp,
                                                        fontWeight = FontWeight.SemiBold,
                                                        color = Color(0xFF166534),
                                                        lineHeight = 18.sp,
                                                    )
                                                }
                                                status == "on_the_way" && hasPermission -> Text(
                                                    "Starting live location…",
                                                    fontSize = 13.5.sp,
                                                    fontWeight = FontWeight.Medium,
                                                    color = Color(0xFF24152A),
                                                    lineHeight = 18.sp,
                                                )
                                                hasPermission -> Text(
                                                    "Your location will be shared with the customer once you confirm On The Way.",
                                                    fontSize = 13.5.sp,
                                                    fontWeight = FontWeight.Medium,
                                                    color = Color(0xFF24152A),
                                                    lineHeight = 18.sp,
                                                )
                                                else -> {
                                                    Text(
                                                        "Live tracking is off — location permission needed so the customer can follow you.",
                                                        fontSize = 13.5.sp,
                                                        fontWeight = FontWeight.Medium,
                                                        color = Color(0xFF24152A),
                                                        lineHeight = 18.sp,
                                                    )
                                                    TextButton(onClick = {
                                                        permissionLauncher.launch(Manifest.permission.ACCESS_FINE_LOCATION)
                                                    }) { Text("Allow location sharing", fontWeight = FontWeight.Bold, color = Maroon) }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        // ── Order chat (rider ↔ customer/restaurant) ──
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(52.dp)
                                .clip(RoundedCornerShape(999.dp))
                                .background(Maroon)
                                .clickable { showChat = true },
                            contentAlignment = Alignment.Center,
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                FoodBuzzIcon(FoodBuzzIcons.Chat, tint = Color.White, size = 18.dp)
                                Spacer(Modifier.width(8.dp))
                                Text("Chat with customer", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = Color.White)
                            }
                        }
                        OrderChatDialog(
                            targetId = if (showChat) orderId else null,
                            orderCode = current.orderCode,
                            onDismiss = { showChat = false },
                            isActive = isActive,
                        )

                        // ── Map card (existing MapLibre view + real coordinates) ──
                        lastLoc?.let { loc ->
                            val custLat = current.lat
                            val custLng = current.lng
                            if (custLat != null && custLng != null) {
                                Card(
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(20.dp),
                                    colors = CardDefaults.cardColors(containerColor = Color.White),
                                    elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
                                ) {
                                    Column {
                                        Box(modifier = Modifier.padding(8.dp)) {
                                            TrackingMapView(
                                                riderLat = loc.first,
                                                riderLng = loc.second,
                                                customerLat = custLat,
                                                customerLng = custLng,
                                                modifier = Modifier.clip(RoundedCornerShape(14.dp)),
                                            )
                                        }
                                        Row(
                                            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 2.dp).padding(bottom = 10.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            FoodBuzzIcon(FoodBuzzIcons.Pin, tint = Maroon, size = 16.dp)
                                            Spacer(Modifier.width(8.dp))
                                            Text(
                                                "Customer location — tap Navigate for turn-by-turn directions.",
                                                fontSize = 13.sp,
                                                fontWeight = FontWeight.Medium,
                                                color = Color(0xFF24152A),
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        // ── Items card ──
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(20.dp),
                            colors = CardDefaults.cardColors(containerColor = Color.White),
                            elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
                        ) {
                            Column(modifier = Modifier.padding(16.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    RiderDetailIconChip(FoodBuzzIcons.Bag)
                                    Spacer(Modifier.width(10.dp))
                                    Text(
                                        "Items (${current.items.size})",
                                        fontSize = 18.sp,
                                        fontWeight = FontWeight.ExtraBold,
                                        color = Color(0xFF24152A),
                                    )
                                }
                                Spacer(Modifier.height(12.dp))
                                if (current.items.isEmpty()) {
                                    Text("No items on this order.", fontSize = 14.sp, color = Color(0xFF77717A))
                                }
                                current.items.forEachIndexed { index, item ->
                                    if (index > 0) {
                                        Spacer(Modifier.height(12.dp))
                                        Box(modifier = Modifier.fillMaxWidth().height(1.dp).background(Color(0xFFF3E9DC)))
                                        Spacer(Modifier.height(12.dp))
                                    }
                                    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                                        val itemImage = item.imageUrl?.takeIf { it.isNotBlank() }
                                        if (itemImage != null) {
                                            AsyncImage(
                                                model = ApiClient.absoluteImageUrl(itemImage),
                                                contentDescription = item.name,
                                                contentScale = ContentScale.Crop,
                                                modifier = Modifier.size(60.dp).clip(RoundedCornerShape(14.dp)),
                                            )
                                        } else {
                                            Box(
                                                modifier = Modifier
                                                    .size(60.dp)
                                                    .clip(RoundedCornerShape(14.dp))
                                                    .background(Color(0xFFF8EFD9)),
                                                contentAlignment = Alignment.Center,
                                            ) {
                                                FoodBuzzIcon(FoodBuzzIcons.Bag, tint = Color(0xFFC79A45), size = 26.dp)
                                            }
                                        }
                                        Spacer(Modifier.width(12.dp))
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                item.name,
                                                fontSize = 15.5.sp,
                                                fontWeight = FontWeight.Bold,
                                                color = Color(0xFF24152A),
                                                lineHeight = 20.sp,
                                            )
                                            Spacer(Modifier.height(3.dp))
                                            Text("Qty: ${item.qty}", fontSize = 13.5.sp, color = Color(0xFF77717A))
                                        }
                                        Spacer(Modifier.width(10.dp))
                                        Text(
                                            formatTaka(item.lineTotalPoisha),
                                            fontSize = 15.5.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = Color(0xFF24152A),
                                        )
                                    }
                                }
                            }
                        }

                        // ── Bill summary card (server-provided total only) ──
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(20.dp),
                            colors = CardDefaults.cardColors(containerColor = Color.White),
                            elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
                        ) {
                            Column(modifier = Modifier.padding(16.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    RiderDetailIconChip(FoodBuzzIcons.Receipt)
                                    Spacer(Modifier.width(10.dp))
                                    Text("Bill Summary", fontSize = 18.sp, fontWeight = FontWeight.ExtraBold, color = Color(0xFF24152A))
                                }
                                Spacer(Modifier.height(14.dp))
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                    Text("Total", fontSize = 15.sp, fontWeight = FontWeight.Medium, color = Color(0xFF24152A))
                                    Text(
                                        formatTaka(current.totalPoisha),
                                        fontSize = 15.5.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = Color(0xFF24152A),
                                    )
                                }
                                Spacer(Modifier.height(12.dp))
                                if (current.paymentMethod == "cod") {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(14.dp))
                                            .background(Color(0xFFFFF3D9))
                                            .padding(horizontal = 14.dp, vertical = 13.dp),
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Row(verticalAlignment = Alignment.CenterVertically) {
                                                FoodBuzzIcon(FoodBuzzIcons.Wallet, tint = Maroon, size = 22.dp)
                                                Spacer(Modifier.width(10.dp))
                                                Text("Cash to Collect", fontSize = 15.5.sp, fontWeight = FontWeight.ExtraBold, color = Maroon)
                                            }
                                            Text(
                                                formatTaka(current.totalPoisha),
                                                fontSize = 17.sp,
                                                fontWeight = FontWeight.ExtraBold,
                                                color = Maroon,
                                            )
                                        }
                                    }
                                } else {
                                    Text(
                                        "Paid online (${current.paymentMethod.uppercase()}) — no cash to collect.",
                                        fontSize = 13.5.sp,
                                        color = Color(0xFF77717A),
                                    )
                                }
                            }
                        }

                        when (current.status) {
                            "delivered" -> Text(
                                "Delivered ✓",
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Bold,
                                color = Maroon,
                            )
                            "placed", "accepted", "preparing", "ready", "picked_up", "on_the_way" -> {
                                // Primary action is pinned below the scroll content.
                            }
                            else -> Text(
                                "Waiting for status: ${current.status}",
                                fontSize = 14.sp,
                                color = Color(0xFF77717A),
                            )
                        }
                    }
                }
            }
        }

        // ── Pinned orange primary action (same lifecycle transitions) ──
        val primaryAction = current?.let { riderPrimaryAction(it.status) }
        if (current != null && !loading && primaryAction != null) {
            val action = primaryAction
            val label = when (current.status) {
                "placed" -> "Accept order"
                "accepted" -> "Start preparing"
                "preparing" -> "Mark ready"
                "ready" -> "Picked up from restaurant"
                "picked_up" -> "Start delivery (on the way)"
                else -> if (current.paymentMethod == "cod") {
                    "Mark delivered — collected ${formatTaka(current.totalPoisha)}"
                } else {
                    "Mark delivered"
                }
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(CreamBg)
                    .padding(horizontal = 16.dp, vertical = 10.dp),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(58.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .background(Brush.verticalGradient(listOf(Color(0xFFFF9A1F), BrandOrangeSolid)))
                        .clickable(enabled = !busy) { transition(action) },
                    contentAlignment = Alignment.Center,
                ) {
                    if (busy) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(20.dp),
                                color = Color.White,
                                strokeWidth = 2.5.dp,
                            )
                            Spacer(Modifier.width(10.dp))
                            Text("Updating…", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = Color.White)
                        }
                    } else {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            FoodBuzzIcon(FoodBuzzIcons.Scooter, tint = Color.White, size = 28.dp)
                            Spacer(Modifier.width(10.dp))
                            Text(label, fontSize = 17.sp, fontWeight = FontWeight.ExtraBold, color = Color.White, maxLines = 1)
                        }
                    }
                }
            }
        }

        // ── Pre-departure location dialogs (GPS off / permission denied) ──
        if (showLocationOffDialog) {
            AlertDialog(
                onDismissRequest = {
                    showLocationOffDialog = false
                    pendingGoOnTheWay = false
                },
                containerColor = Color.White,
                title = { Text("Turn On Your Location", fontWeight = FontWeight.ExtraBold, color = Color(0xFF24152A)) },
                text = {
                    Text(
                        "Your device location is currently turned off. Please enable location to share your live delivery position with the customer.",
                        color = Color(0xFF4A4450),
                    )
                },
                confirmButton = {
                    Button(
                        onClick = {
                            showLocationOffDialog = false
                            runCatching { context.startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)) }
                                .onFailure { runCatching { context.startActivity(Intent(Settings.ACTION_SETTINGS)) } }
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = Maroon, contentColor = Color.White),
                    ) { Text("Turn On Location", fontWeight = FontWeight.Bold) }
                },
                dismissButton = {
                    TextButton(onClick = {
                        showLocationOffDialog = false
                        pendingGoOnTheWay = false
                    }) { Text("Cancel", fontWeight = FontWeight.Bold, color = Maroon) }
                },
            )
        }
        if (showPermDeniedDialog) {
            AlertDialog(
                onDismissRequest = {
                    showPermDeniedDialog = false
                    pendingGoOnTheWay = false
                },
                containerColor = Color.White,
                title = { Text("Location Permission Needed", fontWeight = FontWeight.ExtraBold, color = Color(0xFF24152A)) },
                text = {
                    Text(
                        "FoodBuzz needs your device location only while you are delivering, so the customer can follow your order live. Your location is never shared outside an active delivery.",
                        color = Color(0xFF4A4450),
                    )
                },
                confirmButton = {
                    Button(
                        onClick = {
                            showPermDeniedDialog = false
                            permissionLauncher.launch(Manifest.permission.ACCESS_FINE_LOCATION)
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = Maroon, contentColor = Color.White),
                    ) { Text("Try Again", fontWeight = FontWeight.Bold) }
                },
                dismissButton = {
                    Row {
                        if (permPermanentlyDenied) {
                            TextButton(onClick = {
                                showPermDeniedDialog = false
                                val intent = Intent(
                                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                    Uri.parse("package:${context.packageName}"),
                                )
                                runCatching { context.startActivity(intent) }
                            }) { Text("Open App Settings", fontWeight = FontWeight.Bold, color = Maroon) }
                        }
                        TextButton(onClick = {
                            showPermDeniedDialog = false
                            pendingGoOnTheWay = false
                        }) { Text("Cancel", fontWeight = FontWeight.Bold, color = Maroon) }
                    }
                },
            )
        }
    }
}

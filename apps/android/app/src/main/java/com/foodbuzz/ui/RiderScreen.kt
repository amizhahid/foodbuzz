package com.foodbuzz.ui

import androidx.compose.ui.res.stringResource
import com.foodbuzz.R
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
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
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
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableIntStateOf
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
import com.foodbuzz.data.RiderReports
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
@OptIn(ExperimentalMaterial3Api::class)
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
    var vehicleType by remember { mutableStateOf(tr(R.string.msg_motorbike, "Motorbike")) }
    var vehicleNumber by remember { mutableStateOf("") }
    var orders by remember { mutableStateOf<List<Order>>(emptyList()) }
    var offers by remember { mutableStateOf<List<RiderOffer>>(emptyList()) }
    var respondingOfferId by remember { mutableStateOf<String?>(null) }
    var offerNowMs by remember { mutableStateOf(0L) }
    var showHistory by remember { mutableStateOf(false) }
    var earnings by remember { mutableStateOf<RiderEarnings?>(null) }
    var riderReports by remember { mutableStateOf<RiderReports?>(null) }
    var riderReportDays by remember { mutableStateOf(7) }
    var todayDelivered by remember { mutableStateOf(0) }
    var todayCodPoisha by remember { mutableStateOf(0) }
    var selectedOrderId by remember { mutableStateOf<String?>(null) }
    var selectedParentId by remember { mutableStateOf<String?>(null) }
    var hasPermission by remember { mutableStateOf(hasLocationPermission(context)) }
    var tab by androidx.compose.runtime.saveable.rememberSaveable(email) { mutableStateOf(0) }
    val scope = rememberCoroutineScope()
    val ptrState = rememberPullToRefreshState()
    var refreshing by remember { mutableStateOf(false) }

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
                val reportsD = async { runCatching { ApiClient.fetchRiderReports(riderReportDays) } }
                val historyD = async { runCatching { ApiClient.fetchRiderOrders(true) } }
                val activeD = async { runCatching { ApiClient.fetchRiderOrders(false) } }
                rider = riderD.await()
                notRegistered = false
                loading = false
                earningsD.await().onSuccess { earnings = it }
                reportsD.await().onSuccess { if (it.days == riderReportDays) riderReports = it }
                historyD.await().onSuccess { history ->
                    val zone = java.time.ZoneId.of("Asia/Dhaka")
                    val midnight = java.time.LocalDate.now(zone).atStartOfDay(zone).toInstant().toEpochMilli()
                    val start = maxOf(midnight, earnings?.launchAt ?: 0L)
                    val todayItems = history.filter { it.status == "delivered" && it.placedAt >= start }
                    todayDelivered = earnings?.todayDelivered ?: todayItems.size
                    todayCodPoisha = earnings?.todayCodPoisha ?: todayItems.filter { it.paymentMethod == "cod" }.sumOf { it.totalPoisha }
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
            error = e.message ?: tr(R.string.msg_couldn_t_load_rider_profile, "Couldn't load rider profile")
        } finally {
            loading = false
        }
    }

    fun pullRefresh() {
        if (refreshing) return
        refreshing = true
        scope.launch { try { loadAll() } finally { refreshing = false } }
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
                error = e.message ?: tr(R.string.msg_couldn_t_update_status, "Couldn't update status")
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
                    "offer_expired" -> tr(R.string.msg_that_offer_expired_a_new_assignment_is_being_arrange, "That offer expired. A new assignment is being arranged.")
                    "offer_not_active" -> tr(R.string.msg_that_offer_is_no_longer_active, "That offer is no longer active.")
                    "order_already_assigned" -> tr(R.string.msg_that_order_was_just_assigned_to_another_rider, "That order was just assigned to another rider.")
                    "rider_busy" -> tr(R.string.msg_you_already_have_an_active_delivery_in_progress, "You already have an active delivery in progress.")
                    else -> friendlyError(e.code)
                }
                runCatching { offers = ApiClient.fetchRiderOffers() }
            } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
                error = e.message ?: tr(R.string.msg_couldn_t_respond_to_the_offer, "Couldn't respond to the offer")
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

    @Composable
    fun RiderNavigation() {
        WorkspaceBottomNav(
            items = listOf(
                BottomNavItem(FoodBuzzIcons.Food, stringResource(R.string.home)),
                BottomNavItem(FoodBuzzIcons.Receipt, stringResource(R.string.orders)),
                BottomNavItem(FoodBuzzIcons.Coins, stringResource(R.string.earnings)),
                BottomNavItem(FoodBuzzIcons.Person, stringResource(R.string.profile)),
                BottomNavItem(FoodBuzzIcons.More, stringResource(R.string.more)),
            ),
            selected = tab,
            onSelect = { idx ->
                selectedParentId = null
                tab = idx
                if (idx == 2) scope.launch {
                    runCatching { ApiClient.fetchRiderReports(riderReportDays) }
                        .onSuccess { if (it.days == riderReportDays) riderReports = it }
                }
            },
        )
    }

    if (tab == 4 && rider != null && selectedParent == null) {
        RiderMoreContent(
            email = email,
            current = requireNotNull(rider),
            avatarUrl = unifiedProfile?.avatarUrl,
            avatarName = unifiedProfile?.displayName,
            onLogout = onLogout,
            onSwitchWorkspace = onSwitchWorkspace,
            onRefresh = { loadAll() },
            onSaveVehicle = { type, number -> rider = ApiClient.changeVehicle(type, number) },
            onBackToHome = { tab = 0 },
            isActive = isActive,
            navigation = { RiderNavigation() },
        )
        return
    }

    Column(modifier = Modifier.fillMaxSize().background(CreamBg)) {
        MaroonHeader(subtitle = stringResource(R.string.rider_panel), collapseProgress = headerCollapse)
        AccountHeaderCard(
            email = email,
            roleLabel = tr(R.string.msg_rider_workspace, "Rider workspace"),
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
                        Text(stringResource(R.string.msg_register_as_a_rider), fontWeight = FontWeight.Bold, fontSize = 17.sp)
                        Text(stringResource(R.string.msg_an_admin_verifies_riders_before_they_can_be_dispatch))
                        Spacer(Modifier.height(8.dp))
                        OutlinedTextField(
                            value = vehicleType,
                            onValueChange = { vehicleType = it },
                            label = { Text(stringResource(R.string.vehicle_type)) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth().bringFocusedIntoView(),
                        )
                        Spacer(Modifier.height(8.dp))
                        OutlinedTextField(
                            value = vehicleNumber,
                            onValueChange = { vehicleNumber = it },
                            label = { Text(stringResource(R.string.vehicle_id)) },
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
                                        error = e.message ?: tr(R.string.msg_registration_failed, "Registration failed")
                                    }
                                }
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text(stringResource(R.string.msg_register)) }
                    }
                }
            }
            rider != null -> {
                val currentRider = rider!!

                @Composable
                fun EarningsCard() {
                    BuzzCard(Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.padding(16.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                                SectionHeading(FoodBuzzIcons.Chart, stringResource(R.string.snapshot))
                                Spacer(Modifier.weight(1f))
                                Row(
                                    modifier = Modifier
                                        .clip(Buzz.pill)
                                        .background(Color(0xFFF6EFE9))
                                        .clickable { scope.launch { loadAll() } }
                                        .padding(horizontal = 12.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    FoodBuzzIcon(FoodBuzzIcons.Calendar, tint = Maroon, size = 15.dp)
                                    Spacer(Modifier.width(6.dp))
                                    Text(stringResource(R.string.msg_today_321), fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = Color(0xFF4A4450))
                                }
                            }
                            Spacer(Modifier.height(12.dp))
                            val earn = earnings
                            val launched = (earn?.launchAt ?: 0) > 0
                            ReportingStart(earn?.launchAt ?: 0L)
                            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                                    StatTile(
                                        modifier = Modifier.weight(1f),
                                        iconRes = FoodBuzzIcons.Bag,
                                        value = "${earn?.deliveredCount ?: 0}",
                                        label = stringResource(R.string.delivered_orders),
                                        background = Buzz.rose,
                                        iconBackground = Color(0xFFF8CDD2),
                                    )
                                    StatTile(
                                        modifier = Modifier.weight(1f),
                                        iconRes = FoodBuzzIcons.Coins, iconTint = Color(0xFFD97706),
                                        value = formatTaka(earn?.deliveryFeePoisha ?: 0),
                                        label = stringResource(if (launched) R.string.msg_delivery_fees_collected else R.string.msg_delivery_fees_n_all_time),
                                        background = Buzz.warm,
                                        iconBackground = Color(0xFFFCE3AC),
                                    )
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                                    StatTile(
                                        modifier = Modifier.weight(1f),
                                        iconRes = FoodBuzzIcons.Wallet,
                                        value = formatTaka(earn?.codCollectedPoisha ?: 0),
                                        label = stringResource(if (launched) R.string.msg_cod_collected else R.string.msg_cod_collected_n_all_time),
                                        background = Color(0xFFE8F1FD),
                                        iconBackground = Color(0xFFC7DFFB),
                                    )
                                    StatTile(
                                        modifier = Modifier.weight(1f),
                                        iconRes = FoodBuzzIcons.Clock,
                                        value = tr(R.string.msg_1_delivered, "%1\$s delivered", todayDelivered),
                                        label = tr(R.string.msg_1_cod_collected_today, "%1\$s COD collected today", formatTaka(todayCodPoisha)),
                                        background = Color(0xFFE3F7EC),
                                        iconBackground = Color(0xFFBDEBCB),
                                    )
                                }
                            }
                        }
                    }
                }

                @Composable
                fun RiderReportsSection() {
                    val ranges = listOf(
                        1 to tr(R.string.msg_today, "Today"),
                        7 to tr(R.string.msg_7_days, "7 Days"),
                        30 to tr(R.string.msg_30_days, "30 Days"),
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        Row(horizontalArrangement = Arrangement.spacedBy(Buzz.gap), modifier = Modifier.fillMaxWidth()) {
                            ranges.forEach { (days, label) ->
                                val selected = riderReportDays == days
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .clip(Buzz.pill)
                                        .background(if (selected) Maroon else Color.White)
                                        .border(1.dp, if (selected) Maroon else Buzz.outline, Buzz.pill)
                                        .clickable {
                                            riderReportDays = days
                                            scope.launch {
                                                runCatching { ApiClient.fetchRiderReports(days) }
                                                    .onSuccess { if (days == riderReportDays) riderReports = it }
                                                    .onFailure { error = tr(R.string.cod_retry, "Unable to load. Try again.") }
                                            }
                                        }
                                        .padding(vertical = 10.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(label, fontSize = 13.sp, fontWeight = FontWeight.Bold, color = if (selected) Color.White else Color(0xFF4A4450))
                                }
                            }
                        }
                        val r = riderReports?.takeIf { it.days == riderReportDays }
                        ReportingStart(r?.launchAt ?: 0L)
                        if (r == null) {
                            Box(modifier = Modifier.fillMaxWidth().padding(vertical = 40.dp), contentAlignment = Alignment.Center) {
                                CircularProgressIndicator(color = Maroon)
                            }
                        } else {
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                                StatTile(
                                    modifier = Modifier.weight(1f),
                                    iconRes = FoodBuzzIcons.Bag,
                                    value = "${r.deliveredCount}",
                                    label = stringResource(R.string.delivered_orders),
                                    background = Buzz.rose,
                                    iconBackground = Color(0xFFF8CDD2),
                                )
                                StatTile(
                                    modifier = Modifier.weight(1f),
                                    iconRes = FoodBuzzIcons.Coins, iconTint = Color(0xFFD97706),
                                    value = formatTaka(r.deliveryFeePoisha),
                                    label = tr(R.string.msg_earnings, "Earnings"),
                                    background = Color(0xFFFFFBEB),
                                    iconBackground = Color(0xFFFDE8B0),
                                )
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                                StatTile(
                                    modifier = Modifier.weight(1f),
                                    iconRes = FoodBuzzIcons.Wallet,
                                    value = formatTaka(r.codCollectedPoisha),
                                    label = tr(R.string.msg_cod_collected, "COD collected"),
                                    background = Color(0xFFE8F1FD),
                                    iconBackground = Color(0xFFC7DFFB),
                                )
                                StatTile(
                                    modifier = Modifier.weight(1f),
                                    iconRes = FoodBuzzIcons.Clock,
                                    value = formatTaka(r.avgFeePerDeliveryPoisha),
                                    label = tr(R.string.msg_avg_per_delivery, "Avg / delivery"),
                                    background = Color(0xFFE3F7EC),
                                    iconBackground = Color(0xFFBDEBCB),
                                )
                            }
                            r.onlineMinutes?.let { OnlineDuration(it) }
                            r.codDepositedPoisha?.let { Text(stringResource(R.string.cod_paid_period, formatTaka(it))) }
                            StatementPanel(null, r)
                            if (r.previous.deliveredCount > 0 || r.previous.deliveryFeePoisha > 0) {
                                Text(
                                    tr(
                                        R.string.msg_up_x_down_y,
                                        "%1\$s vs previous period",
                                        listOfNotNull(
                                            deltaLabel(r.deliveryFeePoisha, r.previous.deliveryFeePoisha)?.let { "Fees $it" },
                                            deltaLabel(r.deliveredCount, r.previous.deliveredCount)?.let { "Deliveries $it" },
                                            deltaLabel(r.codCollectedPoisha, r.previous.codCollectedPoisha)?.let { "COD $it" },
                                        ).joinToString(" · "),
                                    ),
                                    fontSize = 12.sp,
                                    color = BuzzSecondary,
                                )
                            }
                            BuzzCard(Modifier.fillMaxWidth()) {
                                Column(modifier = Modifier.padding(16.dp)) {
                                    SectionHeading(FoodBuzzIcons.Chart, stringResource(R.string.msg_daily_breakdown))
                                    Spacer(Modifier.height(12.dp))
                                    val byDay = r.daily.associateBy { it.day }
                                    val today = java.time.LocalDate.now(java.time.ZoneId.of("Asia/Dhaka"))
                                    val daysList = (0 until riderReportDays).map { offset ->
                                        val date = today.minusDays((riderReportDays - 1 - offset).toLong())
                                        date to (byDay[date.toString()] ?: com.foodbuzz.data.RiderDailyReport(date.toString(), 0, 0, 0))
                                    }
                                    val maxFees = (daysList.maxOfOrNull { it.second.feesPoisha } ?: 0).coerceAtLeast(1)
                                    Canvas(modifier = Modifier.fillMaxWidth().height(120.dp)) {
                                        val barCount = daysList.size.coerceAtLeast(1)
                                        val gap = 6.dp.toPx()
                                        val barWidth = (size.width - gap * (barCount - 1)) / barCount
                                        daysList.forEachIndexed { index, (_, day) ->
                                            val barHeight = (day.feesPoisha.toFloat() / maxFees) * size.height
                                            val x = index * (barWidth + gap)
                                            drawRoundRect(
                                                color = Maroon,
                                                topLeft = Offset(x, size.height - barHeight),
                                                size = Size(barWidth, barHeight.coerceAtLeast(4.dp.toPx())),
                                                cornerRadius = CornerRadius(6.dp.toPx(), 6.dp.toPx()),
                                            )
                                        }
                                    }
                                    Spacer(Modifier.height(10.dp))
                                    daysList.reversed().forEach { (date, day) ->
                                        Row(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                                            Text(date.toString(), fontSize = 12.5.sp, color = BuzzInk)
                                            Text(
                                                tr(R.string.msg_deliveries_fees_cod, "%1\$s deliveries · %2\$s fees · %3\$s COD", day.deliveries, formatTaka(day.feesPoisha), formatTaka(day.codPoisha)),
                                                fontSize = 12.5.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                color = BuzzInk,
                                            )
                                        }
                                    }
                                }
                            }
                            BuzzCard(Modifier.fillMaxWidth()) {
                                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    SectionHeading(FoodBuzzIcons.Chart, tr(R.string.msg_performance, "Performance"))
                                    r.offers.acceptanceRate?.let { rate ->
                                        ReportRow(tr(R.string.msg_acceptance_rate, "Acceptance rate"), "${formatQty(rate)}%")
                                    }
                                    ReportRow(tr(R.string.msg_offers_accepted, "Offers accepted"), "${r.offers.accepted}")
                                    ReportRow(tr(R.string.msg_offers_declined, "Offers declined"), "${r.offers.declined}")
                                    r.avgDeliveryMinutes?.let { mins ->
                                        ReportRow(tr(R.string.msg_avg_delivery_time, "Avg delivery time"), tr(R.string.msg_x_min, "%1\$s min", formatQty(mins)))
                                    }
                                    ReportRow(tr(R.string.msg_cod_orders, "COD orders"), "${r.codOrders}")
                                }
                            }
                        }
                    }
                }

                @Composable
                fun OffersSection() {
                    val liveOffers = offers.filter { it.expiresAt > offerNowMs }
                    if (liveOffers.isEmpty()) return
                    Column(verticalArrangement = Arrangement.spacedBy(Buzz.inset)) {
                        SectionHeading(FoodBuzzIcons.Scooter, tr(R.string.msg_new_delivery_offer, "New delivery offer"))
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
                                            color = if (secondsLeft <= 10) Buzz.error else Maroon,
                                        )
                                    }
                                    Text(offer.restaurantName, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                                    val offerPickups = offer.pickups
                                    if (offer.parentOrderId != null && !offerPickups.isNullOrEmpty()) {
                                        Spacer(Modifier.height(6.dp))
                                        Text(
                                            stringResource(R.string.msg_multi_store_pickup_1_stores_one_delivery, offerPickups.size),
                                            fontSize = 13.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = Maroon,
                                        )
                                        offerPickups.forEachIndexed { pIndex, stop ->
                                            Text(
                                                "${(stop.pickupSequence ?: (pIndex + 1))}. ${stop.businessName}" +
                                                    (stop.pickupAddress?.takeIf { it.isNotBlank() }?.let { " — $it" } ?: ""),
                                                fontSize = 13.sp,
                                                color = BuzzInk,
                                            )
                                            val stopItems = stop.items.joinToString(", ") { "${it.qty} × ${it.name}" }
                                            if (stopItems.isNotBlank()) {
                                                Text("    $stopItems", fontSize = 12.5.sp, color = BuzzSecondary)
                                            }
                                        }
                                    } else {
                                        offer.pickupAddress?.takeIf { it.isNotBlank() }?.let {
                                            Text(stringResource(R.string.msg_pickup_1, it), fontSize = 13.sp, color = BuzzSecondary)
                                        }
                                    }
                                    offer.deliveryAddress?.takeIf { it.isNotBlank() }?.let {
                                        Text(stringResource(R.string.msg_deliver_to_1, it), fontSize = 13.sp, color = BuzzSecondary)
                                    }
                                    val distText = listOfNotNull(
                                        offer.distanceKm?.let { tr(R.string.msg_pickup_1_km, "Pickup ~%1\$s km", "%.1f".format(it)) },
                                        offer.deliveryDistanceKm?.let { tr(R.string.msg_delivery_1_km, "Delivery ~%1\$s km", "%.1f".format(it)) },
                                    ).joinToString(" • ")
                                    if (distText.isNotBlank()) {
                                        Text(distText, fontSize = 13.sp, color = BuzzSecondary)
                                    }
                                    Text(
                                        stringResource(R.string.msg_you_earn_1_delivery_fee, formatTaka(offer.estimatedEarningsPoisha)),
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = Color(0xFF15803D),
                                    )
                                    Spacer(Modifier.height(10.dp))
                                    Row(horizontalArrangement = Arrangement.spacedBy(Buzz.gap), modifier = Modifier.fillMaxWidth()) {
                                        OutlinedButton(
                                            enabled = respondingOfferId == null,
                                            onClick = { respondOffer(offer, accept = false) },
                                            modifier = Modifier.weight(1f),
                                        ) { Text(stringResource(R.string.decline)) }
                                        Button(
                                            enabled = respondingOfferId == null,
                                            colors = ButtonDefaults.buttonColors(containerColor = Maroon),
                                            onClick = { respondOffer(offer, accept = true) },
                                            modifier = Modifier.weight(1f),
                                        ) { Text(if (respondingOfferId == offer.id) tr(R.string.msg_accepting, "Accepting…") else stringResource(R.string.accept)) }
                                    }
                                }
                            }
                        }
                    }
                }

                @Composable
                fun OrdersSection() {
                    Column(verticalArrangement = Arrangement.spacedBy(Buzz.inset)) {
                        SegmentedPills(
                            labels = listOf(tr(R.string.msg_active_orders_43, "Active Orders"), tr(R.string.msg_completed_orders, "Completed Orders")),
                            selected = if (showHistory) 1 else 0,
                            onSelect = { showHistory = it == 1 },
                        )
                        if (orders.isEmpty()) {
                            EmptyState(
                                iconRes = FoodBuzzIcons.Package,
                                title = if (showHistory) tr(R.string.msg_no_delivered_orders_yet, "No delivered orders yet.") else tr(R.string.msg_no_assigned_orders_yet, "No assigned orders yet."),
                                subtitle = if (showHistory) tr(R.string.msg_delivered_orders_will_appear_here_once_you_complete, "Delivered orders will appear here once you complete them.")
                                else tr(R.string.msg_your_active_orders_will_appear_here_once_dispatch_as, "Your active orders will appear here once dispatch assigns them. Stay online!"),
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
                                        OrderBadge(order.status)
                                        if (order.paymentMethod == "cod" && !showHistory) {
                                            Text(stringResource(R.string.msg_collect_1_cash_on_delivery, formatTaka(order.totalPoisha)), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Color(0xFF15803D))
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                PullToRefreshBox(
                    isRefreshing = refreshing,
                    onRefresh = { pullRefresh() },
                    state = ptrState,
                    indicator = {
                        PullToRefreshDefaults.Indicator(
                            state = ptrState,
                            isRefreshing = refreshing,
                            modifier = Modifier.align(Alignment.TopCenter),
                            containerColor = Color.White,
                            color = Maroon,
                        )
                    },
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                ) {
                LazyColumn(
                    state = headerListState,
                    modifier = Modifier.fillMaxSize(),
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
                                                if (currentRider.isVerified) tr(R.string.msg_verified_rider, "Verified rider") else tr(R.string.msg_waiting_for_verification, "Waiting for verification"),
                                                fontSize = 20.sp,
                                                fontWeight = FontWeight.ExtraBold,
                                                color = Color.White,
                                                modifier = Modifier.weight(1f),
                                            )
                                            // Online pill toggle (custom, screenshot-style)
                                            Row(
                                                modifier = Modifier
                                                    .clip(Buzz.pill)
                                                    .background(if (currentRider.isOnline) Color(0xFF22C55E) else Color(0xFF6B7280))
                                                    .clickable(enabled = currentRider.isVerified) {
                                                        setOnline(!currentRider.isOnline)
                                                    }
                                                    .padding(horizontal = 12.dp, vertical = 6.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                            ) {
                                                Text(
                                                    if (currentRider.isOnline) tr(R.string.msg_online, "Online") else tr(R.string.msg_offline, "Offline"),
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
                                                    .clip(Buzz.pill)
                                                    .background(Color(0xFFFBBF24))
                                                    .padding(horizontal = 8.dp, vertical = 2.dp),
                                            ) {
                                                Text(stringResource(R.string.msg_verified_340), fontSize = 11.sp, fontWeight = FontWeight.ExtraBold, color = BuzzInk)
                                            }
                                        }
                                        Spacer(Modifier.height(10.dp))
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            FoodBuzzIcon(FoodBuzzIcons.Scooter, tint = BrandGold, size = 16.dp)
                                            Spacer(Modifier.width(6.dp))
                                            Text(
                                                "${currentRider.vehicleType ?: tr(R.string.msg_vehicle, "Vehicle")} • ${currentRider.vehicleNumber ?: ""}",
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
                                                if (currentRider.isOnline) tr(R.string.msg_you_are_online_waiting_for_orders, "You are online — waiting for orders.") else tr(R.string.msg_you_are_offline_go_online_to_receive_deliveries, "You are offline. Go online to receive deliveries."),
                                                fontSize = 13.5.sp,
                                                color = Color.White.copy(alpha = 0.95f),
                                            )
                                        }
                                        if (!hasPermission) {
                                            Spacer(Modifier.height(8.dp))
                                            Text(stringResource(R.string.msg_location_permission_is_needed_for_live_tracking_duri), fontSize = 12.5.sp, color = Color.White.copy(alpha = 0.8f))
                                            TextButton(onClick = {
                                                permissionLauncher.launch(Manifest.permission.ACCESS_FINE_LOCATION)
                                            }) { Text(stringResource(R.string.allow_location), color = BrandGold, fontWeight = FontWeight.Bold) }
                                        }
                                    }
                                }
                            }
                            item { OffersSection() }
                            item { EarningsCard() }
                            item { OrdersSection() }
                        }
                        1 -> item { OrdersSection() }
                        2 -> item { RiderReportsSection() }
                        3 -> item {
                            BuzzCard(
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(20.dp),
                            ) {
                                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                    SectionHeading(FoodBuzzIcons.Person, tr(R.string.msg_profile, "Profile"))
                                    unifiedProfile?.let { prof ->
                                        FoodBuzzProfileSettings(
                                            profile = prof,
                                            onProfileChanged = { scope.launch { runCatching { unifiedProfile = ProfileRepository.load(email, force = true) } } },
                                        )
                                    }
                                    ProfileRow(tr(R.string.msg_email, "Email"), email)
                                    ProfileRow(tr(R.string.msg_vehicle, "Vehicle"), "${currentRider.vehicleType ?: tr(R.string.msg_vehicle, "Vehicle")} • ${currentRider.vehicleNumber ?: ""}")
                                    ProfileRow(tr(R.string.msg_verified_346, "Verified"), if (currentRider.isVerified) tr(R.string.msg_yes_347, "Yes ✓") else tr(R.string.msg_waiting_for_admin, "Waiting for admin"))
                                    ProfileRow(tr(R.string.msg_status, "Status"), if (currentRider.isOnline) tr(R.string.msg_online, "Online") else tr(R.string.msg_offline, "Offline"))
                                    ProfileRow(tr(R.string.msg_location_permission, "Location permission"), if (hasPermission) tr(R.string.msg_granted, "Granted") else tr(R.string.msg_not_granted, "Not granted"))
                                    if (!hasPermission) {
                                        Button(
                                            colors = ButtonDefaults.buttonColors(containerColor = Maroon),
                                            onClick = { permissionLauncher.launch(Manifest.permission.ACCESS_FINE_LOCATION) },
                                            modifier = Modifier.fillMaxWidth(),
                                        ) { Text(stringResource(R.string.allow_location)) }
                                    }
                                }
                            }
                        }
                    }
                }
                }

                RiderNavigation()
            }
        }
    }
}

@Composable
private fun ProfileRow(label: String, value: String) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, fontSize = 14.sp, color = BuzzSecondary)
        Text(value, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = BuzzInk)
    }
}

/** Gold-circle icon chip used by the rider detail card headings. */
@Composable
private fun RiderDetailIconChip(iconRes: Int) {
    Box(
        modifier = Modifier.size(36.dp).clip(CircleShape).background(Buzz.warm),
        contentAlignment = Alignment.Center,
    ) {
        FoodBuzzIcon(iconRes, tint = Maroon, size = 20.dp)
    }
}

/** Cream status badge with scooter icon (reference treatment; label follows the real order status). */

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
    var showDeliverOtpDialog by remember { mutableStateOf(false) }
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
                error = e.message ?: tr(R.string.msg_couldn_t_load_order, "Couldn't load order")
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

    fun transition(action: String, deliveryOtp: String? = null) {
        if (busy) return // repeated taps while a transition is in flight are ignored
        if (action == "deliver" && deliveryOtp == null && order?.deliveryOtpRequired == true) {
            showDeliverOtpDialog = true
            return
        }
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
                order = ApiClient.riderTransition(orderId, action, deliveryOtp)
            } catch (e: ApiException) {
                error = friendlyError(e.code, e.attemptsRemaining)
            } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
                error = e.message ?: tr(R.string.msg_couldn_t_update_order, "Couldn't update order")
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
        FoodBuzzAppHeader(title = tr(R.string.msg_order_details, "Order Details"), onBack = onBack)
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
                        BuzzCard(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(20.dp),
                        ) {
                            Column(modifier = Modifier.padding(16.dp)) {
                                ErrorText(error)
                                Text(
                                    stringResource(R.string.msg_order_not_found),
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = BuzzInk,
                                )
                            }
                        }
                    }
                    else -> {
                        // ── Order information card ──
                        BuzzCard(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(20.dp),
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
                                            color = BuzzInk,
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
                                            color = BuzzInk,
                                            maxLines = 2,
                                        )
                                    }
                                }
                                Spacer(Modifier.width(10.dp))
                                OrderBadge(current.status)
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
                        BuzzCard(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(20.dp),
                        ) {
                            Column(modifier = Modifier.padding(16.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    RiderDetailIconChip(FoodBuzzIcons.Person)
                                    Spacer(Modifier.width(10.dp))
                                    Text(stringResource(R.string.msg_customer), fontSize = 18.sp, fontWeight = FontWeight.ExtraBold, color = BuzzInk)
                                }
                                Spacer(Modifier.height(12.dp))
                                Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            current.customerName ?: tr(R.string.msg_customer, "Customer"),
                                            fontSize = 18.sp,
                                            fontWeight = FontWeight.ExtraBold,
                                            color = BuzzInk,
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
                                                    color = BuzzInk,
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
                                                    color = BuzzInk,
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
                                                    label = tr(R.string.msg_call, "Call"),
                                                    containerColor = Buzz.rose,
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
                                                    label = tr(R.string.msg_navigate, "Navigate"),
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
                                        .background(Buzz.rose)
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
                                                    stringResource(R.string.msg_device_location_is_turned_off_the_customer_can_t_see),
                                                    fontSize = 13.5.sp,
                                                    fontWeight = FontWeight.SemiBold,
                                                    color = Buzz.error,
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
                                                        stringResource(R.string.msg_live_location_sharing_with_customer),
                                                        fontSize = 13.5.sp,
                                                        fontWeight = FontWeight.SemiBold,
                                                        color = Buzz.success,
                                                        lineHeight = 18.sp,
                                                    )
                                                }
                                                status == "on_the_way" && hasPermission -> Text(
                                                    stringResource(R.string.msg_starting_live_location),
                                                    fontSize = 13.5.sp,
                                                    fontWeight = FontWeight.Medium,
                                                    color = BuzzInk,
                                                    lineHeight = 18.sp,
                                                )
                                                hasPermission -> Text(
                                                    stringResource(R.string.msg_your_location_will_be_shared_with_the_customer_once),
                                                    fontSize = 13.5.sp,
                                                    fontWeight = FontWeight.Medium,
                                                    color = BuzzInk,
                                                    lineHeight = 18.sp,
                                                )
                                                else -> {
                                                    Text(
                                                        stringResource(R.string.msg_live_tracking_is_off_location_permission_needed_so_t),
                                                        fontSize = 13.5.sp,
                                                        fontWeight = FontWeight.Medium,
                                                        color = BuzzInk,
                                                        lineHeight = 18.sp,
                                                    )
                                                    TextButton(onClick = {
                                                        permissionLauncher.launch(Manifest.permission.ACCESS_FINE_LOCATION)
                                                    }) { Text(stringResource(R.string.msg_allow_location_sharing), fontWeight = FontWeight.Bold, color = Maroon) }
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
                                .clip(Buzz.pill)
                                .background(Maroon)
                                .clickable { showChat = true },
                            contentAlignment = Alignment.Center,
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                FoodBuzzIcon(FoodBuzzIcons.Chat, tint = Color.White, size = 18.dp)
                                Spacer(Modifier.width(8.dp))
                                Text(stringResource(R.string.msg_chat_with_customer), fontSize = 15.sp, fontWeight = FontWeight.Bold, color = Color.White)
                            }
                        }
                        OrderChatDialog(
                            workspace = ChatWorkspace.Rider,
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
                                BuzzCard(
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(20.dp),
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
                                                stringResource(R.string.msg_customer_location_tap_navigate_for_turn_by_turn_dire),
                                                fontSize = 13.sp,
                                                fontWeight = FontWeight.Medium,
                                                color = BuzzInk,
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        // ── Items card ──
                        BuzzCard(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(20.dp),
                        ) {
                            Column(modifier = Modifier.padding(16.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    RiderDetailIconChip(FoodBuzzIcons.Bag)
                                    Spacer(Modifier.width(10.dp))
                                    Text(
                                        stringResource(R.string.msg_items_1, current.items.size),
                                        fontSize = 18.sp,
                                        fontWeight = FontWeight.ExtraBold,
                                        color = BuzzInk,
                                    )
                                }
                                Spacer(Modifier.height(12.dp))
                                if (current.items.isEmpty()) {
                                    Text(stringResource(R.string.msg_no_items_on_this_order), fontSize = 14.sp, color = BuzzSecondary)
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
                                                FoodBuzzIcon(FoodBuzzIcons.Bag, tint = BrandGold, size = 26.dp)
                                            }
                                        }
                                        Spacer(Modifier.width(12.dp))
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                item.name,
                                                fontSize = 15.5.sp,
                                                fontWeight = FontWeight.Bold,
                                                color = BuzzInk,
                                                lineHeight = 20.sp,
                                            )
                                            Spacer(Modifier.height(3.dp))
                                            Text(stringResource(R.string.msg_qty_1, item.qty), fontSize = 13.5.sp, color = BuzzSecondary)
                                        }
                                        Spacer(Modifier.width(10.dp))
                                        Text(
                                            formatTaka(item.lineTotalPoisha),
                                            fontSize = 15.5.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = BuzzInk,
                                        )
                                    }
                                }
                            }
                        }

                        // ── Bill summary card (server-provided total only) ──
                        BuzzCard(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(20.dp),
                        ) {
                            Column(modifier = Modifier.padding(16.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    RiderDetailIconChip(FoodBuzzIcons.Receipt)
                                    Spacer(Modifier.width(10.dp))
                                    Text(stringResource(R.string.msg_bill_summary), fontSize = 18.sp, fontWeight = FontWeight.ExtraBold, color = BuzzInk)
                                }
                                Spacer(Modifier.height(14.dp))
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                    Text(stringResource(R.string.total), fontSize = 15.sp, fontWeight = FontWeight.Medium, color = BuzzInk)
                                    Text(
                                        formatTaka(current.totalPoisha),
                                        fontSize = 15.5.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = BuzzInk,
                                    )
                                }
                                Spacer(Modifier.height(12.dp))
                                if (current.paymentMethod == "cod") {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(14.dp))
                                            .background(Buzz.warm)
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
                                                Text(stringResource(R.string.msg_cash_to_collect), fontSize = 15.5.sp, fontWeight = FontWeight.ExtraBold, color = Maroon)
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
                                        stringResource(R.string.msg_paid_online_1_no_cash_to_collect, current.paymentMethod.uppercase()),
                                        fontSize = 13.5.sp,
                                        color = BuzzSecondary,
                                    )
                                }
                            }
                        }

                        when (current.status) {
                            "delivered" -> Text(
                                stringResource(R.string.msg_delivered_48),
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Bold,
                                color = Maroon,
                            )
                            "placed", "accepted", "preparing", "ready", "picked_up", "on_the_way" -> {
                                // Primary action is pinned below the scroll content.
                            }
                            else -> Text(
                                stringResource(R.string.msg_waiting_for_status_1, current.status),
                                fontSize = 14.sp,
                                color = BuzzSecondary,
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
                "placed" -> tr(R.string.msg_accept_order, "Accept order")
                "accepted" -> tr(R.string.msg_start_preparing_108, "Start preparing")
                "preparing" -> tr(R.string.msg_mark_ready_109, "Mark ready")
                "ready" -> tr(R.string.msg_picked_up_from_restaurant, "Picked up from restaurant")
                "picked_up" -> tr(R.string.msg_start_delivery_on_the_way, "Start delivery (on the way)")
                else -> if (current.paymentMethod == "cod") {
                    tr(R.string.msg_mark_delivered_collected_1, "Mark delivered — collected %1\$s", formatTaka(current.totalPoisha))
                } else {
                    tr(R.string.msg_mark_delivered_112, "Mark delivered")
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
                        .clip(Buzz.pill)
                        .background(Brush.verticalGradient(listOf(Color(0xFFFF9A1F), BrandOrange)))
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
                            Text(stringResource(R.string.msg_updating), fontSize = 16.sp, fontWeight = FontWeight.Bold, color = Color.White)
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

        if (showDeliverOtpDialog) {
            DeliveryOtpDialog(
                onDismiss = { showDeliverOtpDialog = false },
                onConfirm = { code ->
                    showDeliverOtpDialog = false
                    transition("deliver", code)
                },
            )
        }

        // ── Pre-departure location dialogs (GPS off / permission denied) ──
        if (showLocationOffDialog) {
            AlertDialog(
                onDismissRequest = {
                    showLocationOffDialog = false
                    pendingGoOnTheWay = false
                },
                containerColor = Color.White,
                title = { Text(stringResource(R.string.msg_turn_on_your_location), fontWeight = FontWeight.ExtraBold, color = BuzzInk) },
                text = {
                    Text(
                        stringResource(R.string.msg_your_device_location_is_currently_turned_off_please),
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
                    ) { Text(stringResource(R.string.msg_turn_on_location), fontWeight = FontWeight.Bold) }
                },
                dismissButton = {
                    TextButton(onClick = {
                        showLocationOffDialog = false
                        pendingGoOnTheWay = false
                    }) { Text(stringResource(R.string.cancel), fontWeight = FontWeight.Bold, color = Maroon) }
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
                title = { Text(stringResource(R.string.msg_location_permission_needed), fontWeight = FontWeight.ExtraBold, color = BuzzInk) },
                text = {
                    Text(
                        stringResource(R.string.msg_foodbuzz_needs_your_device_location_only_while_you_a),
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
                    ) { Text(stringResource(R.string.msg_try_again), fontWeight = FontWeight.Bold) }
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
                            }) { Text(stringResource(R.string.msg_open_app_settings), fontWeight = FontWeight.Bold, color = Maroon) }
                        }
                        TextButton(onClick = {
                            showPermDeniedDialog = false
                            pendingGoOnTheWay = false
                        }) { Text(stringResource(R.string.cancel), fontWeight = FontWeight.Bold, color = Maroon) }
                    }
                },
            )
        }
    }
}

/** Rider "More" tab: readable cream workspace with vehicle editing and account actions. */
@Composable
@OptIn(ExperimentalMaterial3Api::class)
internal fun RiderMoreContent(
    email: String,
    current: RiderInfo,
    avatarUrl: String? = null,
    avatarName: String? = null,
    onLogout: () -> Unit,
    onSwitchWorkspace: (() -> Unit)? = null,
    onRefresh: suspend () -> Unit,
    onSaveVehicle: suspend (String, String) -> Unit,
    onBackToHome: () -> Unit,
    isActive: Boolean = true,
    initialEditing: Boolean = false,
    modifier: Modifier = Modifier,
    navigation: (@Composable () -> Unit)? = null,
) {
    var support by remember { mutableStateOf(false) }
    var editing by remember(current.id) { mutableStateOf(initialEditing && !current.isOnline) }
    var type by remember(current.vehicleType, current.vehicleNumber) {
        mutableStateOf(current.vehicleType.orEmpty())
    }
    var number by remember(current.vehicleType, current.vehicleNumber) {
        mutableStateOf(current.vehicleNumber.orEmpty())
    }
    var saving by remember { mutableStateOf(false) }
    var result by remember(current.id) { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()
    val ptrState = rememberPullToRefreshState()
    var refreshing by remember { mutableStateOf(false) }
    fun refreshNow() {
        if (refreshing) return
        refreshing = true
        scope.launch { try { onRefresh() } finally { refreshing = false } }
    }

    androidx.activity.compose.BackHandler(enabled = isActive) {
        if (support) support = false else onBackToHome()
    }

    if (support) {
        SupportCenterScreen(onBack = { support = false }, isActive = isActive)
        return
    }

    val changed = type.trim() != current.vehicleType.orEmpty() ||
        number.trim() != current.vehicleNumber.orEmpty()
    val canSave = !saving && !current.isOnline && type.isNotBlank() && changed

    Column(modifier = modifier.fillMaxSize().background(CreamBg)) {
        MaroonHeader(subtitle = stringResource(R.string.more))
        AccountHeaderCard(
            email = email,
            roleLabel = tr(R.string.msg_rider_workspace, "Rider workspace"),
            avatarIconRes = FoodBuzzIcons.Scooter,
            avatarUrl = avatarUrl,
            avatarName = avatarName,
            avatarBackground = Color(0xFFF59E0B),
            trailing = {
                if (onSwitchWorkspace != null) SwitchWorkspacePill(onSwitchWorkspace) else LogoutPill(onLogout)
            },
        )
        PullToRefreshBox(
            isRefreshing = refreshing,
            onRefresh = { refreshNow() },
            state = ptrState,
            indicator = {
                PullToRefreshDefaults.Indicator(
                    state = ptrState,
                    isRefreshing = refreshing,
                    modifier = Modifier.align(Alignment.TopCenter),
                    containerColor = Color.White,
                    color = Maroon,
                )
            },
            modifier = Modifier.weight(1f).fillMaxWidth(),
        ) {
        Column(
            modifier = Modifier.fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = Color.White),
                elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier.size(44.dp).clip(CircleShape).background(Color(0xFFFFF1DE)),
                            contentAlignment = Alignment.Center,
                        ) {
                            FoodBuzzIcon(FoodBuzzIcons.Scooter, tint = Color(0xFFD97706), size = 24.dp)
                        }
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                stringResource(R.string.vehicle),
                                fontWeight = FontWeight.ExtraBold,
                                fontSize = 17.sp,
                                color = BuzzInk,
                            )
                            Text(
                                if (current.isVerified) stringResource(R.string.msg_verified_346)
                                else stringResource(R.string.msg_waiting_for_admin),
                                fontSize = 13.sp,
                                color = BuzzSecondary,
                            )
                        }
                        Box(
                            modifier = Modifier.clip(Buzz.pill)
                                .background(if (current.isOnline) Color(0xFFE6F4EA) else Color(0xFFF1ECE6))
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                        ) {
                            Text(
                                stringResource(if (current.isOnline) R.string.msg_online else R.string.msg_offline),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                color = if (current.isOnline) Color(0xFF15803D) else BuzzSecondary,
                            )
                        }
                    }

                    if (!editing) {
                        ProfileRow(
                            stringResource(R.string.vehicle_type),
                            current.vehicleType?.takeIf { it.isNotBlank() }
                                ?: stringResource(R.string.msg_vehicle),
                        )
                        ProfileRow(
                            stringResource(R.string.vehicle_id),
                            current.vehicleNumber?.takeIf { it.isNotBlank() } ?: "—",
                        )
                        if (current.isOnline) {
                            Text(
                                stringResource(R.string.rider_vehicle_notice),
                                fontSize = 13.sp,
                                color = BuzzSecondary,
                            )
                        } else {
                            TextButton(onClick = { editing = true; result = 0 }) {
                                FoodBuzzIcon(FoodBuzzIcons.Edit, tint = Maroon, size = 18.dp)
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    stringResource(R.string.rider_edit_vehicle),
                                    fontWeight = FontWeight.Bold,
                                    color = Maroon,
                                )
                            }
                        }
                    } else {
                        Row(
                            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
                                .background(Color(0xFFFFF1DE))
                                .padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            FoodBuzzIcon(FoodBuzzIcons.Info, tint = Color(0xFFD97706), size = 20.dp)
                            Spacer(Modifier.width(10.dp))
                            Text(
                                stringResource(R.string.rider_vehicle_notice),
                                modifier = Modifier.weight(1f),
                                fontSize = 13.sp,
                                color = BuzzInk,
                            )
                        }
                        FoodBuzzTextField(
                            value = type,
                            onValueChange = { type = it.take(40) },
                            placeholder = stringResource(R.string.vehicle_type),
                            iconRes = FoodBuzzIcons.Scooter,
                            enabled = !saving,
                        )
                        FoodBuzzTextField(
                            value = number,
                            onValueChange = { number = it.take(20) },
                            placeholder = stringResource(R.string.vehicle_id),
                            iconRes = FoodBuzzIcons.Tag,
                            enabled = !saving,
                        )
                        if (result != 0) {
                            Text(
                                stringResource(result),
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = if (result == R.string.pw_saved) Color(0xFF15803D) else Buzz.error,
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            TextButton(
                                onClick = {
                                    type = current.vehicleType.orEmpty()
                                    number = current.vehicleNumber.orEmpty()
                                    editing = false
                                    result = 0
                                },
                                enabled = !saving,
                            ) {
                                Text(
                                    stringResource(R.string.cancel),
                                    fontWeight = FontWeight.Bold,
                                    color = Maroon,
                                )
                            }
                            FoodBuzzPrimaryButton(
                                text = stringResource(R.string.save),
                                onClick = {
                                    saving = true
                                    scope.launch {
                                        try {
                                            onSaveVehicle(type.trim(), number.trim())
                                            result = R.string.pw_saved
                                            editing = false
                                        } catch (e: kotlinx.coroutines.CancellationException) {
                                            throw e
                                        } catch (_: Exception) {
                                            result = R.string.net_failed
                                        } finally {
                                            saving = false
                                        }
                                    }
                                },
                                modifier = Modifier.weight(1f),
                                enabled = canSave,
                                iconRes = FoodBuzzIcons.Check,
                            )
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
                    .background(Color(0xFFFFF1DE))
                    .padding(14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                FoodBuzzIcon(FoodBuzzIcons.Pin, tint = Color(0xFFD97706), size = 22.dp)
                Spacer(Modifier.width(10.dp))
                Text(
                    stringResource(R.string.msg_while_a_delivery_is_active_your_location_is_shared_w),
                    modifier = Modifier.weight(1f),
                    fontSize = 13.sp,
                    color = BuzzInk,
                )
            }

            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = Color.White),
                elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
            ) {
                Column {
                    RiderMoreAction(FoodBuzzIcons.Refresh, stringResource(R.string.refresh), onClick = { refreshNow() })
                    Box(Modifier.fillMaxWidth().height(1.dp).background(Color(0xFFF3E8DD)))
                    onSwitchWorkspace?.let { switch ->
                        RiderMoreAction(
                            FoodBuzzIcons.Refresh,
                            stringResource(R.string.msg_switch_workspace_480),
                            onClick = switch,
                        )
                        Box(Modifier.fillMaxWidth().height(1.dp).background(Color(0xFFF3E8DD)))
                    }
                    RiderMoreAction(
                        FoodBuzzIcons.Chat,
                        stringResource(R.string.help),
                        onClick = { support = true },
                    )
                    Box(Modifier.fillMaxWidth().height(1.dp).background(Color(0xFFF3E8DD)))
                    RiderMoreAction(FoodBuzzIcons.Logout, stringResource(R.string.logout), Buzz.error, onLogout)
                }
            }
        }
        }
        navigation?.invoke()
    }
}

@Composable
private fun RiderMoreAction(iconRes: Int, label: String, tint: Color = Maroon, onClick: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 15.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FoodBuzzIcon(iconRes, tint = tint, size = 21.dp)
        Spacer(Modifier.width(12.dp))
        Text(label, fontSize = 15.sp, fontWeight = FontWeight.Bold, color = tint)
    }
}

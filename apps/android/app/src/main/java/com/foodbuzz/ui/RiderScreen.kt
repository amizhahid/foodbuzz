package com.foodbuzz.ui

import androidx.compose.material3.MaterialTheme
import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.LocationManager
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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

@Composable
fun RiderScreen(
    email: String,
    onLogout: () -> Unit,
    onSwitchWorkspace: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    var rider by remember { mutableStateOf<RiderInfo?>(null) }
    var notRegistered by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var vehicleType by remember { mutableStateOf("Motorbike") }
    var vehicleNumber by remember { mutableStateOf("") }
    var orders by remember { mutableStateOf<List<Order>>(emptyList()) }
    var showHistory by remember { mutableStateOf(false) }
    var earnings by remember { mutableStateOf<RiderEarnings?>(null) }
    var todayDelivered by remember { mutableStateOf(0) }
    var todayCodPoisha by remember { mutableStateOf(0) }
    var selectedOrderId by remember { mutableStateOf<String?>(null) }
    var hasPermission by remember { mutableStateOf(hasLocationPermission(context)) }
    val scope = rememberCoroutineScope()

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted -> hasPermission = granted }

    suspend fun loadOrders() {
        runCatching { orders = ApiClient.fetchRiderOrders(showHistory) }
    }

    suspend fun loadAll() {
        try {
            rider = ApiClient.fetchRiderMe()
            notRegistered = false
            runCatching { earnings = ApiClient.fetchRiderEarnings() }
            runCatching {
                val history = ApiClient.fetchRiderOrders(true)
                val nowCal = java.util.Calendar.getInstance()
                val todayItems = history.filter { order ->
                    val c = java.util.Calendar.getInstance()
                    c.timeInMillis = order.placedAt
                    c.get(java.util.Calendar.YEAR) == nowCal.get(java.util.Calendar.YEAR) &&
                        c.get(java.util.Calendar.DAY_OF_YEAR) == nowCal.get(java.util.Calendar.DAY_OF_YEAR)
                }
                todayDelivered = todayItems.size
                todayCodPoisha = todayItems.filter { it.paymentMethod == "cod" }.sumOf { it.totalPoisha }
            }
            loadOrders()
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

    LaunchedEffect(Unit) { loadAll() }
    LaunchedEffect(showHistory) {
        if (rider != null) loadOrders()
    }

    val selectedId = selectedOrderId
    if (selectedId != null) {
        RiderOrderDetail(
            orderId = selectedId,
            onBack = {
                selectedOrderId = null
                scope.launch { loadAll() }
            },
        )
        return
    }

    Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Column {
                LogoWordmark(subtitle = "Rider workspace • $email", markSize = 38.dp)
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
            notRegistered -> {
                Card(modifier = Modifier.fillMaxWidth()) {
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
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column {
                                Text(
                                    if (currentRider.isVerified) "Verified rider ✓" else "Waiting for admin verification",
                                    fontWeight = FontWeight.Bold,
                                )
                                Text(
                                    "${currentRider.vehicleType ?: "Vehicle"} • ${currentRider.vehicleNumber ?: ""}",
                                    fontSize = 13.sp,
                                )
                            }
                            Switch(
                                checked = currentRider.isOnline,
                                enabled = currentRider.isVerified,
                                onCheckedChange = { checked ->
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
                                },
                            )
                        }
                        Text(if (currentRider.isOnline) "You are online — waiting for orders." else "You are offline.")
                        if (!hasPermission) {
                            Spacer(Modifier.height(8.dp))
                            Text("Location permission is needed for live tracking during deliveries.", fontSize = 13.sp)
                            TextButton(onClick = {
                                permissionLauncher.launch(Manifest.permission.ACCESS_FINE_LOCATION)
                            }) { Text("Allow location") }
                        }
                    }
                }

                earnings?.let { earn ->
                    Spacer(Modifier.height(12.dp))
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.padding(16.dp)) {
                            Text("Earnings snapshot", fontWeight = FontWeight.Bold)
                            Text("Delivered orders: ${earn.deliveredCount}")
                            Text("Delivery fees (all time): ${formatTaka(earn.deliveryFeePoisha)}")
                            Text("COD collected (all time): ${formatTaka(earn.codCollectedPoisha)}")
                            Text("Today: $todayDelivered delivered • ${formatTaka(todayCodPoisha)} COD collected", fontWeight = FontWeight.SemiBold)
                        }
                    }
                }

                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(enabled = showHistory, onClick = { showHistory = false }) { Text("Active") }
                    Button(enabled = !showHistory, onClick = { showHistory = true }) { Text("Completed") }
                }
                Spacer(Modifier.height(8.dp))
                if (orders.isEmpty()) {
                    Text(if (showHistory) "No delivered orders yet." else "No assigned orders. Stay online — dispatch assigns the nearest free rider.")
                } else {
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(orders, key = { it.id }) { order ->
                            Card(
                                modifier = Modifier.fillMaxWidth().clickable { selectedOrderId = order.id },
                            ) {
                                Column(modifier = Modifier.padding(12.dp)) {
                                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                        Text(order.orderCode, fontWeight = FontWeight.Bold)
                                        Text(formatTaka(order.totalPoisha), fontWeight = FontWeight.Bold)
                                    }
                                    Text(order.restaurantName)
                                    Text(orderStatusLabel(order.status), fontSize = 13.sp)
                                    if (order.paymentMethod == "cod" && !showHistory) {
                                        Text("Collect ${formatTaka(order.totalPoisha)} cash on delivery", fontSize = 13.sp)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RiderOrderDetail(orderId: String, onBack: () -> Unit) {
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
                if (hasPermission) {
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
            .padding(16.dp)
            .verticalScroll(rememberScrollState()),
    ) {
        TextButton(onClick = onBack) { Text("← Back") }
        val current = order
        when {
            loading -> CircularProgressIndicator()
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
                    CircularProgressIndicator()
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

package com.foodbuzz.ui

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Brush
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import android.content.Intent
import android.net.Uri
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.foodbuzz.data.ApiClient
import com.foodbuzz.data.ApiException
import com.foodbuzz.data.Order
import com.foodbuzz.data.TrackingInfo
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun OrdersScreen(
    onBack: () -> Unit,
    onOpenOrder: (orderId: String) -> Unit,
) {
    var orders by remember { mutableStateOf<List<Order>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var filterMode by remember { mutableStateOf("All") }

    LaunchedEffect(Unit) {
        try {
            orders = ApiClient.fetchOrders()
        } catch (e: ApiException) {
            error = friendlyError(e.code)
        } catch (e: Exception) {
            error = e.message ?: "Couldn't load orders"
        } finally {
            loading = false
        }
    }

    Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
        TextButton(onClick = onBack) { Text("← Back") }
        LogoWordmark(subtitle = "Your orders", markSize = 38.dp)
        Spacer(Modifier.height(8.dp))
        ErrorText(error)
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (filter in listOf("All", "Ongoing", "Completed", "Cancelled")) {
                val selected = filterMode == filter
                Box(
                    modifier = Modifier
                        .clip(androidx.compose.foundation.shape.RoundedCornerShape(999.dp))
                        .background(if (selected) PandaPink else androidx.compose.ui.graphics.Color.White)
                        .border(
                            1.dp,
                            if (selected) PandaPink else androidx.compose.ui.graphics.Color(0xFFE9E0D4),
                            androidx.compose.foundation.shape.RoundedCornerShape(999.dp),
                        )
                        .clickable { filterMode = filter }
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                ) {
                    Text(
                        filter,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (selected) androidx.compose.ui.graphics.Color.White else androidx.compose.ui.graphics.Color(0xFF756B78),
                    )
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        val visibleOrders = orders.filter { order ->
            when (filterMode) {
                "Ongoing" -> order.status in listOf("placed", "accepted", "preparing", "ready", "picked_up", "on_the_way")
                "Completed" -> order.status == "delivered"
                "Cancelled" -> order.status in listOf("cancelled", "rejected")
                else -> true
            }
        }
        when {
            loading -> Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) { BrandLoader() }
            visibleOrders.isEmpty() -> Text(
                if (orders.isEmpty()) "No orders yet. Hungry? Browse restaurants from Home."
                else "No orders in this filter.",
            )
            else -> LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(visibleOrders, key = { it.id }) { order ->
                    Card(
                        modifier = Modifier.fillMaxWidth().clickable { onOpenOrder(order.id) },
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(56.dp)
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(Brush.horizontalGradient(listOf(PandaPinkDark, PandaPink))),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(orderEmoji(order.restaurantName), fontSize = 26.sp)
                            }
                            Spacer(Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        order.restaurantName,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f),
                                    )
                                    Text(formatTaka(order.totalPoisha), fontWeight = FontWeight.ExtraBold)
                                }
                                Text(
                                    "Order #${order.orderCode}",
                                    fontSize = 12.5.sp,
                                    color = Color(0xFF756B78),
                                )
                                Spacer(Modifier.height(6.dp))
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    StatusPill(orderStatusLabel(order.status), order.status)
                                    StatusPill(paymentPillLabel(order.paymentStatus), order.paymentStatus)
                                }
                                Spacer(Modifier.height(4.dp))
                                Text(formatTime(order.placedAt), fontSize = 11.5.sp, color = Color(0xFF9A909D))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun OrderDetailScreen(
    orderId: String,
    onBack: () -> Unit,
) {
    var order by remember { mutableStateOf<Order?>(null) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var info by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var trxId by remember { mutableStateOf("") }
    var senderNumber by remember { mutableStateOf("") }
    var confirmingCancel by remember { mutableStateOf(false) }
    var tracking by remember { mutableStateOf<TrackingInfo?>(null) }
    var ownReview by remember { mutableStateOf<com.foodbuzz.data.RestaurantReview?>(null) }
    var reviewRating by remember { mutableStateOf(5) }
    var reviewComment by remember { mutableStateOf("") }
    var reviewBusy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current

    fun reload() {
        scope.launch {
            try {
                order = ApiClient.fetchOrder(orderId)
                runCatching { ownReview = ApiClient.fetchOwnReview(orderId) }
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

    // Poll live rider GPS while the delivery is moving (Durable Object-backed endpoint).
    val currentStatus = order?.status
    LaunchedEffect(orderId, currentStatus) {
        if (currentStatus == "picked_up" || currentStatus == "on_the_way") {
            while (true) {
                runCatching { tracking = ApiClient.fetchTracking(orderId) }
                delay(10_000)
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
            loading -> Box(modifier = Modifier.fillMaxWidth().height(380.dp), contentAlignment = Alignment.Center) { BrandLoader() }
            current == null -> {
                ErrorText(error)
                Text("Order not found.")
            }
            else -> {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Column {
                        Text(current.orderCode, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                        Text(current.restaurantName)
                        Text(formatTime(current.placedAt), fontSize = 13.sp)
                    }
                    TextButton(onClick = { reload() }) { Text("Refresh") }
                }
                Spacer(Modifier.height(8.dp))
                Text(orderStatusLabel(current.status), fontWeight = FontWeight.Bold)
                Text(paymentStatusLabel(current.paymentStatus))
                current.scheduledAt?.let { Text("Scheduled for ${formatTime(it)}", fontSize = 13.sp) }
                if (current.paymentMethod == "cod") {
                    Text(deliveryModeLabel(current.deliveryType), fontSize = 13.sp)
                }
                info?.let { Text(it) }
                ErrorText(error)
                Spacer(Modifier.height(12.dp))

                // Manual bKash/Nagad claim (Phase 1). Restaurant starts cooking after verification.
                if ((current.paymentMethod == "bkash" || current.paymentMethod == "nagad") &&
                    current.paymentStatus == "unpaid"
                ) {
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.padding(12.dp)) {
                            Text(
                                "Pay ${formatTaka(current.totalPoisha)} via ${current.paymentMethod} " +
                                    "Send Money, then submit your TrxID.",
                                fontWeight = FontWeight.Bold,
                            )
                            Spacer(Modifier.height(8.dp))
                            OutlinedTextField(
                                value = trxId,
                                onValueChange = { trxId = it.uppercase().filter { ch -> ch.isLetterOrDigit() } },
                                label = { Text("TrxID") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Spacer(Modifier.height(8.dp))
                            OutlinedTextField(
                                value = senderNumber,
                                onValueChange = { senderNumber = it },
                                label = { Text("Your bKash/Nagad number") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Spacer(Modifier.height(8.dp))
                            Button(
                                enabled = !busy && trxId.length >= 6 && senderNumber.isNotBlank(),
                                onClick = {
                                    busy = true
                                    error = null
                                    scope.launch {
                                        try {
                                            ApiClient.claimPayment(
                                                current.id,
                                                current.paymentMethod,
                                                trxId.trim(),
                                                senderNumber.trim(),
                                            )
                                            info = "TrxID submitted — waiting for verification. The restaurant will start after it's confirmed."
                                            trxId = ""
                                            senderNumber = ""
                                            reload()
                                        } catch (e: ApiException) {
                                            error = friendlyError(e.code)
                                        } catch (e: Exception) {
                                            error = e.message ?: "Couldn't submit TrxID"
                                        } finally {
                                            busy = false
                                        }
                                    }
                                },
                                modifier = Modifier.fillMaxWidth(),
                            ) { Text("Submit TrxID") }
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                }
                if (current.paymentStatus == "pending_verification") {
                    Text("⏳ Payment under verification — we'll confirm once the TrxID matches. The restaurant starts preparing after that.")
                    Spacer(Modifier.height(12.dp))
                }
                if (current.paymentStatus == "cod_due") {
                    Text("💵 Please keep ${formatTaka(current.totalPoisha)} ready — pay cash on delivery.")
                    Spacer(Modifier.height(12.dp))
                }
                current.paymentClaim?.let { claim ->
                    Text("TrxID: ${claim.trxId} • ${claim.method} • ${claim.status}", fontSize = 13.sp)
                    Spacer(Modifier.height(12.dp))
                }

                if (current.status == "picked_up" || current.status == "on_the_way") {
                    TrackingCard(
                        tracking = tracking,
                        context = context,
                        customerLat = current.lat,
                        customerLng = current.lng,
                    )
                    Spacer(Modifier.height(12.dp))
                }

                Text("Items", fontWeight = FontWeight.Bold, fontSize = 17.sp)
                for (item in current.items) {
                    Row(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("${item.qty} × ${item.name}")
                            if (item.modifiers.isNotEmpty()) {
                                Text(
                                    item.modifiers.joinToString(", ") { it.name },
                                    fontSize = 13.sp,
                                )
                            }
                            item.note?.let { Text("Note: $it", fontSize = 13.sp) }
                        }
                        Text(formatTaka(item.lineTotalPoisha))
                    }
                }
                Spacer(Modifier.height(8.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Subtotal")
                    Text(formatTaka(current.subtotalPoisha))
                }
                if (current.discountPoisha > 0) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("Discount${current.promoCode?.let { " ($it)" } ?: ""}")
                        Text("-${formatTaka(current.discountPoisha)}")
                    }
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Delivery fee")
                    Text(formatTaka(current.deliveryFeePoisha))
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Total", fontWeight = FontWeight.Bold)
                    Text(formatTaka(current.totalPoisha), fontWeight = FontWeight.Bold)
                }
                current.addressText?.let {
                    Spacer(Modifier.height(8.dp))
                    Text("Deliver to: $it", fontSize = 13.sp)
                }
                current.customerPhone?.let {
                    Text("Phone: $it", fontSize = 13.sp)
                }
                current.restaurantRiderPhone?.let { riderPhone ->
                    TextButton(onClick = {
                        runCatching {
                            context.startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:$riderPhone")))
                        }
                    }) { Text("Call restaurant rider") }
                }

                if (current.status == "delivered") {
                    Spacer(Modifier.height(16.dp))
                    Text("Rate your order", fontWeight = FontWeight.Bold, fontSize = 17.sp)
                    val existing = ownReview
                    if (existing != null) {
                        Text("Your rating: ${"★".repeat(existing.rating)}${"☆".repeat(5 - existing.rating)}")
                        existing.comment?.let { Text(it, fontSize = 13.sp) }
                    } else {
                        Row {
                            for (star in 1..5) {
                                TextButton(onClick = { reviewRating = star }) {
                                    Text(if (star <= reviewRating) "★" else "☆", fontSize = 26.sp)
                                }
                            }
                        }
                        OutlinedTextField(
                            value = reviewComment,
                            onValueChange = { reviewComment = it },
                            label = { Text("Comment (optional)") },
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Spacer(Modifier.height(8.dp))
                        Button(
                            enabled = !reviewBusy,
                            onClick = {
                                reviewBusy = true
                                scope.launch {
                                    try {
                                        ApiClient.submitReview(orderId, reviewRating, reviewComment.ifBlank { null })
                                        info = "Thanks for your review!"
                                        reload()
                                    } catch (e: ApiException) {
                                        error = friendlyError(e.code)
                                    } catch (e: Exception) {
                                        error = e.message ?: "Couldn't submit review"
                                    } finally {
                                        reviewBusy = false
                                    }
                                }
                            },
                        ) { Text("Submit review") }
                    }
                }

                Spacer(Modifier.height(16.dp))
                if (current.status == "cancelled" || current.status == "rejected") {
                    Text(
                        "This order was ${current.status}.",
                        color = androidx.compose.ui.graphics.Color(0xFFB54747),
                        fontWeight = FontWeight.Bold,
                    )
                } else {
                    OrderStepper(status = current.status, events = current.events)
                }
                Spacer(Modifier.height(16.dp))
                Text("Tracking", fontWeight = FontWeight.Bold, fontSize = 17.sp)
                // Live rider map lands with the rider app (Phase 2); status timeline works now.
                for (event in current.events) {
                    Text("• ${orderStatusLabel(event.status)} — ${formatTime(event.createdAt)}", fontSize = 14.sp)
                    event.note?.let { Text("   $it", fontSize = 13.sp) }
                }

                if (current.status == "placed" && current.paymentStatus != "paid") {
                    Spacer(Modifier.height(16.dp))
                    Button(
                        enabled = !busy,
                        onClick = {
                            if (!confirmingCancel) {
                                confirmingCancel = true
                            } else {
                                busy = true
                                scope.launch {
                                    try {
                                        ApiClient.cancelOrder(current.id)
                                        confirmingCancel = false
                                        reload()
                                    } catch (e: ApiException) {
                                        error = friendlyError(e.code)
                                        confirmingCancel = false
                                    } finally {
                                        busy = false
                                    }
                                }
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(if (confirmingCancel) "Tap again to confirm cancel" else "Cancel order")
                    }
                }
                Spacer(Modifier.height(24.dp))
            }
        }
    }
}

@Composable
private fun TrackingCard(
    tracking: TrackingInfo?,
    context: android.content.Context,
    customerLat: Double?,
    customerLng: Double?,
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(12.dp)) {
            Text("Live tracking", fontWeight = FontWeight.Bold, fontSize = 17.sp)
            val t = tracking
            if (t != null && t.available && t.lat != null && t.lng != null) {
                t.distanceKm?.let { Text("Rider is about $it km away") }
                Text("Last update: ${formatTime(t.updatedAt)}", fontSize = 13.sp)
                Spacer(Modifier.height(8.dp))
                TrackingMapView(
                    riderLat = t.lat,
                    riderLng = t.lng,
                    customerLat = customerLat,
                    customerLng = customerLng,
                )
                Spacer(Modifier.height(8.dp))
                Button(onClick = {
                    val uri = Uri.parse("https://www.google.com/maps/search/?api=1&query=${t.lat},${t.lng}")
                    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, uri)) }
                }) { Text("View rider on map") }
            } else {
                Text("Waiting for the rider's location… it appears here once they're moving.", fontSize = 14.sp)
            }
        }
    }
}

/** Vertical status stepper derived from the order's real status + event timestamps. */
@Composable
private fun OrderStepper(status: String, events: List<com.foodbuzz.data.OrderEvent>) {
    val steps: List<Pair<String, List<String>>> = listOf(
        "Confirmed" to listOf("placed", "accepted"),
        "Preparing" to listOf("preparing", "ready"),
        "Picked up" to listOf("picked_up"),
        "On the way" to listOf("on_the_way"),
        "Delivered" to listOf("delivered"),
    )
    val currentIndex = when (status) {
        "placed", "accepted" -> 0
        "preparing", "ready" -> 1
        "picked_up" -> 2
        "on_the_way" -> 3
        "delivered" -> 4
        else -> -1
    }
    if (currentIndex < 0) return
    Column {
        steps.forEachIndexed { index, (label, statuses) ->
            val done = index < currentIndex || status == "delivered"
            val active = index == currentIndex && status != "delivered"
            val eventTime = events.lastOrNull { it.status in statuses }?.createdAt
            Row {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(
                        modifier = Modifier
                            .size(28.dp)
                            .clip(CircleShape)
                            .background(
                                when {
                                    done -> androidx.compose.ui.graphics.Color(0xFF23845D)
                                    active -> PandaPink
                                    else -> androidx.compose.ui.graphics.Color(0xFFF0E8DD)
                                },
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            if (done) "✓" else "${index + 1}",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                            color = if (done || active) androidx.compose.ui.graphics.Color.White else androidx.compose.ui.graphics.Color(0xFF756B78),
                        )
                    }
                    if (index < steps.lastIndex) {
                        Box(
                            modifier = Modifier
                                .width(3.dp)
                                .height(26.dp)
                                .background(if (done) androidx.compose.ui.graphics.Color(0xFF23845D) else androidx.compose.ui.graphics.Color(0xFFF0E8DD)),
                        )
                    }
                }
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.padding(bottom = 14.dp)) {
                    Text(
                        label,
                        fontWeight = if (done || active) FontWeight.Bold else FontWeight.Normal,
                        color = if (done || active) androidx.compose.ui.graphics.Color(0xFF241F27) else androidx.compose.ui.graphics.Color(0xFF756B78),
                    )
                    eventTime?.let {
                        Text(formatTime(it), fontSize = 12.sp, color = androidx.compose.ui.graphics.Color(0xFF756B78))
                    }
                }
            }
        }
    }
}

private fun orderEmoji(restaurantName: String): String {
    val text = restaurantName.lowercase()
    return when {
        "biryani" in text || "kacchi" in text -> "🍛"
        "burger" in text -> "🍔"
        "pizza" in text -> "🍕"
        "salad" in text || "healthy" in text || "bowl" in text -> "🥗"
        "coffee" in text -> "☕"
        else -> "🍽️"
    }
}

private fun paymentPillLabel(status: String): String = when (status) {
    "paid" -> "Paid"
    "cod_due" -> "COD due"
    "unpaid" -> "Unpaid"
    "pending_verification" -> "Verifying"
    "refunded" -> "Refunded"
    "partially_refunded" -> "Partly refunded"
    else -> status.replace('_', ' ').replaceFirstChar { it.uppercase() }
}

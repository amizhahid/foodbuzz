package com.foodbuzz.ui

import androidx.compose.ui.res.stringResource
import com.foodbuzz.R
import android.Manifest
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.foodbuzz.data.ApiClient
import com.foodbuzz.data.ParentBundle
import com.foodbuzz.data.ParentSubMeta
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Rider multi-pickup delivery screen for a parent (multi-vendor) order.
 * One rider collects from every vendor (pickup_sequence order), then delivers
 * the complete order to the customer. Departure is gated on all active
 * pickups being confirmed (backend enforces too) and on the same
 * location-services/permission checks as the single-order detail.
 */
@Composable
fun RiderParentDetailContent(
    bundle: ParentBundle,
    liveFix: Pair<Double, Double>?,
    gpsOff: Boolean,
    busyAction: String?,
    onBack: () -> Unit,
    onConfirmPickup: (String) -> Unit,
    onSubPrep: (String, String) -> Unit,
    onDepart: () -> Unit,
    onDeliver: () -> Unit,
    onNavigateStop: (ParentSubMeta) -> Unit,
    onCallCustomer: () -> Unit,
    onNavigateCustomer: () -> Unit,
    onChat: () -> Unit = {},
) {
    val parent = bundle.parent
    val activeSubs = parent.subs.filter { it.status != "rejected" && it.status != "cancelled" }
    val cancelledCount = parent.subs.size - activeSubs.size
    val pickedCount = activeSubs.count { it.status == "picked_up" || it.status == "delivered" }
    val allPicked = activeSubs.isNotEmpty() && pickedCount == activeSubs.size
    val order = bundle.order

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(CreamBg),
    ) {
        Column(
            modifier = Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                // Back affordance (the unified header above has no back
                // action; system Back and the bottom nav also exit detail).
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.clickable(onClick = onBack).padding(vertical = 2.dp),
                ) {
                    Text("←", fontSize = 17.sp, fontWeight = FontWeight.ExtraBold, color = Maroon)
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.msg_back_to_assigned_orders), fontSize = 13.5.sp, fontWeight = FontWeight.Bold, color = Maroon)
                }

                // ── Multi-store summary card ──
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(24.dp))
                        .background(MaroonGradient)
                        .padding(16.dp),
                ) {
                    Column {
                        Row(verticalAlignment = Alignment.Top) {
                            Column(modifier = Modifier.weight(1f)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    FoodBuzzIcon(FoodBuzzIcons.Grid, tint = Color.White, size = 22.dp)
                                    Spacer(Modifier.width(8.dp))
                                    Text(
                                        parent.orderCode,
                                        fontSize = 21.sp,
                                        fontWeight = FontWeight.ExtraBold,
                                        color = Color.White,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    stringResource(R.string.msg_multi_store_delivery_1_stores, parent.subs.size),
                                    fontSize = 13.sp,
                                    color = Color.White.copy(alpha = 0.82f),
                                )
                            }
                            Box(
                                modifier = Modifier
                                    .width(1.dp)
                                    .height(44.dp)
                                    .background(Color.White.copy(alpha = 0.25f)),
                            )
                            Spacer(Modifier.width(12.dp))
                            Column {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    FoodBuzzIcon(FoodBuzzIcons.Scooter, tint = BrandOrange, size = 20.dp)
                                    Spacer(Modifier.width(7.dp))
                                    Text(
                                        stringResource(R.string.msg_1_active_pickup_2, activeSubs.size, if (activeSubs.size == 1) "" else "s"),
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = Color.White,
                                        softWrap = false,
                                    )
                                }
                                if (cancelledCount > 0) {
                                    Spacer(Modifier.height(4.dp))
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Spacer(Modifier.width(27.dp))
                                        Text(
                                            stringResource(R.string.msg_1_cancelled, cancelledCount),
                                            fontSize = 13.sp,
                                            color = Color.White.copy(alpha = 0.85f),
                                            softWrap = false,
                                        )
                                    }
                                }
                            }
                        }
                        Spacer(Modifier.height(12.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            StatusPill(orderStatusLabel(parent.status), parent.status)
                            Spacer(Modifier.width(10.dp))
                            Text(
                                stringResource(R.string.msg_pickups_1_of_2_completed, pickedCount, activeSubs.size),
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = Color.White,
                            )
                        }
                    }
                }

                // Live tracking panel (same states as single-order detail)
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
                        when {
                            parent.status == "on_the_way" && gpsOff -> Text(
                                stringResource(R.string.msg_device_location_is_turned_off_the_customer_can_t_see),
                                fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold,
                                color = Buzz.error, lineHeight = 18.sp,
                            )
                            parent.status == "on_the_way" && liveFix != null -> Row(verticalAlignment = Alignment.CenterVertically) {
                                Box(Modifier.size(9.dp).clip(CircleShape).background(Color(0xFF16A34A)))
                                Spacer(Modifier.width(7.dp))
                                Text(
                                    stringResource(R.string.msg_live_location_sharing_with_customer),
                                    fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold,
                                    color = Buzz.success, lineHeight = 18.sp,
                                )
                            }
                            parent.status == "on_the_way" -> Text(
                                stringResource(R.string.msg_starting_live_location),
                                fontSize = 13.5.sp, fontWeight = FontWeight.Medium,
                                color = BuzzInk, lineHeight = 18.sp,
                            )
                            else -> Text(
                                stringResource(R.string.msg_your_location_will_be_shared_with_the_customer_once),
                                fontSize = 13.5.sp, fontWeight = FontWeight.Medium,
                                color = BuzzInk, lineHeight = 18.sp,
                            )
                        }
                    }
                }

                // Pickup stops (sequence order preserved; cancelled vendors
                // are shown muted and never count as pending pickups)
                parent.subs.forEachIndexed { index, sub ->
                    val inactive = sub.status == "rejected" || sub.status == "cancelled"
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(20.dp),
                        colors = CardDefaults.cardColors(
                            containerColor = if (inactive) Color(0xFFFBF6EF) else Color.White,
                        ),
                        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
                    ) {
                        Column(modifier = Modifier.padding(14.dp)) {
                            Row(verticalAlignment = Alignment.Top) {
                                Box(
                                    modifier = Modifier.size(30.dp).clip(CircleShape)
                                        .background(if (sub.status in listOf("picked_up", "delivered")) Color(0xFFDCFCE7) else Buzz.warm),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        if (sub.status in listOf("picked_up", "delivered")) "✓" else "${index + 1}",
                                        fontSize = 13.sp, fontWeight = FontWeight.ExtraBold,
                                        color = if (sub.status in listOf("picked_up", "delivered")) Color(0xFF15803D) else Maroon,
                                    )
                                }
                                Spacer(Modifier.width(10.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        FoodBuzzIcon(FoodBuzzIcons.Store, tint = Maroon, size = 20.dp)
                                        Spacer(Modifier.width(7.dp))
                                        Text(
                                            sub.businessName,
                                            modifier = Modifier.weight(1f),
                                            fontSize = 16.sp,
                                            fontWeight = FontWeight.ExtraBold,
                                            color = BuzzInk,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                    sub.pickupAddress?.let {
                                        Spacer(Modifier.height(2.dp))
                                        Text(
                                            it,
                                            fontSize = 13.sp,
                                            color = BuzzSecondary,
                                            lineHeight = 17.sp,
                                            modifier = Modifier.padding(start = 27.dp),
                                        )
                                    }
                                }
                                Spacer(Modifier.width(8.dp))
                                if (inactive) {
                                    Box(
                                        modifier = Modifier
                                            .clip(Buzz.pill)
                                            .background(Buzz.rose)
                                            .padding(horizontal = 10.dp, vertical = 5.dp),
                                    ) {
                                        Text(stringResource(R.string.cancelled), fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Buzz.error, maxLines = 1, softWrap = false)
                                    }
                                } else {
                                    StatusPill(orderStatusLabel(sub.status), sub.status)
                                }
                            }
                            Spacer(Modifier.height(8.dp))
                            sub.items.forEach { item ->
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    FoodBuzzIcon(
                                        FoodBuzzIcons.Fork,
                                        tint = BuzzSecondary,
                                        size = 14.dp,
                                    )
                                    Spacer(Modifier.width(7.dp))
                                    Text(
                                        "${item.qty} × ${item.name}",
                                        fontSize = 14.sp,
                                        color = if (inactive) Color(0xFF9A909D) else BuzzInk,
                                    )
                                }
                                Spacer(Modifier.height(2.dp))
                            }
                            if (!inactive) {
                                Spacer(Modifier.height(10.dp))
                                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    val prepAction = when (sub.status) {
                                        "placed" -> "accept" to tr(R.string.msg_accept, "Accept")
                                        "accepted" -> "preparing" to tr(R.string.msg_start_preparing_108, "Start preparing")
                                        "preparing" -> "ready" to tr(R.string.msg_mark_ready_109, "Mark ready")
                                        else -> null
                                    }
                                    if (prepAction != null) {
                                        OutlinedButtonCompat(
                                            label = if (busyAction == "prep-${prepAction.first}-${sub.id}") tr(R.string.msg_working_u2026, "Working\u2026") else prepAction.second,
                                            iconRes = FoodBuzzIcons.Check,
                                            onClick = { onSubPrep(sub.id, prepAction.first) },
                                            modifier = Modifier.weight(1f).height(48.dp),
                                        )
                                    }
                                    if (sub.status == "ready") {
                                        Button(
                                            onClick = { onConfirmPickup(sub.id) },
                                            enabled = busyAction == null,
                                            modifier = Modifier.weight(1.15f).height(48.dp),
                                            colors = ButtonDefaults.buttonColors(containerColor = Maroon, contentColor = Color.White),
                                            shape = Buzz.pill,
                                        ) {
                                            if (busyAction == "pickup-${sub.id}") {
                                                CircularProgressIndicator(
                                                    modifier = Modifier.size(17.dp),
                                                    color = Color.White,
                                                    strokeWidth = 2.5.dp,
                                                )
                                                Spacer(Modifier.width(8.dp))
                                                Text(stringResource(R.string.msg_confirming), fontWeight = FontWeight.Bold)
                                            } else {
                                                FoodBuzzIcon(FoodBuzzIcons.Check, tint = Color.White, size = 18.dp)
                                                Spacer(Modifier.width(7.dp))
                                                Text(stringResource(R.string.msg_confirm_pickup), fontWeight = FontWeight.Bold)
                                            }
                                        }
                                    }
                                    if (sub.pickupLat != null && sub.pickupLng != null) {
                                        OutlinedButtonCompat(
                                            label = tr(R.string.msg_navigate, "Navigate"),
                                            iconRes = FoodBuzzIcons.Target,
                                            onClick = { onNavigateStop(sub) },
                                            modifier = Modifier.weight(1f).height(48.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // Customer delivery card (COD collect box on the right)
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(20.dp),
                    colors = CardDefaults.cardColors(containerColor = Color.White),
                    elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                modifier = Modifier.size(36.dp).clip(CircleShape).background(Buzz.warm),
                                contentAlignment = Alignment.Center,
                            ) {
                                FoodBuzzIcon(FoodBuzzIcons.Person, tint = Maroon, size = 20.dp)
                            }
                            Spacer(Modifier.width(10.dp))
                            Text(stringResource(R.string.msg_customer_delivery), fontSize = 16.sp, fontWeight = FontWeight.ExtraBold, color = BuzzInk)
                        }
                        Spacer(Modifier.height(12.dp))
                        Row(verticalAlignment = Alignment.Top) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(order.customerName ?: tr(R.string.msg_customer, "Customer"), fontSize = 15.sp, fontWeight = FontWeight.Bold, color = BuzzInk)
                                order.customerPhone?.let { phone ->
                                    Spacer(Modifier.height(5.dp))
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        FoodBuzzIcon(FoodBuzzIcons.Phone, tint = Maroon, size = 15.dp)
                                        Spacer(Modifier.width(7.dp))
                                        Text(phone, fontSize = 14.sp, color = BuzzInk)
                                    }
                                }
                                order.addressText?.let { address ->
                                    Spacer(Modifier.height(5.dp))
                                    Row(verticalAlignment = Alignment.Top) {
                                        FoodBuzzIcon(FoodBuzzIcons.Pin, tint = Maroon, size = 15.dp)
                                        Spacer(Modifier.width(7.dp))
                                        Text(address, fontSize = 13.5.sp, color = BuzzSecondary, lineHeight = 18.sp, modifier = Modifier.weight(1f))
                                    }
                                }
                            }
                            if (order.paymentMethod == "cod") {
                                Spacer(Modifier.width(10.dp))
                                Box(
                                    modifier = Modifier.width(1.dp).height(72.dp).background(Color(0xFFF3E9DC)),
                                )
                                Spacer(Modifier.width(10.dp))
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(14.dp))
                                        .background(Color(0xFFE3F7EC))
                                        .padding(horizontal = 12.dp, vertical = 10.dp),
                                ) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        FoodBuzzIcon(FoodBuzzIcons.Wallet, tint = Color(0xFF15803D), size = 22.dp)
                                        Spacer(Modifier.width(8.dp))
                                        Column {
                                            Text(stringResource(R.string.msg_collect), fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = Buzz.success, softWrap = false)
                                            Text(
                                                formatTaka(parent.totalPoisha),
                                                fontSize = 17.sp,
                                                fontWeight = FontWeight.ExtraBold,
                                                color = Color(0xFF15803D),
                                                softWrap = false,
                                            )
                                            Text(stringResource(R.string.msg_cash_on_delivery), fontSize = 11.5.sp, color = Color(0xFF4A4450), softWrap = false)
                                        }
                                    }
                                }
                            }
                        }
                        Spacer(Modifier.height(14.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            order.customerPhone?.let {
                                Button(
                                    onClick = onCallCustomer,
                                    modifier = Modifier.weight(1f).height(48.dp),
                                    shape = Buzz.pill,
                                    colors = ButtonDefaults.buttonColors(containerColor = Maroon, contentColor = Color.White),
                                ) {
                                    FoodBuzzIcon(FoodBuzzIcons.Phone, tint = Color.White, size = 17.dp)
                                    Spacer(Modifier.width(7.dp))
                                    Text(stringResource(R.string.msg_call), fontWeight = FontWeight.Bold)
                                }
                            }
                            if (order.lat != null && order.lng != null) {
                                OutlinedButtonCompat(
                                    label = tr(R.string.msg_navigate, "Navigate"),
                                    iconRes = FoodBuzzIcons.Target,
                                    onClick = onNavigateCustomer,
                                    modifier = Modifier.weight(1f).height(48.dp),
                                )
                            }
                        }
                        Spacer(Modifier.height(10.dp))
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .clip(Buzz.pill)
                                .background(Maroon)
                                .clickable { onChat() },
                            contentAlignment = Alignment.Center,
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                FoodBuzzIcon(FoodBuzzIcons.Chat, tint = Color.White, size = 17.dp)
                                Spacer(Modifier.width(7.dp))
                                Text(stringResource(R.string.msg_chat_with_customer_restaurants), fontWeight = FontWeight.Bold, color = Color.White)
                            }
                        }
                    }
                }

                // Map (rider → customer; pickup stops are in the list above)
                val riderPos = liveFix
                    ?: parent.subs.firstOrNull { it.pickupLat != null && it.pickupLng != null }
                        ?.let { it.pickupLat!! to it.pickupLng!! }
                if (riderPos != null && order.lat != null && order.lng != null) {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(20.dp),
                        colors = CardDefaults.cardColors(containerColor = Color.White),
                        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
                    ) {
                        Column {
                            Box(modifier = Modifier.padding(8.dp)) {
                                TrackingMapView(
                                    riderLat = riderPos.first,
                                    riderLng = riderPos.second,
                                    customerLat = order.lat,
                                    customerLng = order.lng,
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
                                    fontSize = 13.sp, fontWeight = FontWeight.Medium, color = BuzzInk,
                                )
                            }
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
            }
        }

        // Pinned actions (above the shell bottom navigation)
        when (parent.status) {
            "ready", "picked_up" -> {
                Column(modifier = Modifier.fillMaxWidth().background(CreamBg).padding(horizontal = 16.dp, vertical = 10.dp)) {
                    if (!allPicked) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            FoodBuzzIcon(FoodBuzzIcons.Info, tint = Color(0xFFC2410C), size = 16.dp)
                            Spacer(Modifier.width(6.dp))
                            Text(
                                stringResource(R.string.msg_confirm_pickup_before_starting_delivery),
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = Color(0xFFC2410C),
                            )
                        }
                    }
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(56.dp)
                            .clip(Buzz.pill)
                            .background(
                                if (allPicked) Brush.verticalGradient(listOf(Color(0xFFFF9A1F), BrandOrange))
                                else Brush.verticalGradient(listOf(Color(0xFFFDBA74), Color(0xFFFDBA74))),
                            )
                            .clickable(enabled = allPicked && busyAction == null, onClick = onDepart),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (busyAction == "depart") {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                CircularProgressIndicator(modifier = Modifier.size(20.dp), color = Color.White, strokeWidth = 2.5.dp)
                                Spacer(Modifier.width(10.dp))
                                Text(stringResource(R.string.msg_updating), fontSize = 16.sp, fontWeight = FontWeight.Bold, color = Color.White)
                            }
                        } else {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                FoodBuzzIcon(FoodBuzzIcons.Scooter, tint = Color.White, size = 26.dp)
                                Spacer(Modifier.width(10.dp))
                                Text(stringResource(R.string.msg_start_delivery_on_the_way), fontSize = 17.sp, fontWeight = FontWeight.ExtraBold, color = Color.White)
                            }
                        }
                    }
                }
            }
            "on_the_way" -> {
                Box(
                    modifier = Modifier.fillMaxWidth().background(CreamBg).padding(horizontal = 16.dp, vertical = 10.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(56.dp)
                            .clip(Buzz.pill)
                            .background(Brush.verticalGradient(listOf(Color(0xFFFF9A1F), BrandOrange)))
                            .clickable(enabled = busyAction == null, onClick = onDeliver),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (busyAction == "deliver") {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                CircularProgressIndicator(modifier = Modifier.size(20.dp), color = Color.White, strokeWidth = 2.5.dp)
                                Spacer(Modifier.width(10.dp))
                                Text(stringResource(R.string.msg_updating), fontSize = 16.sp, fontWeight = FontWeight.Bold, color = Color.White)
                            }
                        } else {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                FoodBuzzIcon(FoodBuzzIcons.Check, tint = Color.White, size = 26.dp)
                                Spacer(Modifier.width(10.dp))
                                Text(
                                    if (order.paymentMethod == "cod") tr(R.string.msg_mark_delivered_collected_1, "Mark delivered — collected %1\$s", formatTaka(parent.totalPoisha)) else tr(R.string.msg_mark_delivered_112, "Mark delivered"),
                                    fontSize = 16.sp, fontWeight = FontWeight.ExtraBold, color = Color.White, maxLines = 1,
                                )
                            }
                        }
                    }
                }
            }
            "delivered" -> Box(
                modifier = Modifier.fillMaxWidth().background(CreamBg).padding(16.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(stringResource(R.string.msg_delivered_48), fontSize = 16.sp, fontWeight = FontWeight.Bold, color = Maroon)
            }
        }
    }
}

@Composable
private fun OutlinedButtonCompat(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    iconRes: Int? = null,
) {
    Box(
        modifier = modifier
            .clip(Buzz.pill)
            .background(Color.White)
            .border(1.5.dp, Maroon, Buzz.pill)
            .clickable(onClick = onClick)
            .padding(vertical = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        if (iconRes != null) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                FoodBuzzIcon(iconRes, tint = Maroon, size = 17.dp)
                Spacer(Modifier.width(7.dp))
                Text(label, fontSize = 14.sp, fontWeight = FontWeight.Bold, color = Maroon)
            }
        } else {
            Text(label, fontSize = 14.sp, fontWeight = FontWeight.Bold, color = Maroon)
        }
    }
}

/** Loader + lifecycle wiring for the parent delivery screen. */
@Composable
fun RiderParentDetailScreen(
    parentId: String,
    onBack: () -> Unit,
    isActive: Boolean = true,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var bundle by remember { mutableStateOf<ParentBundle?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var busyAction by remember { mutableStateOf<String?>(null) }
    var showDeliverOtpDialog by remember { mutableStateOf(false) }
    var hasPermission by remember { mutableStateOf(hasLocationPermission(context)) }
    var pendingDepart by remember { mutableStateOf(false) }
    var showLocationOffDialog by remember { mutableStateOf(false) }
    var showPermDeniedDialog by remember { mutableStateOf(false) }
    var permPermanentlyDenied by remember { mutableStateOf(false) }

    // Phase 11: gated reloads (latest-wins) so a slow bundle fetch can
    // never overwrite a transition response applied locally below.
    val syncGate = remember(parentId) { OrderSyncGate() }
    var showChat by remember(parentId) { mutableStateOf(false) }

    suspend fun reload() {
        val token = syncGate.tryBegin(supersede = true) ?: return
        try {
            val fresh = ApiClient.fetchRiderParentBundle(parentId)
            if (syncGate.isCurrent(token)) {
                bundle = fresh
                error = null
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            // AI1 L7: only the current fetch may surface an error; a
            // superseded fetch failing late must not banner over newer state.
            if (syncGate.isCurrent(token)) {
                error = (e as? com.foodbuzz.data.ApiException)?.let { friendlyError(it.code) } ?: e.message
            }
        } finally {
            syncGate.finish(token)
        }
    }

    // AI1 L8: initial load + modest 10s refresh while this workspace is the
    // active layer AND RESUMED, stopping once the parent reaches a terminal
    // status. Returning to a preserved parent detail refreshes immediately.
    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(parentId, isActive, lifecycleOwner) {
        if (!isActive) return@LaunchedEffect
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            reload()
            while (true) {
                val status = bundle?.parent?.status
                if (status != null && isTerminalOrderStatus(status)) break
                delay(ORDER_STATUS_POLL_MS)
                reload()
            }
        }
    }

    val parentStatus = bundle?.parent?.status
    LaunchedEffect(parentId, parentStatus, hasPermission) {
        if (parentStatus == "on_the_way" && hasPermission) {
            RiderLocationService.start(context, parentId)
        } else if (parentStatus != null && parentStatus !in listOf("delivered", "cancelled", "rejected")) {
            // Pre-departure: availability pings keep dispatch freshness alive.
            if (hasPermission) RiderLocationService.startAvailability(context)
        } else if (parentStatus != null) {
            RiderLocationService.stop(context)
        }
    }
    val liveFix by RiderLocationService.acceptedFix.collectAsState()
    val latestFix by RiderLocationService.latestFix.collectAsState()
    val gpsOffNow by RiderLocationService.gpsDisabled.collectAsState()

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        hasPermission = granted
        if (!granted && pendingDepart) {
            permPermanentlyDenied = !shouldShowLocationRationale(context)
            showPermDeniedDialog = true
        }
    }

    fun doDepart() {
        if (busyAction != null) return
        busyAction = "depart"
        scope.launch {
            try {
                val updated = ApiClient.riderTransition(parentId, "on-the-way")
                syncGate.noteLocalUpdate()
                bundle = bundle?.let { applyParentOrderToBundle(it, updated) }
            } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
                error = (e as? com.foodbuzz.data.ApiException)?.let { friendlyError(it.code) } ?: e.message
            } finally {
                busyAction = null
            }
        }
    }

    fun attemptDepart() {
        when {
            !isDeviceLocationEnabled(context) -> {
                pendingDepart = true
                showLocationOffDialog = true
            }
            !hasPermission -> {
                pendingDepart = true
                permissionLauncher.launch(Manifest.permission.ACCESS_FINE_LOCATION)
            }
            else -> doDepart()
        }
    }

    LaunchedEffect(pendingDepart, hasPermission, parentStatus) {
        if (pendingDepart && hasPermission && parentStatus in listOf("ready", "picked_up") && isDeviceLocationEnabled(context)) {
            pendingDepart = false
            doDepart()
        }
    }

    DisposableEffect(lifecycleOwner, parentStatus) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME && pendingDepart && parentStatus in listOf("ready", "picked_up")) {
                when {
                    !isDeviceLocationEnabled(context) -> showLocationOffDialog = true
                    !hasPermission -> permissionLauncher.launch(Manifest.permission.ACCESS_FINE_LOCATION)
                    else -> {
                        pendingDepart = false
                        doDepart()
                    }
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val current = bundle
    if (current == null) {
        Column(modifier = Modifier.fillMaxSize().background(CreamBg).padding(16.dp)) {
            TextButton(onClick = onBack) { Text(stringResource(R.string.msg_back_467), fontWeight = FontWeight.Bold, color = Maroon) }
            if (error != null) {
                Text(error ?: tr(R.string.msg_couldn_t_load_delivery, "Couldn't load delivery"), color = Buzz.error)
            } else {
                Box(modifier = Modifier.fillMaxWidth().height(300.dp), contentAlignment = Alignment.Center) {
                    BrandLoader()
                }
            }
        }
        return
    }

    fun doDeliver(otp: String?) {
        if (busyAction != null) return
        busyAction = "deliver"
        scope.launch {
            try {
                val updated = ApiClient.riderTransition(parentId, "deliver", otp)
                syncGate.noteLocalUpdate()
                bundle = bundle?.let { applyParentOrderToBundle(it, updated) }
            } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
                error = (e as? com.foodbuzz.data.ApiException)?.let { friendlyError(it.code, it.attemptsRemaining) } ?: e.message
            } finally {
                busyAction = null
            }
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        RiderParentDetailContent(
            bundle = current,
            liveFix = liveFix ?: latestFix,
            gpsOff = gpsOffNow,
            busyAction = busyAction,
            onBack = onBack,
            onConfirmPickup = { subId ->
                if (busyAction == null) {
                    busyAction = "pickup-$subId"
                    scope.launch {
                        try {
                            val updated = ApiClient.riderTransition(subId, "pickup")
                            syncGate.noteLocalUpdate()
                            bundle = bundle?.let { applySubOrderToBundle(it, updated) }
                        } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
                            error = (e as? com.foodbuzz.data.ApiException)?.let { friendlyError(it.code) } ?: e.message
                        } finally {
                            busyAction = null
                        }
                    }
                }
            },
            onSubPrep = { subId, action ->
                if (busyAction == null) {
                    busyAction = "prep-$action-$subId"
                    scope.launch {
                        try {
                            val updated = ApiClient.riderTransition(subId, action)
                            syncGate.noteLocalUpdate()
                            bundle = bundle?.let { applySubOrderToBundle(it, updated) }
                        } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
                            error = (e as? com.foodbuzz.data.ApiException)?.let { friendlyError(it.code) } ?: e.message
                        } finally {
                            busyAction = null
                        }
                    }
                }
            },
            onDepart = { attemptDepart() },
            onDeliver = {
                if (bundle?.order?.deliveryOtpRequired == true) {
                    showDeliverOtpDialog = true
                } else {
                    doDeliver(null)
                }
            },
            onNavigateStop = { sub ->
                val lat = sub.pickupLat; val lng = sub.pickupLng
                if (lat != null && lng != null) {
                    val navUri = Uri.parse("google.navigation:q=$lat,$lng&mode=driving")
                    val webUri = Uri.parse("https://www.google.com/maps/search/?api=1&query=$lat,$lng")
                    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, navUri)) }
                        .onFailure { runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, webUri)) } }
                }
            },
            onCallCustomer = {
                current.order.customerPhone?.let { phone ->
                    runCatching { context.startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:$phone"))) }
                }
            },
            onNavigateCustomer = {
                val lat = current.order.lat; val lng = current.order.lng
                if (lat != null && lng != null) {
                    val navUri = Uri.parse("google.navigation:q=$lat,$lng&mode=driving")
                    val webUri = Uri.parse("https://www.google.com/maps/search/?api=1&query=$lat,$lng")
                    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, navUri)) }
                        .onFailure { runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, webUri)) } }
                }
            },
            onChat = { showChat = true },
        )

        OrderChatDialog(
            workspace = ChatWorkspace.Rider,
            targetId = if (showChat) parentId else null,
            orderCode = bundle?.parent?.orderCode ?: parentId,
            onDismiss = { showChat = false },
            note = tr(R.string.msg_delivery_includes_the_customer_assigned_rider_and_su, "Delivery includes the customer, assigned rider and support. A shop chat also includes that shop. Other shops cannot see it."),
            isActive = isActive,
        )

        if (showDeliverOtpDialog) {
            DeliveryOtpDialog(
                onDismiss = { showDeliverOtpDialog = false },
                onConfirm = { code ->
                    showDeliverOtpDialog = false
                    doDeliver(code)
                },
            )
        }
        if (showLocationOffDialog) {
            AlertDialog(
                onDismissRequest = { showLocationOffDialog = false; pendingDepart = false },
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
                    TextButton(onClick = { showLocationOffDialog = false; pendingDepart = false }) {
                        Text(stringResource(R.string.cancel), fontWeight = FontWeight.Bold, color = Maroon)
                    }
                },
            )
        }
        if (showPermDeniedDialog) {
            AlertDialog(
                onDismissRequest = { showPermDeniedDialog = false; pendingDepart = false },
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
                        TextButton(onClick = { showPermDeniedDialog = false; pendingDepart = false }) {
                            Text(stringResource(R.string.cancel), fontWeight = FontWeight.Bold, color = Maroon)
                        }
                    }
                },
            )
        }
    }
}

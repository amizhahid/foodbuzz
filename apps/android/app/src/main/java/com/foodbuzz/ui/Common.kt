package com.foodbuzz.ui

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.scale
import androidx.compose.runtime.getValue
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Money is integer poisha on the wire; render as taka (৳350 or ৳350.50). */
fun formatTaka(poisha: Int): String {
    val taka = poisha / 100
    val remainder = kotlin.math.abs(poisha % 100)
    return if (remainder == 0) "৳$taka" else "৳$taka.${remainder.toString().padStart(2, '0')}"
}

fun formatTime(epochMs: Long): String =
    SimpleDateFormat("dd MMM, hh:mm a", Locale.ENGLISH).format(Date(epochMs))

fun deliveryModeLabel(mode: String): String = when (mode) {
    "platform" -> "FoodBuzz delivery"
    "restaurant" -> "Restaurant delivery"
    else -> "FoodBuzz delivery"
}

fun orderStatusLabel(status: String): String = when (status) {
    "placed" -> "Order placed — waiting for restaurant"
    "accepted" -> "Restaurant accepted your order"
    "preparing" -> "Being prepared"
    "ready" -> "Ready for pickup"
    "picked_up" -> "Picked up by rider"
    "on_the_way" -> "On the way"
    "delivered" -> "Delivered"
    "cancelled" -> "Cancelled"
    else -> status
}

fun paymentStatusLabel(status: String): String = when (status) {
    "cod_due" -> "Pay cash on delivery"
    "unpaid" -> "Payment pending"
    "pending_verification" -> "bKash/Nagad payment under verification"
    "paid" -> "Paid"
    "refunded" -> "Refunded"
    else -> status
}

@Composable
fun ErrorText(message: String?) {
    if (!message.isNullOrBlank()) {
        Text(text = friendlyError(message))
    }
}

fun friendlyError(code: String): String = when (code) {
    "cart_has_other_restaurant" -> "Your cart has items from another restaurant. Start a new cart to add this item."
    "restaurant_closed" -> "This restaurant is closed right now."
    "outside_delivery_zone" -> "Sorry, we don't deliver to that location yet. Try a pin inside the city zone."
    "address_pin_required" -> "Please set a location pin for this address."
    "trx_already_used" -> "This TrxID was already used. Check the number and try again."
    "amount_mismatch" -> "Amount doesn't match the order total."
    "valid_trx_id_required" -> "Enter a valid TrxID from your bKash/Nagad app."
    "invalid_promo" -> "Promo code not valid."
    "promo_min_order_not_met" -> "Order doesn't meet the minimum for this promo."
    "cart_empty" -> "Your cart is empty."
    "item_unavailable" -> "That item is no longer available."
    "unauthorized" -> "Session expired — please sign in again."
    else -> code.replace('_', ' ').replaceFirstChar { it.uppercase() }
}

/** Small status/payment pill used on order and admin cards (tones follow the brand palette). */
@Composable
fun StatusPill(label: String, status: String) {
    val (bg, fg) = when (status) {
        "delivered", "paid" -> Color(0xFFDCFCE7) to Color(0xFF166534)
        "cancelled", "rejected" -> Color(0xFFFEE2E2) to Color(0xFF991B1B)
        "on_the_way" -> Color(0xFFCCFBF1) to Color(0xFF115E59)
        "picked_up" -> Color(0xFFFFEDD5) to Color(0xFF9A3412)
        "preparing", "ready" -> Color(0xFFE0E7FF) to Color(0xFF3730A3)
        "accepted" -> Color(0xFFDBEAFE) to Color(0xFF1E40AF)
        else -> Color(0xFFF8EFD9) to Color(0xFF6D4E19)
    }
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(bg)
            .padding(horizontal = 10.dp, vertical = 4.dp),
    ) {
        Text(label, fontSize = 11.5.sp, fontWeight = FontWeight.Bold, color = fg)
    }
}

/** Unique FoodBuzz loading indicator: pulsing logo mark (replaces the stock spinner). */
@Composable
fun BrandLoader(label: String? = null, modifier: Modifier = Modifier) {
    val transition = androidx.compose.animation.core.rememberInfiniteTransition(label = "brand-loader")
    val scale by transition.animateFloat(
        initialValue = 0.88f,
        targetValue = 1.08f,
        animationSpec = androidx.compose.animation.core.infiniteRepeatable(
            animation = androidx.compose.animation.core.tween(650, easing = androidx.compose.animation.core.FastOutSlowInEasing),
            repeatMode = androidx.compose.animation.core.RepeatMode.Reverse,
        ),
        label = "pulse",
    )
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier.scale(scale).size(64.dp),
            contentAlignment = Alignment.Center,
        ) {
            // Ring backdrop in brand gold behind the pulsing logo tile.
            Box(
                modifier = Modifier
                    .size(64.dp)
                    .clip(CircleShape)
                    .border(2.dp, Color(0xFFC79A45).copy(alpha = 0.45f), CircleShape),
            )
            LogoMark(size = 52.dp)
        }
        if (label != null) {
            Spacer(Modifier.height(10.dp))
            Text(label, fontSize = 13.sp, color = Color(0xFF756B78))
        }
    }
}

package com.foodbuzz.ui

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

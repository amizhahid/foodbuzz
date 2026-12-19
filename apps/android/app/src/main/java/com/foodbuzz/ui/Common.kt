package com.foodbuzz.ui

import com.foodbuzz.data.ApiException
import androidx.compose.animation.core.LinearEasing
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.ui.focus.onFocusEvent
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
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
    "refund_due" -> "Refund due"
    else -> status
}

@Composable
fun ErrorText(message: String?) {
    if (!message.isNullOrBlank()) {
        Text(text = friendlyError(message))
    }
}

/**
 * User-facing message for any thrown error: API codes map through
 * [friendlyError]; transient network failures (DNS resolution, timeouts,
 * connection resets) become one calm sentence — raw exception text such as
 * "Unable to resolve host …" is never shown to users.
 */
fun friendlyNetworkError(e: Throwable): String = when (e) {
    is ApiException -> friendlyError(e.code)
    is java.net.UnknownHostException,
    is java.net.SocketTimeoutException,
    is java.io.IOException ->
        "Couldn't reach the server — check your connection and try again."
    else -> e.message?.takeIf { it.isNotBlank() && !it.equals("null", ignoreCase = true) }
        ?: "Something went wrong. Please try again."
}

/**
 * IME strategy (app-wide, see MainActivity): IME insets are consumed exactly
 * once at the root (imePadding on the activity Surface), shrinking every
 * screen's viewport above the keyboard. Apply this to text fields so the
 * focused field scrolls into that visible area (bring-into-view in
 * LazyColumn/verticalScroll parents). Never add per-screen imePadding
 * (double-counts keyboard height into a blank block).
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun Modifier.bringFocusedIntoView(): Modifier {
    val requester = remember { BringIntoViewRequester() }
    val scope = rememberCoroutineScope()
    return this
        .bringIntoViewRequester(requester)
        .onFocusEvent { state ->
            if (state.isFocused) {
                scope.launch {
                    // Let the IME-driven resize settle before measuring.
                    delay(120)
                    runCatching { requester.bringIntoView() }
                }
            }
        }
}

fun friendlyError(code: String): String = when (code) {
    "cart_has_other_restaurant" -> "Your cart has items from another restaurant. Start a new cart to add this item."
    "restaurant_closed" -> "This restaurant is closed right now."
    "outside_delivery_zone" -> "Sorry, we don't deliver to that location yet. Try a pin inside the city zone."
    "outside_bangladesh" -> "We currently deliver within Bangladesh — that pin looks outside the country."
    "address_pin_required" -> "Please set a location pin for this address."
    "trx_already_used" -> "This TrxID was already used. Check the number and try again."
    "amount_mismatch" -> "Amount doesn't match the order total."
    "valid_trx_id_required" -> "Enter a valid TrxID from your bKash/Nagad app."
    "invalid_promo" -> "Promo code not valid."
    "promo_wrong_restaurant" -> "This coupon only works at its own restaurant."
    "promo_limit_reached_for_you" -> "You've already used this coupon the maximum number of times."
    "promo_usage_limit_reached" -> "This coupon has reached its usage limit."
    "promo_no_longer_valid" -> "This coupon is no longer valid."
    "item_out_of_stock" -> "Sorry, this item is out of stock."
    "item_no_longer_available" -> "An item in your cart is no longer available. Please remove it and try again."
    "category_not_empty" -> "This category still has items. Move or delete them first."
    "expiry_must_be_after_start" -> "Expiry date must be after the start date."
    "promo_min_order_not_met" -> "Order doesn't meet the minimum for this promo."
    "insufficient_wallet_balance" -> "Insufficient wallet balance for this order. Choose another payment method."
    "wallet_idempotency_key_required" -> "Wallet checkout couldn't be verified. Please try again."
    "wallet_reservation_expired" -> "Your wallet hold expired before the order was placed. Please retry; no wallet debit was made."
    "wallet_reservation_consumed" -> "This wallet payment is already settled. Refresh your orders before trying again."
    "active_subscription_exists" -> "You already have an active plan. Wait for it to expire before subscribing again."
    "no_active_membership" -> "This needs an active FoodBuzz Plus or Pro membership."
    "benefit_not_configured" -> "This benefit isn't configured for your plan right now."
    "voucher_not_found" -> "We couldn't find that membership voucher code. Check the code and try again."
    "voucher_already_used" -> "That membership voucher has already been used."
    "voucher_expired" -> "That membership voucher has expired."
    "voucher_min_order_not_met" -> "This voucher needs a higher order total at participating stores."
    "voucher_no_eligible_items" -> "This voucher only works at participating stores in your cart."
    "voucher_promo_conflict" -> "Use either a promo code or a membership voucher on an order, not both together."
    "cart_empty" -> "Your cart is empty."
    "item_unavailable" -> "That item is no longer available."
    "unauthorized" -> "Session expired — please sign in again."
    "business_type_change_blocked" -> "Can't change business type while orders are active or carts contain its items."
    "business_type_admin_only" -> "Only an admin can change the business type."
    "active_orders_exist" -> "This business has active orders — complete or cancel them first."
    "confirmation_name_mismatch" -> "Typed name doesn't match the business name."
    "already_deleted" -> "This business was already deleted."
    "image_search_not_configured" -> "Image search isn't set up yet — upload a photo instead."
    "pixabay_rate_limited" -> "Image search is busy right now — try again in a moment."
    "pixabay_unavailable" -> "Image search is unavailable right now."
    "pixabay_image_not_found" -> "That photo is no longer available."
    "pixabay_image_unusable" -> "That photo couldn't be used — try another one."
    "valid_search_query_required" -> "Enter at least 2 characters to search."
    "valid_pixabay_id_required" -> "Pick a photo first."
    else -> code.replace('_', ' ').replaceFirstChar { it.uppercase() }
}

/** Full-page loader pinned to the middle-center of the available screen area. */
@Composable
fun BrandLoaderCentered(darkBackground: Boolean = false) {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        BrandLoader(darkBackground = darkBackground)
    }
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

/**
 * Unique FoodBuzz loading indicator (owner reference): a gold serving cloche
 * with steam and sparkles inside a rotating gold arc ring.
 * [darkBackground] selects the plum-surface variant (brighter track + light label);
 * the default light variant suits cream/white screens.
 */
@Composable
fun BrandLoader(label: String? = null, modifier: Modifier = Modifier, darkBackground: Boolean = false) {
    val transition = rememberInfiniteTransition(label = "brand-loader")
    val rotation by transition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(1100, easing = LinearEasing), RepeatMode.Restart),
        label = "spin",
    )
    val pulse by transition.animateFloat(
        initialValue = 0.92f,
        targetValue = 1.05f,
        animationSpec = infiniteRepeatable(tween(650, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "pulse",
    )
    val gold = Color(0xFFC79A45)
    val goldLight = Color(0xFFF4D58D)
    val track = if (darkBackground) Color(0xFF4A3156) else Color(0xFFF0E8DD)
    Column(modifier = modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            modifier = Modifier.size(76.dp).scale(pulse),
            contentAlignment = Alignment.Center,
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val stroke = 5.dp.toPx()
                val inset = stroke / 2
                val arcSize = Size(size.width - stroke, size.height - stroke)
                drawArc(
                    color = track,
                    startAngle = 0f,
                    sweepAngle = 360f,
                    useCenter = false,
                    topLeft = Offset(inset, inset),
                    size = arcSize,
                    style = Stroke(stroke, cap = StrokeCap.Round),
                )
                drawArc(
                    color = gold,
                    startAngle = rotation,
                    sweepAngle = 100f,
                    useCenter = false,
                    topLeft = Offset(inset, inset),
                    size = arcSize,
                    style = Stroke(stroke, cap = StrokeCap.Round),
                )
                val cx = size.width / 2
                val cy = size.height / 2
                val dome = Path().apply {
                    moveTo(cx - 21.dp.toPx(), cy + 7.dp.toPx())
                    arcTo(
                        Rect(Offset(cx - 21.dp.toPx(), cy - 15.dp.toPx()), Size(42.dp.toPx(), 26.dp.toPx())),
                        180f,
                        180f,
                        false,
                    )
                    close()
                }
                drawPath(
                    dome,
                    brush = Brush.linearGradient(
                        listOf(goldLight, gold),
                        Offset(cx - 21.dp.toPx(), cy),
                        Offset(cx + 21.dp.toPx(), cy),
                    ),
                )
                drawLine(
                    gold,
                    Offset(cx - 25.dp.toPx(), cy + 11.dp.toPx()),
                    Offset(cx + 25.dp.toPx(), cy + 11.dp.toPx()),
                    strokeWidth = 4.dp.toPx(),
                    cap = StrokeCap.Round,
                )
                drawCircle(gold, radius = 3.5.dp.toPx(), center = Offset(cx, cy - 17.dp.toPx()))
                val steamStyle = Stroke(width = 2.2.dp.toPx(), cap = StrokeCap.Round)
                drawPath(
                    Path().apply {
                        moveTo(cx - 6.dp.toPx(), cy - 21.dp.toPx())
                        cubicTo(cx - 10.dp.toPx(), cy - 26.dp.toPx(), cx - 2.dp.toPx(), cy - 28.dp.toPx(), cx - 6.dp.toPx(), cy - 34.dp.toPx())
                    },
                    gold.copy(alpha = 0.85f),
                    style = steamStyle,
                )
                drawPath(
                    Path().apply {
                        moveTo(cx + 6.dp.toPx(), cy - 21.dp.toPx())
                        cubicTo(cx + 2.dp.toPx(), cy - 26.dp.toPx(), cx + 10.dp.toPx(), cy - 28.dp.toPx(), cx + 7.dp.toPx(), cy - 34.dp.toPx())
                    },
                    gold.copy(alpha = 0.85f),
                    style = steamStyle,
                )
                val fPath = Path().apply {
                    moveTo(cx + 1.dp.toPx(), cy - 7.dp.toPx())
                    lineTo(cx + 14.dp.toPx(), cy - 9.dp.toPx())
                    lineTo(cx + 11.dp.toPx(), cy - 3.dp.toPx())
                    lineTo(cx + 4.dp.toPx(), cy - 2.dp.toPx())
                    lineTo(cx + 3.dp.toPx(), cy + 2.dp.toPx())
                    lineTo(cx + 9.dp.toPx(), cy + 2.dp.toPx())
                    lineTo(cx + 7.dp.toPx(), cy + 5.5.dp.toPx())
                    lineTo(cx + 2.dp.toPx(), cy + 5.5.dp.toPx())
                    lineTo(cx + 0.5.dp.toPx(), cy + 8.dp.toPx())
                    close()
                }
                drawPath(fPath, Color(0xFF6D4E19))
                fun sparkle(centerX: Float, centerY: Float, r: Float, color: Color) {
                    val inner = r * 0.32f
                    val star = Path().apply {
                        moveTo(centerX, centerY - r)
                        lineTo(centerX + inner, centerY - inner)
                        lineTo(centerX + r, centerY)
                        lineTo(centerX + inner, centerY + inner)
                        lineTo(centerX, centerY + r)
                        lineTo(centerX - inner, centerY + inner)
                        lineTo(centerX - r, centerY)
                        lineTo(centerX - inner, centerY - inner)
                        close()
                    }
                    drawPath(star, color)
                }
                sparkle(cx - 27.dp.toPx(), cy - 5.dp.toPx(), 5.dp.toPx(), goldLight)
                sparkle(cx + 27.dp.toPx(), cy + 1.dp.toPx(), 4.dp.toPx(), goldLight)
            }
        }
        if (label != null) {
            Spacer(Modifier.height(10.dp))
            Text(
                label,
                fontSize = 13.sp,
                color = if (darkBackground) Color(0xFFD8CFC7) else Color(0xFF756B78),
            )
        }
    }
}


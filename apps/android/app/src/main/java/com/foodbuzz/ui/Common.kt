package com.foodbuzz.ui

import androidx.compose.ui.res.stringResource
import com.foodbuzz.R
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
fun formatTaka(poisha: Int): String = formatTaka(poisha.toLong())

fun formatTaka(poisha: Long): String {
    val taka = poisha / 100
    val remainder = kotlin.math.abs(poisha % 100)
    val amount = if (remainder == 0L) "৳$taka" else "৳$taka.${remainder.toString().padStart(2, '0')}"
    return if (displayLocale.language == "bn") amount.map {
        if (it in '0'..'9') '০' + (it - '0') else it
    }.joinToString("") else amount
}

@Composable
internal fun ReportingStart(launchAt: Long) {
    if (launchAt <= 0) return
    val date = SimpleDateFormat("dd MMM yyyy, HH:mm", displayLocale).apply {
        timeZone = java.util.TimeZone.getTimeZone("Asia/Dhaka")
    }.format(Date(launchAt))
    Text(androidx.compose.ui.res.stringResource(R.string.report_launch, date), color = BuzzSecondary)
}

fun formatTime(epochMs: Long): String =
    SimpleDateFormat(if (displayLocale.language == "bn") "dd MMM, HH:mm" else "dd MMM, hh:mm a",
        displayLocale).format(Date(epochMs))

fun deliveryModeLabel(mode: String): String = when (mode) {
    "platform" -> tr(R.string.msg_foodbuzz_delivery, "FoodBuzz delivery")
    "restaurant" -> tr(R.string.msg_restaurant_delivery, "Restaurant delivery")
    else -> tr(R.string.msg_foodbuzz_delivery, "FoodBuzz delivery")
}

@Composable
fun orderStatusLabel(status: String): String = when (status) {
    "placed" -> stringResource(R.string.placed_long)
    "accepted" -> stringResource(R.string.accepted_long)
    "preparing" -> stringResource(R.string.preparing_long)
    "ready" -> stringResource(R.string.ready)
    "picked_up" -> stringResource(R.string.picked_up_long)
    "on_the_way" -> stringResource(R.string.on_the_way)
    "delivered" -> stringResource(R.string.delivered)
    "cancelled" -> stringResource(R.string.cancelled)
    "rejected" -> stringResource(R.string.rejected)
    else -> status
}

@Composable
fun paymentStatusLabel(status: String): String = when (status) {
    "cod_due" -> stringResource(R.string.cash_due)
    "unpaid" -> stringResource(R.string.unpaid)
    "pending_verification" -> stringResource(R.string.checking)
    "paid" -> stringResource(R.string.paid)
    "refunded" -> stringResource(R.string.refunded)
    "refund_due" -> stringResource(R.string.refund_due)
    else -> status
}

@Composable
fun ErrorText(message: String?) {
    if (!message.isNullOrBlank()) {
        BuzzNotice(friendlyError(message))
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
        tr(R.string.msg_couldn_t_reach_the_server_check_your_connection_and, "Couldn't reach the server — check your connection and try again.")
    else -> e.message?.takeIf { it.isNotBlank() && !it.equals("null", ignoreCase = true) }
        ?: tr(R.string.msg_something_went_wrong_please_try_again, "Something went wrong. Please try again.")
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

fun friendlyError(code: String, attemptsRemaining: Int? = null): String = when (code) {
    "invalid_delivery_otp" -> if (attemptsRemaining != null) {
        tr(R.string.msg_delivery_code_attempts_left, "Incorrect code. %1\$s attempts remaining.", attemptsRemaining)
    } else {
        tr(R.string.msg_invalid_delivery_code, "Incorrect delivery code. Ask the customer to check the code shown in their order details.")
    }
    "delivery_otp_required" -> tr(R.string.msg_enter_the_delivery_code, "Enter the delivery code shown by the customer.")
    "delivery_otp_locked" -> tr(R.string.msg_delivery_code_locked, "Too many incorrect attempts. This code is locked — please contact FoodBuzz support.")
    "cart_has_other_restaurant" -> tr(R.string.msg_your_cart_has_items_from_another_restaurant_start_a, "Your cart has items from another restaurant. Start a new cart to add this item.")
    "restaurant_closed" -> tr(R.string.msg_this_restaurant_is_closed_right_now, "This restaurant is closed right now.")
    "outside_delivery_zone" -> tr(R.string.msg_sorry_we_don_t_deliver_to_that_location_yet_try_a_pi, "Sorry, we don't deliver to that location yet. Try a pin inside the city zone.")
    "outside_bangladesh" -> tr(R.string.msg_we_currently_deliver_within_bangladesh_that_pin_look, "We currently deliver within Bangladesh — that pin looks outside the country.")
    "address_pin_required" -> tr(R.string.msg_please_set_a_location_pin_for_this_address, "Please set a location pin for this address.")
    "trx_already_used" -> tr(R.string.msg_this_trxid_was_already_used_check_the_number_and_try, "This TrxID was already used. Check the number and try again.")
    "amount_mismatch" -> tr(R.string.msg_amount_doesn_t_match_the_order_total, "Amount doesn't match the order total.")
    "valid_trx_id_required" -> tr(R.string.msg_enter_a_valid_trxid_from_your_bkash_nagad_app, "Enter a valid TrxID from your bKash/Nagad app.")
    "invalid_promo" -> tr(R.string.msg_promo_code_not_valid, "Promo code not valid.")
    "promo_wrong_restaurant" -> tr(R.string.msg_this_coupon_only_works_at_its_own_restaurant, "This coupon only works at its own restaurant.")
    "promo_limit_reached_for_you" -> tr(R.string.msg_you_ve_already_used_this_coupon_the_maximum_number_o, "You've already used this coupon the maximum number of times.")
    "promo_usage_limit_reached" -> tr(R.string.msg_this_coupon_has_reached_its_usage_limit, "This coupon has reached its usage limit.")
    "promo_no_longer_valid" -> tr(R.string.msg_this_coupon_is_no_longer_valid, "This coupon is no longer valid.")
    "item_out_of_stock" -> tr(R.string.msg_sorry_this_item_is_out_of_stock, "Sorry, this item is out of stock.")
    "item_no_longer_available" -> tr(R.string.msg_an_item_in_your_cart_is_no_longer_available_please_r, "An item in your cart is no longer available. Please remove it and try again.")
    "category_not_empty" -> tr(R.string.msg_this_category_still_has_items_move_or_delete_them_fi, "This category still has items. Move or delete them first.")
    "expiry_must_be_after_start" -> tr(R.string.msg_expiry_date_must_be_after_the_start_date, "Expiry date must be after the start date.")
    "promo_min_order_not_met" -> tr(R.string.msg_order_doesn_t_meet_the_minimum_for_this_promo, "Order doesn't meet the minimum for this promo.")
    "insufficient_wallet_balance" -> tr(R.string.msg_insufficient_wallet_balance_for_this_order_choose_an, "Insufficient wallet balance for this order. Choose another payment method.")
    "wallet_idempotency_key_required" -> tr(R.string.msg_wallet_checkout_couldn_t_be_verified_please_try_agai, "Wallet checkout couldn't be verified. Please try again.")
    "wallet_reservation_expired" -> tr(R.string.msg_your_wallet_hold_expired_before_the_order_was_placed, "Your wallet hold expired before the order was placed. Please retry; no wallet debit was made.")
    "wallet_reservation_consumed" -> tr(R.string.msg_this_wallet_payment_is_already_settled_refresh_your, "This wallet payment is already settled. Refresh your orders before trying again.")
    "active_subscription_exists" -> tr(R.string.msg_you_already_have_an_active_plan_wait_for_it_to_expir, "You already have an active plan. Wait for it to expire before subscribing again.")
    "no_active_membership" -> tr(R.string.msg_this_needs_an_active_foodbuzz_plus_or_pro_membership, "This needs an active FoodBuzz Plus or Pro membership.")
    "benefit_not_configured" -> tr(R.string.msg_this_benefit_isn_t_configured_for_your_plan_right_no, "This benefit isn't configured for your plan right now.")
    "voucher_not_found" -> tr(R.string.msg_we_couldn_t_find_that_membership_voucher_code_check, "We couldn't find that membership voucher code. Check the code and try again.")
    "voucher_already_used" -> tr(R.string.msg_that_membership_voucher_has_already_been_used, "That membership voucher has already been used.")
    "voucher_expired" -> tr(R.string.msg_that_membership_voucher_has_expired, "That membership voucher has expired.")
    "voucher_min_order_not_met" -> tr(R.string.msg_this_voucher_needs_a_higher_order_total_at_participa, "This voucher needs a higher order total at participating stores.")
    "voucher_no_eligible_items" -> tr(R.string.msg_this_voucher_only_works_at_participating_stores_in_y, "This voucher only works at participating stores in your cart.")
    "voucher_promo_conflict" -> tr(R.string.msg_use_either_a_promo_code_or_a_membership_voucher_on_a, "Use either a promo code or a membership voucher on an order, not both together.")
    "cart_empty" -> tr(R.string.msg_your_cart_is_empty, "Your cart is empty.")
    "item_unavailable" -> tr(R.string.msg_that_item_is_no_longer_available, "That item is no longer available.")
    "unauthorized" -> tr(R.string.msg_session_expired_please_sign_in_again, "Session expired — please sign in again.")
    "business_type_change_blocked" -> tr(R.string.msg_can_t_change_business_type_while_orders_are_active_o, "Can't change business type while orders are active or carts contain its items.")
    "business_type_admin_only" -> tr(R.string.msg_only_an_admin_can_change_the_business_type, "Only an admin can change the business type.")
    "active_orders_exist" -> tr(R.string.msg_this_business_has_active_orders_complete_or_cancel_t, "This business has active orders — complete or cancel them first.")
    "confirmation_name_mismatch" -> tr(R.string.msg_typed_name_doesn_t_match_the_business_name, "Typed name doesn't match the business name.")
    "already_deleted" -> tr(R.string.msg_this_business_was_already_deleted, "This business was already deleted.")
    "image_search_not_configured" -> tr(R.string.msg_image_search_isn_t_set_up_yet_upload_a_photo_instead, "Image search isn't set up yet — upload a photo instead.")
    "pixabay_rate_limited" -> tr(R.string.msg_image_search_is_busy_right_now_try_again_in_a_moment, "Image search is busy right now — try again in a moment.")
    "pixabay_unavailable" -> tr(R.string.msg_image_search_is_unavailable_right_now, "Image search is unavailable right now.")
    "pixabay_image_not_found" -> tr(R.string.msg_that_photo_is_no_longer_available, "That photo is no longer available.")
    "pixabay_image_unusable" -> tr(R.string.msg_that_photo_couldn_t_be_used_try_another_one, "That photo couldn't be used — try another one.")
    "valid_search_query_required" -> tr(R.string.msg_enter_at_least_2_characters_to_search, "Enter at least 2 characters to search.")
    "valid_pixabay_id_required" -> tr(R.string.msg_pick_a_photo_first, "Pick a photo first.")
    "valid_email_required" -> tr(R.string.msg_valid_email_no_spaces, "Please enter a valid email address without spaces \u2014 e.g. name@gmail.com.")
    "email_and_password_required" -> tr(R.string.msg_email_password_required, "Please enter your email and password.")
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
    BuzzBadge(label, status)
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
    val gold = BrandGold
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
                color = if (darkBackground) Color(0xFFD8CFC7) else BuzzSecondary,
            )
        }
    }
}


package com.foodbuzz.ui

import androidx.compose.ui.res.stringResource
import com.foodbuzz.R
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.LocationManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.foodbuzz.data.Address
import com.foodbuzz.data.ApiClient
import com.foodbuzz.data.ApiException
import com.foodbuzz.data.CartState
import com.foodbuzz.data.PaymentConfig
import com.foodbuzz.data.Quote
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import java.util.UUID

/**
 * Synchronous checkout submission guard (Phase 8 hardening).
 *
 * One idempotency key per guard instance (per Checkout composition):
 * retries after failure REUSE the same key, so the backend dedupes an
 * ambiguous retry (request accepted server-side, response lost) to the
 * original order instead of double-charging. A genuinely new checkout
 * (fresh composition, e.g. after success or process recreation) mints
 * a fresh guard/key. [tryBegin] is synchronous — called before any
 * coroutine launches — so rapid repeated taps in the same frame still
 * collapse to a single submission even before recomposition unmounts
 * the button.
 *
 * Outcome bookkeeping:
 * - [onSuccess]: definitive success; guard and ambiguity cleared.
 * - [onDefinitiveFailure]: backend answered with an error (ApiException);
 *   retrying with the same key is safe. Ambiguity from an EARLIER lost
 *   response is retained so a later cart_empty can be recognised.
 * - [onAmbiguousFailure]: no definitive answer (timeout/cancellation);
 *   the order may already exist server-side.
 */
class CheckoutSubmissionGuard {
    var idempotencyKey: String = UUID.randomUUID().toString()
        private set

    var inFlight: Boolean = false
        private set

    var ambiguous: Boolean = false
        private set

    fun tryBegin(): Boolean {
        if (inFlight) return false
        inFlight = true
        return true
    }

    fun onSuccess() {
        inFlight = false
        ambiguous = false
    }

    fun onDefinitiveFailure() {
        inFlight = false
    }

    /**
     * The server guarantees wallet_reservation_expired means no order/debit
     * committed for this idempotency key. Retrying that old key can only
     * replay a released hold, so the next tap is a fresh safe intent.
     */
    fun onWalletReservationExpired() {
        inFlight = false
        ambiguous = false
        idempotencyKey = UUID.randomUUID().toString()
    }

    fun onAmbiguousFailure() {
        inFlight = false
        ambiguous = true
    }

    /** True when a cart_empty error follows an ambiguous attempt: the
     *  first attempt likely consumed the cart server-side. */
    fun isAmbiguousCartEmpty(errorCode: String?): Boolean =
        ambiguous && errorCode == "cart_empty"
}

@Composable
fun CheckoutScreen(
    onBack: () -> Unit,
    onOrderPlaced: (orderId: String) -> Unit,
    onOpenOrders: () -> Unit = {},
) {
    var cart by remember { mutableStateOf<CartState?>(null) }
    var addresses by remember { mutableStateOf<List<Address>>(emptyList()) }
    var selectedAddressId by remember { mutableStateOf<String?>(null) }
    var useNewAddress by remember { mutableStateOf(true) }
    var newAddressText by remember { mutableStateOf("") }
    var area by remember { mutableStateOf("") }
    val guestPin = remember { com.foodbuzz.data.DeliveryLocationStore.state.value.guestPin }
    var latText by remember { mutableStateOf(guestPin?.first?.toString().orEmpty()) }
    var lngText by remember { mutableStateOf(guestPin?.second?.toString().orEmpty()) }
    var phone by remember { mutableStateOf("") }
    var instructions by remember { mutableStateOf("") }
    var paymentMethod by remember { mutableStateOf("cod") }
    var walletAvailable by remember { mutableStateOf<Int?>(null) }
    var scheduledAtMs by remember { mutableStateOf<Long?>(null) }
    var config by remember { mutableStateOf<PaymentConfig?>(null) }
    var quote by remember { mutableStateOf<Quote?>(null) }
    var quoteError by remember { mutableStateOf<String?>(null) }
    // Membership voucher typed at checkout (Test 25): applied explicitly so
    // the quote preview (and the placed order) use the server-validated code.
    var voucherCodeText by remember { mutableStateOf("") }
    var appliedVoucherCode by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    // One submission guard per checkout composition: synchronous
    // re-entry protection + one idempotency key retained across retries
    // (see CheckoutSubmissionGuard). New composition = fresh checkout.
    val requests = LocalRequests.current
    val checkoutGuard = remember { CheckoutSubmissionGuard() }
    var showAmbiguousCartEmpty by remember { mutableStateOf(false) }
    // While a checkout is actively processing, swallow back navigation
    // so the user can't strand an ambiguous in-flight order by leaving
    // (header back is likewise gated below). Normal back resumes the
    // moment the attempt definitively finishes (busy=false in finally).
    BackHandler(enabled = busy) { }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current

    /**
     * Auto-save a newly typed address exactly once: after this runs the address
     * lives in the account's saved addresses and is selected for this checkout.
     */
    suspend fun saveNewAddressIfNeeded(): String? {
        if (!useNewAddress) return selectedAddressId
        val text = newAddressText.trim()
        if (text.isEmpty()) return null
        val created = ApiClient.createAddress(
            text,
            area.ifBlank { null },
            latText.asciiDigits().trim().toDoubleOrNull(),
            lngText.asciiDigits().trim().toDoubleOrNull(),
        )
        addresses = ApiClient.fetchAddresses()
        selectedAddressId = created.id
        useNewAddress = false
        return created.id
    }

    fun refreshQuote() {
        val lat = if (useNewAddress) latText.asciiDigits().trim().toDoubleOrNull() else null
        val lng = if (useNewAddress) lngText.asciiDigits().trim().toDoubleOrNull() else null
        if (!useNewAddress && selectedAddressId == null) return
        if (useNewAddress && (lat == null || lng == null)) {
            quoteError = tr(R.string.msg_enter_coordinates_or_use_my_location_to_see_the_deli, "Enter coordinates (or use my location) to see the delivery fee.")
            quote = null
            return
        }
        scope.launch {
            quoteError = null
            try {
                val wasNewAddress = useNewAddress
                val addrId = saveNewAddressIfNeeded()
                quote = ApiClient.quoteOrder(
                    addressId = addrId,
                    lat = if (wasNewAddress && addrId != null) null else lat,
                    lng = if (wasNewAddress && addrId != null) null else lng,
                    membershipVoucherCode = appliedVoucherCode,
                )
            } catch (e: ApiException) {
                quote = null
                quoteError = friendlyError(e.code)
            } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
                quote = null
                quoteError = e.message ?: tr(R.string.msg_couldn_t_calculate_delivery, "Couldn't calculate delivery")
            }
        }
    }

    fun fillFromDeviceLocation() {
        val manager = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
        val best = listOf(
            LocationManager.GPS_PROVIDER,
            LocationManager.NETWORK_PROVIDER,
            LocationManager.PASSIVE_PROVIDER,
        ).mapNotNull { provider ->
            runCatching { manager?.getLastKnownLocation(provider) }.getOrNull()
        }.maxByOrNull { it.time }
        if (best == null) {
            error = tr(R.string.msg_couldn_t_get_your_location_turn_on_gps_or_type_coord, "Couldn't get your location. Turn on GPS, or type coordinates (e.g. Chandpur: 23.2392, 90.6807).")
        } else {
            latText = "%.6f".format(java.util.Locale.ROOT, best.latitude)
            lngText = "%.6f".format(java.util.Locale.ROOT, best.longitude)
            error = null
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) {
            fillFromDeviceLocation()
        } else {
            error = tr(R.string.msg_location_permission_denied_enter_coordinates_manuall_367, "Location permission denied. Enter coordinates manually.")
        }
    }

    fun useMyLocation() {
        val granted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ACCESS_FINE_LOCATION,
        ) == PackageManager.PERMISSION_GRANTED
        if (granted) {
            fillFromDeviceLocation()
        } else {
            permissionLauncher.launch(Manifest.permission.ACCESS_FINE_LOCATION)
        }
    }

    LaunchedEffect(Unit) {
        // Independent initial loads in parallel (was four sequential
        // round-trips before the checkout form became usable).
        val cartR = async { runCatching { ApiClient.fetchCart() } }
        val addrR = async { runCatching { ApiClient.fetchAddresses() } }
        val configR = async { runCatching { ApiClient.fetchPaymentConfig() } }
        val phoneR = async { runCatching { ApiClient.fetchMe().phone } }
        val walletR = async { runCatching { ApiClient.fetchWallet() } }
        coroutineScope {
            cartR.await().fold(
                onSuccess = { cart = it },
                onFailure = { e -> error = (e as? ApiException)?.let { friendlyError(it.code) } ?: e.message },
            )
            addrR.await().onSuccess { list ->
                addresses = list
                val first = list.firstOrNull()
                if (first != null && guestPin == null) {
                    selectedAddressId = first.id
                    useNewAddress = false
                    // The saved-address quote loads via the LaunchedEffect below.
                }
            }
            configR.await().onSuccess { config = it }
            phoneR.await().onSuccess { phone = it.orEmpty() }
            walletR.await().onSuccess { walletAvailable = it.availablePoisha }
        }
        if (guestPin != null) {
            val location = com.foodbuzz.data.DeliveryLocationStore.state
            location.value = location.value.copy(guestPin = null)
            refreshQuote()
        }
    }

    LaunchedEffect(selectedAddressId, useNewAddress) {
        if (!useNewAddress && selectedAddressId != null) refreshQuote()
    }

    fun placeOrder() {
        val lat = latText.asciiDigits().trim().toDoubleOrNull()
        val lng = lngText.asciiDigits().trim().toDoubleOrNull()
        when {
            phone.isBlank() -> error = tr(R.string.msg_enter_your_phone_number_the_rider_needs_to_call_you, "Enter your phone number — the rider needs to call you.")
            useNewAddress && newAddressText.isBlank() -> error = tr(R.string.msg_enter_your_delivery_address, "Enter your delivery address.")
            useNewAddress && (lat == null || lng == null) -> error = tr(R.string.msg_set_the_location_pin_coordinates_for_this_address, "Set the location pin (coordinates) for this address.")
            !useNewAddress && selectedAddressId == null -> error = tr(R.string.msg_choose_a_saved_address_or_add_a_new_one, "Choose a saved address or add a new one.")
            paymentMethod == "wallet" && (walletAvailable == null || walletAvailable!! < (quote?.totalPoisha ?: Int.MAX_VALUE)) ->
                error = tr(R.string.msg_insufficient_wallet_balance_for_this_order_choose_an, "Insufficient wallet balance for this order. Choose another payment method.")
            else -> {
                // Synchronous guard: set before any coroutine launches, so
                // rapid repeated taps (even within one frame, before the
                // button unmounts) collapse to a single submission. The
                // idempotency key is retained for retries — never rotated
                // for an ambiguous attempt.
                if (!checkoutGuard.tryBegin()) return
                busy = true
                error = null
                showAmbiguousCartEmpty = false
                // Cart row ids distinguish an intentional reorder from a lost response.
                val intent = "checkout:${cart?.items?.sortedBy { it.id }?.map { it.id to it.qty }}"
                scope.launch {
                    var retryKey = ""
                    try {
                        val addressId = saveNewAddressIfNeeded() ?: selectedAddressId
                        retryKey = requests.begin(intent, checkoutGuard.idempotencyKey)
                        val order = ApiClient.placeOrderWithKey(
                            paymentMethod = paymentMethod,
                            customerPhone = phone.trim(),
                            addressId = addressId,
                            addressText = null,
                            lat = null,
                            lng = null,
                            instructions = instructions.ifBlank { null },
                            idempotencyKey = retryKey,
                            scheduledAt = scheduledAtMs,
                            membershipVoucherCode = appliedVoucherCode,
                        )
                        requests.finish(intent, retryKey)
                        checkoutGuard.onSuccess()
                        onOrderPlaced(order.id)
                    } catch (e: ApiException) {
                        // Definitive server answer: retrying with the same
                        // key is safe. A cart_empty here after an earlier
                        // ambiguous (lost-response) attempt means that
                        // attempt likely consumed the cart — surface the
                        // ambiguous-order guidance instead of a plain error.
                        if (e.code == "wallet_reservation_expired") {
                            requests.finish(intent, retryKey)
                            checkoutGuard.onWalletReservationExpired()
                        } else {
                            checkoutGuard.onDefinitiveFailure()
                        }
                        if (checkoutGuard.isAmbiguousCartEmpty(e.code)) {
                            showAmbiguousCartEmpty = true
                            error = null
                        } else {
                            error = friendlyError(e.code)
                        }
                    } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
                        // No definitive answer (timeout/offline): the order
                        // may already exist server-side. Keep the same key
                        // for the retry; mark ambiguity for cart_empty.
                        checkoutGuard.onAmbiguousFailure()
                        error = e.message ?: tr(R.string.msg_couldn_t_place_order_check_your_connection_and_try_a, "Couldn't place order. Check your connection and try again.")
                    } finally {
                        busy = false
                        // Cancellation mid-flight (scope torn down) leaves
                        // inFlight set: classify as ambiguous, never latch.
                        if (checkoutGuard.inFlight) checkoutGuard.onAmbiguousFailure()
                    }
                }
            }
        }
    }

    val checkoutScrollState = rememberScrollState()
    val headerCollapse = rememberHeaderCollapseProgress(checkoutScrollState)

    Column(modifier = Modifier.fillMaxSize().background(CreamBg)) {
        FoodBuzzAppHeader(
            title = stringResource(R.string.checkout),
            titleIcon = FoodBuzzIcons.Receipt,
            // Header back is gated while a submission is in flight,
            // matching the system-back BackHandler above.
            onBack = { if (!busy) onBack() },
            onBellClick = null,
            onAvatarClick = null,
            collapseProgress = headerCollapse,
        )
    Column(
        modifier = Modifier
            .weight(1f)
            .fillMaxSize()
            
            .verticalScroll(checkoutScrollState)
            .padding(16.dp),
    ) {
        ErrorText(error)
        if (showAmbiguousCartEmpty) {
            Card(
                shape = androidx.compose.foundation.shape.RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = Color.White),
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        stringResource(R.string.msg_your_order_may_already_have_been_placed),
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        color = MaroonDark,
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        stringResource(R.string.msg_we_lost_contact_while_placing_your_order_and_your_ca),
                        fontSize = 13.sp,
                        color = Color(0xFF6B6159),
                    )
                    Spacer(Modifier.height(8.dp))
                    TextButton(onClick = onOpenOrders) {
                        Text(stringResource(R.string.view_orders), fontWeight = FontWeight.Bold, color = Maroon)
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
        }

        Text(stringResource(R.string.delivery_address), fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(4.dp))
        for (address in addresses) {
            Row(
                modifier = Modifier.fillMaxWidth().clickable {
                    selectedAddressId = address.id
                    useNewAddress = false
                },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RadioButton(
                    selected = !useNewAddress && selectedAddressId == address.id,
                    onClick = {
                        selectedAddressId = address.id
                        useNewAddress = false
                    },
                )
                Column {
                    Text(address.addressText)
                    val areaText = address.area
                    if (!areaText.isNullOrBlank()) Text(areaText, fontSize = 13.sp)
                    if (address.lat != null && address.lng != null) {
                        Text("${address.lat}, ${address.lng}", fontSize = 12.sp)
                    }
                }
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth().clickable { useNewAddress = true },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RadioButton(selected = useNewAddress, onClick = { useNewAddress = true })
            Text(stringResource(R.string.new_address))
        }
        if (useNewAddress) {
            OutlinedTextField(
                value = newAddressText,
                onValueChange = { newAddressText = it },
                label = { Text(stringResource(R.string.house)) },
                modifier = Modifier.fillMaxWidth().bringFocusedIntoView(),
            )
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = area,
                onValueChange = { area = it },
                label = { Text(stringResource(R.string.area)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().bringFocusedIntoView(),
            )
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(Buzz.gap)) {
                OutlinedTextField(
                    value = latText,
                    onValueChange = { latText = it },
                    label = { Text(stringResource(R.string.msg_latitude)) },
                    singleLine = true,
                    modifier = Modifier.weight(1f).bringFocusedIntoView(),
                )
                OutlinedTextField(
                    value = lngText,
                    onValueChange = { lngText = it },
                    label = { Text(stringResource(R.string.msg_longitude)) },
                    singleLine = true,
                    modifier = Modifier.weight(1f).bringFocusedIntoView(),
                )
            }
            TextButton(onClick = { useMyLocation() }) { Text(stringResource(R.string.current_location)) }
            TextButton(onClick = { refreshQuote() }) { Text(stringResource(R.string.check_fee)) }
            Spacer(Modifier.height(8.dp))
            Text(stringResource(R.string.pin), fontWeight = FontWeight.Bold)
            MapPinPicker(
                initialLat = latText.asciiDigits().trim().toDoubleOrNull() ?: 23.239157,
                initialLng = lngText.asciiDigits().trim().toDoubleOrNull() ?: 90.680671,
                onPinSelected = { lat, lng ->
                    latText = "%.6f".format(java.util.Locale.ROOT, lat)
                    lngText = "%.6f".format(java.util.Locale.ROOT, lng)
                    error = null
                },
            )
            Spacer(Modifier.height(8.dp))
        }
        ErrorText(quoteError)

        Spacer(Modifier.height(12.dp))
        OutlinedTextField(
            value = phone,
            onValueChange = { phone = it.asciiDigits() },
            label = { Text(stringResource(R.string.rider_phone)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().bringFocusedIntoView(),
        )
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = instructions,
            onValueChange = { instructions = it },
            label = { Text(stringResource(R.string.instructions)) },
            modifier = Modifier.fillMaxWidth().bringFocusedIntoView(),
        )

        Spacer(Modifier.height(16.dp))
        Text(stringResource(R.string.time), fontWeight = FontWeight.Bold)
        val nowMs = System.currentTimeMillis()
        val tonightMs = java.util.Calendar.getInstance().apply {
            set(java.util.Calendar.HOUR_OF_DAY, 20)
            set(java.util.Calendar.MINUTE, 0)
            set(java.util.Calendar.SECOND, 0)
            set(java.util.Calendar.MILLISECOND, 0)
            if (timeInMillis <= nowMs) add(java.util.Calendar.DAY_OF_YEAR, 1)
        }.timeInMillis
        val scheduleOptions: List<Pair<String, Long?>> = listOf(
            tr(R.string.msg_now, "Now") to null,
            tr(R.string.msg_in_1_hour, "In 1 hour") to (nowMs + 3_600_000L),
            tr(R.string.msg_in_2_hours, "In 2 hours") to (nowMs + 7_200_000L),
            tr(R.string.msg_tonight_8_pm, "Tonight 8 PM") to tonightMs,
        )
        androidx.compose.foundation.lazy.LazyRow(
            horizontalArrangement = Arrangement.spacedBy(Buzz.gap),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(end = 4.dp),
        ) {
            items(scheduleOptions, key = { it.first }) { (label, ms) ->
                Button(
                    enabled = scheduledAtMs != ms,
                    onClick = { scheduledAtMs = ms },
                ) { Text(label, fontSize = 13.sp, maxLines = 1) }
            }
        }
        scheduledAtMs?.let { Text(stringResource(R.string.msg_scheduled_for_1, formatTime(it)), fontSize = 13.sp) }

        Spacer(Modifier.height(16.dp))
        Text(stringResource(R.string.payment), fontWeight = FontWeight.Bold)
        BuzzOption("cod", stringResource(R.string.cash), stringResource(R.string.cash_info), paymentMethod) { paymentMethod = it }
        BuzzOption("bkash", "bKash", config?.bkashNumber?.let { stringResource(R.string.pay_mobile, it) } ?: stringResource(R.string.pay_mobile_fallback, "bKash"), paymentMethod) { paymentMethod = it }
        BuzzOption("nagad", tr(R.string.msg_nagad, "Nagad"), config?.nagadNumber?.let { stringResource(R.string.pay_mobile, it) } ?: stringResource(R.string.pay_mobile_fallback, tr(R.string.msg_nagad, "Nagad")), paymentMethod) { paymentMethod = it }
        BuzzOption(
            "wallet",
            tr(R.string.msg_foodbuzz_wallet, "FoodBuzz Wallet"),
            when {
                walletAvailable == null -> tr(R.string.msg_loading_balance_u2026, "Loading balance\u2026")
                quote != null && walletAvailable!! < quote!!.totalPoisha ->
                    tr(R.string.msg_insufficient_balance_1_available_u2014_choose_anothe, "Insufficient balance (%1\$s available) \u2014 choose another method", formatTaka(walletAvailable!!))
                else -> tr(R.string.msg_1_available_u2014_pays_in_full_from_wallet, "%1\$s available \u2014 pays in full from wallet", formatTaka(walletAvailable!!))
            },
            paymentMethod,
        ) { paymentMethod = it }

        Spacer(Modifier.height(16.dp))
        // Membership voucher (Test 25): applying re-quotes server-side so the
        // summary shows the exact voucher discount before confirmation.
        // A voucher replaces any promo code on the order (server-enforced).
        Column {
            Text(stringResource(R.string.msg_membership_voucher_code_optional), fontSize = 13.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(6.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = voucherCodeText,
                    onValueChange = { voucherCodeText = it },
                    modifier = Modifier.weight(1f),
                    placeholder = { Text(stringResource(R.string.msg_e_g_fbplus_xxxxxxxxxx)) },
                    singleLine = true,
                )
                Spacer(Modifier.width(8.dp))
                TextButton(onClick = {
                    appliedVoucherCode = voucherCodeText.trim().uppercase().ifBlank { null }
                    refreshQuote()
                }) {
                    Text(stringResource(R.string.apply), fontWeight = FontWeight.Bold, color = Maroon)
                }
            }
            appliedVoucherCode?.let { code ->
                Text(stringResource(R.string.msg_voucher_applied_1, code), fontSize = 12.5.sp, color = Color(0xFF15803D))
            }
        }
        Spacer(Modifier.height(12.dp))
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(12.dp)) {
                Text(stringResource(R.string.summary), fontWeight = FontWeight.Bold)
                val c = cart
                if (c != null) {
                    SummaryRow(stringResource(R.string.subtotal), formatTaka(c.subtotalPoisha))
                    if (c.discountPoisha > 0) SummaryRow(tr(R.string.msg_discount, "Discount"), "-${formatTaka(c.discountPoisha)}")
                }
                val q = quote
                if (q != null) {
                    SummaryRow(stringResource(R.string.fee), formatTaka(q.deliveryFeePoisha))
                    val preview = q.membershipPreview
                    if (preview != null) {
                        val membershipItemTotal =
                            preview.restaurantDiscountPoisha + preview.groceryDiscountPoisha + preview.voucherDiscountPoisha
                        val promoPart = q.discountPoisha - membershipItemTotal - preview.deliveryDiscountPoisha
                        if (promoPart > c?.discountPoisha.toIntOrZero()) {
                            SummaryRow(tr(R.string.msg_promo_incl_free_delivery, "Promo (incl. free delivery)"), "-${formatTaka(promoPart)}")
                        }
                        val membershipItemDiscount = preview.restaurantDiscountPoisha + preview.groceryDiscountPoisha
                        if (membershipItemDiscount > 0) {
                            SummaryRow(tr(R.string.msg_1_discount, "%1\$s discount", preview.planName), "-${formatTaka(membershipItemDiscount)}")
                        }
                        if (preview.voucherDiscountPoisha > 0) {
                            SummaryRow(tr(R.string.msg_member_voucher, "Member voucher"), "-${formatTaka(preview.voucherDiscountPoisha)}")
                        }
                        if (preview.deliveryDiscountPoisha > 0) {
                            SummaryRow(tr(R.string.msg_membership_delivery_discount, "Membership delivery discount"), "-${formatTaka(preview.deliveryDiscountPoisha)}")
                        }
                    } else if (q.discountPoisha > c?.discountPoisha.toIntOrZero()) {
                        SummaryRow(tr(R.string.msg_promo_incl_free_delivery, "Promo (incl. free delivery)"), "-${formatTaka(q.discountPoisha)}")
                    }
                    SummaryRow(tr(R.string.msg_distance, "Distance"), tr(R.string.msg_1_km_127, "%1\$s km", q.distanceKm))
                    SummaryRow(stringResource(R.string.total), formatTaka(q.totalPoisha))
                    if (q.isMultiVendor) {
                        Spacer(Modifier.height(8.dp))
                        Text(stringResource(R.string.msg_store_subtotals), fontSize = 13.sp, fontWeight = FontWeight.Bold, color = BuzzInk)
                        q.businesses.forEach { biz ->
                            SummaryRow(biz.name, formatTaka(biz.subtotalPoisha))
                        }
                        Spacer(Modifier.height(4.dp))
                        Text(
                            stringResource(R.string.msg_one_rider_will_collect_from_all_stores_and_deliver_y),
                            fontSize = 12.5.sp,
                            color = BuzzSecondary,
                            lineHeight = 17.sp,
                        )
                    }
                } else {
                    Text(stringResource(R.string.msg_check_the_delivery_fee_to_see_your_total), fontSize = 13.sp)
                }
            }
        }

        Spacer(Modifier.height(16.dp))
        if (busy) {
            Box(modifier = Modifier.fillMaxWidth().padding(vertical = 20.dp), contentAlignment = Alignment.Center) {
                BrandLoader()
            }
        } else {
            FoodBuzzPrimaryButton(
                text = stringResource(R.string.place) + (quote?.let { " • ${formatTaka(it.totalPoisha)}" } ?: ""),
                iconRes = FoodBuzzIcons.Bag,
                onClick = { placeOrder() },
            )
        }
        Spacer(Modifier.height(24.dp))
    }
    }
}

private fun Int?.toIntOrZero(): Int = this ?: 0

@Composable
private fun SummaryRow(label: String, value: String) {
    Row(modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label)
        Text(value, fontWeight = FontWeight.Bold)
    }
}

package com.foodbuzz.ui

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
    var latText by remember { mutableStateOf("") }
    var lngText by remember { mutableStateOf("") }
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
            latText.trim().toDoubleOrNull(),
            lngText.trim().toDoubleOrNull(),
        )
        addresses = ApiClient.fetchAddresses()
        selectedAddressId = created.id
        useNewAddress = false
        return created.id
    }

    fun refreshQuote() {
        val lat = if (useNewAddress) latText.trim().toDoubleOrNull() else null
        val lng = if (useNewAddress) lngText.trim().toDoubleOrNull() else null
        if (!useNewAddress && selectedAddressId == null) return
        if (useNewAddress && (lat == null || lng == null)) {
            quoteError = "Enter coordinates (or use my location) to see the delivery fee."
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
                quoteError = e.message ?: "Couldn't calculate delivery"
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
            error = "Couldn't get your location. Turn on GPS, or type coordinates (e.g. Chandpur: 23.2392, 90.6807)."
        } else {
            latText = "%.6f".format(best.latitude)
            lngText = "%.6f".format(best.longitude)
            error = null
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) {
            fillFromDeviceLocation()
        } else {
            error = "Location permission denied. Enter coordinates manually."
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
                if (first != null) {
                    selectedAddressId = first.id
                    useNewAddress = false
                    // The saved-address quote loads via the LaunchedEffect below.
                }
            }
            configR.await().onSuccess { config = it }
            phoneR.await().onSuccess { phone = it.orEmpty() }
            walletR.await().onSuccess { walletAvailable = it.availablePoisha }
        }
    }

    LaunchedEffect(selectedAddressId, useNewAddress) {
        if (!useNewAddress && selectedAddressId != null) refreshQuote()
    }

    fun placeOrder() {
        val lat = latText.trim().toDoubleOrNull()
        val lng = lngText.trim().toDoubleOrNull()
        when {
            phone.isBlank() -> error = "Enter your phone number — the rider needs to call you."
            useNewAddress && newAddressText.isBlank() -> error = "Enter your delivery address."
            useNewAddress && (lat == null || lng == null) -> error = "Set the location pin (coordinates) for this address."
            !useNewAddress && selectedAddressId == null -> error = "Choose a saved address or add a new one."
            paymentMethod == "wallet" && (walletAvailable == null || walletAvailable!! < (quote?.totalPoisha ?: Int.MAX_VALUE)) ->
                error = "Insufficient wallet balance for this order. Choose another payment method."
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
                scope.launch {
                    try {
                        val addressId = saveNewAddressIfNeeded() ?: selectedAddressId
                        val order = ApiClient.placeOrderWithKey(
                            paymentMethod = paymentMethod,
                            customerPhone = phone.trim(),
                            addressId = addressId,
                            addressText = null,
                            lat = null,
                            lng = null,
                            instructions = instructions.ifBlank { null },
                            idempotencyKey = checkoutGuard.idempotencyKey,
                            scheduledAt = scheduledAtMs,
                            membershipVoucherCode = appliedVoucherCode,
                        )
                        checkoutGuard.onSuccess()
                        onOrderPlaced(order.id)
                    } catch (e: ApiException) {
                        // Definitive server answer: retrying with the same
                        // key is safe. A cart_empty here after an earlier
                        // ambiguous (lost-response) attempt means that
                        // attempt likely consumed the cart — surface the
                        // ambiguous-order guidance instead of a plain error.
                        if (e.code == "wallet_reservation_expired") {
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
                        error = e.message ?: "Couldn't place order. Check your connection and try again."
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
            title = "Checkout",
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
                        "Your order may already have been placed",
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color(0xFF390014),
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "We lost contact while placing your order, and your cart is now empty — that usually means the order went through. Please check your orders before trying again so you don't order twice.",
                        fontSize = 13.sp,
                        color = Color(0xFF6B6159),
                    )
                    Spacer(Modifier.height(8.dp))
                    TextButton(onClick = onOpenOrders) {
                        Text("View my orders", fontWeight = FontWeight.Bold, color = PandaPink)
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
        }

        Text("Delivery address", fontWeight = FontWeight.Bold)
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
            Text("New address")
        }
        if (useNewAddress) {
            OutlinedTextField(
                value = newAddressText,
                onValueChange = { newAddressText = it },
                label = { Text("House / flat, road, landmark") },
                modifier = Modifier.fillMaxWidth().bringFocusedIntoView(),
            )
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = area,
                onValueChange = { area = it },
                label = { Text("Area (e.g. Chandpur)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().bringFocusedIntoView(),
            )
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = latText,
                    onValueChange = { latText = it },
                    label = { Text("Latitude") },
                    singleLine = true,
                    modifier = Modifier.weight(1f).bringFocusedIntoView(),
                )
                OutlinedTextField(
                    value = lngText,
                    onValueChange = { lngText = it },
                    label = { Text("Longitude") },
                    singleLine = true,
                    modifier = Modifier.weight(1f).bringFocusedIntoView(),
                )
            }
            TextButton(onClick = { useMyLocation() }) { Text("Use my current location") }
            TextButton(onClick = { refreshQuote() }) { Text("Check delivery fee") }
            Spacer(Modifier.height(8.dp))
            Text("Tap the map to drop your pin", fontWeight = FontWeight.Bold)
            MapPinPicker(
                initialLat = latText.trim().toDoubleOrNull() ?: 23.239157,
                initialLng = lngText.trim().toDoubleOrNull() ?: 90.680671,
                onPinSelected = { lat, lng ->
                    latText = "%.6f".format(lat)
                    lngText = "%.6f".format(lng)
                    error = null
                },
            )
            Spacer(Modifier.height(8.dp))
        }
        ErrorText(quoteError)

        Spacer(Modifier.height(12.dp))
        OutlinedTextField(
            value = phone,
            onValueChange = { phone = it },
            label = { Text("Phone (rider will call)") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().bringFocusedIntoView(),
        )
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = instructions,
            onValueChange = { instructions = it },
            label = { Text("Delivery instructions (optional)") },
            modifier = Modifier.fillMaxWidth().bringFocusedIntoView(),
        )

        Spacer(Modifier.height(16.dp))
        Text("When", fontWeight = FontWeight.Bold)
        val nowMs = System.currentTimeMillis()
        val tonightMs = java.util.Calendar.getInstance().apply {
            set(java.util.Calendar.HOUR_OF_DAY, 20)
            set(java.util.Calendar.MINUTE, 0)
            set(java.util.Calendar.SECOND, 0)
            set(java.util.Calendar.MILLISECOND, 0)
            if (timeInMillis <= nowMs) add(java.util.Calendar.DAY_OF_YEAR, 1)
        }.timeInMillis
        val scheduleOptions: List<Pair<String, Long?>> = listOf(
            "Now" to null,
            "In 1 hour" to (nowMs + 3_600_000L),
            "In 2 hours" to (nowMs + 7_200_000L),
            "Tonight 8 PM" to tonightMs,
        )
        androidx.compose.foundation.lazy.LazyRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(end = 4.dp),
        ) {
            items(scheduleOptions, key = { it.first }) { (label, ms) ->
                Button(
                    enabled = scheduledAtMs != ms,
                    onClick = { scheduledAtMs = ms },
                ) { Text(label, fontSize = 13.sp, maxLines = 1) }
            }
        }
        scheduledAtMs?.let { Text("Scheduled for ${formatTime(it)}", fontSize = 13.sp) }

        Spacer(Modifier.height(16.dp))
        Text("Payment", fontWeight = FontWeight.Bold)
        PaymentOption("cod", "Cash on Delivery", "Pay cash when your food arrives", paymentMethod) { paymentMethod = it }
        PaymentOption("bkash", "bKash", config?.bkashNumber?.let { "Send money to $it, then enter the TrxID" } ?: "Pay with bKash, then enter the TrxID", paymentMethod) { paymentMethod = it }
        PaymentOption("nagad", "Nagad", config?.nagadNumber?.let { "Send money to $it, then enter the TrxID" } ?: "Pay with Nagad, then enter the TrxID", paymentMethod) { paymentMethod = it }
        PaymentOption(
            "wallet",
            "FoodBuzz Wallet",
            when {
                walletAvailable == null -> "Loading balance\u2026"
                quote != null && walletAvailable!! < quote!!.totalPoisha ->
                    "Insufficient balance (${formatTaka(walletAvailable!!)} available) \u2014 choose another method"
                else -> "${formatTaka(walletAvailable!!)} available \u2014 pays in full from wallet"
            },
            paymentMethod,
        ) { paymentMethod = it }

        Spacer(Modifier.height(16.dp))
        // Membership voucher (Test 25): applying re-quotes server-side so the
        // summary shows the exact voucher discount before confirmation.
        // A voucher replaces any promo code on the order (server-enforced).
        Column {
            Text("Membership voucher code (optional)", fontSize = 13.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(6.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = voucherCodeText,
                    onValueChange = { voucherCodeText = it },
                    modifier = Modifier.weight(1f),
                    placeholder = { Text("e.g. FBPLUS-XXXXXXXXXX") },
                    singleLine = true,
                )
                Spacer(Modifier.width(8.dp))
                TextButton(onClick = {
                    appliedVoucherCode = voucherCodeText.trim().uppercase().ifBlank { null }
                    refreshQuote()
                }) {
                    Text("Apply", fontWeight = FontWeight.Bold, color = Maroon)
                }
            }
            appliedVoucherCode?.let { code ->
                Text("Voucher applied: $code", fontSize = 12.5.sp, color = Color(0xFF15803D))
            }
        }
        Spacer(Modifier.height(12.dp))
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(12.dp)) {
                Text("Order summary", fontWeight = FontWeight.Bold)
                val c = cart
                if (c != null) {
                    SummaryRow("Subtotal", formatTaka(c.subtotalPoisha))
                    if (c.discountPoisha > 0) SummaryRow("Discount", "-${formatTaka(c.discountPoisha)}")
                }
                val q = quote
                if (q != null) {
                    SummaryRow("Delivery fee", formatTaka(q.deliveryFeePoisha))
                    val preview = q.membershipPreview
                    if (preview != null) {
                        val membershipItemTotal =
                            preview.restaurantDiscountPoisha + preview.groceryDiscountPoisha + preview.voucherDiscountPoisha
                        val promoPart = q.discountPoisha - membershipItemTotal - preview.deliveryDiscountPoisha
                        if (promoPart > c?.discountPoisha.toIntOrZero()) {
                            SummaryRow("Promo (incl. free delivery)", "-${formatTaka(promoPart)}")
                        }
                        val membershipItemDiscount = preview.restaurantDiscountPoisha + preview.groceryDiscountPoisha
                        if (membershipItemDiscount > 0) {
                            SummaryRow("${preview.planName} discount", "-${formatTaka(membershipItemDiscount)}")
                        }
                        if (preview.voucherDiscountPoisha > 0) {
                            SummaryRow("Member voucher", "-${formatTaka(preview.voucherDiscountPoisha)}")
                        }
                        if (preview.deliveryDiscountPoisha > 0) {
                            SummaryRow("Membership delivery discount", "-${formatTaka(preview.deliveryDiscountPoisha)}")
                        }
                    } else if (q.discountPoisha > c?.discountPoisha.toIntOrZero()) {
                        SummaryRow("Promo (incl. free delivery)", "-${formatTaka(q.discountPoisha)}")
                    }
                    SummaryRow("Distance", "${q.distanceKm} km")
                    SummaryRow("Total", formatTaka(q.totalPoisha))
                    if (q.isMultiVendor) {
                        Spacer(Modifier.height(8.dp))
                        Text("Store subtotals", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = androidx.compose.ui.graphics.Color(0xFF24152A))
                        q.businesses.forEach { biz ->
                            SummaryRow(biz.name, formatTaka(biz.subtotalPoisha))
                        }
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "One rider will collect from all stores and deliver your complete order.",
                            fontSize = 12.5.sp,
                            color = Color(0xFF756B78),
                            lineHeight = 17.sp,
                        )
                    }
                } else {
                    Text("Check the delivery fee to see your total.", fontSize = 13.sp)
                }
            }
        }

        Spacer(Modifier.height(16.dp))
        if (busy) {
            Box(modifier = Modifier.fillMaxWidth().padding(vertical = 20.dp), contentAlignment = Alignment.Center) {
                BrandLoader()
            }
        } else {
            Button(
                onClick = { placeOrder() },
                colors = androidx.compose.material3.ButtonDefaults.buttonColors(containerColor = PandaPink),
                shape = androidx.compose.foundation.shape.RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth().height(52.dp),
            ) {
                val q = quote
                Text(if (q != null) "Place Order • ${formatTaka(q.totalPoisha)}" else "Place Order")
            }
        }
        Spacer(Modifier.height(24.dp))
    }
    }
}

private fun Int?.toIntOrZero(): Int = this ?: 0

@Composable
private fun PaymentOption(
    value: String,
    title: String,
    subtitle: String,
    selected: String,
    onSelect: (String) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().clickable { onSelect(value) },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected == value, onClick = { onSelect(value) })
        Column {
            Text(title, fontWeight = FontWeight.Bold)
            Text(subtitle, fontSize = 13.sp)
        }
    }
}

@Composable
private fun SummaryRow(label: String, value: String) {
    Row(modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label)
        Text(value, fontWeight = FontWeight.Bold)
    }
}

package com.foodbuzz.ui

import androidx.compose.ui.res.stringResource
import com.foodbuzz.ui.profile.FoodBuzzAvatar

import androidx.compose.foundation.Image
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import coil.compose.AsyncImage
import com.foodbuzz.R
import androidx.compose.ui.graphics.Brush
import androidx.compose.foundation.background
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.Alignment
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Path
import com.foodbuzz.data.RestaurantSummary
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.foodbuzz.data.ApiClient
import com.foodbuzz.data.ApiException
import com.foodbuzz.data.Order
import com.foodbuzz.data.TrackingInfo
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import androidx.compose.material3.ExperimentalMaterial3Api

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OrdersScreen(
    onBack: () -> Unit,
    onOpenOrder: (orderId: String) -> Unit,
    onOpenCart: () -> Unit = {},
    beforeReorder: suspend () -> Unit = {},
    onCartConfirmed: (com.foodbuzz.data.CartState) -> Unit = {},
    isActive: Boolean = true,
) {
    val scope = rememberCoroutineScope()
    var reorderBusyId by remember { mutableStateOf<String?>(null) }
    var reorderResult by remember { mutableStateOf<com.foodbuzz.data.ReorderResult?>(null) }
    // One idempotency key per order until success: a retry after a
    // timeout replays/resumes server-side instead of double-adding.
    val reorderKeys = remember { mutableStateMapOf<String, String>() }

    var orders by remember { mutableStateOf<List<Order>>(emptyList()) }
    var restaurantImages by remember { mutableStateOf<Map<String, String?>>(emptyMap()) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    // Phase 11 sync: single-flight gated refresh (initial, 10s poll while
    // visible, pull-to-refresh). Background failures never clear `orders`.
    var hasLoaded by remember { mutableStateOf(false) }
    var refreshing by remember { mutableStateOf(false) }
    var refreshNote by remember { mutableStateOf<String?>(null) }
    val ptrState = rememberPullToRefreshState()
    val isActiveNow = rememberUpdatedState(isActive)
    val syncGate = remember { OrderSyncGate() }

    fun buyAgain(orderId: String) {
        if (reorderBusyId != null) return
        val key = reorderKeys.getOrPut(orderId) { java.util.UUID.randomUUID().toString() }
        reorderBusyId = orderId
        scope.launch {
            try {
                beforeReorder()
                val result = ApiClient.reorderOrder(orderId, key)
                reorderKeys.remove(orderId)
                result.cart?.let(onCartConfirmed)
                reorderResult = result
            } catch (e: ApiException) {
                error = if (e.code == "order_not_delivered") {
                    tr(R.string.msg_only_delivered_orders_can_be_reordered, "Only delivered orders can be reordered.")
                } else {
                    friendlyError(e.code)
                }
            } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
                error = e.message ?: tr(R.string.msg_couldn_t_reorder_please_try_again, "Couldn't reorder — please try again")
            } finally {
                reorderBusyId = null
            }
        }
    }

    var filterMode by remember { mutableStateOf(tr(R.string.msg_all, "All")) }

    /**
     * Single-flight orders refresh shared by the initial load, the 10s
     * visible-only poll, and pull-to-refresh. A skipped (already in
     * flight) or stale (superseded by a newer local update) fetch is not
     * a failure. Failures before the first successful load surface as
     * [error]; failures after content exists keep showing the current
     * list (manual refreshes add a transient note, polls stay silent).
     * Returns false only when the fetch itself failed.
     */
    suspend fun refreshOrders(manual: Boolean, refreshImages: Boolean): Boolean {
        val token = syncGate.tryBegin(supersede = manual) ?: return true
        val wasLoaded = hasLoaded
        var failed = false
        try {
            val fresh = ApiClient.fetchOrders()
            if (syncGate.isCurrent(token)) {
                orders = fresh
                hasLoaded = true
                error = null // AI1 L6: any successful current fetch clears a prior transient error
                if (refreshImages) {
                    runCatching {
                        restaurantImages = ApiClient.fetchRestaurants("").associate { it.name to it.imageUrl }
                    }.onFailure { e ->
                        if (e is kotlinx.coroutines.CancellationException) throw e
                    }
                }
            }
        } catch (e: ApiException) {
            if (!syncGate.isCurrent(token)) return false
            failed = true
            if (!wasLoaded) {
                error = friendlyError(e.code)
            } else if (manual) {
                refreshNote = tr(R.string.msg_couldn_t_refresh_showing_previous_orders, "Couldn't refresh — showing previous orders")
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!syncGate.isCurrent(token)) return false
            failed = true
            if (!wasLoaded) {
                error = e.message ?: tr(R.string.msg_couldn_t_load_orders, "Couldn't load orders")
            } else if (manual) {
                refreshNote = tr(R.string.msg_couldn_t_refresh_showing_previous_orders, "Couldn't refresh — showing previous orders")
            }
        } finally {
            if (!wasLoaded && syncGate.isCurrent(token)) loading = false
            syncGate.finish(token)
        }
        return !failed
    }

    /**
     * Pull-to-refresh: manual reload (with restaurant images) keeping the
     * current list visible. Hard-bounded so a hung request can never
     * leave the indicator spinning; failures preserve content.
     */
    fun pullToRefresh() {
        if (refreshing || loading) return
        refreshing = true
        refreshNote = null
        scope.launch {
            var failed = false
            try {
                val completed = withTimeoutOrNull(20_000) {
                    refreshOrders(manual = true, refreshImages = true)
                }
                if (completed == null || !completed) failed = true
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } finally {
                refreshing = false
                if (failed && hasLoaded) {
                    refreshNote = tr(R.string.msg_couldn_t_refresh_showing_previous_orders, "Couldn't refresh — showing previous orders")
                }
            }
        }
    }

    LaunchedEffect(refreshNote) {
        val msg = refreshNote ?: return@LaunchedEffect
        delay(4_000)
        if (refreshNote == msg) refreshNote = null
    }

    // Initial load on entry, immediate refresh on return to the foreground,
    // then a 10s poll — only while this screen is the active layer
    // (isActive) and the app is RESUMED. Leaving either cancels the loop
    // (and any in-flight fetch) instead of polling in the background.
    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(lifecycleOwner, isActive) {
        if (!isActive) return@LaunchedEffect
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            val wasLoaded = hasLoaded
            refreshOrders(manual = !wasLoaded, refreshImages = !wasLoaded)
            while (isActiveNow.value) {
                delay(ORDER_STATUS_POLL_MS)
                refreshOrders(manual = false, refreshImages = false)
            }
        }
    }

    val listState = rememberLazyListState()
    val headerCollapse = rememberHeaderCollapseProgress(listState)

    Column(modifier = Modifier.fillMaxSize().background(CreamBg)) {
        // ── Unified global header ──────────────────────────────────────
        FoodBuzzAppHeader(
            title = stringResource(R.string.my_orders),
            titleIcon = FoodBuzzIcons.Receipt,
            onBack = onBack,
            onBellClick = null,
            onAvatarClick = null,
            collapseProgress = headerCollapse,
        )
        Column(modifier = Modifier.weight(1f).fillMaxSize().padding(16.dp)) {
        ErrorText(error)
        refreshNote?.let { msg ->
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(Buzz.warm)
                    .padding(horizontal = 12.dp, vertical = 8.dp),
            ) {
                Text(
                    msg,
                    fontSize = 12.5.sp,
                    color = BuzzSecondary,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    stringResource(R.string.msg_dismiss),
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.Bold,
                    color = Maroon,
                    modifier = Modifier.clickable { refreshNote = null }.padding(6.dp),
                )
            }
            Spacer(Modifier.height(10.dp))
        }
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(Buzz.gap)) {
            for (filter in listOf(tr(R.string.msg_all, "All"), tr(R.string.msg_ongoing, "Ongoing"), tr(R.string.msg_completed, "Completed"), tr(R.string.msg_cancelled, "Cancelled"))) {
                val selected = filterMode == filter
                Box(
                    modifier = Modifier
                        .clip(Buzz.pill)
                        .background(if (selected) Maroon else androidx.compose.ui.graphics.Color.White)
                        .border(
                            1.dp,
                            if (selected) Maroon else Buzz.outline,
                            Buzz.pill,
                        )
                        .clickable { filterMode = filter }
                        .padding(horizontal = 18.dp, vertical = 10.dp),
                ) {
                    Text(
                        filter,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (selected) androidx.compose.ui.graphics.Color.White else BuzzInk,
                    )
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        val visibleOrders = orders.filter { order ->
            when (filterMode) {
                tr(R.string.msg_ongoing, "Ongoing") -> isPollableOrderStatus(order.status)
                tr(R.string.msg_completed, "Completed") -> order.status == "delivered"
                tr(R.string.msg_cancelled, "Cancelled") -> order.status in listOf("cancelled", "rejected")
                else -> true
            }
        }
        // Pull-to-refresh wraps the content area only (header + filters stay
        // fixed); existing rows stay visible while refreshing.
        PullToRefreshBox(
            isRefreshing = refreshing,
            onRefresh = { pullToRefresh() },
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
        when {
            loading -> Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { BrandLoader() }
            visibleOrders.isEmpty() -> Column(
                modifier = Modifier.fillMaxWidth().padding(top = 56.dp).verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                    Box(
                        modifier = Modifier.size(124.dp).clip(CircleShape).background(Color(0xFFFBF0DC)),
                        contentAlignment = Alignment.Center,
                    ) {
                        FoodBuzzIcon(FoodBuzzIcons.Receipt, tint = Maroon, size = 62.dp)
                    }
                    Spacer(Modifier.height(16.dp))
                    Text(
                        if (orders.isEmpty()) tr(R.string.msg_no_orders_yet, "No orders yet") else tr(R.string.msg_no_more_orders, "No more orders"),
                        fontSize = 20.sp,
                        fontWeight = FontWeight.ExtraBold,
                        color = MaroonDark,
                    )
                    Spacer(Modifier.height(5.dp))
                    Text(
                        stringResource(R.string.msg_your_past_and_current_orders_will_appear_here),
                        fontSize = 13.5.sp,
                        color = BuzzSecondary,
                    )
            }
            else -> LazyColumn(state = listState, modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(Buzz.gap)) {
                items(visibleOrders, key = { it.id }) { order ->
                    Card(
                        modifier = Modifier.fillMaxWidth().clickable { onOpenOrder(order.id) },
                        shape = RoundedCornerShape(20.dp),
                        colors = androidx.compose.material3.CardDefaults.cardColors(containerColor = Color.White),
                        elevation = androidx.compose.material3.CardDefaults.cardElevation(defaultElevation = 1.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(12.dp),
                            verticalAlignment = Alignment.Top,
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(76.dp)
                                    .clip(RoundedCornerShape(16.dp))
                                    .background(Brush.horizontalGradient(listOf(MaroonDark, Maroon))),
                                contentAlignment = Alignment.Center,
                            ) {
                                FoodBuzzIcon(categoryIconResForText(order.restaurantName), tint = Color.White, size = 38.dp)
                                restaurantImages[order.restaurantName]?.let { url ->
                                    AsyncImage(
                                        model = url,
                                        contentDescription = order.restaurantName,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.fillMaxSize().clip(RoundedCornerShape(16.dp)),
                                    )
                                }
                            }
                            Spacer(Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Row(verticalAlignment = Alignment.Top) {
                                    Text(
                                        order.restaurantName,
                                        fontWeight = FontWeight.ExtraBold,
                                        fontSize = 16.sp,
                                        lineHeight = 20.sp,
                                        maxLines = 1,
                                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f),
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    Text(formatTaka(order.totalPoisha), fontWeight = FontWeight.ExtraBold, fontSize = 16.sp, color = BuzzInk)
                                }
                                Text(
                                    stringResource(R.string.msg_order_1_1332, order.orderCode),
                                    fontSize = 13.sp,
                                    color = BuzzSecondary,
                                )
                                Spacer(Modifier.height(7.dp))
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                    OrderBadge(order.status)
                                    Box(
                                        modifier = Modifier
                                            .clip(Buzz.pill)
                                            .background(Color(0xFFFEF3C7))
                                            .padding(horizontal = 9.dp, vertical = 4.dp),
                                    ) {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            FoodBuzzIcon(FoodBuzzIcons.Card, tint = Color(0xFF92400E), size = 13.dp)
                                            Spacer(Modifier.width(4.dp))
                                            Text(
                                                "${order.paymentMethod.uppercase()} ${paymentShortLabel(order.paymentStatus)}",
                                                fontSize = 11.5.sp,
                                                fontWeight = FontWeight.Bold,
                                                color = Color(0xFF92400E),
                                            )
                                        }
                                    }
                                }
                                Spacer(Modifier.height(7.dp))
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    FoodBuzzIcon(FoodBuzzIcons.Calendar, tint = BuzzSecondary, size = 14.dp)
                                    Spacer(Modifier.width(5.dp))
                                    Text(formatTime(order.placedAt), fontSize = 12.5.sp, color = BuzzSecondary)
                                }
                                if (order.status == "delivered") {
                                    Spacer(Modifier.height(9.dp))
                                    BuyAgainButton(
                                        busy = reorderBusyId == order.id,
                                        onClick = { buyAgain(order.id) },
                                    )
                                }
                            }
                            Spacer(Modifier.width(4.dp))
                            Text("›", fontSize = 24.sp, color = Color(0xFF9A909D), modifier = Modifier.padding(top = 18.dp))
                        }
                    }
                }
                item {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 30.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Box(
                            modifier = Modifier.size(104.dp).clip(CircleShape).background(Color(0xFFFBF0DC)),
                            contentAlignment = Alignment.Center,
                        ) {
                            FoodBuzzIcon(FoodBuzzIcons.Receipt, tint = Maroon, size = 52.dp)
                        }
                        Spacer(Modifier.height(12.dp))
                        Text(stringResource(R.string.msg_no_more_orders), fontSize = 17.sp, fontWeight = FontWeight.ExtraBold, color = MaroonDark)
                        Spacer(Modifier.height(4.dp))
                        Text(stringResource(R.string.msg_your_past_and_current_orders_will_appear_here), fontSize = 12.5.sp, color = BuzzSecondary)
                    }
                }
                }
            }
        }
        }
        reorderResult?.let { result ->
            ReorderResultDialog(
                result = result,
                onDismiss = { reorderResult = null },
                onReviewCart = {
                    reorderResult = null
                    onOpenCart()
                },
            )
        }
    }
}


private fun paymentShortLabel(paymentStatus: String): String = when (paymentStatus) {
    "paid" -> "paid"
    "cod_due" -> "due"
    "pending_verification" -> "verifying"
    "unpaid" -> "unpaid"
    else -> paymentStatus
}

@Composable
fun OrderDetailScreen(
    orderId: String,
    onBack: () -> Unit,
    onOpenRestaurant: ((RestaurantSummary) -> Unit)? = null,
    onOpenAccount: (() -> Unit)? = null,
    onOpenCart: () -> Unit = {},
    onOpenSupport: (() -> Unit)? = null,
    beforeReorder: suspend () -> Unit = {},
    onCartConfirmed: (com.foodbuzz.data.CartState) -> Unit = {},
    isActive: Boolean = true,
) {
    var order by remember(orderId) { mutableStateOf<Order?>(null) }
    var loading by remember(orderId) { mutableStateOf(true) }
    var hasLoaded by remember(orderId) { mutableStateOf(false) }
    // Phase 11 sync gate: one applied fetch at a time; a poll that started
    // before a local mutation (e.g. cancel response) is discarded.
    val syncGate = remember(orderId) { OrderSyncGate() }
    var error by remember { mutableStateOf<String?>(null) }
    var info by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var trxId by remember { mutableStateOf("") }
    var senderNumber by remember { mutableStateOf("") }
    var confirmingCancel by remember { mutableStateOf(false) }
    var cancelReason by remember { mutableStateOf<String?>(null) }
    var tracking by remember { mutableStateOf<TrackingInfo?>(null) }
    var ownReview by remember { mutableStateOf<com.foodbuzz.data.RestaurantReview?>(null) }
    var reviewRating by remember { mutableStateOf(5) }
    var reviewComment by remember { mutableStateOf("") }
    var reviewBusy by remember { mutableStateOf(false) }
    var restaurantsByName by remember { mutableStateOf<Map<String, RestaurantSummary>>(emptyMap()) }
    var reorderBusy by remember { mutableStateOf(false) }
    var showChat by remember(orderId) { mutableStateOf(false) }
    var reorderResult by remember { mutableStateOf<com.foodbuzz.data.ReorderResult?>(null) }
    var reorderKey by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    fun buyAgainDetail() {
        if (reorderBusy) return
        val currentOrder = order ?: return
        // Parent orders reorder as a whole bundle; single orders directly.
        // Normalized: a legacy "null"-string parentOrderId must never be
        // sent as the target (that was the on-device 404 bug).
        val targetId = reorderTargetId(currentOrder)
        val key = reorderKey ?: java.util.UUID.randomUUID().toString().also { reorderKey = it }
        reorderBusy = true
        scope.launch {
            try {
                beforeReorder()
                val result = ApiClient.reorderOrder(targetId, key)
                reorderKey = null
                result.cart?.let(onCartConfirmed)
                reorderResult = result
            } catch (e: ApiException) {
                error = if (e.code == "order_not_delivered") {
                    tr(R.string.msg_only_delivered_orders_can_be_reordered, "Only delivered orders can be reordered.")
                } else {
                    friendlyError(e.code)
                }
            } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
                error = e.message ?: tr(R.string.msg_couldn_t_reorder_please_try_again, "Couldn't reorder — please try again")
            } finally {
                reorderBusy = false
            }
        }
    }
    val context = LocalContext.current
    val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current

    /**
     * Gated order refresh. Background (poll) refreshes apply in place —
     * the loader only shows before the first successful load, so the
     * badge/timeline update without any full-screen flicker. Failures
     * after content exists keep the current order on screen. Returns
     * false only when the fetch itself failed.
     */
    suspend fun refreshOrder(manual: Boolean, fetchReview: Boolean): Boolean {
        val token = syncGate.tryBegin(supersede = manual) ?: return true
        val wasLoaded = hasLoaded
        var failed = false
        try {
            val fresh = ApiClient.fetchOrder(orderId)
            if (syncGate.isCurrent(token)) {
                order = fresh
                hasLoaded = true
                error = null // AI1 L6: any successful current fetch clears a prior transient error
                if (fetchReview) {
                    runCatching { ownReview = ApiClient.fetchOwnReview(orderId) }
                        .onFailure { e ->
                            if (e is kotlinx.coroutines.CancellationException) throw e
                        }
                }
            }
        } catch (e: ApiException) {
            if (!syncGate.isCurrent(token)) return false
            failed = true
            if (!wasLoaded) error = friendlyError(e.code) else if (manual) error = friendlyError(e.code)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!syncGate.isCurrent(token)) return false
            failed = true
            if (!wasLoaded) error = e.message ?: tr(R.string.msg_couldn_t_load_order, "Couldn't load order")
            else if (manual) error = e.message ?: tr(R.string.msg_couldn_t_load_order, "Couldn't load order")
        } finally {
            if (!wasLoaded && syncGate.isCurrent(token)) loading = false
            syncGate.finish(token)
        }
        return !failed
    }

    fun reload(fetchReview: Boolean = true) {
        scope.launch { refreshOrder(manual = true, fetchReview = fetchReview) }
    }

    val detailLifecycleOwner = LocalLifecycleOwner.current
    val isActiveNow = rememberUpdatedState(isActive)
    LaunchedEffect(orderId, isActive) {
        if (!isActive) return@LaunchedEffect
        runCatching {
            restaurantsByName = ApiClient.fetchRestaurants("").associateBy { it.name }
        }.onFailure { e ->
            if (e is kotlinx.coroutines.CancellationException) throw e
        }
        // Status poll every 10s while this screen is active + RESUMED;
        // stops once the order reaches a terminal status (delivered /
        // cancelled / rejected). Leaving the screen or backgrounding the
        // app cancels the loop and any in-flight fetch.
        detailLifecycleOwner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            val wasLoaded = hasLoaded
            refreshOrder(manual = !wasLoaded, fetchReview = !wasLoaded)
            while (isActiveNow.value && (order?.status == null || isPollableOrderStatus(order?.status))) {
                delay(ORDER_STATUS_POLL_MS)
                refreshOrder(manual = false, fetchReview = false)
            }
        }
    }

    // Poll live rider GPS only while the rider is on the way (tracking
    // activates at on_the_way confirmation; polling stops on delivery,
    // cancellation, when this screen is hidden, or when the app leaves
    // the foreground). Cadence stays at the existing 7s.
    val currentStatus = order?.status
    LaunchedEffect(orderId, currentStatus, isActive) {
        if (!isActive || currentStatus != "on_the_way") return@LaunchedEffect
        detailLifecycleOwner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                runCatching { tracking = ApiClient.fetchTracking(orderId) }
                    .onFailure { e ->
                        if (e is kotlinx.coroutines.CancellationException) throw e
                    }
                delay(ORDER_TRACKING_POLL_MS)
            }
        }
    }

    val detailScrollState = rememberScrollState()
    val headerCollapse = rememberHeaderCollapseProgress(detailScrollState)

    Column(modifier = Modifier.fillMaxSize().background(CreamBg)) {
        // ── Unified global header ──────────────────────────────────────
        FoodBuzzAppHeader(
            title = stringResource(R.string.order_details),
            onBack = onBack,
            onBellClick = null,
            onAvatarClick = onOpenAccount,
            collapseProgress = headerCollapse,
        )

        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxSize()
                .verticalScroll(detailScrollState)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            val current = order
            when {
                loading -> Box(modifier = Modifier.fillMaxWidth().height(420.dp), contentAlignment = Alignment.Center) { BrandLoader() }
                current == null -> {
                    ErrorText(error)
                    Text(stringResource(R.string.msg_order_not_found))
                }
                else -> {
                    val isCancelled = current.status == "cancelled" || current.status == "rejected"
                    val restaurantSummary = restaurantsByName[current.restaurantName]

                    info?.let {
                        Box(
                            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Color(0xFFDCFCE7)).padding(horizontal = 14.dp, vertical = 11.dp),
                        ) {
                            Text(it, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, color = Buzz.success)
                        }
                    }
                    ErrorText(error)
                    OutlinedButton(onClick = { onOpenSupport?.invoke() }, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.help_order), color = Maroon, fontWeight = FontWeight.Bold)
                    }

                    // ── Order information card ─────────────────────────────
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(22.dp),
                        colors = androidx.compose.material3.CardDefaults.cardColors(containerColor = Color.White),
                        elevation = androidx.compose.material3.CardDefaults.cardElevation(defaultElevation = 1.dp),
                    ) {
                        Row(modifier = Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(modifier = Modifier.weight(1f)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(current.orderCode, fontSize = 20.sp, fontWeight = FontWeight.ExtraBold, color = BuzzInk)
                                    Spacer(Modifier.width(8.dp))
                                    Box(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(8.dp))
                                            .clickable {
                                                clipboard.setText(androidx.compose.ui.text.AnnotatedString(current.orderCode))
                                                android.widget.Toast.makeText(context, tr(R.string.msg_order_id_copied, "Order ID copied"), android.widget.Toast.LENGTH_SHORT).show()
                                            }
                                            .padding(4.dp),
                                    ) {
                                        FoodBuzzIcon(FoodBuzzIcons.Copy, tint = BrandOrange, size = 17.dp)
                                    }
                                }
                                Text(formatTime(current.placedAt), fontSize = 13.5.sp, color = BuzzSecondary)
                                current.scheduledAt?.let {
                                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 3.dp)) {
                                        FoodBuzzIcon(FoodBuzzIcons.Calendar, tint = BuzzSecondary, size = 14.dp)
                                        Spacer(Modifier.width(5.dp))
                                        Text(stringResource(R.string.msg_scheduled_for_1, formatTime(it)), fontSize = 13.sp, color = BuzzSecondary)
                                    }
                                }
                            }
                            OrderBadge(current.status)
                        }
                    }

                    // ── Delivery code card (owner only; from order detail) ──
                    current.deliveryOtp?.takeIf {
                        it.isNotBlank() && !isCancelled && current.status != "delivered"
                    }?.let { code ->
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(22.dp),
                            colors = androidx.compose.material3.CardDefaults.cardColors(containerColor = Color.White),
                            elevation = androidx.compose.material3.CardDefaults.cardElevation(defaultElevation = 1.dp),
                        ) {
                            Column(
                                modifier = Modifier.fillMaxWidth().padding(16.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                Text(
                                    tr(R.string.msg_delivery_code, "Delivery code"),
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = BuzzSecondary,
                                )
                                Spacer(Modifier.height(6.dp))
                                Text(
                                    code.chunked(3).joinToString(" "),
                                    fontSize = 30.sp,
                                    lineHeight = 36.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    color = BuzzInk,
                                )
                                Spacer(Modifier.height(6.dp))
                                Text(
                                    tr(
                                        R.string.msg_delivery_code_hint,
                                        "Share this code with your rider when they arrive. They need it to mark your order delivered.",
                                    ),
                                    fontSize = 12.5.sp,
                                    lineHeight = 17.sp,
                                    color = BuzzSecondary,
                                    textAlign = TextAlign.Center,
                                )
                                if (current.deliveryOtpLocked) {
                                    Spacer(Modifier.height(6.dp))
                                    Text(
                                        tr(
                                            R.string.msg_delivery_code_locked,
                                            "Too many incorrect attempts. This code is locked — please contact FoodBuzz support.",
                                        ),
                                        fontSize = 12.5.sp,
                                        lineHeight = 17.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = Maroon,
                                        textAlign = TextAlign.Center,
                                    )
                                }
                                TextButton(onClick = {
                                    clipboard.setText(androidx.compose.ui.text.AnnotatedString(code))
                                    android.widget.Toast.makeText(context, tr(R.string.msg_delivery_code_copied, "Delivery code copied"), android.widget.Toast.LENGTH_SHORT).show()
                                }) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        FoodBuzzIcon(FoodBuzzIcons.Copy, tint = BrandOrange, size = 15.dp)
                                        Spacer(Modifier.width(5.dp))
                                        Text(tr(R.string.msg_copy, "Copy"), fontSize = 13.sp, fontWeight = FontWeight.Bold, color = Maroon)
                                    }
                                }
                            }
                        }
                    }

                    // ── Restaurant card ────────────────────────────────────
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(enabled = restaurantSummary != null && onOpenRestaurant != null) {
                                if (restaurantSummary != null) onOpenRestaurant?.invoke(restaurantSummary)
                            },
                        shape = RoundedCornerShape(20.dp),
                        colors = androidx.compose.material3.CardDefaults.cardColors(containerColor = Color.White),
                        elevation = androidx.compose.material3.CardDefaults.cardElevation(defaultElevation = 1.dp),
                    ) {
                        Row(modifier = Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                modifier = Modifier.size(54.dp).clip(RoundedCornerShape(14.dp)).background(Color(0xFFF8EFD9)),
                                contentAlignment = Alignment.Center,
                            ) {
                                Image(
                                    painter = painterResource(categoryIconResForText(current.restaurantName)),
                                    contentDescription = null,
                                    modifier = Modifier.size(34.dp),
                                )
                                restaurantSummary?.imageUrl?.let { url ->
                                    AsyncImage(
                                        model = url,
                                        contentDescription = current.restaurantName,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.fillMaxSize().clip(RoundedCornerShape(14.dp)),
                                    )
                                }
                            }
                            Spacer(Modifier.width(12.dp))
                            Text(current.restaurantName, fontWeight = FontWeight.Bold, fontSize = 16.5.sp, color = BuzzInk, modifier = Modifier.weight(1f))
                            if (restaurantSummary != null && onOpenRestaurant != null) {
                                Text("›", fontSize = 26.sp, color = Maroon)
                            }
                        }
                    }

                    // ── Payment + delivery twin cards (equal height) ───────
                    Row(horizontalArrangement = Arrangement.spacedBy(Buzz.inset), modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Max)) {
                        Card(
                            modifier = Modifier.weight(1f).fillMaxHeight(),
                            shape = Buzz.card,
                            colors = androidx.compose.material3.CardDefaults.cardColors(containerColor = Color.White),
                            elevation = androidx.compose.material3.CardDefaults.cardElevation(defaultElevation = 1.dp),
                        ) {
                            Row(modifier = Modifier.fillMaxHeight().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                                Box(
                                    modifier = Modifier.size(40.dp).clip(RoundedCornerShape(12.dp)).background(Color(0xFFE3F7EC)),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    FoodBuzzIcon(FoodBuzzIcons.Cash, tint = Color(0xFF16A34A), size = 21.dp)
                                }
                                Spacer(Modifier.width(10.dp))
                                Column {
                                    Text(stringResource(R.string.msg_payment_method), fontSize = 11.5.sp, color = BuzzSecondary)
                                    Text(
                                        when (current.paymentMethod) {
                                            "cod" -> tr(R.string.msg_cash_on_delivery, "Cash on delivery")
                                            "bkash" -> "bKash"
                                            "nagad" -> tr(R.string.msg_nagad, "Nagad")
                                            else -> current.paymentMethod.uppercase()
                                        },
                                        fontSize = 13.5.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = BuzzInk,
                                    )
                                    Text(paymentStatusLabel(current.paymentStatus), fontSize = 11.5.sp, color = Color(0xFF9A909D))
                                }
                            }
                        }
                        Card(
                            modifier = Modifier.weight(1f).fillMaxHeight(),
                            shape = Buzz.card,
                            colors = androidx.compose.material3.CardDefaults.cardColors(containerColor = Color.White),
                            elevation = androidx.compose.material3.CardDefaults.cardElevation(defaultElevation = 1.dp),
                        ) {
                            Row(modifier = Modifier.fillMaxHeight().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                                val riderDisplayName = current.restaurantRiderName ?: current.riderName
                                if (!current.riderAvatarUrl.isNullOrBlank() || !riderDisplayName.isNullOrBlank()) {
                                    FoodBuzzAvatar(avatarUrl = current.riderAvatarUrl, name = riderDisplayName, size = 40.dp, fallbackIcon = FoodBuzzIcons.Scooter)
                                } else {
                                    Box(
                                        modifier = Modifier.size(40.dp).clip(RoundedCornerShape(12.dp)).background(Buzz.warm),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        FoodBuzzIcon(FoodBuzzIcons.Scooter, tint = Maroon, size = 21.dp)
                                    }
                                }
                                Spacer(Modifier.width(10.dp))
                                Column {
                                    Text(stringResource(R.string.msg_delivery_by), fontSize = 11.5.sp, color = BuzzSecondary)
                                    Text(
                                        deliveryModeLabel(current.deliveryType),
                                        fontSize = 13.5.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = BuzzInk,
                                    )
                                }
                            }
                        }
                    }

                    // ── COD reminder (only while payment is genuinely due) ─
                    if (current.paymentMethod == "cod" && current.paymentStatus == "cod_due" && !isCancelled) {
                        Box(
                            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Buzz.rose)
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                FoodBuzzIcon(FoodBuzzIcons.Cash, tint = Color(0xFF16A34A), size = 19.dp)
                                Spacer(Modifier.width(9.dp))
                                Text(
                                    stringResource(R.string.msg_please_keep_1_ready_pay_cash_on_delivery, formatTaka(current.totalPoisha)),
                                    fontSize = 13.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = Buzz.error,
                                )
                            }
                        }
                    }
                    if (current.paymentStatus == "pending_verification" && !isCancelled) {
                        Box(
                            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Buzz.warm)
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                        ) {
                            Text(
                                stringResource(R.string.msg_payment_under_verification_we_ll_confirm_once_the_tr),
                                fontSize = 13.sp,
                                color = Color(0xFF92400E),
                            )
                        }
                    }
                    current.paymentClaim?.let { claim ->
                        Text(stringResource(R.string.msg_trxid_1_2_3, claim.trxId, claim.method, claim.status), fontSize = 13.sp, color = BuzzSecondary)
                    }

                    // ── Items ──────────────────────────────────────────────
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(20.dp),
                        colors = androidx.compose.material3.CardDefaults.cardColors(containerColor = Color.White),
                        elevation = androidx.compose.material3.CardDefaults.cardElevation(defaultElevation = 1.dp),
                    ) {
                        Column(modifier = Modifier.padding(14.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                FoodBuzzIcon(FoodBuzzIcons.Bag, tint = BrandOrange, size = 20.dp)
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    stringResource(R.string.msg_items_1, current.items.sumOf { it.qty }),
                                    fontSize = 16.5.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    color = BuzzInk,
                                    modifier = Modifier.weight(1f),
                                )
                                if (current.status == "delivered") {
                                    BuyAgainButton(busy = reorderBusy, onClick = { buyAgainDetail() })
                                }
                            }
                            Spacer(Modifier.height(12.dp))
                            current.items.forEachIndexed { idx, item ->
                                if (idx > 0) {
                                    Box(modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp).height(1.dp).background(Color(0xFFF6EFE9)))
                                }
                                Row(verticalAlignment = Alignment.Top) {
                                    Box(
                                        modifier = Modifier.size(60.dp).clip(RoundedCornerShape(14.dp)).background(Color(0xFFF8EFD9)),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Image(
                                            painter = painterResource(dishIconRes(item.name)),
                                            contentDescription = null,
                                            modifier = Modifier.size(38.dp),
                                        )
                                        if (!item.imageUrl.isNullOrBlank()) {
                                            AsyncImage(
                                                model = com.foodbuzz.data.ApiClient.absoluteImageUrl(item.imageUrl),
                                                contentDescription = item.name,
                                                contentScale = ContentScale.Crop,
                                                modifier = Modifier.fillMaxSize().clip(RoundedCornerShape(14.dp)),
                                            )
                                        }
                                    }
                                    Spacer(Modifier.width(12.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(item.name, fontWeight = FontWeight.Bold, fontSize = 15.sp, color = BuzzInk)
                                        Text(stringResource(R.string.msg_qty_1, item.qty), fontSize = 13.sp, color = BuzzSecondary)
                                        if (item.modifiers.isNotEmpty()) {
                                            Text(
                                                item.modifiers.joinToString(", ") { m ->
                                                    m.name + if (m.priceDeltaPoisha != 0) " (+${formatTaka(m.priceDeltaPoisha)})" else ""
                                                },
                                                fontSize = 12.5.sp,
                                                color = BuzzSecondary,
                                            )
                                        }
                                        item.note?.takeIf { it.isNotBlank() && !it.equals("null", ignoreCase = true) }?.let { Text(stringResource(R.string.msg_note_1, it), fontSize = 12.5.sp, color = Color(0xFF9A909D)) }
                                    }
                                    Text(formatTaka(item.lineTotalPoisha), fontWeight = FontWeight.ExtraBold, fontSize = 15.sp, color = BuzzInk)
                                }
                            }
                        }
                    }

                    // ── Bill summary ───────────────────────────────────────
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(20.dp),
                        colors = androidx.compose.material3.CardDefaults.cardColors(containerColor = Color.White),
                        elevation = androidx.compose.material3.CardDefaults.cardElevation(defaultElevation = 1.dp),
                    ) {
                        Column(modifier = Modifier.padding(14.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                FoodBuzzIcon(FoodBuzzIcons.Receipt, tint = BrandOrange, size = 20.dp)
                                Spacer(Modifier.width(8.dp))
                                Text(stringResource(R.string.msg_bill_summary), fontSize = 16.5.sp, fontWeight = FontWeight.ExtraBold, color = BuzzInk)
                            }
                            Spacer(Modifier.height(12.dp))
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text(stringResource(R.string.subtotal), fontSize = 14.sp, color = Color(0xFF4A4450))
                                Text(formatTaka(current.subtotalPoisha), fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold, color = BuzzInk)
                            }
                            if (current.discountPoisha > 0) {
                                Spacer(Modifier.height(6.dp))
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                    Text(stringResource(R.string.msg_discount_1, current.promoCode?.let { " ($it)" } ?: ""), fontSize = 14.sp, color = Color(0xFF4A4450))
                                    Text("-${formatTaka(current.discountPoisha)}", fontSize = 14.5.sp, fontWeight = FontWeight.Bold, color = Color(0xFF15803D))
                                }
                            }
                            Spacer(Modifier.height(6.dp))
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text(stringResource(R.string.fee), fontSize = 14.sp, color = Color(0xFF4A4450))
                                Text(formatTaka(current.deliveryFeePoisha), fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold, color = BuzzInk)
                            }
                            Spacer(Modifier.height(12.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Buzz.rose)
                                    .padding(horizontal = 14.dp, vertical = 12.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(stringResource(R.string.total), fontSize = 16.sp, fontWeight = FontWeight.ExtraBold, color = Maroon)
                                Text(formatTaka(current.totalPoisha), fontSize = 17.sp, fontWeight = FontWeight.ExtraBold, color = Maroon)
                            }
                        }
                    }

                    // ── Deliver to + phone ─────────────────────────────────
                    if (current.addressText != null || current.customerPhone != null) {
                        Row(horizontalArrangement = Arrangement.spacedBy(Buzz.inset), modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Max)) {
                            current.addressText?.let { address ->
                                Card(
                                    modifier = Modifier.weight(1.2f).fillMaxHeight(),
                                    shape = Buzz.card,
                                    colors = androidx.compose.material3.CardDefaults.cardColors(containerColor = Color.White),
                                    elevation = androidx.compose.material3.CardDefaults.cardElevation(defaultElevation = 1.dp),
                                ) {
                                    Row(modifier = Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                                        Box(
                                            modifier = Modifier.size(40.dp).clip(RoundedCornerShape(12.dp)).background(Buzz.warm),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            FoodBuzzIcon(FoodBuzzIcons.Pin, tint = Maroon, size = 20.dp)
                                        }
                                        Spacer(Modifier.width(10.dp))
                                        Column {
                                            Text(stringResource(R.string.msg_deliver_to), fontSize = 11.5.sp, color = BuzzSecondary)
                                            Text(address, fontSize = 13.5.sp, fontWeight = FontWeight.Bold, color = BuzzInk, maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                                        }
                                    }
                                }
                            }
                            current.customerPhone?.let { phone ->
                                Card(
                                    modifier = Modifier
                                        .weight(1f)
                                        .fillMaxHeight()
                                        .clickable {
                                            runCatching {
                                                context.startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:$phone")))
                                            }
                                        },
                                    shape = Buzz.card,
                                    colors = androidx.compose.material3.CardDefaults.cardColors(containerColor = Color.White),
                                    elevation = androidx.compose.material3.CardDefaults.cardElevation(defaultElevation = 1.dp),
                                ) {
                                    Row(modifier = Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                                        Box(
                                            modifier = Modifier.size(40.dp).clip(RoundedCornerShape(12.dp)).background(Buzz.warm),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            FoodBuzzIcon(FoodBuzzIcons.Phone, tint = Maroon, size = 19.dp)
                                        }
                                        Spacer(Modifier.width(10.dp))
                                        Column {
                                            Text(stringResource(R.string.msg_phone), fontSize = 11.5.sp, color = BuzzSecondary)
                                            Text(phone, fontSize = 13.5.sp, fontWeight = FontWeight.Bold, color = BuzzInk)
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // ── Call restaurant rider (only while delivery is live) ─
                    val riderPhone = current.restaurantRiderPhone
                    if (riderPhone != null && current.status in listOf("ready", "picked_up", "on_the_way")) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(52.dp)
                                .clip(Buzz.pill)
                                .background(Color.White)
                                .border(1.5.dp, Maroon, Buzz.pill)
                                .clickable {
                                    runCatching {
                                        context.startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:$riderPhone")))
                                    }
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                FoodBuzzIcon(FoodBuzzIcons.Phone, tint = Maroon, size = 17.dp)
                                Spacer(Modifier.width(8.dp))
                                Text(stringResource(R.string.msg_call_restaurant_rider), fontSize = 15.sp, fontWeight = FontWeight.Bold, color = Maroon)
                            }
                        }
                    }

                    // ── Order chat (customer ↔ restaurant/rider) ───────────
                    if (!isCancelled) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(52.dp)
                                .clip(Buzz.pill)
                                .background(Color.White)
                                .border(1.5.dp, Maroon, Buzz.pill)
                                .clickable { showChat = true },
                            contentAlignment = Alignment.Center,
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                FoodBuzzIcon(FoodBuzzIcons.Chat, tint = Maroon, size = 18.dp)
                                Spacer(Modifier.width(8.dp))
                                Text(stringResource(R.string.msg_chat_with_restaurant_rider), fontSize = 15.sp, fontWeight = FontWeight.Bold, color = Maroon)
                            }
                        }
                        OrderChatDialog(
                            workspace = ChatWorkspace.Customer,
                            targetId = if (showChat) reorderTargetId(current) else null,
                            orderCode = current.orderCode,
                            onDismiss = { showChat = false },
                            note = if (reorderTargetId(current) != current.id) {
                                tr(R.string.msg_delivery_includes_the_customer_assigned_rider_and_su, "Delivery includes the customer, assigned rider and support. A shop chat also includes that shop. Other shops cannot see it.")
                            } else null,
                            isActive = isActive,
                        )
                    }

                    // ── Cancelled state ────────────────────────────────────
                    if (isCancelled) {
                        val cancelEvent = current.events.lastOrNull { it.status == "cancelled" || it.status == "rejected" }
                        Box(
                            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Buzz.rose)
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                        ) {
                            Row(verticalAlignment = Alignment.Top) {
                                Box(
                                    modifier = Modifier.size(26.dp).clip(CircleShape).background(Color(0xFFDC2626)),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    FoodBuzzIcon(FoodBuzzIcons.Close, tint = Color.White, size = 14.dp)
                                }
                                Spacer(Modifier.width(10.dp))
                                Column {
                                    Text(
                                        if (current.status == "rejected") tr(R.string.msg_this_order_was_rejected_by_the_restaurant, "This order was rejected by the restaurant.") else tr(R.string.msg_this_order_was_cancelled, "This order was cancelled."),
                                        fontSize = 14.5.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = Buzz.error,
                                    )
                                    cancelEvent?.note?.let {
                                        Text(it, fontSize = 12.5.sp, color = Color(0xFF9A4A4A), modifier = Modifier.padding(top = 3.dp))
                                    }
                                    if (current.paymentStatus == "paid" && current.paymentMethod != "cod") {
                                        Text(
                                            stringResource(R.string.msg_payment_1_paid_online_refund_via_original_method, formatTaka(current.totalPoisha)),
                                            fontSize = 12.5.sp,
                                            color = Color(0xFF9A4A4A),
                                            modifier = Modifier.padding(top = 3.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // ── Tracking timeline ──────────────────────────────────
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(20.dp),
                        colors = androidx.compose.material3.CardDefaults.cardColors(containerColor = Color.White),
                        elevation = androidx.compose.material3.CardDefaults.cardElevation(defaultElevation = 1.dp),
                    ) {
                        Column(modifier = Modifier.padding(16.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                FoodBuzzIcon(FoodBuzzIcons.Truck, tint = BrandOrange, size = 21.dp)
                                Spacer(Modifier.width(8.dp))
                                Text(stringResource(R.string.msg_tracking), fontSize = 16.5.sp, fontWeight = FontWeight.ExtraBold, color = BuzzInk)
                            }
                            Spacer(Modifier.height(14.dp))
                            OrderTrackingTimeline(current)
                        }
                    }

                    // ── Live rider map (waiting state until on_the_way) ────
                    if (current.deliveryType == "platform" && !isCancelled && current.status != "rejected") {
                        TrackingCard(
                            tracking = tracking,
                            context = context,
                            customerLat = current.lat,
                            customerLng = current.lng,
                        )
                    }
                    if (current.parentOrderId != null) {
                        ParentProgressCard(parentOrderId = current.parentOrderId!!, isActive = isActive)
                    }

                    // ── Manual bKash/Nagad claim (restaurant starts after verification) ──
                    if ((current.paymentMethod == "bkash" || current.paymentMethod == "nagad") &&
                        current.paymentStatus == "unpaid" && !isCancelled
                    ) {
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(20.dp),
                            colors = androidx.compose.material3.CardDefaults.cardColors(containerColor = Color.White),
                            elevation = androidx.compose.material3.CardDefaults.cardElevation(defaultElevation = 1.dp),
                        ) {
                            Column(modifier = Modifier.padding(14.dp)) {
                                Text(
                                    stringResource(R.string.msg_pay_1_via_2_send_money_then_submit_your_trxid, formatTaka(current.totalPoisha), current.paymentMethod),
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 14.5.sp,
                                    color = BuzzInk,
                                )
                                Spacer(Modifier.height(10.dp))
                                OutlinedTextField(
                                    value = trxId,
                                    onValueChange = { trxId = it.uppercase().filter { ch -> ch.isLetterOrDigit() } },
                                    placeholder = { Text(stringResource(R.string.msg_trxid), color = Color(0xFF9A909D)) },
                                    leadingIcon = { FoodBuzzIcon(FoodBuzzIcons.Ticket, tint = Maroon, size = 19.dp) },
                                    singleLine = true,
                                    shape = RoundedCornerShape(14.dp),
                                    modifier = Modifier.fillMaxWidth().bringFocusedIntoView(),
                                )
                                Spacer(Modifier.height(10.dp))
                                OutlinedTextField(
                                    value = senderNumber,
                                    onValueChange = { senderNumber = it },
                                    placeholder = { Text(stringResource(R.string.msg_your_bkash_nagad_number), color = Color(0xFF9A909D)) },
                                    leadingIcon = { FoodBuzzIcon(FoodBuzzIcons.Phone, tint = Maroon, size = 18.dp) },
                                    singleLine = true,
                                    shape = RoundedCornerShape(14.dp),
                                    modifier = Modifier.fillMaxWidth().bringFocusedIntoView(),
                                )
                                Spacer(Modifier.height(12.dp))
                                Button(
                                    enabled = !busy && trxId.length >= 6 && senderNumber.isNotBlank(),
                                    colors = ButtonDefaults.buttonColors(containerColor = Maroon),
                                    shape = Buzz.pill,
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
                                                info = tr(R.string.msg_trxid_submitted_waiting_for_verification_the_restaur, "TrxID submitted — waiting for verification. The restaurant will start after it's confirmed.")
                                                trxId = ""
                                                senderNumber = ""
                                                reload(fetchReview = false)
                                            } catch (e: ApiException) {
                                                error = friendlyError(e.code)
                                            } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
                                                error = e.message ?: tr(R.string.msg_couldn_t_submit_trxid, "Couldn't submit TrxID")
                                            } finally {
                                                busy = false
                                            }
                                        }
                                    },
                                    modifier = Modifier.fillMaxWidth().height(52.dp),
                                ) { Text(stringResource(R.string.msg_submit_trxid), fontWeight = FontWeight.ExtraBold, color = Color.White) }
                            }
                        }
                    }

                    // ── Review (delivered) ─────────────────────────────────
                    if (current.status == "delivered") {
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(20.dp),
                            colors = androidx.compose.material3.CardDefaults.cardColors(containerColor = Color.White),
                            elevation = androidx.compose.material3.CardDefaults.cardElevation(defaultElevation = 1.dp),
                        ) {
                            Column(modifier = Modifier.padding(16.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text("⭐", fontSize = 18.sp)
                                    Spacer(Modifier.width(8.dp))
                                    Text(stringResource(R.string.msg_rate_your_order), fontWeight = FontWeight.ExtraBold, fontSize = 16.5.sp, color = BuzzInk)
                                }
                                val existing = ownReview
                                if (existing != null) {
                                    Spacer(Modifier.height(8.dp))
                                    Text(stringResource(R.string.msg_your_rating_1_2, "★".repeat(existing.rating), "☆".repeat(5 - existing.rating)), color = Color(0xFFD97706), fontWeight = FontWeight.SemiBold)
                                    existing.comment?.let { Text(it, fontSize = 13.sp, color = BuzzSecondary) }
                                } else {
                                    Spacer(Modifier.height(8.dp))
                                    Row(horizontalArrangement = Arrangement.spacedBy(Buzz.tight)) {
                                        for (star in 1..5) {
                                            Box(
                                                modifier = Modifier
                                                    .clip(Buzz.pill)
                                                    .clickable { reviewRating = star }
                                                    .padding(6.dp),
                                            ) {
                                                Text(
                                                    if (star <= reviewRating) "★" else "☆",
                                                    fontSize = 28.sp,
                                                    color = if (star <= reviewRating) BrandGold else Color(0xFFD8CDBB),
                                                )
                                            }
                                        }
                                    }
                                    Spacer(Modifier.height(8.dp))
                                    OutlinedTextField(
                                        value = reviewComment,
                                        onValueChange = { reviewComment = it },
                                        placeholder = { Text(stringResource(R.string.msg_comment_optional), color = Color(0xFF9A909D)) },
                                        singleLine = false,
                                        minLines = 2,
                                        shape = RoundedCornerShape(14.dp),
                                        modifier = Modifier.fillMaxWidth().bringFocusedIntoView(),
                                    )
                                    Spacer(Modifier.height(12.dp))
                                    Button(
                                        enabled = !reviewBusy,
                                        colors = ButtonDefaults.buttonColors(containerColor = Maroon),
                                        shape = Buzz.pill,
                                        onClick = {
                                            reviewBusy = true
                                            scope.launch {
                                                try {
                                                    ApiClient.submitReview(orderId, reviewRating, reviewComment.ifBlank { null })
                                                    info = tr(R.string.msg_thanks_for_your_review, "Thanks for your review!")
                                                    reload()
                                                } catch (e: ApiException) {
                                                    error = friendlyError(e.code)
                                                } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
                                                    error = e.message ?: tr(R.string.msg_couldn_t_submit_review, "Couldn't submit review")
                                                } finally {
                                                    reviewBusy = false
                                                }
                                            }
                                        },
                                        modifier = Modifier.fillMaxWidth().height(52.dp),
                                    ) { Text(stringResource(R.string.msg_submit_review), fontWeight = FontWeight.ExtraBold, color = Color.White) }
                                }
                            }
                        }
                    }

                    // ── Cancel order (customer, while still placed) ────────
                    if (current.status == "placed" && current.paymentStatus != "paid") {
                        if (confirmingCancel) {
                            Text(stringResource(R.string.cod_reason), fontWeight = FontWeight.Bold)
                            cancelOptions.forEach { (reason, label) ->
                                TextButton(enabled = !busy, onClick = { cancelReason = reason }) {
                                    Text((if (cancelReason == reason) "✓ " else "") + stringResource(label))
                                }
                            }
                            TextButton(enabled = !busy, onClick = { confirmingCancel = false; cancelReason = null }) {
                                Text(stringResource(R.string.cod_keep))
                            }
                        }
                        Button(
                            enabled = !busy && (!confirmingCancel || cancelReason != null),
                            colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Color(0xFFDC2626)),
                            border = BorderStroke(1.5.dp, Color(0xFFDC2626)),
                            shape = Buzz.pill,
                            onClick = {
                                if (!confirmingCancel) {
                                    confirmingCancel = true
                                } else {
                                    busy = true
                                    scope.launch {
                                        try {
                                            // Apply the cancel response in place
                                            // (immediate badge/timeline update);
                                            // noteLocalUpdate discards any poll
                                            // fetch that started before it.
                                            val cancelled = ApiClient.cancelOrder(current.id, cancelReason)
                                            syncGate.noteLocalUpdate()
                                            order = cancelled
                                            confirmingCancel = false
                                        } catch (e: ApiException) {
                                            error = friendlyError(e.code)
                                            confirmingCancel = false
                                        } catch (e: kotlinx.coroutines.CancellationException) {
                                            throw e
                                        } catch (e: Exception) {
                                            error = e.message ?: tr(R.string.msg_couldn_t_cancel_order, "Couldn't cancel order")
                                            confirmingCancel = false
                                        } finally {
                                            busy = false
                                        }
                                    }
                                }
                            },
                            modifier = Modifier.fillMaxWidth().height(52.dp),
                        ) {
                            Text(
                                if (confirmingCancel) tr(R.string.msg_tap_again_to_confirm_cancel, "Tap again to confirm cancel") else tr(R.string.msg_cancel_order, "Cancel order"),
                                fontWeight = FontWeight.Bold,
                                color = Color(0xFFDC2626),
                            )
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                }
            }
        }
    }
    reorderResult?.let { result ->
        ReorderResultDialog(
            result = result,
            onDismiss = { reorderResult = null },
            onReviewCart = {
                reorderResult = null
                onOpenCart()
            },
        )
    }
}

@Composable
private fun OrderTrackingTimeline(order: Order) {
    data class Stage(val key: String, val label: String)
    val baseStages = listOf(
        Stage("placed", stringResource(R.string.order_placed)),
        Stage("accepted", stringResource(R.string.kitchen_confirmed)),
        Stage("preparing", stringResource(R.string.kitchen_preparing)),
        Stage("ready", stringResource(R.string.ready)),
        Stage("picked_up", stringResource(R.string.picked_up)),
        Stage("on_the_way", stringResource(R.string.on_the_way)),
        Stage("delivered", stringResource(R.string.delivered)),
    )
    fun eventTime(statusKey: String): Long? =
        order.events.lastOrNull { it.status == statusKey }?.createdAt
    val riderEvent = order.events.firstOrNull {
        it.note?.contains("rider", ignoreCase = true) == true && it.note.contains("assigned", ignoreCase = true)
    }
    val cancelled = order.status == "cancelled" || order.status == "rejected"
    val currentIdx = when (order.status) {
        "placed" -> 0
        "accepted" -> 1
        "preparing" -> 2
        "ready" -> 3
        "picked_up" -> 4
        "on_the_way" -> 5
        "delivered" -> 6
        else -> baseStages.indexOfLast { eventTime(it.key) != null }
    }
    // Display rows: base stages (+ rider-assigned between ready and picked up),
    // trimmed to completed stages when cancelled, plus a terminal cancelled row.
    val rows = mutableListOf<Triple<String, Long?, String>>()
    for ((idx, stage) in baseStages.withIndex()) {
        val t = eventTime(stage.key)
        if (cancelled && t == null) continue
        val label = if (!cancelled && idx == 0 && order.status == "placed") tr(R.string.msg_order_placed_waiting_for_restaurant, "Order placed — waiting for restaurant") else stage.label
        rows.add(Triple(label, t, if (idx == currentIdx && !cancelled) "current" else if (t != null) "done" else "pending"))
        if (stage.key == "ready" && (riderEvent != null || order.status in listOf("picked_up", "on_the_way", "delivered"))) {
            rows.add(Triple(tr(R.string.msg_rider_assigned, "Rider assigned"), riderEvent?.createdAt, if (riderEvent != null) "done" else "pending"))
        }
    }
    if (cancelled) {
        val cancelEvent = order.events.lastOrNull { it.status == "cancelled" || it.status == "rejected" }
        rows.add(Triple(if (order.status == "rejected") tr(R.string.msg_rejected_by_restaurant, "Rejected by restaurant") else tr(R.string.msg_cancelled, "Cancelled"), cancelEvent?.createdAt, "cancelled"))
    }
    Column {
        rows.forEachIndexed { index, (label, time, state) ->
            val isLast = index == rows.lastIndex
            Row {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    when (state) {
                        "done" -> Box(
                            modifier = Modifier.size(26.dp).clip(CircleShape).background(Maroon),
                            contentAlignment = Alignment.Center,
                        ) { FoodBuzzIcon(FoodBuzzIcons.Check, tint = Color.White, size = 14.dp) }
                        "current" -> Box(
                            modifier = Modifier.size(26.dp).clip(CircleShape).background(BrandOrange),
                            contentAlignment = Alignment.Center,
                        ) { Box(modifier = Modifier.size(10.dp).clip(CircleShape).background(Color.White)) }
                        "cancelled" -> Box(
                            modifier = Modifier.size(26.dp).clip(CircleShape).background(Color(0xFFDC2626)),
                            contentAlignment = Alignment.Center,
                        ) { FoodBuzzIcon(FoodBuzzIcons.Close, tint = Color.White, size = 14.dp) }
                        else -> Box(
                            modifier = Modifier.size(26.dp).clip(CircleShape).background(Color.White).border(2.dp, Color(0xFFE5E0DC), CircleShape),
                            contentAlignment = Alignment.Center,
                        ) { Box(modifier = Modifier.size(8.dp).clip(CircleShape).background(Color(0xFFD8CDBB))) }
                    }
                    if (!isLast) {
                        Box(
                            modifier = Modifier
                                .width(3.dp)
                                .height(30.dp)
                                .background(if (state == "done" || state == "current") Maroon else Color(0xFFEFE3D8)),
                        )
                    }
                }
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.padding(bottom = if (isLast) 0.dp else 14.dp)) {
                    Text(
                        label,
                        fontSize = 14.5.sp,
                        fontWeight = if (state == "done" || state == "current") FontWeight.Bold else FontWeight.Normal,
                        color = when (state) {
                            "cancelled" -> Buzz.error
                            "pending" -> Color(0xFF9A909D)
                            else -> BuzzInk
                        },
                    )
                    time?.let {
                        Text(formatTime(it), fontSize = 12.5.sp, color = BuzzSecondary)
                    }
                }
            }
        }
        if (!cancelled && order.paymentMethod == "cod") {
            Spacer(Modifier.height(6.dp))
            Text(stringResource(R.string.cash), fontSize = 13.sp, color = BuzzSecondary)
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
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        colors = androidx.compose.material3.CardDefaults.cardColors(containerColor = Color.White),
        elevation = androidx.compose.material3.CardDefaults.cardElevation(defaultElevation = 1.dp),
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Text(stringResource(R.string.msg_live_tracking), fontWeight = FontWeight.ExtraBold, fontSize = 16.5.sp, color = BuzzInk)
            val t = tracking
            var nowMs by remember { mutableStateOf(System.currentTimeMillis()) }
            LaunchedEffect(t?.updatedAt) {
                while (true) {
                    nowMs = System.currentTimeMillis()
                    delay(15_000)
                }
            }
            if (t != null && t.available && t.lat != null && t.lng != null) {
                t.distanceKm?.let { Text(stringResource(R.string.msg_rider_is_about_1_km_away, it)) }
                Text(stringResource(R.string.msg_last_update_1, formatTime(t.updatedAt)), fontSize = 13.sp)
                if (t.updatedAt > 0 && nowMs - t.updatedAt > 60_000) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        stringResource(R.string.msg_location_hasn_t_updated_for_a_while_showing_the_ride),
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = Color(0xFFB45309),
                    )
                }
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
                }) { Text(stringResource(R.string.msg_view_rider_on_map)) }
            } else {
                Text(
                    when (t?.status) {
                        "delivered" -> tr(R.string.msg_delivered_48, "Delivered ✓")
                        "on_the_way" -> tr(R.string.msg_connecting_to_the_rider_s_gps, "Connecting to the rider's GPS…")
                        else -> tr(R.string.msg_rider_will_appear_here_once_delivery_starts, "Rider will appear here once delivery starts.")
                    },
                    fontSize = 14.sp,
                    color = BuzzSecondary,
                )
            }
        }
    }
}


private fun paymentPillLabel(status: String): String = when (status) {
    "paid" -> tr(R.string.msg_paid, "Paid")
    "cod_due" -> tr(R.string.msg_cod_due, "COD due")
    "unpaid" -> tr(R.string.msg_unpaid, "Unpaid")
    "pending_verification" -> tr(R.string.msg_verifying, "Verifying")
    "refunded" -> tr(R.string.msg_refunded, "Refunded")
    "partially_refunded" -> tr(R.string.msg_partly_refunded, "Partly refunded")
    else -> status.replace('_', ' ').replaceFirstChar { it.uppercase() }
}


/** Multi-store progress: per-vendor pickup/delivery status for a parent order. */
/**
 * Database id to send to POST /v1/orders/:id/reorder: the parent bundle id
 * for sub-orders (and parent pseudo-orders, whose parentOrderId is their
 * own id), else the order's own id. Defensive against blank/"null"/
 * "undefined" artifacts from JSON parsing. Never the display order code.
 */
internal fun reorderTargetId(order: com.foodbuzz.data.Order): String {
    val parent = order.parentOrderId?.trim()?.takeIf {
        it.isNotBlank() && !it.equals("null", ignoreCase = true) && !it.equals("undefined", ignoreCase = true)
    }
    return parent ?: order.id
}

internal fun reorderReasonLabel(reason: String): String = when (reason) {
    "product_deleted" -> tr(R.string.msg_no_longer_available, "no longer available")
    "product_unavailable" -> tr(R.string.msg_currently_unavailable, "currently unavailable")
    "restaurant_inactive" -> tr(R.string.msg_restaurant_unavailable, "restaurant unavailable")
    "restaurant_closed" -> tr(R.string.msg_temporarily_closed, "temporarily closed")
    "out_of_stock" -> tr(R.string.msg_out_of_stock_1380, "out of stock")
    "modifier_unavailable" -> tr(R.string.msg_options_no_longer_available, "options no longer available")
    "qty_limit" -> tr(R.string.msg_quantity_limit_reached, "quantity limit reached")
    else -> tr(R.string.msg_currently_unavailable, "currently unavailable")
}

internal fun reorderAddedLine(item: com.foodbuzz.data.ReorderAddedItem): String {
    val priceNote = if (item.currentUnitPricePoisha != item.previousUnitPricePoisha) {
        tr(R.string.msg_was_1_u2192_now_2, " (was %1\$s \u2192 now %2\$s)", formatTaka(item.previousUnitPricePoisha), formatTaka(item.currentUnitPricePoisha))
    } else {
        ""
    }
    val qtyNote = if (item.qty < item.requestedQty) tr(R.string.msg_only_1_of_2_available, " (only %1\$s of %2\$s available)", item.qty, item.requestedQty) else ""
    return "${item.name} \u00d7 ${item.qty}$priceNote$qtyNote"
}

internal fun reorderSkippedLine(item: com.foodbuzz.data.ReorderSkippedItem): String =
    "${item.name} \u2014 ${reorderReasonLabel(item.reason)}"

@Composable
private fun BuyAgainButton(busy: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(Buzz.pill)
            .background(Maroon)
            .clickable(enabled = !busy, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (busy) {
                CircularProgressIndicator(modifier = Modifier.size(14.dp), color = Color.White, strokeWidth = 2.dp)
                Spacer(Modifier.width(7.dp))
                Text(stringResource(R.string.msg_adding_u2026), fontSize = 13.sp, fontWeight = FontWeight.Bold, color = Color.White)
            } else {
                FoodBuzzIcon(FoodBuzzIcons.Carts, tint = Color.White, size = 15.dp)
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.reorder), fontSize = 13.sp, fontWeight = FontWeight.Bold, color = Color.White)
            }
        }
    }
}

@Composable
internal fun ReorderResultDialog(
    result: com.foodbuzz.data.ReorderResult,
    onDismiss: () -> Unit,
    onReviewCart: () -> Unit,
) {
    val hasAdded = result.added.isNotEmpty()
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                if (!hasAdded && result.skipped.isNotEmpty()) tr(R.string.msg_nothing_could_be_added, "Nothing could be added") else tr(R.string.msg_reorder_summary, "Reorder summary"),
                fontWeight = FontWeight.ExtraBold,
                color = MaroonDark,
            )
        },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                if (result.added.isEmpty() && result.skipped.isEmpty()) {
                    Text(stringResource(R.string.msg_this_order_had_no_items_to_reorder), color = BuzzSecondary, fontSize = 14.sp)
                }
                result.added.forEach { item ->
                    Text(
                        "\u2713 ${reorderAddedLine(item)}",
                        fontSize = 14.sp,
                        color = Buzz.success,
                        modifier = Modifier.padding(vertical = 2.dp),
                    )
                    if (item.restaurantName.isNotBlank()) {
                        Text(
                            stringResource(R.string.msg_from_1_1389, item.restaurantName),
                            fontSize = 12.sp,
                            color = Color(0xFF9A909D),
                            modifier = Modifier.padding(bottom = 4.dp),
                        )
                    }
                }
                if (result.skipped.isNotEmpty()) {
                    if (result.added.isNotEmpty()) Spacer(Modifier.height(8.dp))
                    result.skipped.forEach { item ->
                        Text(
                            stringResource(R.string.msg_u2014_skipped_1, reorderSkippedLine(item)),
                            fontSize = 13.5.sp,
                            color = BuzzSecondary,
                            modifier = Modifier.padding(vertical = 2.dp),
                        )
                    }
                }
                if (summaryNote(result).isNotBlank()) {
                    Spacer(Modifier.height(8.dp))
                    Text(summaryNote(result), fontSize = 12.5.sp, color = Color(0xFF9A909D))
                }
            }
        },
        confirmButton = {
            if (hasAdded) {
                androidx.compose.material3.TextButton(onClick = onReviewCart) {
                    Text(stringResource(R.string.msg_review_cart), fontWeight = FontWeight.Bold, color = Maroon)
                }
            }
        },
        dismissButton = {
            androidx.compose.material3.TextButton(onClick = onDismiss) {
                Text(if (hasAdded) tr(R.string.msg_done, "Done") else tr(R.string.msg_close, "Close"), fontWeight = FontWeight.Bold, color = Maroon)
            }
        },
    )
}

private fun summaryNote(result: com.foodbuzz.data.ReorderResult): String =
    if (result.added.isNotEmpty()) tr(R.string.msg_prices_updated_to_current_menu_prices_checkout_confi, "Prices updated to current menu prices. Checkout confirms final totals.") else ""

@Composable
fun ParentProgressCard(parentOrderId: String, isActive: Boolean = true) {
    var bundle by remember(parentOrderId) { mutableStateOf<com.foodbuzz.data.ParentBundle?>(null) }
    val lifecycleOwner = LocalLifecycleOwner.current
    val gate = remember(parentOrderId) { OrderSyncGate() }
    // Multi-store sub-statuses poll on the same 10s cadence as the parent
    // order status, only while visible + RESUMED and non-terminal.
    LaunchedEffect(parentOrderId, isActive) {
        if (!isActive) return@LaunchedEffect
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            suspend fun fetchOnce() {
                val token = gate.tryBegin(supersede = true) ?: return
                try {
                    val fresh = ApiClient.fetchParentBundle(parentOrderId)
                    if (gate.isCurrent(token)) bundle = fresh
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // Keep showing the last loaded bundle (if any).
                } finally {
                    gate.finish(token)
                }
            }
            fetchOnce()
            while (bundle?.parent?.status == null || isPollableOrderStatus(bundle?.parent?.status)) {
                delay(ORDER_STATUS_POLL_MS)
                fetchOnce()
            }
        }
    }
    val current = bundle ?: return
    ParentProgressContent(current)
}

/** Pure rendering of the multi-store progress card (screenshot-testable). */
@Composable
internal fun ParentProgressContent(current: com.foodbuzz.data.ParentBundle) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        colors = androidx.compose.material3.CardDefaults.cardColors(containerColor = Color.White),
        elevation = androidx.compose.material3.CardDefaults.cardElevation(defaultElevation = 1.dp),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(stringResource(R.string.msg_multi_store_delivery), fontSize = 16.sp, fontWeight = FontWeight.ExtraBold, color = BuzzInk)
            Spacer(Modifier.height(4.dp))
            Text(
                stringResource(R.string.msg_one_rider_collects_from_every_store_below_then_deliv),
                fontSize = 12.5.sp,
                color = BuzzSecondary,
                lineHeight = 17.sp,
            )
            Spacer(Modifier.height(12.dp))
            current.parent.subs.forEachIndexed { index, sub ->
                if (index > 0) {
                    Spacer(Modifier.height(8.dp))
                    Box(modifier = Modifier.fillMaxWidth().height(1.dp).background(Color(0xFFF3E9DC)))
                    Spacer(Modifier.height(8.dp))
                }
                Row(verticalAlignment = Alignment.Top) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(sub.businessName, fontSize = 14.5.sp, fontWeight = FontWeight.Bold, color = BuzzInk)
                        sub.pickupAddress?.let {
                            Text(it, fontSize = 12.5.sp, color = BuzzSecondary)
                        }
                        sub.items.forEach { item ->
                            Text("${item.qty} × ${item.name}", fontSize = 13.sp, color = Color(0xFF4A4450))
                        }
                    }
                    Spacer(Modifier.width(10.dp))
                    Column(horizontalAlignment = Alignment.End) {
                        StatusPill(orderStatusLabel(sub.status), sub.status)
                        Spacer(Modifier.height(4.dp))
                        Text(formatTaka(sub.subtotalPoisha), fontSize = 13.5.sp, fontWeight = FontWeight.Bold, color = BuzzInk)
                    }
                }
            }
        }
    }
}

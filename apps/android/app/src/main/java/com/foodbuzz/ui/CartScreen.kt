package com.foodbuzz.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.ui.layout.ContentScale
import coil.compose.AsyncImage
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.AlertDialog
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.foodbuzz.data.ApiClient
import com.foodbuzz.data.ApiException
import com.foodbuzz.data.CartState
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

@Composable
fun CartScreen(
    onBack: () -> Unit,
    onBrowseRestaurants: () -> Unit,
    onCheckout: () -> Unit,
    onOpenOrders: (() -> Unit)? = null,
    onOpenAccount: (() -> Unit)? = null,
    onOpenRestaurant: ((String, String) -> Unit)? = null,
    isActive: Boolean = true,
    onCartCountChanged: (Int) -> Unit = {},
) {
    var cart by remember { mutableStateOf<CartState?>(null) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var promoInput by remember { mutableStateOf("") }
    var noteEditingItemId by remember { mutableStateOf<String?>(null) }
    var noteDraft by remember { mutableStateOf("") }
    var deliverTo by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    // Optimistic quantity sync: taps render instantly (quantity, line
    // total, subtotal, badge) and coalesce into one debounced PATCH per
    // item; server responses reconcile through onConfirmed. Promo/note
    // operations flush pending quantities first, then reconcile wholesale.
    val sync = remember(scope) {
        lateinit var self: CartQuantitySync
        self = CartQuantitySync(
            scope = scope,
            patchQty = { id, q -> ApiClient.patchCartItem(id, q) },
            addQty = { menuItemId, delta -> ApiClient.addToCart(menuItemId, delta, null, emptyList()) },
            onConfirmed = { server ->
                cart = server
                onCartCountChanged(server.itemCount)
            },
            onError = { e ->
                error = if (e is ApiException) friendlyError(e.code) else e.message ?: "Couldn't update cart"
                scope.launch {
                    runCatching { ApiClient.fetchCart() }.onSuccess { fresh ->
                        cart = fresh
                        self.reconcile(fresh)
                        onCartCountChanged(fresh.itemCount)
                    }
                }
            },
        )
        self
    }

    // Badge follows the displayed (optimistic) count immediately.
    val badgeCount = cart?.let { c -> c.items.sumOf { sync.optimisticQty[it.id] ?: it.qty } }
    LaunchedEffect(badgeCount) { badgeCount?.let(onCartCountChanged) }

    fun reload() {
        scope.launch {
            // Keep existing content visible during refreshes: only enter the
            // blocking loader when there is nothing to show yet. A soft 12s
            // timeout guarantees the loader can never spin indefinitely.
            val keepContent = cart != null
            if (!keepContent) loading = true
            error = null
            try {
                val loaded = withTimeoutOrNull(12_000) {
                    coroutineScope {
                        val cartD = async { ApiClient.fetchCart() }
                        val addrD = async { runCatching { ApiClient.fetchAddresses().firstOrNull() } }
                        val newCart = cartD.await()
                        addrD.await().onSuccess { first ->
                            deliverTo = first?.area?.takeIf { it.isNotBlank() } ?: first?.addressText?.take(42)
                        }
                        newCart
                    }
                }
                if (loaded == null) {
                    error = "Cart is taking too long to load. Check your connection and retry."
                } else {
                    cart = loaded
                    sync.reconcile(loaded)
                }
            } catch (e: ApiException) {
                error = friendlyError(e.code)
            } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
                error = e.message ?: "Couldn't load cart"
            } finally {
                loading = false
            }
        }
    }

    fun runBusy(block: suspend () -> CartState) {
        scope.launch {
            busy = true
            error = null
            try {
                // Settle pending optimistic quantities first so the
                // wholesale response cannot silently drop a queued tap.
                runCatching { sync.flush() }
                val result = block()
                cart = result
                sync.reconcile(result)
            } catch (e: ApiException) {
                error = friendlyError(e.code)
            } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
                error = e.message ?: "Something went wrong"
            } finally {
                busy = false
            }
        }
    }

    // Load on first entry and refresh (without blanking content) whenever
    // the preserved Cart becomes active again.
    LaunchedEffect(isActive) {
        if (isActive) reload()
    }

    val listState = rememberLazyListState()
    val headerCollapse = rememberHeaderCollapseProgress(listState)

    Column(modifier = Modifier.fillMaxSize().background(CreamBg)) {
        FoodBuzzAppHeader(
            title = "Your Cart",
            titleIcon = FoodBuzzIcons.Carts,
            onBellClick = onOpenOrders,
            onAvatarClick = onOpenAccount,
            collapseProgress = headerCollapse,
        )
        Column(modifier = Modifier.weight(1f).fillMaxSize().padding(16.dp)) {
        Spacer(Modifier.height(2.dp))
        ErrorText(error)
        Spacer(Modifier.height(4.dp))

        val current = cart?.withOptimisticQtys(sync.optimisticQty)
        when {
            loading -> Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) { BrandLoader() }
            current == null && error != null -> {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(top = 48.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        "Couldn't load your cart",
                        fontSize = 16.sp,
                        fontWeight = FontWeight.ExtraBold,
                        color = Color(0xFF390014),
                    )
                    Spacer(Modifier.height(6.dp))
                    TextButton(onClick = { reload() }) {
                        Text("Retry", fontWeight = FontWeight.Bold, color = Maroon)
                    }
                }
            }
            current == null || current.items.isEmpty() -> {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(top = 48.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    androidx.compose.foundation.layout.Box(
                        modifier = Modifier
                            .size(110.dp)
                            .clip(CircleShape)
                            .background(Color(0xFFF8EFD9)),
                        contentAlignment = Alignment.Center,
                    ) {
                        FoodBuzzIcon(FoodBuzzIcons.Grocery, tint = Maroon, size = 54.dp)
                    }
                    Spacer(Modifier.height(18.dp))
                    Text("Hungry?", fontSize = 24.sp, fontWeight = FontWeight.ExtraBold)
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "You haven’t added anything to your cart!",
                        fontSize = 14.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(18.dp))
                    Button(
                        onClick = onBrowseRestaurants,
                        colors = ButtonDefaults.buttonColors(containerColor = Maroon),
                        shape = RoundedCornerShape(999.dp),
                        modifier = Modifier.height(50.dp),
                    ) { Text("Browse restaurants", fontWeight = FontWeight.Bold, color = Color.White) }
                }
            }
            else -> {
                current.restaurantName?.let { restaurantName ->
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(enabled = onOpenRestaurant != null && current.restaurantId != null) {
                                val rid = current.restaurantId
                                if (rid != null) onOpenRestaurant?.invoke(rid, restaurantName)
                            },
                        shape = RoundedCornerShape(20.dp),
                        colors = CardDefaults.cardColors(containerColor = Color.White),
                        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
                    ) {
                        Column(modifier = Modifier.padding(14.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Box(
                                    modifier = Modifier.size(40.dp).clip(RoundedCornerShape(12.dp)).background(Color(0xFFFFF3D9)),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    FoodBuzzIcon(FoodBuzzIcons.Store, tint = Maroon, size = 21.dp)
                                    val logoModel = com.foodbuzz.data.ApiClient.absoluteImageUrl(
                                        current.restaurantLogoImageId?.let { "/v1/partner/images/$it" } ?: current.restaurantImageUrl,
                                    )
                                    if (!logoModel.isNullOrBlank()) {
                                        AsyncImage(
                                            model = logoModel,
                                            contentDescription = restaurantName,
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier.fillMaxSize().clip(RoundedCornerShape(12.dp)),
                                        )
                                    }
                                }
                                Spacer(Modifier.width(11.dp))
                                Text(
                                    "From $restaurantName",
                                    fontWeight = FontWeight.ExtraBold,
                                    fontSize = 16.5.sp,
                                    color = Color(0xFF24132F),
                                    modifier = Modifier.weight(1f),
                                )
                                if (onOpenRestaurant != null && current.restaurantId != null) {
                                    Text("›", fontSize = 26.sp, color = Color(0xFF780020))
                                }
                            }
                            deliverTo?.let {
                                Spacer(Modifier.height(10.dp))
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    FoodBuzzIcon(FoodBuzzIcons.Pin, tint = Maroon, size = 17.dp)
                                    Spacer(Modifier.width(8.dp))
                                    Text(
                                        "Deliver to: $it",
                                        fontSize = 13.5.sp,
                                        color = Color(0xFF756B78),
                                    )
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                }
                LazyColumn(state = listState, verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.weight(1f)) {
                    if (current.businesses.size > 1) {
                        current.businesses.forEach { biz ->
                            item(key = "biz-${biz.restaurantId}") { CartBusinessHeader(biz) }
                            items(biz.items, key = { it.id }) { item ->
                                CartItemCard(
                                    item = item,
                                    syncPending = sync.optimisticQty.containsKey(item.id),
                                    onAddNote = {
                                        noteEditingItemId = item.id
                                        noteDraft = item.note?.takeIf { it.isNotBlank() && !it.equals("null", ignoreCase = true) } ?: ""
                                    },
                                    onMinus = { error = null; sync.tap(item.id, item.qty, -1) },
                                    onPlus = { error = null; sync.tap(item.id, item.qty, 1) },
                                    onRemove = { error = null; sync.setQty(item.id, 0) },
                                )
                            }
                        }
                    } else {
                        items(current.items, key = { it.id }) { item ->
                            CartItemCard(
                                item = item,
                                syncPending = sync.optimisticQty.containsKey(item.id),
                                onAddNote = {
                                    noteEditingItemId = item.id
                                    noteDraft = item.note?.takeIf { it.isNotBlank() && !it.equals("null", ignoreCase = true) } ?: ""
                                },
                                onMinus = { error = null; sync.tap(item.id, item.qty, -1) },
                                onPlus = { error = null; sync.tap(item.id, item.qty, 1) },
                                onRemove = { error = null; sync.setQty(item.id, 0) },
                            )
                        }
                    }
                }

                Spacer(Modifier.height(8.dp))
                if (current.promoCode != null) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(Color(0xFFFFF3D9))
                            .padding(horizontal = 14.dp, vertical = 6.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                            FoodBuzzIcon(FoodBuzzIcons.Ticket, tint = Color(0xFF390014), size = 17.dp)
                            Spacer(Modifier.width(8.dp))
                            Text("Promo: ${current.promoCode}", fontWeight = FontWeight.Bold, color = Color(0xFF390014))
                        }
                        TextButton(enabled = !busy, onClick = { runBusy { ApiClient.removePromo() } }) {
                            Text("Remove", color = Color(0xFFDC2626), fontWeight = FontWeight.Bold)
                        }
                    }
                } else {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(
                            value = promoInput,
                            onValueChange = { promoInput = it },
                            placeholder = { Text("Promo code", color = Color(0xFF9A909D)) },
                            leadingIcon = { FoodBuzzIcon(FoodBuzzIcons.Tag, tint = BrandOrange, size = 18.dp) },
                            singleLine = true,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.weight(1f).bringFocusedIntoView(),
                        )
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(if (busy || promoInput.isBlank()) Color(0xFFF6E8E0) else Color(0xFFFDECEC))
                                .clickable(enabled = !busy && promoInput.isNotBlank()) {
                                    runBusy { ApiClient.applyPromo(promoInput.trim()) }
                                }
                                .padding(horizontal = 20.dp, vertical = 13.dp),
                        ) {
                            Text(
                                "Apply",
                                fontSize = 14.sp,
                                fontWeight = FontWeight.ExtraBold,
                                color = if (busy || promoInput.isBlank()) Color(0xFFB8AB9E) else Color(0xFF780020),
                            )
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Subtotal", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Color(0xFF24132F))
                    Text(formatTaka(current.subtotalPoisha), fontSize = 16.sp, fontWeight = FontWeight.ExtraBold, color = Color(0xFF24132F))
                }
                if (current.discountPoisha > 0) {
                    Spacer(Modifier.height(4.dp))
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("Discount", fontSize = 14.sp, color = Color(0xFF756B78))
                        Text("-${formatTaka(current.discountPoisha)}", fontWeight = FontWeight.Bold, color = Color(0xFF15803D))
                    }
                }
                Spacer(Modifier.height(6.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    FoodBuzzIcon(FoodBuzzIcons.Info, tint = Color(0xFF756B78), size = 15.dp)
                    Spacer(Modifier.width(5.dp))
                    Text("Delivery fee is calculated at checkout by distance.", fontSize = 12.5.sp, color = Color(0xFF756B78))
                }
                Spacer(Modifier.height(14.dp))
                Button(
                    onClick = {
                        // Settle queued quantity writes first; checkout
                        // revalidates server-side regardless.
                        scope.launch {
                            runCatching { sync.flush() }
                            onCheckout()
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = Maroon),
                    shape = RoundedCornerShape(999.dp),
                    modifier = Modifier.fillMaxWidth().height(54.dp),
                    enabled = !busy,
                ) { Text("Proceed to Checkout", fontWeight = FontWeight.Bold, fontSize = 15.sp, color = Color.White) }
            }
        }
        }
    }
    noteEditingItemId?.let { editingId ->
        val editingItem = cart?.items?.firstOrNull { it.id == editingId }
        AlertDialog(
            onDismissRequest = { noteEditingItemId = null },
            title = { Text("Item note") },
            text = {
                Column {
                    editingItem?.let { Text(it.name, fontWeight = FontWeight.Bold, fontSize = 14.sp) }
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = noteDraft,
                        onValueChange = { if (it.length <= 200) noteDraft = it },
                        label = { Text("Special instructions (${noteDraft.length}/200)") },
                        placeholder = { Text("Less spicy, no onion, extra sauce…") },
                        minLines = 3,
                        modifier = Modifier.fillMaxWidth().bringFocusedIntoView(),
                    )
                }
            },
            confirmButton = {
                TextButton(
                    enabled = !busy,
                    onClick = {
                        val targetId = editingId
                        val toSave = noteDraft.trim().ifBlank { null }
                        noteEditingItemId = null
                        runBusy { ApiClient.patchCartItemNote(targetId, toSave) }
                    },
                ) { Text("Save", fontWeight = FontWeight.ExtraBold, color = Maroon) }
            },
            dismissButton = {
                Row {
                    if (!editingItem?.note.isNullOrBlank()) {
                        TextButton(
                            enabled = !busy,
                            onClick = {
                                val targetId = editingId
                                noteEditingItemId = null
                                runBusy { ApiClient.patchCartItemNote(targetId, null) }
                            },
                        ) { Text("Clear note", color = Color(0xFFB4232E)) }
                    }
                    TextButton(onClick = { noteEditingItemId = null }) { Text("Cancel") }
                }
            },
        )
    }
}


@Composable
private fun StepperButton(label: String, enabled: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .size(34.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(Color(0xFFFBF3E9))
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            fontSize = 16.sp,
            fontWeight = FontWeight.Bold,
            color = if (enabled) Maroon else Color(0xFFB8AB9E),
        )
    }

}


@Composable
internal fun CartBusinessHeader(biz: com.foodbuzz.data.CartBusiness) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = Color(0xFFFFF3D9)),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
    ) {
        Row(modifier = Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier.size(40.dp).clip(RoundedCornerShape(12.dp)).background(Color.White),
                contentAlignment = Alignment.Center,
            ) {
                FoodBuzzIcon(
                    if (biz.businessType == "grocery") FoodBuzzIcons.Grocery else FoodBuzzIcons.Store,
                    tint = Maroon,
                    size = 22.dp,
                )
            }
            Spacer(Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(biz.name, fontSize = 15.sp, fontWeight = FontWeight.ExtraBold, color = Color(0xFF24152A), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    if (biz.businessType == "grocery") "Grocery Shop" else "Restaurant",
                    fontSize = 12.sp,
                    color = Color(0xFF756B78),
                )
            }
            Text(formatTaka(biz.subtotalPoisha), fontSize = 15.sp, fontWeight = FontWeight.ExtraBold, color = Maroon)
        }
    }
}

@Composable
private fun CartItemCard(
    item: com.foodbuzz.data.CartItem,
    syncPending: Boolean,
    onAddNote: () -> Unit,
    onMinus: () -> Unit,
    onPlus: () -> Unit,
    onRemove: () -> Unit,
) {
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(20.dp),
                            colors = CardDefaults.cardColors(containerColor = Color.White),
                            elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
                        ) {
                            Row(modifier = Modifier.fillMaxWidth().padding(12.dp)) {
                                Box(
                                    modifier = Modifier
                                        .size(84.dp)
                                        .clip(RoundedCornerShape(16.dp))
                                        .background(Color(0xFFF8EFD9)),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    FoodBuzzIcon(dishIconRes(item.name), contentDescription = null, tint = Maroon, size = 42.dp)
                                    if (!item.imageUrl.isNullOrBlank()) {
                                        AsyncImage(
                                            model = com.foodbuzz.data.ApiClient.absoluteImageUrl(item.imageUrl),
                                            contentDescription = item.name,
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier.fillMaxSize().clip(RoundedCornerShape(16.dp)),
                                        )
                                    }
                                }
                                Spacer(Modifier.width(12.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Row(verticalAlignment = Alignment.Top) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                item.name,
                                                fontWeight = FontWeight.Bold,
                                                fontSize = 15.5.sp,
                                                lineHeight = 19.sp,
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                            if (item.modifiers.isNotEmpty()) {
                                                Text(
                                                    item.modifiers.joinToString(", ") { m ->
                                                        m.name + if (m.priceDeltaPoisha != 0) " (+${formatTaka(m.priceDeltaPoisha)})" else ""
                                                    },
                                                    fontSize = 12.sp,
                                                    color = Color(0xFF756B78),
                                                )
                                            }
                                            val validNote = item.note?.takeIf { it.isNotBlank() && !it.equals("null", ignoreCase = true) }
                                            validNote?.let {
                                                Text("Note: $it", fontSize = 12.5.sp, color = Color(0xFF756B78))
                                            }
                                            TextButton(
                                                onClick = onAddNote,
                                                contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp),
                                            ) {
                                                Text(
                                                    if (validNote != null) "Edit note" else "Add note",
                                                    fontSize = 12.5.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    color = Maroon,
                                                )
                                            }
                                        }
                                        Spacer(Modifier.width(8.dp))
                                        Text(formatTaka(item.lineTotalPoisha), fontWeight = FontWeight.ExtraBold, fontSize = 16.sp, color = Color(0xFF24132F))
                                    }
                                    Spacer(Modifier.height(10.dp))
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        StepperButton("−", enabled = true) { onMinus() }
                                        Text("${item.qty}", fontWeight = FontWeight.Bold, fontSize = 15.sp, modifier = Modifier.padding(horizontal = 12.dp))
                                        StepperButton("+", enabled = item.qty < CART_MAX_QTY) { onPlus() }
                                        Spacer(Modifier.weight(1f))
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            modifier = Modifier.clickable { onRemove() }.padding(6.dp),
                                        ) {
                                            FoodBuzzIcon(FoodBuzzIcons.Trash, tint = Color(0xFFDC2626), size = 16.dp)
                                            Spacer(Modifier.width(4.dp))
                                            Text("Remove", fontSize = 13.5.sp, fontWeight = FontWeight.Bold, color = Color(0xFFDC2626))
                                        }
                                    }
                                }
                            }
                        }
}

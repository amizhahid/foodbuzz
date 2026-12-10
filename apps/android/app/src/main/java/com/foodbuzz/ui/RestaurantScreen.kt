package com.foodbuzz.ui

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.layout.ContentScale
import coil.compose.AsyncImage
import android.content.Intent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.background
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.foodbuzz.data.ApiClient
import com.foodbuzz.data.ApiException
import com.foodbuzz.data.MenuData
import com.foodbuzz.data.MenuItem
import com.foodbuzz.data.ReviewsData
import kotlinx.coroutines.launch

private data class PendingAdd(
    val menuItemId: String,
    val qty: Int,
    val note: String?,
    val optionIds: List<String>,
)

@Composable
fun RestaurantScreen(
    restaurantId: String,
    onBack: () -> Unit,
    onOpenCart: () -> Unit,
) {
    var menu by remember { mutableStateOf<MenuData?>(null) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var cartCount by remember { mutableStateOf(0) }
    var cartSubtotal by remember { mutableStateOf(0) }
    var isFavourite by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()
    val context = LocalContext.current
    var reviewsData by remember { mutableStateOf<ReviewsData?>(null) }
    var status by remember { mutableStateOf<String?>(null) }
    var selectedItem by remember { mutableStateOf<MenuItem?>(null) }
    var pendingAdd by remember { mutableStateOf<PendingAdd?>(null) }
    val scope = rememberCoroutineScope()

    suspend fun performAdd(pending: PendingAdd) {
        try {
            val cart = ApiClient.addToCart(pending.menuItemId, pending.qty, pending.note, pending.optionIds)
            cartCount = cart.itemCount
            cartSubtotal = cart.subtotalPoisha
            status = "Added to cart"
            pendingAdd = null
        } catch (e: ApiException) {
            if (e.code == "cart_has_other_restaurant") {
                pendingAdd = pending
            } else {
                error = friendlyError(e.code)
            }
        } catch (e: Exception) {
            error = e.message ?: "Couldn't add item"
        }
    }

    fun addItem(item: MenuItem, qty: Int, note: String?, optionIds: List<String>) {
        val pending = PendingAdd(item.id, qty, note, optionIds)
        scope.launch { performAdd(pending) }
    }

    fun toggleFavourite() {
        scope.launch {
            try {
                if (isFavourite) {
                    ApiClient.removeFavourite(restaurantId)
                    isFavourite = false
                } else {
                    ApiClient.addFavourite(restaurantId)
                    isFavourite = true
                }
            } catch (e: ApiException) {
                error = friendlyError(e.code)
            } catch (e: Exception) {
                error = e.message ?: "Couldn't update favourite"
            }
        }
    }

    LaunchedEffect(Unit) {
        try {
            menu = ApiClient.fetchMenu(restaurantId)
            runCatching { reviewsData = ApiClient.fetchRestaurantReviews(restaurantId) }
        } catch (e: ApiException) {
            error = friendlyError(e.code)
        } catch (e: Exception) {
            error = e.message ?: "Couldn't load menu"
        } finally {
            loading = false
        }
        runCatching {
            val cart = ApiClient.fetchCart()
            cartCount = cart.itemCount
            cartSubtotal = cart.subtotalPoisha
            isFavourite = ApiClient.fetchFavourites().any { it.id == restaurantId }
        }
    }

    Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
        menu?.restaurant?.imageUrl?.let { url ->
            AsyncImage(
                model = url,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxWidth().height(170.dp).clip(RoundedCornerShape(24.dp)),
            )
            Spacer(Modifier.height(12.dp))
        }
        androidx.compose.foundation.layout.Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(androidx.compose.foundation.shape.RoundedCornerShape(24.dp))
                .background(Brush.verticalGradient(listOf(PandaPink, PandaPinkDark)))
                .padding(16.dp),
        ) {
            Column {
                Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = onBack) { Text("← Back", color = androidx.compose.ui.graphics.Color.White) }
                    Spacer(Modifier.weight(1f))
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(androidx.compose.foundation.shape.CircleShape)
                            .background(androidx.compose.ui.graphics.Color.White)
                            .clickable { toggleFavourite() },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            if (isFavourite) "♥" else "♡",
                            fontSize = 19.sp,
                            color = PandaPink,
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(androidx.compose.foundation.shape.CircleShape)
                            .background(androidx.compose.ui.graphics.Color.White)
                            .clickable {
                                val shareIntent = Intent(Intent.ACTION_SEND)
                                    .setType("text/plain")
                                    .putExtra(
                                        Intent.EXTRA_TEXT,
                                        "Check out ${menu?.restaurant?.name ?: "this restaurant"} on FoodBuzz!",
                                    )
                                runCatching {
                                    context.startActivity(Intent.createChooser(shareIntent, "Share restaurant"))
                                }
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text("↗", fontSize = 18.sp, color = PandaPink, fontWeight = FontWeight.Bold)
                    }
                    Spacer(Modifier.width(8.dp))
                    Button(
                        onClick = onOpenCart,
                        colors = androidx.compose.material3.ButtonDefaults.buttonColors(
                            containerColor = androidx.compose.ui.graphics.Color.White,
                            contentColor = PandaPink,
                        ),
                    ) { Text(if (cartCount > 0) "Cart ($cartCount)" else "Cart") }
                }
                Text(
                    menu?.restaurant?.name ?: "Restaurant",
                    fontSize = 23.sp,
                    fontWeight = FontWeight.Bold,
                    color = androidx.compose.ui.graphics.Color.White,
                )
                menu?.restaurant?.description?.let {
                    Text(it, color = androidx.compose.ui.graphics.Color.White.copy(alpha = 0.85f), fontSize = 13.5.sp)
                }
                menu?.restaurant?.let { rest ->
                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (rest.ratingCount > 0) {
                            HeaderPill("★ ${rest.ratingAvg} (${rest.ratingCount})")
                        }
                        HeaderPill("Min ${formatTaka(rest.minOrderPoisha)}")
                        HeaderPill(deliveryModeLabel(rest.deliveryMode))
                    }
                }
            }
        }
        Spacer(Modifier.height(14.dp))
        reviewsData?.let { data ->
            if (data.ratingCount > 0) {
                Text("★ ${data.ratingAvg} (${data.ratingCount} reviews)", fontWeight = FontWeight.Bold)
                for (review in data.items.take(3)) {
                    Text(
                        "★${review.rating} ${review.comment ?: ""} — ${review.customerName}",
                        fontSize = 13.sp,
                    )
                }
            }
        }
        Spacer(Modifier.height(4.dp))
        ErrorText(error)
        status?.let { Text(it) }
        Spacer(Modifier.height(8.dp))

        when {
            loading -> CircularProgressIndicator()
            menu == null -> Text("Menu unavailable.")
            else -> {
                val data = menu!!
                val sections = buildList {
                    for (category in data.categories) {
                        val items = data.items.filter { it.categoryId == category.id }
                        if (items.isNotEmpty()) add(category.name to items)
                    }
                    val knownIds = data.categories.map { it.id }.toSet()
                    val other = data.items.filter { it.categoryId == null || it.categoryId !in knownIds }
                    if (other.isNotEmpty()) add("Popular" to other)
                }
                LazyColumn(
                    state = listState,
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    item(key = "category-chips") {
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            itemsIndexed(sections, key = { _, section -> section.first }) { secIdx, (title, _) ->
                                Box(
                                    modifier = Modifier
                                        .clip(androidx.compose.foundation.shape.RoundedCornerShape(999.dp))
                                        .background(androidx.compose.ui.graphics.Color.White)
                                        .border(1.dp, androidx.compose.ui.graphics.Color(0xFFE9E0D4), androidx.compose.foundation.shape.RoundedCornerShape(999.dp))
                                        .clickable {
                                            var target = 1
                                            for (i in 0 until secIdx) {
                                                target += 1 + sections[i].second.size
                                            }
                                            scope.launch { listState.scrollToItem(target) }
                                        }
                                        .padding(horizontal = 14.dp, vertical = 8.dp),
                                ) {
                                    Text(title, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                }
                            }
                        }
                    }
                    for ((title, sectionItems) in sections) {
                        item(key = "section-$title") {
                            Text(title, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                        }
                        items(sectionItems, key = { it.id }) { item ->
                            Card(modifier = Modifier.fillMaxWidth()) {
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(56.dp)
                                            .clip(RoundedCornerShape(14.dp))
                                            .background(androidx.compose.ui.graphics.Color(0xFFF8EFD9)),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        if (item.imageUrl != null) {
                                            AsyncImage(
                                                model = item.imageUrl,
                                                contentDescription = null,
                                                contentScale = ContentScale.Crop,
                                                modifier = Modifier.fillMaxSize(),
                                            )
                                        } else {
                                            Text(dishEmoji(item.name), fontSize = 26.sp)
                                        }
                                    }
                                    Spacer(Modifier.width(12.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(item.name, fontWeight = FontWeight.Bold)
                                        Text(if (item.isVeg) "🟢 Veg" else "🔴 Non-veg", fontSize = 12.sp)
                                        item.description?.let { Text(it, fontSize = 13.sp) }
                                        if (item.modifiers.isNotEmpty()) {
                                            Text("Customisable", fontSize = 12.sp)
                                        }
                                        Text(formatTaka(item.pricePoisha), fontWeight = FontWeight.Bold)
                                    }
                                    if (item.isAvailable) {
                                        Button(onClick = {
                                            status = null
                                            error = null
                                            if (item.modifiers.isEmpty()) {
                                                addItem(item, 1, null, emptyList())
                                            } else {
                                                selectedItem = item
                                            }
                                        }, colors = androidx.compose.material3.ButtonDefaults.buttonColors(containerColor = PandaPink)) { Text("Add") }
                                    } else {
                                        Text("Unavailable")
                                    }
                                }
                            }
                        }
                    }
                    item(key = "offers") {
                        Card(modifier = Modifier.fillMaxWidth()) {
                            Column(modifier = Modifier.padding(16.dp)) {
                                Text("Offers", fontSize = 17.sp, fontWeight = FontWeight.Bold)
                                Spacer(Modifier.height(6.dp))
                                Text("🎟️ WELCOME10 — 10% off up to ${formatTaka(10000)} (min. order ${formatTaka(30000)})", fontSize = 13.5.sp)
                                Text("🚴 FREEDEL — free delivery on orders over ${formatTaka(50000)}", fontSize = 13.5.sp)
                                TextButton(onClick = onOpenCart) { Text("Apply in cart") }
                            }
                        }
                    }
                    item(key = "reviews-head") {
                        Text("Reviews", fontSize = 17.sp, fontWeight = FontWeight.Bold)
                    }
                    val revData = reviewsData
                    if (revData == null || revData.ratingCount == 0) {
                        item(key = "reviews-empty") {
                            Text("No reviews yet for this restaurant.", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    } else {
                        items(revData.items.take(10), key = { it.id }) { review ->
                            Card(modifier = Modifier.fillMaxWidth()) {
                                Column(modifier = Modifier.padding(12.dp)) {
                                    Row {
                                        Text("★${review.rating}", fontWeight = FontWeight.Bold, color = Color(0xFF23845D))
                                        Spacer(Modifier.width(8.dp))
                                        Text(review.customerName, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                    review.comment?.let { Text(it, fontSize = 13.5.sp) }
                                }
                            }
                        }
                    }
                    item(key = "info") {
                        Card(modifier = Modifier.fillMaxWidth()) {
                            Column(modifier = Modifier.padding(16.dp)) {
                                Text("Info", fontSize = 17.sp, fontWeight = FontWeight.Bold)
                                Spacer(Modifier.height(6.dp))
                                Text("Delivery: ${deliveryModeLabel(data.restaurant.deliveryMode)}", fontSize = 13.5.sp)
                                Text("Minimum order: ${formatTaka(data.restaurant.minOrderPoisha)}", fontSize = 13.5.sp)
                                if (data.restaurant.ratingCount > 0) {
                                    Text("Rating: ★ ${data.restaurant.ratingAvg} (${data.restaurant.ratingCount} reviews)", fontSize = 13.5.sp)
                                }
                                data.restaurant.description?.let { Text(it, fontSize = 13.5.sp) }
                            }
                        }
                    }
                }
            }
        }
    }

    if (cartSubtotal > 0) {
        Spacer(Modifier.height(10.dp))
        Button(
            onClick = onOpenCart,
            colors = androidx.compose.material3.ButtonDefaults.buttonColors(containerColor = PandaPink),
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.fillMaxWidth().height(54.dp),
        ) {
            Text(
                "View cart • ${formatTaka(cartSubtotal)}" + if (cartCount > 0) " • $cartCount item(s)" else "",
                fontWeight = FontWeight.Bold,
                color = androidx.compose.ui.graphics.Color(0xFF24132F),
            )
        }
    }

    selectedItem?.let { item ->
        ModifierDialog(
            item = item,
            onDismiss = { selectedItem = null },
            onConfirm = { qty, note, optionIds ->
                selectedItem = null
                addItem(item, qty, note, optionIds)
            },
        )
    }

    pendingAdd?.let { pending ->
        AlertDialog(
            onDismissRequest = { pendingAdd = null },
            title = { Text("Start a new cart?") },
            text = { Text("Your cart has items from another restaurant. Clear it and add this item instead?") },
            confirmButton = {
                TextButton(onClick = {
                    scope.launch {
                        runCatching { ApiClient.clearCart() }
                        pendingAdd = null
                        performAdd(pending)
                    }
                }) { Text("Start new cart") }
            },
            dismissButton = {
                TextButton(onClick = { pendingAdd = null }) { Text("Cancel") }
            },
        )
    }
}

@Composable
private fun ModifierDialog(
    item: MenuItem,
    onDismiss: () -> Unit,
    onConfirm: (qty: Int, note: String?, optionIds: List<String>) -> Unit,
) {
    var selected by remember(item.id) { mutableStateOf<Set<String>>(emptySet()) }
    var qty by remember(item.id) { mutableStateOf(1) }
    var note by remember(item.id) { mutableStateOf("") }

    val selectionValid = item.modifiers.all { group ->
        val count = group.options.count { it.id in selected }
        count in group.minSelect..group.maxSelect
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(item.name) },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                for (group in item.modifiers) {
                    Text(group.name, fontWeight = FontWeight.Bold)
                    if (group.minSelect > 0) Text("Required — choose ${group.minSelect} to ${group.maxSelect}", fontSize = 12.sp)
                    for (option in group.options) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(
                                checked = option.id in selected,
                                onCheckedChange = { checked ->
                                    selected = if (checked) selected + option.id else selected - option.id
                                },
                            )
                            Text(
                                option.name + if (option.priceDeltaPoisha != 0) {
                                    " (+${formatTaka(option.priceDeltaPoisha)})"
                                } else {
                                    ""
                                },
                            )
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("Qty")
                    TextButton(onClick = { if (qty > 1) qty-- }) { Text("−") }
                    Text("$qty", fontWeight = FontWeight.Bold)
                    TextButton(onClick = { if (qty < 20) qty++ }) { Text("+") }
                }
                OutlinedTextField(
                    value = note,
                    onValueChange = { note = it },
                    label = { Text("Note (optional)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (!selectionValid) {
                    Spacer(Modifier.height(8.dp))
                    Text("Please choose options within the limits shown.")
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = selectionValid,
                onClick = { onConfirm(qty, note.ifBlank { null }, selected.toList()) },
            ) { Text("Add to cart") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    )
}

private fun dishEmoji(name: String): String {
    val text = name.lowercase()
    return when {
        "biryani" in text || "kacchi" in text -> "🍛"
        "burger" in text -> "🍔"
        "pizza" in text -> "🍕"
        "salad" in text || "bowl" in text -> "🥗"
        "coffee" in text || "tea" in text -> "☕"
        "cake" in text || "dessert" in text -> "🍰"
        "fries" in text -> "🍟"
        else -> "🍽️"
    }
}

@Composable
private fun HeaderPill(text: String) {
    androidx.compose.foundation.layout.Box(
        modifier = Modifier
            .clip(androidx.compose.foundation.shape.RoundedCornerShape(999.dp))
            .background(androidx.compose.ui.graphics.Color.White.copy(alpha = 0.22f))
            .padding(horizontal = 10.dp, vertical = 5.dp),
    ) {
        Text(text, fontSize = 12.sp, fontWeight = FontWeight.Bold, color = androidx.compose.ui.graphics.Color.White)
    }
}

package com.foodbuzz.ui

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
    var reviewsData by remember { mutableStateOf<ReviewsData?>(null) }
    var status by remember { mutableStateOf<String?>(null) }
    var selectedItem by remember { mutableStateOf<MenuItem?>(null) }
    var pendingAdd by remember { mutableStateOf<PendingAdd?>(null) }
    val scope = rememberCoroutineScope()

    suspend fun performAdd(pending: PendingAdd) {
        try {
            val cart = ApiClient.addToCart(pending.menuItemId, pending.qty, pending.note, pending.optionIds)
            cartCount = cart.itemCount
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
        runCatching { cartCount = ApiClient.fetchCart().itemCount }
    }

    Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
        androidx.compose.foundation.layout.Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(androidx.compose.foundation.shape.RoundedCornerShape(24.dp))
                .background(Brush.verticalGradient(listOf(PandaPink, PandaPinkDark)))
                .padding(16.dp),
        ) {
            Column {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    TextButton(onClick = onBack) { Text("← Back", color = androidx.compose.ui.graphics.Color.White) }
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
                LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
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
                }
            }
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

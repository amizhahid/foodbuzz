package com.foodbuzz.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.foodbuzz.data.ApiClient
import com.foodbuzz.data.MenuCategory
import com.foodbuzz.data.Order
import com.foodbuzz.data.PartnerMenuItem
import com.foodbuzz.data.PartnerReports
import com.foodbuzz.data.PartnerRestaurant
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.util.Calendar
import kotlin.math.roundToInt

/** Grocery product status pill label derived from stored status + quantity. */
internal fun groceryStockStatus(item: PartnerMenuItem): String = when {
    item.isHidden -> "hidden"
    !item.isAvailable || item.stockStatus == "out_of_stock" || (item.stockQuantity != null && item.stockQuantity <= 0.0) -> "out_of_stock"
    item.stockQuantity != null && item.stockQuantity <= 10.0 -> "low_stock"
    else -> "available"
}

internal fun formatQty(q: Double): String =
    if (q == q.roundToInt().toDouble()) q.roundToInt().toString()
    else q.toString().trimEnd('0').trimEnd('.')

internal fun formatPriceWithUnit(pricePoisha: Int, unit: String?): String =
    if (unit.isNullOrBlank()) formatTaka(pricePoisha) else "${formatTaka(pricePoisha)} / $unit"

@Composable
private fun GroceryWhiteCard(content: @Composable () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = Color.White),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
    ) { content() }
}

@Composable
private fun GroceryGoldChip(iconRes: Int) {
    Box(
        modifier = Modifier.size(36.dp).clip(CircleShape).background(Color(0xFFFFF3D9)),
        contentAlignment = Alignment.Center,
    ) {
        FoodBuzzIcon(iconRes, tint = Maroon, size = 20.dp)
    }
}

@Composable
private fun GroceryStatusPill(status: String) {
    val (bg, fg, label) = when (status) {
        "available" -> Triple(Color(0xFFDCFCE7), Color(0xFF15803D), "Available")
        "low_stock" -> Triple(Color(0xFFFFF3D9), Color(0xFF92400E), "Low Stock")
        "out_of_stock" -> Triple(Color(0xFFFDECEC), Color(0xFFB4232E), "Out of Stock")
        else -> Triple(Color(0xFFF1EDE8), Color(0xFF6B6159), "Hidden")
    }
    Box(
        modifier = Modifier.clip(RoundedCornerShape(999.dp)).background(bg).padding(horizontal = 10.dp, vertical = 5.dp),
    ) {
        Text(label, fontSize = 11.5.sp, fontWeight = FontWeight.Bold, color = fg, maxLines = 1)
    }
}

// ── Screen 1: Dashboard ──────────────────────────────────────────────────────

/** Pastel reference-style stat tile (icon circle + value + two-line label). */
@Composable
private fun GroceryRefStat(
    modifier: Modifier,
    iconRes: Int,
    iconTint: Color,
    value: String,
    label: String,
    background: Color,
    iconBackground: Color,
    shortLabel: String = label,
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(18.dp))
            .background(background)
            .padding(horizontal = 8.dp, vertical = 12.dp),
    ) {
        Column {
            Box(
                modifier = Modifier.size(34.dp).clip(CircleShape).background(iconBackground),
                contentAlignment = Alignment.Center,
            ) {
                FoodBuzzIcon(iconRes, tint = iconTint, size = 19.dp)
            }
            Spacer(Modifier.height(8.dp))
            Text(value, fontSize = 19.sp, fontWeight = FontWeight.ExtraBold, color = Color(0xFF24152A), maxLines = 1, overflow = TextOverflow.Ellipsis)
            // Narrow tiles (small screens) use the single-word label so
            // nothing breaks mid-word; normal widths show the full label.
            BoxWithConstraints {
                val compact = maxWidth < 72.dp
                Text(
                    if (compact) shortLabel else label,
                    fontSize = 10.5.sp,
                    color = Color(0xFF756B78),
                    lineHeight = 13.sp,
                    maxLines = if (compact) 1 else 2,
                    softWrap = !compact,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun GroceryProfileRow(iconRes: Int, text: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        FoodBuzzIcon(iconRes, tint = BrandOrange, size = 17.dp)
        Spacer(Modifier.width(8.dp))
        Text(text, fontSize = 13.sp, color = Color.White.copy(alpha = 0.92f), maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/**
 * Grocery Shop dashboard (reference design): burgundy shop profile card
 * (photo, open toggle + status pill, delivery/commission/mode rows),
 * four pastel statistics, Active Orders / History / Refresh tabs, and the
 * grocery order list — mirroring the Restaurant Partner dashboard pattern
 * with grocery labels, icons and product rows. Presentation only: all data
 * and actions come from the caller (existing partner APIs/handlers).
 */
@Composable
fun GroceryDashboardScreen(
    shopName: String,
    shopImageUrl: String? = null,
    isOpen: Boolean = true,
    onToggleOpen: (Boolean) -> Unit = {},
    commissionPercent: Double = 0.0,
    deliveryMode: String = "both",
    ratingAvg: Double = 0.0,
    ratingCount: Int = 0,
    totalProducts: Int = 0,
    orders: List<Order> = emptyList(),
    busyId: String? = null,
    onOrderAction: (String, String) -> Unit = { _, _ -> },
    onAssignRider: (String, String, String) -> Unit = { _, _, _ -> },
    onRefresh: () -> Unit = {},
    isActive: Boolean = true,
) {
    var showHistory by remember { mutableStateOf(false) }
    val riderInputs = remember { mutableStateMapOf<String, Pair<String, String>>() }
    val trackingLinks = remember { mutableStateMapOf<String, String>() }
    val scope = rememberCoroutineScope()

    val activeOrders = orders.filter { it.status !in setOf("delivered", "cancelled", "rejected") }
    val historyOrders = orders.filter { it.status in setOf("delivered", "cancelled", "rejected") }
    val deliveredToday = remember(orders) {
        val now = Calendar.getInstance()
        orders.count { order ->
            order.status == "delivered" && Calendar.getInstance().apply { timeInMillis = order.placedAt }.let { cal ->
                cal.get(Calendar.YEAR) == now.get(Calendar.YEAR) &&
                    cal.get(Calendar.DAY_OF_YEAR) == now.get(Calendar.DAY_OF_YEAR)
            }
        }
    }
    val visibleOrders = if (showHistory) historyOrders else activeOrders

    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        // ── Shop profile card ────────────────────────────────────────
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(24.dp))
                .background(MaroonGradient)
                .padding(14.dp),
        ) {
            FoodBuzzIcon(
                FoodBuzzIcons.Grocery,
                tint = Color.White.copy(alpha = 0.16f),
                size = 96.dp,
                modifier = Modifier.align(Alignment.BottomEnd),
            )
            Row(verticalAlignment = Alignment.Top) {
                Box(
                    modifier = Modifier
                        .size(92.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(Brush.horizontalGradient(listOf(Color(0xFF7C2D12), Color(0xFF9A3412)))),
                    contentAlignment = Alignment.Center,
                ) {
                    FoodBuzzIcon(FoodBuzzIcons.Grocery, tint = Color.White, size = 44.dp)
                    if (!shopImageUrl.isNullOrBlank()) {
                        AsyncImage(
                            model = ApiClient.absoluteImageUrl(shopImageUrl),
                            contentDescription = shopName,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            shopName,
                            modifier = Modifier.weight(1f),
                            fontSize = 20.sp,
                            fontWeight = FontWeight.ExtraBold,
                            color = Color.White,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Switch(
                            checked = isOpen,
                            onCheckedChange = onToggleOpen,
                            colors = SwitchDefaults.colors(
                                checkedTrackColor = Color(0xFF22C55E),
                                checkedThumbColor = Color.White,
                                uncheckedTrackColor = Color(0xFF9A909D),
                                uncheckedThumbColor = Color.White,
                            ),
                        )
                    }
                    Spacer(Modifier.height(2.dp))
                    Text(
                        "Grocery Shop · essentials & daily goods",
                        fontSize = 12.5.sp,
                        color = Color.White.copy(alpha = 0.78f),
                    )
                    Spacer(Modifier.height(8.dp))
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(if (isOpen) Color(0xFFDCFCE7) else Color(0xFFFDECEC))
                            .padding(horizontal = 10.dp, vertical = 4.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                modifier = Modifier
                                    .size(7.dp)
                                    .clip(CircleShape)
                                    .background(if (isOpen) Color(0xFF16A34A) else Color(0xFFB4232E)),
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                if (isOpen) "Open" else "Closed",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                color = if (isOpen) Color(0xFF15803D) else Color(0xFFB4232E),
                            )
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    GroceryProfileRow(
                        FoodBuzzIcons.Scooter,
                        if (deliveryMode == "restaurant") "Delivery: Off" else "Delivery: On",
                    )
                    Spacer(Modifier.height(5.dp))
                    GroceryProfileRow(
                        FoodBuzzIcons.Percent,
                        "Commission: ${"%.1f".format(commissionPercent)}%",
                    )
                    Spacer(Modifier.height(5.dp))
                    GroceryProfileRow(
                        FoodBuzzIcons.Store,
                        when (deliveryMode) {
                            "platform" -> "FoodBuzz Delivery"
                            "restaurant" -> "Takeaway only"
                            else -> "Both (Delivery & Takeaway)"
                        },
                    )
                }
            }
        }

        // ── Statistics ───────────────────────────────────────────────
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            GroceryRefStat(
                Modifier.weight(1f), FoodBuzzIcons.Carts, Maroon,
                "${activeOrders.size}", "Active Orders",
                Color(0xFFFDECEC), Color(0xFFF8CDD2),
                shortLabel = "Active",
            )
            GroceryRefStat(
                Modifier.weight(1f), FoodBuzzIcons.Check, Color(0xFF15803D),
                "$deliveredToday", "Delivered Today",
                Color(0xFFE3F7EC), Color(0xFFBDEBCB),
                shortLabel = "Delivered",
            )
            GroceryRefStat(
                Modifier.weight(1f), FoodBuzzIcons.Package, Color(0xFFD97706),
                "$totalProducts", "Products",
                Color(0xFFFFFBEB), Color(0xFFFDE8B0),
            )
            GroceryRefStat(
                Modifier.weight(1f), FoodBuzzIcons.Star, Color(0xFF6D28D9),
                if (ratingCount > 0) "%.1f".format(ratingAvg) else "—", "Rating",
                Color(0xFFEDE9FE), Color(0xFFDDD6FE),
            )
        }

        // ── Active Orders / History / Refresh tabs ───────────────────
        // Below ~360dp the full "Active Orders (n)" label can't fit beside
        // History + Refresh, so the active tab shortens to "Active (n)".
        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        val compactTabs = maxWidth < 360.dp
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            Box(
                modifier = Modifier
                    .weight(1.15f)
                    .clip(RoundedCornerShape(999.dp))
                    .background(if (!showHistory) Maroon else Color.White)
                    .clickable { showHistory = false }
                    .padding(vertical = 12.dp),
                contentAlignment = Alignment.Center,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    FoodBuzzIcon(FoodBuzzIcons.Receipt, tint = if (!showHistory) Color.White else Color(0xFF4A4450), size = 15.dp)
                    Spacer(Modifier.width(6.dp))
                    Text(
                        if (compactTabs) "Active (${activeOrders.size})" else "Active Orders (${activeOrders.size})",
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (!showHistory) Color.White else Color(0xFF4A4450),
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }
            Box(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(999.dp))
                    .background(if (showHistory) Maroon else Color.White)
                    .clickable { showHistory = true }
                    .padding(vertical = 12.dp),
                contentAlignment = Alignment.Center,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    FoodBuzzIcon(FoodBuzzIcons.Clock, tint = if (showHistory) Color.White else Color(0xFF4A4450), size = 15.dp)
                    Spacer(Modifier.width(6.dp))
                    Text(
                        "History",
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (showHistory) Color.White else Color(0xFF4A4450),
                    )
                }
            }
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(Color.White)
                    .clickable(onClick = onRefresh)
                    .padding(horizontal = 14.dp, vertical = 12.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    FoodBuzzIcon(FoodBuzzIcons.Refresh, tint = Color(0xFFD97706), size = 15.dp)
                    Spacer(Modifier.width(5.dp))
                    Text("Refresh", fontSize = 12.5.sp, fontWeight = FontWeight.Bold, color = Color(0xFFD97706))
                }
            }
        }
        }

        // ── Orders list ──────────────────────────────────────────────
        if (visibleOrders.isEmpty()) {
            GroceryWhiteCard {
                Column(modifier = Modifier.padding(18.dp)) {
                    Text(
                        if (showHistory) "No past orders yet — completed and cancelled orders will show up here."
                        else "No active orders right now — new grocery orders will appear here.",
                        fontSize = 14.sp,
                        color = Color(0xFF756B78),
                    )
                }
            }
        }
        visibleOrders.forEach { order ->
            PartnerOrderCard(
                order = order,
                isActive = isActive,
                busy = busyId == order.id,
                riderName = riderInputs[order.id]?.first ?: order.restaurantRiderName.orEmpty(),
                riderPhone = riderInputs[order.id]?.second ?: order.restaurantRiderPhone.orEmpty(),
                onRiderChange = { name, phone -> riderInputs[order.id] = name to phone },
                trackingLink = trackingLinks[order.id],
                onAction = { action -> onOrderAction(order.id, action) },
                onAssignRider = { name, phone -> onAssignRider(order.id, name, phone) },
                onTrackingLink = {
                    scope.launch {
                        runCatching { ApiClient.generateTrackingLink(order.id) }
                            .onSuccess { path -> trackingLinks[order.id] = path }
                    }
                },
                showItemThumbs = true,
                groceryStyle = true,
            )
        }
    }
}

// ── Screen 2: Products ───────────────────────────────────────────────────────

@Composable
fun GroceryProductsScreen(
    items: List<PartnerMenuItem>,
    categories: List<MenuCategory>,
    onAddProduct: () -> Unit,
    onOpenCategories: () -> Unit,
    onEditItem: (PartnerMenuItem) -> Unit,
    onToggleHidden: (PartnerMenuItem) -> Unit,
    onDeleteItem: (PartnerMenuItem) -> Unit,
    onUpdateStock: (PartnerMenuItem, Double) -> Unit,
) {
    var query by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf("all") }
    var confirmDelete by remember { mutableStateOf<PartnerMenuItem?>(null) }
    var stockEditItem by remember { mutableStateOf<PartnerMenuItem?>(null) }
    var stockDraft by remember { mutableStateOf("") }
    var stockError by remember { mutableStateOf<String?>(null) }

    fun statusOf(item: PartnerMenuItem) = groceryStockStatus(item)
    val counts = remember(items) {
        mapOf(
            "all" to items.size,
            "available" to items.count { statusOf(it) == "available" },
            "low_stock" to items.count { statusOf(it) == "low_stock" },
            "out_of_stock" to items.count { statusOf(it) == "out_of_stock" },
            "hidden" to items.count { statusOf(it) == "hidden" },
        )
    }
    val visible = items.filter {
        (filter == "all" || statusOf(it) == filter) &&
            (query.isBlank() || it.name.contains(query, ignoreCase = true))
    }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = { Text("Search products…") },
                leadingIcon = { FoodBuzzIcon(FoodBuzzIcons.Search, tint = Color(0xFF756B78), size = 18.dp) },
                singleLine = true,
                shape = RoundedCornerShape(999.dp),
                modifier = Modifier.weight(1f).bringFocusedIntoView(),
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(Color.White)
                    .border(1.dp, Color(0xFFF0E2D6), RoundedCornerShape(999.dp))
                    .clickable(onClick = onOpenCategories)
                    .padding(horizontal = 14.dp, vertical = 10.dp),
            ) {
                Text("Categories", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = Maroon)
            }
            Spacer(Modifier.weight(1f))
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(BrandOrangeSolid)
                    .clickable(onClick = onAddProduct)
                    .padding(horizontal = 16.dp, vertical = 10.dp),
            ) {
                Text("+ Add Product", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = Color.White)
            }
        }
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(
                listOf(
                    "all" to "All",
                    "available" to "Available",
                    "low_stock" to "Low Stock",
                    "out_of_stock" to "Out of Stock",
                    "hidden" to "Hidden",
                ),
            ) { (key, label) ->
                val selected = filter == key
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(if (selected) Maroon else Color.White)
                        .border(1.dp, if (selected) Maroon else Color(0xFFF0E2D6), RoundedCornerShape(999.dp))
                        .clickable { filter = key }
                        .padding(horizontal = 13.dp, vertical = 9.dp),
                ) {
                    Text(
                        "$label (${counts[key] ?: 0})",
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (selected) Color.White else Color(0xFF4A4450),
                    )
                }
            }
        }

        if (visible.isEmpty()) {
            GroceryWhiteCard {
                Column(modifier = Modifier.padding(18.dp)) {
                    Text(
                        if (items.isEmpty()) "No products yet — add your first grocery product."
                        else "No products match this filter.",
                        fontSize = 14.sp,
                        color = Color(0xFF756B78),
                    )
                }
            }
        }
        visible.forEach { item ->
            val status = statusOf(item)
            var menuOpen by remember(item.id) { mutableStateOf(false) }
            GroceryWhiteCard {
                Row(modifier = Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.Top) {
                    Box(
                        modifier = Modifier.size(60.dp).clip(RoundedCornerShape(14.dp)).background(Color(0xFFF8EFD9)),
                        contentAlignment = Alignment.Center,
                    ) {
                        FoodBuzzIcon(FoodBuzzIcons.Grocery, tint = Color(0xFFC79A45), size = 30.dp)
                        if (!item.imageUrl.isNullOrBlank()) {
                            AsyncImage(
                                model = ApiClient.absoluteImageUrl(item.imageUrl),
                                contentDescription = item.name,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize().clip(RoundedCornerShape(14.dp)),
                            )
                        }
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(item.name, fontSize = 15.5.sp, fontWeight = FontWeight.Bold, color = Color(0xFF24152A), maxLines = 2, lineHeight = 19.sp)
                        Text(
                            categories.firstOrNull { it.id == item.categoryId }?.name ?: "Uncategorized",
                            fontSize = 12.5.sp,
                            color = Color(0xFF756B78),
                        )
                        Spacer(Modifier.height(3.dp))
                        Text(
                            buildString {
                                append("Stock: ")
                                append(item.stockQuantity?.let { "${formatQty(it)}${item.unit?.let { u -> " $u" } ?: ""}" } ?: "—")
                            },
                            fontSize = 12.5.sp,
                            fontWeight = if (status == "low_stock") FontWeight.Bold else FontWeight.Normal,
                            color = if (status == "low_stock") Color(0xFF92400E) else Color(0xFF756B78),
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    Column(horizontalAlignment = Alignment.End) {
                        Text(
                            formatPriceWithUnit(item.pricePoisha, item.unit),
                            fontSize = 14.5.sp,
                            fontWeight = FontWeight.ExtraBold,
                            color = Color(0xFF24132F),
                            maxLines = 1,
                        )
                        Spacer(Modifier.height(6.dp))
                        GroceryStatusPill(status)
                    }
                    Box {
                        Text(
                            "⋮",
                            fontSize = 20.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color(0xFF756B78),
                            modifier = Modifier.clickable { menuOpen = true }.padding(horizontal = 6.dp),
                        )
                        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                            DropdownMenuItem(
                                text = { Text("Edit product") },
                                onClick = { menuOpen = false; onEditItem(item) },
                            )
                            DropdownMenuItem(
                                text = { Text("Update stock…") },
                                onClick = {
                                    menuOpen = false
                                    stockEditItem = item
                                    stockDraft = item.stockQuantity?.let { formatQty(it) } ?: ""
                                    stockError = null
                                },
                            )
                            DropdownMenuItem(
                                text = { Text(if (item.isHidden) "Show product" else "Hide product") },
                                onClick = { menuOpen = false; onToggleHidden(item) },
                            )
                            DropdownMenuItem(
                                text = { Text("Delete product", color = Color(0xFFDC2626)) },
                                onClick = { menuOpen = false; confirmDelete = item },
                            )
                        }
                    }
                }
            }
        }
    }

    confirmDelete?.let { item ->
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            containerColor = Color.White,
            title = { Text("Delete product?", fontWeight = FontWeight.ExtraBold, color = Color(0xFF24152A)) },
            text = { Text("“${item.name}” will be permanently deleted from your shop. This cannot be undone.", color = Color(0xFF4A4450)) },
            confirmButton = {
                Button(
                    onClick = { confirmDelete = null; onDeleteItem(item) },
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFDC2626), contentColor = Color.White),
                ) { Text("Delete", fontWeight = FontWeight.Bold) }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = null }) { Text("Cancel", fontWeight = FontWeight.Bold, color = Maroon) }
            },
        )
    }

    stockEditItem?.let { item ->
        AlertDialog(
            onDismissRequest = { stockEditItem = null },
            containerColor = Color.White,
            title = { Text("Update stock", fontWeight = FontWeight.ExtraBold, color = Color(0xFF24152A)) },
            text = {
                Column {
                    Text("${item.name} — available quantity${item.unit?.let { " (in $it)" } ?: ""}", color = Color(0xFF4A4450), fontSize = 13.sp)
                    Spacer(Modifier.height(10.dp))
                    OutlinedTextField(
                        value = stockDraft,
                        onValueChange = { stockDraft = it; stockError = null },
                        label = { Text("Stock quantity") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().bringFocusedIntoView(),
                    )
                    stockError?.let {
                        Spacer(Modifier.height(6.dp))
                        Text(it, color = Color(0xFFB4232E), fontSize = 12.5.sp)
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val parsed = stockDraft.trim().toDoubleOrNull()
                        if (parsed == null || parsed < 0) {
                            stockError = "Enter a valid quantity (0 or more)."
                        } else {
                            stockEditItem = null
                            onUpdateStock(item, parsed)
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = Maroon, contentColor = Color.White),
                ) { Text("Save stock", fontWeight = FontWeight.Bold) }
            },
            dismissButton = {
                TextButton(onClick = { stockEditItem = null }) { Text("Cancel", fontWeight = FontWeight.Bold, color = Maroon) }
            },
        )
    }
}

// ── Screen 3: Add / Edit product ─────────────────────────────────────────────

data class GroceryProductDraft(
    val name: String,
    val description: String,
    val categoryId: String?,
    val pricePoisha: Int,
    val unit: String,
    val stockQuantity: Double?,
    val isAvailable: Boolean,
    val isHidden: Boolean,
    val isVeg: Boolean = true,
    val imageBytes: ByteArray? = null,
    val imageMime: String = "image/jpeg",
    val imageUrl: String? = null,
    val removeImage: Boolean = false,
)

val GROCERY_UNITS = listOf("Piece", "Kg", "Gram", "Litre", "Millilitre", "Pack", "Bottle", "Dozen", "Box")

@Composable
fun GroceryProductFormScreen(
    isEditing: Boolean,
    initial: PartnerMenuItem?,
    categories: List<MenuCategory>,
    saving: Boolean,
    error: String?,
    onBack: () -> Unit,
    onSave: (GroceryProductDraft) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var name by remember(initial?.id) { mutableStateOf(initial?.name ?: "") }
    var description by remember(initial?.id) { mutableStateOf(initial?.description ?: "") }
    var categoryId by remember(initial?.id) { mutableStateOf(initial?.categoryId) }
    var price by remember(initial?.id) {
        mutableStateOf(initial?.let { formatQty(it.pricePoisha / 100.0) } ?: "")
    }
    var unit by remember(initial?.id) { mutableStateOf(initial?.unit) }
    var stock by remember(initial?.id) {
        mutableStateOf(initial?.stockQuantity?.let { formatQty(it) } ?: "")
    }
    var available by remember(initial?.id) { mutableStateOf(initial?.isAvailable ?: true) }
    var hidden by remember(initial?.id) { mutableStateOf(initial?.isHidden ?: false) }
    var veg by remember(initial?.id) { mutableStateOf(initial?.isVeg ?: true) }
    var pickedUri by remember(initial?.id) { mutableStateOf<Uri?>(null) }
    var pickedBytes by remember(initial?.id) { mutableStateOf<ByteArray?>(null) }
    var removeImage by remember(initial?.id) { mutableStateOf(false) }
    var pixabayUrl by remember(initial?.id) { mutableStateOf<String?>(null) }
    var showPixabayPicker by remember { mutableStateOf(false) }
    var localError by remember { mutableStateOf<String?>(null) }

    val galleryLauncher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            pickedUri = uri
            scope.launch { pickedBytes = runCatching { compressImageAsync(context, uri) }.getOrNull() }
            pixabayUrl = null
            removeImage = false
        }
    }

    Column(modifier = Modifier.fillMaxSize().background(CreamBg)) {
        FormHeader(
            title = if (isEditing) "Edit Product" else "Add New Product",
            subtitle = "Photo, price, unit and stock",
            onBack = onBack,
        )
        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            item {
                // Photo box (single primary photo — existing image infrastructure)
                val showPicked = pickedUri != null
                val showPixabay = pickedUri == null && pixabayUrl != null
                val showExisting = !removeImage && pixabayUrl == null && !initial?.imageUrl.isNullOrBlank()
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(150.dp)
                        .clip(RoundedCornerShape(20.dp))
                        .background(Color(0xFFFDECEC))
                        .clickable { galleryLauncher.launch("image/*") },
                    contentAlignment = Alignment.Center,
                ) {
                    when {
                        showPicked -> AsyncImage(
                            model = pickedUri,
                            contentDescription = "Product photo",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize(),
                        )
                        showPixabay -> AsyncImage(
                            model = ApiClient.absoluteImageUrl(pixabayUrl!!),
                            contentDescription = "Product photo",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize(),
                        )
                        showExisting -> AsyncImage(
                            model = ApiClient.absoluteImageUrl(initial!!.imageUrl),
                            contentDescription = "Product photo",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize(),
                        )
                        else -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            FoodBuzzIcon(FoodBuzzIcons.Camera, tint = Maroon, size = 34.dp)
                            Spacer(Modifier.height(6.dp))
                            Text("Add Product Photo", fontWeight = FontWeight.Bold, color = Color(0xFF24152A))
                            Text("(1 photo)", fontSize = 12.sp, color = Color(0xFF756B78))
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(999.dp))
                            .background(Brush.horizontalGradient(listOf(BrandGold, BrandOrange)))
                            .clickable { showPixabayPicker = true }
                            .padding(vertical = 11.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            FoodBuzzIcon(FoodBuzzIcons.Search, tint = Color.White, size = 16.dp)
                            Spacer(Modifier.width(6.dp))
                            Text("Find Images", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = Color.White, maxLines = 1, softWrap = false)
                        }
                    }
                    if (showPicked || showPixabay || showExisting) {
                        TextButton(onClick = {
                            pickedUri = null
                            pickedBytes = null
                            pixabayUrl = null
                            removeImage = true
                        }) { Text("Remove photo", fontWeight = FontWeight.Bold, color = Color(0xFFDC2626)) }
                    }
                }
            }
            item {
                FormTextField(label = "Product Name *", value = name, onValue = { name = it; localError = null }, placeholder = "e.g. Fresh Apple")
            }
            item {
                FormTextField(
                    label = "Description (Optional)",
                    value = description,
                    onValue = { description = it },
                    placeholder = "e.g. Fresh and sweet apples",
                    singleLine = false,
                    minLines = 2,
                )
            }
            item {
                Column {
                    Text("Category", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = Color(0xFF24152A))
                    Spacer(Modifier.height(8.dp))
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        item {
                            GrocerySelectChip("None", categoryId == null) { categoryId = null }
                        }
                        items(categories) { cat ->
                            GrocerySelectChip(cat.name, categoryId == cat.id) { categoryId = cat.id }
                        }
                    }
                }
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Price *", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = Color(0xFF24152A))
                        Spacer(Modifier.height(6.dp))
                        OutlinedTextField(
                            value = price,
                            onValueChange = { price = it; localError = null },
                            placeholder = { Text("৳ 0.00") },
                            singleLine = true,
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier.fillMaxWidth().bringFocusedIntoView(),
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Unit *", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = Color(0xFF24152A))
                        Spacer(Modifier.height(6.dp))
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(GROCERY_UNITS) { u ->
                                GrocerySelectChip(u, unit.equals(u, ignoreCase = true)) { unit = u }
                            }
                        }
                    }
                }
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Stock Quantity *", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = Color(0xFF24152A))
                        Spacer(Modifier.height(6.dp))
                        OutlinedTextField(
                            value = stock,
                            onValueChange = { stock = it; localError = null },
                            placeholder = { Text("0") },
                            singleLine = true,
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier.fillMaxWidth().bringFocusedIntoView(),
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Availability", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = Color(0xFF24152A))
                        Spacer(Modifier.height(10.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(if (available) "Available" else "Unavailable", fontSize = 14.sp, color = Color(0xFF24152A))
                            Spacer(Modifier.width(10.dp))
                            Switch(
                                checked = available,
                                onCheckedChange = { available = it },
                                colors = SwitchDefaults.colors(checkedTrackColor = Maroon, checkedThumbColor = Color.White),
                            )
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Hidden from customers", fontSize = 14.sp, color = Color(0xFF24152A), modifier = Modifier.weight(1f))
                    Switch(
                        checked = hidden,
                        onCheckedChange = { hidden = it },
                        colors = SwitchDefaults.colors(checkedTrackColor = Maroon, checkedThumbColor = Color.White),
                    )
                }
                Spacer(Modifier.height(10.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Vegetarian", fontSize = 14.sp, color = Color(0xFF24152A), modifier = Modifier.weight(1f))
                    Switch(
                        checked = veg,
                        onCheckedChange = { veg = it },
                        colors = SwitchDefaults.colors(checkedTrackColor = Maroon, checkedThumbColor = Color.White),
                    )
                }
            }
            item {
                val shownError = localError ?: error
                if (shownError != null) {
                    Text(shownError, color = Color(0xFFB4232E), fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(10.dp))
                }
                Button(
                    onClick = {
                        val priceTaka = price.trim().toDoubleOrNull()
                        val qty = stock.trim().toDoubleOrNull()
                        localError = when {
                            name.isBlank() -> "Please enter the product name."
                            priceTaka == null || priceTaka <= 0 -> "Please enter a valid price greater than 0."
                            unit.isNullOrBlank() -> "Please select a unit of measurement."
                            qty == null || qty < 0 -> "Please enter a valid stock quantity (0 or more)."
                            else -> null
                        }
                        if (localError != null) return@Button
                        onSave(
                            GroceryProductDraft(
                                name = name.trim(),
                                description = description.trim(),
                                categoryId = categoryId,
                                pricePoisha = (priceTaka!! * 100).roundToInt(),
                                unit = unit!!,
                                stockQuantity = qty,
                                isAvailable = available,
                                isHidden = hidden,
                                isVeg = veg,
                                imageBytes = pickedBytes,
                                imageUrl = pixabayUrl,
                                removeImage = removeImage,
                            ),
                        )
                    },
                    enabled = !saving,
                    modifier = Modifier.fillMaxWidth().height(54.dp),
                    shape = RoundedCornerShape(999.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = Maroon, contentColor = Color.White),
                ) {
                    if (saving) {
                        CircularProgressIndicator(modifier = Modifier.size(20.dp), color = Color.White, strokeWidth = 2.5.dp)
                        Spacer(Modifier.width(10.dp))
                        Text("Saving…", fontWeight = FontWeight.Bold)
                    } else {
                        Text(if (isEditing) "Save Product" else "Save Product", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                    }
                }
                Spacer(Modifier.height(16.dp))
            }
        }
    }

    if (showPixabayPicker) {
        PixabayImagePickerDialog(
            initialQuery = name,
            onDismiss = { showPixabayPicker = false },
            onSelected = { url ->
                pixabayUrl = url
                pickedUri = null
                pickedBytes = null
                removeImage = false
                showPixabayPicker = false
            },
        )
    }
}

@Composable
private fun GrocerySelectChip(label: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(if (selected) Maroon else Color.White)
            .border(1.dp, if (selected) Maroon else Color(0xFFF0E2D6), RoundedCornerShape(999.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 10.dp),
    ) {
        Text(label, fontSize = 13.sp, fontWeight = FontWeight.Bold, color = if (selected) Color.White else Color(0xFF4A4450))
    }
}

// ── Screen 4: Categories ─────────────────────────────────────────────────────

@Composable
fun GroceryCategoriesScreen(
    categories: List<MenuCategory>,
    itemCounts: Map<String, Int>,
    onBack: () -> Unit,
    onAddCategory: (String, ByteArray?) -> Unit,
    onEditCategory: (MenuCategory, String, ByteArray?) -> Unit,
    onToggleHidden: (MenuCategory) -> Unit,
    onDeleteCategory: (MenuCategory) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var showAdd by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<MenuCategory?>(null) }
    var confirmDelete by remember { mutableStateOf<MenuCategory?>(null) }
    var dialogName by remember { mutableStateOf("") }
    var dialogBytes by remember { mutableStateOf<ByteArray?>(null) }
    var dialogError by remember { mutableStateOf<String?>(null) }

    val galleryLauncher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            scope.launch { dialogBytes = runCatching { compressImageAsync(context, uri) }.getOrNull() }
        }
    }

    Column(modifier = Modifier.fillMaxSize().background(CreamBg)) {
        FormHeader(title = "Categories", subtitle = "Organise your grocery products", onBack = onBack)
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("${categories.size} categories", fontSize = 13.sp, color = Color(0xFF756B78), modifier = Modifier.weight(1f))
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(BrandOrangeSolid)
                    .clickable {
                        dialogName = ""; dialogBytes = null; dialogError = null; showAdd = true
                    }
                    .padding(horizontal = 16.dp, vertical = 10.dp),
            ) {
                Text("+ Add Category", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = Color.White)
            }
        }
        if (categories.isEmpty()) {
            Text(
                "No categories yet — add your first category.",
                fontSize = 14.sp,
                color = Color(0xFF756B78),
                modifier = Modifier.padding(16.dp),
            )
        } else {
            LazyVerticalGrid(
                columns = GridCells.Fixed(3),
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentPadding = PaddingValues(16.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                gridItems(categories, key = { it.id }) { cat ->
                    Column(
                        modifier = Modifier
                            .clip(RoundedCornerShape(18.dp))
                            .background(Color.White)
                            .border(1.dp, Color(0xFFF0E8DC), RoundedCornerShape(18.dp))
                            .clickable {
                                editing = cat
                                dialogName = cat.name
                                dialogBytes = null
                                dialogError = null
                            }
                            .padding(10.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Box(
                            modifier = Modifier.fillMaxWidth().height(64.dp).clip(RoundedCornerShape(12.dp)).background(Color(0xFFF8EFD9)),
                            contentAlignment = Alignment.Center,
                        ) {
                            FoodBuzzIcon(FoodBuzzIcons.Grocery, tint = Color(0xFFC79A45), size = 34.dp)
                            if (!cat.imageUrl.isNullOrBlank()) {
                                AsyncImage(
                                    model = ApiClient.absoluteImageUrl(cat.imageUrl),
                                    contentDescription = cat.name,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize(),
                                )
                            }
                        }
                        Spacer(Modifier.height(7.dp))
                        Text(cat.name, fontSize = 13.sp, fontWeight = FontWeight.Bold, color = Color(0xFF24152A), maxLines = 2, lineHeight = 16.sp)
                        Text("(${itemCounts[cat.id] ?: 0})", fontSize = 12.sp, color = Color(0xFF756B78))
                        if (cat.isHidden) {
                            Spacer(Modifier.height(4.dp))
                            Text("Hidden", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Color(0xFFB4232E))
                        }
                    }
                }
            }
        }
    }

    if (showAdd || editing != null) {
        val isEdit = editing != null
        AlertDialog(
            onDismissRequest = { showAdd = false; editing = null },
            containerColor = Color.White,
            title = { Text(if (isEdit) "Edit Category" else "Add Category", fontWeight = FontWeight.ExtraBold, color = Color(0xFF24152A)) },
            text = {
                Column {
                    OutlinedTextField(
                        value = dialogName,
                        onValueChange = { dialogName = it; dialogError = null },
                        label = { Text("Category name") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().bringFocusedIntoView(),
                    )
                    Spacer(Modifier.height(8.dp))
                    TextButton(onClick = { galleryLauncher.launch("image/*") }) {
                        Text(if (dialogBytes != null) "Photo selected — tap to change" else "Add photo (optional)", fontWeight = FontWeight.Bold, color = Maroon)
                    }
                    dialogError?.let {
                        Text(it, color = Color(0xFFB4232E), fontSize = 12.5.sp)
                    }
                    if (isEdit) {
                        TextButton(onClick = { onToggleHidden(editing!!) }) {
                            Text(if (editing!!.isHidden) "Show category" else "Hide category", fontWeight = FontWeight.Bold, color = Maroon)
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        if (dialogName.isBlank()) {
                            dialogError = "Please enter a category name."
                            return@Button
                        }
                        val target = editing
                        if (target != null) onEditCategory(target, dialogName.trim(), dialogBytes)
                        else onAddCategory(dialogName.trim(), dialogBytes)
                        showAdd = false; editing = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = Maroon, contentColor = Color.White),
                ) { Text(if (isEdit) "Save" else "Add Category", fontWeight = FontWeight.Bold) }
            },
            dismissButton = {
                Row {
                    if (isEdit) {
                        TextButton(onClick = {
                            confirmDelete = editing
                            editing = null
                        }) { Text("Delete", fontWeight = FontWeight.Bold, color = Color(0xFFDC2626)) }
                    }
                    TextButton(onClick = { showAdd = false; editing = null }) {
                        Text("Cancel", fontWeight = FontWeight.Bold, color = Maroon)
                    }
                }
            },
        )
    }

    confirmDelete?.let { cat ->
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            containerColor = Color.White,
            title = { Text("Delete category?", fontWeight = FontWeight.ExtraBold, color = Color(0xFF24152A)) },
            text = { Text("“${cat.name}” will be deleted. Categories with products can't be deleted — move or delete those products first.", color = Color(0xFF4A4450)) },
            confirmButton = {
                Button(
                    onClick = { confirmDelete = null; onDeleteCategory(cat) },
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFDC2626), contentColor = Color.White),
                ) { Text("Delete", fontWeight = FontWeight.Bold) }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = null }) { Text("Cancel", fontWeight = FontWeight.Bold, color = Maroon) }
            },
        )
    }
}

// ── Screen 5: Orders ─────────────────────────────────────────────────────────

@Composable
fun GroceryOrdersScreen(
    orders: List<Order>,
    busyId: String?,
    onAction: (String, String) -> Unit,
    onAssignRider: (String, String, String) -> Unit,
    onRefresh: () -> Unit,
    isActive: Boolean = true,
) {
    var query by remember { mutableStateOf("") }
    var chip by remember { mutableStateOf("all") }
    val riderInputs = remember { mutableStateMapOf<String, Pair<String, String>>() }
    val trackingLinks = remember { mutableStateMapOf<String, String>() }
    val scope = rememberCoroutineScope()

    fun chipOf(order: Order): String = when (order.status) {
        "placed" -> "new"
        "accepted", "preparing", "ready" -> "preparing"
        "picked_up", "on_the_way" -> "on_the_way"
        "delivered" -> "completed"
        "cancelled", "rejected" -> "cancelled"
        else -> "other"
    }
    val chipKeys = listOf("all", "new", "preparing", "on_the_way", "completed", "cancelled")
    val chipLabels = mapOf(
        "all" to "All", "new" to "New", "preparing" to "Preparing",
        "on_the_way" to "On the Way", "completed" to "Completed", "cancelled" to "Cancelled",
    )
    val counts = chipKeys.associateWith { key ->
        if (key == "all") orders.size else orders.count { chipOf(it) == key }
    }
    val visible = orders.filter { order ->
        (chip == "all" || chipOf(order) == chip) &&
            (query.isBlank() || order.orderCode.contains(query, ignoreCase = true) ||
                (order.customerName ?: "").contains(query, ignoreCase = true))
    }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = { Text("Search by order ID or customer…") },
                leadingIcon = { FoodBuzzIcon(FoodBuzzIcons.Search, tint = Color(0xFF756B78), size = 18.dp) },
                singleLine = true,
                shape = RoundedCornerShape(999.dp),
                modifier = Modifier.weight(1f).bringFocusedIntoView(),
            )
            Spacer(Modifier.width(8.dp))
            TextButton(onClick = onRefresh) { Text("↻ Refresh", fontWeight = FontWeight.Bold, color = Color(0xFFD97706)) }
        }
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(chipKeys) { key ->
                val selected = chip == key
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(if (selected) Maroon else Color.White)
                        .border(1.dp, if (selected) Maroon else Color(0xFFF0E2D6), RoundedCornerShape(999.dp))
                        .clickable { chip = key }
                        .padding(horizontal = 13.dp, vertical = 9.dp),
                ) {
                    Text(
                        "${chipLabels[key]} (${counts[key] ?: 0})",
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (selected) Color.White else Color(0xFF4A4450),
                    )
                }
            }
        }
        if (visible.isEmpty()) {
            GroceryWhiteCard {
                Column(modifier = Modifier.padding(18.dp)) {
                    Text(
                        if (orders.isEmpty()) "No orders yet — new grocery orders will appear here."
                        else "No orders match this filter.",
                        fontSize = 14.sp,
                        color = Color(0xFF756B78),
                    )
                }
            }
        }
        visible.forEach { order ->
            PartnerOrderCard(
                order = order,
                isActive = isActive,
                busy = busyId == order.id,
                riderName = riderInputs[order.id]?.first ?: order.restaurantRiderName.orEmpty(),
                riderPhone = riderInputs[order.id]?.second ?: order.restaurantRiderPhone.orEmpty(),
                onRiderChange = { name, phone -> riderInputs[order.id] = name to phone },
                trackingLink = trackingLinks[order.id],
                onAction = { action -> onAction(order.id, action) },
                onAssignRider = { name, phone -> onAssignRider(order.id, name, phone) },
                onTrackingLink = {
                    scope.launch {
                        runCatching { ApiClient.generateTrackingLink(order.id) }
                            .onSuccess { path -> trackingLinks[order.id] = path }
                    }
                },
                showItemThumbs = true,
                groceryStyle = true,
            )
        }
    }
}

// ── Screen 6: Reports ────────────────────────────────────────────────────────

@Composable
fun GroceryReportsScreen(
    reports: PartnerReports?,
    selectedDays: Int,
    onRangeChange: (Int) -> Unit,
    loading: Boolean,
) {
    val ranges = listOf(1 to "Today", 7 to "7 Days", 30 to "30 Days")
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            ranges.forEach { (days, label) ->
                val selected = selectedDays == days
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(999.dp))
                        .background(if (selected) Maroon else Color.White)
                        .border(1.dp, if (selected) Maroon else Color(0xFFF0E2D6), RoundedCornerShape(999.dp))
                        .clickable { onRangeChange(days) }
                        .padding(vertical = 10.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(label, fontSize = 13.sp, fontWeight = FontWeight.Bold, color = if (selected) Color.White else Color(0xFF4A4450))
                }
            }
        }
        if (loading && reports == null) {
            Box(modifier = Modifier.fillMaxWidth().padding(vertical = 40.dp), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = Maroon)
            }
        } else {
            val r = reports
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                StatTile(
                    modifier = Modifier.weight(1f),
                    iconRes = FoodBuzzIcons.Bag,
                    value = formatTaka(r?.totalSalesPoisha ?: 0),
                    label = "Total Sales",
                    background = Color(0xFFFDECEC),
                    iconBackground = Color(0xFFF8CDD2),
                )
                StatTile(
                    modifier = Modifier.weight(1f),
                    iconRes = FoodBuzzIcons.Check, iconTint = Color(0xFF15803D),
                    value = "${r?.completedOrders ?: 0}",
                    label = "Orders",
                    background = Color(0xFFE3F7EC),
                    iconBackground = Color(0xFFBDEBCB),
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                StatTile(
                    modifier = Modifier.weight(1f),
                    iconRes = FoodBuzzIcons.Coins, iconTint = Color(0xFFD97706),
                    value = formatTaka(r?.earningsPoisha ?: 0),
                    label = "Earnings",
                    background = Color(0xFFFFFBEB),
                    iconBackground = Color(0xFFFDE8B0),
                )
                StatTile(
                    modifier = Modifier.weight(1f),
                    iconRes = FoodBuzzIcons.Package, iconTint = Color(0xFF6D28D9),
                    value = "${r?.totalProducts ?: 0}",
                    label = "Products",
                    background = Color(0xFFF0E9FD),
                    iconBackground = Color(0xFFDDD0FA),
                )
            }

            GroceryWhiteCard {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text("Sales Overview", fontSize = 16.sp, fontWeight = FontWeight.ExtraBold, color = Color(0xFF24152A))
                    Spacer(Modifier.height(12.dp))
                    val daily = remember(r?.daily, selectedDays) {
                        val byDay = (r?.daily ?: emptyList()).associateBy { it.day }
                        val today = java.time.LocalDate.now(java.time.ZoneOffset.UTC)
                        (0 until selectedDays).map { offset ->
                            val date = today.minusDays((selectedDays - 1 - offset).toLong())
                            val key = date.toString()
                            byDay[key]?.salesPoisha ?: 0
                        }
                    }
                    val maxSales = (daily.maxOrNull() ?: 0).coerceAtLeast(1)
                    Canvas(modifier = Modifier.fillMaxWidth().height(150.dp)) {
                        val barCount = daily.size.coerceAtLeast(1)
                        val gap = 6.dp.toPx()
                        val barWidth = (size.width - gap * (barCount - 1)) / barCount
                        daily.forEachIndexed { index, sales ->
                            val barHeight = (sales.toFloat() / maxSales) * size.height
                            val x = index * (barWidth + gap)
                            val top = size.height - barHeight
                            drawRoundRect(
                                color = Maroon,
                                topLeft = Offset(x, top),
                                size = Size(barWidth, barHeight.coerceAtLeast(4.dp.toPx())),
                                cornerRadius = CornerRadius(6.dp.toPx(), 6.dp.toPx()),
                            )
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    val labels = remember(selectedDays) {
                        val today = java.time.LocalDate.now(java.time.ZoneOffset.UTC)
                        (0 until selectedDays).map { offset ->
                            val date = today.minusDays((selectedDays - 1 - offset).toLong())
                            if (selectedDays > 14) {
                                if (offset % 7 == 0 || offset == selectedDays - 1) date.dayOfMonth.toString() else ""
                            } else if (selectedDays > 1) {
                                if (offset % 2 == 0 || offset == selectedDays - 1) date.dayOfMonth.toString() else ""
                            } else {
                                "Today"
                            }
                        }
                    }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        labels.filter { it.isNotBlank() }.forEach { Text(it, fontSize = 10.5.sp, color = Color(0xFF9A909D)) }
                    }
                    if ((r?.completedOrders ?: 0) == 0) {
                        Spacer(Modifier.height(8.dp))
                        Text("No completed sales in this period yet.", fontSize = 13.sp, color = Color(0xFF756B78))
                    }
                }
            }

            GroceryWhiteCard {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text("Top Selling Products", fontSize = 16.sp, fontWeight = FontWeight.ExtraBold, color = Color(0xFF24152A))
                    Spacer(Modifier.height(10.dp))
                    val tops = r?.topProducts ?: emptyList()
                    if (tops.isEmpty()) {
                        Text("No sales yet in this period.", fontSize = 13.5.sp, color = Color(0xFF756B78))
                    }
                    tops.forEachIndexed { index, top ->
                        if (index > 0) {
                            Spacer(Modifier.height(8.dp))
                            Box(modifier = Modifier.fillMaxWidth().height(1.dp).background(Color(0xFFF3E9DC)))
                            Spacer(Modifier.height(8.dp))
                        }
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                            Box(
                                modifier = Modifier.size(44.dp).clip(RoundedCornerShape(12.dp)).background(Color(0xFFF8EFD9)),
                                contentAlignment = Alignment.Center,
                            ) {
                                FoodBuzzIcon(FoodBuzzIcons.Grocery, tint = Color(0xFFC79A45), size = 24.dp)
                            }
                            Spacer(Modifier.width(12.dp))
                            Text(top.name, fontSize = 14.5.sp, fontWeight = FontWeight.Bold, color = Color(0xFF24152A), modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                buildString {
                                    append(formatQty(top.qtySold))
                                    top.unit?.let { append(" $it") }
                                },
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = Color(0xFF24152A),
                            )
                            Text(" ›", fontSize = 18.sp, color = Color(0xFF9A909D))
                        }
                    }
                }
            }
            Text(
                "Earnings are your share after FoodBuzz commission (${r?.commissionPercent?.let { formatQty(it) } ?: "—"}%). Figures cover completed orders in the selected period.",
                fontSize = 12.sp,
                color = Color(0xFF9A909D),
                lineHeight = 16.sp,
            )
        }
    }
}

// ── Grocery store settings card ──────────────────────────────────────────────

@Composable
fun BusinessStoreSettingsCard(
    rest: PartnerRestaurant,
    onSaveFields: (JSONObject, (String?) -> Unit) -> Unit,
    title: String = "Store details",
    nameLabel: String = "Store name",
    saveLabel: String = "Save store details",
    hoursHint: String = "Leave hours blank if your shop has no fixed hours. Contact details and logo are managed in Profile settings above.",
) {
    var name by remember(rest.id) { mutableStateOf(rest.name) }
    var description by remember(rest.id) { mutableStateOf(rest.description ?: "") }
    var address by remember(rest.id) { mutableStateOf(rest.addressText ?: "") }
    var opensAt by remember(rest.id) { mutableStateOf(rest.opensAt ?: "") }
    var closesAt by remember(rest.id) { mutableStateOf(rest.closesAt ?: "") }
    var saving by remember { mutableStateOf(false) }
    var savedMsg by remember { mutableStateOf<String?>(null) }
    var fieldError by remember { mutableStateOf<String?>(null) }

    fun validHours(v: String): Boolean {
        val t = v.trim()
        // Mirrors the backend PATCH validation exactly (blank clears hours).
        return t.isEmpty() || Regex("^([01]\\d|2[0-3]):[0-5]\\d$").matches(t)
    }

    GroceryWhiteCard {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            SectionHeading(FoodBuzzIcons.Store, title)
            FormTextField(label = nameLabel, value = name, onValue = { name = it })
            FormTextField(label = "Description", value = description, onValue = { description = it }, singleLine = false, minLines = 2)
            FormTextField(label = "Address", value = address, onValue = { address = it }, singleLine = false, minLines = 2)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                FormTextField(label = "Opens at (HH:mm)", value = opensAt, onValue = { opensAt = it }, modifier = Modifier.weight(1f), placeholder = "09:00")
                FormTextField(label = "Closes at (HH:mm)", value = closesAt, onValue = { closesAt = it }, modifier = Modifier.weight(1f), placeholder = "21:00")
            }
            Text(
                hoursHint,
                fontSize = 12.sp,
                color = Color(0xFF756B78),
                lineHeight = 16.sp,
            )
            fieldError?.let { msg ->
                Text(msg, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Color(0xFFB4232E))
            }
            Button(
                onClick = {
                    if (saving) return@Button
                    val opens = opensAt.trim()
                    val closes = closesAt.trim()
                    if (!validHours(opens) || !validHours(closes)) {
                        fieldError = "Use HH:mm format for opening hours (e.g. 09:00), or leave blank."
                        savedMsg = null
                    } else {
                        fieldError = null
                        savedMsg = null
                        saving = true
                        val fields = JSONObject()
                            .put("name", name.trim())
                            .put("description", description.trim())
                            .put("addressText", address.trim())
                            .put("opensAt", opens.ifBlank { null })
                            .put("closesAt", closes.ifBlank { null })
                        onSaveFields(fields) { err ->
                            saving = false
                            if (err == null) savedMsg = "Details saved" else fieldError = err
                        }
                    }
                },
                enabled = !saving && name.isNotBlank(),
                modifier = Modifier.fillMaxWidth().height(48.dp),
                shape = RoundedCornerShape(999.dp),
                colors = ButtonDefaults.buttonColors(containerColor = Maroon, contentColor = Color.White),
            ) {
                if (saving) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(17.dp),
                        color = Color.White,
                        strokeWidth = 2.5.dp,
                    )
                    Spacer(Modifier.width(9.dp))
                }
                Text(if (saving) "Saving…" else saveLabel, fontWeight = FontWeight.Bold)
            }
            savedMsg?.let { msg ->
                Text("✓ $msg", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = Color(0xFF15803D))
            }
        }
    }
}

package com.foodbuzz.ui

import androidx.compose.ui.res.stringResource
import com.foodbuzz.R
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
    if (unit.isNullOrBlank()) formatTaka(pricePoisha) else "${formatTaka(pricePoisha)} / ${unitLabel(unit)}"

@Composable
private fun GroceryWhiteCard(content: @Composable () -> Unit) {
    BuzzCard(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
    ) { content() }
}

@Composable
private fun GroceryGoldChip(iconRes: Int) {
    Box(
        modifier = Modifier.size(36.dp).clip(CircleShape).background(Buzz.warm),
        contentAlignment = Alignment.Center,
    ) {
        FoodBuzzIcon(iconRes, tint = Maroon, size = 20.dp)
    }
}

@Composable
private fun GroceryStatusPill(status: String) {
    val (bg, fg, label) = when (status) {
        "available" -> Triple(Color(0xFFDCFCE7), Color(0xFF15803D), tr(R.string.msg_available, "Available"))
        "low_stock" -> Triple(Buzz.warm, Color(0xFF92400E), tr(R.string.msg_low_stock, "Low Stock"))
        "out_of_stock" -> Triple(Buzz.rose, Buzz.error, tr(R.string.msg_out_of_stock, "Out of Stock"))
        else -> Triple(Color(0xFFF1EDE8), Color(0xFF6B6159), tr(R.string.msg_hidden, "Hidden"))
    }
    Box(
        modifier = Modifier.clip(Buzz.pill).background(bg).padding(horizontal = 10.dp, vertical = 5.dp),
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
            .clip(Buzz.card)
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
            Text(value, fontSize = 19.sp, fontWeight = FontWeight.ExtraBold, color = BuzzInk, maxLines = 1, overflow = TextOverflow.Ellipsis)
            // Narrow tiles (small screens) use the single-word label so
            // nothing breaks mid-word; normal widths show the full label.
            BoxWithConstraints {
                val compact = maxWidth < 72.dp
                Text(
                    if (compact) shortLabel else label,
                    fontSize = 10.5.sp,
                    color = BuzzSecondary,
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
                        stringResource(R.string.msg_grocery_shop_essentials_daily_goods),
                        fontSize = 12.5.sp,
                        color = Color.White.copy(alpha = 0.78f),
                    )
                    Spacer(Modifier.height(8.dp))
                    Box(
                        modifier = Modifier
                            .clip(Buzz.pill)
                            .background(if (isOpen) Color(0xFFDCFCE7) else Buzz.rose)
                            .padding(horizontal = 10.dp, vertical = 4.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                modifier = Modifier
                                    .size(7.dp)
                                    .clip(CircleShape)
                                    .background(if (isOpen) Color(0xFF16A34A) else Buzz.error),
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                if (isOpen) tr(R.string.msg_open, "Open") else tr(R.string.msg_closed, "Closed"),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                color = if (isOpen) Color(0xFF15803D) else Buzz.error,
                            )
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    GroceryProfileRow(
                        FoodBuzzIcons.Scooter,
                        if (deliveryMode == "restaurant") tr(R.string.msg_delivery_off, "Delivery: Off") else tr(R.string.msg_delivery_on, "Delivery: On"),
                    )
                    Spacer(Modifier.height(5.dp))
                    GroceryProfileRow(
                        FoodBuzzIcons.Percent,
                        tr(R.string.msg_commission_1, "Commission: %1\$s%%", "%.1f".format(commissionPercent)),
                    )
                    Spacer(Modifier.height(5.dp))
                    GroceryProfileRow(
                        FoodBuzzIcons.Store,
                        when (deliveryMode) {
                            "platform" -> tr(R.string.msg_foodbuzz_delivery_904, "FoodBuzz Delivery")
                            "restaurant" -> tr(R.string.msg_takeaway_only, "Takeaway only")
                            else -> tr(R.string.msg_both_delivery_takeaway, "Both (Delivery & Takeaway)")
                        },
                    )
                }
            }
        }

        // ── Statistics ───────────────────────────────────────────────
        Row(horizontalArrangement = Arrangement.spacedBy(Buzz.gap), modifier = Modifier.fillMaxWidth()) {
            GroceryRefStat(
                Modifier.weight(1f), FoodBuzzIcons.Carts, Maroon,
                "${activeOrders.size}", tr(R.string.msg_active_orders_43, "Active Orders"),
                Buzz.rose, Color(0xFFF8CDD2),
                shortLabel = tr(R.string.msg_active_70, "Active"),
            )
            GroceryRefStat(
                Modifier.weight(1f), FoodBuzzIcons.Check, Color(0xFF15803D),
                "$deliveredToday", tr(R.string.msg_delivered_today, "Delivered Today"),
                Color(0xFFE3F7EC), Color(0xFFBDEBCB),
                shortLabel = tr(R.string.msg_delivered, "Delivered"),
            )
            GroceryRefStat(
                Modifier.weight(1f), FoodBuzzIcons.Package, Color(0xFFD97706),
                "$totalProducts", tr(R.string.msg_products, "Products"),
                Color(0xFFFFFBEB), Color(0xFFFDE8B0),
            )
            GroceryRefStat(
                Modifier.weight(1f), FoodBuzzIcons.Star, Color(0xFF6D28D9),
                if (ratingCount > 0) "%.1f".format(ratingAvg) else "—", tr(R.string.msg_rating, "Rating"),
                Color(0xFFEDE9FE), Color(0xFFDDD6FE),
            )
        }

        // ── Active Orders / History / Refresh tabs ───────────────────
        // Below ~360dp the full "Active Orders (n)" label can't fit beside
        // History + Refresh, so the active tab shortens to "Active (n)".
        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        val compactTabs = maxWidth < 360.dp
        Row(horizontalArrangement = Arrangement.spacedBy(Buzz.gap), modifier = Modifier.fillMaxWidth()) {
            Box(
                modifier = Modifier
                    .weight(1.15f)
                    .clip(Buzz.pill)
                    .background(if (!showHistory) Maroon else Color.White)
                    .clickable { showHistory = false }
                    .padding(vertical = 12.dp),
                contentAlignment = Alignment.Center,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    FoodBuzzIcon(FoodBuzzIcons.Receipt, tint = if (!showHistory) Color.White else Color(0xFF4A4450), size = 15.dp)
                    Spacer(Modifier.width(6.dp))
                    Text(
                        if (compactTabs) tr(R.string.msg_active_1, "Active (%1\$s)", activeOrders.size) else tr(R.string.msg_active_orders_1, "Active Orders (%1\$s)", activeOrders.size),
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
                    .clip(Buzz.pill)
                    .background(if (showHistory) Maroon else Color.White)
                    .clickable { showHistory = true }
                    .padding(vertical = 12.dp),
                contentAlignment = Alignment.Center,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    FoodBuzzIcon(FoodBuzzIcons.Clock, tint = if (showHistory) Color.White else Color(0xFF4A4450), size = 15.dp)
                    Spacer(Modifier.width(6.dp))
                    Text(
                        stringResource(R.string.history),
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (showHistory) Color.White else Color(0xFF4A4450),
                    )
                }
            }
            Box(
                modifier = Modifier
                    .clip(Buzz.pill)
                    .background(Color.White)
                    .clickable(onClick = onRefresh)
                    .padding(horizontal = 14.dp, vertical = 12.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    FoodBuzzIcon(FoodBuzzIcons.Refresh, tint = Color(0xFFD97706), size = 15.dp)
                    Spacer(Modifier.width(5.dp))
                    Text(stringResource(R.string.refresh), fontSize = 12.5.sp, fontWeight = FontWeight.Bold, color = Color(0xFFD97706))
                }
            }
        }
        }

        // ── Orders list ──────────────────────────────────────────────
        if (visibleOrders.isEmpty()) {
            GroceryWhiteCard {
                Column(modifier = Modifier.padding(18.dp)) {
                    Text(
                        if (showHistory) tr(R.string.msg_no_past_orders_yet_completed_and_cancelled_orders_wi, "No past orders yet — completed and cancelled orders will show up here.")
                        else tr(R.string.msg_no_active_orders_right_now_new_grocery_orders_will_a, "No active orders right now — new grocery orders will appear here."),
                        fontSize = 14.sp,
                        color = BuzzSecondary,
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

    Column(verticalArrangement = Arrangement.spacedBy(Buzz.inset)) {
        Row(horizontalArrangement = Arrangement.spacedBy(Buzz.gap), modifier = Modifier.fillMaxWidth()) {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = { Text(stringResource(R.string.msg_search_products)) },
                leadingIcon = { FoodBuzzIcon(FoodBuzzIcons.Search, tint = BuzzSecondary, size = 18.dp) },
                singleLine = true,
                shape = Buzz.pill,
                modifier = Modifier.weight(1f).bringFocusedIntoView(),
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(Buzz.gap), modifier = Modifier.fillMaxWidth()) {
            Box(
                modifier = Modifier
                    .clip(Buzz.pill)
                    .background(Color.White)
                    .border(1.dp, Buzz.outline, Buzz.pill)
                    .clickable(onClick = onOpenCategories)
                    .padding(horizontal = 14.dp, vertical = 10.dp),
            ) {
                Text(stringResource(R.string.msg_categories), fontSize = 13.sp, fontWeight = FontWeight.Bold, color = Maroon)
            }
            Spacer(Modifier.weight(1f))
            Box(
                modifier = Modifier
                    .clip(Buzz.pill)
                    .background(BrandOrange)
                    .clickable(onClick = onAddProduct)
                    .padding(horizontal = 16.dp, vertical = 10.dp),
            ) {
                Text(stringResource(R.string.msg_add_product), fontSize = 13.sp, fontWeight = FontWeight.Bold, color = Color.White)
            }
        }
        LazyRow(horizontalArrangement = Arrangement.spacedBy(Buzz.gap)) {
            items(
                listOf(
                    "all" to tr(R.string.msg_all, "All"),
                    "available" to tr(R.string.msg_available, "Available"),
                    "low_stock" to tr(R.string.msg_low_stock, "Low Stock"),
                    "out_of_stock" to tr(R.string.msg_out_of_stock, "Out of Stock"),
                    "hidden" to tr(R.string.msg_hidden, "Hidden"),
                ),
            ) { (key, label) ->
                val selected = filter == key
                Box(
                    modifier = Modifier
                        .clip(Buzz.pill)
                        .background(if (selected) Maroon else Color.White)
                        .border(1.dp, if (selected) Maroon else Buzz.outline, Buzz.pill)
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
                        if (items.isEmpty()) tr(R.string.msg_no_products_yet_add_your_first_grocery_product, "No products yet — add your first grocery product.")
                        else tr(R.string.msg_no_products_match_this_filter, "No products match this filter."),
                        fontSize = 14.sp,
                        color = BuzzSecondary,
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
                        FoodBuzzIcon(FoodBuzzIcons.Grocery, tint = BrandGold, size = 30.dp)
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
                        Text(item.name, fontSize = 15.5.sp, fontWeight = FontWeight.Bold, color = BuzzInk, maxLines = 2, lineHeight = 19.sp)
                        Text(
                            categories.firstOrNull { it.id == item.categoryId }?.name ?: tr(R.string.msg_uncategorized, "Uncategorized"),
                            fontSize = 12.5.sp,
                            color = BuzzSecondary,
                        )
                        Spacer(Modifier.height(3.dp))
                        Text(
                            buildString {
                                append(tr(R.string.msg_stock, "Stock: "))
                                append(item.stockQuantity?.let { "${formatQty(it)}${item.unit?.let { u -> " $u" } ?: ""}" } ?: "—")
                            },
                            fontSize = 12.5.sp,
                            fontWeight = if (status == "low_stock") FontWeight.Bold else FontWeight.Normal,
                            color = if (status == "low_stock") Color(0xFF92400E) else BuzzSecondary,
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    Column(horizontalAlignment = Alignment.End) {
                        Text(
                            formatPriceWithUnit(item.pricePoisha, item.unit),
                            fontSize = 14.5.sp,
                            fontWeight = FontWeight.ExtraBold,
                            color = BuzzInk,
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
                            color = BuzzSecondary,
                            modifier = Modifier.clickable { menuOpen = true }.padding(horizontal = 6.dp),
                        )
                        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.msg_edit_product)) },
                                onClick = { menuOpen = false; onEditItem(item) },
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.msg_update_stock)) },
                                onClick = {
                                    menuOpen = false
                                    stockEditItem = item
                                    stockDraft = item.stockQuantity?.let { formatQty(it) } ?: ""
                                    stockError = null
                                },
                            )
                            DropdownMenuItem(
                                text = { Text(if (item.isHidden) tr(R.string.msg_show_product, "Show product") else tr(R.string.msg_hide_product, "Hide product")) },
                                onClick = { menuOpen = false; onToggleHidden(item) },
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.msg_delete_product), color = Color(0xFFDC2626)) },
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
            title = { Text(stringResource(R.string.msg_delete_product_922), fontWeight = FontWeight.ExtraBold, color = BuzzInk) },
            text = { Text(stringResource(R.string.msg_1_will_be_permanently_deleted_from_your_shop_this_ca, item.name), color = Color(0xFF4A4450)) },
            confirmButton = {
                Button(
                    onClick = { confirmDelete = null; onDeleteItem(item) },
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFDC2626), contentColor = Color.White),
                ) { Text(stringResource(R.string.delete), fontWeight = FontWeight.Bold) }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = null }) { Text(stringResource(R.string.cancel), fontWeight = FontWeight.Bold, color = Maroon) }
            },
        )
    }

    stockEditItem?.let { item ->
        AlertDialog(
            onDismissRequest = { stockEditItem = null },
            containerColor = Color.White,
            title = { Text(stringResource(R.string.msg_update_stock_924), fontWeight = FontWeight.ExtraBold, color = BuzzInk) },
            text = {
                Column {
                    Text(stringResource(R.string.msg_1_available_quantity_2, item.name, item.unit?.let { tr(R.string.msg_in_1, " (in %1\$s)", it) } ?: ""), color = Color(0xFF4A4450), fontSize = 13.sp)
                    Spacer(Modifier.height(10.dp))
                    OutlinedTextField(
                        value = stockDraft,
                        onValueChange = { stockDraft = it; stockError = null },
                        label = { Text(stringResource(R.string.msg_stock_quantity)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().bringFocusedIntoView(),
                    )
                    stockError?.let {
                        Spacer(Modifier.height(6.dp))
                        Text(it, color = Buzz.error, fontSize = 12.5.sp)
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val parsed = stockDraft.trim().toDoubleOrNull()
                        if (parsed == null || parsed < 0) {
                            stockError = tr(R.string.msg_enter_a_valid_quantity_0_or_more, "Enter a valid quantity (0 or more).")
                        } else {
                            stockEditItem = null
                            onUpdateStock(item, parsed)
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = Maroon, contentColor = Color.White),
                ) { Text(stringResource(R.string.msg_save_stock), fontWeight = FontWeight.Bold) }
            },
            dismissButton = {
                TextButton(onClick = { stockEditItem = null }) { Text(stringResource(R.string.cancel), fontWeight = FontWeight.Bold, color = Maroon) }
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
            title = if (isEditing) tr(R.string.msg_edit_product_939, "Edit Product") else tr(R.string.msg_add_new_product, "Add New Product"),
            subtitle = tr(R.string.msg_photo_price_unit_and_stock, "Photo, price, unit and stock"),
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
                        .background(Buzz.rose)
                        .clickable { galleryLauncher.launch("image/*") },
                    contentAlignment = Alignment.Center,
                ) {
                    when {
                        showPicked -> AsyncImage(
                            model = pickedUri,
                            contentDescription = tr(R.string.msg_product_photo, "Product photo"),
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize(),
                        )
                        showPixabay -> AsyncImage(
                            model = ApiClient.absoluteImageUrl(pixabayUrl!!),
                            contentDescription = tr(R.string.msg_product_photo, "Product photo"),
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize(),
                        )
                        showExisting -> AsyncImage(
                            model = ApiClient.absoluteImageUrl(initial!!.imageUrl),
                            contentDescription = tr(R.string.msg_product_photo, "Product photo"),
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize(),
                        )
                        else -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            FoodBuzzIcon(FoodBuzzIcons.Camera, tint = Maroon, size = 34.dp)
                            Spacer(Modifier.height(6.dp))
                            Text(stringResource(R.string.msg_add_product_photo), fontWeight = FontWeight.Bold, color = BuzzInk)
                            Text(stringResource(R.string.msg_1_photo), fontSize = 12.sp, color = BuzzSecondary)
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(Buzz.gap), verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(Buzz.pill)
                            .background(Brush.horizontalGradient(listOf(BrandGold, BrandOrange)))
                            .clickable { showPixabayPicker = true }
                            .padding(vertical = 11.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            FoodBuzzIcon(FoodBuzzIcons.Search, tint = Color.White, size = 16.dp)
                            Spacer(Modifier.width(6.dp))
                            Text(stringResource(R.string.msg_find_images), fontSize = 13.sp, fontWeight = FontWeight.Bold, color = Color.White, maxLines = 1, softWrap = false)
                        }
                    }
                    if (showPicked || showPixabay || showExisting) {
                        TextButton(onClick = {
                            pickedUri = null
                            pickedBytes = null
                            pixabayUrl = null
                            removeImage = true
                        }) { Text(stringResource(R.string.msg_remove_photo), fontWeight = FontWeight.Bold, color = Color(0xFFDC2626)) }
                    }
                }
            }
            item {
                FormTextField(label = tr(R.string.msg_product_name, "Product Name *"), value = name, onValue = { name = it; localError = null }, placeholder = tr(R.string.msg_e_g_fresh_apple, "e.g. Fresh Apple"))
            }
            item {
                FormTextField(
                    label = tr(R.string.msg_description_optional, "Description (Optional)"),
                    value = description,
                    onValue = { description = it },
                    placeholder = tr(R.string.msg_e_g_fresh_and_sweet_apples, "e.g. Fresh and sweet apples"),
                    singleLine = false,
                    minLines = 2,
                )
            }
            item {
                Column {
                    Text(stringResource(R.string.msg_category), fontSize = 13.sp, fontWeight = FontWeight.Bold, color = BuzzInk)
                    Spacer(Modifier.height(8.dp))
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(Buzz.gap)) {
                        item {
                            GrocerySelectChip(tr(R.string.msg_none, "None"), categoryId == null) { categoryId = null }
                        }
                        items(categories) { cat ->
                            GrocerySelectChip(cat.name, categoryId == cat.id) { categoryId = cat.id }
                        }
                    }
                }
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(Buzz.inset), modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(stringResource(R.string.msg_price), fontSize = 13.sp, fontWeight = FontWeight.Bold, color = BuzzInk)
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
                        Text(stringResource(R.string.msg_unit), fontSize = 13.sp, fontWeight = FontWeight.Bold, color = BuzzInk)
                        Spacer(Modifier.height(6.dp))
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(Buzz.gap)) {
                            items(GROCERY_UNITS) { u ->
                                GrocerySelectChip(unitLabel(u), unit.equals(u, ignoreCase = true)) { unit = u }
                            }
                        }
                    }
                }
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(Buzz.inset), modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(stringResource(R.string.msg_stock_quantity_951), fontSize = 13.sp, fontWeight = FontWeight.Bold, color = BuzzInk)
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
                        Text(stringResource(R.string.msg_availability), fontSize = 13.sp, fontWeight = FontWeight.Bold, color = BuzzInk)
                        Spacer(Modifier.height(10.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(if (available) tr(R.string.msg_available, "Available") else tr(R.string.msg_unavailable, "Unavailable"), fontSize = 14.sp, color = BuzzInk)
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
                    Text(stringResource(R.string.msg_hidden_from_customers), fontSize = 14.sp, color = BuzzInk, modifier = Modifier.weight(1f))
                    Switch(
                        checked = hidden,
                        onCheckedChange = { hidden = it },
                        colors = SwitchDefaults.colors(checkedTrackColor = Maroon, checkedThumbColor = Color.White),
                    )
                }
                Spacer(Modifier.height(10.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.msg_vegetarian), fontSize = 14.sp, color = BuzzInk, modifier = Modifier.weight(1f))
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
                    Text(shownError, color = Buzz.error, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(10.dp))
                }
                Button(
                    onClick = {
                        val priceTaka = price.trim().toDoubleOrNull()
                        val qty = stock.trim().toDoubleOrNull()
                        localError = when {
                            name.isBlank() -> tr(R.string.msg_please_enter_the_product_name, "Please enter the product name.")
                            priceTaka == null || priceTaka <= 0 -> tr(R.string.msg_please_enter_a_valid_price_greater_than_0, "Please enter a valid price greater than 0.")
                            unit.isNullOrBlank() -> tr(R.string.msg_please_select_a_unit_of_measurement, "Please select a unit of measurement.")
                            qty == null || qty < 0 -> tr(R.string.msg_please_enter_a_valid_stock_quantity_0_or_more, "Please enter a valid stock quantity (0 or more).")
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
                    shape = Buzz.pill,
                    colors = ButtonDefaults.buttonColors(containerColor = Maroon, contentColor = Color.White),
                ) {
                    if (saving) {
                        CircularProgressIndicator(modifier = Modifier.size(20.dp), color = Color.White, strokeWidth = 2.5.dp)
                        Spacer(Modifier.width(10.dp))
                        Text(stringResource(R.string.msg_saving), fontWeight = FontWeight.Bold)
                    } else {
                        Text(if (isEditing) tr(R.string.msg_save_product, "Save Product") else tr(R.string.msg_save_product, "Save Product"), fontWeight = FontWeight.Bold, fontSize = 16.sp)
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
            .clip(Buzz.pill)
            .background(if (selected) Maroon else Color.White)
            .border(1.dp, if (selected) Maroon else Buzz.outline, Buzz.pill)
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
        FormHeader(title = tr(R.string.msg_categories, "Categories"), subtitle = tr(R.string.msg_organise_your_grocery_products, "Organise your grocery products"), onBack = onBack)
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(stringResource(R.string.msg_1_categories, categories.size), fontSize = 13.sp, color = BuzzSecondary, modifier = Modifier.weight(1f))
            Box(
                modifier = Modifier
                    .clip(Buzz.pill)
                    .background(BrandOrange)
                    .clickable {
                        dialogName = ""; dialogBytes = null; dialogError = null; showAdd = true
                    }
                    .padding(horizontal = 16.dp, vertical = 10.dp),
            ) {
                Text(stringResource(R.string.msg_add_category), fontSize = 13.sp, fontWeight = FontWeight.Bold, color = Color.White)
            }
        }
        if (categories.isEmpty()) {
            Text(
                stringResource(R.string.msg_no_categories_yet_add_your_first_category),
                fontSize = 14.sp,
                color = BuzzSecondary,
                modifier = Modifier.padding(16.dp),
            )
        } else {
            LazyVerticalGrid(
                columns = GridCells.Fixed(3),
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentPadding = PaddingValues(16.dp),
                horizontalArrangement = Arrangement.spacedBy(Buzz.inset),
                verticalArrangement = Arrangement.spacedBy(Buzz.inset),
            ) {
                gridItems(categories, key = { it.id }) { cat ->
                    Column(
                        modifier = Modifier
                            .clip(Buzz.card)
                            .background(Color.White)
                            .border(1.dp, Color(0xFFF0E8DC), Buzz.card)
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
                            FoodBuzzIcon(FoodBuzzIcons.Grocery, tint = BrandGold, size = 34.dp)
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
                        Text(cat.name, fontSize = 13.sp, fontWeight = FontWeight.Bold, color = BuzzInk, maxLines = 2, lineHeight = 16.sp)
                        Text("(${itemCounts[cat.id] ?: 0})", fontSize = 12.sp, color = BuzzSecondary)
                        if (cat.isHidden) {
                            Spacer(Modifier.height(4.dp))
                            Text(stringResource(R.string.msg_hidden), fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Buzz.error)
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
            title = { Text(if (isEdit) tr(R.string.msg_edit_category, "Edit Category") else tr(R.string.msg_add_category_232, "Add Category"), fontWeight = FontWeight.ExtraBold, color = BuzzInk) },
            text = {
                Column {
                    OutlinedTextField(
                        value = dialogName,
                        onValueChange = { dialogName = it; dialogError = null },
                        label = { Text(stringResource(R.string.msg_category_name)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().bringFocusedIntoView(),
                    )
                    Spacer(Modifier.height(8.dp))
                    TextButton(onClick = { galleryLauncher.launch("image/*") }) {
                        Text(if (dialogBytes != null) tr(R.string.msg_photo_selected_tap_to_change, "Photo selected — tap to change") else tr(R.string.msg_add_photo_optional, "Add photo (optional)"), fontWeight = FontWeight.Bold, color = Maroon)
                    }
                    dialogError?.let {
                        Text(it, color = Buzz.error, fontSize = 12.5.sp)
                    }
                    if (isEdit) {
                        TextButton(onClick = { onToggleHidden(editing!!) }) {
                            Text(if (editing!!.isHidden) tr(R.string.msg_show_category, "Show category") else tr(R.string.msg_hide_category, "Hide category"), fontWeight = FontWeight.Bold, color = Maroon)
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        if (dialogName.isBlank()) {
                            dialogError = tr(R.string.msg_please_enter_a_category_name, "Please enter a category name.")
                            return@Button
                        }
                        val target = editing
                        if (target != null) onEditCategory(target, dialogName.trim(), dialogBytes)
                        else onAddCategory(dialogName.trim(), dialogBytes)
                        showAdd = false; editing = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = Maroon, contentColor = Color.White),
                ) { Text(if (isEdit) tr(R.string.msg_save, "Save") else tr(R.string.msg_add_category_232, "Add Category"), fontWeight = FontWeight.Bold) }
            },
            dismissButton = {
                Row {
                    if (isEdit) {
                        TextButton(onClick = {
                            confirmDelete = editing
                            editing = null
                        }) { Text(stringResource(R.string.delete), fontWeight = FontWeight.Bold, color = Color(0xFFDC2626)) }
                    }
                    TextButton(onClick = { showAdd = false; editing = null }) {
                        Text(stringResource(R.string.cancel), fontWeight = FontWeight.Bold, color = Maroon)
                    }
                }
            },
        )
    }

    confirmDelete?.let { cat ->
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            containerColor = Color.White,
            title = { Text(stringResource(R.string.msg_delete_category), fontWeight = FontWeight.ExtraBold, color = BuzzInk) },
            text = { Text(stringResource(R.string.msg_1_will_be_deleted_categories_with_products_can_t_be, cat.name), color = Color(0xFF4A4450)) },
            confirmButton = {
                Button(
                    onClick = { confirmDelete = null; onDeleteCategory(cat) },
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFDC2626), contentColor = Color.White),
                ) { Text(stringResource(R.string.delete), fontWeight = FontWeight.Bold) }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = null }) { Text(stringResource(R.string.cancel), fontWeight = FontWeight.Bold, color = Maroon) }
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
        "all" to tr(R.string.msg_all, "All"), "new" to tr(R.string.msg_new, "New"), "preparing" to tr(R.string.msg_preparing, "Preparing"),
        "on_the_way" to tr(R.string.msg_on_the_way, "On the Way"), "completed" to tr(R.string.msg_completed, "Completed"), "cancelled" to tr(R.string.msg_cancelled, "Cancelled"),
    )
    val counts = chipKeys.associateWith { key ->
        if (key == "all") orders.size else orders.count { chipOf(it) == key }
    }
    val visible = orders.filter { order ->
        (chip == "all" || chipOf(order) == chip) &&
            (query.isBlank() || order.orderCode.contains(query, ignoreCase = true) ||
                (order.customerName ?: "").contains(query, ignoreCase = true))
    }

    Column(verticalArrangement = Arrangement.spacedBy(Buzz.inset)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = { Text(stringResource(R.string.msg_search_by_order_id_or_customer)) },
                leadingIcon = { FoodBuzzIcon(FoodBuzzIcons.Search, tint = BuzzSecondary, size = 18.dp) },
                singleLine = true,
                shape = Buzz.pill,
                modifier = Modifier.weight(1f).bringFocusedIntoView(),
            )
            Spacer(Modifier.width(8.dp))
            TextButton(onClick = onRefresh) { Text(stringResource(R.string.msg_refresh), fontWeight = FontWeight.Bold, color = Color(0xFFD97706)) }
        }
        LazyRow(horizontalArrangement = Arrangement.spacedBy(Buzz.gap)) {
            items(chipKeys) { key ->
                val selected = chip == key
                Box(
                    modifier = Modifier
                        .clip(Buzz.pill)
                        .background(if (selected) Maroon else Color.White)
                        .border(1.dp, if (selected) Maroon else Buzz.outline, Buzz.pill)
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
                        if (orders.isEmpty()) tr(R.string.msg_no_orders_yet_new_grocery_orders_will_appear_here, "No orders yet — new grocery orders will appear here.")
                        else tr(R.string.msg_no_orders_match_this_filter, "No orders match this filter."),
                        fontSize = 14.sp,
                        color = BuzzSecondary,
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

/** "+12.5%" / "-3.0%" vs the previous period, or null when there is no baseline. */
internal fun deltaLabel(current: Int, previous: Int): String? {
    if (previous <= 0) return null
    val pct = (current - previous) * 100.0 / previous
    val rounded = Math.round(pct * 10) / 10.0
    if (Math.abs(rounded) > 999) return null
    return if (rounded > 0) "+$rounded%" else "$rounded%"
}

@Composable
fun GroceryReportsScreen(
    reports: PartnerReports?,
    selectedDays: Int,
    onRangeChange: (Int) -> Unit,
    loading: Boolean,
) {
    val ranges = listOf(1 to tr(R.string.msg_today, "Today"), 7 to tr(R.string.msg_7_days, "7 Days"), 30 to tr(R.string.msg_30_days, "30 Days"))
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(Buzz.gap), modifier = Modifier.fillMaxWidth()) {
            ranges.forEach { (days, label) ->
                val selected = selectedDays == days
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(Buzz.pill)
                        .background(if (selected) Maroon else Color.White)
                        .border(1.dp, if (selected) Maroon else Buzz.outline, Buzz.pill)
                        .clickable { onRangeChange(days) }
                        .padding(vertical = 10.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(label, fontSize = 13.sp, fontWeight = FontWeight.Bold, color = if (selected) Color.White else Color(0xFF4A4450))
                }
            }
        }
        PartnerWalletPanel(admin = false)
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
                    label = tr(R.string.msg_total_sales, "Total Sales"),
                    background = Buzz.rose,
                    iconBackground = Color(0xFFF8CDD2),
                )
                StatTile(
                    modifier = Modifier.weight(1f),
                    iconRes = FoodBuzzIcons.Check, iconTint = Color(0xFF15803D),
                    value = "${r?.completedOrders ?: 0}",
                    label = tr(R.string.msg_orders, "Orders"),
                    background = Color(0xFFE3F7EC),
                    iconBackground = Color(0xFFBDEBCB),
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                StatTile(
                    modifier = Modifier.weight(1f),
                    iconRes = FoodBuzzIcons.Coins, iconTint = Color(0xFFD97706),
                    value = formatTaka(r?.earningsPoisha ?: 0),
                    label = tr(R.string.msg_earnings, "Earnings"),
                    background = Color(0xFFFFFBEB),
                    iconBackground = Color(0xFFFDE8B0),
                )
                StatTile(
                    modifier = Modifier.weight(1f),
                    iconRes = FoodBuzzIcons.Package, iconTint = Color(0xFF6D28D9),
                    value = "${r?.totalProducts ?: 0}",
                    label = tr(R.string.msg_products, "Products"),
                    background = Color(0xFFF0E9FD),
                    iconBackground = Color(0xFFDDD0FA),
                )
            }
            if (r != null && (r.previous.completedOrders > 0 || r.previous.totalSalesPoisha > 0 || r.previous.earningsPoisha > 0)) {
                Text(
                    tr(
                        R.string.msg_up_x_down_y,
                        "%1\$s vs previous period",
                        listOfNotNull(
                            deltaLabel(r.earningsPoisha, r.previous.earningsPoisha)?.let { "Earnings $it" },
                            deltaLabel(r.totalSalesPoisha, r.previous.totalSalesPoisha)?.let { "Sales $it" },
                            deltaLabel(r.completedOrders, r.previous.completedOrders)?.let { "Orders $it" },
                        ).joinToString(" · "),
                    ),
                    fontSize = 12.sp,
                    color = BuzzSecondary,
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                StatTile(
                    modifier = Modifier.weight(1f),
                    iconRes = FoodBuzzIcons.Bag,
                    value = formatTaka(r?.avgOrderValuePoisha ?: 0),
                    label = tr(R.string.msg_avg_order_value, "Avg order value"),
                    background = Buzz.rose,
                    iconBackground = Color(0xFFF8CDD2),
                )
                StatTile(
                    modifier = Modifier.weight(1f),
                    iconRes = FoodBuzzIcons.Percent, iconTint = Color(0xFF92400E),
                    value = formatTaka(r?.commissionPoisha ?: 0),
                    label = tr(R.string.msg_commission, "Commission"),
                    background = Color(0xFFFFFBEB),
                    iconBackground = Color(0xFFFDE8B0),
                )
            }

            GroceryWhiteCard {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(stringResource(R.string.msg_sales_overview), fontSize = 16.sp, fontWeight = FontWeight.ExtraBold, color = BuzzInk)
                    Spacer(Modifier.height(12.dp))
                    val daily = remember(r?.daily, selectedDays) {
                        val byDay = (r?.daily ?: emptyList()).associateBy { it.day }
                        val today = java.time.LocalDate.now(java.time.ZoneId.of("Asia/Dhaka"))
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
                        val today = java.time.LocalDate.now(java.time.ZoneId.of("Asia/Dhaka"))
                        (0 until selectedDays).map { offset ->
                            val date = today.minusDays((selectedDays - 1 - offset).toLong())
                            if (selectedDays > 14) {
                                if (offset % 7 == 0 || offset == selectedDays - 1) date.dayOfMonth.toString() else ""
                            } else if (selectedDays > 1) {
                                if (offset % 2 == 0 || offset == selectedDays - 1) date.dayOfMonth.toString() else ""
                            } else {
                                tr(R.string.msg_today, "Today")
                            }
                        }
                    }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        labels.filter { it.isNotBlank() }.forEach { Text(it, fontSize = 10.5.sp, color = Color(0xFF9A909D)) }
                    }
                    if ((r?.completedOrders ?: 0) == 0) {
                        Spacer(Modifier.height(8.dp))
                        Text(stringResource(R.string.msg_no_completed_sales_in_this_period_yet), fontSize = 13.sp, color = BuzzSecondary)
                    }
                }
            }

            GroceryWhiteCard {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(stringResource(R.string.msg_top_selling_products), fontSize = 16.sp, fontWeight = FontWeight.ExtraBold, color = BuzzInk)
                    Spacer(Modifier.height(10.dp))
                    val tops = r?.topProducts ?: emptyList()
                    if (tops.isEmpty()) {
                        Text(stringResource(R.string.msg_no_sales_yet_in_this_period), fontSize = 13.5.sp, color = BuzzSecondary)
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
                                FoodBuzzIcon(FoodBuzzIcons.Grocery, tint = BrandGold, size = 24.dp)
                            }
                            Spacer(Modifier.width(12.dp))
                            Text(top.name, fontSize = 14.5.sp, fontWeight = FontWeight.Bold, color = BuzzInk, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                buildString {
                                    append(formatQty(top.qtySold))
                                    top.unit?.let { append(" $it") }
                                },
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = BuzzInk,
                            )
                            Text(" ›", fontSize = 18.sp, color = Color(0xFF9A909D))
                        }
                        if (top.revenuePoisha > 0) {
                            Text(formatTaka(top.revenuePoisha), fontSize = 12.sp, color = BuzzSecondary)
                        }
                    }
                }
            }

            if (!r?.paymentSplit.isNullOrEmpty()) {
                GroceryWhiteCard {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(stringResource(R.string.msg_payment_split), fontSize = 16.sp, fontWeight = FontWeight.ExtraBold, color = BuzzInk)
                        r!!.paymentSplit.forEach { row ->
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text(
                                    when (row.tender) {
                                        "cod" -> stringResource(R.string.msg_cash_on_delivery)
                                        "wallet" -> stringResource(R.string.msg_wallet)
                                        else -> stringResource(R.string.msg_prepaid_bkash_nagad)
                                    },
                                    fontSize = 13.5.sp,
                                    color = BuzzInk,
                                )
                                Text("${row.orders} · ${formatTaka(row.salesPoisha)}", fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, color = BuzzInk)
                            }
                        }
                    }
                }
            }

            if ((r?.funnel?.total ?: 0) > 0) {
                GroceryWhiteCard {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(stringResource(R.string.msg_order_funnel), fontSize = 16.sp, fontWeight = FontWeight.ExtraBold, color = BuzzInk)
                        val f = r!!.funnel
                        listOf(
                            stringResource(R.string.msg_total_orders_placed) to f.total,
                            stringResource(R.string.delivered_orders) to f.delivered,
                            stringResource(R.string.msg_in_progress) to f.inProgress,
                            stringResource(R.string.msg_rejected) to f.rejected,
                            stringResource(R.string.msg_cancelled) to f.cancelled,
                        ).forEach { (label, count) ->
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text(label, fontSize = 13.5.sp, color = BuzzInk)
                                Text("$count", fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, color = BuzzInk)
                            }
                        }
                        if (f.total > 0) {
                            Text(
                                tr(R.string.msg_rejection_rate, "Rejection rate: %1\$s%%", Math.round(f.rejected * 1000.0 / f.total) / 10.0),
                                fontSize = 12.5.sp,
                                color = BuzzSecondary,
                            )
                        }
                        r.avgPrepMinutes?.let { mins ->
                            Text(
                                tr(R.string.msg_avg_prep_time_value, "Avg prep time: %1\$s min", formatQty(mins)),
                                fontSize = 12.5.sp,
                                color = BuzzSecondary,
                            )
                        }
                    }
                }
            }

            if (!r?.topCategories.isNullOrEmpty()) {
                GroceryWhiteCard {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(stringResource(R.string.msg_top_categories), fontSize = 16.sp, fontWeight = FontWeight.ExtraBold, color = BuzzInk)
                        r!!.topCategories.forEach { cat ->
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text(cat.name, fontSize = 13.5.sp, color = BuzzInk, modifier = Modifier.weight(1f))
                                Text("${formatQty(cat.qtySold)} · ${formatTaka(cat.revenuePoisha)}", fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, color = BuzzInk)
                            }
                        }
                    }
                }
            }
            Text(
                stringResource(R.string.msg_earnings_are_your_share_after_foodbuzz_commission_1, r?.commissionPercent?.let { formatQty(it) } ?: "—"),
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
    title: String = tr(R.string.msg_store_details, "Store details"),
    nameLabel: String = tr(R.string.msg_store_name, "Store name"),
    saveLabel: String = tr(R.string.msg_save_store_details, "Save store details"),
    hoursHint: String = tr(R.string.msg_leave_hours_blank_if_your_shop_has_no_fixed_hours_co, "Leave hours blank if your shop has no fixed hours. Contact details and logo are managed in Profile settings above."),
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
            FormTextField(label = tr(R.string.msg_description, "Description"), value = description, onValue = { description = it }, singleLine = false, minLines = 2)
            FormTextField(label = tr(R.string.msg_address, "Address"), value = address, onValue = { address = it }, singleLine = false, minLines = 2)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                FormTextField(label = tr(R.string.msg_opens_at_hh_mm, "Opens at (HH:mm)"), value = opensAt, onValue = { opensAt = it }, modifier = Modifier.weight(1f), placeholder = "09:00")
                FormTextField(label = tr(R.string.msg_closes_at_hh_mm, "Closes at (HH:mm)"), value = closesAt, onValue = { closesAt = it }, modifier = Modifier.weight(1f), placeholder = "21:00")
            }
            Text(
                hoursHint,
                fontSize = 12.sp,
                color = BuzzSecondary,
                lineHeight = 16.sp,
            )
            fieldError?.let { msg ->
                Text(msg, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Buzz.error)
            }
            Button(
                onClick = {
                    if (saving) return@Button
                    val opens = opensAt.trim()
                    val closes = closesAt.trim()
                    if (!validHours(opens) || !validHours(closes)) {
                        fieldError = tr(R.string.msg_use_hh_mm_format_for_opening_hours_e_g_09_00_or_leav, "Use HH:mm format for opening hours (e.g. 09:00), or leave blank.")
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
                            if (err == null) savedMsg = tr(R.string.msg_details_saved, "Details saved") else fieldError = err
                        }
                    }
                },
                enabled = !saving && name.isNotBlank(),
                modifier = Modifier.fillMaxWidth().height(48.dp),
                shape = Buzz.pill,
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
                Text(if (saving) tr(R.string.msg_saving, "Saving…") else saveLabel, fontWeight = FontWeight.Bold)
            }
            savedMsg?.let { msg ->
                Text("✓ $msg", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = Color(0xFF15803D))
            }
        }
    }
}

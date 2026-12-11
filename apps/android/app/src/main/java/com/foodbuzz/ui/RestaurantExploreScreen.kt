package com.foodbuzz.ui

import com.foodbuzz.BuildConfig

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.foodbuzz.data.ApiClient
import com.foodbuzz.data.ApiException
import com.foodbuzz.data.GlobalCategory
import com.foodbuzz.data.RestaurantSummary
import kotlinx.coroutines.launch

/**
 * Shared, preserved exploration filter state (held by CustomerShell so
 * filters survive navigating into a restaurant and back).
 */
class ExploreFilterState {
    var sort by mutableStateOf("recommended")
    var minRating by mutableStateOf(0f)
    var cuisine by mutableStateOf<String?>(null)
    var offersOnly by mutableStateOf(false)
    var freeDelivery by mutableStateOf(false)
    var openOnly by mutableStateOf(false)
    var maxMinOrder by mutableStateOf<Int?>(null)

    fun reset() {
        sort = "recommended"
        minRating = 0f
        cuisine = null
        offersOnly = false
        freeDelivery = false
        openOnly = false
        maxMinOrder = null
    }

    fun key(): List<Any?> = listOf(sort, minRating, cuisine, offersOnly, freeDelivery, openOnly, maxMinOrder)
}

private fun sortLabel(sort: String): String = when (sort) {
    "rating" -> "Top rated"
    "fastest" -> "Fastest"
    "price_low" -> "Price: low to high"
    else -> "Recommended"
}

private fun priceLabel(maxMinOrder: Int?): String = when (maxMinOrder) {
    null -> "Price"
    20000 -> "Under ৳200"
    50000 -> "Under ৳500"
    else -> "Any price"
}

/**
 * Restaurant exploration: real backend filters/sort + incremental paging.
 * Preset sorts arrive from homepage sections (e.g. Fast Delivery → fastest).
 */
@Composable
fun RestaurantExploreScreen(
    state: ExploreFilterState,
    presetSort: String = "",
    onBack: () -> Unit,
    onOpenRestaurant: (RestaurantSummary) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    var items by remember { mutableStateOf<List<RestaurantSummary>>(emptyList()) }
    var total by remember { mutableStateOf(0) }
    var cuisines by remember { mutableStateOf<List<GlobalCategory>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var loadingMore by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var showFilters by remember { mutableStateOf(false) }
    var filterVersion by remember { mutableStateOf(0) }

    LaunchedEffect(presetSort) {
        if (presetSort.isNotBlank()) state.sort = presetSort
    }

    fun loadPage(offset: Int, append: Boolean) {
        if (loadingMore) return
        if (append) loadingMore = true else loading = true
        error = null
        scope.launch {
            try {
                val page = ApiClient.fetchExploredRestaurants(
                    sort = state.sort,
                    minRating = state.minRating.takeIf { it > 0f },
                    cuisine = state.cuisine,
                    offersOnly = state.offersOnly,
                    freeDelivery = state.freeDelivery,
                    openOnly = state.openOnly,
                    maxMinOrder = state.maxMinOrder,
                    limit = 20,
                    offset = offset,
                )
                items = if (append) items + page.items else page.items
                total = page.total
                if (page.cuisines.isNotEmpty()) cuisines = page.cuisines
            } catch (e: ApiException) {
                error = friendlyError(e.code)
            } catch (e: Exception) {
                error = e.message ?: "Couldn't load restaurants"
            } finally {
                loading = false
                loadingMore = false
            }
        }
    }

    val filterKey = state.key()
    LaunchedEffect(filterKey, filterVersion) {
        loadPage(0, append = false)
    }

    LaunchedEffect(listState, items.size) {
        snapshotFlow { listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0 }
            .collect { lastIndex ->
                if (!loading && !loadingMore && items.isNotEmpty() && items.size < total && lastIndex >= items.size - 3) {
                    loadPage(items.size, append = true)
                }
            }
    }

    Column(modifier = Modifier.fillMaxSize().background(CreamBg)) {
        FoodBuzzAppHeader(
            title = "Explore Restaurants",
            titleIcon = FoodBuzzIcons.Store,
            onBack = onBack,
            onBellClick = null,
            onAvatarClick = null,
        )

        // ── Filter bar ────────────────────────────────────────────────
        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
        ) {
            item {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(Maroon)
                        .clickable { showFilters = true }
                        .padding(horizontal = 13.dp, vertical = 9.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        FoodBuzzIcon(FoodBuzzIcons.Filter, tint = Color.White, size = 15.dp)
                        Spacer(Modifier.width(5.dp))
                        Text("Filters", fontSize = 12.5.sp, fontWeight = FontWeight.Bold, color = Color.White, maxLines = 1)
                    }
                }
            }
            item {
                ExploreChip(label = sortLabel(state.sort), selected = state.sort != "recommended") { showFilters = true }
            }
            item {
                ExploreChip(label = "Offers", selected = state.offersOnly) {
                    state.offersOnly = !state.offersOnly
                }
            }
            item {
                ExploreChip(label = "Ratings 4.0+", selected = state.minRating >= 4.0f) {
                    state.minRating = if (state.minRating >= 4.0f) 0f else 4.0f
                }
            }
            item {
                ExploreChip(label = priceLabel(state.maxMinOrder), selected = state.maxMinOrder != null) {
                    state.maxMinOrder = when (state.maxMinOrder) {
                        null -> 20000
                        20000 -> 50000
                        else -> null
                    }
                }
            }
            item {
                ExploreChip(
                    label = cuisines.firstOrNull { it.id == state.cuisine }?.name ?: "Cuisine",
                    selected = state.cuisine != null,
                ) { showFilters = true }
            }
            item {
                ExploreChip(label = "Open now", selected = state.openOnly) {
                    state.openOnly = !state.openOnly
                }
            }
            item {
                ExploreChip(label = "Fast delivery", selected = state.sort == "fastest") {
                    state.sort = if (state.sort == "fastest") "recommended" else "fastest"
                }
            }
        }

        when {
            loading && items.isEmpty() -> Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) { BrandLoader() }
            error != null && items.isEmpty() -> Column(
                modifier = Modifier.weight(1f).fillMaxWidth().padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Text(error ?: "", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Color(0xFFB4232E))
                Spacer(Modifier.height(12.dp))
                FoodBuzzPrimaryButton(text = "Retry", onClick = { loadPage(0, append = false) }, modifier = Modifier.width(180.dp))
            }
            items.isEmpty() -> Column(
                modifier = Modifier.weight(1f).fillMaxWidth().padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                FoodBuzzIcon(FoodBuzzIcons.Search, tint = Maroon, size = 44.dp)
                Spacer(Modifier.height(10.dp))
                Text("No restaurants match your filters", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = Color(0xFF390014))
                Spacer(Modifier.height(6.dp))
                Text("Try removing a filter or two.", fontSize = 13.sp, color = Color(0xFF756B78))
                Spacer(Modifier.height(12.dp))
                FoodBuzzPrimaryButton(
                    text = "Reset filters",
                    onClick = { state.reset(); filterVersion++ },
                    modifier = Modifier.width(200.dp),
                )
            }
            else -> LazyColumn(
                state = listState,
                modifier = Modifier.weight(1f).fillMaxWidth().imePadding(),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                items(items, key = { it.id }) { restaurant ->
                    RestaurantListCard(restaurant = restaurant, onClick = { onOpenRestaurant(restaurant) })
                }
                if (loadingMore) {
                    item {
                        Box(modifier = Modifier.fillMaxWidth().padding(12.dp), contentAlignment = Alignment.Center) { BrandLoader() }
                    }
                }
            }
        }
    }

    if (showFilters) {
        ExploreFiltersDialog(
            state = state,
            cuisines = cuisines,
            onDismiss = { showFilters = false },
            onApply = {
                showFilters = false
                filterVersion++
            },
            onReset = {
                state.reset()
                showFilters = false
                filterVersion++
            },
        )
    }
}

@Composable
private fun ExploreChip(label: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(if (selected) Maroon else Color.White)
            .border(1.dp, if (selected) Maroon else Color(0xFFE9E0D4), RoundedCornerShape(999.dp))
            .clickable { onClick() }
            .padding(horizontal = 13.dp, vertical = 9.dp),
    ) {
        Text(
            label,
            fontSize = 12.5.sp,
            fontWeight = FontWeight.SemiBold,
            color = if (selected) Color.White else Color(0xFF756B78),
            maxLines = 1,
        )
    }
}

@Composable
private fun ExploreFiltersDialog(
    state: ExploreFilterState,
    cuisines: List<GlobalCategory>,
    onDismiss: () -> Unit,
    onApply: () -> Unit,
    onReset: () -> Unit,
) {
    var sort by remember { mutableStateOf(state.sort) }
    var minRating by remember { mutableStateOf(state.minRating) }
    var cuisine by remember { mutableStateOf(state.cuisine) }
    var offersOnly by remember { mutableStateOf(state.offersOnly) }
    var freeDelivery by remember { mutableStateOf(state.freeDelivery) }
    var openOnly by remember { mutableStateOf(state.openOnly) }
    var priceChoice by remember { mutableStateOf(state.maxMinOrder) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Filters", fontWeight = FontWeight.ExtraBold) },
        text = {
            Column(modifier = Modifier.fillMaxWidth()) {
                Text("Sort by", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = Color(0xFF390014))
                for ((value, label) in listOf(
                    "recommended" to "Recommended",
                    "rating" to "Highest rating",
                    "fastest" to "Fastest delivery",
                    "price_low" to "Price: low to high",
                )) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.clickable { sort = value }.padding(vertical = 2.dp)) {
                        RadioButton(
                            selected = sort == value,
                            onClick = { sort = value },
                            colors = RadioButtonDefaults.colors(selectedColor = Maroon),
                        )
                        Text(label, fontSize = 14.sp, color = Color(0xFF24132F))
                    }
                }

                Spacer(Modifier.height(8.dp))
                Text("Minimum rating", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = Color(0xFF390014))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 6.dp)) {
                    for (option in listOf(0f to "Any", 3.5f to "3.5+", 4.0f to "4.0+", 4.5f to "4.5+")) {
                        ExploreChip(label = option.second, selected = minRating == option.first) { minRating = option.first }
                    }
                }

                Spacer(Modifier.height(10.dp))
                Text("Minimum order", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = Color(0xFF390014))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 6.dp)) {
                    ExploreChip(label = "Any", selected = priceChoice == null) { priceChoice = null }
                    ExploreChip(label = "Under ৳200", selected = priceChoice == 20000) { priceChoice = 20000 }
                    ExploreChip(label = "Under ৳500", selected = priceChoice == 50000) { priceChoice = 50000 }
                }

                if (cuisines.isNotEmpty()) {
                    Spacer(Modifier.height(10.dp))
                    Text("Cuisine", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = Color(0xFF390014))
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 6.dp)) {
                        item { ExploreChip(label = "All", selected = cuisine == null) { cuisine = null } }
                        items(cuisines, key = { it.id }) { c ->
                            ExploreChip(label = c.name, selected = cuisine == c.id) { cuisine = c.id }
                        }
                    }
                }

                Spacer(Modifier.height(12.dp))
                FilterSwitchRow("Offers only", offersOnly) { offersOnly = it }
                FilterSwitchRow("Open now", openOnly) { openOnly = it }
                FilterSwitchRow("Free delivery offers", freeDelivery) { freeDelivery = it }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                state.sort = sort
                state.minRating = minRating
                state.cuisine = cuisine
                state.offersOnly = offersOnly
                state.freeDelivery = freeDelivery
                state.openOnly = openOnly
                state.maxMinOrder = priceChoice
                onApply()
            }) { Text("Apply", fontWeight = FontWeight.ExtraBold, color = Maroon) }
        },
        dismissButton = {
            TextButton(onClick = onReset) { Text("Reset", color = Color(0xFF756B78)) }
        },
    )
}

@Composable
private fun FilterSwitchRow(label: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().clickable { onCheckedChange(!checked) }.padding(vertical = 4.dp)) {
        Text(label, fontSize = 14.sp, color = Color(0xFF24132F), modifier = Modifier.weight(1f))
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedTrackColor = Maroon,
                checkedThumbColor = Color.White,
                uncheckedTrackColor = Color(0xFFE5E0DC),
                uncheckedThumbColor = Color.White,
            ),
        )
    }
}

@Composable
internal fun RestaurantListCard(
    restaurant: RestaurantSummary,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Card(
        modifier = modifier.fillMaxWidth().clickable { onClick() },
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = Color.White),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
    ) {
        Column {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(132.dp)
                    .clip(RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp))
                    .background(Color(0xFFF8EFD9)),
                contentAlignment = Alignment.Center,
            ) {
                FoodBuzzIcon(categoryIconRes(restaurant), contentDescription = null, tint = Maroon, size = 56.dp)
                AsyncImage(
                    model = ApiClient.absoluteImageUrl(
                        if (BuildConfig.IS_NEXT) restaurant.imageUrl else (restaurant.coverUrl ?: restaurant.imageUrl),
                    ),
                    contentDescription = restaurant.name,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
                restaurant.offer?.let { offer ->
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(10.dp)
                            .clip(RoundedCornerShape(999.dp))
                            .background(BrandGold)
                            .padding(horizontal = 9.dp, vertical = 4.dp),
                    ) {
                        Text(
                            offerHeadline(offer),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.ExtraBold,
                            color = Color(0xFF390014),
                            maxLines = 1,
                        )
                    }
                }
            }
            Column(modifier = Modifier.padding(14.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        restaurant.name,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.ExtraBold,
                        color = Color(0xFF24132F),
                        modifier = Modifier.weight(1f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (restaurant.ratingCount > 0) {
                        FoodBuzzIcon(FoodBuzzIcons.Star, tint = BrandGold, size = 14.dp)
                        Spacer(Modifier.width(3.dp))
                        Text(
                            "${restaurant.ratingAvg} (${restaurant.ratingCount})",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color(0xFF15803D),
                        )
                    }
                }
                Spacer(Modifier.height(5.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    restaurant.etaMinutes?.let { eta ->
                        FoodBuzzIcon(FoodBuzzIcons.Clock, tint = Color(0xFF756B78), size = 13.dp)
                        Spacer(Modifier.width(3.dp))
                        Text("~$eta min", fontSize = 12.5.sp, color = Color(0xFF756B78))
                        Spacer(Modifier.width(8.dp))
                    }
                    Text("Min ${formatTaka(restaurant.minOrderPoisha)}", fontSize = 12.5.sp, color = Color(0xFF756B78))
                    restaurant.cuisine?.let { cuisine ->
                        Spacer(Modifier.width(8.dp))
                        Text("• $cuisine", fontSize = 12.5.sp, color = Color(0xFF756B78), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                restaurant.description?.let { desc ->
                    Spacer(Modifier.height(4.dp))
                    Text(desc, fontSize = 12.5.sp, color = Color(0xFF9A909D), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

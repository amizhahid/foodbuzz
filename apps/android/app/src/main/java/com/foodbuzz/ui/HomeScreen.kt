package com.foodbuzz.ui

import androidx.compose.ui.layout.ContentScale
import coil.compose.AsyncImage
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.foodbuzz.data.ApiClient
import com.foodbuzz.data.ApiException
import com.foodbuzz.data.RestaurantSummary
import kotlinx.coroutines.launch

internal data class CategoryChip(val emoji: String, val label: String, val keyword: String)

internal val HOME_CATEGORIES = listOf(
    CategoryChip("🍛", "Biryani", "biryani"),
    CategoryChip("🍔", "Burgers", "burger"),
    CategoryChip("🍕", "Pizza", "pizza"),
    CategoryChip("🥗", "Healthy", "salad"),
    CategoryChip("🥤", "Drinks", "drink"),
    CategoryChip("🍰", "Desserts", "dessert"),
)

/**
 * Customer home (foodpanda-style): premium plum location/search header, promo hero,
 * quick-action circles, category circles, offer tiles, restaurant cards.
 */
@Composable
fun HomeScreen(
    email: String,
    onOpenRestaurant: (RestaurantSummary) -> Unit,
    onOpenCart: () -> Unit,
    onOpenOrders: () -> Unit,
    onLogout: () -> Unit,
    onSwitchWorkspace: (() -> Unit)? = null,
    initialFavouritesOnly: Boolean = false,
) {
    var restaurants by remember { mutableStateOf<List<RestaurantSummary>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var query by remember { mutableStateOf("") }
    var favIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var filterMode by remember { mutableStateOf(if (initialFavouritesOnly) "fav" else "all") }
    var locationLabel by remember { mutableStateOf("Chandpur") }
    val scope = rememberCoroutineScope()

    fun load() {
        scope.launch {
            loading = true
            error = null
            try {
                restaurants = ApiClient.fetchRestaurants(query.trim())
                runCatching { favIds = ApiClient.fetchFavourites().map { it.id }.toSet() }
                runCatching {
                    val first = ApiClient.fetchAddresses().firstOrNull()
                    if (first != null) {
                        locationLabel = first.area?.takeIf { it.isNotBlank() }
                            ?: first.addressText.take(28)
                    }
                }
            } catch (e: ApiException) {
                error = friendlyError(e.code)
            } catch (e: Exception) {
                error = e.message ?: "Couldn't load restaurants"
            } finally {
                loading = false
            }
        }
    }

    fun applyFilter(mode: String) {
        filterMode = mode
    }

    fun toggleFavourite(restaurant: RestaurantSummary) {
        val isFav = restaurant.id in favIds
        scope.launch {
            try {
                if (isFav) {
                    ApiClient.removeFavourite(restaurant.id)
                    favIds = favIds - restaurant.id
                } else {
                    ApiClient.addFavourite(restaurant.id)
                    favIds = favIds + restaurant.id
                }
            } catch (e: ApiException) {
                error = friendlyError(e.code)
            } catch (e: Exception) {
                error = e.message ?: "Couldn't update favourite"
            }
        }
    }

    LaunchedEffect(Unit) { load() }

    val visibleRestaurants = restaurants.filter { r ->
        when (filterMode) {
            "fav" -> r.id in favIds
            "top" -> r.ratingAvg >= 4.5
            "lowmin" -> r.minOrderPoisha <= 20_000
            else -> true
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        // ── Premium header: location + search ──────────────────────────
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    Brush.verticalGradient(listOf(PandaPinkDark, Color(0xFF3B2548))),
                    RoundedCornerShape(bottomStart = 24.dp, bottomEnd = 24.dp),
                )
                .padding(start = 16.dp, end = 16.dp, top = 18.dp, bottom = 18.dp),
        ) {
            Column {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Text("📍", fontSize = 17.sp)
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = locationLabel,
                        color = Color.White,
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    if (onSwitchWorkspace != null) {
                        TextButton(onClick = onSwitchWorkspace) {
                            Text("Workspaces", color = Color.White, fontSize = 13.sp)
                        }
                    }
                    TextButton(onClick = onLogout) {
                        Text("Logout", color = Color.White, fontSize = 13.sp)
                    }
                }
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = { Text("Search FoodBuzz", color = Color(0xFF9A909D)) },
                    leadingIcon = { Text("🔍", fontSize = 17.sp) },
                    singleLine = true,
                    shape = RoundedCornerShape(50.dp),
                    colors = TextFieldDefaults.colors(
                        focusedContainerColor = Color.White,
                        unfocusedContainerColor = Color.White,
                        focusedIndicatorColor = Color.Transparent,
                        unfocusedIndicatorColor = Color.Transparent,
                    ),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { load() }),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }

        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            // ── Promo hero ───────────────────────────────────────────
            item {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(24.dp))
                        .background(PandaGradient)
                        .padding(20.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                "Biryani Festival",
                                color = Color.White,
                                fontSize = 22.sp,
                                fontWeight = FontWeight.ExtraBold,
                                lineHeight = 26.sp,
                            )
                            Spacer(Modifier.height(5.dp))
                            Text(
                                "Kacchi, tehari & kebab — hot and fresh",
                                color = Color.White.copy(alpha = 0.85f),
                                fontSize = 12.5.sp,
                            )
                            Spacer(Modifier.height(10.dp))
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(999.dp))
                                    .background(Color(0xFFF4D58D))
                                    .padding(horizontal = 12.dp, vertical = 6.dp),
                            ) {
                                Text(
                                    "Up to 30% OFF",
                                    color = Color(0xFF24132F),
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                )
                            }
                            Spacer(Modifier.height(8.dp))
                            Text("Code WELCOME10 in cart", color = Color.White.copy(alpha = 0.8f), fontSize = 11.5.sp)
                        }
                        Text("🍕", fontSize = 56.sp)
                    }
                }
            }

            // ── Quick actions ────────────────────────────────────────
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    QuickAction("％", "Offers", filterMode == "top") { applyFilter("top") }
                    QuickAction("♥", "Favourites", filterMode == "fav") { applyFilter("fav") }
                    QuickAction("★", "Top rated", filterMode == "top") { applyFilter("top") }
                    QuickAction("৳", "Low minimum", filterMode == "lowmin") { applyFilter("lowmin") }
                    QuickAction("⌂", "All", filterMode == "all") { applyFilter("all") }
                }
            }

            // ── Categories ───────────────────────────────────────────
            item {
                Column {
                    Text("Shop by category", fontSize = 17.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(10.dp))
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        items(HOME_CATEGORIES, key = { it.label }) { category ->
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                modifier = Modifier.clickable {
                                    query = category.keyword
                                    load()
                                },
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(64.dp)
                                        .clip(CircleShape)
                                        .background(Color.White)
                                        .border(1.dp, Color(0xFFE9E0D4), CircleShape),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(category.emoji, fontSize = 28.sp)
                                }
                                Spacer(Modifier.height(5.dp))
                                Text(category.label, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }
            }

            // ── Offer tiles ──────────────────────────────────────────
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(18.dp))
                            .background(PandaGradient)
                            .clickable { onOpenCart() }
                            .padding(14.dp),
                    ) {
                        Column {
                            Text("Free delivery", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                            Text("Flat 50% off\nfirst order", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.ExtraBold, lineHeight = 20.sp)
                            Spacer(Modifier.height(8.dp))
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(999.dp))
                                    .background(Color.White)
                                    .padding(horizontal = 10.dp, vertical = 4.dp),
                            ) {
                                Text("WELCOME10", color = PandaPink, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(18.dp))
                            .background(Color.White)
                            .border(1.dp, Color(0xFFF0E2D6), RoundedCornerShape(18.dp))
                            .clickable { onOpenCart() }
                            .padding(14.dp),
                    ) {
                        Column {
                            Text("Free delivery", color = PandaPink, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                            Text("Flat 15% off\nwinter feasts", color = Color(0xFF241F27), fontSize = 16.sp, fontWeight = FontWeight.ExtraBold, lineHeight = 20.sp)
                            Spacer(Modifier.height(8.dp))
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(999.dp))
                                    .background(PandaPink)
                                    .padding(horizontal = 10.dp, vertical = 4.dp),
                            ) {
                                Text("FREEDEL", color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }

            // ── Restaurant list ──────────────────────────────────────
            item {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Text("Popular Restaurants", fontSize = 19.sp, fontWeight = FontWeight.ExtraBold)
                    Spacer(Modifier.weight(1f))
                    if (!loading) Text("${visibleRestaurants.size} places", fontSize = 13.sp, color = Color(0xFF756B78))
                }
            }

            when {
                loading -> item {
                    Box(modifier = Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
                        BrandLoader()
                    }
                }
                error != null -> item {
                    Column {
                        ErrorText(error)
                        Spacer(Modifier.height(8.dp))
                        Button(onClick = { load() }, colors = ButtonDefaults.buttonColors(containerColor = PandaPink)) {
                            Text("Retry")
                        }
                    }
                }
                visibleRestaurants.isEmpty() -> item {
                    Text(
                        if (filterMode == "fav") "No favourites yet — tap ♡ on a restaurant to save it."
                        else "No restaurants found. Try another search.",
                        color = Color(0xFF6B6159),
                    )
                }
                else -> items(visibleRestaurants, key = { it.id }) { restaurant ->
                    RestaurantCard(
                        restaurant = restaurant,
                        isFavourite = restaurant.id in favIds,
                        onClick = { onOpenRestaurant(restaurant) },
                        onToggleFavourite = { toggleFavourite(restaurant) },
                    )
                }
            }
        }
    }
}

@Composable
private fun QuickAction(icon: String, label: String, selected: Boolean, onClick: () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.clickable(onClick = onClick)) {
        Box(
            modifier = Modifier
                .size(56.dp)
                .clip(CircleShape)
                .background(Color.White)
                .border(if (selected) 2.dp else 1.dp, if (selected) PandaPink else Color(0xFFF0E2D6), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Text(icon, fontSize = 22.sp, fontWeight = FontWeight.ExtraBold, color = PandaPink)
        }
        Spacer(Modifier.height(5.dp))
        Text(label, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
    }
}

internal fun categoryEmoji(restaurant: RestaurantSummary): String {
    val text = ((restaurant.name) + " " + (restaurant.description ?: "")).lowercase()
    return when {
        "biryani" in text -> "🍛"
        "burger" in text -> "🍔"
        "pizza" in text -> "🍕"
        "salad" in text || "healthy" in text || "bowl" in text -> "🥗"
        "coffee" in text -> "☕"
        else -> "🍽️"
    }
}

private fun offerColors(restaurant: RestaurantSummary): Pair<Color, Color> {
    val text = ((restaurant.name) + " " + (restaurant.description ?: "")).lowercase()
    return when {
        "biryani" in text -> Color(0xFFB45309) to Color(0xFFF59E0B)
        "burger" in text -> Color(0xFF9A3412) to Color(0xFFF97316)
        "salad" in text || "healthy" in text || "bowl" in text -> Color(0xFF166534) to Color(0xFF22C55E)
        else -> PandaPinkDark to PandaPink
    }
}

@Composable
private fun RestaurantCard(
    restaurant: RestaurantSummary,
    isFavourite: Boolean,
    onClick: () -> Unit,
    onToggleFavourite: () -> Unit,
) {
    val (dark, light) = offerColors(restaurant)
    Card(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = Color.White),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
    ) {
        Row(modifier = Modifier.fillMaxWidth()) {
            Box(
                modifier = Modifier
                    .width(104.dp)
                    .height(118.dp)
                    .background(Brush.horizontalGradient(listOf(dark, light))),
                contentAlignment = Alignment.Center,
            ) {
                if (!restaurant.imageUrl.isNullOrBlank()) {
                    AsyncImage(
                        model = restaurant.imageUrl,
                        contentDescription = restaurant.name,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    Text(categoryEmoji(restaurant), fontSize = 44.sp)
                }
                if (restaurant.ratingAvg >= 4.5 && restaurant.ratingCount >= 20) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(8.dp)
                            .clip(RoundedCornerShape(7.dp))
                            .background(Color.White.copy(alpha = 0.92f))
                            .padding(horizontal = 7.dp, vertical = 3.dp),
                    ) {
                        Text("Top Rated", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = Color(0xFF6D4E19))
                    }
                }
            }
            Column(modifier = Modifier.weight(1f).padding(13.dp)) {
                Row(verticalAlignment = Alignment.Top) {
                    Text(
                        restaurant.name,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        if (isFavourite) "♥" else "♡",
                        fontSize = 20.sp,
                        color = if (isFavourite) PandaPink else Color(0xFF9A909D),
                        modifier = Modifier.clickable { onToggleFavourite() }.padding(start = 4.dp),
                    )
                }
                restaurant.description?.let {
                    Text(it, fontSize = 12.5.sp, color = Color(0xFF756B78), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Spacer(Modifier.height(4.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (restaurant.ratingCount > 0) {
                        Text(
                            "★ ${restaurant.ratingAvg} (${restaurant.ratingCount})",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.ExtraBold,
                            color = Color(0xFF23845D),
                        )
                        Text("  •  ", fontSize = 13.sp, color = Color(0xFF756B78))
                    }
                    Text(
                        "Min ${formatTaka(restaurant.minOrderPoisha)}",
                        fontSize = 12.5.sp,
                        color = Color(0xFF756B78),
                    )
                }
                Text(deliveryModeLabel(restaurant.deliveryMode), fontSize = 12.sp, color = Color(0xFF756B78))
                Spacer(Modifier.height(5.dp))
                Text(
                    if (restaurant.ratingAvg >= 4.8) "60% off first order • Code WELCOME10"
                    else "Free first-order delivery • Code WELCOME10",
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.Bold,
                    color = PandaPinkDark,
                )
            }
        }
    }
}

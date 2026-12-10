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
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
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
import com.foodbuzz.data.HomeBanner
import com.foodbuzz.data.HomeCoupon
import com.foodbuzz.data.RestaurantSummary
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

internal data class CategoryChip(val emoji: String, val label: String, val keyword: String)

internal val HOME_CATEGORIES = listOf(
    CategoryChip("🍛", "Biryani", "biryani"),
    CategoryChip("🍢", "Grill & Kebab", "kebab"),
    CategoryChip("🍔", "Burgers", "burger"),
    CategoryChip("🍕", "Pizza", "pizza"),
    CategoryChip("🍱", "Bengali", "bengali"),
    CategoryChip("🥘", "Haleem", "haleem"),
    CategoryChip("☕", "Tea & Coffee", "tea"),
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
    var banners by remember { mutableStateOf<List<HomeBanner>>(emptyList()) }
    var coupons by remember { mutableStateOf<List<HomeCoupon>>(emptyList()) }
    var copiedCode by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var query by remember { mutableStateOf("") }
    var favIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var filterMode by remember { mutableStateOf(if (initialFavouritesOnly) "fav" else "all") }
    var locationLabel by remember { mutableStateOf("Chandpur") }
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    val context = androidx.compose.ui.platform.LocalContext.current

    fun copyCouponCode(code: String) {
        val clipboard = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
        clipboard.setPrimaryClip(android.content.ClipData.newPlainText("FoodBuzz promo code", code))
        copiedCode = code
        android.widget.Toast.makeText(context, "Code $code copied — apply it in your cart", android.widget.Toast.LENGTH_LONG).show()
    }

    fun load() {
        scope.launch {
            loading = true
            error = null
            try {
                restaurants = ApiClient.fetchRestaurants(query.trim())
                runCatching { banners = ApiClient.fetchHomeBanners() }
                runCatching { coupons = ApiClient.fetchHomeCoupons() }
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
            state = listState,
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            // ── Homepage slider (admin-managed banners) ──────────────
            item {
                BannerSlider(
                    banners = banners,
                    onBannerClick = { banner ->
                        when (banner.targetType) {
                            "category" -> {
                                query = banner.targetValue.orEmpty()
                                load()
                            }
                            "restaurant" -> restaurants.firstOrNull { it.id == banner.targetValue }
                                ?.let { onOpenRestaurant(it) }
                            "promo" -> banner.targetValue?.let { copyCouponCode(it) }
                            else -> onOpenCart()
                        }
                    },
                )
            }
            copiedCode?.let { code ->
                item {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        Text(
                            "🎟 Code $code copied — paste it in your cart at checkout.",
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = PandaPinkDark,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(onClick = onOpenCart) { Text("Open cart", fontSize = 12.5.sp) }
                    }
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

            // ── Coupons (admin-created, shown on homepage) ───────────
            if (coupons.isNotEmpty()) {
                item {
                    Column {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                            Text("🎟 Deals for you", fontSize = 17.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                            Text("Tap a code to copy", fontSize = 12.sp, color = Color(0xFF756B78))
                        }
                        Spacer(Modifier.height(10.dp))
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            items(coupons, key = { it.code }) { coupon ->
                                CouponCard(coupon = coupon, onClick = { copyCouponCode(coupon.code) })
                            }
                        }
                    }
                }
            }

            // ── Filter pills (with counts) ───────────────────────────
            item {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    item {
                        FilterPill(
                            label = "All · ${restaurants.size}",
                            selected = filterMode == "all",
                            onClick = { applyFilter("all") },
                        )
                    }
                    item {
                        FilterPill(
                            label = "★ Top rated · ${restaurants.count { it.ratingAvg >= 4.5 }}",
                            selected = filterMode == "top",
                            onClick = { applyFilter("top") },
                        )
                    }
                    item {
                        FilterPill(
                            label = "৳ Low minimum · ${restaurants.count { it.minOrderPoisha <= 20_000 }}",
                            selected = filterMode == "lowmin",
                            onClick = { applyFilter("lowmin") },
                        )
                    }
                    item {
                        FilterPill(
                            label = "♥ Favourites · ${favIds.size}",
                            selected = filterMode == "fav",
                            onClick = { applyFilter("fav") },
                        )
                    }
                    if (coupons.isNotEmpty()) {
                        item {
                            FilterPill(
                                label = "🎟 Offers · ${coupons.size}",
                                selected = false,
                                gold = true,
                                onClick = { coupons.firstOrNull()?.let { copyCouponCode(it.code) } },
                            )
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
                        offerText = coupons.firstOrNull()?.let { "Use code ${it.code} at checkout" },
                        onClick = { onOpenRestaurant(restaurant) },
                        onToggleFavourite = { toggleFavourite(restaurant) },
                    )
                }
            }
        }
    }
}

@Composable
private fun FilterPill(label: String, selected: Boolean, gold: Boolean = false, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(when { selected -> PandaPinkDark; gold -> Color(0xFFF4D58D); else -> Color.White })
            .border(1.dp, if (selected) PandaPinkDark else Color(0xFFE9E0D4), RoundedCornerShape(999.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 9.dp),
    ) {
        Text(
            label,
            fontSize = 12.5.sp,
            fontWeight = FontWeight.Bold,
            color = if (selected) Color.White else Color(0xFF24132F),
        )
    }
}

/** Auto-advancing homepage slider driven by admin-managed banners. */
@Composable
private fun BannerSlider(banners: List<HomeBanner>, onBannerClick: (HomeBanner) -> Unit) {
    if (banners.isEmpty()) {
        // Offline / pre-seed fallback keeps the homepage looking complete.
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(24.dp))
                .background(PandaGradient)
                .padding(20.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Biryani Festival", color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.ExtraBold, lineHeight = 26.sp)
                    Spacer(Modifier.height(5.dp))
                    Text("Kacchi, tehari & kebab — hot and fresh", color = Color.White.copy(alpha = 0.85f), fontSize = 12.5.sp)
                }
                Text("🍛", fontSize = 56.sp)
            }
        }
        return
    }
    val pagerState = rememberPagerState(pageCount = { banners.size })
    LaunchedEffect(banners.size) {
        if (banners.size > 1) {
            while (true) {
                delay(4500)
                val next = (pagerState.currentPage + 1) % banners.size
                runCatching { pagerState.animateScrollToPage(next) }
            }
        }
    }
    Column {
        HorizontalPager(
            state = pagerState,
            modifier = Modifier.fillMaxWidth().height(172.dp),
        ) { page ->
            val banner = banners[page]
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clip(RoundedCornerShape(24.dp))
                    .background(PandaGradient)
                    .clickable { onBannerClick(banner) },
            ) {
                // Fallback layer (always composed): shows if the photo is missing/slow.
                Text("🍛", fontSize = 64.sp, modifier = Modifier.align(Alignment.CenterEnd).padding(end = 24.dp))
                if (!banner.imageUrl.isNullOrBlank()) {
                    AsyncImage(
                        model = banner.imageUrl,
                        contentDescription = banner.title,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Brush.horizontalGradient(listOf(Color(0xFF24132F).copy(alpha = 0.78f), Color.Transparent))),
                )
                Column(modifier = Modifier.align(Alignment.CenterStart).padding(20.dp)) {
                    Text(
                        banner.title,
                        color = Color.White,
                        fontSize = 21.sp,
                        fontWeight = FontWeight.ExtraBold,
                        lineHeight = 25.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (!banner.subtitle.isNullOrBlank()) {
                        Spacer(Modifier.height(5.dp))
                        Text(
                            banner.subtitle,
                            color = Color.White.copy(alpha = 0.88f),
                            fontSize = 12.5.sp,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (!banner.ctaLabel.isNullOrBlank()) {
                        Spacer(Modifier.height(10.dp))
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(Color(0xFFF4D58D))
                                .padding(horizontal = 12.dp, vertical = 6.dp),
                        ) {
                            Text(banner.ctaLabel, color = Color(0xFF24132F), fontSize = 12.sp, fontWeight = FontWeight.ExtraBold)
                        }
                    }
                }
            }
        }
        if (banners.size > 1) {
            Spacer(Modifier.height(8.dp))
            Row(
                horizontalArrangement = Arrangement.Center,
                modifier = Modifier.fillMaxWidth(),
            ) {
                banners.forEachIndexed { index, _ ->
                    val selected = pagerState.currentPage == index
                    Box(
                        modifier = Modifier
                            .padding(horizontal = 3.dp)
                            .size(if (selected) 8.dp else 6.dp)
                            .clip(CircleShape)
                            .background(if (selected) PandaPinkDark else Color(0xFFD8CDBB)),
                    )
                }
            }
        }
    }
}

/** One admin-created coupon shown on the homepage; tap copies the code. */
@Composable
private fun CouponCard(coupon: HomeCoupon, onClick: () -> Unit) {
    val headline = when (coupon.type) {
        "percent" -> buildString {
            append("${coupon.value}% OFF")
            coupon.maxDiscountPoisha?.let { append(" up to ${formatTaka(it)}") }
        }
        "free_delivery" -> "FREE DELIVERY"
        else -> "${formatTaka(coupon.value)} OFF"
    }
    Box(
        modifier = Modifier
            .width(196.dp)
            .clip(RoundedCornerShape(18.dp))
            .background(PandaGradient)
            .clickable(onClick = onClick)
            .padding(14.dp),
    ) {
        Column {
            Text(headline, color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.ExtraBold, lineHeight = 20.sp)
            coupon.description?.let {
                Spacer(Modifier.height(3.dp))
                Text(it, color = Color.White.copy(alpha = 0.85f), fontSize = 11.5.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            if (coupon.minOrderPoisha > 0) {
                Spacer(Modifier.height(2.dp))
                Text("Min order ${formatTaka(coupon.minOrderPoisha)}", color = Color.White.copy(alpha = 0.8f), fontSize = 11.sp)
            }
            Spacer(Modifier.height(10.dp))
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(Color.White)
                    .padding(horizontal = 10.dp, vertical = 4.dp),
            ) {
                Text("🎟 ${coupon.code}", color = PandaPinkDark, fontSize = 11.5.sp, fontWeight = FontWeight.Bold)
            }
        }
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
    offerText: String? = null,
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
        Column(modifier = Modifier.fillMaxWidth()) {
            // ── Large top photo (Foodpanda-style) ────────────────────
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(168.dp)
                    .background(Brush.horizontalGradient(listOf(dark, light))),
                contentAlignment = Alignment.Center,
            ) {
                // Fallback layer stays behind the photo so a slow/failed
                // image never leaves a blank tile.
                Text(categoryEmoji(restaurant), fontSize = 72.sp)
                if (!restaurant.imageUrl.isNullOrBlank()) {
                    AsyncImage(
                        model = restaurant.imageUrl,
                        contentDescription = restaurant.name,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
                if (restaurant.ratingAvg >= 4.5 && restaurant.ratingCount >= 20) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(10.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(Color(0xFFF4D58D))
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                    ) {
                        Text("★ Top Rated", fontSize = 10.5.sp, fontWeight = FontWeight.ExtraBold, color = Color(0xFF24132F))
                    }
                }
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(10.dp)
                        .size(36.dp)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.95f))
                        .clickable { onToggleFavourite() },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        if (isFavourite) "♥" else "♡",
                        fontSize = 19.sp,
                        color = if (isFavourite) PandaPink else Color(0xFF9A909D),
                    )
                }
            }
            Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        restaurant.name,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.ExtraBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    if (restaurant.ratingCount > 0) {
                        Spacer(Modifier.width(8.dp))
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(Color(0xFFE7F6EE))
                                .padding(horizontal = 7.dp, vertical = 3.dp),
                        ) {
                            Text(
                                "★ ${restaurant.ratingAvg} (${restaurant.ratingCount})",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.ExtraBold,
                                color = Color(0xFF23845D),
                            )
                        }
                    }
                }
                restaurant.description?.let {
                    Spacer(Modifier.height(2.dp))
                    Text(it, fontSize = 12.5.sp, color = Color(0xFF756B78), maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                Spacer(Modifier.height(6.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("🛵", fontSize = 12.sp)
                    Spacer(Modifier.width(4.dp))
                    Text(
                        "${deliveryModeLabel(restaurant.deliveryMode)} • Min ${formatTaka(restaurant.minOrderPoisha)}",
                        fontSize = 12.5.sp,
                        color = Color(0xFF756B78),
                    )
                }
                Text(
                    offerText ?: "Check today's deals in the coupons above",
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.Bold,
                    color = PandaPinkDark,
                    modifier = Modifier.padding(top = 5.dp),
                )
            }
        }
    }
}

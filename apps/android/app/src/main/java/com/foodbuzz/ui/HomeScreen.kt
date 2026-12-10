package com.foodbuzz.ui

import androidx.compose.ui.layout.ContentScale
import coil.compose.AsyncImage
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.aspectRatio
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
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.foodbuzz.R
import com.foodbuzz.data.ApiClient
import com.foodbuzz.data.ApiException
import com.foodbuzz.data.HomeBanner
import com.foodbuzz.data.HomeCoupon
import com.foodbuzz.data.RestaurantSummary
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

internal data class CategoryChip(val iconRes: Int, val label: String, val keyword: String)

internal val HOME_CATEGORIES = listOf(
    CategoryChip(R.drawable.ic_cat_biryani, "Biryani", "biryani"),
    CategoryChip(R.drawable.ic_cat_kebab, "Grill & Kebab", "kebab"),
    CategoryChip(R.drawable.ic_cat_burger, "Burgers", "burger"),
    CategoryChip(R.drawable.ic_cat_pizza, "Pizza", "pizza"),
    CategoryChip(R.drawable.ic_cat_bengali, "Bengali", "bengali"),
    CategoryChip(R.drawable.ic_cat_haleem, "Haleem", "haleem"),
    CategoryChip(R.drawable.ic_cat_tea, "Tea & Coffee", "tea"),
    CategoryChip(R.drawable.ic_cat_healthy, "Healthy", "salad"),
    CategoryChip(R.drawable.ic_cat_drinks, "Drinks", "drink"),
    CategoryChip(R.drawable.ic_cat_dessert, "Desserts", "dessert"),
)

/** Maps free text (restaurant/dish name + description) to a custom category illustration. */
internal fun categoryIconResForText(text: String): Int {
    val t = text.lowercase()
    return when {
        "kebab" in t || "grill" in t -> R.drawable.ic_cat_kebab
        "burger" in t -> R.drawable.ic_cat_burger
        "pizza" in t -> R.drawable.ic_cat_pizza
        "biryani" in t || "kacchi" in t -> R.drawable.ic_cat_biryani
        "haleem" in t -> R.drawable.ic_cat_haleem
        "bengali" in t || "thali" in t -> R.drawable.ic_cat_bengali
        "tea" in t || "coffee" in t -> R.drawable.ic_cat_tea
        "salad" in t || "healthy" in t || "bowl" in t -> R.drawable.ic_cat_healthy
        "drink" in t || "juice" in t || "borhani" in t -> R.drawable.ic_cat_drinks
        "dessert" in t || "cake" in t || "sweet" in t -> R.drawable.ic_cat_dessert
        else -> R.drawable.ic_cat_bengali
    }
}

internal fun categoryIconRes(restaurant: RestaurantSummary): Int =
    categoryIconResForText(restaurant.name + " " + (restaurant.description ?: ""))

internal fun dishIconRes(dishName: String): Int = categoryIconResForText(dishName)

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
    onOpenAccount: (() -> Unit)? = null,
    onOpenGrocery: (() -> Unit)? = null,
    initialFavouritesOnly: Boolean = false,
) {
    var restaurants by remember { mutableStateOf<List<RestaurantSummary>>(emptyList()) }
    var banners by remember { mutableStateOf<List<HomeBanner>>(emptyList()) }
    var coupons by remember { mutableStateOf<List<HomeCoupon>>(emptyList()) }
    var copiedCode by remember { mutableStateOf<String?>(null) }
    var expandedCategories by remember { mutableStateOf(false) }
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

    // Index of the filter-pills row in the LazyColumn (for the search filter button).
    val pillsIndex = 1 + (if (copiedCode != null) 1 else 0) + 1 + (if (coupons.isNotEmpty()) 1 else 0)

    Column(modifier = Modifier.fillMaxSize().background(CreamBg)) {
        // ── Maroon header: logo + location, bell/profile, pill search ──
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    MaroonGradient,
                    RoundedCornerShape(bottomStart = 28.dp, bottomEnd = 28.dp),
                )
                .padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 16.dp),
        ) {
            Column {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    androidx.compose.foundation.Image(
                        painter = androidx.compose.ui.res.painterResource(com.foodbuzz.R.drawable.logo_cloche),
                        contentDescription = "FoodBuzz logo",
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.height(46.dp).width(68.dp),
                    )
                    Spacer(Modifier.width(10.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = buildAnnotatedString {
                                withStyle(SpanStyle(color = Color.White, fontStyle = FontStyle.Italic)) { append("Food") }
                                withStyle(SpanStyle(color = Color(0xFFF97316), fontStyle = FontStyle.Italic)) { append("Buzz") }
                            },
                            fontSize = 24.sp,
                            fontWeight = FontWeight.ExtraBold,
                        )
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("📍", fontSize = 13.sp, color = Color(0xFFFBBF24))
                            Spacer(Modifier.width(3.dp))
                            Text(
                                text = locationLabel,
                                color = Color.White,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 13.5.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(" ⌄", color = Color.White, fontSize = 13.sp)
                        }
                    }
                    Box(
                        modifier = Modifier.clickable { onOpenOrders() },
                        contentAlignment = Alignment.TopEnd,
                    ) {
                        Text("🔔", fontSize = 25.sp)
                        Box(
                            modifier = Modifier
                                .size(10.dp)
                                .clip(CircleShape)
                                .background(Color(0xFFF97316)),
                        )
                    }
                    Spacer(Modifier.width(14.dp))
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clip(CircleShape)
                            .border(1.5.dp, Color.White.copy(alpha = 0.45f), CircleShape)
                            .clickable { onOpenAccount?.invoke() ?: onLogout() },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text("👤", fontSize = 20.sp)
                    }
                }
                if (onSwitchWorkspace != null) {
                    TextButton(onClick = onSwitchWorkspace) {
                        Text("⇄ Workspaces", color = Color.White.copy(alpha = 0.9f), fontSize = 12.sp)
                    }
                }
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = { Text("Search for food, restaurants, grocery...", color = Color(0xFF9A909D), fontSize = 14.sp, maxLines = 1) },
                    leadingIcon = { Text("🔍", fontSize = 18.sp) },
                    trailingIcon = {
                        Box(
                            modifier = Modifier
                                .padding(end = 6.dp)
                                .size(42.dp)
                                .clip(CircleShape)
                                .background(Maroon)
                                .clickable {
                                    scope.launch { runCatching { listState.animateScrollToItem(pillsIndex) } }
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                repeat(3) { row ->
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Box(modifier = Modifier.width(6.dp).height(2.dp).background(Color.White))
                                        Box(modifier = Modifier.size(5.dp).clip(CircleShape).background(BrandGold))
                                        Box(modifier = Modifier.width(if (row == 1) 4.dp else 6.dp).height(2.dp).background(Color.White))
                                    }
                                }
                            }
                        }
                    },
                    singleLine = true,
                    shape = RoundedCornerShape(999.dp),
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
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        Text("▦", fontSize = 18.sp, fontWeight = FontWeight.ExtraBold, color = Color(0xFFF97316))
                        Spacer(Modifier.width(6.dp))
                        Text("Shop by category", fontSize = 17.sp, fontWeight = FontWeight.ExtraBold, modifier = Modifier.weight(1f))
                        Text(
                            if (expandedCategories) "Show less ↑" else "See All →",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color(0xFFF97316),
                            modifier = Modifier.clickable { expandedCategories = !expandedCategories }.padding(4.dp),
                        )
                    }
                    Spacer(Modifier.height(12.dp))
                    @Composable
                    fun CategoryTile(iconRes: Int, label: String, onClick: () -> Unit) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier.fillMaxWidth().clickable(onClick = onClick),
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .aspectRatio(1f)
                                    .clip(RoundedCornerShape(18.dp))
                                    .background(Color.White)
                                    .border(1.dp, Color(0xFFF3E4D8), RoundedCornerShape(18.dp)),
                                contentAlignment = Alignment.Center,
                            ) {
                                Image(
                                    painter = painterResource(iconRes),
                                    contentDescription = label,
                                    modifier = Modifier.size(38.dp),
                                )
                            }
                            Spacer(Modifier.height(5.dp))
                            Text(
                                label,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 2,
                                lineHeight = 15.sp,
                                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                    if (!expandedCategories) {
                        // Six equal tiles across the full width (reference layout).
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                            HOME_CATEGORIES.take(4).forEach { category ->
                                Box(modifier = Modifier.weight(1f)) {
                                    CategoryTile(category.iconRes, category.label) {
                                        query = category.keyword
                                        load()
                                    }
                                }
                            }
                            if (onOpenGrocery != null) {
                                Box(modifier = Modifier.weight(1f)) {
                                    CategoryTile(R.drawable.ic_cat_grocery, "Grocery") { onOpenGrocery.invoke() }
                                }
                            }
                            Box(modifier = Modifier.weight(1f)) {
                                CategoryTile(R.drawable.ic_cat_more, "More") { expandedCategories = true }
                            }
                        }
                    } else {
                        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                            val tiles = HOME_CATEGORIES.chunked(4)
                            tiles.forEach { rowTiles ->
                                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                                    rowTiles.forEach { category ->
                                        Box(modifier = Modifier.weight(1f)) {
                                            CategoryTile(category.iconRes, category.label) {
                                                query = category.keyword
                                                load()
                                                expandedCategories = false
                                            }
                                        }
                                    }
                                    if (rowTiles.size < 4) {
                                        repeat(4 - rowTiles.size) { Spacer(Modifier.weight(1f)) }
                                    }
                                }
                            }
                            if (onOpenGrocery != null) {
                                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                                    Box(modifier = Modifier.weight(1f)) {
                                        CategoryTile(R.drawable.ic_cat_grocery, "Grocery") { onOpenGrocery.invoke() }
                                    }
                                    repeat(3) { Spacer(Modifier.weight(1f)) }
                                }
                            }
                        }
                    }
                }
            }

            // ── Deals (admin-created coupons, shown on homepage) ─────
            if (coupons.isNotEmpty()) {
                item {
                    Column {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                            Text("🏷️", fontSize = 17.sp)
                            Spacer(Modifier.width(5.dp))
                            Text("Deals for you", fontSize = 17.sp, fontWeight = FontWeight.ExtraBold, modifier = Modifier.weight(1f))
                            Text("⧉ Tap a code to copy", fontSize = 12.sp, color = Color(0xFF756B78))
                        }
                        Spacer(Modifier.height(12.dp))
                        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            coupons.chunked(2).forEach { pair ->
                                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
                                    pair.forEach { coupon ->
                                        Box(modifier = Modifier.weight(1f)) {
                                            CouponCard(coupon = coupon, onClick = { copyCouponCode(coupon.code) })
                                        }
                                    }
                                    if (pair.size == 1) Spacer(Modifier.weight(1f))
                                }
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
                            label = "☆ Top rated · ${restaurants.count { it.ratingAvg >= 4.5 }}",
                            selected = filterMode == "top",
                            onClick = { applyFilter("top") },
                        )
                    }
                    item {
                        FilterPill(
                            label = "％ Low minimum · ${restaurants.count { it.minOrderPoisha <= 20_000 }}",
                            selected = filterMode == "lowmin",
                            onClick = { applyFilter("lowmin") },
                        )
                    }
                    item {
                        val favSelected = filterMode == "fav"
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(if (favSelected) Maroon else Color.White)
                                .border(1.dp, if (favSelected) Maroon else Color(0xFFE9E0D4), RoundedCornerShape(999.dp))
                                .clickable { applyFilter("fav") }
                                .padding(horizontal = 14.dp, vertical = 9.dp),
                        ) {
                            Text(
                                "♥${if (favIds.isNotEmpty()) " · ${favIds.size}" else ""}",
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold,
                                color = if (favSelected) Color.White else BrandOrange,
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
                    Box(modifier = Modifier.fillMaxWidth().height(440.dp), contentAlignment = Alignment.Center) {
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
            .background(when { selected -> Maroon; gold -> Color(0xFFF4D58D); else -> Color.White })
            .border(1.dp, if (selected) Maroon else Color(0xFFE9E0D4), RoundedCornerShape(999.dp))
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
                .background(MaroonGradient)
                .padding(20.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.Top) {
                        Text(
                            text = buildAnnotatedString {
                                withStyle(SpanStyle(color = Color.White, fontStyle = FontStyle.Italic)) { append("Biryani") }
                                withStyle(SpanStyle(fontSize = 19.sp)) { append(" 👑") }
                                withStyle(SpanStyle(color = BrandOrange, fontStyle = FontStyle.Italic)) { append("\nFestival") }
                            },
                            fontSize = 27.sp,
                            fontWeight = FontWeight.ExtraBold,
                            lineHeight = 31.sp,
                        )
                    }
                    Spacer(Modifier.height(6.dp))
                    Text("Kacchi, Tehri & Kebab — hot and fresh in Chandpur", color = Color.White.copy(alpha = 0.9f), fontSize = 12.5.sp, lineHeight = 17.sp)
                    Spacer(Modifier.height(12.dp))
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(Brush.horizontalGradient(listOf(BrandGold, BrandOrange)))
                            .padding(horizontal = 16.dp, vertical = 9.dp),
                    ) {
                        Text("Order Biryani →", color = Color(0xFF390014), fontSize = 13.sp, fontWeight = FontWeight.ExtraBold)
                    }
                }
                Text("🍛", fontSize = 64.sp)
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
            modifier = Modifier.fillMaxWidth().height(178.dp),
        ) { page ->
            val banner = banners[page]
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .clip(RoundedCornerShape(24.dp))
                    .background(MaroonGradient)
                    .clickable { onBannerClick(banner) },
            ) {
                // Text block (left, on solid burgundy — never cropped)
                Column(
                    modifier = Modifier.weight(1.08f).fillMaxHeight().padding(start = 18.dp, top = 14.dp, bottom = 14.dp),
                    verticalArrangement = Arrangement.Center,
                ) {
                    Text(
                        text = buildAnnotatedString {
                            val words = banner.title.trim().split(Regex("\\s+"))
                            withStyle(SpanStyle(color = Color.White, fontStyle = FontStyle.Italic)) {
                                append(words.firstOrNull().orEmpty())
                            }
                            withStyle(SpanStyle(fontSize = 19.sp)) { append(" 👑") }
                            if (words.size > 1) {
                                withStyle(SpanStyle(color = BrandOrange, fontStyle = FontStyle.Italic)) {
                                    append("\n" + words.drop(1).joinToString(" "))
                                }
                            }
                        },
                        fontSize = 26.sp,
                        fontWeight = FontWeight.ExtraBold,
                        lineHeight = 30.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (!banner.subtitle.isNullOrBlank()) {
                        Spacer(Modifier.height(6.dp))
                        Text(
                            banner.subtitle,
                            color = Color.White.copy(alpha = 0.9f),
                            fontSize = 12.5.sp,
                            lineHeight = 17.sp,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (!banner.ctaLabel.isNullOrBlank()) {
                        Spacer(Modifier.height(10.dp))
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(Brush.horizontalGradient(listOf(BrandGold, BrandOrange)))
                                .padding(horizontal = 16.dp, vertical = 8.dp),
                        ) {
                            Text("${banner.ctaLabel} →", color = Color(0xFF390014), fontSize = 13.sp, fontWeight = FontWeight.ExtraBold)
                        }
                    }
                }
                // Food photography (right) — fades into the burgundy panel
                Box(
                    modifier = Modifier.weight(0.92f).fillMaxHeight(),
                    contentAlignment = Alignment.Center,
                ) {
                    Text("🍛", fontSize = 64.sp)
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
                            .background(
                                Brush.horizontalGradient(
                                    listOf(
                                        Color(0xFF390014).copy(alpha = 0.95f),
                                        Color(0xFF390014).copy(alpha = 0.25f),
                                        Color.Transparent,
                                    ),
                                ),
                            ),
                    )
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
                            .width(if (selected) 20.dp else 7.dp)
                            .height(7.dp)
                            .clip(RoundedCornerShape(999.dp))
                            .background(if (selected) Maroon else Color(0xFFD8CDBB)),
                    )
                }
            }
        }
    }
}

/** One admin-created coupon as a big deal card (screenshot style); tap copies the code. */
@Composable
private fun CouponCard(coupon: HomeCoupon, onClick: () -> Unit) {
    val isFreeDelivery = coupon.type == "free_delivery"
    val headlineTop: String
    val headlineBottom: String?
    when (coupon.type) {
        "percent" -> {
            headlineTop = "${coupon.value}% OFF"
            headlineBottom = coupon.maxDiscountPoisha?.let { "up to ${formatTaka(it)}" }
        }
        "free_delivery" -> {
            headlineTop = "FREE"
            headlineBottom = "DELIVERY"
        }
        else -> {
            headlineTop = formatTaka(coupon.value)
            headlineBottom = "OFF"
        }
    }
    val decoration = when (coupon.type) {
        "percent" -> "🎟"
        "free_delivery" -> "🛵"
        else -> "💰"
    }
    val description = coupon.description ?: when (coupon.type) {
        "percent" -> "${coupon.value}% off" + (coupon.maxDiscountPoisha?.let { " up to ${formatTaka(it)}" } ?: "")
        "free_delivery" -> "Free delivery on your order"
        else -> "${formatTaka(coupon.value)} off your order"
    }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(22.dp))
            .background(
                if (isFreeDelivery) Brush.horizontalGradient(listOf(BrandOrange, Color(0xFFF25C05)))
                else MaroonGradient,
            )
            .clickable(onClick = onClick)
            .padding(14.dp),
    ) {
        Column {
            Row(verticalAlignment = Alignment.Top) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        headlineTop,
                        color = Color.White,
                        fontSize = 20.sp,
                        fontWeight = FontWeight.ExtraBold,
                        fontStyle = FontStyle.Italic,
                        lineHeight = 24.sp,
                    )
                    if (!headlineBottom.isNullOrBlank()) {
                        Text(
                            headlineBottom,
                            color = Color.White,
                            fontSize = 17.sp,
                            fontWeight = FontWeight.ExtraBold,
                            fontStyle = FontStyle.Italic,
                            lineHeight = 21.sp,
                        )
                    }
                }
                Text(decoration, fontSize = 34.sp)
            }
            Spacer(Modifier.height(8.dp))
            Text(
                if (isFreeDelivery) description else "🎟 $description",
                color = Color.White.copy(alpha = 0.88f),
                fontSize = 12.sp,
                lineHeight = 16.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (coupon.minOrderPoisha > 0) {
                Spacer(Modifier.height(4.dp))
                Text("◷ Min order: ${formatTaka(coupon.minOrderPoisha)}", color = Color.White.copy(alpha = 0.82f), fontSize = 11.5.sp)
            }
            Spacer(Modifier.height(12.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(999.dp))
                    .background(Color.White)
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    coupon.code,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.ExtraBold,
                    color = Color(0xFF390014),
                    modifier = Modifier.weight(1f),
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                )
                Text("⧉", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = Color(0xFFF97316))
            }
        }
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
                Image(
                    painter = painterResource(categoryIconRes(restaurant)),
                    contentDescription = null,
                    modifier = Modifier.size(76.dp),
                )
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

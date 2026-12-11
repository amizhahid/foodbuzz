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
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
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
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.painterResource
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

private val POPULAR_RESTAURANT_SEARCHES = listOf("biryani", "burger", "pizza", "coffee", "cake", "healthy", "drinks", "kacchi")
private val POPULAR_SHOP_SEARCHES = listOf("chips", "biscuit", "coffee", "drinks", "snacks")

/** Search tab (foodpanda-style): cuisines, featured, popular searches, results. */
@Composable
fun SearchScreen(
    onOpenRestaurant: (RestaurantSummary) -> Unit,
    onOpenGrocery: () -> Unit = {},
    onOpenOrders: (() -> Unit)? = null,
    onOpenAccount: (() -> Unit)? = null,
    pendingSearch: Pair<String, Int>? = null,
) {
    var query by remember { mutableStateOf("") }
    // Restaurants/Grocery are filters INSIDE Search (never navigate away):
    // toggling preserves the query and keeps the Search tab selected.
    var groceryMode by remember { mutableStateOf(false) }
    var results by remember { mutableStateOf<List<RestaurantSummary>>(emptyList()) }
    var groceryShopResults by remember { mutableStateOf<List<RestaurantSummary>>(emptyList()) }
    var groceryProductResults by remember { mutableStateOf<List<ApiClient.GrocerySearchProduct>>(emptyList()) }
    var groceryFeatured by remember { mutableStateOf<List<RestaurantSummary>>(emptyList()) }
    var featured by remember { mutableStateOf<List<RestaurantSummary>>(emptyList()) }
    var searched by remember { mutableStateOf(false) }
    var lastSearchKey by remember { mutableStateOf<String?>(null) }
    val searchFocusRequester = androidx.compose.ui.focus.FocusRequester()
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    fun doSearch(term: String) {
        val key = (if (groceryMode) "grocery|" else "restaurant|") + term.trim()
        if (key == lastSearchKey && searched) return
        query = term
        loading = true
        error = null
        scope.launch {
            try {
                if (groceryMode) {
                    val res = ApiClient.fetchGrocerySearch(term.trim())
                    groceryShopResults = res.shops
                    groceryProductResults = res.products
                } else {
                    results = ApiClient.fetchRestaurants(term.trim())
                }
                searched = true
                lastSearchKey = key
            } catch (e: ApiException) {
                error = friendlyError(e.code)
            } catch (e: Exception) {
                error = e.message ?: "Search failed"
            } finally {
                loading = false
            }
        }
    }

    LaunchedEffect(Unit) {
        runCatching { featured = ApiClient.fetchRestaurants("") }
    }

    // Home search-bar handoff: populate + auto-execute, then focus the input
    // so the keyboard opens on Search. Keyed by tick so re-tapping Home's
    // pill with the same text re-runs (dedupe inside doSearch still applies).
    LaunchedEffect(pendingSearch) {
        val handoff = pendingSearch ?: return@LaunchedEffect
        if (handoff.first.isNotBlank()) {
            doSearch(handoff.first)
        }
        runCatching { searchFocusRequester.requestFocus() }
    }

    LaunchedEffect(groceryMode) {
        if (groceryMode && groceryFeatured.isEmpty()) {
            runCatching { groceryFeatured = ApiClient.fetchGroceryShops() }
        }
    }

    val listState = rememberLazyListState()
    val headerCollapse = rememberHeaderCollapseProgress(listState)

    Column(modifier = Modifier.fillMaxSize().background(CreamBg)) {
        FoodBuzzAppHeader(
            title = "Search",
            titleIcon = FoodBuzzIcons.Search,
            onBellClick = onOpenOrders,
            onAvatarClick = onOpenAccount,
            collapseProgress = headerCollapse,
            bottomContent = {
                Column(modifier = Modifier.padding(horizontal = 16.dp)) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = { Text("Search FoodBuzz", color = Color(0xFF9A909D)) },
                    leadingIcon = { FoodBuzzIcon(FoodBuzzIcons.Search, tint = Color(0xFF756B78), size = 19.dp) },
                    trailingIcon = {
                        if (query.isNotBlank()) {
                            TextButton(onClick = { doSearch(query) }) { Text("Go", color = PandaPink, fontWeight = FontWeight.Bold) }
                        }
                    },
                    singleLine = true,
                    shape = RoundedCornerShape(50.dp),
                    colors = TextFieldDefaults.colors(
                        focusedContainerColor = Color.White,
                        unfocusedContainerColor = Color.White,
                        focusedIndicatorColor = Color.Transparent,
                        unfocusedIndicatorColor = Color.Transparent,
                    ),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { doSearch(query) }),
                    modifier = Modifier.fillMaxWidth().focusRequester(searchFocusRequester),
                )
                    Spacer(Modifier.height(14.dp))
                }
            },
        )

        Row(
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(
                modifier = Modifier.weight(1f).clip(RoundedCornerShape(999.dp))
                    .background(if (!groceryMode) Maroon else Color.White)
                    .border(1.dp, if (!groceryMode) Maroon else Color(0xFFF0E2D6), RoundedCornerShape(999.dp))
                    .clickable {
                        if (groceryMode) {
                            groceryMode = false
                            if (searched) doSearch(query)
                        }
                    }
                    .padding(vertical = 12.dp),
                contentAlignment = Alignment.Center,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    FoodBuzzIcon(FoodBuzzIcons.Fork, tint = if (!groceryMode) Color.White else Maroon, size = 16.dp)
                    Spacer(Modifier.width(6.dp))
                    Text(
                        "Restaurants",
                        fontWeight = FontWeight.Bold,
                        color = if (!groceryMode) Color.White else Color(0xFF4A4450),
                        fontSize = 13.5.sp,
                    )
                }
            }
            Box(
                modifier = Modifier.weight(1f).clip(RoundedCornerShape(999.dp))
                    .background(if (groceryMode) Maroon else Color.White)
                    .border(1.dp, if (groceryMode) Maroon else Color(0xFFF0E2D6), RoundedCornerShape(999.dp))
                    .clickable {
                        if (!groceryMode) {
                            groceryMode = true
                            if (searched) doSearch(query)
                        }
                    }
                    .padding(vertical = 12.dp),
                contentAlignment = Alignment.Center,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    FoodBuzzIcon(FoodBuzzIcons.Grocery, tint = if (groceryMode) Color.White else Maroon, size = 16.dp)
                    Spacer(Modifier.width(6.dp))
                    Text(
                        "Grocery",
                        fontWeight = FontWeight.SemiBold,
                        color = if (groceryMode) Color.White else Color(0xFF4A4450),
                        fontSize = 13.5.sp,
                    )
                }
            }
        }

        LazyColumn(
            state = listState,
            modifier = Modifier.weight(1f).fillMaxWidth().imePadding(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            if (searched) {
                item {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Results for “${query}”", fontSize = 17.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                        TextButton(onClick = {
                            searched = false
                            results = emptyList()
                            groceryShopResults = emptyList()
                            groceryProductResults = emptyList()
                        }) { Text("Clear") }
                    }
                }
                when {
                    loading -> item { Box(modifier = Modifier.fillMaxWidth().height(400.dp), contentAlignment = Alignment.Center) { BrandLoader() } }
                    error != null -> item { ErrorText(error) }
                    groceryMode -> {
                        if (groceryShopResults.isEmpty() && groceryProductResults.isEmpty()) {
                            item { Text("No grocery results for “${query}”. Try rice, snacks or drinks.", color = Color(0xFF756B78)) }
                        } else {
                            if (groceryShopResults.isNotEmpty()) {
                                item { Text("Shops", fontSize = 15.sp, fontWeight = FontWeight.ExtraBold, color = Color(0xFF390014)) }
                                items(groceryShopResults, key = { "gshop-" + it.id }) { shop ->
                                    SearchRestaurantRow(restaurant = shop, onClick = { onOpenRestaurant(shop) })
                                }
                            }
                            if (groceryProductResults.isNotEmpty()) {
                                item { Text("Products", fontSize = 15.sp, fontWeight = FontWeight.ExtraBold, color = Color(0xFF390014)) }
                                items(groceryProductResults, key = { "gprod-" + it.id }) { product ->
                                    SearchGroceryProductRow(product = product, onClick = {
                                        onOpenRestaurant(
                                            RestaurantSummary(
                                                id = product.shopId,
                                                name = product.shopName,
                                                description = null,
                                                imageUrl = product.shopImageUrl,
                                                addressText = null,
                                                deliveryMode = "both",
                                                ratingAvg = 0.0,
                                                ratingCount = 0,
                                                minOrderPoisha = 0,
                                                businessType = "grocery",
                                            ),
                                        )
                                    })
                                }
                            }
                        }
                    }
                    results.isEmpty() -> item { Text("No restaurants match “${query}”. Try biryani, burger or coffee.", color = Color(0xFF756B78)) }
                    else -> items(results, key = { it.id }) { restaurant ->
                        SearchRestaurantRow(restaurant = restaurant, onClick = { onOpenRestaurant(restaurant) })
                    }
                }
            } else if (groceryMode) {
                item {
                    Column {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            FoodBuzzIcon(FoodBuzzIcons.Grocery, tint = Maroon, size = 18.dp)
                            Spacer(Modifier.width(6.dp))
                            Text("Grocery shops", fontSize = 17.sp, fontWeight = FontWeight.ExtraBold)
                        }
                        Spacer(Modifier.height(10.dp))
                        if (groceryFeatured.isEmpty()) {
                            Text("No grocery shops yet — check back soon.", color = Color(0xFF756B78))
                        } else {
                            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                groceryFeatured.take(6).forEach { shop ->
                                    SearchRestaurantRow(restaurant = shop, onClick = { onOpenRestaurant(shop) })
                                }
                            }
                        }
                        Spacer(Modifier.height(18.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            FoodBuzzIcon(FoodBuzzIcons.Flame, tint = BrandOrange, size = 18.dp)
                            Spacer(Modifier.width(7.dp))
                            Text("Popular searches in shops", fontSize = 16.sp, fontWeight = FontWeight.ExtraBold)
                        }
                        Spacer(Modifier.height(10.dp))
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(POPULAR_SHOP_SEARCHES) { term ->
                                SearchChip(term) { doSearch(term) }
                            }
                        }
                    }
                }
            } else {
                item {
                    Column {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            FoodBuzzIcon(FoodBuzzIcons.Fork, tint = Maroon, size = 18.dp)
                            Spacer(Modifier.width(6.dp))
                            Text("Cuisines", fontSize = 17.sp, fontWeight = FontWeight.ExtraBold)
                        }
                        Spacer(Modifier.height(10.dp))
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                            items(HOME_CATEGORIES, key = { it.label }) { category ->
                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    modifier = Modifier.clickable { doSearch(category.keyword) },
                                ) {
                                    Box(
                                        modifier = Modifier.size(64.dp).clip(CircleShape).background(Color.White)
                                            .border(1.dp, Color(0xFFE9E0D4), CircleShape),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        FoodBuzzIcon(category.iconRes, contentDescription = category.label, tint = Maroon, size = 38.dp)
                                    }
                                    Spacer(Modifier.height(5.dp))
                                    Text(category.label, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                }
                            }
                        }
                    }
                }
                if (featured.isNotEmpty()) {
                    item {
                        Column {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                FoodBuzzIcon(FoodBuzzIcons.Star, tint = BrandGold, size = 18.dp)
                                Spacer(Modifier.width(6.dp))
                                Text("Featured on FoodBuzz", fontSize = 17.sp, fontWeight = FontWeight.ExtraBold)
                            }
                            Spacer(Modifier.height(10.dp))
                            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                featured.take(6).chunked(2).forEach { pair ->
                                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
                                        pair.forEach { restaurant ->
                                            Column(
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .clip(RoundedCornerShape(18.dp))
                                                    .background(Color.White)
                                                    .border(1.dp, Color(0xFFF0E2D6), RoundedCornerShape(18.dp))
                                                    .clickable { onOpenRestaurant(restaurant) },
                                            ) {
                                                Box(
                                                    modifier = Modifier.fillMaxWidth().height(92.dp)
                                                        .background(Brush.horizontalGradient(listOf(PandaPinkDark, PandaPink))),
                                                    contentAlignment = Alignment.Center,
                                                ) {
                                                    FoodBuzzIcon(categoryIconRes(restaurant), contentDescription = null, tint = Color.White, size = 48.dp)
                                                    if (!restaurant.imageUrl.isNullOrBlank()) {
                                                        AsyncImage(
                                                            model = com.foodbuzz.data.ApiClient.absoluteImageUrl(restaurant.imageUrl),
                                                            contentDescription = restaurant.name,
                                                            contentScale = ContentScale.Crop,
                                                            modifier = Modifier.fillMaxSize(),
                                                        )
                                                    }
                                                }
                                                Column(modifier = Modifier.padding(10.dp)) {
                                                    Text(restaurant.name, fontWeight = FontWeight.Bold, fontSize = 14.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                                        FoodBuzzIcon(FoodBuzzIcons.Star, tint = BrandGold, size = 12.dp)
                                                        Text(
                                                            " ${restaurant.ratingAvg} · Min ${formatTaka(restaurant.minOrderPoisha)}",
                                                            fontSize = 12.sp,
                                                            color = Color(0xFF756B78),
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                        if (pair.size == 1) Spacer(Modifier.weight(1f))
                                    }
                                }
                            }
                        }
                    }
                }
                item {
                    Column {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            FoodBuzzIcon(FoodBuzzIcons.Flame, tint = BrandOrange, size = 18.dp)
                            Spacer(Modifier.width(7.dp))
                            Text("Popular searches in restaurants", fontSize = 16.sp, fontWeight = FontWeight.ExtraBold)
                        }
                        Spacer(Modifier.height(10.dp))
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(POPULAR_RESTAURANT_SEARCHES) { term ->
                                SearchChip(term) { doSearch(term) }
                            }
                        }
                        Spacer(Modifier.height(18.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            FoodBuzzIcon(FoodBuzzIcons.Store, tint = Maroon, size = 18.dp)
                            Spacer(Modifier.width(7.dp))
                            Text("Popular searches in shops", fontSize = 16.sp, fontWeight = FontWeight.ExtraBold)
                        }
                        Spacer(Modifier.height(10.dp))
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(POPULAR_SHOP_SEARCHES) { term ->
                                SearchChip(term) {
                                    groceryMode = true
                                    doSearch(term)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SearchGroceryProductRow(product: ApiClient.GrocerySearchProduct, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(Color.White)
            .border(1.dp, Color(0xFFE9E0D4), RoundedCornerShape(18.dp))
            .clickable(onClick = onClick)
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier.size(56.dp).clip(RoundedCornerShape(14.dp))
                .background(Color(0xFFF8EFD9)),
            contentAlignment = Alignment.Center,
        ) {
            FoodBuzzIcon(FoodBuzzIcons.Grocery, contentDescription = null, tint = Maroon, size = 28.dp)
            if (!product.imageUrl.isNullOrBlank()) {
                AsyncImage(
                    model = ApiClient.absoluteImageUrl(product.imageUrl),
                    contentDescription = product.name,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize().clip(RoundedCornerShape(14.dp)),
                )
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(product.name, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(product.shopName, fontSize = 12.sp, color = Color(0xFF756B78), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(formatTaka(product.pricePoisha), fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = Color(0xFF390014))
        }
        Text("›", fontSize = 24.sp, color = Color(0xFF9A909D))
    }
}

@Composable
private fun SearchChip(term: String, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(Color.White)
            .border(1.dp, Color(0xFFE9E0D4), RoundedCornerShape(999.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 15.dp, vertical = 9.dp),
    ) {
        Text(term, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, color = Color(0xFF756B78))
    }
}

@Composable
private fun SearchRestaurantRow(restaurant: RestaurantSummary, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(Color.White)
            .border(1.dp, Color(0xFFE9E0D4), RoundedCornerShape(18.dp))
            .clickable(onClick = onClick)
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier.size(56.dp).clip(RoundedCornerShape(14.dp))
                .background(Brush.horizontalGradient(listOf(PandaPinkDark, PandaPink))),
            contentAlignment = Alignment.Center,
        ) {
            FoodBuzzIcon(categoryIconRes(restaurant), contentDescription = null, tint = Maroon, size = 32.dp)
            if (!restaurant.imageUrl.isNullOrBlank()) {
                AsyncImage(
                    model = com.foodbuzz.data.ApiClient.absoluteImageUrl(restaurant.imageUrl),
                    contentDescription = restaurant.name,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize().clip(RoundedCornerShape(14.dp)),
                )
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(restaurant.name, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Row(verticalAlignment = Alignment.CenterVertically) {
                RatingRow(ratingAvg = restaurant.ratingAvg, ratingCount = restaurant.ratingCount)
                Spacer(Modifier.width(6.dp))
                Text(
                    "• Min ${formatTaka(restaurant.minOrderPoisha)} • ${deliveryModeLabel(restaurant.deliveryMode)}",
                    fontSize = 12.5.sp,
                    color = Color(0xFF756B78),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Text("›", fontSize = 24.sp, color = Color(0xFF9A909D))
    }
}

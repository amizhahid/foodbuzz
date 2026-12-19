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
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.foodbuzz.data.ApiClient
import com.foodbuzz.data.ApiException
import com.foodbuzz.data.MenuItem
import com.foodbuzz.data.RestaurantSummary
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

// Shared brush instances: allocating a gradient per list item per
// recomposition churns shader objects during scroll; these are constant.
private val GroceryPlaceholderBrush = Brush.horizontalGradient(listOf(Color(0xFFFB923C), PandaPink))
private val GroceryGoldOrangeBrush = Brush.horizontalGradient(listOf(BrandGold, BrandOrange))
private val ShopThumbBrush = Brush.horizontalGradient(listOf(PandaPinkDark, PandaPink))

/**
 * Grocery tab (foodpanda-style): shop-style browsing over the same catalog —
 * grocery businesses act as shops and their products are added to the
 * shared cart. Category chips are server-side typed filters (cuisine
 * param on /v1/grocery/shops); both variants use this typed path.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GroceryScreen(
    onOpenRestaurant: (RestaurantSummary) -> Unit,
    onOpenCart: () -> Unit,
    onOpenOrders: (() -> Unit)? = null,
    onOpenAccount: (() -> Unit)? = null,
    onCartCountChanged: (Int) -> Unit = {},
    onCartConfirmed: (com.foodbuzz.data.CartState) -> Unit = {},
    isActive: Boolean = true,
) {
    var shops by remember { mutableStateOf<List<RestaurantSummary>>(emptyList()) }
    var featuredShop by remember { mutableStateOf<RestaurantSummary?>(null) }
    var productsShop by remember { mutableStateOf<RestaurantSummary?>(null) }
    var products by remember { mutableStateOf<List<MenuItem>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var groceryCuisine by remember { mutableStateOf<String?>(null) }
    var busyItemId by remember { mutableStateOf<String?>(null) }
    var addedNote by remember { mutableStateOf<String?>(null) }
    var favoriteIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    val scope = rememberCoroutineScope()
    // Pull-to-refresh (same pattern as the Food homepage): separate from the
    // initial `loading` flag so refreshing never hides existing content.
    var refreshing by remember { mutableStateOf(false) }
    var refreshError by remember { mutableStateOf<String?>(null) }
    val ptrState = rememberPullToRefreshState()

    var savingFavorite by remember { mutableStateOf(false) }
    LaunchedEffect(isActive, savingFavorite) {
        if (isActive && !savingFavorite) {
            try {
                favoriteIds = ApiClient.fetchUnifiedFavorites().grocery.map { it.id }.toSet()
            } catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (_: Exception) { addedNote = "Couldn't refresh favourites" }
        }
    }

    /**
     * Grocery data load. With [isRefresh] = false this is the initial/category
     * load (drives the full-screen loader only while no content exists);
     * with true (pull-to-refresh) existing shops/products/category stay
     * visible and a failure is reported via the return value instead of the
     * section error state. Returns false when the fetch failed.
     * CancellationException is always rethrown (never an error state).
     */
    suspend fun loadGrocery(isRefresh: Boolean): Boolean {
        var ok = true
        if (!isRefresh) {
            // New attempt: clear any stale error (a cancelled previous fetch
            // must never leave one behind); show the loader only when there
            // is no content yet, so category switches keep shops visible.
            error = null
            if (shops.isEmpty()) loading = true
        }
        try {
            // Typed grocery experience (both variants): backend-enforced
            // grocery shops + their products (same cart/checkout/order pipeline).
            val all = ApiClient.fetchGroceryShops(groceryCuisine)
            shops = all
            featuredShop = all.firstOrNull()
            // Featured products come from the first shop in list order that
            // actually has available items. The first shop may be an empty
            // storefront (categories but no products yet — e.g. FoodBuzz
            // Mart on staging), which must not hide the section when later
            // shops have products. Probing is bounded; if every probe
            // fails, the first failure surfaces as the screen error (the
            // previous behavior for the featured shop).
            // Probe concurrently (bounded to 10 shops): worst case is one
            // round of fetches instead of a sequential sum, and list order
            // still decides which shop's products feature.
            val candidates = all.take(10)
            val probeResults = coroutineScope {
                candidates.map { candidate ->
                    async {
                        runCatching {
                            ApiClient.fetchGroceryShop(candidate.id).items
                        }
                    }
                }.awaitAll()
            }
            var firstError: Exception? = null
            var anySuccess = false
            var loaded: Pair<RestaurantSummary, List<MenuItem>>? = null
            for ((candidate, result) in candidates.zip(probeResults)) {
                result.fold(
                    onSuccess = { items ->
                        anySuccess = true
                        if (loaded == null) {
                            val available = items.filter { it.isAvailable }
                            if (available.isNotEmpty()) loaded = candidate to available.take(12)
                        }
                    },
                    onFailure = { e ->
                        if (e is kotlinx.coroutines.CancellationException) throw e
                        if (firstError == null) firstError = e as? Exception ?: Exception(e)
                    },
                )
            }
            if (loaded != null) {
                productsShop = loaded.first
                products = loaded.second
            } else {
                productsShop = null
                products = emptyList()
                if (!anySuccess) firstError?.let { throw it }
            }
        } catch (e: ApiException) {
            ok = false
            if (!(isRefresh && shops.isNotEmpty())) error = friendlyError(e.code)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            ok = false
            if (!(isRefresh && shops.isNotEmpty())) error = e.message ?: "Couldn't load shops"
        } finally {
            // A superseded effect must not clear the loader owned by its
            // replacement (rapid category switching).
            if (!isRefresh && currentCoroutineContext().isActive) loading = false
        }
        return ok
    }

    LaunchedEffect(groceryCuisine) {
        // Bound the load: a stalled connection must never leave the loader
        // spinning (loadGrocery's finally is skipped when its block times
        // out, so reset loader/error here; outer cancellation still throws).
        val ok = withTimeoutOrNull(30_000) { loadGrocery(isRefresh = false) }
        if (ok == null) {
            if (shops.isEmpty()) {
                error = "Couldn't reach the server — check your connection and try again."
            }
            loading = false
        }
    }

    /**
     * Pull-to-refresh for the Grocery tab only: reloads shops + featured
     * products for the currently selected category, keeping content and
     * scroll position visible. Guarded against concurrent runs and the
     * initial load; failures preserve content with one small note.
     */
    fun pullToRefresh() {
        if (refreshing || loading) return
        refreshing = true
        refreshError = null
        scope.launch {
            var failed = false
            try {
                // Hard bound: a hung request must never leave `refreshing`
                // stuck true (indicator forever). withTimeoutOrNull returns
                // null on timeout (outer coroutine stays active, so the
                // finally below always runs and resets the indicator).
                val completed = withTimeoutOrNull(20_000) { loadGrocery(isRefresh = true) }
                if (completed == null || !completed) failed = true
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } finally {
                refreshing = false
                if (failed && shops.isNotEmpty()) {
                    refreshError = "Couldn't refresh — showing previous results"
                }
            }
        }
    }

    LaunchedEffect(refreshError) {
        val msg = refreshError ?: return@LaunchedEffect
        kotlinx.coroutines.delay(4_000)
        if (refreshError == msg) refreshError = null
    }

    val listState = rememberLazyListState()
    val headerCollapse = rememberHeaderCollapseProgress(listState)

    // Server-filtered by typed global category (cuisine param): the list
    // as returned is exactly what this category shows (both variants).
    val visibleShops = shops

    Column(modifier = Modifier.fillMaxSize().background(CreamBg)) {
        // ── Burgundy header: mini brand row + screen title ───────────
        FoodBuzzAppHeader(
            title = "Grocery",
            titleIcon = FoodBuzzIcons.Grocery,
            subtitle = "Everyday essentials from nearby shops",
            onBellClick = onOpenOrders,
            onAvatarClick = onOpenAccount,
            collapseProgress = headerCollapse,
        )

        PullToRefreshBox(
            isRefreshing = refreshing,
            onRefresh = { pullToRefresh() },
            state = ptrState,
            indicator = {
                PullToRefreshDefaults.Indicator(
                    state = ptrState,
                    isRefreshing = refreshing,
                    modifier = Modifier.align(Alignment.TopCenter),
                    containerColor = Color.White,
                    color = Maroon,
                )
            },
            modifier = Modifier.weight(1f).fillMaxWidth(),
        ) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            refreshError?.let { msg ->
                item(key = "grocery-refresh-error") {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(Color(0xFFFFF3D9))
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                    ) {
                        Text(
                            msg,
                            fontSize = 12.5.sp,
                            color = Color(0xFF756B78),
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            "Dismiss",
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = Maroon,
                            modifier = Modifier.clickable { refreshError = null }.padding(6.dp),
                        )
                    }
                }
            }

            item {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(listOf(null to "All", "healthy" to "Healthy", "drinks" to "Drinks", "snacks" to "Snacks", "desserts" to "Desserts")) { (cuisineId, label) ->
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(if (groceryCuisine == cuisineId) BrandGold else Color.White)
                                .border(1.dp, if (groceryCuisine == cuisineId) BrandGold else Color(0xFFF0E2D6), RoundedCornerShape(999.dp))
                                .clickable { groceryCuisine = cuisineId }
                                .padding(horizontal = 15.dp, vertical = 9.dp),
                        ) {
                            Text(
                                label,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = if (groceryCuisine == cuisineId) Color(0xFF390014) else Color(0xFF6B6159),
                            )
                        }
                    }
                }
            }

            when {
                loading -> item {
                    Box(Modifier.fillMaxWidth().height(440.dp), contentAlignment = Alignment.Center) {
                        BrandLoader()
                    }
                }
                error != null -> item { ErrorText(error) }
                else -> {
                    featuredShop?.let { shop ->
                        item {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(134.dp)
                                    .clip(RoundedCornerShape(22.dp))
                                    .background(MaroonGradient)
                                    .clickable { onOpenRestaurant(shop) },
                            ) {
                                Column(
                                    modifier = Modifier.weight(1.05f).fillMaxHeight().padding(start = 16.dp, top = 14.dp, bottom = 14.dp),
                                    verticalArrangement = Arrangement.Center,
                                ) {
                                    Text(
                                        shop.name,
                                        fontSize = 19.sp,
                                        fontWeight = FontWeight.ExtraBold,
                                        color = Color.White,
                                        lineHeight = 23.sp,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Spacer(Modifier.height(6.dp))
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        FoodBuzzIcon(FoodBuzzIcons.Star, tint = BrandGold, size = 13.dp)
                                        Text(
                                            " ${shop.ratingAvg} · Min ${formatTaka(shop.minOrderPoisha)}",
                                            fontSize = 12.5.sp,
                                            color = Color.White.copy(alpha = 0.92f),
                                        )
                                    }
                                    Spacer(Modifier.height(3.dp))
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        FoodBuzzIcon(FoodBuzzIcons.Scooter, tint = BrandGold, size = 16.dp)
                                        Spacer(Modifier.width(5.dp))
                                        Text(
                                            deliveryModeLabel(shop.deliveryMode),
                                            fontSize = 12.5.sp,
                                            color = Color.White.copy(alpha = 0.9f),
                                        )
                                    }
                                }
                                Box(
                                    modifier = Modifier.weight(0.95f).fillMaxHeight(),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    FoodBuzzIcon(categoryIconRes(shop), contentDescription = null, tint = Color.White, size = 52.dp)
                                    val heroUrl = com.foodbuzz.data.ApiClient.shopCoverImageUrl(shop)
                                    if (!heroUrl.isNullOrBlank()) {
                                        AsyncImage(
                                            model = com.foodbuzz.data.ApiClient.absoluteImageUrl(heroUrl),
                                            contentDescription = shop.name,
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
                                                        Color(0xFF390014).copy(alpha = 0.9f),
                                                        Color(0xFF390014).copy(alpha = 0.2f),
                                                        Color.Transparent,
                                                    ),
                                                ),
                                            ),
                                    )
                                }
                            }
                        }
                    }

                    if (products.isNotEmpty()) {
                        item {
                            Column {
                                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                                    FoodBuzzIcon(FoodBuzzIcons.Gift, tint = Maroon, size = 19.dp)
                                    Spacer(Modifier.width(6.dp))
                                    Text("Featured products", fontSize = 17.sp, fontWeight = FontWeight.ExtraBold, modifier = Modifier.weight(1f))
                                    Text(
                                        "See All →",
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = BrandOrange,
                                        modifier = Modifier.clickable { (productsShop ?: featuredShop)?.let { onOpenRestaurant(it) } }.padding(4.dp),
                                    )
                                }
                                Spacer(Modifier.height(10.dp))
                                LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                    items(products, key = { it.id }) { item ->
                                        Column(
                                            modifier = Modifier
                                                .width(152.dp)
                                                .clip(RoundedCornerShape(20.dp))
                                                .background(Color.White)
                                                .border(1.dp, Color(0xFFF0E2D6), RoundedCornerShape(20.dp)),
                                        ) {
                                            Box(
                                                modifier = Modifier.fillMaxWidth().height(94.dp)
                                                    .background(GroceryPlaceholderBrush),
                                                contentAlignment = Alignment.Center,
                                            ) {
                                                FoodBuzzIcon(dishIconRes(item.name), contentDescription = null, tint = Color.White, size = 44.dp)
                                                if (!item.imageUrl.isNullOrBlank()) {
                                                    AsyncImage(
                                                        model = com.foodbuzz.data.ApiClient.absoluteImageUrl(item.imageUrl),
                                                        contentDescription = item.name,
                                                        contentScale = ContentScale.Crop,
                                                        modifier = Modifier.fillMaxSize(),
                                                    )
                                                }
                                            }
                                            Column(modifier = Modifier.padding(10.dp)) {
                                            Text(
                                                item.name,
                                                fontSize = 13.5.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.height(34.dp),
                                            )
                                            Spacer(Modifier.height(2.dp))
                                            Text(formatTaka(item.pricePoisha), fontSize = 14.sp, fontWeight = FontWeight.ExtraBold, color = Color(0xFF24132F))
                                            Spacer(Modifier.height(8.dp))
                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .clip(RoundedCornerShape(999.dp))
                                                    .background(GroceryGoldOrangeBrush)
                                                    .clickable(enabled = busyItemId != item.id) {
                                                        busyItemId = item.id
                                                        scope.launch {
                                                            try {
                                                                val cart = ApiClient.addToCart(item.id, 1, null, emptyList(), java.util.UUID.randomUUID().toString())
                                                                onCartConfirmed(cart)
                                                                onCartCountChanged(cart.itemCount)
                                                                addedNote = "${item.name} added — tap Carts to check out"
                                                            } catch (e: ApiException) {
                                                                addedNote = friendlyError(e.code)
                                                            } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
                                                                addedNote = e.message ?: "Couldn't add item"
                                                            } finally {
                                                                busyItemId = null
                                                            }
                                                        }
                                                    }
                                                    .padding(vertical = 10.dp),
                                                horizontalArrangement = Arrangement.Center,
                                                verticalAlignment = Alignment.CenterVertically,
                                            ) {
                                                if (busyItemId != item.id) {
                                                    FoodBuzzIcon(FoodBuzzIcons.Carts, tint = Color(0xFF390014), size = 15.dp)
                                                    Spacer(Modifier.width(5.dp))
                                                }
                                                Text(
                                                    if (busyItemId == item.id) "Adding…" else "Add",
                                                    fontSize = 13.sp,
                                                    fontWeight = FontWeight.ExtraBold,
                                                    color = Color(0xFF390014),
                                                )
                                            }
                                            Text(
                                                if (item.id in favoriteIds) "♥ Saved" else "♡ Save to favourites",
                                                color = Maroon,
                                                fontSize = 11.sp,
                                                modifier = Modifier.fillMaxWidth().clickable(enabled = !savingFavorite) {
                                                    savingFavorite = true
                                                    scope.launch {
                                                        try {
                                                            if (item.id in favoriteIds) ApiClient.removeProductFavorite("grocery",item.id)
                                                            else ApiClient.addProductFavorite("grocery",item.id)
                                                            favoriteIds = if (item.id in favoriteIds) favoriteIds-item.id else favoriteIds+item.id
                                                        } catch (e: kotlinx.coroutines.CancellationException) { throw e }
                                                        catch(e:Exception) { addedNote=e.message ?: "Couldn't update favourite" }
                                                        finally { savingFavorite = false }
                                                    }
                                                }.padding(top=7.dp),
                                            )
                                            }
                                        }
                                    }
                                }
                                addedNote?.let {
                                    Spacer(Modifier.height(8.dp))
                                    Text(it, fontSize = 13.sp, color = PandaPink, fontWeight = FontWeight.SemiBold, modifier = Modifier.clickable { onOpenCart() })
                                }
                            }
                        }
                    }

                    item {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            FoodBuzzIcon(FoodBuzzIcons.Store, tint = Maroon, size = 19.dp)
                            Spacer(Modifier.width(6.dp))
                            Text("All shops", fontSize = 17.sp, fontWeight = FontWeight.ExtraBold)
                        }
                    }
                    if (visibleShops.isEmpty()) {
                        item {
                            Text(
                                if (groceryCuisine == null) {
                                    "No grocery shops yet — check back soon."
                                } else {
                                    "No shops in this category yet."
                                },
                                color = Color(0xFF6B6159),
                            )
                        }
                    }
                    items(visibleShops, key = { it.id }) { shop ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(18.dp))
                                .background(Color.White)
                                .border(1.dp, Color(0xFFF0E2D6), RoundedCornerShape(18.dp))
                                .clickable { onOpenRestaurant(shop) }
                                .padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(
                                modifier = Modifier.size(54.dp).clip(RoundedCornerShape(14.dp))
                                    .background(ShopThumbBrush),
                                contentAlignment = Alignment.Center,
                            ) {
                                FoodBuzzIcon(categoryIconRes(shop), contentDescription = null, tint = Maroon, size = 30.dp)
                                val thumbUrl = com.foodbuzz.data.ApiClient.shopLogoImageUrl(shop)
                                if (!thumbUrl.isNullOrBlank()) {
                                    AsyncImage(
                                        model = com.foodbuzz.data.ApiClient.absoluteImageUrl(thumbUrl),
                                        contentDescription = shop.name,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.fillMaxSize().clip(RoundedCornerShape(14.dp)),
                                    )
                                }
                            }
                            Spacer(Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(shop.name, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    RatingRow(ratingAvg = shop.ratingAvg, ratingCount = shop.ratingCount)
                                    Spacer(Modifier.width(6.dp))
                                    Text("• Min ${formatTaka(shop.minOrderPoisha)}", fontSize = 12.5.sp, color = Color(0xFF6B6159), maxLines = 1)
                                }
                            }
                            Text("›", fontSize = 24.sp, color = Color(0xFF9A8B84))
                        }
                    }
                }
            }
            item { Spacer(Modifier.height(8.dp)) }
        }
        }
    }
}

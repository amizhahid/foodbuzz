package com.foodbuzz.ui

import android.content.Intent
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.foodbuzz.data.HomeCoupon
import com.foodbuzz.R
import com.foodbuzz.data.ApiClient
import com.foodbuzz.data.ApiException
import com.foodbuzz.data.CartItem
import com.foodbuzz.data.MenuData
import com.foodbuzz.data.MenuItem
import com.foodbuzz.data.ReviewsData
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

private data class PendingAdd(
    val menuItemId: String,
    val qty: Int,
    val note: String?,
    val optionIds: List<String>,
)

private enum class RestaurantTab { Menu, Offers, Reviews, Info }

/**
 * Restaurant detail (reference-style): cover photo with back/favourite/share
 * overlays, overlapping info card with real stats, Menu/Offers/Reviews/Info
 * tabs, category chips, item rows with quantity steppers tied to the real
 * cart, and a sticky View-cart bar.
 */

/**
 * Builds menu detail sections from parsed menu data: global categories first
 * (in global order), then deactivated-global leftovers by their payload name,
 * then restaurant-local categories, then uncategorized items under "Popular".
 * Only non-empty sections are returned, so category chips derived from the
 * sections never show empty filters.
 *
 * Ids are normalized defensively: org.json can surface JSON-null as the
 * literal string "null" through optString parse paths, and such values must
 * count as absent — an item with no global assignment must fall through to
 * its local category, never collapse into an "Other" bucket.
 */
internal fun menuSections(
    items: List<com.foodbuzz.data.MenuItem>,
    categories: List<com.foodbuzz.data.MenuCategory>,
    globalCategories: List<com.foodbuzz.data.GlobalCategory>,
): List<Pair<String, List<com.foodbuzz.data.MenuItem>>> {
    fun cleanTitle(raw: String?): String? =
        raw?.trim()?.takeIf { it.isNotBlank() && !it.equals("null", ignoreCase = true) }
    fun normId(raw: String?): String? =
        raw?.trim()?.takeIf {
            it.isNotBlank() && !it.equals("null", ignoreCase = true) && !it.equals("undefined", ignoreCase = true)
        }

    return buildList {
        val assignedGlobalIds = mutableSetOf<String>()
        for (global in globalCategories) {
            val gid = normId(global.id) ?: continue
            val group = items.filter { normId(it.globalCategoryId) == gid }
            if (group.isNotEmpty()) {
                add((cleanTitle(global.name) ?: "Other") to group)
                assignedGlobalIds += group.map { it.id }
            }
        }
        val leftoverGlobal = items.filter { normId(it.globalCategoryId) != null && it.id !in assignedGlobalIds }
        for ((gName, group) in leftoverGlobal.groupBy { cleanTitle(it.globalCategoryName) ?: "Other" }) {
            add(gName to group)
        }
        for (category in categories) {
            val cid = normId(category.id) ?: continue
            val group = items.filter { normId(it.globalCategoryId) == null && normId(it.categoryId) == cid }
            if (group.isNotEmpty()) add((cleanTitle(category.name) ?: "Other") to group)
        }
        val knownIds = categories.mapNotNull { normId(it.id) }.toSet()
        val other = items.filter {
            normId(it.globalCategoryId) == null && (normId(it.categoryId) == null || normId(it.categoryId) !in knownIds)
        }
        if (other.isNotEmpty()) add("Popular" to other)
    }
}

/** Sections visible under the selected category chip (null selection = All). */
internal fun visibleMenuSections(
    sections: List<Pair<String, List<com.foodbuzz.data.MenuItem>>>,
    selectedCategory: String?,
): List<Pair<String, List<com.foodbuzz.data.MenuItem>>> =
    if (selectedCategory == null) sections else sections.filter { it.first == selectedCategory }

// ── Restaurant / grocery shop detail ─────────────────────────────────────

private val PromoFreeDeliveryBrush = Brush.horizontalGradient(listOf(BrandOrange, Color(0xFFF25C05)))

@Composable
fun RestaurantScreen(
    restaurantId: String,
    onBack: () -> Unit,
    onOpenCart: () -> Unit,
    onOpenOrders: (() -> Unit)? = null,
    onOpenAccount: (() -> Unit)? = null,
    cartState: com.foodbuzz.data.CartState?,
    onCartStateChange: (com.foodbuzz.data.CartState) -> Unit,
    sync: CartQuantitySync,
) {
    var menu by remember { mutableStateOf<MenuData?>(null) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    val cartByMenuItem = remember(cartState) {
        cartState?.items?.filter { it.isPlainLine() }?.associateBy { it.menuItemId } ?: emptyMap()
    }
    var isFavourite by remember { mutableStateOf(false) }
    var favoriteFoodIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var savingFavorite by remember { mutableStateOf(false) }
    var reviewsData by remember { mutableStateOf<ReviewsData?>(null) }
    var restaurantCoupons by remember { mutableStateOf<List<HomeCoupon>>(emptyList()) }
    var status by remember { mutableStateOf<String?>(null) }
    var selectedItem by remember { mutableStateOf<MenuItem?>(null) }
    var pendingAdd by remember { mutableStateOf<PendingAdd?>(null) }
    var selectedTab by remember { mutableStateOf(RestaurantTab.Menu) }
    var reviewSort by remember { mutableStateOf("newest") }
    val remoteConfig by com.foodbuzz.data.RemoteConfigRepository.config.collectAsState()
    val reviewsEnabled = remoteConfig.feature("customer_reviews")
    LaunchedEffect(reviewsEnabled) {
        if (!reviewsEnabled && selectedTab == RestaurantTab.Reviews) selectedTab = RestaurantTab.Menu
    }
    var showWriteReview by remember { mutableStateOf(false) }
    var editingReview by remember { mutableStateOf<com.foodbuzz.data.RestaurantReview?>(null) }
    var deletingReview by remember { mutableStateOf<com.foodbuzz.data.RestaurantReview?>(null) }
    var menuLayoutGrid by rememberSaveable { mutableStateOf(true) }
    var selectedCategory by rememberSaveable { mutableStateOf<String?>(null) }
    val listState = rememberSaveable(saver = LazyListState.Saver) { LazyListState() }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    // Cart state + optimistic sync are shell-owned (see MainActivity):
    // leaving this screen never cancels pending adds, and confirmed
    // responses flow back through onCartStateChange.
    fun applyCart(cart: com.foodbuzz.data.CartState) {
        onCartStateChange(cart)
        sync.noteConfirmed(cart)
    }

    fun displayedQty(menuItemId: String): Int =
        cartByMenuItem[menuItemId]?.let { sync.displayedQty(it) } ?: sync.optimisticAdds[menuItemId] ?: 0

    val priceByMenuItemId = remember(menu?.items) { menu?.items?.associate { it.id to it.pricePoisha } ?: emptyMap() }
    val tickerCount = cartState?.items.orEmpty().sumOf { sync.displayedQty(it) } + sync.optimisticAdds.values.sumOf { it }
    val tickerSubtotal = cartState?.items.orEmpty().sumOf { sync.displayedQty(it) * it.unitPricePoisha } +
        sync.optimisticAdds.entries.sumOf { (menuId, q) -> q * (priceByMenuItemId[menuId] ?: 0) }

    suspend fun performAdd(pending: PendingAdd) {
        try {
            val cart = ApiClient.addToCart(pending.menuItemId, pending.qty, pending.note, pending.optionIds)
            applyCart(cart)
            status = "Added to cart"
            pendingAdd = null
        } catch (e: ApiException) {
            if (e.code == "cart_has_other_restaurant") {
                pendingAdd = pending
            } else {
                error = friendlyError(e.code)
            }
        } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
            error = e.message ?: "Couldn't add item"
        }
    }

    fun addItem(item: MenuItem, qty: Int, note: String?, optionIds: List<String>) {
        if (optionIds.isEmpty() && note.isNullOrBlank()) {
            // Optimistic fast path (no modifier dialog): stepper/ticker
            // update instantly; the POST coalesces in the sync controller.
            error = null
            val existing = cartByMenuItem[item.id]
            if (existing != null) {
                sync.setQty(existing.id, sync.displayedQty(existing) + qty)
            } else {
                sync.tapAdd(item.id, sync.optimisticAdds[item.id] ?: 0, qty)
            }
            return
        }
        val pending = PendingAdd(item.id, qty, note, optionIds)
        scope.launch { performAdd(pending) }
    }

    fun changeQty(item: MenuItem, delta: Int) {
        error = null
        val existing = cartByMenuItem[item.id]
        if (existing != null) {
            sync.tap(existing.id, sync.displayedQty(existing), delta)
        } else {
            sync.tapAdd(item.id, sync.optimisticAdds[item.id] ?: 0, delta)
        }
    }

    fun toggleFoodFavorite(item: MenuItem) {
        if (savingFavorite) return
        savingFavorite = true
        val type = if (menu?.restaurant?.businessType == "grocery") "grocery" else "food"
        scope.launch {
            try {
                if (item.id in favoriteFoodIds) ApiClient.removeProductFavorite(type, item.id)
                else ApiClient.addProductFavorite(type, item.id)
                favoriteFoodIds = if (item.id in favoriteFoodIds) favoriteFoodIds - item.id else favoriteFoodIds + item.id
            } catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (e: Exception) { status = e.message ?: "Couldn't update favourite" }
            finally { savingFavorite = false }
        }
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
            } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
                error = e.message ?: "Couldn't update favourite"
            }
        }
    }

    fun shareRestaurant() {
        val shareIntent = Intent(Intent.ACTION_SEND)
            .setType("text/plain")
            .putExtra(Intent.EXTRA_TEXT, "Check out ${menu?.restaurant?.name ?: "this restaurant"} on FoodBuzz!")
        runCatching {
            context.startActivity(Intent.createChooser(shareIntent, "Share restaurant"))
        }
    }

    fun copyCouponCode(code: String) {
        val clipboard = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
        clipboard.setPrimaryClip(android.content.ClipData.newPlainText("FoodBuzz promo code", code))
        android.widget.Toast.makeText(context, "Code $code copied — apply it in your cart", android.widget.Toast.LENGTH_LONG).show()
    }

    LaunchedEffect(Unit) {
        try {
            menu = ApiClient.fetchMenu(restaurantId)
            // Reviews/coupons are below-fold data: fetch concurrently
            // instead of sequentially behind the menu response.
            val (reviews, coupons) = coroutineScope {
                val reviewsD = async { runCatching { ApiClient.fetchRestaurantReviews(restaurantId) }.getOrNull() }
                val couponsD = async { runCatching { ApiClient.fetchRestaurantCoupons(restaurantId) }.getOrNull() }
                reviewsD.await() to couponsD.await()
            }
            reviewsData = reviews
            restaurantCoupons = coupons ?: emptyList()
        } catch (e: ApiException) {
            error = friendlyError(e.code)
        } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
            error = e.message ?: "Couldn't load menu"
        } finally {
            loading = false
        }
    }

    LaunchedEffect(restaurantId, savingFavorite) {
        if (!savingFavorite) {
            try {
                val saved = ApiClient.fetchUnifiedFavorites()
                isFavourite = saved.restaurants.any { it.id == restaurantId }
                favoriteFoodIds = (saved.food + saved.grocery).map { it.id }.toSet()
            } catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (_: Exception) { status = "Couldn't refresh favourites" }
        }
    }

    val headerCollapse = rememberHeaderCollapseProgress(listState)

    LaunchedEffect(selectedTab, reviewSort) {
        if (selectedTab == RestaurantTab.Reviews) {
            runCatching { reviewsData = ApiClient.fetchRestaurantReviews(restaurantId, reviewSort) }
        }
    }

    fun reviewErrorText(code: String): String = when (code) {
        "no_completed_order" -> "You can review after a delivered order from this restaurant"
        "already_reviewed" -> "You already reviewed this restaurant for that order"
        "order_not_delivered" -> "You can review once your order is delivered"
        else -> friendlyError(code)
    }

    fun refreshReviews() {
        scope.launch { runCatching { reviewsData = ApiClient.fetchRestaurantReviews(restaurantId, reviewSort) } }
    }

    val restaurant = menu?.restaurant

    Column(modifier = Modifier.fillMaxSize().background(CreamBg)) {
        // ── Unified global header: branding + restaurant name (back lives on the cover) ──
        FoodBuzzAppHeader(
            title = restaurant?.name ?: "Restaurant",
            onBellClick = onOpenOrders,
            onAvatarClick = onOpenAccount,
            collapseProgress = if (selectedTab == RestaurantTab.Menu) headerCollapse else 0f,
            compact = true,
        )
        // ── Cover ────────────────────────────────────────────────────
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(100.dp)
                .background(Brush.horizontalGradient(listOf(PandaPinkDark, Color(0xFF3B2548)))),
            contentAlignment = Alignment.Center,
        ) {
            if (restaurant != null) {
                // Illustration fallback stays behind the photo (slow/failed loads never go blank).
                FoodBuzzIcon(categoryIconRes(restaurant), contentDescription = null, tint = Color.White, size = 32.dp)
            }
            val coverUrl = restaurant?.let { ApiClient.shopCoverImageUrl(it) }
            if (!coverUrl.isNullOrBlank()) {
                AsyncImage(
                    model = ApiClient.absoluteImageUrl(coverUrl),
                    contentDescription = restaurant?.name,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            }
            Box(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(10.dp)
                    .size(36.dp)
                    .clip(CircleShape)
                    .background(Color.White)
                    .clickable { onBack() },
                contentAlignment = Alignment.Center,
            ) {
                FoodBuzzIcon(FoodBuzzIcons.Back, tint = Maroon, size = 17.dp, contentDescription = "Back")
            }
            Row(
                modifier = Modifier.align(Alignment.TopEnd).fillMaxWidth().padding(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Spacer(Modifier.weight(1f))
                CircleIconButton(FoodBuzzIcons.Heart, tint = if (isFavourite) Color(0xFFE11D48) else Color(0xFF24132F)) { toggleFavourite() }
                Spacer(Modifier.width(8.dp))
                CircleIconButton(FoodBuzzIcons.Share) { shareRestaurant() }
            }
        }

        // ── Overlapping info card (compact: identity + one meta line) ───
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .offset(y = (-22).dp),
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(containerColor = Color.White),
            elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
        ) {
            Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier.size(40.dp).clip(CircleShape).background(Color(0xFFF8EFD9)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            restaurant?.name?.take(1)?.uppercase() ?: "F",
                            fontSize = 16.sp,
                            fontWeight = FontWeight.ExtraBold,
                            color = PandaPinkDark,
                        )
                        val avatarUrl = restaurant?.let { ApiClient.shopLogoImageUrl(it) }
                        if (!avatarUrl.isNullOrBlank()) {
                            AsyncImage(
                                model = ApiClient.absoluteImageUrl(avatarUrl),
                                contentDescription = restaurant?.name,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize().clip(CircleShape),
                            )
                        }
                    }
                    Spacer(Modifier.width(10.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            restaurant?.name ?: "Restaurant",
                            fontSize = 16.sp,
                            fontWeight = FontWeight.ExtraBold,
                            color = Color(0xFF24132F),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        restaurant?.description?.takeIf { it.isNotBlank() }?.let {
                            Text(it, fontSize = 11.5.sp, color = Color(0xFF756B78), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        Spacer(Modifier.height(3.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            RatingRow(
                                ratingAvg = restaurant?.ratingAvg ?: 0.0,
                                ratingCount = restaurant?.ratingCount ?: 0,
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                if (restaurant == null) "—" else "Min ${formatTaka(restaurant.minOrderPoisha)}",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = Color(0xFF4A4450),
                                maxLines = 1,
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                when (restaurant?.deliveryMode) {
                                    null -> "—"
                                    "platform" -> "FoodBuzz delivery"
                                    "restaurant" -> "Restaurant delivery"
                                    else -> "Both delivery"
                                },
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = Color(0xFF4A4450),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }

        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .offset(y = (-12).dp),
        ) {
            // ── Tabs + menu layout toggle ────────────────────────────
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Row(
                    modifier = Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    for (tab in RestaurantTab.entries.filter { it != RestaurantTab.Reviews || reviewsEnabled }) {
                        val selected = selectedTab == tab
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(if (selected) PandaPinkDark else Color.White)
                                .border(
                                    1.dp,
                                    if (selected) PandaPinkDark else Color(0xFFE9E0D4),
                                    RoundedCornerShape(999.dp),
                                )
                                .height(44.dp)
                                .clickable { selectedTab = tab }
                                .padding(horizontal = 14.dp),
                        ) {
                            Text(
                                when (tab) {
                                    RestaurantTab.Menu -> "Menu"
                                    RestaurantTab.Offers -> "Offers"
                                    RestaurantTab.Reviews -> {
                                        val count = reviewsData?.ratingCount ?: 0
                                        if (count > 0) "Reviews ($count)" else "Reviews"
                                    }

                        RestaurantTab.Info -> "Info"
                                },
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = if (selected) Color.White else Color(0xFF756B78),
                                maxLines = 1,
                            )
                        }
                    }
                }
                if (selectedTab == RestaurantTab.Menu) {
                    Spacer(Modifier.width(8.dp))
                    Row(
                        modifier = Modifier
                            .height(44.dp)
                            .clip(RoundedCornerShape(999.dp))
                            .background(Color(0xFFF6EFE9))
                            .padding(3.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(if (!menuLayoutGrid) Maroon else Color.Transparent)
                                .clickable { menuLayoutGrid = false }
                                .padding(6.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            FoodBuzzIcon(
                                FoodBuzzIcons.ListIcon,
                                contentDescription = "List view",
                                tint = if (!menuLayoutGrid) Color.White else Maroon,
                                size = 17.dp,
                                active = !menuLayoutGrid,
                            )
                        }
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(if (menuLayoutGrid) Maroon else Color.Transparent)
                                .clickable { menuLayoutGrid = true }
                                .padding(6.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            FoodBuzzIcon(
                                FoodBuzzIcons.Grid,
                                contentDescription = "Grid view",
                                tint = if (menuLayoutGrid) Color.White else Maroon,
                                size = 17.dp,
                                active = menuLayoutGrid,
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.height(6.dp))
            ErrorText(error)
            status?.let { Text(it, fontSize = 13.sp, color = Color(0xFF23845D), fontWeight = FontWeight.SemiBold) }
            Spacer(Modifier.height(8.dp))

            when {
                loading -> Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) { BrandLoader() }
                menu == null -> Text("Menu unavailable.")
                else -> {
                    val data = menu!!
                    val sections = menuSections(data.items, data.categories, data.globalCategories)

                    when (selectedTab) {
                        RestaurantTab.Menu -> Column(modifier = Modifier.weight(1f)) {
                            val visibleSections = visibleMenuSections(sections, selectedCategory)
                            val recommended = visibleSections.flatMap { it.second }.filter { it.isFeatured }
                            val onAddItem: (MenuItem) -> Unit = { clicked ->
                                status = null
                                error = null
                                if (clicked.modifiers.isEmpty()) {
                                    addItem(clicked, 1, null, emptyList())
                                } else {
                                    selectedItem = clicked
                                }
                            }

                            // Category filters (fixed above the scrolling menu)
                            LazyRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                            ) {
                                item(key = "cat-all") {
                                    CategoryPill(
                                        label = "All",
                                        selected = selectedCategory == null,
                                        onClick = {
                                            selectedCategory = null
                                            scope.launch { listState.scrollToItem(0) }
                                        },
                                    )
                                }
                                items(sections, key = { section -> section.first + "|" + (section.second.firstOrNull()?.id ?: "") }) { (title, _) ->
                                    CategoryPill(
                                        label = title,
                                        selected = selectedCategory == title,
                                        onClick = {
                                            selectedCategory = title
                                            scope.launch { listState.scrollToItem(0) }
                                        },
                                    )
                                }
                            }

                            LazyColumn(
                                state = listState,
                                modifier = Modifier.weight(1f),
                                contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = 16.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                if (recommended.isNotEmpty()) {
                                    item(key = "recommended-header") {
                                        Text("Recommended", fontSize = 17.sp, fontWeight = FontWeight.ExtraBold, color = Color(0xFF390014))
                                    }
                                    if (menuLayoutGrid) {
                                        items(recommended.chunked(2), key = { rowItems -> "rec-" + rowItems.first().id }) { pair ->
                                            MenuGridRow(
                                                items = pair,
                                                qtyFor = { displayedQty(it) },
                                                onAddItem = onAddItem,
                                                onIncrement = { changeQty(it, 1) },
                                                onDecrement = { changeQty(it, -1) },
                                                favoriteIds = favoriteFoodIds,
                                                onToggleFavorite = ::toggleFoodFavorite,
                                            )
                                        }
                                    } else {
                                        items(recommended, key = { "rec-" + it.id }) { item ->
                                            MenuItemRow(
                                                item = item,
                                                cartQty = displayedQty(item.id),
                                                onAdd = { onAddItem(item) },
                                                onIncrement = { changeQty(item, 1) },
                                                onDecrement = { changeQty(item, -1) },
                                                isFavorite = item.id in favoriteFoodIds,
                                                onToggleFavorite = { toggleFoodFavorite(item) },
                                            )
                                        }
                                    }
                                }
                                for ((title, sectionItems) in visibleSections) {
                                    if (selectedCategory == null) {
                                        item(key = "section-$title") {
                                            Text(title, fontSize = 17.sp, fontWeight = FontWeight.ExtraBold, color = Color(0xFF390014))
                                        }
                                    }
                                    if (menuLayoutGrid) {
                                        items(sectionItems.chunked(2), key = { rowItems -> "$title-" + rowItems.first().id }) { pair ->
                                            MenuGridRow(
                                                items = pair,
                                                qtyFor = { displayedQty(it) },
                                                onAddItem = onAddItem,
                                                onIncrement = { changeQty(it, 1) },
                                                onDecrement = { changeQty(it, -1) },
                                                favoriteIds = favoriteFoodIds,
                                                onToggleFavorite = ::toggleFoodFavorite,
                                            )
                                        }
                                    } else {
                                        items(sectionItems, key = { it.id }) { item ->
                                            MenuItemRow(
                                                item = item,
                                                cartQty = displayedQty(item.id),
                                                onAdd = { onAddItem(item) },
                                                onIncrement = { changeQty(item, 1) },
                                                onDecrement = { changeQty(item, -1) },
                                                isFavorite = item.id in favoriteFoodIds,
                                                onToggleFavorite = { toggleFoodFavorite(item) },
                                            )
                                        }
                                    }
                                }
                                if (visibleSections.isEmpty()) {
                                    item { Text("No dishes in this category yet.", color = Color(0xFF756B78)) }
                                }
                                item { Spacer(Modifier.height(4.dp)) }
                            }
                        }

                        RestaurantTab.Offers -> LazyColumn(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                                item(key = "restaurant-coupons") {
                                    Column {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            FoodBuzzIcon(FoodBuzzIcons.Ticket, tint = Maroon, size = 18.dp)
                                            Spacer(Modifier.width(6.dp))
                                            Text("Restaurant coupons", fontSize = 16.sp, fontWeight = FontWeight.ExtraBold, color = Color(0xFF390014))
                                            Spacer(Modifier.weight(1f))
                                            Text("Tap a code to copy", fontSize = 12.sp, color = Color(0xFF756B78))
                                        }
                                        Spacer(Modifier.height(10.dp))
                                        LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                            items(restaurantCoupons, key = { it.code }) { coupon ->
                                                val headline = when (coupon.type) {
                                                    "percent" -> "${coupon.value}% OFF" + (coupon.maxDiscountPoisha?.let { " up to ${formatTaka(it)}" } ?: "")
                                                    "free_delivery" -> "FREE DELIVERY"
                                                    else -> "${formatTaka(coupon.value)} OFF"
                                                }
                                                Box(
                                                    modifier = Modifier
                                                        .width(208.dp)
                                                        .clip(RoundedCornerShape(18.dp))
                                                        .background(
                                                            if (coupon.type == "free_delivery") PromoFreeDeliveryBrush
                                                            else MaroonGradient,
                                                        )
                                                        .clickable { copyCouponCode(coupon.code) }
                                                        .padding(12.dp),
                                                ) {
                                                    Column {
                                                        Text(headline, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.ExtraBold, fontStyle = androidx.compose.ui.text.font.FontStyle.Italic, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                                        coupon.campaignName?.let {
                                                            Text(it, color = Color.White.copy(alpha = 0.85f), fontSize = 11.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                                        }
                                                        if (coupon.minOrderPoisha > 0) {
                                                            Text("Min order ${formatTaka(coupon.minOrderPoisha)}", color = Color.White.copy(alpha = 0.8f), fontSize = 11.5.sp)
                                                        }
                                                        Spacer(Modifier.height(8.dp))
                                                        Row(
                                                            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(999.dp)).background(Color.White)
                                                                .padding(horizontal = 10.dp, vertical = 7.dp),
                                                            verticalAlignment = Alignment.CenterVertically,
                                                        ) {
                                                            Text(coupon.code, fontSize = 12.5.sp, fontWeight = FontWeight.ExtraBold, color = Color(0xFF390014), modifier = Modifier.weight(1f), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                                                            Text("⧉", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = BrandOrange)
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            item {
                                Card(
                                    modifier = Modifier.fillMaxWidth().clickable { onOpenCart() },
                                    shape = RoundedCornerShape(20.dp),
                                ) {
                                    Column(modifier = Modifier.padding(16.dp)) {
                                        Text("WELCOME10", fontWeight = FontWeight.ExtraBold, color = PandaPinkDark, fontSize = 16.sp)
                                        Text("10% off up to ${formatTaka(10000)} on orders over ${formatTaka(30000)} — apply in cart.", fontSize = 13.5.sp, color = Color(0xFF756B78))
                                    }
                                }
                            }
                            item {
                                Card(
                                    modifier = Modifier.fillMaxWidth().clickable { onOpenCart() },
                                    shape = RoundedCornerShape(20.dp),
                                ) {
                                    Column(modifier = Modifier.padding(16.dp)) {
                                        Text("FREEDEL", fontWeight = FontWeight.ExtraBold, color = PandaPinkDark, fontSize = 16.sp)
                                        Text("Free delivery on orders over ${formatTaka(50000)} — apply in cart.", fontSize = 13.5.sp, color = Color(0xFF756B78))
                                    }
                                }
                            }
                        }

                        RestaurantTab.Reviews -> {
                            ReviewsTabContent(
                                data = reviewsData,
                                sort = reviewSort,
                                onSortChange = { reviewSort = it },
                                onWriteReview = { showWriteReview = true },
                                onEditReview = { editingReview = it },
                                onDeleteReview = { deletingReview = it },
                                modifier = Modifier.weight(1f),
                            )
                        }

                        RestaurantTab.Info -> LazyColumn(modifier = Modifier.weight(1f)) {
                            item {
                                Card(modifier = Modifier.fillMaxWidth()) {
                                    Column(modifier = Modifier.padding(16.dp)) {
                                        Text("Restaurant info", fontSize = 17.sp, fontWeight = FontWeight.Bold)
                                        Spacer(Modifier.height(8.dp))
                                        data.restaurant.description?.let { Text(it, fontSize = 14.sp) }
                                        Text("Delivery: ${deliveryModeLabel(data.restaurant.deliveryMode)}", fontSize = 13.5.sp, color = Color(0xFF756B78))
                                        Text("Minimum order: ${formatTaka(data.restaurant.minOrderPoisha)}", fontSize = 13.5.sp, color = Color(0xFF756B78))
                                        RatingRow(ratingAvg = data.restaurant.ratingAvg, ratingCount = data.restaurant.ratingCount)
                                        data.restaurant.addressText?.let { Text("Address: $it", fontSize = 13.5.sp, color = Color(0xFF756B78)) }
                                        if (data.categories.isNotEmpty()) {
                                            Text(
                                                "Categories: ${data.categories.joinToString(", ") { it.name }}",
                                                fontSize = 13.5.sp,
                                                color = Color(0xFF756B78),
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        if (tickerSubtotal > 0) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .padding(bottom = 12.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(Brush.horizontalGradient(listOf(BrandGold, Color(0xFFF59E0B))))
                    .clickable { onOpenCart() }
                    .padding(horizontal = 20.dp, vertical = 15.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    FoodBuzzIcon(FoodBuzzIcons.Carts, tint = Color(0xFF390014), size = 21.dp)
                    Spacer(Modifier.width(10.dp))
                    Text(
                        "View Cart ($tickerCount)  •  ${formatTaka(tickerSubtotal)}",
                        fontWeight = FontWeight.ExtraBold,
                        fontSize = 15.sp,
                        color = Color(0xFF390014),
                    )
                    Spacer(Modifier.weight(1f))
                    Text("→", fontWeight = FontWeight.ExtraBold, fontSize = 18.sp, color = Color(0xFF390014))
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

    if (showWriteReview) {
        ReviewEditorDialog(
            title = "Write a review",
            initialRating = 0,
            initialComment = "",
            onDismiss = { showWriteReview = false },
            onSubmit = { rating, comment ->
                showWriteReview = false
                scope.launch {
                    try {
                        ApiClient.submitRestaurantReview(restaurantId, rating, comment)
                        status = "Review submitted"
                        refreshReviews()
                    } catch (e: ApiException) {
                        error = reviewErrorText(e.code)
                    } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
                        error = e.message ?: "Couldn't submit review"
                    }
                }
            },
        )
    }

    editingReview?.let { review ->
        ReviewEditorDialog(
            title = "Edit your review",
            initialRating = review.rating,
            initialComment = review.comment.orEmpty(),
            onDismiss = { editingReview = null },
            onSubmit = { rating, comment ->
                editingReview = null
                scope.launch {
                    try {
                        ApiClient.patchOwnReview(review.id, rating, comment)
                        status = "Review updated"
                        refreshReviews()
                    } catch (e: ApiException) {
                        error = reviewErrorText(e.code)
                    } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
                        error = e.message ?: "Couldn't update review"
                    }
                }
            },
        )
    }

    deletingReview?.let { review ->
        AlertDialog(
            onDismissRequest = { deletingReview = null },
            title = { Text("Delete your review?") },
            text = { Text("Your rating will be removed from this restaurant's average. This can't be undone.") },
            confirmButton = {
                TextButton(onClick = {
                    deletingReview = null
                    scope.launch {
                        try {
                            ApiClient.deleteOwnReview(review.id)
                            status = "Review deleted"
                            refreshReviews()
                        } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
                            error = e.message ?: "Couldn't delete review"
                        }
                    }
                }) { Text("Delete", color = Color(0xFFB4232E), fontWeight = FontWeight.Bold) }
            },
            dismissButton = {
                TextButton(onClick = { deletingReview = null }) { Text("Cancel") }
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
private fun CircleIconButton(iconRes: Int, tint: Color = Color(0xFF24132F), onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .size(36.dp)
            .clip(CircleShape)
            .background(Color.White)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        FoodBuzzIcon(iconRes, tint = tint, size = 17.dp)
    }
}

@Composable
private fun InfoStat(modifier: Modifier = Modifier, value: String, label: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = modifier) {
        Text(value, fontSize = 13.5.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1)
        Text(label, fontSize = 11.sp, color = Color(0xFF756B78))
    }
}

@Composable
private fun MenuItemRow(
    item: MenuItem,
    cartQty: Int,
    onAdd: () -> Unit,
    onIncrement: () -> Unit,
    onDecrement: () -> Unit,
    isFavorite: Boolean,
    onToggleFavorite: () -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = Color.White),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(56.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(Color(0xFFF8EFD9)),
                contentAlignment = Alignment.Center,
            ) {
                FoodBuzzIcon(dishIconRes(item.name), contentDescription = null, tint = Maroon, size = 32.dp)
                if (!item.imageUrl.isNullOrBlank()) {
                    AsyncImage(
                        model = ApiClient.absoluteImageUrl(item.imageUrl),
                        contentDescription = item.name,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
            Spacer(Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(item.name, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(if (isFavorite) "♥ Saved" else "♡ Save", color = Color(0xFFB32650), fontSize = 11.sp, modifier = Modifier.clickable(onClick = onToggleFavorite))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(10.dp)
                            .clip(CircleShape)
                            .background(if (item.isVeg) Color(0xFF15803D) else Color(0xFFB4232E)),
                    )
                    Spacer(Modifier.width(5.dp))
                    Text(if (item.isVeg) "Veg" else "Non-veg", fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, color = if (item.isVeg) Color(0xFF15803D) else Color(0xFFB4232E))
                }
                item.description?.let {
                    Text(it, fontSize = 12.5.sp, color = Color(0xFF756B78), maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                if (item.modifiers.isNotEmpty()) {
                    Text("Customisable", fontSize = 11.5.sp, color = Color(0xFF756B78))
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(formatTaka(item.pricePoisha), fontWeight = FontWeight.ExtraBold, fontSize = 14.5.sp, color = Color(0xFF24132F))
                    item.compareAtPoisha?.takeIf { it > item.pricePoisha }?.let { cmp ->
                        Spacer(Modifier.width(7.dp))
                        Text(
                            formatTaka(cmp),
                            fontSize = 12.5.sp,
                            color = Color(0xFF9A909D),
                            textDecoration = androidx.compose.ui.text.style.TextDecoration.LineThrough,
                        )
                    }
                    item.prepTimeMin?.let { mins ->
                        Spacer(Modifier.width(7.dp))
                        FoodBuzzIcon(FoodBuzzIcons.Clock, tint = Color(0xFF9A909D), size = 12.dp)
                        Spacer(Modifier.width(3.dp))
                        Text("$mins min", fontSize = 12.sp, color = Color(0xFF9A909D))
                    }
                }
            }
            MenuAddControl(
                item = item,
                cartQty = cartQty,
                onAdd = onAdd,
                onIncrement = onIncrement,
                onDecrement = onDecrement,
            )
        }
    }
}


@Composable
private fun CategoryPill(label: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(if (selected) Maroon else Color.White)
            .border(1.dp, if (selected) Maroon else Color(0xFFE9E0D4), RoundedCornerShape(999.dp))
            .clickable { onClick() }
            .padding(horizontal = 13.dp, vertical = 11.dp),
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

/** Shared Add / quantity-stepper / sold-out control for grid cards and list rows. */
@Composable
internal fun MenuAddControl(
    item: MenuItem,
    cartQty: Int,
    onAdd: () -> Unit,
    onIncrement: () -> Unit,
    onDecrement: () -> Unit,
) {
    if (item.isSoldOut) {
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(999.dp))
                .background(Color(0xFFFDECEC))
                .padding(horizontal = 10.dp, vertical = 6.dp),
        ) {
            Text(
                if (item.stockStatus == "out_of_stock") "Sold out" else "Unavailable",
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                color = Color(0xFFB4232E),
                maxLines = 1,
            )
        }
    } else if (cartQty > 0) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(30.dp)
                    .clip(CircleShape)
                    .border(1.dp, Color(0xFFE9E0D4), CircleShape)
                    .background(Color.White)
                    .clickable { onDecrement() },
                contentAlignment = Alignment.Center,
            ) {
                Text("−", fontSize = 17.sp, fontWeight = FontWeight.Bold)
            }
            Text("$cartQty", fontWeight = FontWeight.ExtraBold, fontSize = 13.5.sp, modifier = Modifier.padding(horizontal = 7.dp))
            Box(
                modifier = Modifier
                    .size(30.dp)
                    .clip(CircleShape)
                    .background(BrandGold)
                    .clickable { onIncrement() },
                contentAlignment = Alignment.Center,
            ) {
                Text("+", fontSize = 17.sp, fontWeight = FontWeight.Bold, color = Color(0xFF390014))
            }
        }
    } else {
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(999.dp))
                .background(BrandGold)
                .clickable { onAdd() }
                .padding(horizontal = 12.dp, vertical = 6.dp),
        ) {
            Text("Add +", fontSize = 12.5.sp, fontWeight = FontWeight.ExtraBold, color = Color(0xFF390014), maxLines = 1)
        }
    }
}

@Composable
private fun MenuItemGridCard(
    item: MenuItem,
    cartQty: Int,
    modifier: Modifier = Modifier,
    onAdd: () -> Unit,
    onIncrement: () -> Unit,
    onDecrement: () -> Unit,
    isFavorite: Boolean,
    onToggleFavorite: () -> Unit,
) {
    Card(
        modifier = modifier,
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = Color.White),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
    ) {
        Column {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(16f / 9f)
                    .clip(RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp))
                    .background(Color(0xFFF8EFD9)),
                contentAlignment = Alignment.Center,
            ) {
                FoodBuzzIcon(dishIconRes(item.name), contentDescription = null, tint = Maroon, size = 44.dp)
                if (!item.imageUrl.isNullOrBlank()) {
                    AsyncImage(
                        model = ApiClient.absoluteImageUrl(item.imageUrl),
                        contentDescription = item.name,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
                Text(if (isFavorite) "♥" else "♡", color = Color(0xFFB32650), fontSize = 23.sp, modifier = Modifier.align(Alignment.TopEnd).padding(7.dp).clip(CircleShape).background(Color.White).clickable(onClick = onToggleFavorite).padding(horizontal = 8.dp, vertical = 3.dp))
                if (item.isFeatured) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(8.dp)
                            .clip(RoundedCornerShape(999.dp))
                            .background(BrandGold)
                            .padding(horizontal = 8.dp, vertical = 3.dp),
                    ) {
                        Text("Bestseller", fontSize = 10.sp, fontWeight = FontWeight.ExtraBold, color = Color(0xFF390014))
                    }
                }
                if (item.isSoldOut) {
                    Box(
                        modifier = Modifier.fillMaxSize().background(Color(0xFF390014).copy(alpha = 0.45f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text("Sold out", color = Color.White, fontWeight = FontWeight.ExtraBold, fontSize = 13.sp)
                    }
                }
            }
            Column(modifier = Modifier.padding(9.dp)) {
                Text(
                    item.name,
                    fontWeight = FontWeight.Bold,
                    fontSize = 14.5.sp,
                    lineHeight = 17.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.height(36.dp),
                )
                Spacer(Modifier.height(4.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(10.dp)
                            .clip(CircleShape)
                            .background(if (item.isVeg) Color(0xFF15803D) else Color(0xFFB4232E)),
                    )
                    Spacer(Modifier.width(5.dp))
                    Text(
                        if (item.isVeg) "Veg" else "Non-veg",
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (item.isVeg) Color(0xFF15803D) else Color(0xFFB4232E),
                    )
                    item.prepTimeMin?.let { mins ->
                        Spacer(Modifier.width(7.dp))
                        FoodBuzzIcon(FoodBuzzIcons.Clock, tint = Color(0xFF9A909D), size = 11.dp)
                        Spacer(Modifier.width(3.dp))
                        Text("$mins min", fontSize = 11.sp, color = Color(0xFF9A909D))
                    }
                }
                if (item.modifiers.isNotEmpty()) {
                    Spacer(Modifier.height(2.dp))
                    Text("Customisable", fontSize = 11.sp, color = Color(0xFF9A909D))
                }
                Spacer(Modifier.height(6.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        formatTaka(item.pricePoisha),
                        fontWeight = FontWeight.ExtraBold,
                        fontSize = 15.sp,
                        color = Color(0xFF24132F),
                        modifier = Modifier.weight(1f),
                        maxLines = 1,
                    )
                    MenuAddControl(
                        item = item,
                        cartQty = cartQty,
                        onAdd = onAdd,
                        onIncrement = onIncrement,
                        onDecrement = onDecrement,
                    )
                }
            }
        }
    }
}

@Composable
private fun MenuGridRow(
    items: List<MenuItem>,
    qtyFor: (String) -> Int,
    onAddItem: (MenuItem) -> Unit,
    onIncrement: (MenuItem) -> Unit,
    onDecrement: (MenuItem) -> Unit,
    favoriteIds: Set<String>,
    onToggleFavorite: (MenuItem) -> Unit,
) {
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
        items.forEach { item ->
            MenuItemGridCard(
                item = item,
                cartQty = qtyFor(item.id),
                modifier = Modifier.weight(1f),
                onAdd = { onAddItem(item) },
                onIncrement = { onIncrement(item) },
                onDecrement = { onDecrement(item) },
                isFavorite = item.id in favoriteIds,
                onToggleFavorite = { onToggleFavorite(item) },
            )
        }
        if (items.size == 1) Spacer(Modifier.weight(1f))
    }
}

@Composable
internal fun ModifierDialog(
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
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(formatTaka(item.pricePoisha), fontWeight = FontWeight.ExtraBold)
                    item.compareAtPoisha?.takeIf { it > item.pricePoisha }?.let { cmp ->
                        Spacer(Modifier.width(7.dp))
                        Text(
                            formatTaka(cmp),
                            fontSize = 12.5.sp,
                            color = Color(0xFF9A909D),
                            textDecoration = androidx.compose.ui.text.style.TextDecoration.LineThrough,
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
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
                    modifier = Modifier.fillMaxWidth().bringFocusedIntoView(),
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

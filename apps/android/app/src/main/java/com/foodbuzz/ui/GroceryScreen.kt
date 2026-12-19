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
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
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
import kotlinx.coroutines.launch

private val GROCERY_CATEGORIES = listOf("All", "Grocery", "Convenience", "Health & Beauty", "Pet Shop", "Fresh Mart")

/**
 * Grocery tab (foodpanda-style): shop-style browsing over the same catalog —
 * restaurants act as shops and their menu items as products, added to the
 * shared cart. Category chips filter by keywords in shop names/descriptions.
 */
@Composable
fun GroceryScreen(
    onOpenRestaurant: (RestaurantSummary) -> Unit,
    onOpenCart: () -> Unit,
    onOpenOrders: (() -> Unit)? = null,
    onOpenAccount: (() -> Unit)? = null,
) {
    var shops by remember { mutableStateOf<List<RestaurantSummary>>(emptyList()) }
    var featuredShop by remember { mutableStateOf<RestaurantSummary?>(null) }
    var products by remember { mutableStateOf<List<MenuItem>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var category by remember { mutableStateOf("All") }
    var groceryCuisine by remember { mutableStateOf<String?>(null) }
    var busyItemId by remember { mutableStateOf<String?>(null) }
    var addedNote by remember { mutableStateOf<String?>(null) }
    var favoriteIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(Unit) { runCatching { favoriteIds = ApiClient.fetchUnifiedFavorites().grocery.map { it.id }.toSet() } }

    LaunchedEffect(groceryCuisine) {
        try {
            if (com.foodbuzz.BuildConfig.IS_NEXT) {
                // Typed grocery experience: backend-enforced grocery shops +
                // their products (same cart/checkout/order pipeline).
                val all = ApiClient.fetchGroceryShops(groceryCuisine)
                shops = all
                val featured = all.firstOrNull()
                featuredShop = featured
                if (featured != null) {
                    products = ApiClient.fetchGroceryShop(featured.id).items.filter { it.isAvailable }.take(12)
                }
            } else {
                val all = ApiClient.fetchRestaurants("")
                shops = all
                val featured = all.firstOrNull()
                featuredShop = featured
                if (featured != null) {
                    products = ApiClient.fetchMenu(featured.id).items.filter { it.isAvailable }.take(12)
                }
            }
        } catch (e: ApiException) {
            error = friendlyError(e.code)
        } catch (e: Exception) {
            error = e.message ?: "Couldn't load shops"
        } finally {
            loading = false
        }
    }

    val listState = rememberLazyListState()
    val headerCollapse = rememberHeaderCollapseProgress(listState)

    val visibleShops = if (com.foodbuzz.BuildConfig.IS_NEXT) {
        // Server-filtered by typed global category (cuisine param).
        shops
    } else when (category) {
        "All", "Grocery", "Convenience", "Fresh Mart" -> shops
        "Health & Beauty" -> shops.filter {
            listOf("salad", "healthy", "green", "bowl").any { k -> (it.name + " " + (it.description ?: "")).lowercase().contains(k) }
        }
        "Pet Shop" -> shops.filter {
            listOf("pet").any { k -> (it.name + " " + (it.description ?: "")).lowercase().contains(k) }
        }
        else -> shops
    }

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

        LazyColumn(
            state = listState,
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            item {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (com.foodbuzz.BuildConfig.IS_NEXT) {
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
                    items(if (com.foodbuzz.BuildConfig.IS_NEXT) emptyList() else GROCERY_CATEGORIES) { label ->
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(if (category == label) BrandGold else Color.White)
                                .border(1.dp, if (category == label) BrandGold else Color(0xFFF0E2D6), RoundedCornerShape(999.dp))
                                .clickable { category = label }
                                .padding(horizontal = 15.dp, vertical = 9.dp),
                        ) {
                            Text(
                                label,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = if (category == label) Color(0xFF390014) else Color(0xFF6B6159),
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
                                    if (!shop.imageUrl.isNullOrBlank()) {
                                        AsyncImage(
                                            model = com.foodbuzz.data.ApiClient.absoluteImageUrl(shop.imageUrl),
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
                                        modifier = Modifier.clickable { featuredShop?.let { onOpenRestaurant(it) } }.padding(4.dp),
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
                                                    .background(Brush.horizontalGradient(listOf(Color(0xFFFB923C), PandaPink))),
                                                contentAlignment = Alignment.Center,
                                            ) {
                                                FoodBuzzIcon(dishIconRes(item.name), contentDescription = null, tint = Color.White, size = 44.dp)
                                                if (!item.imageUrl.isNullOrBlank()) {
                                                    AsyncImage(
                                                        model = item.imageUrl,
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
                                                    .background(Brush.horizontalGradient(listOf(BrandGold, BrandOrange)))
                                                    .clickable(enabled = busyItemId != item.id) {
                                                        busyItemId = item.id
                                                        scope.launch {
                                                            try {
                                                                ApiClient.addToCart(item.id, 1, null, emptyList())
                                                                addedNote = "${item.name} added — tap Carts to check out"
                                                            } catch (e: ApiException) {
                                                                addedNote = friendlyError(e.code)
                                                            } catch (e: Exception) {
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
                                                modifier = Modifier.fillMaxWidth().clickable {
                                                    scope.launch {
                                                        try {
                                                            if (item.id in favoriteIds) ApiClient.removeProductFavorite("grocery",item.id)
                                                            else ApiClient.addProductFavorite("grocery",item.id)
                                                            favoriteIds = if (item.id in favoriteIds) favoriteIds-item.id else favoriteIds+item.id
                                                        } catch(e:Exception) { addedNote=e.message ?: "Couldn't update favourite" }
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
                                if (com.foodbuzz.BuildConfig.IS_NEXT && category == "All") {
                                    "No grocery shops yet — check back soon."
                                } else {
                                    "No shops in this category yet in the demo catalog."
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
                                    .background(Brush.horizontalGradient(listOf(PandaPinkDark, PandaPink))),
                                contentAlignment = Alignment.Center,
                            ) {
                                FoodBuzzIcon(categoryIconRes(shop), contentDescription = null, tint = Maroon, size = 30.dp)
                                if (!shop.imageUrl.isNullOrBlank()) {
                                    AsyncImage(
                                        model = com.foodbuzz.data.ApiClient.absoluteImageUrl(shop.imageUrl),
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

package com.foodbuzz.ui

import android.util.Log

import androidx.compose.ui.res.painterResource
import com.foodbuzz.BuildConfig

import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.foodbuzz.data.ApiClient
import com.foodbuzz.data.ApiException
import com.foodbuzz.data.DiscoveryOffer
import com.foodbuzz.data.DiscoveryProduct
import com.foodbuzz.data.DiscoveryPromo
import com.foodbuzz.data.DiscoverySection
import com.foodbuzz.data.RestaurantSummary
import kotlinx.coroutines.launch

/** Display-only headline for an offer/promo (pricing itself is always server-side). */
internal fun offerHeadline(type: String, value: Int, maxDiscountPoisha: Int?): String = when (type) {
    "percent" -> "${value}% OFF" + (maxDiscountPoisha?.let { " up to ${formatTaka(it)}" } ?: "")
    "free_delivery" -> "FREE DELIVERY"
    else -> "${formatTaka(value)} OFF"
}

internal fun offerHeadline(offer: DiscoveryOffer): String =
    offerHeadline(offer.type, offer.value, offer.maxDiscountPoisha)

/**
 * One homepage discovery section (data-driven): restaurant/product/promo
 * carousels and the late-night banner. Rendered from the single
 * GET /v1/discovery/home payload; empty sections never reach here.
 */
private val PromoFreeDeliveryBrush = Brush.horizontalGradient(listOf(BrandOrange, Color(0xFFF25C05)))

@Composable
fun DiscoverySectionBlock(
    section: DiscoverySection,
    onOpenRestaurant: (RestaurantSummary) -> Unit,
    onOpenExplore: (sortPreset: String) -> Unit,
    onCartChanged: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val remoteTheme = if (BuildConfig.IS_NEXT) com.foodbuzz.data.RemoteConfigRepository.current().theme else com.foodbuzz.data.RemoteTheme()
    val cardSpacing = remoteTheme.cardSpacingDp.dp
    val scope = rememberCoroutineScope()
    var selectedProduct by remember { mutableStateOf<DiscoveryProduct?>(null) }
    var cartQtyByItem by remember { mutableStateOf<Map<String, Int>>(emptyMap()) }
    var cartEntryByItem by remember { mutableStateOf<Map<String, String>>(emptyMap()) }

    fun refreshCart() {
        scope.launch {
            runCatching {
                val cart = ApiClient.fetchCart()
                cartQtyByItem = cart.items.groupBy { it.menuItemId }.mapValues { entry -> entry.value.sumOf { it.qty } }
                cartEntryByItem = cart.items.associate { it.menuItemId to it.id }
            }
        }
    }
    LaunchedEffect(Unit) { refreshCart() }

    fun summaryFor(product: DiscoveryProduct): RestaurantSummary = RestaurantSummary(
        id = product.restaurantId,
        name = product.restaurantName,
        description = null,
        imageUrl = null,
        addressText = null,
        deliveryMode = "both",
        ratingAvg = 0.0,
        ratingCount = 0,
        minOrderPoisha = 0,
    )

    // Optimistic sync (see CartQuantitySync): home-card steppers update
    // instantly and coalesce into debounced writes; confirmed responses
    // update the local qty/entry maps and the shell badge directly — the
    // extra fetchCart round-trips this block used to make are gone.
    fun applyCartLocal(cart: com.foodbuzz.data.CartState) {
        cartQtyByItem = cart.items.groupBy { it.menuItemId }.mapValues { entry -> entry.value.sumOf { it.qty } }
        cartEntryByItem = cart.items.associate { it.menuItemId to it.id }
        onCartChanged(cart.itemCount)
    }

    val sectionNow by rememberUpdatedState(section)
    val sync = remember(scope) {
        lateinit var self: CartQuantitySync
        self = CartQuantitySync(
            scope = scope,
            patchQty = { id, q -> ApiClient.patchCartItem(id, q) },
            addQty = { menuItemId, delta -> ApiClient.addToCart(menuItemId, delta, null, emptyList()) },
            onConfirmed = { server -> applyCartLocal(server) },
            onError = { e ->
                Toast.makeText(context, if (e is ApiException) friendlyError(e.code) else e.message ?: "Couldn't update cart", Toast.LENGTH_LONG).show()
                scope.launch {
                    runCatching { ApiClient.fetchCart() }.onSuccess { fresh ->
                        applyCartLocal(fresh)
                        self.noteConfirmed(fresh)
                    }
                }
            },
            onAddError = { menuItemId, _, e ->
                val product = sectionNow.products.firstOrNull { it.id == menuItemId }
                if (e is ApiException && e.code == "cart_has_other_restaurant") {
                    Toast.makeText(context, "Your cart has items from another restaurant", Toast.LENGTH_LONG).show()
                    if (product != null) onOpenRestaurant(summaryFor(product))
                } else {
                    Toast.makeText(context, if (e is ApiException) friendlyError(e.code) else e.message ?: "Couldn't add item", Toast.LENGTH_LONG).show()
                }
            },
        )
        self
    }

    fun displayedQty(product: DiscoveryProduct): Int {
        val confirmed = cartQtyByItem[product.id] ?: 0
        val entryId = cartEntryByItem[product.id]
        return if (entryId != null) sync.displayedQtyByCartId(entryId, confirmed)
        else sync.optimisticAdds[product.id] ?: confirmed
    }

    fun addProduct(product: DiscoveryProduct, qty: Int, note: String?, optionIds: List<String>) {
        if (optionIds.isEmpty() && note.isNullOrBlank()) {
            // Optimistic fast path; dialog adds (modifiers/note) keep the
            // confirmed-response flow below.
            val entryId = cartEntryByItem[product.id]
            if (entryId != null) sync.setQty(entryId, displayedQty(product) + qty)
            else sync.tapAdd(product.id, displayedQty(product), qty)
            return
        }
        scope.launch {
            try {
                val cart = ApiClient.addToCart(product.id, qty, note, optionIds)
                applyCartLocal(cart)
                Toast.makeText(context, "Added to cart", Toast.LENGTH_SHORT).show()
            } catch (e: ApiException) {
                if (e.code == "cart_has_other_restaurant") {
                    Toast.makeText(context, "Your cart has items from another restaurant", Toast.LENGTH_LONG).show()
                    onOpenRestaurant(summaryFor(product))
                } else {
                    Toast.makeText(context, friendlyError(e.code), Toast.LENGTH_LONG).show()
                }
            } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
                Toast.makeText(context, e.message ?: "Couldn't add item", Toast.LENGTH_LONG).show()
            }
        }
    }

    fun stepProduct(product: DiscoveryProduct, delta: Int) {
        val entryId = cartEntryByItem[product.id]
        val displayed = displayedQty(product)
        if (entryId != null && cartQtyByItem[product.id] != null) {
            sync.tap(entryId, displayed, delta)
        } else {
            sync.tapAdd(product.id, displayed, delta)
        }
    }

    fun onAddClicked(product: DiscoveryProduct) {
        if (product.modifiers.isEmpty()) {
            addProduct(product, 1, null, emptyList())
        } else {
            selectedProduct = product
        }
    }

    Column(modifier = modifier) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            if (section.type != "collection") {
                Text(
                    section.title,
                    fontSize = remoteTheme.sectionTitleSp.sp,
                    fontWeight = FontWeight.ExtraBold,
                    color = Color(0xFF24132F),
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                )
            } else {
                Spacer(Modifier.weight(1f))
            }
            val seeAllPreset = when (section.key) {
                "fast_delivery" -> "fastest"
                else -> "recommended"
            }
            if (section.seeAll && (section.type == "restaurant_carousel" || section.type == "banner" || section.type == "collection")) {
                Text(
                    "See All",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    color = Maroon,
                    modifier = Modifier.clickable { onOpenExplore(seeAllPreset) }.padding(4.dp),
                )
            }
        }
        Spacer(Modifier.height(10.dp))

        val sectionEmpty = section.restaurants.isEmpty() && section.products.isEmpty() && section.promos.isEmpty()
        if (sectionEmpty) {
            if (section.emptyBehavior == "placeholder") {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(remoteTheme.cardRadiusDp.dp))
                        .background(Color(0xFFFFF9F2))
                        .border(1.dp, Color(0xFFF0E2D6), RoundedCornerShape(remoteTheme.cardRadiusDp.dp))
                        .padding(18.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        FoodBuzzIcon(FoodBuzzIcons.Food, tint = Maroon, size = 26.dp)
                        Spacer(Modifier.height(6.dp))
                        Text("Nothing here right now", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Color(0xFF756B78))
                    }
                }
            }
        } else when (section.type) {
            "restaurant_carousel" -> {
                if (section.layout == "grid") {
                    Column(verticalArrangement = Arrangement.spacedBy(cardSpacing)) {
                        section.restaurants.chunked(2).forEach { row ->
                            Row(horizontalArrangement = Arrangement.spacedBy(cardSpacing), modifier = Modifier.fillMaxWidth()) {
                                row.forEach { restaurant ->
                                    Box(modifier = Modifier.weight(1f)) {
                                        DiscoveryRestaurantCard(
                                            restaurant = restaurant,
                                            onClick = { onOpenRestaurant(restaurant) },
                                            card = section.card,
                                            theme = remoteTheme,
                                            fillWidth = true,
                                        )
                                    }
                                }
                                if (row.size == 1) Spacer(Modifier.weight(1f))
                            }
                        }
                    }
                } else {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(cardSpacing)) {
                        items(section.restaurants, key = { it.id }) { restaurant ->
                            DiscoveryRestaurantCard(
                                restaurant = restaurant,
                                onClick = { onOpenRestaurant(restaurant) },
                                card = section.card,
                                theme = remoteTheme,
                            )
                        }
                    }
                }
            }
            "banner" -> {
                LateNightBanner(
                    count = section.restaurants.size,
                    onClick = { onOpenExplore("recommended") },
                )
                Spacer(Modifier.height(10.dp))
                LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    items(section.restaurants, key = { it.id }) { restaurant ->
                        DiscoveryRestaurantCard(
                            restaurant = restaurant,
                            onClick = { onOpenRestaurant(restaurant) },
                                            card = section.card,
                                            theme = remoteTheme,
                        )
                    }
                }
            }
            "product_carousel" -> {
                if (section.layout == "grid") {
                    Column(verticalArrangement = Arrangement.spacedBy(cardSpacing)) {
                        section.products.chunked(2).forEach { row ->
                            Row(horizontalArrangement = Arrangement.spacedBy(cardSpacing), modifier = Modifier.fillMaxWidth()) {
                                row.forEach { product ->
                                    Box(modifier = Modifier.weight(1f)) {
                                        DiscoveryProductCard(
                                            product = product,
                                            cartQty = displayedQty(product),
                                            onAdd = { onAddClicked(product) },
                                            onIncrement = { stepProduct(product, 1) },
                                            onDecrement = { stepProduct(product, -1) },
                                            onClick = { onOpenRestaurant(summaryFor(product)) },
                                        )
                                    }
                                }
                                if (row.size == 1) Spacer(Modifier.weight(1f))
                            }
                        }
                    }
                } else {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(cardSpacing)) {
                        items(section.products, key = { it.id }) { product ->
                            DiscoveryProductCard(
                                product = product,
                                cartQty = displayedQty(product),
                                onAdd = { onAddClicked(product) },
                                onIncrement = { stepProduct(product, 1) },
                                onDecrement = { stepProduct(product, -1) },
                                onClick = { onOpenRestaurant(summaryFor(product)) },
                            )
                        }
                    }
                }
            }
            "collection" -> {
                CollectionBanner(
                    section = section,
                    onClick = { onOpenExplore("recommended") },
                )
                if (section.products.isNotEmpty()) {
                    Spacer(Modifier.height(10.dp))
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        items(section.products, key = { it.id }) { product ->
                            DiscoveryProductCard(
                                product = product,
                                cartQty = displayedQty(product),
                                onAdd = { onAddClicked(product) },
                                onIncrement = { stepProduct(product, 1) },
                                onDecrement = { stepProduct(product, -1) },
                                onClick = { onOpenRestaurant(summaryFor(product)) },
                            )
                        }
                    }
                }
                if (section.restaurants.isNotEmpty()) {
                    Spacer(Modifier.height(10.dp))
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        items(section.restaurants, key = { it.id }) { restaurant ->
                            DiscoveryRestaurantCard(
                                restaurant = restaurant,
                                onClick = { onOpenRestaurant(restaurant) },
                                            card = section.card,
                                            theme = remoteTheme,
                            )
                        }
                    }
                }
            }
            "promo_carousel" -> {
                if (section.layout == "grid") {
                    Column(verticalArrangement = Arrangement.spacedBy(cardSpacing)) {
                        section.promos.forEach { promo ->
                            DiscoveryPromoCard(
                            promo = promo,
                            onClick = {
                                if (promo.restaurantId != null) {
                                    onOpenRestaurant(
                                        RestaurantSummary(
                                            id = promo.restaurantId,
                                            name = promo.restaurantName.orEmpty(),
                                            description = null,
                                            imageUrl = promo.restaurantImageUrl,
                                            addressText = null,
                                            deliveryMode = "both",
                                            ratingAvg = 0.0,
                                            ratingCount = 0,
                                            minOrderPoisha = promo.minOrderPoisha,
                                        ),
                                    )
                                }
                            },
                            onCopy = {
                                val clipboard = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                                clipboard.setPrimaryClip(android.content.ClipData.newPlainText("FoodBuzz promo code", promo.code))
                                Toast.makeText(context, "Code ${promo.code} copied — paste it in your cart", Toast.LENGTH_LONG).show()
                            },
                        )
                        }
                    }
                } else {
                                    LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                        items(section.promos, key = { it.id }) { promo ->
                                            DiscoveryPromoCard(
                                                promo = promo,
                                                onClick = {
                                                    if (promo.restaurantId != null) {
                                                        onOpenRestaurant(
                                                            RestaurantSummary(
                                                                id = promo.restaurantId,
                                                                name = promo.restaurantName.orEmpty(),
                                                                description = null,
                                                                imageUrl = promo.restaurantImageUrl,
                                                                addressText = null,
                                                                deliveryMode = "both",
                                                                ratingAvg = 0.0,
                                                                ratingCount = 0,
                                                                minOrderPoisha = promo.minOrderPoisha,
                                                            ),
                                                        )
                                                    }
                                                },
                                                onCopy = {
                                                    val clipboard = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                                                    clipboard.setPrimaryClip(android.content.ClipData.newPlainText("FoodBuzz promo code", promo.code))
                                                    Toast.makeText(context, "Code ${promo.code} copied — paste it in your cart", Toast.LENGTH_LONG).show()
                                                },
                                            )
                                        }
                                    }
                }
            }
        }
    }

    selectedProduct?.let { product ->
        ModifierDialog(
            item = product.toMenuItem(),
            onDismiss = { selectedProduct = null },
            onConfirm = { qty, note, optionIds ->
                selectedProduct = null
                addProduct(product, qty, note, optionIds)
            },
        )
    }
}

@Composable
internal fun DiscoveryRestaurantCard(
    restaurant: RestaurantSummary,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    card: com.foodbuzz.data.RemoteCardConfig? = null,
    theme: com.foodbuzz.data.RemoteTheme? = null,
    fillWidth: Boolean = false,
) {
    val radiusDp = (card?.radiusDp ?: theme?.cardRadiusDp ?: 18).dp
    val shapedModifier = if (fillWidth) modifier.fillMaxWidth()
        else modifier.width(when (card?.variant) { "compact" -> 208.dp; "wide" -> 288.dp; else -> 248.dp })
    Card(
        modifier = shapedModifier.clickable { onClick() },
        shape = RoundedCornerShape(radiusDp),
        colors = CardDefaults.cardColors(containerColor = Color.White),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
    ) {
        Column {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .then(
                        when (card?.imageAspect) {
                            "wide" -> Modifier.aspectRatio(16f / 9f)
                            "square" -> Modifier.aspectRatio(1f)
                            "portrait" -> Modifier.aspectRatio(4f / 5f)
                            else -> Modifier.height((card?.imageHeightDp ?: 118).dp)
                        },
                    )
                    .clip(RoundedCornerShape(topStart = radiusDp, topEnd = radiusDp))
                    .background(Color(0xFFF8EFD9)),
                contentAlignment = Alignment.Center,
            ) {
                FoodBuzzIcon(categoryIconRes(restaurant), contentDescription = null, tint = Maroon, size = 52.dp)
                AsyncImage(
                    model = ApiClient.absoluteImageUrl(
                        if (BuildConfig.IS_NEXT) restaurant.imageUrl else (restaurant.coverUrl ?: restaurant.imageUrl),
                    ),
                    contentDescription = restaurant.name,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
                if (card?.showOffer != false) restaurant.offer?.let { offer ->
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(8.dp)
                            .clip(RoundedCornerShape(999.dp))
                            .background(themeColor(theme?.goldColor, BrandGold))
                            .padding(horizontal = 8.dp, vertical = 3.dp),
                    ) {
                        Text(
                            offerHeadline(offer),
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.ExtraBold,
                            color = Color(0xFF390014),
                            maxLines = 1,
                        )
                    }
                }
            }
            Column(modifier = Modifier.padding(if (card?.density == "compact") 8.dp else 10.dp)) {
                Text(
                    restaurant.name,
                    fontSize = (theme?.cardTitleSp ?: 15).sp,
                    fontWeight = FontWeight.ExtraBold,
                    color = Color(0xFF24132F),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(3.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    RatingRow(
                        ratingAvg = restaurant.ratingAvg,
                        ratingCount = restaurant.ratingCount,
                        showCount = card?.showReviewCount ?: true,
                        starTint = themeColor(theme?.goldColor, BrandGold),
                    )
                    restaurant.cuisine?.let { cuisine ->
                        Spacer(Modifier.width(6.dp))
                        Text(cuisine, fontSize = 12.sp, color = Color(0xFF756B78), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                Spacer(Modifier.height(3.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    restaurant.distanceKm?.let { dist ->
                        FoodBuzzIcon(FoodBuzzIcons.Pin, tint = Maroon, size = 12.dp)
                        Spacer(Modifier.width(3.dp))
                        Text(
                            if (dist < 1.0) "${(dist * 1000).toInt()} m" else "${"%.1f".format(dist)} km",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = Color(0xFF780020),
                        )
                        Spacer(Modifier.width(8.dp))
                    }
                    if (card?.showDeliveryTime != false) restaurant.etaMinutes?.let { eta ->
                        FoodBuzzIcon(FoodBuzzIcons.Clock, tint = Color(0xFF756B78), size = 12.dp)
                        Spacer(Modifier.width(3.dp))
                        Text("~$eta min", fontSize = 12.sp, color = Color(0xFF756B78))
                        Spacer(Modifier.width(8.dp))
                    }
                    if (card?.showMinOrder != false) {
                        Text(
                            "Min ${formatTaka(restaurant.minOrderPoisha)}",
                            fontSize = 12.sp,
                            color = Color(0xFF756B78),
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun DiscoveryProductCard(
    product: DiscoveryProduct,
    cartQty: Int,
    onAdd: () -> Unit,
    onIncrement: () -> Unit,
    onDecrement: () -> Unit,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Card(
        modifier = modifier.width(168.dp).clickable { onClick() },
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = Color.White),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
    ) {
        Column {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(16f / 10f)
                    .clip(RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp))
                    .background(Color(0xFFF8EFD9)),
                contentAlignment = Alignment.Center,
            ) {
                FoodBuzzIcon(dishIconRes(product.name), contentDescription = null, tint = Maroon, size = 40.dp)
                if (!product.imageUrl.isNullOrBlank()) {
                    AsyncImage(
                        model = ApiClient.absoluteImageUrl(product.imageUrl),
                        contentDescription = product.name,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
                if (product.isSoldOut) {
                    Box(
                        modifier = Modifier.fillMaxSize().background(Color(0xFF390014).copy(alpha = 0.45f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text("Sold out", color = Color.White, fontWeight = FontWeight.ExtraBold, fontSize = 12.sp)
                    }
                }
            }
            Column(modifier = Modifier.padding(9.dp)) {
                Text(
                    product.name,
                    fontWeight = FontWeight.Bold,
                    fontSize = 13.5.sp,
                    lineHeight = 16.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.height(32.dp),
                )
                Text(
                    product.restaurantName,
                    fontSize = 11.5.sp,
                    color = Color(0xFF756B78),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(6.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        formatTaka(product.pricePoisha),
                        fontWeight = FontWeight.ExtraBold,
                        fontSize = 14.sp,
                        color = Color(0xFF24132F),
                        maxLines = 1,
                    )
                    product.compareAtPoisha?.takeIf { it > product.pricePoisha }?.let { cmp ->
                        Spacer(Modifier.width(5.dp))
                        Text(
                            formatTaka(cmp),
                            fontSize = 11.5.sp,
                            color = Color(0xFF9A909D),
                            textDecoration = androidx.compose.ui.text.style.TextDecoration.LineThrough,
                            maxLines = 1,
                        )
                    }
                    Spacer(Modifier.weight(1f))
                    MenuAddControl(
                        item = product.toMenuItem(),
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
internal fun DiscoveryPromoCard(
    promo: DiscoveryPromo,
    onClick: () -> Unit,
    onCopy: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .width(248.dp)
            .clip(RoundedCornerShape(18.dp))
            .background(
                if (promo.type == "free_delivery") PromoFreeDeliveryBrush
                else MaroonGradient,
            )
            .clickable { onClick() }
            .padding(14.dp),
    ) {
        Column {
            Text(
                offerHeadline(promo.type, promo.value, promo.maxDiscountPoisha),
                color = Color.White,
                fontSize = 17.sp,
                fontWeight = FontWeight.ExtraBold,
                fontStyle = FontStyle.Italic,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            promo.campaignName?.let {
                Text(it, color = Color.White.copy(alpha = 0.85f), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Text(
                listOfNotNull(
                    promo.restaurantName,
                    if (promo.minOrderPoisha > 0) "Min ${formatTaka(promo.minOrderPoisha)}" else null,
                ).joinToString(" • "),
                color = Color.White.copy(alpha = 0.85f),
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            promo.endsAt?.let { ends ->
                Text(
                    "Ends ${formatTime(ends)}",
                    color = Color.White.copy(alpha = 0.8f),
                    fontSize = 11.5.sp,
                    maxLines = 1,
                )
            }
            Spacer(Modifier.height(10.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(999.dp))
                    .background(Color.White)
                    .clickable { onCopy() }
                    .padding(horizontal = 12.dp, vertical = 8.dp),
            ) {
                Text(
                    promo.code,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.ExtraBold,
                    color = Color(0xFF390014),
                    modifier = Modifier.weight(1f),
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    maxLines = 1,
                )
                FoodBuzzIcon(FoodBuzzIcons.Copy, tint = BrandOrange, size = 14.dp)
            }
        }
    }
}

@Composable
internal fun LateNightBanner(
    count: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(Brush.horizontalGradient(listOf(MaroonDark, Color(0xFF4A0015))))
            .clickable { onClick() }
            .padding(16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            FoodBuzzIcon(FoodBuzzIcons.Star, tint = BrandGold, size = 30.dp)
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text("Late Night", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.ExtraBold, fontStyle = FontStyle.Italic)
                Text(
                    "$count open now near you",
                    color = Color.White.copy(alpha = 0.8f),
                    fontSize = 12.5.sp,
                )
            }
            Text("→", color = BrandGold, fontSize = 20.sp, fontWeight = FontWeight.ExtraBold)
        }
    }
}

@Composable
internal fun CollectionBanner(
    section: DiscoverySection,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val subtitle = section.description ?: "Available now"
    // Priority: admin-uploaded banner > FoodBuzz Next artwork (next flavor
    // resources only; lookup returns 0 in the standard app) > first pinned
    // product photo > branded gradient. All text stays dynamic (backend).
    val nextArtworkId = remember(section.key) {
        if (!BuildConfig.IS_NEXT) {
            0
        } else {
            val slug = section.key.substringAfter("collection:")
            val drawableName = when (slug) {
                "morning-deals" -> "banner_morning"
                "lunch-specials" -> "banner_lunch"
                "afternoon-treats" -> "banner_afternoon"
                "evening-cravings" -> "banner_evening"
                "late-night" -> "banner_late_night"
                else -> null
            }
            drawableName?.let { context.resources.getIdentifier(it, "drawable", context.packageName) } ?: 0
        }
    }
    // Priority: admin-uploaded banner > Next flavor artwork > first pinned
    // product photo > branded gradient.
    val remoteBg = section.bannerImageUrl
    val productBg = section.products.firstOrNull { !it.imageUrl.isNullOrBlank() }?.imageUrl
    if (BuildConfig.IS_NEXT) {
        LaunchedEffect(section.key, nextArtworkId, remoteBg != null) {
            Log.d(
                "FBNextBanner",
                "collection=${section.key} artworkId=$nextArtworkId remoteBanner=${!remoteBg.isNullOrBlank()} productFallback=${!productBg.isNullOrBlank()}",
            )
        }
    }
    val timeLabel = collectionTimeLabel(section.startTime, section.endTime)

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(112.dp)
            .clip(RoundedCornerShape(20.dp))
            .clickable { onClick() },
    ) {
        when {
            !remoteBg.isNullOrBlank() -> {
                AsyncImage(
                    model = ApiClient.absoluteImageUrl(remoteBg),
                    contentDescription = section.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            }
            nextArtworkId != 0 -> {
                Image(
                    painter = painterResource(nextArtworkId),
                    contentDescription = section.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            }
            !productBg.isNullOrBlank() -> {
                AsyncImage(
                    model = ApiClient.absoluteImageUrl(productBg),
                    contentDescription = section.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            }
            else -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Brush.horizontalGradient(listOf(Maroon, Color(0xFF4A0015)))),
                )
            }
        }
        // Readability scrim (left-weighted so artwork stays visible right).
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.horizontalGradient(
                        listOf(
                            Color(0xFF390014).copy(alpha = 0.82f),
                            Color(0xFF390014).copy(alpha = 0.45f),
                            Color.Transparent,
                        ),
                    ),
                ),
        )
        Column(
            modifier = Modifier
                .align(Alignment.CenterStart)
                .padding(horizontal = 16.dp, vertical = 12.dp)
                .width(230.dp),
        ) {
            Text(
                section.title,
                color = Color.White,
                fontSize = 18.sp,
                fontWeight = FontWeight.ExtraBold,
                fontStyle = FontStyle.Italic,
                maxLines = 1,
            )
            if (timeLabel != null) {
                Spacer(Modifier.height(5.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(BrandGold)
                        .padding(horizontal = 9.dp, vertical = 3.dp),
                ) {
                    FoodBuzzIcon(FoodBuzzIcons.Clock, tint = Color(0xFF390014), size = 12.dp)
                    Spacer(Modifier.width(4.dp))
                    Text(timeLabel, color = Color(0xFF390014), fontSize = 11.5.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1)
                }
            }
            Spacer(Modifier.height(5.dp))
            Text(
                subtitle,
                color = Color.White.copy(alpha = 0.88f),
                fontSize = 12.sp,
                lineHeight = 16.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Text(
            "→",
            color = BrandGold,
            fontSize = 20.sp,
            fontWeight = FontWeight.ExtraBold,
            modifier = Modifier.align(Alignment.CenterEnd).padding(end = 14.dp),
        )
    }
}

/** "06:00" -> "6:00 AM"; returns null for missing/malformed values. */
internal fun formatHm(hhmm: String?): String? {
    if (hhmm == null) return null
    val parts = hhmm.split(":")
    if (parts.size != 2) return null
    val h = parts[0].toIntOrNull() ?: return null
    val m = parts[1].toIntOrNull() ?: return null
    val suffix = if (h < 12) "AM" else "PM"
    val hour12 = when (val rem = h % 12) {
        0 -> 12
        else -> rem
    }
    return "$hour12:${m.toString().padStart(2, '0')} $suffix"
}

internal fun collectionTimeLabel(startTime: String?, endTime: String?): String? {
    val start = formatHm(startTime) ?: return null
    val end = formatHm(endTime) ?: return null
    return "$start – $end"
}

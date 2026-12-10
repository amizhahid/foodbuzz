package com.foodbuzz.ui

import androidx.compose.ui.layout.ContentScale
import coil.compose.AsyncImage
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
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
) {
    var shops by remember { mutableStateOf<List<RestaurantSummary>>(emptyList()) }
    var featuredShop by remember { mutableStateOf<RestaurantSummary?>(null) }
    var products by remember { mutableStateOf<List<MenuItem>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var category by remember { mutableStateOf("All") }
    var busyItemId by remember { mutableStateOf<String?>(null) }
    var addedNote by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(Unit) {
        try {
            val all = ApiClient.fetchRestaurants("")
            shops = all
            val featured = all.firstOrNull()
            featuredShop = featured
            if (featured != null) {
                products = ApiClient.fetchMenu(featured.id).items.filter { it.isAvailable }.take(12)
            }
        } catch (e: ApiException) {
            error = friendlyError(e.code)
        } catch (e: Exception) {
            error = e.message ?: "Couldn't load shops"
        } finally {
            loading = false
        }
    }

    val visibleShops = when (category) {
        "All", "Grocery", "Convenience", "Fresh Mart" -> shops
        "Health & Beauty" -> shops.filter {
            listOf("salad", "healthy", "green", "bowl").any { k -> (it.name + " " + (it.description ?: "")).lowercase().contains(k) }
        }
        "Pet Shop" -> shops.filter {
            listOf("pet").any { k -> (it.name + " " + (it.description ?: "")).lowercase().contains(k) }
        }
        else -> shops
    }

    Column(modifier = Modifier.fillMaxSize()) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(Brush.verticalGradient(listOf(PandaPinkDark, Color(0xFF3B2548))), RoundedCornerShape(bottomStart = 24.dp, bottomEnd = 24.dp))
                .padding(16.dp),
        ) {
            Column {
                Text("Grocery", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.ExtraBold)
                Spacer(Modifier.height(4.dp))
                Text("Everyday essentials from nearby shops", color = Color.White.copy(alpha = 0.85f), fontSize = 13.sp)
            }
        }

        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            item {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(GROCERY_CATEGORIES) { label ->
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(if (category == label) PandaPink else Color.White)
                                .border(1.dp, if (category == label) PandaPink else Color(0xFFF0E2D6), RoundedCornerShape(999.dp))
                                .clickable { category = label }
                                .padding(horizontal = 15.dp, vertical = 9.dp),
                        ) {
                            Text(
                                label,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = if (category == label) Color.White else Color(0xFF6B6159),
                            )
                        }
                    }
                }
            }

            when {
                loading -> item {
                    Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
                        BrandLoader()
                    }
                }
                error != null -> item { ErrorText(error) }
                else -> {
                    featuredShop?.let { shop ->
                        item {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(20.dp))
                                    .background(Color.White)
                                    .border(1.dp, Color(0xFFF0E2D6), RoundedCornerShape(20.dp))
                                    .clickable { onOpenRestaurant(shop) },
                            ) {
                                Box(
                                    modifier = Modifier.fillMaxWidth().height(110.dp)
                                        .background(Brush.horizontalGradient(listOf(PandaPinkDark, PandaPink))),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(categoryEmoji(shop), fontSize = 52.sp)
                                }
                                Column(modifier = Modifier.padding(14.dp)) {
                                    Text(shop.name, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                                    Text(
                                        "★ ${shop.ratingAvg} • Min ${formatTaka(shop.minOrderPoisha)} • ${deliveryModeLabel(shop.deliveryMode)}",
                                        fontSize = 12.5.sp,
                                        color = Color(0xFF6B6159),
                                    )
                                }
                            }
                        }
                    }

                    if (products.isNotEmpty()) {
                        item {
                            Column {
                                Text("Featured products", fontSize = 17.sp, fontWeight = FontWeight.Bold)
                                Spacer(Modifier.height(10.dp))
                                LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                    items(products, key = { it.id }) { item ->
                                        Column(
                                            modifier = Modifier
                                                .width(158.dp)
                                                .height(202.dp)
                                                .clip(RoundedCornerShape(18.dp))
                                                .background(Color.White)
                                                .border(1.dp, Color(0xFFF0E2D6), RoundedCornerShape(18.dp))
                                                .padding(12.dp),
                                        ) {
                                            Box(
                                                modifier = Modifier.fillMaxWidth().height(76.dp)
                                                    .clip(RoundedCornerShape(12.dp))
                                                    .background(Brush.horizontalGradient(listOf(Color(0xFFFB923C), PandaPink))),
                                                contentAlignment = Alignment.Center,
                                            ) {
                                                if (!item.imageUrl.isNullOrBlank()) {
                                                    AsyncImage(
                                                        model = item.imageUrl,
                                                        contentDescription = item.name,
                                                        contentScale = ContentScale.Crop,
                                                        modifier = Modifier.fillMaxSize(),
                                                    )
                                                } else {
                                                    Text(dishEmoji(item.name), fontSize = 34.sp)
                                                }
                                            }
                                            Spacer(Modifier.height(8.dp))
                                            Text(
                                                item.name,
                                                fontSize = 13.5.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.height(34.dp),
                                            )
                                            Spacer(Modifier.height(2.dp))
                                            Text(formatTaka(item.pricePoisha), fontSize = 14.sp, fontWeight = FontWeight.ExtraBold, color = PandaPinkDark)
                                            Spacer(Modifier.weight(1f))
                                            Button(
                                                onClick = {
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
                                                },
                                                enabled = busyItemId != item.id,
                                                colors = ButtonDefaults.buttonColors(containerColor = PandaPink, contentColor = Color(0xFF24132F)),
                                                modifier = Modifier.fillMaxWidth().height(42.dp),
                                            ) { Text("Add", fontWeight = FontWeight.Bold) }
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

                    item { Text("All shops", fontSize = 17.sp, fontWeight = FontWeight.Bold) }
                    if (visibleShops.isEmpty()) {
                        item { Text("No shops in this category yet in the demo catalog.", color = Color(0xFF6B6159)) }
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
                                Text(categoryEmoji(shop), fontSize = 25.sp)
                            }
                            Spacer(Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(shop.name, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text("★ ${shop.ratingAvg} • Min ${formatTaka(shop.minOrderPoisha)}", fontSize = 12.5.sp, color = Color(0xFF6B6159))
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

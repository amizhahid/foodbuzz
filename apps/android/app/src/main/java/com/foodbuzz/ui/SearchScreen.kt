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
) {
    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<RestaurantSummary>>(emptyList()) }
    var featured by remember { mutableStateOf<List<RestaurantSummary>>(emptyList()) }
    var searched by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    fun doSearch(term: String) {
        query = term
        loading = true
        error = null
        scope.launch {
            try {
                results = ApiClient.fetchRestaurants(term.trim())
                searched = true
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

    Column(modifier = Modifier.fillMaxSize()) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(Brush.verticalGradient(listOf(PandaPink, PandaPinkDark)), RoundedCornerShape(bottomStart = 24.dp, bottomEnd = 24.dp))
                .padding(16.dp),
        ) {
            Column {
                Text("Search", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.ExtraBold)
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = { Text("Search FoodBuzz", color = Color(0xFF9A909D)) },
                    leadingIcon = { Text("🔍", fontSize = 17.sp) },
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
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }

        Row(
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Box(
                modifier = Modifier.weight(1f).clip(RoundedCornerShape(12.dp)).background(Color.White)
                    .padding(vertical = 11.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text("Restaurants", fontWeight = FontWeight.Bold, color = PandaPink, fontSize = 14.sp)
            }
            Box(
                modifier = Modifier.weight(1f).clickable { onOpenGrocery() }.padding(vertical = 11.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text("Grocery", fontWeight = FontWeight.SemiBold, color = Color(0xFF6B6159), fontSize = 14.sp)
            }
        }

        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            if (searched) {
                item {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Results for “${query}”", fontSize = 17.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                        TextButton(onClick = { searched = false; results = emptyList() }) { Text("Clear") }
                    }
                }
                when {
                    loading -> item { Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = PandaPink) } }
                    error != null -> item { ErrorText(error) }
                    results.isEmpty() -> item { Text("No restaurants match “${query}”. Try biryani, burger or coffee.", color = Color(0xFF756B78)) }
                    else -> items(results, key = { it.id }) { restaurant ->
                        SearchRestaurantRow(restaurant = restaurant, onClick = { onOpenRestaurant(restaurant) })
                    }
                }
            } else {
                item {
                    Column {
                        Text("Cuisines", fontSize = 17.sp, fontWeight = FontWeight.Bold)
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
                                        Text(category.emoji, fontSize = 28.sp)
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
                            Text("Featured on FoodBuzz", fontSize = 17.sp, fontWeight = FontWeight.Bold)
                            Spacer(Modifier.height(10.dp))
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                items(featured.take(6), key = { it.id }) { restaurant ->
                                    Column(
                                        modifier = Modifier
                                            .width(220.dp)
                                            .clip(RoundedCornerShape(18.dp))
                                            .background(Color.White)
                                            .border(1.dp, Color(0xFFE9E0D4), RoundedCornerShape(18.dp))
                                            .clickable { onOpenRestaurant(restaurant) },
                                    ) {
                                        Box(
                                            modifier = Modifier.fillMaxWidth().height(96.dp)
                                                .background(Brush.horizontalGradient(listOf(PandaPinkDark, PandaPink))),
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
                                        }
                                        Column(modifier = Modifier.padding(12.dp)) {
                                            Text(restaurant.name, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            Text(
                                                "★ ${restaurant.ratingAvg} • Min ${formatTaka(restaurant.minOrderPoisha)}",
                                                fontSize = 12.5.sp,
                                                color = Color(0xFF756B78),
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                item {
                    Column {
                        Text("Popular searches in restaurants", fontSize = 16.sp, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(10.dp))
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(POPULAR_RESTAURANT_SEARCHES) { term ->
                                SearchChip(term) { doSearch(term) }
                            }
                        }
                        Spacer(Modifier.height(18.dp))
                        Text("Popular searches in shops", fontSize = 16.sp, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(10.dp))
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(POPULAR_SHOP_SEARCHES) { term ->
                                SearchChip(term) { doSearch(term) }
                            }
                        }
                    }
                }
            }
        }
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
            Text(categoryEmoji(restaurant), fontSize = 26.sp)
        }
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(restaurant.name, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                "★ ${restaurant.ratingAvg} • Min ${formatTaka(restaurant.minOrderPoisha)} • ${deliveryModeLabel(restaurant.deliveryMode)}",
                fontSize = 12.5.sp,
                color = Color(0xFF756B78),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Text("›", fontSize = 24.sp, color = Color(0xFF9A909D))
    }
}

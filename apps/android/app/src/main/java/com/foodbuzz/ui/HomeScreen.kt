package com.foodbuzz.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.foodbuzz.data.ApiException
import com.foodbuzz.data.ApiClient
import com.foodbuzz.data.RestaurantSummary
import kotlinx.coroutines.launch

@Composable
fun HomeScreen(
    email: String,
    onOpenRestaurant: (RestaurantSummary) -> Unit,
    onOpenCart: () -> Unit,
    onOpenOrders: () -> Unit,
    onLogout: () -> Unit,
    onSwitchWorkspace: (() -> Unit)? = null,
) {
    var restaurants by remember { mutableStateOf<List<RestaurantSummary>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var query by remember { mutableStateOf("") }
    var cartCount by remember { mutableStateOf(0) }
    var favIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var favouritesOnly by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    fun load() {
        scope.launch {
            loading = true
            error = null
            try {
                restaurants = ApiClient.fetchRestaurants(query.trim())
                runCatching { favIds = ApiClient.fetchFavourites().map { it.id }.toSet() }
            } catch (e: ApiException) {
                error = friendlyError(e.code)
            } catch (e: Exception) {
                error = e.message ?: "Couldn't load restaurants"
            } finally {
                loading = false
            }
            runCatching { cartCount = ApiClient.fetchCart().itemCount }
        }
    }

    LaunchedEffect(Unit) { load() }

    Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Column {
                Text("FoodBuzz", fontSize = 24.sp, fontWeight = FontWeight.Bold)
                Text(email, fontSize = 13.sp)
            }
            if (onSwitchWorkspace != null) {
                TextButton(onClick = onSwitchWorkspace) { Text("Workspaces") }
            }
            TextButton(onClick = onLogout) { Text("Logout") }
        }
        Spacer(Modifier.height(8.dp))
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = onOpenCart, modifier = Modifier.weight(1f)) {
                Text(if (cartCount > 0) "Cart ($cartCount)" else "Cart")
            }
            Button(onClick = onOpenOrders, modifier = Modifier.weight(1f)) {
                Text("My Orders")
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                label = { Text("Search restaurants") },
                singleLine = true,
                modifier = Modifier.weight(1f),
            )
            Button(onClick = { load() }) { Text("Search") }
        }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(enabled = favouritesOnly, onClick = { favouritesOnly = false }) { Text("All") }
            Button(enabled = !favouritesOnly, onClick = { favouritesOnly = true }) {
                Text("♥ Favourites")
            }
        }
        Spacer(Modifier.height(8.dp))

        when {
            loading -> CircularProgressIndicator()
            error != null -> {
                ErrorText(error)
                Spacer(Modifier.height(8.dp))
                Button(onClick = { load() }) { Text("Retry") }
            }
            (if (favouritesOnly) restaurants.none { it.id in favIds } else restaurants.isEmpty()) ->
                Text(if (favouritesOnly) "No favourites yet — tap ♡ on a restaurant to save it." else "No restaurants found. Try another search.")
            else -> LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                items(
                    if (favouritesOnly) restaurants.filter { it.id in favIds } else restaurants,
                    key = { it.id },
                ) { restaurant ->
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onOpenRestaurant(restaurant) },
                    ) {
                        Column(modifier = Modifier.padding(16.dp)) {
                            Text(restaurant.name, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                            restaurant.description?.let { Text(it) }
                            Spacer(Modifier.height(4.dp))
                            Text(
                                "★ ${restaurant.ratingAvg} (${restaurant.ratingCount}) • " +
                                    "Min ${formatTaka(restaurant.minOrderPoisha)} • " +
                                    deliveryModeLabel(restaurant.deliveryMode),
                            )
                            TextButton(onClick = {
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
                            }) {
                                Text(if (restaurant.id in favIds) "♥ Favourite" else "♡ Favourite")
                            }
                        }
                    }
                }
            }
        }
    }
}

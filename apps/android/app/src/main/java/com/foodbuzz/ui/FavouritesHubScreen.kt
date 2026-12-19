package com.foodbuzz.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.foodbuzz.data.ApiClient
import com.foodbuzz.data.ApiException
import com.foodbuzz.data.CartState
import com.foodbuzz.data.FavoriteProduct
import com.foodbuzz.data.FavoritesData
import com.foodbuzz.data.RestaurantSummary
import kotlinx.coroutines.launch

private enum class FavoriteTab(val title:String) { Restaurants("Restaurants"), Food("Food"), Grocery("Grocery") }

internal fun List<FavoriteProduct>.matchingProducts(query: String, sort: String): List<FavoriteProduct> {
    val results = filter { it.name.contains(query.trim(), true) || it.storeName.contains(query.trim(), true) }
    return when (sort) {
        "price_asc" -> results.sortedBy { it.pricePoisha }
        "price_desc" -> results.sortedByDescending { it.pricePoisha }
        else -> results
    }
}

internal fun List<RestaurantSummary>.matchingStores(query: String, sort: String): List<RestaurantSummary> {
    val results = filter { it.name.contains(query.trim(), true) || it.description.orEmpty().contains(query.trim(), true) }
    return if (sort == "rating") results.sortedByDescending { it.ratingAvg } else results
}

@Composable
fun FavouritesHubScreen(
    onBack: () -> Unit,
    onOpenRestaurant: (String,String) -> Unit,
    onOpenCart: () -> Unit,
    cart: CartState?,
    sync: CartQuantitySync,
    onCartChanged: (CartState) -> Unit,
    isActive: Boolean = true,
) {
    val scope= rememberCoroutineScope()
    val favorites = LocalProductFavorites.current
    val saved = favorites.data
    val ids = favorites.ids
    val data = remember(saved, ids) {
        saved?.copy(food = saved.food.filter { it.id in ids }, grocery = saved.grocery.filter { it.id in ids })
            ?: FavoritesData(emptyList(),emptyList(),emptyList())
    }
    val lines = remember(cart) { cart?.items?.filter { it.isPlainLine() }?.associateBy { it.menuItemId }.orEmpty() }
    var tab by remember { mutableStateOf(FavoriteTab.Restaurants) }
    var query by remember { mutableStateOf("") }
    var sort by remember { mutableStateOf("recent") }
    val loading = saved == null && !favorites.loadFailed
    var error by remember { mutableStateOf<String?>(null) }
    var notice by remember { mutableStateOf<FavoriteProduct?>(null) }

    var reload by remember { mutableIntStateOf(0) }
    LaunchedEffect(isActive, reload) {
        if (!isActive) return@LaunchedEffect
        error = null
        notice = null
        if (cart != null) return@LaunchedEffect
        try { onCartChanged(ApiClient.fetchCart()) }
        catch (e: kotlinx.coroutines.CancellationException) { throw e }
        catch (e: ApiException) { error = friendlyError(e.code) }
        catch (e: Exception) { error = "Couldn't load cart" }
    }

    val count=when(tab){FavoriteTab.Restaurants->data.restaurants.size;FavoriteTab.Food->data.food.size;FavoriteTab.Grocery->data.grocery.size}
    val products=when(tab){FavoriteTab.Food->data.food;FavoriteTab.Grocery->data.grocery;else->emptyList()}
    val filteredProducts = remember(products, query, sort) { products.matchingProducts(query, sort) }
    val filteredRestaurants = remember(data.restaurants, query, sort) { data.restaurants.matchingStores(query, sort) }

    Column(Modifier.fillMaxSize().background(CreamBg)) {
        FoodBuzzAppHeader(title="My Favourites",titleIcon=FoodBuzzIcons.Account,onBack=onBack,onBellClick=null,onAvatarClick=null)
        Row(Modifier.fillMaxWidth().padding(horizontal=14.dp, vertical=10.dp),horizontalArrangement=Arrangement.spacedBy(7.dp)) {
            FavoriteTab.values().forEach { item ->
                val selected=tab==item
                Box(Modifier.weight(1f).clip(RoundedCornerShape(999.dp)).background(if(selected) Maroon else Color.White)
                    .border(1.dp,if(selected) Maroon else Color(0xFFE9E0D4),RoundedCornerShape(999.dp))
                    .clickable { tab=item; query=""; notice=null; sort="recent" }.padding(vertical=11.dp),contentAlignment=Alignment.Center) {
                    Text(item.title,fontSize=12.sp,fontWeight=FontWeight.Bold,color=if(selected) Color.White else Color(0xFF514852))
                }
            }
        }
        OutlinedTextField(value=query,onValueChange={query=it},modifier=Modifier.fillMaxWidth().padding(horizontal=16.dp),
            singleLine=true,shape=RoundedCornerShape(14.dp),placeholder={Text("Search your favourites…")},
            leadingIcon={Text("⌕",fontSize=22.sp,color=Maroon)})
        Row(Modifier.fillMaxWidth().padding(horizontal=16.dp,vertical=8.dp),verticalAlignment=Alignment.CenterVertically) {
            Text("$count saved",fontSize=13.sp,color=Color(0xFF756B78),modifier=Modifier.weight(1f))
            var expanded by remember { mutableStateOf(false) }
            Box {
                TextButton(onClick={expanded=true}) { Text("Sort",color=Maroon) }
                DropdownMenu(expanded=expanded,onDismissRequest={expanded=false}) {
                    val sorts = if (tab == FavoriteTab.Restaurants) listOf("rating" to "Highest rated")
                        else listOf("price_asc" to "Price: low to high", "price_desc" to "Price: high to low")
                    (listOf("recent" to "Recently added") + sorts).forEach { (key,label) ->
                        DropdownMenuItem(text={Text(label)},onClick={sort=key;expanded=false})
                    }
                }
            }
        }
        (error ?: if (favorites.loadFailed) "Couldn't load favourites" else null)?.let { message ->
            TextButton(onClick = { favorites.refresh(); reload++ }) { Text("$message · Retry", color = Color(0xFFB3261E)) }
        }
        notice?.let { product ->
            val line = lines[product.id]
            if (line != null && sync.displayedQty(line) > 0) {
                TextButton(onClick = onOpenCart) { Text("${product.name} added. View cart", color = Color(0xFF15803D)) }
            }
        }
        when {
            loading -> Box(Modifier.weight(1f).fillMaxWidth(),contentAlignment=Alignment.Center){CircularProgressIndicator(color=Maroon)}
            favorites.loadFailed && count == 0 -> Unit
            query.isNotBlank() && (if (tab == FavoriteTab.Restaurants) filteredRestaurants.isEmpty() else filteredProducts.isEmpty()) ->
                FavoriteEmptyState("No matches", "Try another search.")
            tab==FavoriteTab.Restaurants && filteredRestaurants.isEmpty() -> FavoriteEmptyState("No favourite restaurants yet","Save restaurants using the heart button while browsing.")
            tab!=FavoriteTab.Restaurants && filteredProducts.isEmpty() -> FavoriteEmptyState(if(tab==FavoriteTab.Food)"No favourite food yet" else "No favourite groceries yet","Tap the heart on a product to save it here.")
            else -> LazyColumn(Modifier.weight(1f).fillMaxWidth(),contentPadding=PaddingValues(start=16.dp,end=16.dp,top=4.dp,bottom=22.dp),verticalArrangement=Arrangement.spacedBy(12.dp)) {
                if(tab==FavoriteTab.Restaurants) items(filteredRestaurants,key={it.id}) { restaurant ->
                    FavoriteRestaurantCard(restaurant=restaurant,onOpen={onOpenRestaurant(restaurant.id,restaurant.name)},onRemove={
                        scope.launch { try { ApiClient.removeFavourite(restaurant.id); favorites.restaurantRemoved(restaurant.id) } catch(e:Exception){error=e.message} }
                    })
                } else items(filteredProducts,key={it.id}) { product ->
                    val line = lines[product.id]
                    val qty = line?.let(sync::displayedQty) ?: sync.addDisplayedQty(product.id)
                    FavoriteProductCard(
                        product = product, loading = cart == null, qty = qty,
                        onOpenStore = { onOpenRestaurant(product.storeId,product.storeName) },
                        onRemove = { favorites.toggle(product.type, product.id) },
                        step = { delta ->
                            if (line == null) sync.tapAdd(product.id, qty, delta)
                            else sync.tap(line.id, qty, delta)
                            if (qty == 0 && delta > 0) notice = product
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun FavoriteEmptyState(title:String,subtitle:String) {
    Column(Modifier.fillMaxWidth().padding(horizontal=28.dp,vertical=42.dp),horizontalAlignment=Alignment.CenterHorizontally) {
        Text("♡",fontSize=48.sp,color=Maroon)
        Spacer(Modifier.height(10.dp));Text(title,fontWeight=FontWeight.Bold,fontSize=18.sp,color=Color(0xFF24152A))
        Text(subtitle,color=Color(0xFF756B78),fontSize=13.sp)
    }
}

@Composable
private fun FavoriteRestaurantCard(restaurant:RestaurantSummary,onOpen:()->Unit,onRemove:()->Unit) {
    Card(shape=RoundedCornerShape(18.dp),colors=CardDefaults.cardColors(containerColor=Color.White),modifier=Modifier.fillMaxWidth().clickable(onClick=onOpen)) {
        Row(Modifier.padding(12.dp),verticalAlignment=Alignment.CenterVertically) {
            AsyncImage(model=restaurant.coverUrl ?: restaurant.imageUrl ?: restaurant.logoUrl,contentDescription=restaurant.name,
                modifier=Modifier.size(104.dp).clip(RoundedCornerShape(13.dp)),contentScale=ContentScale.Crop)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(restaurant.name,fontWeight=FontWeight.Bold,fontSize=16.sp,maxLines=1,overflow=TextOverflow.Ellipsis)
                Text(restaurant.description ?: "Restaurant",fontSize=12.sp,color=Color(0xFF756B78),maxLines=2,overflow=TextOverflow.Ellipsis)
                Text(if(restaurant.ratingCount>0)"★ ${"%.1f".format(restaurant.ratingAvg)} · ${restaurant.ratingCount} reviews" else "Discover the menu",fontSize=12.sp,color=Color(0xFF756B78))
                Text(if(restaurant.businessType=="grocery")"Grocery shop" else if(restaurant.deliveryMode=="restaurant")"Restaurant delivery" else "FoodBuzz delivery",
                    fontSize=11.sp,color=Maroon,fontWeight=FontWeight.SemiBold)
                Row(verticalAlignment=Alignment.CenterVertically) {
                    TextButton(onClick=onOpen){Text("View store",color=Maroon)}
                    TextButton(onClick=onRemove){Text("♥ Saved",color=Color(0xFFB32650))}
                }
            }
        }
    }
}

@Composable
internal fun FavoriteProductCard(
    product: FavoriteProduct, loading: Boolean, qty: Int, onOpenStore: () -> Unit,
    onRemove: () -> Unit, step: (Int) -> Unit,
) {
    Card(shape=RoundedCornerShape(18.dp),colors=CardDefaults.cardColors(containerColor=Color.White),modifier=Modifier.fillMaxWidth()) {
        Row(Modifier.padding(12.dp),verticalAlignment=Alignment.CenterVertically) {
            AsyncImage(model=product.imageUrl,contentDescription=product.name,modifier=Modifier.size(104.dp).clip(RoundedCornerShape(13.dp)),contentScale=ContentScale.Crop)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(product.name,fontWeight=FontWeight.Bold,fontSize=15.sp,maxLines=2,overflow=TextOverflow.Ellipsis)
                TextButton(onClick=onOpenStore,contentPadding=PaddingValues(0.dp)){Text(product.storeName,color=Color(0xFF756B78),fontSize=12.sp)}
                Text(formatTaka(product.pricePoisha),fontWeight=FontWeight.ExtraBold,color=BrandOrange,fontSize=16.sp)
                if(!product.isAvailable) Text("Currently unavailable",fontSize=11.sp,color=Color(0xFFB3261E))
                else if(!product.storeOpen) Text("Store currently closed",fontSize=11.sp,color=Color(0xFF9A6A20))
                Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(3.dp)) {
                    ProductCartControl(
                        cartQty = qty,
                        onAdd = { if (product.hasModifiers) onOpenStore() else step(1) },
                        onIncrement = { step(1) }, onDecrement = { step(-1) },
                        enabled = product.isAvailable && product.storeOpen && product.stockStatus != "out_of_stock",
                        loading = loading,
                        label = if (product.hasModifiers) "Choose options" else "Add +",
                    )
                    TextButton(onClick=onRemove,contentPadding=PaddingValues(horizontal=6.dp,vertical=5.dp)){Text("♥",color=Color(0xFFB32650),fontSize=18.sp)}
                }
            }
        }
    }
}

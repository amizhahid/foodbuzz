package com.foodbuzz.ui

import androidx.compose.ui.res.stringResource
import com.foodbuzz.R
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

private enum class FavoriteTab(val title: Int) {
    Restaurants(R.string.restaurants), Food(R.string.food), Grocery(R.string.grocery)
}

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
        catch (e: Exception) { error = tr(R.string.msg_couldn_t_load_cart, "Couldn't load cart") }
    }

    val count=when(tab){FavoriteTab.Restaurants->data.restaurants.size;FavoriteTab.Food->data.food.size;FavoriteTab.Grocery->data.grocery.size}
    val products=when(tab){FavoriteTab.Food->data.food;FavoriteTab.Grocery->data.grocery;else->emptyList()}
    val filteredProducts = remember(products, query, sort) { products.matchingProducts(query, sort) }
    val filteredRestaurants = remember(data.restaurants, query, sort) { data.restaurants.matchingStores(query, sort) }

    Column(Modifier.fillMaxSize().background(CreamBg)) {
        FoodBuzzAppHeader(title=stringResource(R.string.my_favourites),titleIcon=FoodBuzzIcons.Account,onBack=onBack,onBellClick=null,onAvatarClick=null)
        Row(Modifier.fillMaxWidth().padding(horizontal=14.dp, vertical=10.dp),horizontalArrangement=Arrangement.spacedBy(7.dp)) {
            FavoriteTab.values().forEach { item ->
                val selected=tab==item
                Box(Modifier.weight(1f).clip(Buzz.pill).background(if(selected) Maroon else Color.White)
                    .border(1.dp,if(selected) Maroon else Color(0xFFE9E0D4),Buzz.pill)
                    .clickable { tab=item; query=""; notice=null; sort="recent" }.padding(vertical=11.dp),contentAlignment=Alignment.Center) {
                    Text(stringResource(item.title), style = MaterialTheme.typography.labelMedium, color = if (selected) Color.White else MaroonDark)
                }
            }
        }
        OutlinedTextField(value=query,onValueChange={query=it},modifier=Modifier.fillMaxWidth().padding(horizontal=16.dp),
            singleLine=true,shape=RoundedCornerShape(14.dp),placeholder={Text(stringResource(R.string.search_saved))},
            leadingIcon={Text("⌕",fontSize=22.sp,color=Maroon)})
        Row(Modifier.fillMaxWidth().padding(horizontal=16.dp,vertical=8.dp),verticalAlignment=Alignment.CenterVertically) {
            Text(stringResource(R.string.msg_1_saved, count),fontSize=13.sp,color=BuzzSecondary,modifier=Modifier.weight(1f))
            var expanded by remember { mutableStateOf(false) }
            Box {
                TextButton(onClick={expanded=true}) { Text(stringResource(R.string.sort),color=Maroon) }
                DropdownMenu(expanded=expanded,onDismissRequest={expanded=false}) {
                    val sorts = if (tab == FavoriteTab.Restaurants) listOf("rating" to tr(R.string.msg_highest_rated, "Highest rated"))
                        else listOf("price_asc" to tr(R.string.msg_price_low_to_high, "Price: low to high"), "price_desc" to tr(R.string.msg_price_high_to_low, "Price: high to low"))
                    (listOf("recent" to tr(R.string.msg_recently_added, "Recently added")) + sorts).forEach { (key,label) ->
                        DropdownMenuItem(text={Text(label)},onClick={sort=key;expanded=false})
                    }
                }
            }
        }
        (error ?: if (favorites.loadFailed) tr(R.string.msg_couldn_t_load_favourites, "Couldn't load favourites") else null)?.let { message ->
            TextButton(onClick = { favorites.refresh(); reload++ }) { Text(stringResource(R.string.msg_1_retry, message), color = Color(0xFFB3261E)) }
        }
        notice?.let { product ->
            val line = lines[product.id]
            if (line != null && sync.displayedQty(line) > 0) {
                TextButton(onClick = onOpenCart) { Text(stringResource(R.string.msg_1_added_view_cart, product.name), color = Color(0xFF15803D)) }
            }
        }
        when {
            loading -> Box(Modifier.weight(1f).fillMaxWidth(),contentAlignment=Alignment.Center){BrandLoader()}
            favorites.loadFailed && count == 0 -> Unit
            query.isNotBlank() && (if (tab == FavoriteTab.Restaurants) filteredRestaurants.isEmpty() else filteredProducts.isEmpty()) ->
                FavoriteEmptyState(stringResource(R.string.no_match), stringResource(R.string.try_search))
            tab==FavoriteTab.Restaurants && filteredRestaurants.isEmpty() -> FavoriteEmptyState(stringResource(R.string.no_restaurants),stringResource(R.string.save_restaurant))
            tab!=FavoriteTab.Restaurants && filteredProducts.isEmpty() -> FavoriteEmptyState(if(tab==FavoriteTab.Food)stringResource(R.string.no_food) else stringResource(R.string.no_groceries),stringResource(R.string.save_heart))
            else -> LazyColumn(Modifier.weight(1f).fillMaxWidth(),contentPadding=PaddingValues(start=16.dp,end=16.dp,top=4.dp,bottom=22.dp),verticalArrangement=Arrangement.spacedBy(Buzz.inset)) {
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
    EmptyState(FoodBuzzIcons.Heart, title, subtitle)
}

@Composable
private fun FavoriteRestaurantCard(restaurant:RestaurantSummary,onOpen:()->Unit,onRemove:()->Unit) {
    BuzzCard(Modifier.fillMaxWidth().clickable(onClick = onOpen)) {
        Row(Modifier.padding(12.dp),verticalAlignment=Alignment.CenterVertically) {
            CatalogPhoto(restaurant.name, ApiClient.shopCoverImageUrl(restaurant),
                Modifier.size(100.dp).clip(Buzz.field), categoryIconRes(restaurant))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(restaurant.name,fontWeight=FontWeight.Bold,fontSize=16.sp,maxLines=1,overflow=TextOverflow.Ellipsis)
                Text(restaurant.description ?: tr(R.string.msg_restaurant, "Restaurant"),fontSize=12.sp,color=BuzzSecondary,maxLines=2,overflow=TextOverflow.Ellipsis)
                Text(if(restaurant.ratingCount>0)tr(R.string.msg_1_2_reviews, "★ %1\$s · %2\$s reviews", "%.1f".format(restaurant.ratingAvg), restaurant.ratingCount) else tr(R.string.msg_discover_the_menu, "Discover the menu"),fontSize=12.sp,color=BuzzSecondary)
                Text(if(restaurant.businessType=="grocery")tr(R.string.msg_grocery_shop_1597, "Grocery shop") else if(restaurant.deliveryMode=="restaurant")tr(R.string.msg_restaurant_delivery, "Restaurant delivery") else tr(R.string.msg_foodbuzz_delivery, "FoodBuzz delivery"),
                    fontSize=11.sp,color=Maroon,fontWeight=FontWeight.SemiBold)
                Row(verticalAlignment=Alignment.CenterVertically) {
                    TextButton(onClick=onOpen){Text(stringResource(R.string.msg_view_store),color=Maroon)}
                    TextButton(onClick=onRemove){Text(stringResource(R.string.msg_saved),color=Color(0xFFB32650))}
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
    BuzzCard(Modifier.fillMaxWidth()) {
        Row(Modifier.padding(12.dp),verticalAlignment=Alignment.CenterVertically) {
            CatalogPhoto(product.name, product.imageUrl, Modifier.size(100.dp).clip(Buzz.field))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(product.name,fontWeight=FontWeight.Bold,fontSize=15.sp,maxLines=2,overflow=TextOverflow.Ellipsis)
                TextButton(onClick=onOpenStore,contentPadding=PaddingValues(0.dp)){Text(product.storeName,color=BuzzSecondary,fontSize=12.sp)}
                Text(formatTaka(product.pricePoisha),fontWeight=FontWeight.ExtraBold,color=BrandOrange,fontSize=16.sp)
                if(!product.isAvailable) Text(stringResource(R.string.unavailable),fontSize=11.sp,color=Color(0xFFB3261E))
                else if(!product.storeOpen) Text(stringResource(R.string.closed),fontSize=11.sp,color=Color(0xFF9A6A20))
                Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(3.dp)) {
                    ProductCartControl(
                        cartQty = qty,
                        onAdd = { if (product.hasModifiers) onOpenStore() else step(1) },
                        onIncrement = { step(1) }, onDecrement = { step(-1) },
                        enabled = product.isAvailable && product.storeOpen && product.stockStatus != "out_of_stock",
                        loading = loading,
                        label = stringResource(if (product.hasModifiers) R.string.customize else R.string.add),
                    )
                    TextButton(onClick=onRemove,contentPadding=PaddingValues(horizontal=6.dp,vertical=5.dp)){Text("♥",color=Color(0xFFB32650),fontSize=18.sp)}
                }
            }
        }
    }
}

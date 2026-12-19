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
    onCartChanged: (CartState) -> Unit,
    isActive: Boolean = true,
) {
    val scope= rememberCoroutineScope()
    var data by remember { mutableStateOf(FavoritesData(emptyList(),emptyList(),emptyList())) }
    var tab by remember { mutableStateOf(FavoriteTab.Restaurants) }
    var query by remember { mutableStateOf("") }
    var sort by remember { mutableStateOf("recent") }
    var loading by remember { mutableStateOf(true) }
    var busyId by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }

    var reload by remember { mutableIntStateOf(0) }
    LaunchedEffect(isActive, reload) {
        if (!isActive) return@LaunchedEffect
        loading = true
        error = null
        notice = null
        try { data = ApiClient.fetchUnifiedFavorites() }
        catch (e: kotlinx.coroutines.CancellationException) { throw e }
        catch (e: ApiException) { error = friendlyError(e.code) }
        catch (e: Exception) { error = e.message ?: "Couldn't load favourites" }
        finally { loading = false }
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
        error?.let { message ->
            TextButton(onClick = { reload++ }) { Text("$message · Retry", color = Color(0xFFB3261E)) }
        }
        notice?.let { message ->
            TextButton(onClick = onOpenCart) { Text("$message View cart", color = Color(0xFF15803D)) }
        }
        when {
            loading -> Box(Modifier.weight(1f).fillMaxWidth(),contentAlignment=Alignment.Center){CircularProgressIndicator(color=Maroon)}
            error != null && count == 0 -> Unit
            query.isNotBlank() && (if (tab == FavoriteTab.Restaurants) filteredRestaurants.isEmpty() else filteredProducts.isEmpty()) ->
                FavoriteEmptyState("No matches", "Try another search.")
            tab==FavoriteTab.Restaurants && filteredRestaurants.isEmpty() -> FavoriteEmptyState("No favourite restaurants yet","Save restaurants using the heart button while browsing.")
            tab!=FavoriteTab.Restaurants && filteredProducts.isEmpty() -> FavoriteEmptyState(if(tab==FavoriteTab.Food)"No favourite food yet" else "No favourite groceries yet","Tap the heart on a product to save it here.")
            else -> LazyColumn(Modifier.weight(1f).fillMaxWidth(),contentPadding=PaddingValues(start=16.dp,end=16.dp,top=4.dp,bottom=22.dp),verticalArrangement=Arrangement.spacedBy(12.dp)) {
                if(tab==FavoriteTab.Restaurants) items(filteredRestaurants,key={it.id}) { restaurant ->
                    FavoriteRestaurantCard(restaurant=restaurant,onOpen={onOpenRestaurant(restaurant.id,restaurant.name)},onRemove={
                        scope.launch { try { ApiClient.removeFavourite(restaurant.id);data=data.copy(restaurants=data.restaurants.filterNot{it.id==restaurant.id}) } catch(e:Exception){error=e.message} }
                    })
                } else items(filteredProducts,key={it.id}) { product ->
                    FavoriteProductCard(product=product,busy=busyId!=null,onOpenStore={onOpenRestaurant(product.storeId,product.storeName)},onRemove={
                        scope.launch { try { ApiClient.removeProductFavorite(product.type,product.id);data=if(product.type=="food")data.copy(food=data.food.filterNot{it.id==product.id}) else data.copy(grocery=data.grocery.filterNot{it.id==product.id}) } catch(e:Exception){error=e.message} }
                    },onAdd={
                        if(product.hasModifiers){onOpenRestaurant(product.storeId,product.storeName)}
                        else scope.launch {
                            busyId=product.id;error=null;notice=null
                            try {
                                val cart = ApiClient.addToCart(product.id, 1, null, emptyList(), java.util.UUID.randomUUID().toString())
                                onCartChanged(cart)
                                notice = "${product.name} added."
                            }
                            catch (e: kotlinx.coroutines.CancellationException) { throw e }
                            catch(e:ApiException){error=friendlyError(e.code)}
                            catch(e:Exception){error=e.message ?: "Couldn't add item"}
                            finally{busyId=null}
                        }
                    })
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
private fun FavoriteProductCard(product:FavoriteProduct,busy:Boolean,onOpenStore:()->Unit,onRemove:()->Unit,onAdd:()->Unit) {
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
                    Button(onClick=onAdd,enabled=!busy && product.isAvailable && product.storeOpen,contentPadding=PaddingValues(horizontal=12.dp,vertical=5.dp),
                        colors=ButtonDefaults.buttonColors(containerColor=Maroon)){Text(if(busy)"Adding…" else if(product.hasModifiers)"Choose options" else "Add to cart",fontSize=11.sp)}
                    TextButton(onClick=onRemove,contentPadding=PaddingValues(horizontal=6.dp,vertical=5.dp)){Text("♥",color=Color(0xFFB32650),fontSize=18.sp)}
                }
            }
        }
    }
}

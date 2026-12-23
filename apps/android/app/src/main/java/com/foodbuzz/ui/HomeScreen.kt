package com.foodbuzz.ui

import androidx.compose.ui.res.stringResource
import android.util.Log
import com.foodbuzz.BuildConfig

import androidx.compose.runtime.DisposableEffect
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle

import androidx.compose.ui.layout.ContentScale
import coil.compose.AsyncImage
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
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
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.foodbuzz.R
import com.foodbuzz.data.ApiClient
import com.foodbuzz.data.DeliveryLocationState
import com.foodbuzz.data.DeliveryLocationStore
import com.foodbuzz.data.ApiException
import com.foodbuzz.data.HomeBanner
import com.foodbuzz.data.HomeCoupon
import com.foodbuzz.data.RestaurantSummary
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

internal data class CategoryChip(val iconRes: Int, val label: String, val keyword: String)

internal val HOME_CATEGORIES get() = listOf(
    CategoryChip(R.drawable.ic_cat_biryani, tr(R.string.msg_biryani, "Biryani"), "biryani"),
    CategoryChip(R.drawable.ic_cat_kebab, tr(R.string.msg_grill_kebab, "Grill & Kebab"), "kebab"),
    CategoryChip(R.drawable.ic_cat_burger, tr(R.string.msg_burgers, "Burgers"), "burger"),
    CategoryChip(R.drawable.ic_cat_pizza, tr(R.string.msg_pizza, "Pizza"), "pizza"),
    CategoryChip(R.drawable.ic_cat_bengali, tr(R.string.msg_bengali, "Bengali"), "bengali"),
    CategoryChip(R.drawable.ic_cat_haleem, tr(R.string.msg_haleem, "Haleem"), "haleem"),
    CategoryChip(R.drawable.ic_cat_tea, tr(R.string.msg_tea_coffee, "Tea & Coffee"), "tea"),
    CategoryChip(R.drawable.ic_cat_healthy, tr(R.string.msg_healthy, "Healthy"), "salad"),
    CategoryChip(R.drawable.ic_cat_drinks, tr(R.string.msg_drinks, "Drinks"), "drink"),
    CategoryChip(R.drawable.ic_cat_dessert, tr(R.string.msg_desserts, "Desserts"), "dessert"),
    CategoryChip(R.drawable.ic_cat_chicken, tr(R.string.msg_chicken, "Chicken"), "chicken"),
    CategoryChip(R.drawable.ic_cat_beef, tr(R.string.msg_beef, "Beef"), "beef"),
    CategoryChip(R.drawable.ic_cat_fish, tr(R.string.msg_fish, "Fish"), "fish"),
    CategoryChip(R.drawable.ic_cat_snacks, tr(R.string.msg_snacks, "Snacks"), "snacks"),
    CategoryChip(R.drawable.ic_cat_street, tr(R.string.msg_street_foods, "Street Foods"), "street"),
)

/** Maps free text (restaurant/dish name + description) to a custom category illustration. */
internal fun categoryIconResForText(text: String): Int {
    val t = text.lowercase()
    return when {
        t == "চা" -> R.drawable.ic_cat_tea
        "kebab" in t || "grill" in t || "কাবাব" in t || "গ্রিল" in t -> R.drawable.ic_cat_kebab
        "burger" in t || "বার্গার" in t -> R.drawable.ic_cat_burger
        "pizza" in t || "পিৎজা" in t || "পিজ্জা" in t -> R.drawable.ic_cat_pizza
        "street" in t || "ফুচকা" in t || "চটপটি" in t -> R.drawable.ic_cat_street
        "biryani" in t || "kacchi" in t || "biriyani" in t || "বিরিয়ানি" in t || "বিরিয়ানি" in t || "কাচ্চি" in t || "তেহারি" in t || "খিচুড়ি" in t -> R.drawable.ic_cat_biryani
        "haleem" in t || "হালিম" in t -> R.drawable.ic_cat_haleem
        "bengali" in t || "thali" in t -> R.drawable.ic_cat_bengali
        "fish" in t || "hilsa" in t || "ilish" in t || "seafood" in t || "মাছ" in t || "ইলিশ" in t -> R.drawable.ic_cat_fish
        "chicken" in t || "murgi" in t || "মুরগি" in t || "চিকেন" in t -> R.drawable.ic_cat_chicken
        "beef" in t || "gorur" in t || "steak" in t || "mutton" in t || "গরু" in t || "বিফ" in t -> R.drawable.ic_cat_beef
        "snack" in t || "nugget" in t || "wings" in t || "fries" in t || "সিঙ্গারা" in t || "সমুচা" in t || "পিঠা" in t -> R.drawable.ic_cat_snacks
        "tea" in t || "coffee" in t || "চা " in t || "কফি" in t -> R.drawable.ic_cat_tea
        "salad" in t || "healthy" in t || "bowl" in t -> R.drawable.ic_cat_healthy
        "drink" in t || "juice" in t || "borhani" in t || "বোরহানি" in t || "লাচ্ছি" in t || "শরবত" in t -> R.drawable.ic_cat_drinks
        "dessert" in t || "cake" in t || "sweet" in t || "মিষ্টি" in t || "দই" in t || "পায়েস" in t -> R.drawable.ic_cat_dessert
        else -> R.drawable.ic_cat_bengali
    }
}

internal fun categoryIconRes(restaurant: RestaurantSummary): Int =
    categoryIconResForText(restaurant.name + " " + (restaurant.description ?: ""))

internal fun dishIconRes(dishName: String): Int = categoryIconResForText(dishName)

/**
 * Customer home (foodpanda-style): premium plum location/search header, promo hero,
 * quick-action circles, category circles, offer tiles, restaurant cards.
 */
private val GoldOrangeBrush = Brush.horizontalGradient(listOf(BrandGold, BrandOrange))

private val PromoFreeDeliveryBrush = Brush.horizontalGradient(listOf(BrandOrange, Color(0xFFF25C05)))

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    email: String,
    onOpenRestaurant: (RestaurantSummary) -> Unit,
    onOpenCart: () -> Unit,
    onOpenOrders: () -> Unit,
    onLogout: () -> Unit,
    onSwitchWorkspace: (() -> Unit)? = null,
    onOpenAccount: (() -> Unit)? = null,
    onOpenGrocery: (() -> Unit)? = null,
    initialFavouritesOnly: Boolean = false,
    onOpenExplore: (String) -> Unit = {},
    cartState: com.foodbuzz.data.CartState? = null,
    onCartStateChange: (com.foodbuzz.data.CartState) -> Unit = {},
    cartSync: CartQuantitySync? = null,
    isActive: Boolean = true,
    onSearchSubmitted: (String) -> Unit = {},
) {
    val isActiveNow = androidx.compose.runtime.rememberUpdatedState(isActive)
    var restaurants by remember { mutableStateOf<List<RestaurantSummary>>(emptyList()) }
    var banners by remember { mutableStateOf<List<HomeBanner>>(emptyList()) }
    var coupons by remember { mutableStateOf<List<HomeCoupon>>(emptyList()) }
    var discoverySections by remember { mutableStateOf<List<com.foodbuzz.data.DiscoverySection>>(emptyList()) }
    var discoveryError by remember { mutableStateOf<String?>(null) }
    // Remote configuration (both variants, each from its own environment;
    // bundled defaults match the standard homepage exactly).
    val remoteConfig by com.foodbuzz.data.RemoteConfigRepository.config.collectAsState()
    val displaySections = remember(discoverySections, remoteConfig) {
        val base = com.foodbuzz.data.applyRemoteConfig(discoverySections, remoteConfig)
        // Home discovery is restaurant-only (backend enforces too): never
        // render a grocery business inside restaurant sections.
        base.map { section ->
            if (section.restaurants.any { it.businessType == "grocery" }) {
                section.copy(restaurants = section.restaurants.filter { it.businessType != "grocery" })
            } else {
                section
            }
        }
    }
    val announcementVisible = remoteConfig.feature("announcements") &&
        remoteConfig.announcement.visible &&
        remoteConfig.announcement.message.isNotBlank()
    val showCategories = remoteConfig.section("categories")?.visible ?: true
    val categoryCfg = remoteConfig.section("categories")
    val orderedCategories = remember(remoteConfig) {
        val ord = categoryCfg?.categoryOrder ?: emptyList()
        if (ord.isEmpty()) HOME_CATEGORIES
        else HOME_CATEGORIES.sortedBy { cat ->
            ord.indexOf(cat.keyword).let { if (it < 0) Int.MAX_VALUE else it }
        }
    }
    var copiedCode by remember { mutableStateOf<String?>(null) }
    var expandedCategories by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var query by remember { mutableStateOf("") }
    var favIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var filterMode by remember { mutableStateOf(if (initialFavouritesOnly) "fav" else "all") }
    // Shared observable delivery location: saved address wins over device
    // GPS; both re-resolve on resume and after address mutations, so Home
    // updates immediately without restarting the app.
    val deliveryState by DeliveryLocationStore.state.collectAsState()
    var guestPicker by remember { mutableStateOf(false) }
    if (guestPicker) GuestPin { guestPicker = false }
    val hasDeliveryAddress = deliveryState.selectedAddress != null
    val locationLabel = if (deliveryState.detecting && deliveryState.selectedAddress == null) {
        tr(R.string.msg_detecting_location, "Detecting location…")
    } else {
        deliveryState.label
    }
    var lastDiscoveryKey by remember { mutableStateOf<String?>(null) }
    var discoveryJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    // True until the first successful restaurants fetch: filter-pill counts
    // must never render as 0 from the initial empty list.
    var restaurantsLoaded by remember { mutableStateOf(false) }
    // True while a discovery fetch is in flight: the featured-sections error
    // card and skeleton key off this so a pending request never looks failed.
    var discoveryLoading by remember { mutableStateOf(true) }
    // Generation guard: only the newest discovery fetch may apply its result.
    var discoveryGen by remember { mutableStateOf(0) }
    // Pull-to-refresh (gesture only engages at scroll top; see PullToRefreshBox
    // around the LazyColumn). Separate from `loading`: refresh never swaps
    // existing content for the full-screen loader.
    var refreshing by remember { mutableStateOf(false) }
    var refreshError by remember { mutableStateOf<String?>(null) }
    val ptrState = rememberPullToRefreshState()

    fun discoveryKeyOf(state: DeliveryLocationState): String =
        "${state.effectiveLat},${state.effectiveLng},${state.effectiveArea}"
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    val context = androidx.compose.ui.platform.LocalContext.current

    fun copyCouponCode(code: String) {
        val clipboard = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
        clipboard.setPrimaryClip(android.content.ClipData.newPlainText(tr(R.string.msg_foodbuzz_promo_code, "FoodBuzz promo code"), code))
        copiedCode = code
        android.widget.Toast.makeText(context, tr(R.string.msg_code_1_copied_apply_it_in_your_cart, "Code %1\$s copied — apply it in your cart", code), android.widget.Toast.LENGTH_LONG).show()
    }

    /**
     * Homepage data load. With [isRefresh] = false this is the initial load
     * (drives the full-screen loading state); with true (pull-to-refresh) the
     * initial-loading flag is untouched, existing content stays visible, and
     * a restaurants failure is reported via the return value instead of the
     * section error state. Returns false when the restaurants fetch failed.
     * Each section is independent: a failure never cancels siblings, and
     * discovery is owned solely by refreshDiscovery() below.
     */
    suspend fun loadData(isRefresh: Boolean): Boolean {
        var restaurantsOk = true
        if (!isRefresh) {
            loading = true
            error = null
        }
        try {
            coroutineScope {
                val bannersD = async { runCatching { ApiClient.fetchHomeBanners() } }
                val couponsD = async { runCatching { ApiClient.fetchHomeCoupons() } }
                val favsD = async { runCatching { ApiClient.fetchFavourites() } }
                // Address refresh starts concurrently (not after the awaits
                // below) so its state change can drive discovery earlier.
                val locD = async { DeliveryLocationStore.refreshFromBackend() }
                val restaurantsD = async { ApiClient.fetchRestaurants(query.trim()) }
                runCatching { restaurantsD.await() }
                    .onSuccess { restaurants = it; restaurantsLoaded = true }
                    .onFailure { e ->
                        // Cancellation is lifecycle, not a section failure.
                        if (e is kotlinx.coroutines.CancellationException) throw e
                        restaurantsOk = false
                        if (!(isRefresh && restaurantsLoaded)) {
                            error = friendlyNetworkError(e)
                        }
                    }
                bannersD.await().onSuccess { banners = it }
                couponsD.await().onSuccess { coupons = it }
                // Resolve the shared delivery location (started concurrently
                // above); the resulting state change drives
                // refreshDiscovery() with saved-address coords.
                locD.await()
                favsD.await().onSuccess { favIds = it.map { f -> f.id }.toSet() }
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: ApiException) {
            restaurantsOk = false
            if (!(isRefresh && restaurantsLoaded)) error = friendlyError(e.code)
        } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
            restaurantsOk = false
            if (!(isRefresh && restaurantsLoaded)) error = friendlyNetworkError(e)
        } finally {
            if (!isRefresh) loading = false
        }
        return restaurantsOk
    }

    fun load() {
        scope.launch {
            // Bound the whole load: a stalled connection must never leave
            // the full-screen loader spinning (loadData's finally is skipped
            // when its block is timed out, so reset loader/error here).
            val ok = withTimeoutOrNull(30_000) { loadData(isRefresh = false) }
            if (ok == null) {
                if (!restaurantsLoaded) {
                    error = tr(R.string.msg_couldn_t_reach_the_server_check_your_connection_and, "Couldn't reach the server — check your connection and try again.")
                }
                loading = false
            }
        }
    }

    /**
     * Single discovery fetcher (featured sections). Key-deduped against the
     * effective delivery location and generation-guarded: a superseded fetch
     * — including one cancelled by a newer key — can neither overwrite newer
     * sections nor record a cancellation as an error. Existing sections stay
     * visible during refresh; errors only surface when nothing is loaded.
     */
    fun refreshDiscovery(
        force: Boolean = false,
        onSettled: ((Boolean) -> Unit)? = null,
    ): kotlinx.coroutines.Job? {
        val st = DeliveryLocationStore.state.value
        val key = discoveryKeyOf(st)
        if (!force && key == lastDiscoveryKey) {
            onSettled?.invoke(discoveryError == null)
            return discoveryJob
        }
        lastDiscoveryKey = key
        val gen = ++discoveryGen
        discoveryLoading = true
        discoveryJob?.cancel()
        val job = scope.launch {
            var ok = false
            try {
                val sections = ApiClient.fetchDiscoveryHome(
                    lat = st.effectiveLat,
                    lng = st.effectiveLng,
                    area = st.effectiveArea,
                )
                if (gen == discoveryGen) {
                    discoverySections = sections
                    discoveryError = null
                    discoveryLoading = false
                    ok = true
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                // Superseded by a newer fetch: never an error, never applied.
                throw e
            } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
                if (gen == discoveryGen) {
                    discoveryError = e.message ?: "discovery_failed"
                    discoveryLoading = false
                }
            }
            if (gen == discoveryGen) onSettled?.invoke(ok)
        }
        discoveryJob = job
        return job
    }

    /**
     * Pull-to-refresh: reloads remote config (categories/announcement/themes,
     * force — ETag keeps it cheap), restaurants/banners/coupons/favourites,
     * and featured discovery, keeping all existing content visible. Guarded
     * against concurrent runs (and the initial load). Failures preserve
     * content and surface one small dismissible message.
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
                val completed = withTimeoutOrNull(20_000) {
                    runCatching { com.foodbuzz.data.RemoteConfigRepository.refresh(force = true) }
                        .onFailure { e ->
                            if (e is kotlinx.coroutines.CancellationException) throw e
                        }
                    if (!loadData(isRefresh = true)) failed = true
                    var discOk = true
                    refreshDiscovery(force = true) { ok -> discOk = ok }?.join()
                    if (!discOk) failed = true
                    true
                }
                if (completed == null) failed = true
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } finally {
                refreshing = false
                if (failed && (restaurantsLoaded || discoverySections.isNotEmpty())) {
                    refreshError = tr(R.string.msg_couldn_t_refresh_showing_previous_results, "Couldn't refresh — showing previous results")
                }
            }
        }
    }

    fun applyFilter(mode: String) {
        filterMode = mode
    }

    fun toggleFavourite(restaurant: RestaurantSummary) {
        if (ApiClient.accessToken == null) { onOpenAccount?.invoke(); return }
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
            } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
                error = e.message ?: tr(R.string.msg_couldn_t_update_favourite, "Couldn't update favourite")
            }
        }
    }

    LaunchedEffect(Unit) { load() }

    val visibleRestaurants = restaurants.filter { r ->
        when (filterMode) {
            "fav" -> r.id in favIds
            "top" -> r.ratingAvg >= 4.5
            "lowmin" -> r.minOrderPoisha <= 20_000
            else -> true
        }
    }

    val headerCollapse = rememberHeaderCollapseProgress(listState)

    // Transient pull-to-refresh failure note: auto-dismisses, manual dismiss
    // also available. Content is preserved either way.
    LaunchedEffect(refreshError) {
        val msg = refreshError ?: return@LaunchedEffect
        delay(4_000)
        if (refreshError == msg) refreshError = null
    }

    // Visibility predicates shared by rendering and pillsIndex accounting.
    val skeletonVisible = discoveryLoading && displaySections.isEmpty()
    val discoveryErrorVisible = discoveryError != null &&
        displaySections.isEmpty() && !loading && !discoveryLoading

    // Index of the filter-pills row in the LazyColumn (for the search filter button).
    val pillsIndex = 1 + (if (refreshError != null) 1 else 0) + (if (copiedCode != null) 1 else 0) + (if (showCategories) 1 else 0) + (if (coupons.isNotEmpty()) 1 else 0) + (if (announcementVisible) 1 else 0) + (if (skeletonVisible) 1 else 0) + (if (discoveryErrorVisible) 1 else 0) + displaySections.size

    // Time-based collections flip at schedule boundaries: refresh discovery
    // on foreground and every minute while Home is composed (the endpoint
    // itself is edge-cached for 60s, so this stays cheap).
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME && isActiveNow.value) {
                // Returning from Location Settings / background / other screens:
                // re-resolve saved address + re-detect device GPS. Resulting
                // state changes drive the discovery-refresh effect below.
                scope.launch {
                    DeliveryLocationStore.refreshFromBackend()
                    DeliveryLocationStore.detectDeviceLocation(context)
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // Refresh location-dependent discovery immediately when the effective
    // delivery location changes. refreshDiscovery() cancels + supersedes any
    // obsolete in-flight fetch and dedupes identical keys.
    LaunchedEffect(deliveryState.effectiveLat, deliveryState.effectiveLng, deliveryState.effectiveArea) {
        refreshDiscovery()
    }
    LaunchedEffect(isActive, lifecycleOwner) {
        if (!isActive) return@LaunchedEffect
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                kotlinx.coroutines.delay(60_000)
                if (!isActiveNow.value) continue
                // Periodic refresh goes through the same generation-guarded path
                // (forced, since the key is unchanged) so responses can't race.
                refreshDiscovery(force = true)
                // Both variants: keep the browse list fresh on the same cadence
                // as discovery so renames/ETA/open changes appear without reopening.
                runCatching {
                    restaurants = ApiClient.fetchRestaurants(query.trim())
                    restaurantsLoaded = true
                }.onFailure { if (it is kotlinx.coroutines.CancellationException) throw it }
                if (BuildConfig.IS_NEXT) {
                    Log.d("FBNextHome", "discovery refreshed sections=${discoverySections.map { it.key }}")
                }
            }
        }
    }

    Column(modifier = Modifier.fillMaxSize().background(themeColor(remoteConfig.theme.creamColor, CreamBg))) {
        // ── Unified global header (location variant + search slot) ───────
        FoodBuzzAppHeader(
            locationText = if (deliveryState.guestPin != null && !hasDeliveryAddress) stringResource(R.string.guest_pin_set) else locationLabel,
            onBellClick = { onOpenOrders() },
            onAvatarClick = { onOpenAccount?.invoke() ?: onLogout() },
            onWorkspacesClick = onSwitchWorkspace,
            collapseProgress = headerCollapse,
            bottomContent = {
                Column(modifier = Modifier.padding(horizontal = 16.dp)) {
                // Display-only search pill: tapping anywhere opens Search with
                // the current text transferred + auto-executed. The maroon
                // filter button at the right stays independent (scrolls to
                // the filter pills) and does not trigger navigation. Text
                // editing happens on the Search screen itself.
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp)
                        .clip(Buzz.pill)
                        .background(Color.White)
                        .clickable { onSearchSubmitted(query) }
                        .padding(start = 14.dp, end = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    FoodBuzzIcon(FoodBuzzIcons.Search, tint = BuzzSecondary, size = 19.dp)
                    Spacer(Modifier.width(8.dp))
                    Text(
                        if (query.isBlank()) stringResource(R.string.search_home) else query,
                        color = if (query.isBlank()) Color(0xFF9A909D) else BuzzInk,
                        fontSize = 14.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Box(
                        modifier = Modifier
                            .size(42.dp)
                            .clip(CircleShape)
                            .background(Maroon)
                            .clickable {
                                scope.launch { runCatching { listState.animateScrollToItem(pillsIndex) } }
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(Buzz.tight)) {
                            repeat(3) { row ->
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Box(modifier = Modifier.width(6.dp).height(2.dp).background(Color.White))
                                    Box(modifier = Modifier.size(5.dp).clip(CircleShape).background(BrandGold))
                                    Box(modifier = Modifier.width(if (row == 1) 4.dp else 6.dp).height(2.dp).background(Color.White))
                                }
                            }
                        }
                    }
                }
                    Spacer(Modifier.height(14.dp))
                }
            },
        )

        // Pull-to-refresh engages only on downward overscroll at the very
        // top (nested-scroll contract); normal vertical scrolling and the
        // horizontal category/filter rows are unaffected.
        PullToRefreshBox(
            isRefreshing = refreshing,
            onRefresh = { pullToRefresh() },
            state = ptrState,
            indicator = {
                PullToRefreshDefaults.Indicator(
                    state = ptrState,
                    isRefreshing = refreshing,
                    // Custom indicator content is placed at the Box default
                    // (top-start) unless aligned — center it explicitly.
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
            contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            // ── Pull-to-refresh failure note (content preserved) ─────
            refreshError?.let { msg ->
                item(key = "refresh-error") {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(Buzz.warm)
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                    ) {
                        Text(
                            msg,
                            fontSize = 12.5.sp,
                            color = BuzzSecondary,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            stringResource(R.string.msg_dismiss),
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = Maroon,
                            modifier = Modifier.clickable { refreshError = null }.padding(6.dp),
                        )
                    }
                }
            }

            // ── Homepage slider (admin-managed banners) ──────────────
            item {
                BannerSlider(
                    banners = banners,
                    onBannerClick = { banner ->
                        when (banner.targetType) {
                            "category" -> {
                                query = banner.targetValue.orEmpty()
                                load()
                            }
                            "restaurant" -> restaurants.firstOrNull { it.id == banner.targetValue }
                                ?.let { onOpenRestaurant(it) }
                            "promo" -> banner.targetValue?.let { copyCouponCode(it) }
                            else -> onOpenCart()
                        }
                    },
                    isActive = isActive,
                )
            }
            copiedCode?.let { code ->
                item {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        Text(
                            stringResource(R.string.msg_code_1_copied_paste_it_in_your_cart_at_checkout, code),
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = MaroonDark,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(onClick = onOpenCart) { Text(stringResource(R.string.msg_open_cart), fontSize = 12.5.sp) }
                    }
                }
            }

            // ── Categories ───────────────────────────────────────────
            if (showCategories) {
            item {
                Column {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        FoodBuzzIcon(FoodBuzzIcons.More, tint = BrandOrange, size = 18.dp)
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.shop_by), fontSize = 17.sp, fontWeight = FontWeight.ExtraBold, modifier = Modifier.weight(1f))
                        Text(
                            if (expandedCategories) stringResource(R.string.less) + " ↑" else stringResource(R.string.see_all) + " →",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color(0xFFF97316),
                            modifier = Modifier.clickable { expandedCategories = !expandedCategories }.padding(4.dp),
                        )
                    }
                    Spacer(Modifier.height(12.dp))
                    @Composable
                    fun CategoryTile(iconRes: Int, fallback: String, onClick: () -> Unit) {
                        val label = when (iconRes) {
                            R.drawable.ic_cat_biryani -> stringResource(R.string.cat_biryani)
                            R.drawable.ic_cat_kebab -> stringResource(R.string.cat_kebab)
                            R.drawable.ic_cat_burger -> stringResource(R.string.cat_burger)
                            R.drawable.ic_cat_pizza -> stringResource(R.string.cat_pizza)
                            R.drawable.ic_cat_bengali -> stringResource(R.string.cat_bengali)
                            R.drawable.ic_cat_haleem -> stringResource(R.string.cat_haleem)
                            R.drawable.ic_cat_tea -> stringResource(R.string.cat_tea)
                            R.drawable.ic_cat_healthy -> stringResource(R.string.cat_healthy)
                            R.drawable.ic_cat_drinks -> stringResource(R.string.cat_drinks)
                            R.drawable.ic_cat_dessert -> stringResource(R.string.cat_dessert)
                            R.drawable.ic_cat_chicken -> stringResource(R.string.cat_chicken)
                            R.drawable.ic_cat_beef -> stringResource(R.string.cat_beef)
                            R.drawable.ic_cat_fish -> stringResource(R.string.cat_fish)
                            R.drawable.ic_cat_snacks -> stringResource(R.string.cat_snacks)
                            R.drawable.ic_cat_street -> stringResource(R.string.cat_street)
                            R.drawable.ic_cat_more -> stringResource(R.string.more)
                            R.drawable.ic_cat_grocery -> stringResource(R.string.grocery)
                            else -> fallback
                        }
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier.fillMaxWidth().clickable(onClick = onClick),
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .aspectRatio(1f)
                                    .clip(when (categoryCfg?.iconStyle) { "circle" -> CircleShape; else -> Buzz.card })
                                    .background(if (categoryCfg?.iconStyle == "plain") Color.Transparent else Color.White)
                                    .then(
                                        if (categoryCfg?.iconStyle == "plain") Modifier
                                        else Modifier.border(
                                            1.dp,
                                            Color(0xFFF3E4D8),
                                            when (categoryCfg?.iconStyle) { "circle" -> CircleShape; else -> Buzz.card },
                                        ),
                                    ),
                                contentAlignment = Alignment.Center,
                            ) {
                                FoodBuzzIcon(iconRes, contentDescription = label, tint = Maroon, size = 38.dp)
                            }
                            Spacer(Modifier.height(5.dp))
                            Text(
                                label,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 2,
                                lineHeight = 15.sp,
                                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                    if (!expandedCategories) {
                        // Six equal tiles across the full width (reference layout).
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                            orderedCategories.take((categoryCfg?.limit ?: 4).coerceIn(1, 6)).forEach { category ->
                                Box(modifier = Modifier.weight(1f)) {
                                    CategoryTile(category.iconRes, category.label) {
                                        query = category.keyword
                                        load()
                                    }
                                }
                            }
                            if (onOpenGrocery != null) {
                                Box(modifier = Modifier.weight(1f)) {
                                    CategoryTile(R.drawable.ic_cat_grocery, tr(R.string.msg_grocery, "Grocery")) { onOpenGrocery.invoke() }
                                }
                            }
                            if (categoryCfg?.showMore != false) {
                                Box(modifier = Modifier.weight(1f)) {
                                    CategoryTile(R.drawable.ic_cat_more, tr(R.string.msg_more, "More")) { expandedCategories = true }
                                }
                            }
                        }
                    } else {
                        // Same 6-across geometry as the collapsed row above:
                        // identical tile size, padding and icon size in every
                        // row (previously 4-across made later rows' cards
                        // larger and their icons look smaller/inconsistent).
                        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                            val expandedTiles: List<Triple<Int, String, () -> Unit>> =
                                orderedCategories.map { category ->
                                    Triple(category.iconRes, category.label) {
                                        query = category.keyword
                                        load()
                                        expandedCategories = false
                                    }
                                } + if (onOpenGrocery != null) {
                                    listOf(
                                        Triple(R.drawable.ic_cat_grocery, tr(R.string.msg_grocery, "Grocery")) { onOpenGrocery.invoke() },
                                    )
                                } else {
                                    emptyList()
                                }
                            expandedTiles.chunked(6).forEach { rowTiles ->
                                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                                    rowTiles.forEach { (iconRes, label, onClick) ->
                                        Box(modifier = Modifier.weight(1f)) {
                                            CategoryTile(iconRes, label, onClick)
                                        }
                                    }
                                    if (rowTiles.size < 6) {
                                        repeat(6 - rowTiles.size) { Spacer(Modifier.weight(1f)) }
                                    }
                                }
                            }
                        }
                    }
                }
            }
            }

            // ── Deals (admin-created coupons, shown on homepage) ─────
            if (coupons.isNotEmpty()) {
                item {
                    Column {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                            FoodBuzzIcon(FoodBuzzIcons.Tag, tint = BrandOrange, size = 19.dp)
                            Spacer(Modifier.width(5.dp))
                            Text(stringResource(R.string.msg_deals_for_you), fontSize = 17.sp, fontWeight = FontWeight.ExtraBold, modifier = Modifier.weight(1f))
                            Text(stringResource(R.string.msg_tap_a_code_to_copy), fontSize = 12.sp, color = BuzzSecondary)
                        }
                        Spacer(Modifier.height(12.dp))
                        Column(verticalArrangement = Arrangement.spacedBy(Buzz.inset)) {
                            coupons.chunked(2).forEach { pair ->
                                Row(horizontalArrangement = Arrangement.spacedBy(Buzz.inset), modifier = Modifier.fillMaxWidth()) {
                                    pair.forEach { coupon ->
                                        Box(modifier = Modifier.weight(1f)) {
                                            CouponCard(coupon = coupon, onClick = { copyCouponCode(coupon.code) })
                                        }
                                    }
                                    if (pair.size == 1) Spacer(Modifier.weight(1f))
                                }
                            }
                        }
                    }
                }
            }

            // ── Location prompt (no delivery address saved yet) ──────
            if (!loading && !hasDeliveryAddress) {
                item(key = "location-prompt") {
                    BuzzCard(
                        modifier = Modifier.fillMaxWidth().clickable {
                            if (ApiClient.accessToken == null) guestPicker = true else onOpenAccount?.invoke()
                        },
                        shape = Buzz.card,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(14.dp),
                        ) {
                            Box(
                                modifier = Modifier.size(42.dp).clip(CircleShape).background(Buzz.rose),
                                contentAlignment = Alignment.Center,
                            ) {
                                if (deliveryState.detecting) {
                                    CircularProgressIndicator(modifier = Modifier.size(20.dp), color = Maroon, strokeWidth = 2.5.dp)
                                } else {
                                    FoodBuzzIcon(FoodBuzzIcons.Pin, tint = Maroon, size = 21.dp)
                                }
                            }
                            Spacer(Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    when {
                                        deliveryState.guestPin != null -> stringResource(R.string.guest_pin_set)
                                        deliveryState.detecting -> tr(R.string.msg_detecting_your_location, "Detecting your location…")
                                        else -> tr(R.string.msg_set_your_delivery_location, "Set your delivery location")
                                    },
                                    fontSize = 14.5.sp, fontWeight = FontWeight.Bold, color = BuzzInk,
                                )
                                Text(stringResource(R.string.msg_see_restaurants_that_can_deliver_to_you_with_real_di), fontSize = 12.5.sp, color = BuzzSecondary, lineHeight = 17.sp)
                            }
                            Text(stringResource(if (deliveryState.guestPin != null) R.string.msg_change else R.string.msg_add), fontSize = 13.sp, fontWeight = FontWeight.ExtraBold, color = Maroon)
                        }
                    }
                }
            }

            // ── Remote announcement (Next only, config-driven) ───────
            if (announcementVisible) {
                item(key = "remote-announcement") {
                    AnnouncementBanner(
                        announcement = remoteConfig.announcement,
                        colorHex = remoteConfig.announcementColorHex,
                    )
                }
            }

            // ── Featured skeleton while the first discovery fetch runs ──
            // (never an error state: a pending request is not a failure)
            if (skeletonVisible) {
                item(key = "discovery-skeleton") {
                    Column(verticalArrangement = Arrangement.spacedBy(Buzz.inset)) {
                        repeat(2) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(128.dp)
                                    .clip(Buzz.card)
                                    .background(Color(0xFFF3E9DC)),
                            )
                        }
                    }
                }
            }

            // ── Discovery failure state (Next only): never silently omit ──
            // Genuine failures only: never while any homepage/discovery
            // request is still in flight.
            if (discoveryErrorVisible) {
                item(key = "discovery-error") {
                    BuzzCard(
                        modifier = Modifier.fillMaxWidth(),
                        shape = Buzz.card,
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            FoodBuzzIcon(FoodBuzzIcons.Refresh, tint = Maroon, size = 26.dp)
                            Spacer(Modifier.height(8.dp))
                            Text(
                                stringResource(R.string.msg_couldn_t_load_featured_sections),
                                fontSize = 14.5.sp,
                                fontWeight = FontWeight.Bold,
                                color = MaroonDark,
                            )
                            Spacer(Modifier.height(4.dp))
                            Text(
                                stringResource(R.string.msg_check_your_connection_and_try_again),
                                fontSize = 12.5.sp,
                                color = BuzzSecondary,
                            )
                            Spacer(Modifier.height(10.dp))
                            FoodBuzzPrimaryButton(
                                text = stringResource(R.string.retry),
                                onClick = {
                                    load()
                                    refreshDiscovery(force = true)
                                },
                                modifier = Modifier.width(160.dp),
                            )
                        }
                    }
                }
            }

            // ── Discovery sections (one payload, data-driven) ────────
            displaySections.forEach { section ->
                item(key = "disc-" + section.key) {
                    DiscoverySectionBlock(
                        section = section,
                        onOpenRestaurant = onOpenRestaurant,
                        onOpenExplore = onOpenExplore,
                        cartState = cartState,
                        onCartStateChange = onCartStateChange,
                        cartSync = cartSync,
                        modifier = Modifier.padding(bottom = remoteConfig.theme.sectionSpacingDp.dp),
                    )
                }
            }

            // ── Filter pills (with counts) ───────────────────────────
            item {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(Buzz.gap)) {
                    item {
                        FilterPill(
                            label = if (restaurantsLoaded) tr(R.string.msg_all_1, "All · %1\$s", restaurants.size) else tr(R.string.msg_all, "All"),
                            selected = filterMode == "all",
                            onClick = { applyFilter("all") },
                        )
                    }
                    item {
                        FilterPill(
                            label = if (restaurantsLoaded) tr(R.string.msg_top_rated_1, "☆ Top rated · %1\$s", restaurants.count { it.ratingAvg >= 4.5 }) else tr(R.string.msg_top_rated, "☆ Top rated"),
                            selected = filterMode == "top",
                            onClick = { applyFilter("top") },
                        )
                    }
                    item {
                        FilterPill(
                            label = if (restaurantsLoaded) tr(R.string.msg_low_minimum_1, "％ Low minimum · %1\$s", restaurants.count { it.minOrderPoisha <= 20_000 }) else tr(R.string.msg_low_minimum, "％ Low minimum"),
                            selected = filterMode == "lowmin",
                            onClick = { applyFilter("lowmin") },
                        )
                    }
                    item {
                        val favSelected = filterMode == "fav"
                        Box(
                            modifier = Modifier
                                .clip(Buzz.pill)
                                .background(if (favSelected) Maroon else Color.White)
                                .border(1.dp, if (favSelected) Maroon else Color(0xFFE9E0D4), Buzz.pill)
                                .clickable { applyFilter("fav") }
                                .padding(horizontal = 14.dp, vertical = 9.dp),
                        ) {
                            Text(
                                "♥${if (favIds.isNotEmpty()) " · ${favIds.size}" else ""}",
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold,
                                color = if (favSelected) Color.White else BrandOrange,
                            )
                        }
                    }
                }
            }

            // ── Restaurant list ──────────────────────────────────────
            item {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.msg_all_restaurants), fontSize = 19.sp, fontWeight = FontWeight.ExtraBold)
                    Spacer(Modifier.weight(1f))
                    if (!loading && restaurantsLoaded) Text(stringResource(R.string.msg_1_places, visibleRestaurants.size), fontSize = 13.sp, color = BuzzSecondary)
                }
            }

            when {
                loading -> item {
                    Box(modifier = Modifier.fillMaxWidth().height(440.dp), contentAlignment = Alignment.Center) {
                        BrandLoader()
                    }
                }
                error != null -> item {
                    Column {
                        ErrorText(error)
                        Spacer(Modifier.height(8.dp))
                        Button(onClick = { load() }, colors = ButtonDefaults.buttonColors(containerColor = Maroon)) {
                            Text(stringResource(R.string.retry))
                        }
                    }
                }
                visibleRestaurants.isEmpty() -> item {
                    Text(
                        if (filterMode == "fav") tr(R.string.msg_no_favourites_yet_tap_on_a_restaurant_to_save_it, "No favourites yet — tap ♡ on a restaurant to save it.")
                        else tr(R.string.msg_no_restaurants_found_try_another_search, "No restaurants found. Try another search."),
                        color = Color(0xFF6B6159),
                    )
                }
                else -> items(visibleRestaurants, key = { it.id }) { restaurant ->
                    RestaurantCard(
                        restaurant = restaurant,
                        isFavourite = restaurant.id in favIds,
                        offerText = coupons.firstOrNull()?.let { tr(R.string.msg_use_code_1_at_checkout, "Use code %1\$s at checkout", it.code) },
                        onClick = { onOpenRestaurant(restaurant) },
                        onToggleFavourite = { toggleFavourite(restaurant) },
                    )
                }
            }
        }
        }
    }
}

@Composable
private fun FilterPill(label: String, selected: Boolean, gold: Boolean = false, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(Buzz.pill)
            .background(when { selected -> Maroon; gold -> Color(0xFFF4D58D); else -> Color.White })
            .border(1.dp, if (selected) Maroon else Color(0xFFE9E0D4), Buzz.pill)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 9.dp),
    ) {
        Text(
            label,
            fontSize = 12.5.sp,
            fontWeight = FontWeight.Bold,
            color = if (selected) Color.White else BuzzInk,
        )
    }
}

/** Auto-advancing homepage slider driven by admin-managed banners. */
@Composable
private fun BannerSlider(banners: List<HomeBanner>, onBannerClick: (HomeBanner) -> Unit, isActive: Boolean = true) {
    val isActiveNow = androidx.compose.runtime.rememberUpdatedState(isActive)
    if (banners.isEmpty()) {
        FoodBuzzBanner()
        return
    }
    val pagerState = rememberPagerState(pageCount = { banners.size })
    val bannerLifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(banners.size, isActive, bannerLifecycleOwner) {
        if (banners.size <= 1 || !isActive) return@LaunchedEffect
        bannerLifecycleOwner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                delay(4500)
                if (!isActiveNow.value) continue
                val next = (pagerState.currentPage + 1) % banners.size
                runCatching { pagerState.animateScrollToPage(next) }
            }
        }
    }
    Column {
        HorizontalPager(
            state = pagerState,
            modifier = Modifier.fillMaxWidth().height(178.dp),
        ) { page ->
            val banner = banners[page]
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .clip(RoundedCornerShape(24.dp))
                    .background(MaroonGradient)
                    .clickable { onBannerClick(banner) },
            ) {
                // Text block (left, on solid burgundy — never cropped)
                Column(
                    modifier = Modifier.weight(1.08f).fillMaxHeight().padding(start = 18.dp, top = 14.dp, bottom = 14.dp),
                    verticalArrangement = Arrangement.Center,
                ) {
                    Text(
                        text = buildAnnotatedString {
                            val words = banner.title.trim().split(Regex("\\s+"))
                            withStyle(SpanStyle(color = Color.White, fontStyle = FontStyle.Italic)) {
                                append(words.firstOrNull().orEmpty())
                            }
                                                        if (words.size > 1) {
                                withStyle(SpanStyle(color = BrandOrange, fontStyle = FontStyle.Italic)) {
                                    append("\n" + words.drop(1).joinToString(" "))
                                }
                            }
                        },
                        fontSize = 26.sp,
                        fontWeight = FontWeight.ExtraBold,
                        lineHeight = 30.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (!banner.subtitle.isNullOrBlank()) {
                        Spacer(Modifier.height(6.dp))
                        Text(
                            banner.subtitle,
                            color = Color.White.copy(alpha = 0.9f),
                            fontSize = 12.5.sp,
                            lineHeight = 17.sp,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (!banner.ctaLabel.isNullOrBlank()) {
                        Spacer(Modifier.height(10.dp))
                        Box(
                            modifier = Modifier
                                .clip(Buzz.pill)
                                .background(GoldOrangeBrush)
                                .padding(horizontal = 16.dp, vertical = 8.dp),
                        ) {
                            Text("${banner.ctaLabel} →", color = MaroonDark, fontSize = 13.sp, fontWeight = FontWeight.ExtraBold)
                        }
                    }
                }
                // Food photography (right) — fades into the burgundy panel
                Box(
                    modifier = Modifier.weight(0.92f).fillMaxHeight(),
                    contentAlignment = Alignment.Center,
                ) {
                    FoodBuzzIcon(FoodBuzzIcons.Biryani, tint = BrandGold, size = 72.dp)
                    if (!banner.imageUrl.isNullOrBlank()) {
                        AsyncImage(
                            model = banner.imageUrl,
                            contentDescription = banner.title,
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
                                        MaroonDark.copy(alpha = 0.95f),
                                        MaroonDark.copy(alpha = 0.25f),
                                        Color.Transparent,
                                    ),
                                ),
                            ),
                    )
                }
            }
        }
        if (banners.size > 1) {
            Spacer(Modifier.height(8.dp))
            Row(
                horizontalArrangement = Arrangement.Center,
                modifier = Modifier.fillMaxWidth(),
            ) {
                banners.forEachIndexed { index, _ ->
                    val selected = pagerState.currentPage == index
                    Box(
                        modifier = Modifier
                            .padding(horizontal = 3.dp)
                            .width(if (selected) 20.dp else 7.dp)
                            .height(7.dp)
                            .clip(Buzz.pill)
                            .background(if (selected) Maroon else Color(0xFFD8CDBB)),
                    )
                }
            }
        }
    }
}

/** One admin-created coupon as a big deal card (screenshot style); tap copies the code. */
@Composable
private fun CouponCard(coupon: HomeCoupon, onClick: () -> Unit) {
    val isFreeDelivery = coupon.type == "free_delivery"
    val headlineTop: String
    val headlineBottom: String?
    when (coupon.type) {
        "percent" -> {
            headlineTop = tr(R.string.msg_1_off, "%1\$s%% OFF", coupon.value)
            headlineBottom = coupon.maxDiscountPoisha?.let { tr(R.string.msg_up_to_1, "up to %1\$s", formatTaka(it)) }
        }
        "free_delivery" -> {
            headlineTop = tr(R.string.msg_free, "FREE")
            headlineBottom = coupon.maxDiscountPoisha?.let { tr(R.string.msg_free_delivery_up_to, "Free delivery up to %1\$s", formatTaka(it)) }
                ?: tr(R.string.msg_delivery, "DELIVERY")
        }
        else -> {
            headlineTop = formatTaka(coupon.value)
            headlineBottom = tr(R.string.msg_off_1047, "OFF")
        }
    }
    val decorationRes = when (coupon.type) {
        "percent" -> FoodBuzzIcons.Ticket
        "free_delivery" -> FoodBuzzIcons.Scooter
        else -> FoodBuzzIcons.Cash
    }
    val description = coupon.description ?: when (coupon.type) {
        "percent" -> tr(R.string.msg_1_off_197, "%1\$s%% off", coupon.value) + (coupon.maxDiscountPoisha?.let { tr(R.string.msg_up_to_1_29, " up to %1\$s", formatTaka(it)) } ?: "")
        "free_delivery" -> coupon.maxDiscountPoisha?.let { tr(R.string.msg_free_delivery_up_to, "Free delivery up to %1\$s", formatTaka(it)) }
            ?: tr(R.string.msg_free_delivery_on_your_order, "Free delivery on your order")
        else -> tr(R.string.msg_1_off_your_order, "%1\$s off your order", formatTaka(coupon.value))
    }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(22.dp))
            .background(
                if (isFreeDelivery) PromoFreeDeliveryBrush
                else MaroonGradient,
            )
            .clickable(onClick = onClick)
            .padding(14.dp),
    ) {
        Column {
            Row(verticalAlignment = Alignment.Top) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        headlineTop,
                        color = Color.White,
                        fontSize = 20.sp,
                        fontWeight = FontWeight.ExtraBold,
                        fontStyle = FontStyle.Italic,
                        lineHeight = 24.sp,
                    )
                    if (!headlineBottom.isNullOrBlank()) {
                        Text(
                            headlineBottom,
                            color = Color.White,
                            fontSize = 17.sp,
                            fontWeight = FontWeight.ExtraBold,
                            fontStyle = FontStyle.Italic,
                            lineHeight = 21.sp,
                        )
                    }
                }
                FoodBuzzIcon(decorationRes, tint = Color.White, size = 36.dp)
            }
            Spacer(Modifier.height(8.dp))
            Text(
                description,
                color = Color.White.copy(alpha = 0.88f),
                fontSize = 12.sp,
                lineHeight = 16.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (coupon.minOrderPoisha > 0) {
                Spacer(Modifier.height(4.dp))
                Text(stringResource(R.string.msg_min_order_1, formatTaka(coupon.minOrderPoisha)), color = Color.White.copy(alpha = 0.82f), fontSize = 11.5.sp)
            }
            Spacer(Modifier.height(12.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(Buzz.pill)
                    .background(Color.White)
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    coupon.code,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.ExtraBold,
                    color = MaroonDark,
                    modifier = Modifier.weight(1f),
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                )
                Text("⧉", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = Color(0xFFF97316))
            }
        }
    }
}


private fun offerColors(restaurant: RestaurantSummary): Pair<Color, Color> {
    val text = ((restaurant.name) + " " + (restaurant.description ?: "")).lowercase()
    return when {
        "biryani" in text -> Color(0xFFB45309) to Color(0xFFF59E0B)
        "burger" in text -> Color(0xFF9A3412) to Color(0xFFF97316)
        "salad" in text || "healthy" in text || "bowl" in text -> Buzz.success to Color(0xFF22C55E)
        else -> MaroonDark to Maroon
    }
}

@Composable
private fun RestaurantCard(
    restaurant: RestaurantSummary,
    isFavourite: Boolean,
    offerText: String? = null,
    onClick: () -> Unit,
    onToggleFavourite: () -> Unit,
) {
    val (dark, light) = offerColors(restaurant)
    Card(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = Color.White),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            // ── Large top photo (Foodpanda-style) ────────────────────
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(168.dp)
                    .background(Brush.horizontalGradient(listOf(dark, light))),
                contentAlignment = Alignment.Center,
            ) {
                CatalogPhoto(restaurant.name, ApiClient.shopCoverImageUrl(restaurant), Modifier.matchParentSize(), categoryIconRes(restaurant))
                if (restaurant.ratingAvg >= 4.5 && restaurant.ratingCount >= 20) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(10.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(Color(0xFFF4D58D))
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                        FoodBuzzIcon(FoodBuzzIcons.Star, tint = BuzzInk, size = 11.dp)
                        Spacer(Modifier.width(3.dp))
                        Text(stringResource(R.string.msg_top_rated_1051), fontSize = 10.5.sp, fontWeight = FontWeight.ExtraBold, color = BuzzInk)
                    }
                    }
                }
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(10.dp)
                        .size(36.dp)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.95f))
                        .clickable { onToggleFavourite() },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        if (isFavourite) "♥" else "♡",
                        fontSize = 19.sp,
                        color = if (isFavourite) Maroon else Color(0xFF9A909D),
                    )
                }
            }
            Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        restaurant.name,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.ExtraBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(8.dp))
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(Color(0xFFE7F6EE))
                            .padding(horizontal = 7.dp, vertical = 3.dp),
                    ) {
                        RatingRow(ratingAvg = restaurant.ratingAvg, ratingCount = restaurant.ratingCount)
                    }
                }
                restaurant.description?.let {
                    Spacer(Modifier.height(2.dp))
                    Text(it, fontSize = 12.5.sp, color = BuzzSecondary, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                Spacer(Modifier.height(6.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    FoodBuzzIcon(FoodBuzzIcons.Scooter, tint = Maroon, size = 15.dp)
                    Spacer(Modifier.width(4.dp))
                    Text(
                        stringResource(R.string.msg_1_min_2_1052, deliveryModeLabel(restaurant.deliveryMode), formatTaka(restaurant.minOrderPoisha)),
                        fontSize = 12.5.sp,
                        color = BuzzSecondary,
                    )
                }
                Text(
                    offerText ?: tr(R.string.msg_check_today_s_deals_in_the_coupons_above, "Check today's deals in the coupons above"),
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaroonDark,
                    modifier = Modifier.padding(top = 5.dp),
                )
            }
        }
    }
}

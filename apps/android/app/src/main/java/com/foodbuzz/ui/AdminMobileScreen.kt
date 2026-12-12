package com.foodbuzz.ui

import com.foodbuzz.BuildConfig
import androidx.activity.compose.BackHandler

import com.foodbuzz.ui.profile.ProfileUi

import com.foodbuzz.ui.profile.ProfileRepository

import com.foodbuzz.ui.profile.FoodBuzzProfileSettings

import com.foodbuzz.ui.profile.BrandingTarget
import com.foodbuzz.ui.profile.FoodBuzzAvatar
import com.foodbuzz.ui.profile.FoodBuzzImagePicker

import androidx.compose.foundation.verticalScroll

import androidx.compose.foundation.rememberScrollState

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.Alignment
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.ui.layout.ContentScale
import coil.compose.AsyncImage
import androidx.compose.material3.CardDefaults
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import com.foodbuzz.data.AdminUser
import androidx.compose.material3.OutlinedTextField
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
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
import com.foodbuzz.data.AdminPaymentClaim
import com.foodbuzz.data.AdminPromo
import com.foodbuzz.data.AdminRider
import com.foodbuzz.data.AvailableRider
import com.foodbuzz.data.OrderAssignment
import com.foodbuzz.data.MerchCollection
import com.foodbuzz.data.MerchMenuItemOption
import com.foodbuzz.data.MerchPlacement
import com.foodbuzz.data.AdminRestaurant
import com.foodbuzz.data.AdminStats
import com.foodbuzz.data.ApiClient
import com.foodbuzz.data.ApiException
import com.foodbuzz.data.HomeBanner
import com.foodbuzz.data.Order
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

private enum class AdminTab { Payments, Orders, Riders, Restaurants, Customers, Banners, Coupons, Merchandising, Categories, Reviews, Announcement }

/**
 * Admin mobile app: payment verification, dispatch, rider verification.
 * Uses the same /v1/admin APIs as the web console. Requires role=admin.
 */
@Composable
private fun collDaysText(days: List<Int>): String {
    if (days.isEmpty()) return "Every day"
    val names = listOf("Sun", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat")
    val ordered = listOf(1, 2, 3, 4, 5, 6, 0)
    return ordered.filter { it in days }.joinToString(", ") { names[it] }
}

@Composable
fun AdminMobileScreen(
    email: String,
    onLogout: () -> Unit,
    onSwitchWorkspace: (() -> Unit)? = null,
    isActive: Boolean = true,
) {
    var stats by remember { mutableStateOf<AdminStats?>(null) }
    var claims by remember { mutableStateOf<List<AdminPaymentClaim>>(emptyList()) }
    var orders by remember { mutableStateOf<List<Order>>(emptyList()) }
    var riders by remember { mutableStateOf<List<AdminRider>>(emptyList()) }
    var restaurants by remember { mutableStateOf<List<AdminRestaurant>>(emptyList()) }
    var users by remember { mutableStateOf<List<AdminUser>>(emptyList()) }
    var banners by remember { mutableStateOf<List<HomeBanner>>(emptyList()) }
    var promos by remember { mutableStateOf<List<AdminPromo>>(emptyList()) }
    var confirmDeleteBannerId by remember { mutableStateOf<String?>(null) }
    var confirmDeletePromoId by remember { mutableStateOf<String?>(null) }
    // Banner form
    var editingBannerId by remember { mutableStateOf<String?>(null) }
    var bTitle by remember { mutableStateOf("") }
    var bSubtitle by remember { mutableStateOf("") }
    var bImageUrl by remember { mutableStateOf("") }
    var bCta by remember { mutableStateOf("") }
    var bTargetType by remember { mutableStateOf("none") }
    var bTargetValue by remember { mutableStateOf("") }
    var bSort by remember { mutableStateOf("1") }
    var bActive by remember { mutableStateOf(true) }
    // Coupon form
    var editingPromoId by remember { mutableStateOf<String?>(null) }
    var cCode by remember { mutableStateOf("") }
    var cDesc by remember { mutableStateOf("") }
    var cType by remember { mutableStateOf("percent") }
    var cValue by remember { mutableStateOf("") }
    var cMaxDisc by remember { mutableStateOf("") }
    var cMinOrder by remember { mutableStateOf("") }
    var cActive by remember { mutableStateOf(true) }
    var searchQuery by remember { mutableStateOf("") }
    var merchPlacements by remember { mutableStateOf<List<MerchPlacement>>(emptyList()) }
    var merchSection by remember { mutableStateOf("featured_products") }
    var merchRestaurantQuery by remember { mutableStateOf("") }
    var merchSelectedRestaurantId by remember { mutableStateOf<String?>(null) }
    var merchSelectedRestaurantName by remember { mutableStateOf("") }
    var merchItemQuery by remember { mutableStateOf("") }
    var merchItems by remember { mutableStateOf<List<MerchMenuItemOption>>(emptyList()) }
    var merchSelectedItemId by remember { mutableStateOf<String?>(null) }
    var merchSelectedItemName by remember { mutableStateOf("") }
    var merchSort by remember { mutableStateOf("0") }
    var adminCategories by remember { mutableStateOf<List<com.foodbuzz.data.GlobalCategory>>(emptyList()) }
    var adminReviews by remember { mutableStateOf<List<com.foodbuzz.data.AdminReview>>(emptyList()) }
    // Home Announcement manager (Next admin; same remote-config draft/publish flow)
    var annConfigJson by remember { mutableStateOf<org.json.JSONObject?>(null) }
    var annPublishedVersion by remember { mutableStateOf(0) }
    var annEnabled by remember { mutableStateOf(false) }
    var annMessage by remember { mutableStateOf("") }
    var annBgColor by remember { mutableStateOf("#780020") }
    var annTextColor by remember { mutableStateOf("") }
    var annIconBgColor by remember { mutableStateOf("") }
    var annIcon by remember { mutableStateOf("bell") }
    var annImageUrl by remember { mutableStateOf("") }
    var annStartText by remember { mutableStateOf("") }
    var annEndText by remember { mutableStateOf("") }
    var annError by remember { mutableStateOf<String?>(null) }
    var showAnnPublishConfirm by remember { mutableStateOf(false) }
    var moderationForId by remember { mutableStateOf<String?>(null) }
    var bizTypeFilter by remember { mutableStateOf("all") }
    var bizDeleteFor by remember { mutableStateOf<com.foodbuzz.data.AdminRestaurant?>(null) }
    var bizDeleteCounts by remember { mutableStateOf<org.json.JSONObject?>(null) }
    var bizConfirmName by remember { mutableStateOf("") }
    var moderationReason by remember { mutableStateOf("") }
    var catName by remember { mutableStateOf("") }
    var catDesc by remember { mutableStateOf("") }
    var catSort by remember { mutableStateOf("0") }
    var catImageId by remember { mutableStateOf<String?>(null) }
    var catImageCleared by remember { mutableStateOf(false) }
    var editCategoryId by remember { mutableStateOf<String?>(null) }
    var collCuisineIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var merchCollections by remember { mutableStateOf<List<MerchCollection>>(emptyList()) }
    var collTitle by remember { mutableStateOf("") }
    var collDesc by remember { mutableStateOf("") }
    var collStart by remember { mutableStateOf("06:00") }
    var collEnd by remember { mutableStateOf("11:00") }
    var collDays by remember { mutableStateOf<Set<Int>>(emptySet()) }
    var collBannerId by remember { mutableStateOf<String?>(null) }
    var collOrder by remember { mutableStateOf("0") }
    var pinCollectionId by remember { mutableStateOf<String?>(null) }
    var pinType by remember { mutableStateOf("restaurant") }
    var pinRestaurantQuery by remember { mutableStateOf("") }
    var pinRestaurantId by remember { mutableStateOf<String?>(null) }
    var pinRestaurantName by remember { mutableStateOf("") }
    var pinItemQuery by remember { mutableStateOf("") }
    var pinItems by remember { mutableStateOf<List<MerchMenuItemOption>>(emptyList()) }
    var pinItemId by remember { mutableStateOf<String?>(null) }
    var pinItemName by remember { mutableStateOf("") }
    var pinSort by remember { mutableStateOf("0") }
    var pinCollectionItems by remember { mutableStateOf<List<MerchPlacement>>(emptyList()) }
    var confirmDeleteCollectionId by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(pinRestaurantId, pinItemQuery, pinType) {
        val rid = pinRestaurantId
        if (rid != null && pinType == "product") {
            runCatching { pinItems = ApiClient.fetchMerchMenuItems(rid, pinItemQuery) }
        }
    }
    LaunchedEffect(pinCollectionId) {
        val cid = pinCollectionId
        if (cid != null) {
            runCatching { pinCollectionItems = ApiClient.fetchCollectionItems(cid) }
        }
    }
    LaunchedEffect(merchSelectedRestaurantId, merchItemQuery, merchSection) {
        val rid = merchSelectedRestaurantId
        if (rid != null && merchSection == "featured_products") {
            runCatching { merchItems = ApiClient.fetchMerchMenuItems(rid, merchItemQuery) }
        }
    }
    var tab by remember { mutableStateOf(AdminTab.Payments) }
    var bottomTab by remember { mutableStateOf(0) }
    var restaurantImages by remember { mutableStateOf<Map<String, String?>>(emptyMap()) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var busyId by remember { mutableStateOf<String?>(null) }
    var confirmCancelId by remember { mutableStateOf<String?>(null) }
    var assignmentPanelId by remember { mutableStateOf<String?>(null) }
    var assignmentView by remember { mutableStateOf<OrderAssignment?>(null) }
    var availableRiders by remember { mutableStateOf<List<AvailableRider>>(emptyList()) }
    var assignmentLoading by remember { mutableStateOf(false) }
    var reassignTargetId by remember { mutableStateOf<String?>(null) }
    var reassignReason by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()

    fun applyAnnConfig(cfg: org.json.JSONObject?) {
        val base = cfg ?: return
        annConfigJson = org.json.JSONObject(base.toString())
        val ann = base.optJSONObject("homepage")?.optJSONObject("announcement")
        annEnabled = ann?.optBoolean("visible", false) ?: false
        annMessage = ann?.optString("message") ?: ""
        annImageUrl = ann?.optString("imageUrl")?.takeIf { it.isNotBlank() && it != "null" } ?: ""
        annTextColor = ann?.optString("textColor")?.takeIf { it.isNotBlank() && it != "null" } ?: ""
        annIconBgColor = ann?.optString("iconBgColor")?.takeIf { it.isNotBlank() && it != "null" } ?: ""
        annIcon = ann?.optString("icon")?.takeIf { it in listOf("bell", "star", "tag", "gift", "clock", "percent") } ?: "bell"
        annBgColor = base.optJSONObject("theme")?.optString("announcement_color")?.takeIf { it.isNotBlank() } ?: "#780020"
        val fmt = java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")
        val zone = java.time.ZoneId.of("Asia/Dhaka")
        annStartText = if (ann != null && !ann.isNull("startAt")) {
            java.time.LocalDateTime.ofInstant(java.time.Instant.ofEpochMilli(ann.optLong("startAt")), zone).format(fmt)
        } else ""
        annEndText = if (ann != null && !ann.isNull("endAt")) {
            java.time.LocalDateTime.ofInstant(java.time.Instant.ofEpochMilli(ann.optLong("endAt")), zone).format(fmt)
        } else ""
    }

    fun buildAnnConfig(): org.json.JSONObject? {
        annError = null
        val base = annConfigJson
        if (base == null) {
            annError = "Configuration not loaded yet — tap Refresh."
            return null
        }
        val hexRe = Regex("^#[0-9A-Fa-f]{6}$")
        fun hexOk(v: String) = v.isBlank() || hexRe.matches(v.trim())
        if (!hexOk(annBgColor) || !hexOk(annTextColor) || !hexOk(annIconBgColor)) {
            annError = "Colors must look like #780020 (or be left blank)."
            return null
        }
        fun parseDhaka(text: String, label: String): Long? {
            if (text.isBlank()) return null
            return try {
                java.time.LocalDateTime.parse(
                    text.trim(),
                    java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"),
                ).atZone(java.time.ZoneId.of("Asia/Dhaka")).toInstant().toEpochMilli()
            } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
                annError = "$label must look like 2027-01-10 23:59 (Asia/Dhaka)."
                -1L
            }
        }
        val startMs = parseDhaka(annStartText, "Start")
        if (annError != null) return null
        val endMs = parseDhaka(annEndText, "Expiry")
        if (annError != null) return null
        if (startMs != null && endMs != null && endMs <= startMs) {
            annError = "Expiry must be after Start."
            return null
        }
        val copy = org.json.JSONObject(base.toString())
        val homepage = copy.optJSONObject("homepage") ?: org.json.JSONObject().also { copy.put("homepage", it) }
        val ann = homepage.optJSONObject("announcement") ?: org.json.JSONObject()
        ann.put("visible", annEnabled)
        ann.put("message", annMessage.take(200))
        if (annImageUrl.isBlank()) ann.put("imageUrl", org.json.JSONObject.NULL) else ann.put("imageUrl", annImageUrl.trim())
        if (annTextColor.isBlank()) ann.remove("textColor") else ann.put("textColor", annTextColor.trim())
        if (annIconBgColor.isBlank()) ann.remove("iconBgColor") else ann.put("iconBgColor", annIconBgColor.trim())
        ann.put("icon", annIcon)
        if (startMs == null) ann.remove("startAt") else ann.put("startAt", startMs)
        if (endMs == null) ann.remove("endAt") else ann.put("endAt", endMs)
        homepage.put("announcement", ann)
        val theme = copy.optJSONObject("theme") ?: org.json.JSONObject().also { copy.put("theme", it) }
        theme.put("announcement_color", annBgColor.trim())
        return copy
    }

    suspend fun loadAll() {
        error = null
        try {
            // All dashboard fetches are independent: start them together and
            // await the core set first so the shell/content unblocks after
            // roughly one round-trip; secondary sections fill in as they land.
            coroutineScope {
                val statsD = async { ApiClient.fetchAdminStats() }
                val claimsD = async { ApiClient.fetchAdminPaymentClaims() }
                val ordersD = async { ApiClient.fetchAdminOrders() }
                val ridersD = async { ApiClient.fetchAdminRiders() }
                val restaurantsD = async { ApiClient.fetchAdminRestaurants() }
                val usersD = async { runCatching { ApiClient.fetchAdminUsers(searchQuery) } }
                val bannersD = async { runCatching { ApiClient.fetchAdminBanners() } }
                val promosD = async { runCatching { ApiClient.fetchAdminPromos() } }
                val placementsD = async { runCatching { ApiClient.fetchMerchPlacements() } }
                val collectionsD = async { runCatching { ApiClient.fetchMerchCollections() } }
                val categoriesD = async { runCatching { ApiClient.fetchAdminCategories() } }
                val reviewsD = async { runCatching { ApiClient.fetchAdminReviews() } }
                val annD = async {
                    if (BuildConfig.IS_NEXT) {
                        runCatching {
                            val rc = ApiClient.fetchAdminRemoteConfig()
                            annPublishedVersion = rc.optJSONObject("current")?.optInt("version") ?: 0
                            applyAnnConfig(rc.optJSONObject("draft")?.optJSONObject("config") ?: rc.optJSONObject("current")?.optJSONObject("config"))
                        }
                    }
                }
                val imagesD = async { runCatching { ApiClient.fetchRestaurants().associate { it.id to it.imageUrl } } }
                stats = statsD.await()
                claims = claimsD.await()
                orders = ordersD.await()
                riders = ridersD.await()
                restaurants = restaurantsD.await()
                loading = false
                usersD.await().onSuccess { users = it }
                bannersD.await().onSuccess { banners = it }
                promosD.await().onSuccess { promos = it }
                placementsD.await().onSuccess { merchPlacements = it }
                collectionsD.await().onSuccess { merchCollections = it }
                categoriesD.await().onSuccess { adminCategories = it }
                reviewsD.await().onSuccess { adminReviews = it }
                annD.await()
                imagesD.await().onSuccess { restaurantImages = it }
            }
        } catch (e: ApiException) {
            error = if (e.code == "admin_only") {
                "This account is not an admin. Sign in with an admin email (role=admin)."
            } else {
                friendlyError(e.code)
            }
        } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
            error = e.message ?: "Couldn't load admin data"
        } finally {
            loading = false
        }
    }

    LaunchedEffect(Unit) { loadAll() }

    fun assignmentStatusLabel(status: String): String = when (status) {
        "assigned" -> "Rider assigned"
        "offered" -> "Offer pending"
        "waiting" -> "Waiting for rider"
        else -> "No rider yet"
    }

    fun loadAssignmentPanel(orderId: String) {
        assignmentLoading = true
        scope.launch {
            try {
                assignmentView = ApiClient.fetchOrderAssignment(orderId)
                availableRiders = ApiClient.fetchAvailableRidersForOrder(orderId)
            } catch (e: ApiException) {
                error = friendlyError(e.code)
            } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
                error = e.message ?: "Couldn't load rider assignment"
            } finally {
                assignmentLoading = false
            }
        }
    }

    fun act(id: String, block: suspend () -> Unit) {
        busyId = id
        error = null
        scope.launch {
            try {
                block()
                loadAll()
            } catch (e: ApiException) {
                error = friendlyError(e.code)
            } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
                error = e.message ?: "Action failed"
            } finally {
                busyId = null
            }
        }
    }

    @Composable
    fun AdminBottomBar() {
        WorkspaceBottomNav(
            items = listOf(
                BottomNavItem(FoodBuzzIcons.Food, "Dashboard"),
                BottomNavItem(FoodBuzzIcons.Card, "Payments"),
                BottomNavItem(FoodBuzzIcons.Receipt, "Orders"),
                BottomNavItem(FoodBuzzIcons.Scooter, "Riders"),
                BottomNavItem(FoodBuzzIcons.Store, "Restaurants"),
            ),
            selected = bottomTab,
            onSelect = { idx ->
                bottomTab = idx
                tab = when (idx) {
                    1 -> AdminTab.Payments
                    2 -> AdminTab.Orders
                    3 -> AdminTab.Riders
                    4 -> AdminTab.Restaurants
                    else -> tab
                }
            },
        )
    }

    val headerListState = rememberLazyListState()
    val headerCollapse = rememberHeaderCollapseProgress(headerListState)
    var unifiedProfile by remember { mutableStateOf<ProfileUi?>(null) }
    var showAdminProfile by remember { mutableStateOf(false) }
    var adminBrandingRestaurants by remember { mutableStateOf<List<BrandingTarget>>(emptyList()) }
    LaunchedEffect(Unit) {
        runCatching { unifiedProfile = ProfileRepository.load(email) }
        runCatching {
            adminBrandingRestaurants = ApiClient.fetchAdminRestaurants().map { r ->
                BrandingTarget(
                    id = r.id,
                    name = r.name,
                    logoImageId = r.logoImageId,
                    logoUrl = r.logoUrl,
                    coverImageId = r.coverImageId,
                    coverUrl = r.coverUrl,
                    galleryImageIds = r.galleryImageIds,
                    galleryUrls = r.galleryUrls,
                )
            }
        }
    }

    // System Back for the admin workspace (active layer only), registered
    // BEFORE the profile early-return below: profile first, then back to
    // the Payments (root) tab; at the root tab Back follows the system
    // default. Dialogs compose later and win via LIFO.
    BackHandler(
        enabled = isActive && (showAdminProfile || tab != AdminTab.Payments),
    ) {
        if (showAdminProfile) showAdminProfile = false else tab = AdminTab.Payments
    }

    if (showAdminProfile) {
        val currentProfile = unifiedProfile ?: ProfileUi.fromMe(
            com.foodbuzz.data.Me(email = email, displayName = null, phone = null, role = "admin", emailVerified = false),
            email,
        )
        Column(modifier = Modifier.fillMaxSize().background(CreamBg)) {
            FoodBuzzAppHeader(title = "Admin Profile", titleIcon = FoodBuzzIcons.Shield, onBack = { showAdminProfile = false }, onBellClick = null, onAvatarClick = null)
            Column(modifier = Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp)) {
                FoodBuzzProfileSettings(
                    profile = currentProfile,
                    brandingRestaurants = adminBrandingRestaurants,
                    onProfileChanged = { scope.launch { runCatching { unifiedProfile = ProfileRepository.load(email, force = true) } } },
                )
                Spacer(Modifier.height(24.dp))
            }
        }
        return
    }

    Column(modifier = Modifier.fillMaxSize().background(CreamBg)) {
        MaroonHeader(subtitle = "Admin Panel", collapseProgress = headerCollapse)
        AccountHeaderCard(
            email = email,
            roleLabel = "Admin",
            avatarIconRes = FoodBuzzIcons.Person,
            avatarUrl = unifiedProfile?.avatarUrl,
            avatarName = unifiedProfile?.displayName,
            onAvatarClick = { showAdminProfile = true },
            trailing = {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (onSwitchWorkspace != null) SwitchWorkspacePill(onSwitchWorkspace)
                    LogoutPill(onLogout)
                }
            },
        )
        Box(modifier = Modifier.padding(horizontal = 16.dp)) { ErrorText(error) }

        if (loading) {
            Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) { BrandLoader() }
            AdminBottomBar()
            return@Column
        }

        Column(modifier = Modifier.weight(1f).padding(horizontal = 16.dp)) {

        // Dashboard stats live inside the LazyColumn below (single scroll surface).
        Spacer(Modifier.height(10.dp))
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(AdminTab.entries.filter { it != AdminTab.Announcement || BuildConfig.IS_NEXT }, key = { it.name }) { t ->
                val selected = tab == t
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(if (selected) Maroon else Color.White)
                        .border(
                            1.dp,
                            if (selected) Maroon else Color(0xFFE9E0D4),
                            RoundedCornerShape(999.dp),
                        )
                        .clickable {
                            tab = t
                            bottomTab = when (t) {
                                AdminTab.Payments -> 1
                                AdminTab.Orders -> 2
                                AdminTab.Riders -> 3
                                AdminTab.Restaurants -> 4
                                else -> bottomTab
                            }
                        }
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                ) {
                    Text(
                        t.name,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (selected) Color.White else Color(0xFF756B78),
                    )
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(999.dp))
                .background(Color(0xFFFFF1DE))
                .clickable { scope.launch { loading = true; loadAll() } }
                .padding(horizontal = 14.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("↻ Refresh", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = Color(0xFFD97706))
        }

        if (tab == AdminTab.Riders || tab == AdminTab.Restaurants || tab == AdminTab.Customers) {
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    placeholder = { Text("Search name or email") },
                    leadingIcon = { FoodBuzzIcon(FoodBuzzIcons.Search, tint = Color(0xFF756B78), size = 19.dp) },
                    singleLine = true,
                    shape = RoundedCornerShape(999.dp),
                    modifier = Modifier.weight(1f).bringFocusedIntoView(),
                )
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(androidx.compose.ui.graphics.Brush.horizontalGradient(listOf(Color(0xFFFBBF24), Color(0xFFF97316))))
                        .clickable { scope.launch { loadAll() } }
                        .padding(horizontal = 20.dp, vertical = 14.dp),
                ) {
                    Text("Search", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = Color.White)
                }
            }
        }

        val visibleRiders = if (searchQuery.isBlank()) {
            riders
        } else {
            riders.filter {
                it.name?.contains(searchQuery, ignoreCase = true) == true ||
                    it.email.contains(searchQuery, ignoreCase = true)
            }
        }
        val visibleRestaurants = restaurants
            .filter { if (BuildConfig.IS_NEXT && bizTypeFilter != "all") it.businessType == bizTypeFilter else true }
            .let { list ->
                if (searchQuery.isBlank()) list else list.filter {
                    it.name.contains(searchQuery, ignoreCase = true) ||
                        it.ownerEmail?.contains(searchQuery, ignoreCase = true) == true
                }
            }

        LazyColumn(state = headerListState, modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (bottomTab == 0) {
                item(key = "admin-dashboard") {
                    Column {
            stats?.let { s ->
                Spacer(Modifier.height(12.dp))
                SectionHeading(FoodBuzzIcons.Bag, "Workspaces")
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                    StatTile(modifier = Modifier.weight(1f), iconRes = FoodBuzzIcons.Carts, value = "${s.ordersToday}", label = "Orders today", background = Color(0xFFFDECEC), iconBackground = Color(0xFFF8CDD2))
                    StatTile(modifier = Modifier.weight(1f), iconRes = FoodBuzzIcons.Wallet, value = "${s.pendingClaims}", label = "Payments to verify", background = Color(0xFFE8F1FD), iconBackground = Color(0xFFC7DFFB))
                }
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                    StatTile(modifier = Modifier.weight(1f), iconRes = FoodBuzzIcons.Bag, value = "${s.activeOrders}", label = "Active orders", background = Color(0xFFE3F7EC), iconBackground = Color(0xFFBDEBCB))
                    StatTile(modifier = Modifier.weight(1f), iconRes = FoodBuzzIcons.Scooter, value = "${s.ridersOnline}", label = "Riders online", background = Color(0xFFF0E9FD), iconBackground = Color(0xFFDDD0FA))
                }
                Spacer(Modifier.height(12.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(20.dp))
                        .background(MaroonGradient)
                        .padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    FoodBuzzIcon(FoodBuzzIcons.Cash, tint = BrandGold, size = 32.dp)
                    Spacer(Modifier.width(12.dp))
                    Box(modifier = Modifier.width(1.dp).height(38.dp).background(Color.White.copy(alpha = 0.25f)))
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Paid revenue", fontSize = 12.sp, color = Color.White.copy(alpha = 0.75f))
                        Text(formatTaka(s.paidRevenuePoisha), fontSize = 19.sp, fontWeight = FontWeight.ExtraBold, color = Color.White)
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text("COD outstanding", fontSize = 12.sp, color = Color.White.copy(alpha = 0.75f))
                        Text(formatTaka(s.codDuePoisha), fontSize = 19.sp, fontWeight = FontWeight.ExtraBold, color = Color.White)
                    }
                    FoodBuzzIcon(FoodBuzzIcons.Food, tint = Color.White.copy(alpha = 0.3f), size = 30.dp)
                }
            }

            if (orders.isNotEmpty()) {
                Spacer(Modifier.height(12.dp))
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(20.dp),
                    colors = CardDefaults.cardColors(containerColor = Color.White),
                    elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        SectionHeading(FoodBuzzIcons.Chart, "Recent orders by status")
                        Spacer(Modifier.height(10.dp))
                        for ((status, group) in orders.groupBy { it.status }.entries.sortedByDescending { it.value.size }) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 3.dp)
                                    .clip(RoundedCornerShape(999.dp))
                                    .background(Color(0xFFFDECEC))
                                    .padding(horizontal = 14.dp, vertical = 9.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(orderStatusLabel(status), modifier = Modifier.weight(1f), fontSize = 13.5.sp)
                                Box(
                                    modifier = Modifier.clip(RoundedCornerShape(999.dp)).background(Color(0xFFF8CDD2)).padding(horizontal = 10.dp, vertical = 2.dp),
                                ) {
                                    Text("${group.size}", fontWeight = FontWeight.Bold, fontSize = 13.sp, color = Color(0xFFB4232E))
                                }
                            }
                        }
                    }
                }
            }
                    }
                }
            }
            when (tab) {
                AdminTab.Payments -> {
                    if (claims.isEmpty()) {
                        item { Text("No payments waiting for verification.") }
                    }
                    items(claims, key = { it.id }) { claim ->
                        Card(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(20.dp), colors = CardDefaults.cardColors(containerColor = Color.White), elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)) {
                            Column(modifier = Modifier.padding(12.dp)) {
                                Text("${claim.orderCode} • ${claim.method.uppercase()} • ${formatTaka(claim.amountPoisha)}", fontWeight = FontWeight.Bold)
                                Text("TrxID: ${claim.trxId} • From: ${claim.senderNumber ?: "—"}", fontSize = 13.sp)
                                Text("${claim.customerEmail ?: ""} • ${claim.restaurantName}", fontSize = 13.sp)
                                Text(formatTime(claim.createdAt), fontSize = 12.sp)
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Button(
                                        enabled = busyId != claim.id,
                                        onClick = { act(claim.id) { ApiClient.verifyPaymentClaim(claim.id) } },
                                    ) { Text("Verify") }
                                    Button(
                                        enabled = busyId != claim.id,
                                        onClick = { act(claim.id) { ApiClient.rejectPaymentClaim(claim.id) } },
                                    ) { Text("Reject") }
                                }
                            }
                        }
                    }
                }
                AdminTab.Orders -> {
                    if (orders.isEmpty()) {
                        item { Text("No orders loaded.") }
                    }
                    items(orders, key = { it.id }) { order ->
                        Card(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(20.dp), colors = CardDefaults.cardColors(containerColor = Color.White), elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)) {
                            Column(modifier = Modifier.padding(12.dp)) {
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                    Text(order.orderCode, fontWeight = FontWeight.Bold)
                                    Text(formatTaka(order.totalPoisha), fontWeight = FontWeight.Bold)
                                }
                                Text(order.restaurantName, fontSize = 13.sp)
                                Text(orderStatusLabel(order.status), fontSize = 13.sp)
                                Text(
                                    "${order.deliveryType} • ${order.paymentMethod.uppercase()}/${order.paymentStatus}" +
                                        (if (order.riderId != null) " • rider: ${order.riderName ?: "assigned"}" else "") +
                                        (if (order.deliveryType == "platform") " • " + assignmentStatusLabel(order.assignmentStatus) else ""),
                                    fontSize = 13.sp,
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    if (order.deliveryType == "platform" &&
                                        order.status in listOf("accepted", "preparing", "ready") &&
                                        order.riderId == null
                                    ) {
                                        Button(
                                            enabled = busyId != order.id,
                                            onClick = { act(order.id) { ApiClient.autoDispatch(order.id) } },
                                        ) { Text("Auto-dispatch") }
                                    }
                                    if (order.deliveryType == "platform" &&
                                        order.status in listOf("accepted", "preparing", "ready")
                                    ) {
                                        TextButton(
                                            onClick = {
                                                if (assignmentPanelId == order.id) {
                                                    assignmentPanelId = null
                                                } else {
                                                    assignmentPanelId = order.id
                                                    reassignTargetId = null
                                                    reassignReason = ""
                                                    loadAssignmentPanel(order.id)
                                                }
                                            },
                                        ) { Text(if (assignmentPanelId == order.id) "Hide rider assignment" else "Rider assignment") }
                                    }
                                    if (order.status !in listOf("delivered", "cancelled", "rejected")) {
                                        TextButton(
                                            enabled = busyId != order.id,
                                            onClick = {
                                                if (confirmCancelId == order.id) {
                                                    act(order.id) { ApiClient.cancelAdminOrder(order.id) }
                                                    confirmCancelId = null
                                                } else {
                                                    confirmCancelId = order.id
                                                }
                                            },
                                        ) {
                                            Text(if (confirmCancelId == order.id) "Tap again to cancel" else "Cancel")
                                        }
                                    }
                                }
                                if (assignmentPanelId == order.id) {
                                    Spacer(Modifier.height(8.dp))
                                    Box(modifier = Modifier.fillMaxWidth().height(1.dp).background(Color(0xFFEDE6DA)))
                                    Spacer(Modifier.height(8.dp))
                                    val view = assignmentView
                                    if (assignmentLoading) {
                                        Text("Loading rider assignment…", fontSize = 13.sp)
                                    } else if (view != null) {
                                        Text(
                                            "Rider assignment: ${assignmentStatusLabel(view.status)}",
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 13.5.sp,
                                        )
                                        view.assignedRiderName?.let { Text("Assigned rider: $it", fontSize = 13.sp) }
                                        view.currentOffer?.let { off ->
                                            Text(
                                                "Offered to ${off.riderName ?: "a rider"} • expires ${formatTime(off.expiresAt)}",
                                                fontSize = 13.sp,
                                            )
                                            TextButton(
                                                enabled = busyId != order.id,
                                                onClick = {
                                                    act(order.id) {
                                                        ApiClient.cancelAssignmentOffer(order.id)
                                                        assignmentView = ApiClient.fetchOrderAssignment(order.id)
                                                        availableRiders = ApiClient.fetchAvailableRidersForOrder(order.id)
                                                    }
                                                },
                                            ) { Text("Cancel pending offer") }
                                        }
                                        if (view.status == "waiting") {
                                            TextButton(
                                                enabled = busyId != order.id,
                                                onClick = {
                                                    act(order.id) {
                                                        ApiClient.retryAssignment(order.id)
                                                        assignmentView = ApiClient.fetchOrderAssignment(order.id)
                                                        availableRiders = ApiClient.fetchAvailableRidersForOrder(order.id)
                                                    }
                                                },
                                            ) { Text("Retry auto-assignment") }
                                        }
                                        Spacer(Modifier.height(4.dp))
                                        Text("Available riders", fontWeight = FontWeight.Bold, fontSize = 13.5.sp)
                                        if (availableRiders.isEmpty()) {
                                            Text("No riders registered yet.", fontSize = 13.sp)
                                        }
                                        availableRiders.forEach { rider ->
                                            Row(
                                                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                            ) {
                                                Column(modifier = Modifier.weight(1f)) {
                                                    Text(rider.name ?: rider.id, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)
                                                    Text(
                                                        listOfNotNull(
                                                            rider.distanceKm?.let { "~${"%.1f".format(it)} km" },
                                                            "workload ${rider.workload}",
                                                            if (rider.isOnline) "online" else "offline",
                                                            if (rider.hasFreshGps) "GPS fresh" else "GPS stale",
                                                        ).joinToString(" • "),
                                                        fontSize = 12.sp,
                                                        color = Color(0xFF756B78),
                                                    )
                                                }
                                                when {
                                                    view.assignedRiderId == rider.id -> Text(
                                                        "Current rider",
                                                        fontSize = 12.5.sp,
                                                        fontWeight = FontWeight.Bold,
                                                        color = Color(0xFF15803D),
                                                    )
                                                    view.assignedRiderId == null -> TextButton(
                                                        enabled = busyId != order.id,
                                                        onClick = {
                                                            act(order.id) {
                                                                ApiClient.assignRiderToOrderByAdmin(order.id, rider.id)
                                                                assignmentView = ApiClient.fetchOrderAssignment(order.id)
                                                            }
                                                        },
                                                    ) { Text("Assign") }
                                                    reassignTargetId != rider.id -> TextButton(
                                                        enabled = busyId != order.id,
                                                        onClick = { reassignTargetId = rider.id; reassignReason = "" },
                                                    ) { Text("Reassign") }
                                                    else -> TextButton(
                                                        enabled = busyId != order.id,
                                                        onClick = { reassignTargetId = null },
                                                    ) { Text("Cancel") }
                                                }
                                            }
                                            if (reassignTargetId == rider.id && view.assignedRiderId != null && view.assignedRiderId != rider.id) {
                                                OutlinedTextField(
                                                    value = reassignReason,
                                                    onValueChange = { reassignReason = it },
                                                    label = { Text("Reason (recorded)") },
                                                    modifier = Modifier.fillMaxWidth().bringFocusedIntoView(),
                                                    singleLine = true,
                                                )
                                                Spacer(Modifier.height(6.dp))
                                                Button(
                                                    enabled = busyId != order.id,
                                                    onClick = {
                                                        val targetId = rider.id
                                                        val reason = reassignReason.trim()
                                                        act(order.id) {
                                                            ApiClient.assignRiderToOrderByAdmin(order.id, targetId, force = true, reason = reason)
                                                            assignmentView = ApiClient.fetchOrderAssignment(order.id)
                                                            reassignTargetId = null
                                                        }
                                                    },
                                                ) { Text("Confirm reassign") }
                                            }
                                        }
                                        if (view.history.isNotEmpty()) {
                                            Spacer(Modifier.height(4.dp))
                                            Text("Assignment history", fontWeight = FontWeight.Bold, fontSize = 13.5.sp)
                                            view.history.forEach { h ->
                                                Text(
                                                    "${h.riderName ?: h.riderId} — ${h.status} • ${formatTime(h.offeredAt)}",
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
                }
                AdminTab.Riders -> {
                    if (riders.isEmpty()) {
                        item { Text("No riders registered yet.") }
                    }
                    items(visibleRiders, key = { it.id }) { rider ->
                        Card(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(20.dp), colors = CardDefaults.cardColors(containerColor = Color.White), elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)) {
                            Column(modifier = Modifier.padding(12.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    FoodBuzzAvatar(avatarUrl = rider.avatarUrl, name = rider.name ?: rider.email, size = 44.dp, fallbackIcon = FoodBuzzIcons.Scooter)
                                    Spacer(Modifier.width(10.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(rider.name ?: rider.email, fontWeight = FontWeight.Bold)
                                        Text("${rider.email} • ${rider.phone ?: ""}", fontSize = 13.sp)
                                    }
                                }
                                Text(
                                    "${rider.vehicleType ?: "Vehicle"} ${rider.vehicleNumber ?: ""} • " +
                                        "${if (rider.isOnline) "Online" else "Offline"} • " +
                                        "${if (rider.isVerified) "Verified" else "Unverified"}" +
                                        if (!rider.isActive) " • Inactive" else "",
                                    fontSize = 13.sp,
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    TextButton(
                                        enabled = busyId != rider.id,
                                        onClick = { act(rider.id) { ApiClient.patchAdminRider(rider.id, isVerified = !rider.isVerified) } },
                                    ) { Text(if (rider.isVerified) "Unverify" else "Verify") }
                                    TextButton(
                                        enabled = busyId != rider.id,
                                        onClick = { act(rider.id) { ApiClient.patchAdminRider(rider.id, isActive = !rider.isActive) } },
                                    ) { Text(if (rider.isActive) "Deactivate" else "Activate") }
                                }
                            }
                        }
                    }
                }
                AdminTab.Customers -> {
                    if (users.isEmpty()) {
                        item { Text("No customers found.") }
                    }
                    items(users, key = { it.id }) { user ->
                        Card(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(20.dp), colors = CardDefaults.cardColors(containerColor = Color.White), elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)) {
                            Column(modifier = Modifier.padding(12.dp)) {
                                Row(modifier = Modifier.fillMaxWidth()) {
                                    Text(
                                        user.name ?: user.email,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.weight(1f),
                                    )
                                    Text(
                                        user.role.replaceFirstChar { it.uppercase() },
                                        fontSize = 12.5.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = PandaPink,
                                    )
                                }
                                Text(user.email, fontSize = 13.sp, color = androidx.compose.ui.graphics.Color(0xFF756B78))
                                user.phone?.let { Text(it, fontSize = 13.sp) }
                                Text(
                                    "${if (user.emailVerified) "Email verified" else "Email not verified"} • " +
                                        "${if (user.isActive) "Active" else "Inactive"} • since ${formatTime(user.createdAt)}",
                                    fontSize = 12.5.sp,
                                    color = androidx.compose.ui.graphics.Color(0xFF756B78),
                                )
                            }
                        }
                    }
                }
                AdminTab.Banners -> {
                    item {
                        Card(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(20.dp), colors = CardDefaults.cardColors(containerColor = Color.White), elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)) {
                            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(
                                    if (editingBannerId == null) "New slider banner" else "Editing banner",
                                    fontWeight = FontWeight.Bold,
                                )
                                OutlinedTextField(value = bTitle, onValueChange = { bTitle = it }, label = { Text("Title *") }, singleLine = true, modifier = Modifier.fillMaxWidth().bringFocusedIntoView())
                                OutlinedTextField(value = bSubtitle, onValueChange = { bSubtitle = it }, label = { Text("Subtitle") }, singleLine = true, modifier = Modifier.fillMaxWidth().bringFocusedIntoView())
                                OutlinedTextField(value = bImageUrl, onValueChange = { bImageUrl = it }, label = { Text("Photo URL (https://…)") }, singleLine = true, modifier = Modifier.fillMaxWidth().bringFocusedIntoView())
                                OutlinedTextField(value = bCta, onValueChange = { bCta = it }, label = { Text("Button text (e.g. Order now)") }, singleLine = true, modifier = Modifier.fillMaxWidth().bringFocusedIntoView())
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Text("Tap opens:", fontSize = 13.sp)
                                    TextButton(onClick = {
                                        val types = listOf("none", "category", "restaurant", "promo")
                                        bTargetType = types[(types.indexOf(bTargetType) + 1).mod(types.size)]
                                    }) { Text(bTargetType.uppercase(), fontWeight = FontWeight.Bold) }
                                    Text("Active:", fontSize = 13.sp)
                                    TextButton(onClick = { bActive = !bActive }) {
                                        Text(if (bActive) "Yes" else "No", fontWeight = FontWeight.Bold, color = if (bActive) PandaPink else Color.Gray)
                                    }
                                }
                                if (bTargetType != "none") {
                                    OutlinedTextField(
                                        value = bTargetValue,
                                        onValueChange = { bTargetValue = it },
                                        label = { Text(when (bTargetType) { "category" -> "Category keyword (e.g. biryani, kebab)"; "restaurant" -> "Restaurant ID"; else -> "Promo code" }) },
                                        singleLine = true,
                                        modifier = Modifier.fillMaxWidth().bringFocusedIntoView(),
                                    )
                                }
                                OutlinedTextField(value = bSort, onValueChange = { bSort = it.filter { ch -> ch.isDigit() } }, label = { Text("Order (lower = first)") }, singleLine = true, modifier = Modifier.fillMaxWidth().bringFocusedIntoView())
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Button(
                                        enabled = bTitle.isNotBlank() && busyId != "save-banner",
                                        onClick = {
                                            val sort = bSort.toIntOrNull() ?: 0
                                            act("save-banner") {
                                                val id = editingBannerId
                                                if (id == null) {
                                                    ApiClient.createAdminBanner(bTitle.trim(), bSubtitle.ifBlank { null }, bImageUrl.ifBlank { null }, bCta.ifBlank { null }, bTargetType, bTargetValue.ifBlank { null }, sort, bActive)
                                                } else {
                                                    ApiClient.patchAdminBanner(id, title = bTitle.trim(), subtitle = bSubtitle, imageUrl = bImageUrl, ctaLabel = bCta, targetType = bTargetType, targetValue = bTargetValue, sortOrder = sort, isActive = bActive)
                                                }
                                                editingBannerId = null
                                                bTitle = ""; bSubtitle = ""; bImageUrl = ""; bCta = ""; bTargetType = "none"; bTargetValue = ""; bSort = "1"; bActive = true
                                            }
                                        },
                                    ) { Text(if (editingBannerId == null) "Add banner" else "Save changes") }
                                    if (editingBannerId != null) {
                                        TextButton(onClick = {
                                            editingBannerId = null
                                            bTitle = ""; bSubtitle = ""; bImageUrl = ""; bCta = ""; bTargetType = "none"; bTargetValue = ""; bSort = "1"; bActive = true
                                        }) { Text("Cancel edit") }
                                    }
                                }
                                Text("Tip: active banners appear in the app homepage slider, lowest order first.", fontSize = 11.5.sp, color = Color(0xFF756B78))
                            }
                        }
                    }
                    if (banners.isEmpty()) {
                        item { Text("No banners yet — add your first one above.") }
                    }
                    items(banners, key = { it.id }) { banner ->
                        Card(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(20.dp), colors = CardDefaults.cardColors(containerColor = Color.White), elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)) {
                            Column(modifier = Modifier.padding(12.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(banner.title, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                                    Text(
                                        if (banner.isActive) "● Live" else "○ Off",
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = if (banner.isActive) Color(0xFF23845D) else Color.Gray,
                                    )
                                }
                                banner.subtitle?.let { Text(it, fontSize = 13.sp) }
                                Text(
                                    "Order ${banner.sortOrder} • tap: ${banner.targetType}" +
                                        (banner.targetValue?.let { " ($it)" } ?: "") +
                                        (banner.ctaLabel?.let { " • button \"$it\"" } ?: ""),
                                    fontSize = 12.5.sp,
                                    color = Color(0xFF756B78),
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    TextButton(onClick = {
                                        editingBannerId = banner.id
                                        bTitle = banner.title
                                        bSubtitle = banner.subtitle.orEmpty()
                                        bImageUrl = banner.imageUrl.orEmpty()
                                        bCta = banner.ctaLabel.orEmpty()
                                        bTargetType = banner.targetType
                                        bTargetValue = banner.targetValue.orEmpty()
                                        bSort = banner.sortOrder.toString()
                                        bActive = banner.isActive
                                    }) { Text("Edit") }
                                    TextButton(
                                        enabled = busyId != banner.id,
                                        onClick = { act(banner.id) { ApiClient.patchAdminBanner(banner.id, isActive = !banner.isActive) } },
                                    ) { Text(if (banner.isActive) "Hide" else "Show") }
                                    TextButton(
                                        enabled = busyId != banner.id,
                                        onClick = {
                                            if (confirmDeleteBannerId == banner.id) {
                                                confirmDeleteBannerId = null
                                                act(banner.id) { ApiClient.deleteAdminBanner(banner.id) }
                                            } else confirmDeleteBannerId = banner.id
                                        },
                                    ) { Text(if (confirmDeleteBannerId == banner.id) "Tap again to delete" else "Delete", color = Color(0xFFB91C1C)) }
                                }
                            }
                        }
                    }
                }
                AdminTab.Coupons -> {
                    item {
                        Card(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(20.dp), colors = CardDefaults.cardColors(containerColor = Color.White), elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)) {
                            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(
                                    if (editingPromoId == null) "New coupon code" else "Editing coupon",
                                    fontWeight = FontWeight.Bold,
                                )
                                OutlinedTextField(value = cCode, onValueChange = { cCode = it.uppercase() }, label = { Text("Code * (e.g. EID50)") }, singleLine = true, modifier = Modifier.fillMaxWidth().bringFocusedIntoView())
                                OutlinedTextField(value = cDesc, onValueChange = { cDesc = it }, label = { Text("Description shown on homepage") }, singleLine = true, modifier = Modifier.fillMaxWidth().bringFocusedIntoView())
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Text("Type:", fontSize = 13.sp)
                                    TextButton(onClick = {
                                        val types = listOf("percent", "flat", "free_delivery")
                                        cType = types[(types.indexOf(cType) + 1).mod(types.size)]
                                    }) { Text(cType.replace("_", " ").uppercase(), fontWeight = FontWeight.Bold) }
                                    Text("Active:", fontSize = 13.sp)
                                    TextButton(onClick = { cActive = !cActive }) {
                                        Text(if (cActive) "Yes" else "No", fontWeight = FontWeight.Bold, color = if (cActive) PandaPink else Color.Gray)
                                    }
                                }
                                if (cType != "free_delivery") {
                                    OutlinedTextField(
                                        value = cValue,
                                        onValueChange = { cValue = it.filter { ch -> ch.isDigit() } },
                                        label = { Text(if (cType == "percent") "Discount % * (e.g. 10)" else "Discount ৳ * (e.g. 100)") },
                                        singleLine = true,
                                        modifier = Modifier.fillMaxWidth().bringFocusedIntoView(),
                                    )
                                }
                                if (cType == "percent") {
                                    OutlinedTextField(value = cMaxDisc, onValueChange = { cMaxDisc = it.filter { ch -> ch.isDigit() } }, label = { Text("Max discount ৳ (blank = no cap)") }, singleLine = true, modifier = Modifier.fillMaxWidth().bringFocusedIntoView())
                                }
                                OutlinedTextField(value = cMinOrder, onValueChange = { cMinOrder = it.filter { ch -> ch.isDigit() } }, label = { Text("Minimum order ৳ (blank = 0)") }, singleLine = true, modifier = Modifier.fillMaxWidth().bringFocusedIntoView())
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Button(
                                        enabled = cCode.isNotBlank() && (cType == "free_delivery" || cValue.isNotBlank()) && busyId != "save-coupon",
                                        onClick = {
                                            val raw = cValue.toIntOrNull() ?: 0
                                            val value = when (cType) { "percent" -> raw; "flat" -> raw * 100; else -> 0 }
                                            val maxDisc = cMaxDisc.toIntOrNull()?.let { it * 100 }
                                            val minOrder = (cMinOrder.toIntOrNull() ?: 0) * 100
                                            act("save-coupon") {
                                                val id = editingPromoId
                                                if (id == null) {
                                                    ApiClient.createAdminPromo(cCode.trim(), cDesc.ifBlank { null }, cType, value, maxDisc, minOrder, cActive)
                                                } else {
                                                    ApiClient.patchAdminPromo(id, code = cCode.trim(), description = cDesc, type = cType, value = value, maxDiscountPoisha = maxDisc, clearMaxDiscount = maxDisc == null, minOrderPoisha = minOrder, isActive = cActive)
                                                }
                                                editingPromoId = null
                                                cCode = ""; cDesc = ""; cType = "percent"; cValue = ""; cMaxDisc = ""; cMinOrder = ""; cActive = true
                                            }
                                        },
                                    ) { Text(if (editingPromoId == null) "Create coupon" else "Save changes") }
                                    if (editingPromoId != null) {
                                        TextButton(onClick = {
                                            editingPromoId = null
                                            cCode = ""; cDesc = ""; cType = "percent"; cValue = ""; cMaxDisc = ""; cMinOrder = ""; cActive = true
                                        }) { Text("Cancel edit") }
                                    }
                                }
                                Text("Active coupons appear under “Deals for you” on the app homepage. Customers apply the code in their cart.", fontSize = 11.5.sp, color = Color(0xFF756B78))
                            }
                        }
                    }
                    if (promos.isEmpty()) {
                        item { Text("No coupons yet — create your first one above.") }
                    }
                    items(promos, key = { it.id }) { promo ->
                        val valueText = when (promo.type) {
                            "percent" -> "${promo.value}% off" + (promo.maxDiscountPoisha?.let { " up to ${formatTaka(it)}" } ?: "")
                            "free_delivery" -> "Free delivery"
                            else -> "${formatTaka(promo.value)} off"
                        }
                        Card(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(20.dp), colors = CardDefaults.cardColors(containerColor = Color.White), elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)) {
                            Column(modifier = Modifier.padding(12.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                                        FoodBuzzIcon(FoodBuzzIcons.Ticket, tint = Maroon, size = 17.dp)
                                        Spacer(Modifier.width(7.dp))
                                        Text(promo.code, fontWeight = FontWeight.Bold)
                                    }
                                    Text(
                                        if (promo.isActive) "● Live" else "○ Off",
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = if (promo.isActive) Color(0xFF23845D) else Color.Gray,
                                    )
                                }
                                Text("$valueText • min order ${formatTaka(promo.minOrderPoisha)} • used ${promo.usedCount}x", fontSize = 13.sp)
                                promo.description?.let { Text(it, fontSize = 12.5.sp, color = Color(0xFF756B78)) }
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    TextButton(onClick = {
                                        editingPromoId = promo.id
                                        cCode = promo.code
                                        cDesc = promo.description.orEmpty()
                                        cType = promo.type
                                        cValue = when (promo.type) { "percent" -> promo.value.toString(); "flat" -> (promo.value / 100).toString(); else -> "" }
                                        cMaxDisc = promo.maxDiscountPoisha?.let { (it / 100).toString() } ?: ""
                                        cMinOrder = if (promo.minOrderPoisha > 0) (promo.minOrderPoisha / 100).toString() else ""
                                        cActive = promo.isActive
                                    }) { Text("Edit") }
                                    TextButton(
                                        enabled = busyId != promo.id,
                                        onClick = { act(promo.id) { ApiClient.patchAdminPromo(promo.id, isActive = !promo.isActive) } },
                                    ) { Text(if (promo.isActive) "Disable" else "Enable") }
                                    TextButton(
                                        enabled = busyId != promo.id,
                                        onClick = {
                                            if (confirmDeletePromoId == promo.id) {
                                                confirmDeletePromoId = null
                                                act(promo.id) { ApiClient.deleteAdminPromo(promo.id) }
                                            } else confirmDeletePromoId = promo.id
                                        },
                                    ) { Text(if (confirmDeletePromoId == promo.id) "Tap again to delete" else "Delete", color = Color(0xFFB91C1C)) }
                                }
                            }
                        }
                    }
                }
                AdminTab.Merchandising -> {
                    item {
                        Card(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(20.dp), colors = CardDefaults.cardColors(containerColor = Color.White), elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)) {
                            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text("New homepage placement", fontWeight = FontWeight.Bold)
                                Text("Platform-wide curation for the customer homepage. Restaurant owners keep control of their own menu items' Recommended flags.", fontSize = 12.5.sp, color = Color(0xFF756B78), lineHeight = 17.sp)
                                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    items(
                                        listOf(
                                            "featured_products" to "Featured products",
                                            "popular_restaurants" to "Popular",
                                            "try_something_new" to "Try new",
                                            "fast_delivery" to "Fast delivery",
                                            "late_night" to "Late night",
                                        ),
                                        key = { it.first },
                                    ) { (key, label) ->
                                        val selected = merchSection == key
                                        Box(
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(999.dp))
                                                .background(if (selected) Maroon else Color.White)
                                                .border(1.dp, if (selected) Maroon else Color(0xFFE9E0D4), RoundedCornerShape(999.dp))
                                                .clickable {
                                                    merchSection = key
                                                    merchSelectedItemId = null
                                                    merchSelectedItemName = ""
                                                }
                                                .padding(horizontal = 12.dp, vertical = 8.dp),
                                        ) {
                                            Text(label, fontSize = 12.5.sp, fontWeight = FontWeight.Bold, color = if (selected) Color.White else Color(0xFF756B78))
                                        }
                                    }
                                }
                                OutlinedTextField(
                                    value = merchRestaurantQuery,
                                    onValueChange = { merchRestaurantQuery = it },
                                    label = { Text("Search restaurant") },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth().bringFocusedIntoView(),
                                )
                                restaurants
                                    .filter { merchRestaurantQuery.isBlank() || it.name.contains(merchRestaurantQuery, ignoreCase = true) }
                                    .take(6)
                                    .forEach { r ->
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clip(RoundedCornerShape(12.dp))
                                                .background(if (merchSelectedRestaurantId == r.id) Color(0xFFFDECEC) else Color.White)
                                                .clickable {
                                                    merchSelectedRestaurantId = r.id
                                                    merchSelectedRestaurantName = r.name
                                                    merchSelectedItemId = null
                                                    merchSelectedItemName = ""
                                                }
                                                .padding(horizontal = 10.dp, vertical = 8.dp),
                                        ) {
                                            Text(
                                                r.name,
                                                fontSize = 13.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                color = if (merchSelectedRestaurantId == r.id) Maroon else Color(0xFF24132F),
                                                modifier = Modifier.weight(1f),
                                                maxLines = 1,
                                            )
                                            if (merchSelectedRestaurantId == r.id) {
                                                FoodBuzzIcon(FoodBuzzIcons.Check, tint = Maroon, size = 16.dp)
                                            }
                                        }
                                    }
                                if (merchSection == "featured_products") {
                                    OutlinedTextField(
                                        value = merchItemQuery,
                                        onValueChange = { merchItemQuery = it },
                                        label = { Text("Search menu item in selected restaurant") },
                                        singleLine = true,
                                        modifier = Modifier.fillMaxWidth().bringFocusedIntoView(),
                                    )
                                    if (merchSelectedRestaurantId != null) {
                                        merchItems.take(6).forEach { opt ->
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .clip(RoundedCornerShape(12.dp))
                                                    .background(if (merchSelectedItemId == opt.id) Color(0xFFFDECEC) else Color.White)
                                                    .clickable {
                                                        merchSelectedItemId = opt.id
                                                        merchSelectedItemName = opt.name
                                                    }
                                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                                            ) {
                                                Text(
                                                    "${opt.name} • ${formatTaka(opt.pricePoisha)}",
                                                    fontSize = 13.sp,
                                                    fontWeight = FontWeight.SemiBold,
                                                    color = if (merchSelectedItemId == opt.id) Maroon else Color(0xFF24132F),
                                                    modifier = Modifier.weight(1f),
                                                    maxLines = 1,
                                                )
                                                if (merchSelectedItemId == opt.id) {
                                                    FoodBuzzIcon(FoodBuzzIcons.Check, tint = Maroon, size = 16.dp)
                                                }
                                            }
                                        }
                                    }
                                }
                                OutlinedTextField(
                                    value = merchSort,
                                    onValueChange = { merchSort = it.filter { ch -> ch.isDigit() } },
                                    label = { Text("Display order") },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth().bringFocusedIntoView(),
                                )
                                FoodBuzzPrimaryButton(
                                    text = "Add placement",
                                    enabled = busyId == null && merchSelectedRestaurantId != null &&
                                        (merchSection != "featured_products" || merchSelectedItemId != null),
                                    onClick = {
                                        act("new-placement") {
                                            ApiClient.createMerchPlacement(
                                                section = merchSection,
                                                restaurantId = merchSelectedRestaurantId,
                                                menuItemId = if (merchSection == "featured_products") merchSelectedItemId else null,
                                                sortOrder = merchSort.toIntOrNull() ?: 0,
                                            )
                                        }
                                    },
                                )
                            }
                        }
                    }
                    if (merchPlacements.isEmpty()) {
                        item { Text("No placements yet. Add one above — homepage sections also auto-fill from ratings and valid promos.", color = Color(0xFF756B78)) }
                    }
                    items(merchPlacements, key = { it.id }) { placement ->
                        Card(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(20.dp), colors = CardDefaults.cardColors(containerColor = Color.White), elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)) {
                            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Box(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(999.dp))
                                            .background(Color(0xFFFDECEC))
                                            .padding(horizontal = 8.dp, vertical = 3.dp),
                                    ) {
                                        Text(
                                            placement.collectionTitle ?: placement.section.replace("_", " "),
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = Maroon,
                                        )
                                    }
                                    Spacer(Modifier.weight(1f))
                                    Switch(
                                        checked = placement.isActive,
                                        onCheckedChange = { on ->
                                            act(placement.id) { ApiClient.patchMerchPlacement(placement.id, isActive = on) }
                                        },
                                        enabled = busyId == null,
                                        colors = SwitchDefaults.colors(
                                            checkedTrackColor = Maroon,
                                            checkedThumbColor = Color.White,
                                            uncheckedTrackColor = Color(0xFFE5E0DC),
                                            uncheckedThumbColor = Color.White,
                                        ),
                                    )
                                }
                                Text(
                                    placement.menuItemName?.let { "$it — ${placement.restaurantName ?: ""}" } ?: placement.restaurantName ?: "—",
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 14.sp,
                                )
                                Text("Display order ${placement.sortOrder}", fontSize = 12.5.sp, color = Color(0xFF756B78))
                                TextButton(
                                    enabled = busyId == null,
                                    onClick = { act(placement.id) { ApiClient.deleteMerchPlacement(placement.id) } },
                                ) { Text("Delete", color = Color(0xFFB91C1C)) }
                            }
                        }
                    }
                    item {
                        Card(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(20.dp), colors = CardDefaults.cardColors(containerColor = Color.White), elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)) {
                            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text("New time-based collection", fontWeight = FontWeight.Bold)
                                Text("Asia/Dhaka schedule. Empty days = every day. Overnight windows (e.g. 22:00–06:00) wrap midnight.", fontSize = 12.5.sp, color = Color(0xFF756B78), lineHeight = 17.sp)
                                OutlinedTextField(value = collTitle, onValueChange = { collTitle = it }, label = { Text("Title *") }, singleLine = true, modifier = Modifier.fillMaxWidth().bringFocusedIntoView())
                                OutlinedTextField(value = collDesc, onValueChange = { collDesc = it }, label = { Text("Description") }, singleLine = true, modifier = Modifier.fillMaxWidth().bringFocusedIntoView())
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    OutlinedTextField(value = collStart, onValueChange = { collStart = it }, label = { Text("Start HH:MM *") }, singleLine = true, modifier = Modifier.weight(1f).bringFocusedIntoView())
                                    OutlinedTextField(value = collEnd, onValueChange = { collEnd = it }, label = { Text("End HH:MM *") }, singleLine = true, modifier = Modifier.weight(1f).bringFocusedIntoView())
                                }
                                Text("Days of week", fontSize = 12.5.sp, fontWeight = FontWeight.Bold, color = Color(0xFF390014))
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    for ((day, label) in listOf(1 to "Mon", 2 to "Tue", 3 to "Wed", 4 to "Thu", 5 to "Fri", 6 to "Sat", 0 to "Sun")) {
                                        val selected = day in collDays
                                        Box(
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(999.dp))
                                                .background(if (selected) Maroon else Color.White)
                                                .border(1.dp, if (selected) Maroon else Color(0xFFE9E0D4), RoundedCornerShape(999.dp))
                                                .clickable { collDays = if (selected) collDays - day else collDays + day }
                                                .padding(horizontal = 9.dp, vertical = 7.dp),
                                        ) {
                                            Text(label, fontSize = 12.sp, fontWeight = FontWeight.Bold, color = if (selected) Color.White else Color(0xFF756B78))
                                        }
                                    }
                                }
                                Text("Cuisines (global categories)", fontSize = 12.5.sp, fontWeight = FontWeight.Bold, color = Color(0xFF390014))
                                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    items(adminCategories.filter { it.isActive }, key = { it.id }) { gcat ->
                                        val selected = gcat.id in collCuisineIds
                                        Box(
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(999.dp))
                                                .background(if (selected) Maroon else Color.White)
                                                .border(1.dp, if (selected) Maroon else Color(0xFFE9E0D4), RoundedCornerShape(999.dp))
                                                .clickable { collCuisineIds = if (selected) collCuisineIds - gcat.id else collCuisineIds + gcat.id }
                                                .padding(horizontal = 12.dp, vertical = 8.dp),
                                        ) {
                                            Text(gcat.name, fontSize = 12.5.sp, fontWeight = FontWeight.Bold, color = if (selected) Color.White else Color(0xFF756B78))
                                        }
                                    }
                                }
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    if (collBannerId != null) {
                                        AsyncImage(
                                            model = ApiClient.absoluteImageUrl("/v1/partner/images/$collBannerId"),
                                            contentDescription = "Collection banner",
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier.size(88.dp, 52.dp).clip(RoundedCornerShape(12.dp)),
                                        )
                                        Spacer(Modifier.width(10.dp))
                                    }
                                    FoodBuzzImagePicker(
                                        onImage = { bytes, mime ->
                                            scope.launch { runCatching { collBannerId = ApiClient.uploadAdminImageId(bytes, mime) } }
                                        },
                                        galleryLabel = "Banner",
                                        cameraLabel = "Camera",
                                    )
                                }
                                if (collBannerId != null) {
                                    Text(
                                        "Remove banner",
                                        fontSize = 12.5.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = Color(0xFFB91C1C),
                                        modifier = Modifier.clickable { collBannerId = null },
                                    )
                                }
                                OutlinedTextField(value = collOrder, onValueChange = { collOrder = it.filter { ch -> ch.isDigit() } }, label = { Text("Display order") }, singleLine = true, modifier = Modifier.fillMaxWidth().bringFocusedIntoView())
                                FoodBuzzPrimaryButton(
                                    text = "Create collection",
                                    enabled = busyId == null && collTitle.isNotBlank() && collStart.length == 5 && collEnd.length == 5,
                                    onClick = {
                                        act("new-collection") {
                                            ApiClient.createMerchCollection(
                                                title = collTitle.trim(),
                                                description = collDesc.trim().ifBlank { null },
                                                startTime = collStart.trim(),
                                                endTime = collEnd.trim(),
                                                daysOfWeek = collDays.toList(),
                                                bannerImageId = collBannerId,
                                                displayOrder = collOrder.toIntOrNull() ?: 0,
                                                cuisineIds = collCuisineIds.toList(),
                                            )
                                            collTitle = ""
                                            collDesc = ""
                                            collBannerId = null
                                        }
                                    },
                                )
                            }
                        }
                    }
                    items(merchCollections, key = { it.id }) { coll ->
                        val isPinTarget = pinCollectionId == coll.id
                        Card(
                            modifier = Modifier.fillMaxWidth().clickable { pinCollectionId = coll.id },
                            shape = RoundedCornerShape(20.dp),
                            colors = CardDefaults.cardColors(containerColor = Color.White),
                            elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
                        ) {
                            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    if (!coll.bannerUrl.isNullOrBlank()) {
                                        AsyncImage(
                                            model = ApiClient.absoluteImageUrl(coll.bannerUrl),
                                            contentDescription = "Banner preview",
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier.size(64.dp, 40.dp).clip(RoundedCornerShape(10.dp)),
                                        )
                                        Spacer(Modifier.width(10.dp))
                                    }
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(coll.title, fontWeight = FontWeight.Bold, fontSize = 14.5.sp, color = if (isPinTarget) Maroon else Color(0xFF24132F))
                                        Text(
                                            "${coll.startTime}–${coll.endTime} • ${collDaysText(coll.daysOfWeek)} • ${coll.itemCount} pins",
                                            fontSize = 12.5.sp,
                                            color = Color(0xFF756B78),
                                        )
                                    }
                                    Switch(
                                        checked = coll.isActive,
                                        onCheckedChange = { on -> act(coll.id) { ApiClient.patchMerchCollection(coll.id, on) } },
                                        enabled = busyId == null,
                                        colors = SwitchDefaults.colors(
                                            checkedTrackColor = Maroon,
                                            checkedThumbColor = Color.White,
                                            uncheckedTrackColor = Color(0xFFE5E0DC),
                                            uncheckedThumbColor = Color.White,
                                        ),
                                    )
                                }
                                coll.description?.let { Text(it, fontSize = 12.5.sp, color = Color(0xFF756B78)) }
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Text(if (isPinTarget) "Selected for pinning" else "Tap to pin items", fontSize = 12.5.sp, fontWeight = FontWeight.Bold, color = Maroon)
                                    Spacer(Modifier.weight(1f))
                                    TextButton(
                                        enabled = busyId == null,
                                        onClick = {
                                            if (confirmDeleteCollectionId == coll.id) {
                                                confirmDeleteCollectionId = null
                                                if (pinCollectionId == coll.id) pinCollectionId = null
                                                act(coll.id) { ApiClient.deleteMerchCollection(coll.id) }
                                            } else {
                                                confirmDeleteCollectionId = coll.id
                                            }
                                        },
                                    ) { Text(if (confirmDeleteCollectionId == coll.id) "Tap again to delete" else "Delete", color = Color(0xFFB91C1C)) }
                                }
                            }
                        }
                    }
                    if (pinCollectionId != null) {
                        item {
                            Card(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(20.dp), colors = CardDefaults.cardColors(containerColor = Color.White), elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)) {
                                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Text("Pins for ${merchCollections.firstOrNull { it.id == pinCollectionId }?.title ?: "collection"}", fontWeight = FontWeight.Bold)
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        for ((value, label) in listOf("restaurant" to "Restaurant", "product" to "Product")) {
                                            val selected = pinType == value
                                            Box(
                                                modifier = Modifier
                                                    .clip(RoundedCornerShape(999.dp))
                                                    .background(if (selected) Maroon else Color.White)
                                                    .border(1.dp, if (selected) Maroon else Color(0xFFE9E0D4), RoundedCornerShape(999.dp))
                                                    .clickable { pinType = value }
                                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                                            ) {
                                                Text(label, fontSize = 12.5.sp, fontWeight = FontWeight.Bold, color = if (selected) Color.White else Color(0xFF756B78))
                                            }
                                        }
                                    }
                                    OutlinedTextField(value = pinRestaurantQuery, onValueChange = { pinRestaurantQuery = it }, label = { Text("Search restaurant") }, singleLine = true, modifier = Modifier.fillMaxWidth().bringFocusedIntoView())
                                    restaurants
                                        .filter { pinRestaurantQuery.isBlank() || it.name.contains(pinRestaurantQuery, ignoreCase = true) }
                                        .take(6)
                                        .forEach { r ->
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .clip(RoundedCornerShape(12.dp))
                                                    .background(if (pinRestaurantId == r.id) Color(0xFFFDECEC) else Color.White)
                                                    .clickable {
                                                        pinRestaurantId = r.id
                                                        pinRestaurantName = r.name
                                                        pinItemId = null
                                                        pinItemName = ""
                                                    }
                                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                                            ) {
                                                Text(r.name, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = if (pinRestaurantId == r.id) Maroon else Color(0xFF24132F), modifier = Modifier.weight(1f), maxLines = 1)
                                                if (pinRestaurantId == r.id) {
                                                    FoodBuzzIcon(FoodBuzzIcons.Check, tint = Maroon, size = 16.dp)
                                                }
                                            }
                                        }
                                    if (pinType == "product") {
                                        OutlinedTextField(value = pinItemQuery, onValueChange = { pinItemQuery = it }, label = { Text("Search menu item") }, singleLine = true, modifier = Modifier.fillMaxWidth().bringFocusedIntoView())
                                        pinItems.take(6).forEach { opt ->
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .clip(RoundedCornerShape(12.dp))
                                                    .background(if (pinItemId == opt.id) Color(0xFFFDECEC) else Color.White)
                                                    .clickable {
                                                        pinItemId = opt.id
                                                        pinItemName = opt.name
                                                    }
                                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                                            ) {
                                                Text("${opt.name} • ${formatTaka(opt.pricePoisha)}", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = if (pinItemId == opt.id) Maroon else Color(0xFF24132F), modifier = Modifier.weight(1f), maxLines = 1)
                                                if (pinItemId == opt.id) {
                                                    FoodBuzzIcon(FoodBuzzIcons.Check, tint = Maroon, size = 16.dp)
                                                }
                                            }
                                        }
                                    }
                                    OutlinedTextField(value = pinSort, onValueChange = { pinSort = it.filter { ch -> ch.isDigit() } }, label = { Text("Display order") }, singleLine = true, modifier = Modifier.fillMaxWidth().bringFocusedIntoView())
                                    FoodBuzzPrimaryButton(
                                        text = "Add pin",
                                        enabled = busyId == null && pinCollectionId != null && pinRestaurantId != null &&
                                            (pinType != "product" || pinItemId != null),
                                        onClick = {
                                            val cid = pinCollectionId
                                            if (cid != null) {
                                                act("new-pin") {
                                                    ApiClient.addCollectionItem(
                                                        collectionId = cid,
                                                        restaurantId = if (pinType == "product") null else pinRestaurantId,
                                                        menuItemId = if (pinType == "product") pinItemId else null,
                                                        sortOrder = pinSort.toIntOrNull() ?: 0,
                                                    )
                                                    pinCollectionItems = ApiClient.fetchCollectionItems(cid)
                                                }
                                            }
                                        },
                                    )
                                }
                            }
                        }
                        items(pinCollectionItems, key = { it.id }) { pin ->
                            Card(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(20.dp), colors = CardDefaults.cardColors(containerColor = Color.White), elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            pin.menuItemName ?: pin.restaurantName ?: "—",
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 13.5.sp,
                                        )
                                        Text(
                                            if (pin.menuItemId != null) "Product • ${pin.restaurantName ?: ""}" else "Restaurant",
                                            fontSize = 12.sp,
                                            color = Color(0xFF756B78),
                                        )
                                    }
                                    TextButton(
                                        enabled = busyId == null,
                                        onClick = {
                                            val cid = pinCollectionId
                                            act(pin.id) {
                                                ApiClient.deleteMerchPlacement(pin.id)
                                                if (cid != null) pinCollectionItems = ApiClient.fetchCollectionItems(cid)
                                            }
                                        },
                                    ) { Text("Delete", color = Color(0xFFB91C1C)) }
                                }
                            }
                        }
                    }
                }
                AdminTab.Categories -> {
                    item {
                        Card(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(20.dp), colors = CardDefaults.cardColors(containerColor = Color.White), elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)) {
                            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(if (editCategoryId == null) "New global category" else "Edit global category", fontWeight = FontWeight.Bold)
                                Text("One shared definition for every restaurant. Renaming updates it everywhere; deactivating hides it from new selections but preserves existing menu items.", fontSize = 12.5.sp, color = Color(0xFF756B78), lineHeight = 17.sp)
                                OutlinedTextField(value = catName, onValueChange = { catName = it }, label = { Text("Name *") }, singleLine = true, modifier = Modifier.fillMaxWidth().bringFocusedIntoView())
                                OutlinedTextField(value = catDesc, onValueChange = { catDesc = it }, label = { Text("Description") }, singleLine = true, modifier = Modifier.fillMaxWidth().bringFocusedIntoView())
                                OutlinedTextField(value = catSort, onValueChange = { catSort = it.filter { ch -> ch.isDigit() } }, label = { Text("Display order") }, singleLine = true, modifier = Modifier.fillMaxWidth().bringFocusedIntoView())
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    if (catImageId != null) {
                                        AsyncImage(
                                            model = ApiClient.absoluteImageUrl("/v1/partner/images/$catImageId"),
                                            contentDescription = "Category image",
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier.size(64.dp, 48.dp).clip(RoundedCornerShape(12.dp)),
                                        )
                                        Spacer(Modifier.width(10.dp))
                                    }
                                    FoodBuzzImagePicker(
                                        onImage = { bytes, mime ->
                                            scope.launch { runCatching { catImageId = ApiClient.uploadAdminImageId(bytes, mime) } }
                                        },
                                        galleryLabel = "Image",
                                        cameraLabel = "Camera",
                                    )
                                }
                                if (catImageId != null) {
                                    Text(
                                        "Remove image",
                                        fontSize = 12.5.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = Color(0xFFB91C1C),
                                        modifier = Modifier.clickable { catImageId = null; catImageCleared = true },
                                    )
                                }
                                FoodBuzzPrimaryButton(
                                    text = if (editCategoryId == null) "Create category" else "Save changes",
                                    enabled = busyId == null && catName.isNotBlank(),
                                    onClick = {
                                        val editingId = editCategoryId
                                        if (editingId == null) {
                                            act("new-category") {
                                                ApiClient.createAdminCategory(
                                                    name = catName.trim(),
                                                    description = catDesc.trim().ifBlank { null },
                                                    imageUrl = catImageId?.let { "/v1/partner/images/$it" },
                                                    sortOrder = catSort.toIntOrNull() ?: 0,
                                                )
                                                catName = ""
                                                catDesc = ""
                                                catImageId = null
                                                catImageCleared = false
                                            }
                                        } else {
                                            act(editingId) {
                                                ApiClient.patchAdminCategory(
                                                    id = editingId,
                                                    name = catName.trim(),
                                                    sortOrder = catSort.toIntOrNull() ?: 0,
                                                    imageUrl = catImageId?.let { "/v1/partner/images/$it" },
                                                    clearImage = catImageCleared,
                                                )
                                                editCategoryId = null
                                                catName = ""
                                                catDesc = ""
                                                catImageId = null
                                                catImageCleared = false
                                            }
                                        }
                                    },
                                )
                                if (editCategoryId != null) {
                                    TextButton(onClick = {
                                        editCategoryId = null
                                        catName = ""
                                        catDesc = ""
                                        catImageId = null
                                        catImageCleared = false
                                    }) { Text("Cancel edit", color = Color(0xFF756B78)) }
                                }
                            }
                        }
                    }
                    if (adminCategories.isEmpty()) {
                        item { Text("No global categories yet.", color = Color(0xFF756B78)) }
                    }
                    items(adminCategories, key = { it.id }) { gcat ->
                        Card(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(20.dp), colors = CardDefaults.cardColors(containerColor = Color.White), elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.padding(12.dp).clickable {
                                    editCategoryId = gcat.id
                                    catName = gcat.name
                                    catDesc = gcat.description.orEmpty()
                                    catSort = gcat.sortOrder.toString()
                                    catImageId = gcat.imageUrl?.substringAfterLast("/")
                                    catImageCleared = false
                                },
                            ) {
                                if (!gcat.imageUrl.isNullOrBlank()) {
                                    AsyncImage(
                                        model = ApiClient.absoluteImageUrl(gcat.imageUrl),
                                        contentDescription = gcat.name,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.size(44.dp).clip(RoundedCornerShape(12.dp)),
                                    )
                                    Spacer(Modifier.width(10.dp))
                                }
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(gcat.name, fontWeight = FontWeight.Bold, fontSize = 14.sp, color = if (editCategoryId == gcat.id) Maroon else Color(0xFF24132F))
                                    Text("Order ${gcat.sortOrder} • ${if (gcat.isActive) "Active" else "Inactive"} • Tap to edit", fontSize = 12.5.sp, color = Color(0xFF756B78))
                                }
                                Switch(
                                    checked = gcat.isActive,
                                    onCheckedChange = { on -> act(gcat.id) { ApiClient.patchAdminCategory(gcat.id, isActive = on) } },
                                    enabled = busyId == null,
                                    colors = SwitchDefaults.colors(
                                        checkedTrackColor = Maroon,
                                        checkedThumbColor = Color.White,
                                        uncheckedTrackColor = Color(0xFFE5E0DC),
                                        uncheckedThumbColor = Color.White,
                                    ),
                                )
                            }
                        }
                    }
                }
                AdminTab.Announcement -> {
                    item {
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(20.dp),
                            colors = CardDefaults.cardColors(containerColor = Color.White),
                            elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
                        ) {
                            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                Text("Home Announcement", fontSize = 16.sp, fontWeight = FontWeight.ExtraBold, color = Color(0xFF390014))
                                Text(
                                    "Homepage banner in the installed app. Message, background color, icon image and schedule publish immediately (no APK). Text color, icon background and icon names apply with the next approved app release.",
                                    fontSize = 12.sp,
                                    color = Color(0xFF756B78),
                                    lineHeight = 16.sp,
                                )
                                if (annPublishedVersion > 0) {
                                    Text("Published config v$annPublishedVersion", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = Maroon)
                                }
                                annError?.let { err ->
                                    Text(err, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = Color(0xFFB4232E))
                                }
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Switch(
                                        checked = annEnabled,
                                        onCheckedChange = { annEnabled = it },
                                        colors = SwitchDefaults.colors(
                                            checkedThumbColor = Color.White,
                                            checkedTrackColor = Maroon,
                                        ),
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    Text("Visible on homepage", fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, color = Color(0xFF24132F))
                                }
                                OutlinedTextField(
                                    value = annMessage,
                                    onValueChange = { if (it.length <= 200) annMessage = it },
                                    label = { Text("Message (${annMessage.length}/200)") },
                                    placeholder = { Text("Welcome to FoodBuzz") },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth().bringFocusedIntoView(),
                                )
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Box(
                                        modifier = Modifier
                                            .size(36.dp)
                                            .clip(RoundedCornerShape(10.dp))
                                            .background(themeColor(annBgColor, Color(0xFF780020)))
                                            .border(1.dp, Color(0xFFE9E0D4), RoundedCornerShape(10.dp)),
                                    )
                                    OutlinedTextField(
                                        value = annBgColor,
                                        onValueChange = { annBgColor = it },
                                        label = { Text("Background #RRGGBB") },
                                        singleLine = true,
                                        modifier = Modifier.weight(1f).bringFocusedIntoView(),
                                    )
                                }
                                OutlinedTextField(
                                    value = annTextColor,
                                    onValueChange = { annTextColor = it },
                                    label = { Text("Text color #RRGGBB (next app release)") },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth().bringFocusedIntoView(),
                                )
                                OutlinedTextField(
                                    value = annIconBgColor,
                                    onValueChange = { annIconBgColor = it },
                                    label = { Text("Icon background #RRGGBB (next app release)") },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth().bringFocusedIntoView(),
                                )
                                Text("Icon (next app release; installed app shows uploaded image or bell):", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = Color(0xFF756B78))
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    listOf("bell", "star", "tag", "gift", "clock", "percent").forEach { iconName ->
                                        val selectedIcon = annIcon == iconName
                                        Box(
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(999.dp))
                                                .background(if (selectedIcon) Maroon else Color.White)
                                                .border(1.dp, if (selectedIcon) Maroon else Color(0xFFE9E0D4), RoundedCornerShape(999.dp))
                                                .clickable { annIcon = iconName }
                                                .padding(horizontal = 10.dp, vertical = 7.dp),
                                        ) {
                                            Text(
                                                iconName.replaceFirstChar { it.uppercase() },
                                                fontSize = 12.sp,
                                                fontWeight = FontWeight.Bold,
                                                color = if (selectedIcon) Color.White else Color(0xFF756B78),
                                            )
                                        }
                                    }
                                }
                                Text("Icon image (optional — replaces bell in installed app):", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = Color(0xFF756B78))
                                if (annImageUrl.isNotBlank()) {
                                    AsyncImage(
                                        model = ApiClient.absoluteImageUrl(annImageUrl),
                                        contentDescription = null,
                                        contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                                        modifier = Modifier.size(48.dp).clip(RoundedCornerShape(12.dp)),
                                    )
                                }
                                FoodBuzzImagePicker(
                                    onImage = { bytes, mime ->
                                        act("ann-image") {
                                            val id = ApiClient.uploadAdminImageId(bytes, mime)
                                            annImageUrl = "/v1/partner/images/$id"
                                        }
                                    },
                                    galleryLabel = "Upload icon image",
                                    cameraLabel = "Camera",
                                )
                                OutlinedTextField(
                                    value = annImageUrl,
                                    onValueChange = { annImageUrl = it },
                                    label = { Text("Icon image URL (blank = bell)") },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth().bringFocusedIntoView(),
                                )
                                OutlinedTextField(
                                    value = annStartText,
                                    onValueChange = { annStartText = it },
                                    label = { Text("Start (yyyy-MM-dd HH:mm, Asia/Dhaka, optional)") },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth().bringFocusedIntoView(),
                                )
                                OutlinedTextField(
                                    value = annEndText,
                                    onValueChange = { annEndText = it },
                                    label = { Text("Expiry (yyyy-MM-dd HH:mm, Asia/Dhaka, optional)") },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth().bringFocusedIntoView(),
                                )
                                Text("Preview (exact customer component):", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = Color(0xFF756B78))
                                AnnouncementBanner(
                                    announcement = com.foodbuzz.data.RemoteAnnouncement(
                                        visible = annEnabled,
                                        message = annMessage.ifBlank { "Announcement preview" },
                                        imageUrl = annImageUrl.ifBlank { null },
                                    ),
                                    colorHex = annBgColor.ifBlank { "#780020" },
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    TextButton(
                                        onClick = {
                                            scope.launch {
                                                runCatching {
                                                    val rc = ApiClient.fetchAdminRemoteConfig()
                                                    annPublishedVersion = rc.optJSONObject("current")?.optInt("version") ?: 0
                                                    applyAnnConfig(rc.optJSONObject("current")?.optJSONObject("config"))
                                                    annError = null
                                                }.onFailure { annError = it.message ?: "Couldn't restore published announcement" }
                                            }
                                        },
                                    ) { Text("Restore published", fontSize = 12.5.sp, fontWeight = FontWeight.Bold, color = Maroon) }
                                    TextButton(
                                        enabled = busyId == null,
                                        onClick = {
                                            act("ann-save") {
                                                val cfg = buildAnnConfig() ?: throw IllegalStateException(annError ?: "Invalid announcement")
                                                ApiClient.saveAdminConfigDraft(cfg, "home announcement (android admin)")
                                            }
                                        },
                                    ) { Text("Save draft", fontSize = 12.5.sp, fontWeight = FontWeight.Bold, color = Maroon) }
                                    TextButton(
                                        enabled = busyId == null,
                                        onClick = { showAnnPublishConfirm = true },
                                    ) { Text("Publish", fontSize = 12.5.sp, fontWeight = FontWeight.ExtraBold, color = Maroon) }
                                }
                                Text(
                                    "Publishing applies the whole configuration draft. Unpublished changes are never visible to customers.",
                                    fontSize = 11.5.sp,
                                    color = Color(0xFF9A909D),
                                )
                            }
                        }
                    if (showAnnPublishConfirm) {
                        AlertDialog(
                            onDismissRequest = { showAnnPublishConfirm = false },
                            title = { Text("Publish announcement?") },
                            text = { Text("The current draft (including this announcement) goes live for installed apps on their next refresh. Rollback stays available in Remote Configuration history.") },
                            confirmButton = {
                                TextButton(onClick = {
                                    showAnnPublishConfirm = false
                                    act("ann-publish") {
                                        val cfg = buildAnnConfig() ?: throw IllegalStateException(annError ?: "Invalid announcement")
                                        ApiClient.saveAdminConfigDraft(cfg, "home announcement (android admin)")
                                        ApiClient.publishAdminConfig()
                                    }
                                }) { Text("Publish", fontWeight = FontWeight.ExtraBold, color = Maroon) }
                            },
                            dismissButton = {
                                TextButton(onClick = { showAnnPublishConfirm = false }) { Text("Cancel") }
                            },
                        )
                    }
                    }
                    item { DeliveryPricingCard() }
                }
                AdminTab.Reviews -> {
                    if (adminReviews.isEmpty()) {
                        item { Text("No reviews to moderate.", color = Color(0xFF756B78)) }
                    }
                    items(adminReviews, key = { it.id }) { review ->
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(20.dp),
                            colors = CardDefaults.cardColors(containerColor = Color.White),
                            elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
                        ) {
                            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(review.restaurantName, fontWeight = FontWeight.Bold, fontSize = 14.sp, modifier = Modifier.weight(1f), maxLines = 1)
                                    if (review.isHidden) {
                                        Box(
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(999.dp))
                                                .background(Color(0xFFFDECEC))
                                                .padding(horizontal = 8.dp, vertical = 3.dp),
                                        ) {
                                            Text("Hidden", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Color(0xFFB4232E))
                                        }
                                    }
                                }
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    ReviewStars(review.rating, size = 13.dp)
                                    Spacer(Modifier.width(8.dp))
                                    Text("${review.customerName} • ${formatTime(review.createdAt)}", fontSize = 12.sp, color = Color(0xFF756B78))
                                }
                                review.comment?.takeIf { it.isNotBlank() }?.let {
                                    Text(it, fontSize = 13.sp, color = Color(0xFF24132F), lineHeight = 18.sp)
                                }
                                review.moderationReason?.takeIf { it.isNotBlank() }?.let {
                                    Text("Reason: $it", fontSize = 12.sp, color = Color(0xFFB4232E))
                                }
                                if (moderationForId == review.id) {
                                    OutlinedTextField(
                                        value = moderationReason,
                                        onValueChange = { moderationReason = it },
                                        label = { Text("Moderation reason *") },
                                        singleLine = true,
                                        modifier = Modifier.fillMaxWidth().bringFocusedIntoView(),
                                    )
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        TextButton(onClick = { moderationForId = null; moderationReason = "" }) {
                                            Text("Cancel", color = Color(0xFF756B78))
                                        }
                                        TextButton(
                                            enabled = busyId == null && moderationReason.isNotBlank(),
                                            onClick = {
                                                val rid = review.id
                                                val reason = moderationReason.trim()
                                                moderationForId = null
                                                moderationReason = ""
                                                act(rid) { ApiClient.patchAdminReview(rid, isHidden = true, reason = reason) }
                                            },
                                        ) { Text("Confirm hide", fontWeight = FontWeight.Bold, color = Color(0xFFB4232E)) }
                                    }
                                } else {
                                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                        if (review.isHidden) {
                                            TextButton(
                                                enabled = busyId == null,
                                                onClick = { act(review.id) { ApiClient.patchAdminReview(review.id, isHidden = false, reason = null) } },
                                            ) { Text("Restore", fontWeight = FontWeight.Bold, color = Color(0xFF15803D)) }
                                        } else {
                                            TextButton(
                                                enabled = busyId == null,
                                                onClick = { moderationForId = review.id; moderationReason = "" },
                                            ) { Text("Hide", fontWeight = FontWeight.Bold, color = Color(0xFFB4232E)) }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                AdminTab.Restaurants -> {
                    if (BuildConfig.IS_NEXT) {
                        item {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                listOf("all" to "All", "restaurant" to "Restaurants", "grocery" to "Grocery").forEach { (value, label) ->
                                    val selectedFilter = bizTypeFilter == value
                                    Box(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(999.dp))
                                            .background(if (selectedFilter) Maroon else Color.White)
                                            .border(1.dp, if (selectedFilter) Maroon else Color(0xFFE9E0D4), RoundedCornerShape(999.dp))
                                            .clickable { bizTypeFilter = value }
                                            .padding(horizontal = 12.dp, vertical = 8.dp),
                                    ) {
                                        Text(
                                            label,
                                            fontSize = 12.5.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = if (selectedFilter) Color.White else Color(0xFF756B78),
                                        )
                                    }
                                }
                            }
                        }
                    }
                    if (restaurants.isEmpty()) {
                        item { Text("No restaurants loaded.") }
                    }
                    items(visibleRestaurants, key = { it.id }) { restaurant ->
                        val isOpen = restaurant.isOpen && restaurant.isActive
                        Card(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(20.dp), colors = CardDefaults.cardColors(containerColor = Color.White), elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)) {
                            Row(modifier = Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                                Box(
                                    modifier = Modifier.size(72.dp).clip(RoundedCornerShape(14.dp)).background(Color(0xFFF3E8DB)),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    FoodBuzzIcon(FoodBuzzIcons.Food, tint = Maroon, size = 34.dp)
                                    restaurantImages[restaurant.id]?.let { url ->
                                        AsyncImage(
                                            model = url,
                                            contentDescription = restaurant.name,
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier.size(72.dp).clip(RoundedCornerShape(14.dp)),
                                        )
                                    }
                                }
                                Spacer(Modifier.width(12.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(restaurant.name, fontWeight = FontWeight.ExtraBold, fontSize = 16.sp, modifier = Modifier.weight(1f))
                                        if (com.foodbuzz.BuildConfig.IS_NEXT) {
                                            Box(
                                                modifier = Modifier.padding(end = 6.dp).clip(RoundedCornerShape(999.dp)).background(Color(0xFFFFF1DE)).padding(horizontal = 8.dp, vertical = 3.dp),
                                            ) {
                                                Text(
                                                    if (restaurant.businessType == "grocery") "Grocery" else "Restaurant",
                                                    fontSize = 11.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    color = Color(0xFFB45309),
                                                )
                                            }
                                        }
                                        Box(
                                            modifier = Modifier.clip(RoundedCornerShape(999.dp)).background(if (isOpen) Color(0xFFD9F5E3) else Color(0xFFFDE3E5)).padding(horizontal = 9.dp, vertical = 3.dp),
                                        ) {
                                            Text(
                                                if (isOpen) "Open" else "Closed",
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.Bold,
                                                color = if (isOpen) Color(0xFF15803D) else Color(0xFFB4232E),
                                            )
                                        }
                                    }
                                    Text(
                                        "${restaurant.deliveryMode} • commission ${restaurant.commissionPercent}%",
                                        fontSize = 12.5.sp,
                                        color = Color(0xFF756B78),
                                    )
                                    Text(
                                        "Owner: ${restaurant.ownerEmail ?: "—"}",
                                        fontSize = 12.5.sp,
                                        color = Color(0xFF756B78),
                                    )
                                    var nameDraft by remember(restaurant.id) { mutableStateOf(restaurant.name) }
                                    Spacer(Modifier.height(8.dp))
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        OutlinedTextField(
                                            value = nameDraft,
                                            onValueChange = { nameDraft = it },
                                            label = { Text("Restaurant name") },
                                            singleLine = true,
                                            modifier = Modifier.weight(1f).bringFocusedIntoView(),
                                        )
                                        Spacer(Modifier.width(8.dp))
                                        TextButton(
                                            enabled = busyId == null && nameDraft.isNotBlank() && nameDraft.trim() != restaurant.name,
                                            onClick = { act(restaurant.id) { ApiClient.patchAdminRestaurantName(restaurant.id, nameDraft.trim()) } },
                                        ) { Text("Save name", fontWeight = FontWeight.Bold, color = Maroon) }
                                    }
                                    Spacer(Modifier.height(6.dp))
                                    Row(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(999.dp))
                                            .background(if (restaurant.isOpen) Color(0xFFFDECEC) else Color(0xFFE3F7EC))
                                            .clickable(enabled = busyId != restaurant.id) {
                                                act(restaurant.id) { ApiClient.patchAdminRestaurant(restaurant.id, !restaurant.isOpen) }
                                            }
                                            .padding(horizontal = 12.dp, vertical = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Text(
                                            if (restaurant.isOpen) "⏻ Close restaurant" else "○ Open restaurant",
                                            fontSize = 12.5.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = if (restaurant.isOpen) Color(0xFFDC2626) else Color(0xFF15803D),
                                        )
                                    }
                                    if (BuildConfig.IS_NEXT) {
                                        Spacer(Modifier.height(8.dp))
                                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            TextButton(
                                                enabled = busyId == null,
                                                onClick = {
                                                    val nextType = if (restaurant.businessType == "grocery") "restaurant" else "grocery"
                                                    act(restaurant.id) { ApiClient.patchAdminBusinessType(restaurant.id, nextType) }
                                                },
                                            ) {
                                                Text(
                                                    if (restaurant.businessType == "grocery") "Change to Restaurant" else "Change to Grocery",
                                                    fontSize = 12.5.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    color = Maroon,
                                                )
                                            }
                                            TextButton(
                                                enabled = busyId == null,
                                                onClick = {
                                                    scope.launch {
                                                        runCatching {
                                                            val d = ApiClient.fetchAdminBusinessDetail(restaurant.id)
                                                            bizDeleteCounts = d.optJSONObject("counts")
                                                            bizDeleteFor = restaurant
                                                            bizConfirmName = ""
                                                        }.onFailure { error = it.message ?: "Couldn't load deletion details" }
                                                    }
                                                },
                                            ) {
                                                Text("Delete…", fontSize = 12.5.sp, fontWeight = FontWeight.Bold, color = Color(0xFFB4232E))
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
            item { Spacer(Modifier.height(16.dp)) }
        }
        }
        bizDeleteFor?.let { biz ->
            AlertDialog(
                onDismissRequest = { bizDeleteFor = null },
                title = { Text("Delete business?") },
                text = {
                    Column {
                        Text(
                            "${biz.name} (${if (biz.businessType == "grocery") "Grocery Shop" else "Restaurant"})",
                            fontWeight = FontWeight.Bold,
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "Products: ${bizDeleteCounts?.optInt("products") ?: 0} (${bizDeleteCounts?.optInt("deletableProducts") ?: 0} deleted, ${bizDeleteCounts?.optInt("referencedProducts") ?: 0} hidden + preserved) • Active orders: ${bizDeleteCounts?.optInt("activeOrders") ?: 0}",
                            fontSize = 12.5.sp,
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "Active menu/products and merchandising are removed; the business is soft-deleted. Historical orders, payments and financial records are preserved.",
                            fontSize = 12.5.sp,
                        )
                        if ((bizDeleteCounts?.optInt("activeOrders") ?: 0) > 0) {
                            Spacer(Modifier.height(6.dp))
                            Text(
                                "Blocked: active orders must complete or be cancelled first.",
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color(0xFFB4232E),
                            )
                        }
                        Spacer(Modifier.height(8.dp))
                        OutlinedTextField(
                            value = bizConfirmName,
                            onValueChange = { bizConfirmName = it },
                            label = { Text("Type company name exactly") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth().bringFocusedIntoView(),
                        )
                    }
                },
                confirmButton = {
                    TextButton(
                        enabled = busyId == null && bizConfirmName == biz.name && (bizDeleteCounts?.optInt("activeOrders") ?: 0) == 0,
                        onClick = {
                            val target = biz
                            bizDeleteFor = null
                            act(target.id) {
                                ApiClient.deleteAdminBusiness(target.id, bizConfirmName)
                                bizConfirmName = ""
                            }
                        },
                    ) { Text("Delete business", fontWeight = FontWeight.ExtraBold, color = Color(0xFFB4232E)) }
                },
                dismissButton = {
                    TextButton(onClick = { bizDeleteFor = null }) { Text("Cancel") }
                },
            )
        }
        AdminBottomBar()
    }
}


/**
 * Centralized delivery-pricing editor (Android Admin). Edits the same
 * remote-config document as Web Admin (deliveryPricing section):
 * Save draft → publishAdminConfig; rollback via Remote Configuration history.
 * Preview is a client-side mirror of the backend formula (backend is
 * authoritative at checkout).
 */
@Composable
internal fun DeliveryPricingCard() {
    var baseConfig by remember { mutableStateOf<org.json.JSONObject?>(null) }
    var dpEnabled by remember { mutableStateOf(false) }
    var dpMulti by remember { mutableStateOf(true) }
    var dpRestMulti by remember { mutableStateOf(true) }
    var dpGrocMulti by remember { mutableStateOf(true) }
    var dpMixed by remember { mutableStateOf(true) }
    var dpBase by remember { mutableStateOf("30.00") }
    var dpPerKm by remember { mutableStateOf("12.00") }
    var dpRestFee by remember { mutableStateOf("0.00") }
    var dpGrocFee by remember { mutableStateOf("0.00") }
    var dpMixedFee by remember { mutableStateOf("0.00") }
    var dpMin by remember { mutableStateOf("30.00") }
    var dpMax by remember { mutableStateOf("") }
    var dpStatus by remember { mutableStateOf<String?>(null) }
    var dpBusy by remember { mutableStateOf(false) }
    var dpHistory by remember { mutableStateOf<List<Triple<Int, String, String>>>(emptyList()) }
    var dpCurrentVersion by remember { mutableStateOf(0) }
    var dpPendingRollback by remember { mutableStateOf<Int?>(null) }
    val dpScope = androidx.compose.runtime.rememberCoroutineScope()

    fun poishaOf(json: org.json.JSONObject?, key: String, fallback: Int): Int =
        if (json != null && !json.isNull(key)) json.optInt(key, fallback) else fallback

    fun takaText(poisha: Int): String = "%.2f".format(poisha / 100.0)

    fun loadFrom(remote: org.json.JSONObject) {
        val cfg = remote.optJSONObject("draft")?.optJSONObject("config")
            ?: remote.optJSONObject("current")?.optJSONObject("config")
        baseConfig = cfg?.let { org.json.JSONObject(it.toString()) }
        val dp = cfg?.optJSONObject("deliveryPricing")
        dpEnabled = dp?.optBoolean("enabled", false) ?: false
        dpMulti = dp?.optBoolean("multiVendorEnabled", true) ?: true
        dpRestMulti = dp?.optBoolean("restaurantMultiPickupEnabled", true) ?: true
        dpGrocMulti = dp?.optBoolean("groceryMultiPickupEnabled", true) ?: true
        dpMixed = dp?.optBoolean("mixedOrdersEnabled", true) ?: true
        dpBase = takaText(poishaOf(dp, "baseFeePoisha", 3000))
        dpPerKm = takaText(poishaOf(dp, "perKmPoisha", 1200))
        dpRestFee = takaText(poishaOf(dp, "restaurantPickupFeePoisha", 0))
        dpGrocFee = takaText(poishaOf(dp, "groceryPickupFeePoisha", 0))
        dpMixedFee = takaText(poishaOf(dp, "mixedPickupFeePoisha", 0))
        dpMin = takaText(poishaOf(dp, "minFeePoisha", 3000))
        dpMax = if (dp == null || dp.isNull("maxFeePoisha")) "" else takaText(dp.optInt("maxFeePoisha"))
        dpCurrentVersion = remote.optJSONObject("current")?.optInt("version") ?: 0
        val hist = remote.optJSONArray("history")
        dpHistory = if (hist == null) emptyList() else List(hist.length()) { i ->
            val row = hist.optJSONObject(i) ?: org.json.JSONObject()
            Triple(
                row.optInt("version"),
                row.optString("status", ""),
                row.optString("note", "").ifBlank { "—" },
            )
        }
        dpPendingRollback = null
    }

    fun rollbackTo(version: Int) {
        dpBusy = true
        dpStatus = null
        dpScope.launch {
            try {
                ApiClient.rollbackAdminConfig(version)
                loadFrom(ApiClient.fetchAdminRemoteConfig())
                dpStatus = "Rolled back to v$version — published as a new version."
            } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
                dpStatus = (e as? com.foodbuzz.data.ApiException)?.let { friendlyError(it.code) } ?: e.message ?: "Couldn't roll back"
            } finally {
                dpBusy = false
            }
        }
    }

    LaunchedEffect(Unit) {
        runCatching { loadFrom(ApiClient.fetchAdminRemoteConfig()) }
            .onFailure { dpStatus = it.message ?: "Couldn't load pricing config" }
    }

    fun parsePoisha(text: String): Int? {
        val v = text.trim().toDoubleOrNull() ?: return null
        if (v < 0) return null
        return kotlin.math.round(v * 100).toInt()
    }

    fun pricingJson(): org.json.JSONObject? {
        val base = parsePoisha(dpBase) ?: return null
        val perKm = parsePoisha(dpPerKm) ?: return null
        val restFee = parsePoisha(dpRestFee) ?: return null
        val grocFee = parsePoisha(dpGrocFee) ?: return null
        val mixedFee = parsePoisha(dpMixedFee) ?: return null
        val minFee = parsePoisha(dpMin) ?: return null
        val maxFee: Int? = if (dpMax.isBlank()) null else parsePoisha(dpMax) ?: return null
        if (maxFee != null && maxFee < minFee) return null
        return org.json.JSONObject()
            .put("enabled", dpEnabled)
            .put("baseFeePoisha", base)
            .put("perKmPoisha", perKm)
            .put("restaurantPickupFeePoisha", restFee)
            .put("groceryPickupFeePoisha", grocFee)
            .put("mixedPickupFeePoisha", mixedFee)
            .put("minFeePoisha", minFee)
            .put("maxFeePoisha", maxFee ?: org.json.JSONObject.NULL)
            .put("multiVendorEnabled", dpMulti)
            .put("restaurantMultiPickupEnabled", dpRestMulti)
            .put("groceryMultiPickupEnabled", dpGrocMulti)
            .put("mixedOrdersEnabled", dpMixed)
    }

    fun previewFee(): Int? {
        val base = parsePoisha(dpBase) ?: return null
        val perKm = parsePoisha(dpPerKm) ?: return null
        val restFee = parsePoisha(dpRestFee) ?: return null
        val grocFee = parsePoisha(dpGrocFee) ?: return null
        val mixedFee = parsePoisha(dpMixedFee) ?: return null
        val minFee = parsePoisha(dpMin) ?: return null
        val maxFee: Int? = if (dpMax.isBlank()) null else parsePoisha(dpMax) ?: return null
        // Example: 5.4 km route, 2 restaurant pickups + 1 grocery pickup.
        var fee = base + kotlin.math.round(perKm * 5.4).toInt() + restFee + mixedFee
        fee = maxOf(minFee, fee)
        if (maxFee != null) fee = minOf(maxFee, fee)
        return fee
    }

    fun saveDraftAndMaybePublish(publish: Boolean) {
        val pricing = pricingJson()
        if (pricing == null) {
            dpStatus = "Check the amounts: all fees must be 0 or more and Maximum ≥ Minimum."
            return
        }
        dpBusy = true
        dpStatus = null
        dpScope.launch {
            try {
                // Refetch the freshest config and merge ONLY deliveryPricing
                // into it, so a stale screen can't silently revert other
                // sections changed meanwhile in Web Admin (shared draft).
                val fresh = ApiClient.fetchAdminRemoteConfig()
                val freshCfg = fresh.optJSONObject("draft")?.optJSONObject("config")
                    ?: fresh.optJSONObject("current")?.optJSONObject("config")
                val cfg = freshCfg?.let { org.json.JSONObject(it.toString()) }
                    ?: baseConfig?.let { org.json.JSONObject(it.toString()) }
                    ?: org.json.JSONObject()
                cfg.put("deliveryPricing", pricing)
                ApiClient.saveAdminConfigDraft(cfg, "delivery pricing (android admin)")
                baseConfig = cfg
                if (publish) {
                    ApiClient.publishAdminConfig()
                    loadFrom(ApiClient.fetchAdminRemoteConfig())
                    dpStatus = "Published — Android and Web Admin now use these prices."
                } else {
                    dpStatus = "Draft saved — not live until you Publish."
                }
            } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
                dpStatus = (e as? com.foodbuzz.data.ApiException)?.let { friendlyError(it.code) } ?: e.message ?: "Couldn't save pricing"
            } finally {
                dpBusy = false
            }
        }
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = Color.White),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            SectionHeading(FoodBuzzIcons.Coins, "Delivery Pricing")
            Text(
                "One shared backend pricing engine for Android + Web Admin. Amounts in BDT. Publishing applies to the whole configuration draft.",
                fontSize = 12.5.sp,
                color = Color(0xFF756B78),
                lineHeight = 17.sp,
            )
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Text("Pricing engine enabled", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = Color(0xFF24152A), modifier = Modifier.weight(1f))
                Switch(checked = dpEnabled, onCheckedChange = { dpEnabled = it },
                    colors = SwitchDefaults.colors(checkedTrackColor = Maroon, checkedThumbColor = Color.White))
            }
            Text(
                "When OFF, single-vendor orders keep zone fees; multi-vendor orders still use the formula below with these values.",
                fontSize = 12.sp, color = Color(0xFF9A909D), lineHeight = 16.sp,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                OutlinedTextField(value = dpBase, onValueChange = { dpBase = it }, label = { Text("Base fee (৳)") }, singleLine = true, modifier = Modifier.weight(1f).bringFocusedIntoView())
                OutlinedTextField(value = dpPerKm, onValueChange = { dpPerKm = it }, label = { Text("Per km (৳)") }, singleLine = true, modifier = Modifier.weight(1f).bringFocusedIntoView())
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                OutlinedTextField(value = dpRestFee, onValueChange = { dpRestFee = it }, label = { Text("Extra restaurant pickup (৳)") }, singleLine = true, modifier = Modifier.weight(1f).bringFocusedIntoView())
                OutlinedTextField(value = dpGrocFee, onValueChange = { dpGrocFee = it }, label = { Text("Extra grocery pickup (৳)") }, singleLine = true, modifier = Modifier.weight(1f).bringFocusedIntoView())
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                OutlinedTextField(value = dpMixedFee, onValueChange = { dpMixedFee = it }, label = { Text("Mixed-order fee (৳)") }, singleLine = true, modifier = Modifier.weight(1f).bringFocusedIntoView())
                OutlinedTextField(value = dpMin, onValueChange = { dpMin = it }, label = { Text("Minimum fee (৳)") }, singleLine = true, modifier = Modifier.weight(1f).bringFocusedIntoView())
            }
            OutlinedTextField(
                value = dpMax,
                onValueChange = { dpMax = it },
                label = { Text("Maximum fee (৳) — blank = no maximum") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().bringFocusedIntoView(),
            )
            listOf(
                Triple("Multi-vendor checkout", dpMulti, { v: Boolean -> dpMulti = v }),
                Triple("Multiple restaurant pickups", dpRestMulti, { v: Boolean -> dpRestMulti = v }),
                Triple("Multiple grocery pickups", dpGrocMulti, { v: Boolean -> dpGrocMulti = v }),
                Triple("Mixed restaurant + grocery orders", dpMixed, { v: Boolean -> dpMixed = v }),
            ).forEach { (label, checked, onChange) ->
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Text(label, fontSize = 13.5.sp, color = Color(0xFF24152A), modifier = Modifier.weight(1f))
                    Switch(checked = checked, onCheckedChange = onChange,
                        colors = SwitchDefaults.colors(checkedTrackColor = Maroon, checkedThumbColor = Color.White))
                }
            }
            previewFee()?.let { fee ->
                Text(
                    "Preview example (2 restaurants + 1 grocery, 5.4 km route): ${formatTaka(fee)} — backend calculates the real fee at checkout.",
                    fontSize = 12.5.sp,
                    color = Color(0xFF756B78),
                    lineHeight = 17.sp,
                )
            }
            dpStatus?.let { Text(it, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Maroon) }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(enabled = !dpBusy, onClick = { saveDraftAndMaybePublish(false) }) {
                    Text("Save draft", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = Maroon)
                }
                TextButton(enabled = !dpBusy, onClick = { saveDraftAndMaybePublish(true) }) {
                    Text("Publish pricing", fontSize = 13.sp, fontWeight = FontWeight.ExtraBold, color = Maroon)
                }
            }
            if (dpHistory.isNotEmpty()) {
                Text(
                    "Version history & rollback (published v$dpCurrentVersion)",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color(0xFF24152A),
                )
                dpHistory.take(8).forEach { (version, status, note) ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            "v$version · $status${if (note.isNotBlank()) " · $note" else ""}",
                            fontSize = 12.sp,
                            color = Color(0xFF756B78),
                            modifier = Modifier.weight(1f),
                            maxLines = 2,
                        )
                        if (status != "draft" && version != dpCurrentVersion) {
                            if (dpPendingRollback == version) {
                                TextButton(
                                    enabled = !dpBusy,
                                    onClick = { dpPendingRollback = null },
                                ) { Text("Cancel", fontSize = 12.sp, color = Color(0xFF756B78)) }
                                TextButton(
                                    enabled = !dpBusy,
                                    onClick = { rollbackTo(version) },
                                ) { Text("Confirm rollback", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Color(0xFFB4232E)) }
                            } else {
                                TextButton(
                                    enabled = !dpBusy,
                                    onClick = { dpPendingRollback = version },
                                ) { Text("Roll back", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Maroon) }
                            }
                        }
                    }
                }
                Text(
                    "Rollback publishes the chosen version as a new version (same as Web Admin).",
                    fontSize = 11.5.sp,
                    color = Color(0xFF9A909D),
                )
            }
        }
    }
}

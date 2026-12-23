package com.foodbuzz.ui

import androidx.compose.ui.res.stringResource
import com.foodbuzz.R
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
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableIntStateOf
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

internal enum class AdminTab(val label: String? = null) {
    Overview, Payments, Orders, Support(tr(R.string.msg_support_refunds, "Support & Refunds")), Routing(tr(R.string.msg_smart_order_routing_682, "Smart Order Routing")),
    Intervention(tr(R.string.msg_admin_intervention_settings, "Admin Intervention Settings")), Riders, Restaurants, Customers, Banners, Coupons,
    Merchandising, Categories, Reviews, Announcement, Reports, BusinessFinance, RiderFinance
}

@Composable
internal fun AdminTab.displayName() = when (this) {
    AdminTab.Overview -> stringResource(R.string.dashboard)
    AdminTab.Support -> stringResource(R.string.support_admin)
    AdminTab.Routing -> stringResource(R.string.routing_admin)
    AdminTab.Intervention -> stringResource(R.string.intervention_admin)
    AdminTab.Customers -> stringResource(R.string.customers)
    AdminTab.Restaurants -> stringResource(R.string.restaurants)
    AdminTab.Riders -> stringResource(R.string.riders)
    AdminTab.Orders -> stringResource(R.string.orders)
    AdminTab.Payments -> stringResource(R.string.payments)
    AdminTab.Reports -> stringResource(R.string.reports)
    AdminTab.BusinessFinance -> stringResource(R.string.finance_businesses)
    AdminTab.RiderFinance -> stringResource(R.string.riders)
    else -> label ?: name
}

/**
 * Admin mobile app: payment verification, dispatch, rider verification.
 * Uses the same /v1/admin APIs as the web console. Requires role=admin.
 */
@Composable
private fun collDaysText(days: List<Int>): String {
    if (days.isEmpty()) return tr(R.string.msg_every_day, "Every day")
    val names = listOf(tr(R.string.msg_sun, "Sun"), tr(R.string.msg_mon, "Mon"), tr(R.string.msg_tue, "Tue"), tr(R.string.msg_wed, "Wed"), tr(R.string.msg_thu, "Thu"), tr(R.string.msg_fri, "Fri"), tr(R.string.msg_sat, "Sat"))
    val ordered = listOf(1, 2, 3, 4, 5, 6, 0)
    return ordered.filter { it in days }.joinToString(", ") { names[it] }
}

@Composable
@OptIn(ExperimentalMaterial3Api::class)
fun AdminMobileScreen(
    email: String,
    onLogout: () -> Unit,
    onSwitchWorkspace: (() -> Unit)? = null,
    isActive: Boolean = true,
) {
    var stats by remember { mutableStateOf<AdminStats?>(null) }
    var growth by remember { mutableStateOf<com.foodbuzz.data.AdminGrowth?>(null) }
    var growthDays by remember { mutableStateOf(30) }
    var growthRevision by remember { mutableStateOf(0) }
    var growthFailed by remember { mutableStateOf(false) }
    var claims by remember { mutableStateOf<List<AdminPaymentClaim>>(emptyList()) }
    var orders by remember { mutableStateOf<List<Order>>(emptyList()) }
    var restaurants by remember { mutableStateOf<List<AdminRestaurant>>(emptyList()) }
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
    var cUsageLimit by remember { mutableStateOf("") }
    var cMaxPerCust by remember { mutableStateOf("") }
    var cEnds by remember { mutableStateOf("") }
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
    // Home Announcement manager (admin; remote-config draft/publish flow,
    // per-environment: each variant's admin publishes to its own backend)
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
    var tab by remember { mutableStateOf(AdminTab.Overview) }
    var bottomTab by remember { mutableStateOf(0) }
    var peopleTab by remember { mutableStateOf(AdminTab.Riders) }
    var manageTab by remember { mutableStateOf<AdminTab?>(null) }
    var financeRevision by remember { mutableStateOf(0) }
    var paymentsSegment by remember { mutableStateOf(0) }
    var paymentPage by remember { mutableStateOf<AdminPaymentPage?>(null) }
    var ordersSearch by remember { mutableStateOf("") }
    var ordersFilter by remember { mutableStateOf("all") }
    var menuOrderId by remember { mutableStateOf<String?>(null) }
    var fundingPendingCount by remember { mutableStateOf<Int?>(null) }
    var restaurantImages by remember { mutableStateOf<Map<String, String?>>(emptyMap()) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var resetOtpNotice by remember { mutableStateOf<String?>(null) }
    var busyId by remember { mutableStateOf<String?>(null) }
    var confirmCancelId by remember { mutableStateOf<String?>(null) }
    var assignmentPanelId by remember { mutableStateOf<String?>(null) }
    var assignmentView by remember { mutableStateOf<OrderAssignment?>(null) }
    var availableRiders by remember { mutableStateOf<List<AvailableRider>>(emptyList()) }
    var assignmentLoading by remember { mutableStateOf(false) }
    var reassignTargetId by remember { mutableStateOf<String?>(null) }
    var reassignReason by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    val ptrState = rememberPullToRefreshState()
    var refreshing by remember { mutableStateOf(false) }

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
            annError = tr(R.string.msg_configuration_not_loaded_yet_tap_refresh, "Configuration not loaded yet — tap Refresh.")
            return null
        }
        val hexRe = Regex("^#[0-9A-Fa-f]{6}$")
        fun hexOk(v: String) = v.isBlank() || hexRe.matches(v.trim())
        if (!hexOk(annBgColor) || !hexOk(annTextColor) || !hexOk(annIconBgColor)) {
            annError = tr(R.string.msg_colors_must_look_like_780020_or_be_left_blank, "Colors must look like #780020 (or be left blank).")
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
                annError = tr(R.string.msg_1_must_look_like_2027_01_10_23_59_asia_dhaka, "%1\$s must look like 2027-01-10 23:59 (Asia/Dhaka).", label)
                -1L
            }
        }
        val startMs = parseDhaka(annStartText, tr(R.string.msg_start, "Start"))
        if (annError != null) return null
        val endMs = parseDhaka(annEndText, tr(R.string.msg_expiry, "Expiry"))
        if (annError != null) return null
        if (startMs != null && endMs != null && endMs <= startMs) {
            annError = tr(R.string.msg_expiry_must_be_after_start, "Expiry must be after Start.")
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
                val restaurantsD = async { ApiClient.fetchAdminRestaurants() }
                val bannersD = async { runCatching { ApiClient.fetchAdminBanners() } }
                val promosD = async { runCatching { ApiClient.fetchAdminPromos() } }
                val placementsD = async { runCatching { ApiClient.fetchMerchPlacements() } }
                val collectionsD = async { runCatching { ApiClient.fetchMerchCollections() } }
                val categoriesD = async { runCatching { ApiClient.fetchAdminCategories() } }
                val reviewsD = async { runCatching { ApiClient.fetchAdminReviews() } }
                val annD = async {
                    runCatching {
                        val rc = ApiClient.fetchAdminRemoteConfig()
                        annPublishedVersion = rc.optJSONObject("current")?.optInt("version") ?: 0
                        applyAnnConfig(rc.optJSONObject("draft")?.optJSONObject("config") ?: rc.optJSONObject("current")?.optJSONObject("config"))
                    }
                }
                val imagesD = async { runCatching { ApiClient.fetchRestaurants().associate { it.id to it.imageUrl } } }
                stats = statsD.await()
                claims = claimsD.await()
                orders = ordersD.await()
                restaurants = restaurantsD.await()
                loading = false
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
                tr(R.string.msg_this_account_is_not_an_admin_sign_in_with_an_admin_e, "This account is not an admin. Sign in with an admin email (role=admin).")
            } else {
                friendlyError(e.code)
            }
        } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
            error = e.message ?: tr(R.string.msg_couldn_t_load_admin_data, "Couldn't load admin data")
        } finally {
            loading = false
        }
    }

    fun pullRefresh() {
        if (manageTab == AdminTab.BusinessFinance || manageTab == AdminTab.RiderFinance) {
            financeRevision++
            return
        }
        if (refreshing) return
        refreshing = true
        scope.launch { try { loadAll() } finally { refreshing = false } }
    }

    LaunchedEffect(Unit) { loadAll() }

    fun assignmentStatusLabel(status: String): String = when (status) {
        "assigned" -> tr(R.string.msg_rider_assigned, "Rider assigned")
        "offered" -> tr(R.string.msg_offer_pending, "Offer pending")
        "waiting" -> tr(R.string.msg_waiting_for_rider, "Waiting for rider")
        else -> tr(R.string.msg_no_rider_yet, "No rider yet")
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
                error = e.message ?: tr(R.string.msg_couldn_t_load_rider_assignment, "Couldn't load rider assignment")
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
                error = e.message ?: tr(R.string.msg_action_failed, "Action failed")
            } finally {
                busyId = null
            }
        }
    }

    @Composable
    fun AdminBottomBar() {
        WorkspaceBottomNav(
            items = listOf(
                BottomNavItem(FoodBuzzIcons.Home, stringResource(R.string.dashboard)),
                BottomNavItem(FoodBuzzIcons.Receipt, stringResource(R.string.orders)),
                BottomNavItem(
                    FoodBuzzIcons.Card,
                    stringResource(R.string.payments),
                    badge = (stats?.pendingClaims ?: 0) + (fundingPendingCount ?: 0),
                ),
                BottomNavItem(FoodBuzzIcons.Customers, tr(R.string.msg_admin_people, "People")),
                BottomNavItem(FoodBuzzIcons.Gear, tr(R.string.msg_admin_manage, "Manage")),
            ),
            selected = bottomTab,
            onSelect = { idx ->
                bottomTab = idx
                when (idx) {
                    0 -> { manageTab = null; tab = AdminTab.Overview }
                    1 -> { manageTab = null; tab = AdminTab.Orders }
                    2 -> { manageTab = null; tab = AdminTab.Payments }
                    3 -> { manageTab = null; tab = peopleTab }
                    4 -> manageTab?.let { tab = it }
                }
            },
        )
    }

    val headerListState = rememberLazyListState()
    val headerCollapse = rememberHeaderCollapseProgress(headerListState)
    var unifiedProfile by remember { mutableStateOf<ProfileUi?>(null) }
    var showAdminProfile by remember { mutableStateOf(false) }
    var adminBrandingRestaurants by remember { mutableStateOf<List<BrandingTarget>>(emptyList()) }
    LaunchedEffect(isActive) {
        if (!isActive) return@LaunchedEffect
        runCatching {
            val arr = ApiClient.funding(admin = true).optJSONArray("requests")
            fundingPendingCount = arr?.let { a ->
                (0 until a.length()).count { a.optJSONObject(it)?.optString("status") == "pending" }
            }
        }
    }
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
    // Growth reports load lazily (heavier aggregate endpoint) only while
    // the Reports tab is showing, and refetch on period change.
    LaunchedEffect(tab, growthDays, growthRevision, isActive) {
        if (!isActive || tab != AdminTab.Reports) return@LaunchedEffect
        growthFailed = false
        if (growth?.days != growthDays) growth = null
        try {
            growth = ApiClient.fetchAdminGrowth(growthDays)
        } catch (e: kotlinx.coroutines.CancellationException) { throw e }
        catch (_: Exception) { growthFailed = true }
    }

    // System Back for the admin workspace (active layer only), registered
    // BEFORE the profile early-return below: profile first, then the
    // Manage list, then back to the Overview (root) destination; at the
    // root Back follows the system default. Dialogs compose later and
    // win via LIFO.
    BackHandler(
        enabled = isActive && (showAdminProfile || manageTab != null || bottomTab != 0),
    ) {
        if (showAdminProfile) showAdminProfile = false
        else if (manageTab != null) manageTab = null
        else { tab = AdminTab.Overview; bottomTab = 0 }
    }

    paymentPage?.let { page ->
        AdminPaymentScreen(page, isActive, onBack = { paymentPage = null }, onCount = { fundingPendingCount = it })
        return
    }

    if (showAdminProfile) {
        val currentProfile = unifiedProfile ?: ProfileUi.fromMe(
            com.foodbuzz.data.Me(email = email, displayName = null, phone = null, role = "admin", emailVerified = false),
            email,
        )
        Column(modifier = Modifier.fillMaxSize().background(CreamBg)) {
            FoodBuzzAppHeader(title = tr(R.string.msg_admin_profile, "Admin Profile"), titleIcon = FoodBuzzIcons.Shield, onBack = { showAdminProfile = false }, onBellClick = null, onAvatarClick = null)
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

    val operations = tab in listOf(AdminTab.Riders, AdminTab.Customers, AdminTab.Support, AdminTab.Routing, AdminTab.Intervention)
    Column(modifier = Modifier.fillMaxSize().background(CreamBg)) {
        if (operations) FoodBuzzAppHeader(tagline = stringResource(R.string.admin), onAvatarClick = { showAdminProfile = true })
        else MaroonHeader(subtitle = stringResource(R.string.admin), collapseProgress = headerCollapse)
        if (!operations) AccountHeaderCard(
            email = email,
            roleLabel = tr(R.string.msg_admin, "Admin"),
            avatarIconRes = FoodBuzzIcons.Person,
            avatarUrl = unifiedProfile?.avatarUrl,
            avatarName = unifiedProfile?.displayName,
            onAvatarClick = { showAdminProfile = true },
            trailing = {
                Row(horizontalArrangement = Arrangement.spacedBy(Buzz.gap)) {
                    if (onSwitchWorkspace != null) SwitchWorkspacePill(onSwitchWorkspace)
                    LogoutPill(onLogout)
                }
            },
        )
        Box(modifier = Modifier.padding(horizontal = 16.dp)) { ErrorText(error) }
        resetOtpNotice?.let { notice ->
            Text(
                notice,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                color = BuzzInk,
            )
        }

        if (loading) {
            Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) { BrandLoader() }
            AdminBottomBar()
            return@Column
        }

        PullToRefreshBox(
            isRefreshing = refreshing,
            onRefresh = { pullRefresh() },
            state = ptrState,
            indicator = {
                PullToRefreshDefaults.Indicator(
                    state = ptrState,
                    isRefreshing = refreshing,
                    modifier = Modifier.align(Alignment.TopCenter),
                    containerColor = Color.White,
                    color = Maroon,
                )
            },
            modifier = Modifier.weight(1f).fillMaxWidth(),
        ) {
        Column(modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp)) modules@{

        if (bottomTab == 3) {
            SegmentedPills(
                labels = listOf(
                    stringResource(R.string.riders),
                    stringResource(R.string.restaurants),
                    stringResource(R.string.customers),
                ),
                selected = when (peopleTab) {
                    AdminTab.Riders -> 0
                    AdminTab.Restaurants -> 1
                    else -> 2
                },
                onSelect = { idx ->
                    peopleTab = listOf(AdminTab.Riders, AdminTab.Restaurants, AdminTab.Customers)[idx]
                    tab = peopleTab
                },
            )
            Spacer(Modifier.height(10.dp))
        }
        if (bottomTab == 4 && manageTab == null) {
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                AdminManageList(onOpen = { opened ->
                    manageTab = opened
                    tab = opened
                })
            }
            return@modules
        }
        manageTab?.let { opened ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { manageTab = null }) {
                    FoodBuzzIcon(FoodBuzzIcons.Back, tint = Maroon, size = 18.dp)
                    Spacer(Modifier.width(4.dp))
                    Text(tr(R.string.msg_admin_manage, "Manage"), fontWeight = FontWeight.Bold, color = Maroon)
                }
                Spacer(Modifier.width(6.dp))
                Text(opened.displayName(), fontSize = 17.sp, fontWeight = FontWeight.ExtraBold, color = BuzzInk)
            }
            Spacer(Modifier.height(8.dp))
        }
        if (manageTab == AdminTab.BusinessFinance || manageTab == AdminTab.RiderFinance) {
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
                if (manageTab == AdminTab.BusinessFinance) PartnerWalletPanel(admin = true, refresh = financeRevision)
                else AdminLedger(financeRevision)
            }
            return@modules
        }
        if (operations) {
            androidx.compose.runtime.key(tab) {
                AdminOperations(tab, isActive, onOrders = { tab = AdminTab.Orders; bottomTab = 1 })
            }
            return@modules
        }
        Row(
            modifier = Modifier
                .clip(Buzz.pill)
                .background(Color(0xFFFFF1DE))
                .clickable { scope.launch { loading = true; loadAll() } }
                .padding(horizontal = 14.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(stringResource(R.string.msg_refresh), fontSize = 13.sp, fontWeight = FontWeight.Bold, color = Color(0xFFD97706))
        }

        if (tab == AdminTab.Restaurants) {
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(Buzz.gap), modifier = Modifier.fillMaxWidth()) {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    placeholder = { Text(stringResource(R.string.msg_search_name_or_email)) },
                    leadingIcon = { FoodBuzzIcon(FoodBuzzIcons.Search, tint = BuzzSecondary, size = 19.dp) },
                    singleLine = true,
                    shape = Buzz.pill,
                    modifier = Modifier.weight(1f).bringFocusedIntoView(),
                )
                Box(
                    modifier = Modifier
                        .clip(Buzz.pill)
                        .background(androidx.compose.ui.graphics.Brush.horizontalGradient(listOf(Color(0xFFFBBF24), Color(0xFFF97316))))
                        .clickable { scope.launch { loadAll() } }
                        .padding(horizontal = 20.dp, vertical = 14.dp),
                ) {
                    Text(stringResource(R.string.search), fontSize = 14.sp, fontWeight = FontWeight.Bold, color = Color.White)
                }
            }
        }

        if (tab == AdminTab.Payments) {
            SegmentedPills(
                labels = listOf(
                    tr(R.string.msg_admin_funding_tab, "Funding"),
                    tr(R.string.msg_admin_claims_tab, "Claims"),
                ),
                selected = paymentsSegment,
                onSelect = { paymentsSegment = it },
            )
            Spacer(Modifier.height(10.dp))
        }

        if (tab == AdminTab.Orders) {
            OutlinedTextField(
                value = ordersSearch,
                onValueChange = { ordersSearch = it },
                placeholder = { Text(tr(R.string.msg_admin_search_orders, "Search code, phone, restaurant…")) },
                leadingIcon = { FoodBuzzIcon(FoodBuzzIcons.Search, tint = BuzzSecondary, size = 19.dp) },
                singleLine = true,
                shape = Buzz.pill,
                modifier = Modifier.fillMaxWidth().bringFocusedIntoView(),
            )
            Spacer(Modifier.height(8.dp))
            val filterDefs = listOf(
                "all" to stringResource(R.string.msg_all_statuses),
                "placed" to "placed".pretty(),
                "preparing" to "preparing".pretty(),
                "on_the_way" to "on_the_way".pretty(),
                "delivered" to "delivered".pretty(),
                "attention" to tr(R.string.msg_admin_attention, "Attention"),
            )
            LazyRow(horizontalArrangement = Arrangement.spacedBy(Buzz.gap)) {
                items(filterDefs, key = { it.first }) { (value, label) ->
                    val isSelected = ordersFilter == value
                    val count = when (value) {
                        "all" -> orders.size
                        "attention" -> orders.count { isAdminAttentionOrder(it) }
                        else -> orders.count { it.status == value }
                    }
                    Box(
                        modifier = Modifier.clip(Buzz.pill)
                            .background(if (isSelected) Maroon else Color.White)
                            .border(1.dp, if (isSelected) Maroon else Color(0xFFE9E0D4), Buzz.pill)
                            .clickable { ordersFilter = value }
                            .padding(horizontal = 14.dp, vertical = 9.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(label, fontSize = 13.sp, fontWeight = FontWeight.Bold, color = if (isSelected) Color.White else BuzzSecondary)
                            if (count > 0) {
                                Spacer(Modifier.width(6.dp))
                                Box(
                                    Modifier.clip(RoundedCornerShape(999.dp)).background(BrandOrange)
                                        .padding(horizontal = 6.dp, vertical = 1.dp),
                                ) {
                                    Text("$count", color = Color.White, fontSize = 10.5.sp, fontWeight = FontWeight.ExtraBold)
                                }
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
        }

        val visibleRestaurants = restaurants
            .filter { if (bizTypeFilter != "all") it.businessType == bizTypeFilter else true }
            .let { list ->
                if (searchQuery.isBlank()) list else list.filter {
                    it.name.contains(searchQuery, ignoreCase = true) ||
                        it.ownerEmail?.contains(searchQuery, ignoreCase = true) == true
                }
            }

        val visibleAdminOrders = orders.filter { order ->
            val statusOk = when (ordersFilter) {
                "all" -> true
                "attention" -> isAdminAttentionOrder(order)
                else -> order.status == ordersFilter
            }
            val q = ordersSearch.trim()
            statusOk && (q.isBlank() ||
                order.orderCode.contains(q, ignoreCase = true) ||
                order.customerPhone?.contains(q) == true ||
                order.restaurantName.contains(q, ignoreCase = true))
        }

        LazyColumn(state = headerListState, modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (tab == AdminTab.Overview) {
                item(key = "admin-overview") {
                    AdminOverviewContent(
                        stats = stats,
                        orders = orders,
                        fundingPending = fundingPendingCount,
                        onOpenOrders = { filter ->
                            ordersFilter = filter
                            tab = AdminTab.Orders
                            bottomTab = 1
                            manageTab = null
                        },
                        onOpenPayments = { segment ->
                            paymentsSegment = segment
                            tab = AdminTab.Payments
                            bottomTab = 2
                            manageTab = null
                        },
                        onOpenRiders = {
                            peopleTab = AdminTab.Riders
                            tab = AdminTab.Riders
                            bottomTab = 3
                            manageTab = null
                        },
                    )
                }
            }
            when (tab) {
                AdminTab.Overview -> Unit
                AdminTab.Reports -> {
                    item(key = "admin-growth") {
                        if (growthFailed) {
                            androidx.compose.material3.TextButton(onClick = { growthRevision++ }) {
                                Text(stringResource(R.string.cod_retry))
                            }
                            return@item
                        }
                        AdminGrowthContent(
                            growth = growth,
                            selectedDays = growthDays,
                            onRangeChange = { growthDays = it },
                            onOpenBusinesses = {
                                peopleTab = AdminTab.Restaurants; tab = AdminTab.Restaurants; bottomTab = 3; manageTab = null
                            },
                            onOpenRiders = {
                                peopleTab = AdminTab.Riders; tab = AdminTab.Riders; bottomTab = 3; manageTab = null
                            },
                            onOpenCustomers = {
                                peopleTab = AdminTab.Customers; tab = AdminTab.Customers; bottomTab = 3; manageTab = null
                            },
                            onOpenCoupons = {
                                manageTab = AdminTab.Coupons; tab = AdminTab.Coupons; bottomTab = 4
                            },
                        )
                    }
                }
                AdminTab.Payments -> {
                    if (paymentsSegment == 0) {
                        item(key = "funding-admin") { AdminPaymentOptions { paymentPage = it } }
                    }
                    if (paymentsSegment == 1 && claims.isEmpty()) {
                        item { Text(stringResource(R.string.msg_no_payments_waiting_for_verification)) }
                    }
                    if (paymentsSegment == 1) items(claims, key = { it.id }) { claim ->
                        Card(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(20.dp), colors = CardDefaults.cardColors(containerColor = Color.White), elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)) {
                            Column(modifier = Modifier.padding(12.dp)) {
                                Text("${formatTaka(claim.amountPoisha)} • ${claim.orderCode} • ${claim.method.uppercase()}", fontWeight = FontWeight.ExtraBold, fontSize = 16.sp)
                                Text(stringResource(R.string.msg_trxid_1_from_2, claim.trxId, claim.senderNumber ?: "—"), fontSize = 13.sp)
                                Text("${claim.customerEmail ?: ""} • ${claim.restaurantName}", fontSize = 13.sp)
                                Text(formatTime(claim.createdAt), fontSize = 12.sp)
                                Row(horizontalArrangement = Arrangement.spacedBy(Buzz.gap)) {
                                    Button(
                                        enabled = busyId != claim.id,
                                        onClick = { act(claim.id) { ApiClient.verifyPaymentClaim(claim.id) } },
                                        colors = ButtonDefaults.buttonColors(containerColor = Maroon, contentColor = Color.White),
                                    ) { Text(stringResource(R.string.msg_verify), fontWeight = FontWeight.Bold) }
                                    OutlinedButton(
                                        enabled = busyId != claim.id,
                                        onClick = { act(claim.id) { ApiClient.rejectPaymentClaim(claim.id) } },
                                        colors = ButtonDefaults.outlinedButtonColors(contentColor = Buzz.error),
                                    ) { Text(stringResource(R.string.reject), fontWeight = FontWeight.Bold) }
                                }
                            }
                        }
                    }
                }
                AdminTab.Orders -> {
                    if (visibleAdminOrders.isEmpty()) {
                        item { Text(stringResource(R.string.msg_no_orders_loaded)) }
                    }
                    items(visibleAdminOrders, key = { it.id }) { order ->
                        Card(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(20.dp), colors = CardDefaults.cardColors(containerColor = Color.White), elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)) {
                            Column(modifier = Modifier.padding(14.dp)) {
                                Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                    Text(order.orderCode, fontWeight = FontWeight.ExtraBold, fontSize = 15.sp)
                                    Spacer(Modifier.width(8.dp))
                                    OrderBadge(order.status)
                                    Spacer(Modifier.width(6.dp))
                                    Box(
                                        Modifier.clip(RoundedCornerShape(999.dp)).background(Color(0xFFFBF3EC))
                                            .border(1.dp, Buzz.outline, RoundedCornerShape(999.dp))
                                            .padding(horizontal = 8.dp, vertical = 3.dp),
                                    ) {
                                        Text(
                                            "${order.deliveryType} • ${order.paymentMethod.uppercase()}",
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = BuzzSecondary,
                                        )
                                    }
                                    Spacer(Modifier.weight(1f))
                                    Box {
                                        IconButton(onClick = { menuOrderId = order.id }) {
                                            FoodBuzzIcon(FoodBuzzIcons.More, tint = BuzzSecondary, size = 20.dp, contentDescription = tr(R.string.msg_order_actions, "Order actions"))
                                        }
                                        DropdownMenu(expanded = menuOrderId == order.id, onDismissRequest = { menuOrderId = null }) {
                                            if (order.deliveryType == "platform" &&
                                                order.status in listOf("accepted", "preparing", "ready")
                                            ) {
                                                DropdownMenuItem(
                                                    text = { Text(if (assignmentPanelId == order.id) tr(R.string.msg_hide_rider_assignment, "Hide rider assignment") else tr(R.string.msg_rider_assignment, "Rider assignment")) },
                                                    onClick = {
                                                        menuOrderId = null
                                                        if (assignmentPanelId == order.id) {
                                                            assignmentPanelId = null
                                                        } else {
                                                            assignmentPanelId = order.id
                                                            reassignTargetId = null
                                                            reassignReason = ""
                                                            loadAssignmentPanel(order.id)
                                                        }
                                                    },
                                                )
                                            }
                                            if (order.deliveryType == "platform" &&
                                                order.status in listOf("accepted", "preparing", "ready") &&
                                                order.riderId == null
                                            ) {
                                                DropdownMenuItem(
                                                    text = { Text(stringResource(R.string.msg_auto_dispatch)) },
                                                    enabled = busyId != order.id,
                                                    onClick = {
                                                        menuOrderId = null
                                                        act(order.id) { ApiClient.autoDispatch(order.id) }
                                                    },
                                                )
                                            }
                                            if (order.status !in listOf("delivered", "cancelled", "rejected")) {
                                                DropdownMenuItem(
                                                    text = { Text(tr(R.string.msg_reset_delivery_code, "Reset delivery code")) },
                                                    enabled = busyId != order.id,
                                                    onClick = {
                                                        menuOrderId = null
                                                        act(order.id) {
                                                            val code = ApiClient.resetAdminDeliveryOtp(order.id)
                                                            resetOtpNotice = tr(
                                                                R.string.msg_new_delivery_code_for_1,
                                                                "New delivery code for %1\$s: %2\$s",
                                                                order.orderCode,
                                                                code,
                                                            )
                                                        }
                                                    },
                                                )
                                            }
                                            if (order.status !in listOf("delivered", "cancelled", "rejected")) {
                                                DropdownMenuItem(
                                                    text = { Text(stringResource(R.string.msg_cancel), color = Buzz.error) },
                                                    enabled = busyId != order.id,
                                                    onClick = {
                                                        menuOrderId = null
                                                        confirmCancelId = order.id
                                                    },
                                                )
                                            }
                                        }
                                    }
                                }
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    "${order.restaurantName} • ${order.customerName ?: ""}",
                                    fontSize = 13.sp,
                                    color = Color(0xFF5C5560),
                                )
                                Row(
                                    Modifier.fillMaxWidth().padding(top = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(formatTime(order.placedAt), fontSize = 12.sp, color = BuzzSecondary)
                                    Spacer(Modifier.weight(1f))
                                    Text(formatTaka(order.totalPoisha), fontSize = 15.sp, fontWeight = FontWeight.ExtraBold)
                                }
                                Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                                    val assigned = order.riderId != null
                                    Box(
                                        Modifier.size(9.dp).clip(CircleShape)
                                            .background(if (assigned) Buzz.success else BrandOrange),
                                    )
                                    Spacer(Modifier.width(7.dp))
                                    Text(
                                        if (assigned) {
                                            tr(R.string.msg_rider_1_703, "Rider: %1\$s", order.riderName ?: "assigned")
                                        } else if (order.deliveryType == "platform") {
                                            tr(R.string.msg_unassigned, "Unassigned")
                                        } else {
                                            order.restaurantRiderName ?: tr(R.string.msg_shop_rider, "Shop rider")
                                        },
                                        fontSize = 12.5.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = if (assigned) Buzz.success else Color(0xFF9A5B00),
                                    )
                                    if (order.deliveryType == "platform" && !assigned) {
                                        Spacer(Modifier.width(8.dp))
                                        Text(
                                            "• " + assignmentStatusLabel(order.assignmentStatus),
                                            fontSize = 12.5.sp,
                                            color = BuzzSecondary,
                                        )
                                    }
                                }
                                if (confirmCancelId == order.id) {
                                    Spacer(Modifier.height(10.dp))
                                    Button(
                                        onClick = {
                                            act(order.id) { ApiClient.cancelAdminOrder(order.id) }
                                            confirmCancelId = null
                                        },
                                        modifier = Modifier.fillMaxWidth(),
                                        colors = ButtonDefaults.buttonColors(containerColor = Buzz.error, contentColor = Color.White),
                                    ) {
                                        Text(tr(R.string.msg_tap_again_to_cancel, "Tap again to cancel"), fontWeight = FontWeight.Bold)
                                    }
                                }
                                if (assignmentPanelId == order.id) {
                                    Spacer(Modifier.height(8.dp))
                                    Box(modifier = Modifier.fillMaxWidth().height(1.dp).background(Color(0xFFEDE6DA)))
                                    Spacer(Modifier.height(8.dp))
                                    val view = assignmentView
                                    if (assignmentLoading) {
                                        Text(stringResource(R.string.msg_loading_rider_assignment), fontSize = 13.sp)
                                    } else if (view != null) {
                                        Text(
                                            stringResource(R.string.msg_rider_assignment_1, assignmentStatusLabel(view.status)),
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 13.5.sp,
                                        )
                                        view.assignedRiderName?.let { Text(stringResource(R.string.msg_assigned_rider_1, it), fontSize = 13.sp) }
                                        view.currentOffer?.let { off ->
                                            Text(
                                                stringResource(R.string.msg_offered_to_1_expires_2, off.riderName ?: tr(R.string.msg_a_rider, "a rider"), formatTime(off.expiresAt)),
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
                                            ) { Text(stringResource(R.string.msg_cancel_pending_offer)) }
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
                                            ) { Text(stringResource(R.string.msg_retry_auto_assignment)) }
                                        }
                                        Spacer(Modifier.height(4.dp))
                                        Text(stringResource(R.string.msg_available_riders), fontWeight = FontWeight.Bold, fontSize = 13.5.sp)
                                        if (availableRiders.isEmpty()) {
                                            Text(stringResource(R.string.msg_no_riders_registered_yet), fontSize = 13.sp)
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
                                                            rider.distanceKm?.let { tr(R.string.msg_1_km, "~%1\$s km", "%.1f".format(it)) },
                                                            tr(R.string.msg_workload_1, "workload %1\$s", rider.workload),
                                                            if (rider.isOnline) "online" else "offline",
                                                            if (rider.hasFreshGps) tr(R.string.msg_gps_fresh, "GPS fresh") else tr(R.string.msg_gps_stale, "GPS stale"),
                                                        ).joinToString(" • "),
                                                        fontSize = 12.sp,
                                                        color = BuzzSecondary,
                                                    )
                                                }
                                                when {
                                                    view.assignedRiderId == rider.id -> Text(
                                                        stringResource(R.string.msg_current_rider),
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
                                                    ) { Text(stringResource(R.string.msg_assign)) }
                                                    reassignTargetId != rider.id -> TextButton(
                                                        enabled = busyId != order.id,
                                                        onClick = { reassignTargetId = rider.id; reassignReason = "" },
                                                    ) { Text(stringResource(R.string.msg_reassign)) }
                                                    else -> TextButton(
                                                        enabled = busyId != order.id,
                                                        onClick = { reassignTargetId = null },
                                                    ) { Text(stringResource(R.string.cancel)) }
                                                }
                                            }
                                            if (reassignTargetId == rider.id && view.assignedRiderId != null && view.assignedRiderId != rider.id) {
                                                OutlinedTextField(
                                                    value = reassignReason,
                                                    onValueChange = { reassignReason = it },
                                                    label = { Text(stringResource(R.string.msg_reason_recorded)) },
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
                                                ) { Text(stringResource(R.string.msg_confirm_reassign)) }
                                            }
                                        }
                                        if (view.history.isNotEmpty()) {
                                            Spacer(Modifier.height(4.dp))
                                            Text(stringResource(R.string.msg_assignment_history), fontWeight = FontWeight.Bold, fontSize = 13.5.sp)
                                            view.history.forEach { h ->
                                                Text(
                                                    "${h.riderName ?: h.riderId} — ${h.status} • ${formatTime(h.offeredAt)}",
                                                    fontSize = 12.5.sp,
                                                    color = BuzzSecondary,
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                AdminTab.BusinessFinance, AdminTab.RiderFinance,
                AdminTab.Riders, AdminTab.Customers, AdminTab.Support, AdminTab.Routing, AdminTab.Intervention -> Unit
                AdminTab.Banners -> {
                    item {
                        Card(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(20.dp), colors = CardDefaults.cardColors(containerColor = Color.White), elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)) {
                            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(Buzz.gap)) {
                                Text(
                                    if (editingBannerId == null) tr(R.string.msg_new_slider_banner, "New slider banner") else tr(R.string.msg_editing_banner, "Editing banner"),
                                    fontWeight = FontWeight.Bold,
                                )
                                OutlinedTextField(value = bTitle, onValueChange = { bTitle = it }, label = { Text(stringResource(R.string.msg_title)) }, singleLine = true, modifier = Modifier.fillMaxWidth().bringFocusedIntoView())
                                OutlinedTextField(value = bSubtitle, onValueChange = { bSubtitle = it }, label = { Text(stringResource(R.string.msg_subtitle)) }, singleLine = true, modifier = Modifier.fillMaxWidth().bringFocusedIntoView())
                                OutlinedTextField(value = bImageUrl, onValueChange = { bImageUrl = it }, label = { Text(stringResource(R.string.msg_photo_url_https)) }, singleLine = true, modifier = Modifier.fillMaxWidth().bringFocusedIntoView())
                                OutlinedTextField(value = bCta, onValueChange = { bCta = it }, label = { Text(stringResource(R.string.msg_button_text_e_g_order_now)) }, singleLine = true, modifier = Modifier.fillMaxWidth().bringFocusedIntoView())
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Buzz.gap)) {
                                    Text(stringResource(R.string.msg_tap_opens), fontSize = 13.sp)
                                    TextButton(onClick = {
                                        val types = listOf("none", "category", "restaurant", "promo")
                                        bTargetType = types[(types.indexOf(bTargetType) + 1).mod(types.size)]
                                    }) { Text(bTargetType.uppercase(), fontWeight = FontWeight.Bold) }
                                    Text(stringResource(R.string.msg_active), fontSize = 13.sp)
                                    TextButton(onClick = { bActive = !bActive }) {
                                        Text(if (bActive) tr(R.string.msg_yes, "Yes") else tr(R.string.msg_no, "No"), fontWeight = FontWeight.Bold, color = if (bActive) Maroon else Color.Gray)
                                    }
                                }
                                if (bTargetType != "none") {
                                    OutlinedTextField(
                                        value = bTargetValue,
                                        onValueChange = { bTargetValue = it },
                                        label = { Text(when (bTargetType) { "category" -> tr(R.string.msg_category_keyword_e_g_biryani_kebab, "Category keyword (e.g. biryani, kebab)"); "restaurant" -> tr(R.string.msg_restaurant_id, "Restaurant ID"); else -> tr(R.string.msg_promo_code, "Promo code") }) },
                                        singleLine = true,
                                        modifier = Modifier.fillMaxWidth().bringFocusedIntoView(),
                                    )
                                }
                                OutlinedTextField(value = bSort, onValueChange = { bSort = it.filter { ch -> ch.isDigit() } }, label = { Text(stringResource(R.string.msg_order_lower_first)) }, singleLine = true, modifier = Modifier.fillMaxWidth().bringFocusedIntoView())
                                Row(horizontalArrangement = Arrangement.spacedBy(Buzz.gap)) {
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
                                    ) { Text(if (editingBannerId == null) tr(R.string.msg_add_banner, "Add banner") else tr(R.string.msg_save_changes, "Save changes")) }
                                    if (editingBannerId != null) {
                                        TextButton(onClick = {
                                            editingBannerId = null
                                            bTitle = ""; bSubtitle = ""; bImageUrl = ""; bCta = ""; bTargetType = "none"; bTargetValue = ""; bSort = "1"; bActive = true
                                        }) { Text(stringResource(R.string.msg_cancel_edit)) }
                                    }
                                }
                                Text(stringResource(R.string.msg_tip_active_banners_appear_in_the_app_homepage_slider), fontSize = 11.5.sp, color = BuzzSecondary)
                            }
                        }
                    }
                    if (banners.isEmpty()) {
                        item { Text(stringResource(R.string.msg_no_banners_yet_add_your_first_one_above)) }
                    }
                    items(banners, key = { it.id }) { banner ->
                        Card(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(20.dp), colors = CardDefaults.cardColors(containerColor = Color.White), elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)) {
                            Column(modifier = Modifier.padding(12.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(banner.title, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                                    Text(
                                        if (banner.isActive) tr(R.string.msg_live, "● Live") else tr(R.string.msg_off_194, "○ Off"),
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = if (banner.isActive) Color(0xFF23845D) else Color.Gray,
                                    )
                                }
                                banner.subtitle?.let { Text(it, fontSize = 13.sp) }
                                Text(
                                    stringResource(R.string.msg_order_1_tap_2, banner.sortOrder, banner.targetType) +
                                        (banner.targetValue?.let { " ($it)" } ?: "") +
                                        (banner.ctaLabel?.let { tr(R.string.msg_button_1, " • button \"%1\$s\"", it) } ?: ""),
                                    fontSize = 12.5.sp,
                                    color = BuzzSecondary,
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(Buzz.gap)) {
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
                                    }) { Text(stringResource(R.string.msg_edit)) }
                                    TextButton(
                                        enabled = busyId != banner.id,
                                        onClick = { act(banner.id) { ApiClient.patchAdminBanner(banner.id, isActive = !banner.isActive) } },
                                    ) { Text(if (banner.isActive) tr(R.string.msg_hide, "Hide") else tr(R.string.msg_show, "Show")) }
                                    TextButton(
                                        enabled = busyId != banner.id,
                                        onClick = {
                                            if (confirmDeleteBannerId == banner.id) {
                                                confirmDeleteBannerId = null
                                                act(banner.id) { ApiClient.deleteAdminBanner(banner.id) }
                                            } else confirmDeleteBannerId = banner.id
                                        },
                                    ) { Text(if (confirmDeleteBannerId == banner.id) tr(R.string.msg_tap_again_to_delete, "Tap again to delete") else tr(R.string.msg_delete, "Delete"), color = Color(0xFFB91C1C)) }
                                }
                            }
                        }
                    }
                }
                AdminTab.Coupons -> {
                    item { PromoBroadcastPanel(promos) }
                    item {
                        Card(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(20.dp), colors = CardDefaults.cardColors(containerColor = Color.White), elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)) {
                            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(Buzz.gap)) {
                                Text(
                                    if (editingPromoId == null) tr(R.string.msg_new_coupon_code, "New coupon code") else tr(R.string.msg_editing_coupon, "Editing coupon"),
                                    fontWeight = FontWeight.Bold,
                                )
                                OutlinedTextField(value = cCode, onValueChange = { cCode = it.uppercase() }, label = { Text(stringResource(R.string.msg_code_e_g_eid50)) }, singleLine = true, modifier = Modifier.fillMaxWidth().bringFocusedIntoView())
                                OutlinedTextField(value = cDesc, onValueChange = { cDesc = it }, label = { Text(stringResource(R.string.msg_description_shown_on_homepage)) }, singleLine = true, modifier = Modifier.fillMaxWidth().bringFocusedIntoView())
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Buzz.gap)) {
                                    Text(stringResource(R.string.msg_type), fontSize = 13.sp)
                                    TextButton(onClick = {
                                        val types = listOf("percent", "flat", "free_delivery")
                                        cType = types[(types.indexOf(cType) + 1).mod(types.size)]
                                    }) { Text(cType.pretty().uppercase(), fontWeight = FontWeight.Bold) }
                                    Text(stringResource(R.string.msg_active), fontSize = 13.sp)
                                    TextButton(onClick = { cActive = !cActive }) {
                                        Text(if (cActive) tr(R.string.msg_yes, "Yes") else tr(R.string.msg_no, "No"), fontWeight = FontWeight.Bold, color = if (cActive) Maroon else Color.Gray)
                                    }
                                }
                                if (cType != "free_delivery") {
                                    OutlinedTextField(
                                        value = cValue,
                                        onValueChange = { cValue = it.filter { ch -> ch.isDigit() } },
                                        label = { Text(if (cType == "percent") tr(R.string.msg_discount_e_g_10, "Discount % * (e.g. 10)") else tr(R.string.msg_discount_e_g_100, "Discount ৳ * (e.g. 100)")) },
                                        singleLine = true,
                                        modifier = Modifier.fillMaxWidth().bringFocusedIntoView(),
                                    )
                                }
                                if (cType == "percent" || cType == "free_delivery") {
                                    OutlinedTextField(
                                        value = cMaxDisc,
                                        onValueChange = { cMaxDisc = it.filter { ch -> ch.isDigit() } },
                                        label = {
                                            Text(
                                                if (cType == "free_delivery") stringResource(R.string.msg_fee_covered_up_to_blank_full_fee)
                                                else stringResource(R.string.msg_max_discount_blank_no_cap),
                                            )
                                        },
                                        singleLine = true,
                                        modifier = Modifier.fillMaxWidth().bringFocusedIntoView(),
                                    )
                                }
                                OutlinedTextField(value = cMinOrder, onValueChange = { cMinOrder = it.filter { ch -> ch.isDigit() } }, label = { Text(stringResource(R.string.msg_minimum_order_blank_0)) }, singleLine = true, modifier = Modifier.fillMaxWidth().bringFocusedIntoView())
                                Row(horizontalArrangement = Arrangement.spacedBy(Buzz.gap)) {
                                    OutlinedTextField(
                                        value = cUsageLimit,
                                        onValueChange = { cUsageLimit = it.filter { ch -> ch.isDigit() } },
                                        label = { Text(stringResource(R.string.msg_max_redemptions)) },
                                        singleLine = true,
                                        modifier = Modifier.weight(1f).bringFocusedIntoView(),
                                    )
                                    OutlinedTextField(
                                        value = cMaxPerCust,
                                        onValueChange = { cMaxPerCust = it.filter { ch -> ch.isDigit() } },
                                        label = { Text(stringResource(R.string.msg_per_customer)) },
                                        singleLine = true,
                                        modifier = Modifier.weight(1f).bringFocusedIntoView(),
                                    )
                                }
                                OutlinedTextField(value = cEnds, onValueChange = { cEnds = it }, label = { Text(stringResource(R.string.msg_expiry_yyyy_mm_dd_blank_no_expiry)) }, singleLine = true, modifier = Modifier.fillMaxWidth().bringFocusedIntoView())
                                Row(horizontalArrangement = Arrangement.spacedBy(Buzz.gap)) {
                                    Button(
                                        enabled = cCode.isNotBlank() && (cType == "free_delivery" || cValue.isNotBlank()) && busyId != "save-coupon",
                                        onClick = {
                                            val raw = cValue.toIntOrNull() ?: 0
                                            val value = when (cType) { "percent" -> raw; "flat" -> raw * 100; else -> 0 }
                                            val maxDisc = cMaxDisc.toIntOrNull()?.let { it * 100 }
                                            val minOrder = (cMinOrder.toIntOrNull() ?: 0) * 100
                                            val usageLimit = cUsageLimit.trim().toIntOrNull()?.takeIf { it > 0 }
                                            val maxPerCust = cMaxPerCust.trim().toIntOrNull()?.takeIf { it > 0 }
                                            val endsAt: Long? = cEnds.trim().takeIf { it.isNotEmpty() }?.let { text ->
                                                runCatching {
                                                    val fmt = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.ENGLISH)
                                                    fmt.timeZone = java.util.TimeZone.getTimeZone("Asia/Dhaka")
                                                    val cal = java.util.Calendar.getInstance(fmt.timeZone)
                                                    cal.time = fmt.parse(text)!!
                                                    cal.set(java.util.Calendar.HOUR_OF_DAY, 23)
                                                    cal.set(java.util.Calendar.MINUTE, 59)
                                                    cal.set(java.util.Calendar.SECOND, 59)
                                                    cal.timeInMillis
                                                }.getOrNull() ?: -1L
                                            }
                                            act("save-coupon") {
                                                if (endsAt == -1L) throw IllegalArgumentException("Expiry date must look like 2027-01-31")
                                                val id = editingPromoId
                                                if (id == null) {
                                                    ApiClient.createAdminPromo(cCode.trim(), cDesc.ifBlank { null }, cType, value, maxDisc, minOrder, cActive, usageLimit, maxPerCust, endsAt)
                                                } else {
                                                    ApiClient.patchAdminPromo(
                                                        id, code = cCode.trim(), description = cDesc, type = cType, value = value,
                                                        maxDiscountPoisha = maxDisc, clearMaxDiscount = maxDisc == null,
                                                        minOrderPoisha = minOrder, isActive = cActive,
                                                        usageLimit = usageLimit, clearUsageLimit = usageLimit == null,
                                                        maxPerCustomer = maxPerCust, clearMaxPerCustomer = maxPerCust == null,
                                                        endsAt = endsAt, clearEndsAt = endsAt == null,
                                                    )
                                                }
                                                editingPromoId = null
                                                cCode = ""; cDesc = ""; cType = "percent"; cValue = ""; cMaxDisc = ""; cMinOrder = ""; cUsageLimit = ""; cMaxPerCust = ""; cEnds = ""; cActive = true
                                            }
                                        },
                                    ) { Text(if (editingPromoId == null) tr(R.string.msg_create_coupon, "Create coupon") else tr(R.string.msg_save_changes, "Save changes")) }
                                    if (editingPromoId != null) {
                                        TextButton(onClick = {
                                            editingPromoId = null
                                            cCode = ""; cDesc = ""; cType = "percent"; cValue = ""; cMaxDisc = ""; cMinOrder = ""; cUsageLimit = ""; cMaxPerCust = ""; cEnds = ""; cActive = true
                                        }) { Text(stringResource(R.string.msg_cancel_edit)) }
                                    }
                                }
                                Text(stringResource(R.string.msg_active_coupons_appear_under_deals_for_you_on_the_app), fontSize = 11.5.sp, color = BuzzSecondary)
                            }
                        }
                    }
                    if (promos.isEmpty()) {
                        item { Text(stringResource(R.string.msg_no_coupons_yet_create_your_first_one_above)) }
                    }
                    items(promos, key = { it.id }) { promo ->
                        val valueText = when (promo.type) {
                            "percent" -> tr(R.string.msg_1_off_197, "%1\$s%% off", promo.value) + (promo.maxDiscountPoisha?.let { tr(R.string.msg_up_to_1_29, " up to %1\$s", formatTaka(it)) } ?: "")
                            "free_delivery" -> promo.maxDiscountPoisha?.let {
                                tr(R.string.msg_free_delivery_up_to, "Free delivery up to %1\$s", formatTaka(it))
                            } ?: tr(R.string.msg_free_delivery_168, "Free delivery")
                            else -> tr(R.string.msg_1_off_754, "%1\$s off", formatTaka(promo.value))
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
                                        if (promo.isActive) tr(R.string.msg_live, "● Live") else tr(R.string.msg_off_194, "○ Off"),
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = if (promo.isActive) Color(0xFF23845D) else Color.Gray,
                                    )
                                }
                                Text(stringResource(R.string.msg_1_min_order_2_used_3x, valueText, formatTaka(promo.minOrderPoisha), promo.usedCount), fontSize = 13.sp)
                                promo.maxPerCustomer?.let {
                                    Text(tr(R.string.msg_up_to_1_per_customer, "Up to %1\$s per customer", it), fontSize = 12.5.sp, color = BuzzSecondary)
                                }
                                promo.description?.let { Text(it, fontSize = 12.5.sp, color = BuzzSecondary) }
                                Row(horizontalArrangement = Arrangement.spacedBy(Buzz.gap)) {
                                    TextButton(onClick = {
                                        editingPromoId = promo.id
                                        cCode = promo.code
                                        cDesc = promo.description.orEmpty()
                                        cType = promo.type
                                        cValue = when (promo.type) { "percent" -> promo.value.toString(); "flat" -> (promo.value / 100).toString(); else -> "" }
                                        cMaxDisc = promo.maxDiscountPoisha?.let { (it / 100).toString() } ?: ""
                                        cMinOrder = if (promo.minOrderPoisha > 0) (promo.minOrderPoisha / 100).toString() else ""
                                        cUsageLimit = promo.usageLimit?.toString() ?: ""
                                        cMaxPerCust = promo.maxPerCustomer?.toString() ?: ""
                                        cEnds = promo.endsAt?.let {
                                            val fmt = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.ENGLISH)
                                            fmt.timeZone = java.util.TimeZone.getTimeZone("Asia/Dhaka")
                                            fmt.format(java.util.Date(it))
                                        } ?: ""
                                        cActive = promo.isActive
                                    }) { Text(stringResource(R.string.msg_edit)) }
                                    TextButton(
                                        enabled = busyId != promo.id,
                                        onClick = { act(promo.id) { ApiClient.patchAdminPromo(promo.id, isActive = !promo.isActive) } },
                                    ) { Text(if (promo.isActive) tr(R.string.msg_disable, "Disable") else tr(R.string.msg_enable, "Enable")) }
                                    TextButton(
                                        enabled = busyId != promo.id,
                                        onClick = {
                                            if (confirmDeletePromoId == promo.id) {
                                                confirmDeletePromoId = null
                                                act(promo.id) { ApiClient.deleteAdminPromo(promo.id) }
                                            } else confirmDeletePromoId = promo.id
                                        },
                                    ) { Text(if (confirmDeletePromoId == promo.id) tr(R.string.msg_tap_again_to_delete, "Tap again to delete") else tr(R.string.msg_delete, "Delete"), color = Color(0xFFB91C1C)) }
                                }
                            }
                        }
                    }
                }
                AdminTab.Merchandising -> {
                    item {
                        Card(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(20.dp), colors = CardDefaults.cardColors(containerColor = Color.White), elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)) {
                            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(Buzz.gap)) {
                                Text(stringResource(R.string.msg_new_homepage_placement), fontWeight = FontWeight.Bold)
                                Text(stringResource(R.string.msg_platform_wide_curation_for_the_customer_homepage_res), fontSize = 12.5.sp, color = BuzzSecondary, lineHeight = 17.sp)
                                LazyRow(horizontalArrangement = Arrangement.spacedBy(Buzz.gap)) {
                                    items(
                                        listOf(
                                            "featured_products" to tr(R.string.msg_featured_products, "Featured products"),
                                            "popular_restaurants" to tr(R.string.msg_popular, "Popular"),
                                            "try_something_new" to tr(R.string.msg_try_new, "Try new"),
                                            "fast_delivery" to tr(R.string.msg_fast_delivery, "Fast delivery"),
                                            "late_night" to tr(R.string.msg_late_night, "Late night"),
                                        ),
                                        key = { it.first },
                                    ) { (key, label) ->
                                        val selected = merchSection == key
                                        Box(
                                            modifier = Modifier
                                                .clip(Buzz.pill)
                                                .background(if (selected) Maroon else Color.White)
                                                .border(1.dp, if (selected) Maroon else Color(0xFFE9E0D4), Buzz.pill)
                                                .clickable {
                                                    merchSection = key
                                                    merchSelectedItemId = null
                                                    merchSelectedItemName = ""
                                                }
                                                .padding(horizontal = 12.dp, vertical = 8.dp),
                                        ) {
                                            Text(label, fontSize = 12.5.sp, fontWeight = FontWeight.Bold, color = if (selected) Color.White else BuzzSecondary)
                                        }
                                    }
                                }
                                OutlinedTextField(
                                    value = merchRestaurantQuery,
                                    onValueChange = { merchRestaurantQuery = it },
                                    label = { Text(stringResource(R.string.msg_search_restaurant)) },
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
                                                .background(if (merchSelectedRestaurantId == r.id) Buzz.rose else Color.White)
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
                                                color = if (merchSelectedRestaurantId == r.id) Maroon else BuzzInk,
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
                                        label = { Text(stringResource(R.string.msg_search_menu_item_in_selected_restaurant)) },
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
                                                    .background(if (merchSelectedItemId == opt.id) Buzz.rose else Color.White)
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
                                                    color = if (merchSelectedItemId == opt.id) Maroon else BuzzInk,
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
                                    label = { Text(stringResource(R.string.msg_display_order)) },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth().bringFocusedIntoView(),
                                )
                                FoodBuzzPrimaryButton(
                                    text = tr(R.string.msg_add_placement, "Add placement"),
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
                        item { Text(stringResource(R.string.msg_no_placements_yet_add_one_above_homepage_sections_al), color = BuzzSecondary) }
                    }
                    items(merchPlacements, key = { it.id }) { placement ->
                        Card(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(20.dp), colors = CardDefaults.cardColors(containerColor = Color.White), elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)) {
                            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(Buzz.tight)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Box(
                                        modifier = Modifier
                                            .clip(Buzz.pill)
                                            .background(Buzz.rose)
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
                                Text(stringResource(R.string.msg_display_order_1, placement.sortOrder), fontSize = 12.5.sp, color = BuzzSecondary)
                                TextButton(
                                    enabled = busyId == null,
                                    onClick = { act(placement.id) { ApiClient.deleteMerchPlacement(placement.id) } },
                                ) { Text(stringResource(R.string.delete), color = Color(0xFFB91C1C)) }
                            }
                        }
                    }
                    item {
                        Card(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(20.dp), colors = CardDefaults.cardColors(containerColor = Color.White), elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)) {
                            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(Buzz.gap)) {
                                Text(stringResource(R.string.msg_new_time_based_collection), fontWeight = FontWeight.Bold)
                                Text(stringResource(R.string.msg_asia_dhaka_schedule_empty_days_every_day_overnight_w), fontSize = 12.5.sp, color = BuzzSecondary, lineHeight = 17.sp)
                                OutlinedTextField(value = collTitle, onValueChange = { collTitle = it }, label = { Text(stringResource(R.string.msg_title)) }, singleLine = true, modifier = Modifier.fillMaxWidth().bringFocusedIntoView())
                                OutlinedTextField(value = collDesc, onValueChange = { collDesc = it }, label = { Text(stringResource(R.string.msg_description)) }, singleLine = true, modifier = Modifier.fillMaxWidth().bringFocusedIntoView())
                                Row(horizontalArrangement = Arrangement.spacedBy(Buzz.gap)) {
                                    OutlinedTextField(value = collStart, onValueChange = { collStart = it }, label = { Text(stringResource(R.string.msg_start_hh_mm)) }, singleLine = true, modifier = Modifier.weight(1f).bringFocusedIntoView())
                                    OutlinedTextField(value = collEnd, onValueChange = { collEnd = it }, label = { Text(stringResource(R.string.msg_end_hh_mm)) }, singleLine = true, modifier = Modifier.weight(1f).bringFocusedIntoView())
                                }
                                Text(stringResource(R.string.msg_days_of_week), fontSize = 12.5.sp, fontWeight = FontWeight.Bold, color = MaroonDark)
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    for ((day, label) in listOf(1 to tr(R.string.msg_mon, "Mon"), 2 to tr(R.string.msg_tue, "Tue"), 3 to tr(R.string.msg_wed, "Wed"), 4 to tr(R.string.msg_thu, "Thu"), 5 to tr(R.string.msg_fri, "Fri"), 6 to tr(R.string.msg_sat, "Sat"), 0 to tr(R.string.msg_sun, "Sun"))) {
                                        val selected = day in collDays
                                        Box(
                                            modifier = Modifier
                                                .clip(Buzz.pill)
                                                .background(if (selected) Maroon else Color.White)
                                                .border(1.dp, if (selected) Maroon else Color(0xFFE9E0D4), Buzz.pill)
                                                .clickable { collDays = if (selected) collDays - day else collDays + day }
                                                .padding(horizontal = 9.dp, vertical = 7.dp),
                                        ) {
                                            Text(label, fontSize = 12.sp, fontWeight = FontWeight.Bold, color = if (selected) Color.White else BuzzSecondary)
                                        }
                                    }
                                }
                                Text(stringResource(R.string.msg_cuisines_global_categories), fontSize = 12.5.sp, fontWeight = FontWeight.Bold, color = MaroonDark)
                                LazyRow(horizontalArrangement = Arrangement.spacedBy(Buzz.gap)) {
                                    items(adminCategories.filter { it.isActive }, key = { it.id }) { gcat ->
                                        val selected = gcat.id in collCuisineIds
                                        Box(
                                            modifier = Modifier
                                                .clip(Buzz.pill)
                                                .background(if (selected) Maroon else Color.White)
                                                .border(1.dp, if (selected) Maroon else Color(0xFFE9E0D4), Buzz.pill)
                                                .clickable { collCuisineIds = if (selected) collCuisineIds - gcat.id else collCuisineIds + gcat.id }
                                                .padding(horizontal = 12.dp, vertical = 8.dp),
                                        ) {
                                            Text(gcat.name, fontSize = 12.5.sp, fontWeight = FontWeight.Bold, color = if (selected) Color.White else BuzzSecondary)
                                        }
                                    }
                                }
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    if (collBannerId != null) {
                                        AsyncImage(
                                            model = ApiClient.absoluteImageUrl("/v1/partner/images/$collBannerId"),
                                            contentDescription = tr(R.string.msg_collection_banner, "Collection banner"),
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier.size(88.dp, 52.dp).clip(RoundedCornerShape(12.dp)),
                                        )
                                        Spacer(Modifier.width(10.dp))
                                    }
                                    FoodBuzzImagePicker(
                                        onImage = { bytes, mime ->
                                            scope.launch { runCatching { collBannerId = ApiClient.uploadAdminImageId(bytes, mime) } }
                                        },
                                        galleryLabel = tr(R.string.msg_banner, "Banner"),
                                        cameraLabel = tr(R.string.msg_camera, "Camera"),
                                    )
                                }
                                if (collBannerId != null) {
                                    Text(
                                        stringResource(R.string.msg_remove_banner),
                                        fontSize = 12.5.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = Color(0xFFB91C1C),
                                        modifier = Modifier.clickable { collBannerId = null },
                                    )
                                }
                                OutlinedTextField(value = collOrder, onValueChange = { collOrder = it.filter { ch -> ch.isDigit() } }, label = { Text(stringResource(R.string.msg_display_order)) }, singleLine = true, modifier = Modifier.fillMaxWidth().bringFocusedIntoView())
                                FoodBuzzPrimaryButton(
                                    text = tr(R.string.msg_create_collection, "Create collection"),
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
                        BuzzCard(
                            modifier = Modifier.fillMaxWidth().clickable { pinCollectionId = coll.id },
                            shape = RoundedCornerShape(20.dp),
                        ) {
                            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(Buzz.tight)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    if (!coll.bannerUrl.isNullOrBlank()) {
                                        AsyncImage(
                                            model = ApiClient.absoluteImageUrl(coll.bannerUrl),
                                            contentDescription = tr(R.string.msg_banner_preview, "Banner preview"),
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier.size(64.dp, 40.dp).clip(RoundedCornerShape(10.dp)),
                                        )
                                        Spacer(Modifier.width(10.dp))
                                    }
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(coll.title, fontWeight = FontWeight.Bold, fontSize = 14.5.sp, color = if (isPinTarget) Maroon else BuzzInk)
                                        Text(
                                            stringResource(R.string.msg_1_2_3_4_pins, coll.startTime, coll.endTime, collDaysText(coll.daysOfWeek), coll.itemCount),
                                            fontSize = 12.5.sp,
                                            color = BuzzSecondary,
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
                                coll.description?.let { Text(it, fontSize = 12.5.sp, color = BuzzSecondary) }
                                Row(horizontalArrangement = Arrangement.spacedBy(Buzz.gap)) {
                                    Text(if (isPinTarget) tr(R.string.msg_selected_for_pinning, "Selected for pinning") else tr(R.string.msg_tap_to_pin_items, "Tap to pin items"), fontSize = 12.5.sp, fontWeight = FontWeight.Bold, color = Maroon)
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
                                    ) { Text(if (confirmDeleteCollectionId == coll.id) tr(R.string.msg_tap_again_to_delete, "Tap again to delete") else tr(R.string.msg_delete, "Delete"), color = Color(0xFFB91C1C)) }
                                }
                            }
                        }
                    }
                    if (pinCollectionId != null) {
                        item {
                            Card(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(20.dp), colors = CardDefaults.cardColors(containerColor = Color.White), elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)) {
                                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(Buzz.gap)) {
                                    Text(stringResource(R.string.msg_pins_for_1, merchCollections.firstOrNull { it.id == pinCollectionId }?.title ?: "collection"), fontWeight = FontWeight.Bold)
                                    Row(horizontalArrangement = Arrangement.spacedBy(Buzz.gap)) {
                                        for ((value, label) in listOf("restaurant" to tr(R.string.msg_restaurant, "Restaurant"), "product" to tr(R.string.msg_product, "Product"))) {
                                            val selected = pinType == value
                                            Box(
                                                modifier = Modifier
                                                    .clip(Buzz.pill)
                                                    .background(if (selected) Maroon else Color.White)
                                                    .border(1.dp, if (selected) Maroon else Color(0xFFE9E0D4), Buzz.pill)
                                                    .clickable { pinType = value }
                                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                                            ) {
                                                Text(label, fontSize = 12.5.sp, fontWeight = FontWeight.Bold, color = if (selected) Color.White else BuzzSecondary)
                                            }
                                        }
                                    }
                                    OutlinedTextField(value = pinRestaurantQuery, onValueChange = { pinRestaurantQuery = it }, label = { Text(stringResource(R.string.msg_search_restaurant)) }, singleLine = true, modifier = Modifier.fillMaxWidth().bringFocusedIntoView())
                                    restaurants
                                        .filter { pinRestaurantQuery.isBlank() || it.name.contains(pinRestaurantQuery, ignoreCase = true) }
                                        .take(6)
                                        .forEach { r ->
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .clip(RoundedCornerShape(12.dp))
                                                    .background(if (pinRestaurantId == r.id) Buzz.rose else Color.White)
                                                    .clickable {
                                                        pinRestaurantId = r.id
                                                        pinRestaurantName = r.name
                                                        pinItemId = null
                                                        pinItemName = ""
                                                    }
                                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                                            ) {
                                                Text(r.name, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = if (pinRestaurantId == r.id) Maroon else BuzzInk, modifier = Modifier.weight(1f), maxLines = 1)
                                                if (pinRestaurantId == r.id) {
                                                    FoodBuzzIcon(FoodBuzzIcons.Check, tint = Maroon, size = 16.dp)
                                                }
                                            }
                                        }
                                    if (pinType == "product") {
                                        OutlinedTextField(value = pinItemQuery, onValueChange = { pinItemQuery = it }, label = { Text(stringResource(R.string.msg_search_menu_item)) }, singleLine = true, modifier = Modifier.fillMaxWidth().bringFocusedIntoView())
                                        pinItems.take(6).forEach { opt ->
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .clip(RoundedCornerShape(12.dp))
                                                    .background(if (pinItemId == opt.id) Buzz.rose else Color.White)
                                                    .clickable {
                                                        pinItemId = opt.id
                                                        pinItemName = opt.name
                                                    }
                                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                                            ) {
                                                Text("${opt.name} • ${formatTaka(opt.pricePoisha)}", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = if (pinItemId == opt.id) Maroon else BuzzInk, modifier = Modifier.weight(1f), maxLines = 1)
                                                if (pinItemId == opt.id) {
                                                    FoodBuzzIcon(FoodBuzzIcons.Check, tint = Maroon, size = 16.dp)
                                                }
                                            }
                                        }
                                    }
                                    OutlinedTextField(value = pinSort, onValueChange = { pinSort = it.filter { ch -> ch.isDigit() } }, label = { Text(stringResource(R.string.msg_display_order)) }, singleLine = true, modifier = Modifier.fillMaxWidth().bringFocusedIntoView())
                                    FoodBuzzPrimaryButton(
                                        text = tr(R.string.msg_add_pin, "Add pin"),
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
                                            if (pin.menuItemId != null) tr(R.string.msg_product_1, "Product • %1\$s", pin.restaurantName ?: "") else tr(R.string.msg_restaurant, "Restaurant"),
                                            fontSize = 12.sp,
                                            color = BuzzSecondary,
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
                                    ) { Text(stringResource(R.string.delete), color = Color(0xFFB91C1C)) }
                                }
                            }
                        }
                    }
                }
                AdminTab.Categories -> {
                    item {
                        Card(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(20.dp), colors = CardDefaults.cardColors(containerColor = Color.White), elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)) {
                            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(Buzz.gap)) {
                                Text(if (editCategoryId == null) tr(R.string.msg_new_global_category, "New global category") else tr(R.string.msg_edit_global_category, "Edit global category"), fontWeight = FontWeight.Bold)
                                Text(stringResource(R.string.msg_one_shared_definition_for_every_restaurant_renaming), fontSize = 12.5.sp, color = BuzzSecondary, lineHeight = 17.sp)
                                OutlinedTextField(value = catName, onValueChange = { catName = it }, label = { Text(stringResource(R.string.msg_name)) }, singleLine = true, modifier = Modifier.fillMaxWidth().bringFocusedIntoView())
                                OutlinedTextField(value = catDesc, onValueChange = { catDesc = it }, label = { Text(stringResource(R.string.msg_description)) }, singleLine = true, modifier = Modifier.fillMaxWidth().bringFocusedIntoView())
                                OutlinedTextField(value = catSort, onValueChange = { catSort = it.filter { ch -> ch.isDigit() } }, label = { Text(stringResource(R.string.msg_display_order)) }, singleLine = true, modifier = Modifier.fillMaxWidth().bringFocusedIntoView())
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    if (catImageId != null) {
                                        AsyncImage(
                                            model = ApiClient.absoluteImageUrl("/v1/partner/images/$catImageId"),
                                            contentDescription = tr(R.string.msg_category_image, "Category image"),
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier.size(64.dp, 48.dp).clip(RoundedCornerShape(12.dp)),
                                        )
                                        Spacer(Modifier.width(10.dp))
                                    }
                                    FoodBuzzImagePicker(
                                        onImage = { bytes, mime ->
                                            scope.launch { runCatching { catImageId = ApiClient.uploadAdminImageId(bytes, mime) } }
                                        },
                                        galleryLabel = tr(R.string.msg_image, "Image"),
                                        cameraLabel = tr(R.string.msg_camera, "Camera"),
                                    )
                                }
                                if (catImageId != null) {
                                    Text(
                                        stringResource(R.string.msg_remove_image),
                                        fontSize = 12.5.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = Color(0xFFB91C1C),
                                        modifier = Modifier.clickable { catImageId = null; catImageCleared = true },
                                    )
                                }
                                FoodBuzzPrimaryButton(
                                    text = if (editCategoryId == null) tr(R.string.msg_create_category, "Create category") else tr(R.string.msg_save_changes, "Save changes"),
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
                                    }) { Text(stringResource(R.string.msg_cancel_edit), color = BuzzSecondary) }
                                }
                            }
                        }
                    }
                    if (adminCategories.isEmpty()) {
                        item { Text(stringResource(R.string.msg_no_global_categories_yet), color = BuzzSecondary) }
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
                                    Text(gcat.name, fontWeight = FontWeight.Bold, fontSize = 14.sp, color = if (editCategoryId == gcat.id) Maroon else BuzzInk)
                                    Text(stringResource(R.string.msg_order_1_2_tap_to_edit, gcat.sortOrder, if (gcat.isActive) tr(R.string.msg_active_70, "Active") else tr(R.string.msg_inactive, "Inactive")), fontSize = 12.5.sp, color = BuzzSecondary)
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
                        BuzzCard(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(20.dp),
                        ) {
                            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                Text(stringResource(R.string.msg_home_announcement), fontSize = 16.sp, fontWeight = FontWeight.ExtraBold, color = MaroonDark)
                                Text(
                                    stringResource(R.string.msg_homepage_banner_in_the_installed_app_message_backgro),
                                    fontSize = 12.sp,
                                    color = BuzzSecondary,
                                    lineHeight = 16.sp,
                                )
                                if (annPublishedVersion > 0) {
                                    Text(stringResource(R.string.msg_published_config_v_1, annPublishedVersion), fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = Maroon)
                                }
                                annError?.let { err ->
                                    Text(err, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = Buzz.error)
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
                                    Text(stringResource(R.string.msg_visible_on_homepage), fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, color = BuzzInk)
                                }
                                OutlinedTextField(
                                    value = annMessage,
                                    onValueChange = { if (it.length <= 200) annMessage = it },
                                    label = { Text(stringResource(R.string.msg_message_1_200, annMessage.length)) },
                                    placeholder = { Text(stringResource(R.string.msg_welcome_to_foodbuzz)) },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth().bringFocusedIntoView(),
                                )
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Buzz.gap)) {
                                    Box(
                                        modifier = Modifier
                                            .size(36.dp)
                                            .clip(RoundedCornerShape(10.dp))
                                            .background(themeColor(annBgColor, Maroon))
                                            .border(1.dp, Color(0xFFE9E0D4), RoundedCornerShape(10.dp)),
                                    )
                                    OutlinedTextField(
                                        value = annBgColor,
                                        onValueChange = { annBgColor = it },
                                        label = { Text(stringResource(R.string.msg_background_rrggbb)) },
                                        singleLine = true,
                                        modifier = Modifier.weight(1f).bringFocusedIntoView(),
                                    )
                                }
                                OutlinedTextField(
                                    value = annTextColor,
                                    onValueChange = { annTextColor = it },
                                    label = { Text(stringResource(R.string.msg_text_color_rrggbb_next_app_release)) },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth().bringFocusedIntoView(),
                                )
                                OutlinedTextField(
                                    value = annIconBgColor,
                                    onValueChange = { annIconBgColor = it },
                                    label = { Text(stringResource(R.string.msg_icon_background_rrggbb_next_app_release)) },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth().bringFocusedIntoView(),
                                )
                                Text(stringResource(R.string.msg_icon_next_app_release_installed_app_shows_uploaded_i), fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = BuzzSecondary)
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    listOf("bell", "star", "tag", "gift", "clock", "percent").forEach { iconName ->
                                        val selectedIcon = annIcon == iconName
                                        Box(
                                            modifier = Modifier
                                                .clip(Buzz.pill)
                                                .background(if (selectedIcon) Maroon else Color.White)
                                                .border(1.dp, if (selectedIcon) Maroon else Color(0xFFE9E0D4), Buzz.pill)
                                                .clickable { annIcon = iconName }
                                                .padding(horizontal = 10.dp, vertical = 7.dp),
                                        ) {
                                            Text(
                                                iconName.replaceFirstChar { it.uppercase() },
                                                fontSize = 12.sp,
                                                fontWeight = FontWeight.Bold,
                                                color = if (selectedIcon) Color.White else BuzzSecondary,
                                            )
                                        }
                                    }
                                }
                                Text(stringResource(R.string.msg_icon_image_optional_replaces_bell_in_installed_app), fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = BuzzSecondary)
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
                                    galleryLabel = tr(R.string.msg_upload_icon_image, "Upload icon image"),
                                    cameraLabel = tr(R.string.msg_camera, "Camera"),
                                )
                                OutlinedTextField(
                                    value = annImageUrl,
                                    onValueChange = { annImageUrl = it },
                                    label = { Text(stringResource(R.string.msg_icon_image_url_blank_bell)) },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth().bringFocusedIntoView(),
                                )
                                OutlinedTextField(
                                    value = annStartText,
                                    onValueChange = { annStartText = it },
                                    label = { Text(stringResource(R.string.msg_start_yyyy_mm_dd_hh_mm_asia_dhaka_optional)) },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth().bringFocusedIntoView(),
                                )
                                OutlinedTextField(
                                    value = annEndText,
                                    onValueChange = { annEndText = it },
                                    label = { Text(stringResource(R.string.msg_expiry_yyyy_mm_dd_hh_mm_asia_dhaka_optional)) },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth().bringFocusedIntoView(),
                                )
                                Text(stringResource(R.string.msg_preview_exact_customer_component), fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = BuzzSecondary)
                                AnnouncementBanner(
                                    announcement = com.foodbuzz.data.RemoteAnnouncement(
                                        visible = annEnabled,
                                        message = annMessage.ifBlank { tr(R.string.msg_announcement_preview, "Announcement preview") },
                                        imageUrl = annImageUrl.ifBlank { null },
                                    ),
                                    colorHex = annBgColor.ifBlank { "#780020" },
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(Buzz.gap)) {
                                    TextButton(
                                        onClick = {
                                            scope.launch {
                                                runCatching {
                                                    val rc = ApiClient.fetchAdminRemoteConfig()
                                                    annPublishedVersion = rc.optJSONObject("current")?.optInt("version") ?: 0
                                                    applyAnnConfig(rc.optJSONObject("current")?.optJSONObject("config"))
                                                    annError = null
                                                }.onFailure { annError = it.message ?: tr(R.string.msg_couldn_t_restore_published_announcement, "Couldn't restore published announcement") }
                                            }
                                        },
                                    ) { Text(stringResource(R.string.msg_restore_published), fontSize = 12.5.sp, fontWeight = FontWeight.Bold, color = Maroon) }
                                    TextButton(
                                        enabled = busyId == null,
                                        onClick = {
                                            act("ann-save") {
                                                val cfg = buildAnnConfig() ?: throw IllegalStateException(annError ?: tr(R.string.msg_invalid_announcement, "Invalid announcement"))
                                                ApiClient.saveAdminConfigDraft(cfg, "home announcement (android admin)")
                                            }
                                        },
                                    ) { Text(stringResource(R.string.msg_save_draft), fontSize = 12.5.sp, fontWeight = FontWeight.Bold, color = Maroon) }
                                    TextButton(
                                        enabled = busyId == null,
                                        onClick = { showAnnPublishConfirm = true },
                                    ) { Text(stringResource(R.string.msg_publish), fontSize = 12.5.sp, fontWeight = FontWeight.ExtraBold, color = Maroon) }
                                }
                                Text(
                                    stringResource(R.string.msg_publishing_applies_the_whole_configuration_draft_unp),
                                    fontSize = 11.5.sp,
                                    color = Color(0xFF9A909D),
                                )
                            }
                        }
                    if (showAnnPublishConfirm) {
                        AlertDialog(
                            onDismissRequest = { showAnnPublishConfirm = false },
                            title = { Text(stringResource(R.string.msg_publish_announcement)) },
                            text = { Text(stringResource(R.string.msg_the_current_draft_including_this_announcement_goes_l)) },
                            confirmButton = {
                                TextButton(onClick = {
                                    showAnnPublishConfirm = false
                                    act("ann-publish") {
                                        val cfg = buildAnnConfig() ?: throw IllegalStateException(annError ?: tr(R.string.msg_invalid_announcement, "Invalid announcement"))
                                        ApiClient.saveAdminConfigDraft(cfg, "home announcement (android admin)")
                                        ApiClient.publishAdminConfig()
                                    }
                                }) { Text(stringResource(R.string.msg_publish), fontWeight = FontWeight.ExtraBold, color = Maroon) }
                            },
                            dismissButton = {
                                TextButton(onClick = { showAnnPublishConfirm = false }) { Text(stringResource(R.string.cancel)) }
                            },
                        )
                    }
                    }
                    item { DeliveryPricingCard() }
                }
                AdminTab.Reviews -> {
                    if (adminReviews.isEmpty()) {
                        item { Text(stringResource(R.string.msg_no_reviews_to_moderate), color = BuzzSecondary) }
                    }
                    items(adminReviews, key = { it.id }) { review ->
                        BuzzCard(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(20.dp),
                        ) {
                            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(review.restaurantName, fontWeight = FontWeight.Bold, fontSize = 14.sp, modifier = Modifier.weight(1f), maxLines = 1)
                                    if (review.isHidden) {
                                        Box(
                                            modifier = Modifier
                                                .clip(Buzz.pill)
                                                .background(Buzz.rose)
                                                .padding(horizontal = 8.dp, vertical = 3.dp),
                                        ) {
                                            Text(stringResource(R.string.msg_hidden), fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Buzz.error)
                                        }
                                    }
                                }
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    ReviewStars(review.rating, size = 13.dp)
                                    Spacer(Modifier.width(8.dp))
                                    Text("${review.customerName} • ${formatTime(review.createdAt)}", fontSize = 12.sp, color = BuzzSecondary)
                                }
                                review.comment?.takeIf { it.isNotBlank() }?.let {
                                    Text(it, fontSize = 13.sp, color = BuzzInk, lineHeight = 18.sp)
                                }
                                review.moderationReason?.takeIf { it.isNotBlank() }?.let {
                                    Text(stringResource(R.string.msg_reason_1, it), fontSize = 12.sp, color = Buzz.error)
                                }
                                if (moderationForId == review.id) {
                                    OutlinedTextField(
                                        value = moderationReason,
                                        onValueChange = { moderationReason = it },
                                        label = { Text(stringResource(R.string.msg_moderation_reason)) },
                                        singleLine = true,
                                        modifier = Modifier.fillMaxWidth().bringFocusedIntoView(),
                                    )
                                    Row(horizontalArrangement = Arrangement.spacedBy(Buzz.gap)) {
                                        TextButton(onClick = { moderationForId = null; moderationReason = "" }) {
                                            Text(stringResource(R.string.cancel), color = BuzzSecondary)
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
                                        ) { Text(stringResource(R.string.msg_confirm_hide), fontWeight = FontWeight.Bold, color = Buzz.error) }
                                    }
                                } else {
                                    Row(horizontalArrangement = Arrangement.spacedBy(Buzz.tight)) {
                                        if (review.isHidden) {
                                            TextButton(
                                                enabled = busyId == null,
                                                onClick = { act(review.id) { ApiClient.patchAdminReview(review.id, isHidden = false, reason = null) } },
                                            ) { Text(stringResource(R.string.msg_restore), fontWeight = FontWeight.Bold, color = Color(0xFF15803D)) }
                                        } else {
                                            TextButton(
                                                enabled = busyId == null,
                                                onClick = { moderationForId = review.id; moderationReason = "" },
                                            ) { Text(stringResource(R.string.msg_hide), fontWeight = FontWeight.Bold, color = Buzz.error) }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                AdminTab.Restaurants -> {
                    item {
                            Row(horizontalArrangement = Arrangement.spacedBy(Buzz.gap)) {
                                listOf("all" to tr(R.string.msg_all, "All"), "restaurant" to tr(R.string.msg_restaurants, "Restaurants"), "grocery" to tr(R.string.msg_grocery, "Grocery")).forEach { (value, label) ->
                                    val selectedFilter = bizTypeFilter == value
                                    Box(
                                        modifier = Modifier
                                            .clip(Buzz.pill)
                                            .background(if (selectedFilter) Maroon else Color.White)
                                            .border(1.dp, if (selectedFilter) Maroon else Color(0xFFE9E0D4), Buzz.pill)
                                            .clickable { bizTypeFilter = value }
                                            .padding(horizontal = 12.dp, vertical = 8.dp),
                                    ) {
                                        Text(
                                            label,
                                            fontSize = 12.5.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = if (selectedFilter) Color.White else BuzzSecondary,
                                        )
                                    }
                                }
                            }
                        }
                    if (restaurants.isEmpty()) {
                        item { Text(stringResource(R.string.msg_no_restaurants_loaded)) }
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
                                        Box(
                                                modifier = Modifier.padding(end = 6.dp).clip(Buzz.pill).background(Color(0xFFFFF1DE)).padding(horizontal = 8.dp, vertical = 3.dp),
                                            ) {
                                                Text(
                                                    if (restaurant.businessType == "grocery") tr(R.string.msg_grocery, "Grocery") else tr(R.string.msg_restaurant, "Restaurant"),
                                                    fontSize = 11.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    color = Color(0xFFB45309),
                                                )
                                            }
                                        Box(
                                            modifier = Modifier.clip(Buzz.pill).background(if (isOpen) Color(0xFFD9F5E3) else Color(0xFFFDE3E5)).padding(horizontal = 9.dp, vertical = 3.dp),
                                        ) {
                                            Text(
                                                if (isOpen) tr(R.string.msg_open, "Open") else tr(R.string.msg_closed, "Closed"),
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.Bold,
                                                color = if (isOpen) Color(0xFF15803D) else Buzz.error,
                                            )
                                        }
                                    }
                                    Text(
                                        stringResource(R.string.msg_1_commission_2, restaurant.deliveryMode, restaurant.commissionPercent),
                                        fontSize = 12.5.sp,
                                        color = BuzzSecondary,
                                    )
                                    Text(
                                        stringResource(R.string.msg_owner_1, restaurant.ownerEmail ?: "—"),
                                        fontSize = 12.5.sp,
                                        color = BuzzSecondary,
                                    )
                                    var nameDraft by remember(restaurant.id) { mutableStateOf(restaurant.name) }
                                    Spacer(Modifier.height(8.dp))
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        OutlinedTextField(
                                            value = nameDraft,
                                            onValueChange = { nameDraft = it },
                                            label = { Text(stringResource(R.string.msg_restaurant_name)) },
                                            singleLine = true,
                                            modifier = Modifier.weight(1f).bringFocusedIntoView(),
                                        )
                                        Spacer(Modifier.width(8.dp))
                                        TextButton(
                                            enabled = busyId == null && nameDraft.isNotBlank() && nameDraft.trim() != restaurant.name,
                                            onClick = { act(restaurant.id) { ApiClient.patchAdminRestaurantName(restaurant.id, nameDraft.trim()) } },
                                        ) { Text(stringResource(R.string.msg_save_name), fontWeight = FontWeight.Bold, color = Maroon) }
                                    }
                                    Spacer(Modifier.height(6.dp))
                                    Row(
                                        modifier = Modifier
                                            .clip(Buzz.pill)
                                            .background(if (restaurant.isOpen) Buzz.rose else Color(0xFFE3F7EC))
                                            .clickable(enabled = busyId != restaurant.id) {
                                                act(restaurant.id) { ApiClient.patchAdminRestaurant(restaurant.id, !restaurant.isOpen) }
                                            }
                                            .padding(horizontal = 12.dp, vertical = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Text(
                                            if (restaurant.isOpen) tr(R.string.msg_close_restaurant, "⏻ Close restaurant") else tr(R.string.msg_open_restaurant, "○ Open restaurant"),
                                            fontSize = 12.5.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = if (restaurant.isOpen) Color(0xFFDC2626) else Color(0xFF15803D),
                                        )
                                    }
                                    Spacer(Modifier.height(8.dp))
                                        Row(horizontalArrangement = Arrangement.spacedBy(Buzz.gap)) {
                                            TextButton(
                                                enabled = busyId == null,
                                                onClick = {
                                                    val nextType = if (restaurant.businessType == "grocery") "restaurant" else "grocery"
                                                    act(restaurant.id) { ApiClient.patchAdminBusinessType(restaurant.id, nextType) }
                                                },
                                            ) {
                                                Text(
                                                    if (restaurant.businessType == "grocery") tr(R.string.msg_change_to_restaurant, "Change to Restaurant") else tr(R.string.msg_change_to_grocery, "Change to Grocery"),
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
                                                        }.onFailure { error = it.message ?: tr(R.string.msg_couldn_t_load_deletion_details, "Couldn't load deletion details") }
                                                    }
                                                },
                                            ) {
                                                Text(stringResource(R.string.msg_delete_833), fontSize = 12.5.sp, fontWeight = FontWeight.Bold, color = Buzz.error)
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
                title = { Text(stringResource(R.string.msg_delete_business)) },
                text = {
                    Column {
                        Text(
                            "${biz.name} (${if (biz.businessType == "grocery") tr(R.string.msg_grocery_shop, "Grocery Shop") else tr(R.string.msg_restaurant, "Restaurant")})",
                            fontWeight = FontWeight.Bold,
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            stringResource(R.string.msg_products_1_2_deleted_3_hidden_preserved_active_order, bizDeleteCounts?.optInt("products") ?: 0, bizDeleteCounts?.optInt("deletableProducts") ?: 0, bizDeleteCounts?.optInt("referencedProducts") ?: 0, bizDeleteCounts?.optInt("activeOrders") ?: 0),
                            fontSize = 12.5.sp,
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            stringResource(R.string.msg_active_menu_products_and_merchandising_are_removed_t),
                            fontSize = 12.5.sp,
                        )
                        if ((bizDeleteCounts?.optInt("activeOrders") ?: 0) > 0) {
                            Spacer(Modifier.height(6.dp))
                            Text(
                                stringResource(R.string.msg_blocked_active_orders_must_complete_or_be_cancelled),
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.Bold,
                                color = Buzz.error,
                            )
                        }
                        Spacer(Modifier.height(8.dp))
                        OutlinedTextField(
                            value = bizConfirmName,
                            onValueChange = { bizConfirmName = it },
                            label = { Text(stringResource(R.string.msg_type_company_name_exactly)) },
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
                    ) { Text(stringResource(R.string.msg_delete_business_841), fontWeight = FontWeight.ExtraBold, color = Buzz.error) }
                },
                dismissButton = {
                    TextButton(onClick = { bizDeleteFor = null }) { Text(stringResource(R.string.cancel)) }
                },
            )
        }
        }
        AdminBottomBar()
    }
}


/** Admin promotional broadcast: notify opted-in customers about an offer. */
@Composable
private fun PromoBroadcastPanel(promos: List<AdminPromo>) {
    var title by remember { mutableStateOf("") }
    var body by remember { mutableStateOf("") }
    var audience by remember { mutableStateOf("offers") }
    var promoId by remember { mutableStateOf<String?>(null) }
    var choosing by remember { mutableStateOf(false) }
    var count by remember { mutableStateOf<Int?>(null) }
    var busy by remember { mutableStateOf(false) }
    var confirming by remember { mutableStateOf(false) }
    var message by remember { mutableIntStateOf(0) }
    var sentTo by remember { mutableIntStateOf(0) }
    var retryPayload by remember { mutableStateOf("") }
    var retryKey by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    val recipientCount = count ?: 0
    fun preview() {
        if (busy) return
        busy = true
        scope.launch {
            try {
                count = ApiClient.promoBroadcastPreview(audience)
                message = 0
            } catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (_: Exception) { message = R.string.promo_failed }
            finally { busy = false }
        }
    }
    Card(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(20.dp), colors = CardDefaults.cardColors(containerColor = Color.White), elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(Buzz.gap)) {
            Text(stringResource(R.string.promo_broadcast), fontWeight = FontWeight.ExtraBold, fontSize = 16.sp, color = BuzzInk)
            Text(stringResource(R.string.promo_broadcast_hint), fontSize = 13.sp, color = BuzzSecondary)
            OutlinedTextField(value = title, onValueChange = { title = it.take(80) }, enabled = !busy, singleLine = true,
                label = { Text(stringResource(R.string.promo_broadcast_title)) }, modifier = Modifier.fillMaxWidth().bringFocusedIntoView())
            OutlinedTextField(value = body, onValueChange = { body = it.take(240) }, enabled = !busy, minLines = 2, maxLines = 4,
                label = { Text(stringResource(R.string.promo_broadcast_message)) }, modifier = Modifier.fillMaxWidth().bringFocusedIntoView())
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(enabled = !busy, onClick = { audience = "offers"; count = null }) {
                    Text((if (audience == "offers") "✓ " else "") + stringResource(R.string.promo_audience_offers), fontWeight = FontWeight.Bold, color = Maroon)
                }
                TextButton(enabled = !busy, onClick = { audience = "all"; count = null }) {
                    Text((if (audience == "all") "✓ " else "") + stringResource(R.string.promo_audience_all), fontWeight = FontWeight.Bold, color = Maroon)
                }
            }
            OutlinedButton(onClick = { choosing = true }, enabled = !busy) {
                val linked = promos.firstOrNull { it.id == promoId }
                Text(stringResource(R.string.promo_link_coupon) + ": " + (linked?.code ?: stringResource(R.string.promo_none)))
            }
            if (message == R.string.promo_sent) Text(stringResource(message, sentTo), color = Color(0xFF15803D), fontWeight = FontWeight.SemiBold)
            else if (message != 0) Text(stringResource(message), color = Buzz.error, fontWeight = FontWeight.SemiBold)
            count?.let { Text(stringResource(R.string.promo_recipients, it), fontSize = 13.sp, color = BuzzSecondary) }
            Row(horizontalArrangement = Arrangement.spacedBy(Buzz.gap)) {
                OutlinedButton(onClick = { preview() }, enabled = !busy) { Text(stringResource(R.string.promo_preview)) }
                Button(
                    onClick = { confirming = true },
                    enabled = !busy && title.trim().length >= 3 && body.isNotBlank() && recipientCount > 0,
                    colors = ButtonDefaults.buttonColors(containerColor = Maroon),
                ) { Text(stringResource(R.string.promo_send)) }
            }
        }
    }
    if (choosing) AlertDialog(
        onDismissRequest = { choosing = false },
        title = { Text(stringResource(R.string.promo_link_coupon)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                TextButton(onClick = { promoId = null; choosing = false }) { Text(stringResource(R.string.promo_none)) }
                promos.filter { it.isActive }.forEach { promo ->
                    TextButton(onClick = { promoId = promo.id; choosing = false }) { Text(promo.code) }
                }
            }
        },
        confirmButton = { TextButton(onClick = { choosing = false }) { Text(stringResource(R.string.msg_cancel)) } },
    )
    if (confirming) AlertDialog(
        onDismissRequest = { confirming = false },
        title = { Text(stringResource(R.string.promo_send)) },
        text = { Text("$title\n$body\n" + stringResource(R.string.promo_recipients, recipientCount)) },
        confirmButton = {
            Button(onClick = {
                confirming = false
                busy = true
                val payload = "$title|$body|$audience|$promoId"
                if (retryPayload != payload) { retryPayload = payload; retryKey = java.util.UUID.randomUUID().toString() }
                scope.launch {
                    try {
                        val result = ApiClient.sendPromoBroadcast(title.trim(), body.trim(), audience, promoId, retryKey)
                        sentTo = result.optInt("recipients")
                        message = if (result.optBoolean("replayed")) R.string.promo_already_sent else R.string.promo_sent
                        retryPayload = ""; retryKey = ""
                        title = ""; body = ""; promoId = null; count = null
                    } catch (e: kotlinx.coroutines.CancellationException) { throw e }
                    catch (_: Exception) { message = R.string.promo_failed }
                    finally { busy = false }
                }
            }) { Text(stringResource(R.string.promo_send)) }
        },
        dismissButton = { TextButton(onClick = { confirming = false }) { Text(stringResource(R.string.msg_cancel)) } },
    )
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
                dpStatus = tr(R.string.msg_rolled_back_to_v_1_published_as_a_new_version, "Rolled back to v%1\$s — published as a new version.", version)
            } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
                dpStatus = (e as? com.foodbuzz.data.ApiException)?.let { friendlyError(it.code) } ?: e.message ?: tr(R.string.msg_couldn_t_roll_back, "Couldn't roll back")
            } finally {
                dpBusy = false
            }
        }
    }

    LaunchedEffect(Unit) {
        runCatching { loadFrom(ApiClient.fetchAdminRemoteConfig()) }
            .onFailure { dpStatus = it.message ?: tr(R.string.msg_couldn_t_load_pricing_config, "Couldn't load pricing config") }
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
            dpStatus = tr(R.string.msg_check_the_amounts_all_fees_must_be_0_or_more_and_max, "Check the amounts: all fees must be 0 or more and Maximum ≥ Minimum.")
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
                    dpStatus = tr(R.string.msg_published_android_and_web_admin_now_use_these_prices, "Published — Android and Web Admin now use these prices.")
                } else {
                    dpStatus = tr(R.string.msg_draft_saved_not_live_until_you_publish, "Draft saved — not live until you Publish.")
                }
            } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
                dpStatus = (e as? com.foodbuzz.data.ApiException)?.let { friendlyError(it.code) } ?: e.message ?: tr(R.string.msg_couldn_t_save_pricing, "Couldn't save pricing")
            } finally {
                dpBusy = false
            }
        }
    }

    BuzzCard(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            SectionHeading(FoodBuzzIcons.Coins, tr(R.string.msg_delivery_pricing, "Delivery Pricing"))
            Text(
                stringResource(R.string.msg_one_shared_backend_pricing_engine_for_android_web_ad),
                fontSize = 12.5.sp,
                color = BuzzSecondary,
                lineHeight = 17.sp,
            )
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.msg_pricing_engine_enabled), fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = BuzzInk, modifier = Modifier.weight(1f))
                Switch(checked = dpEnabled, onCheckedChange = { dpEnabled = it },
                    colors = SwitchDefaults.colors(checkedTrackColor = Maroon, checkedThumbColor = Color.White))
            }
            Text(
                stringResource(R.string.msg_when_off_single_vendor_orders_keep_zone_fees_multi_v),
                fontSize = 12.sp, color = Color(0xFF9A909D), lineHeight = 16.sp,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                OutlinedTextField(value = dpBase, onValueChange = { dpBase = it }, label = { Text(stringResource(R.string.msg_base_fee)) }, singleLine = true, modifier = Modifier.weight(1f).bringFocusedIntoView())
                OutlinedTextField(value = dpPerKm, onValueChange = { dpPerKm = it }, label = { Text(stringResource(R.string.msg_per_km)) }, singleLine = true, modifier = Modifier.weight(1f).bringFocusedIntoView())
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                OutlinedTextField(value = dpRestFee, onValueChange = { dpRestFee = it }, label = { Text(stringResource(R.string.msg_extra_restaurant_pickup)) }, singleLine = true, modifier = Modifier.weight(1f).bringFocusedIntoView())
                OutlinedTextField(value = dpGrocFee, onValueChange = { dpGrocFee = it }, label = { Text(stringResource(R.string.msg_extra_grocery_pickup)) }, singleLine = true, modifier = Modifier.weight(1f).bringFocusedIntoView())
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                OutlinedTextField(value = dpMixedFee, onValueChange = { dpMixedFee = it }, label = { Text(stringResource(R.string.msg_mixed_order_fee)) }, singleLine = true, modifier = Modifier.weight(1f).bringFocusedIntoView())
                OutlinedTextField(value = dpMin, onValueChange = { dpMin = it }, label = { Text(stringResource(R.string.msg_minimum_fee)) }, singleLine = true, modifier = Modifier.weight(1f).bringFocusedIntoView())
            }
            OutlinedTextField(
                value = dpMax,
                onValueChange = { dpMax = it },
                label = { Text(stringResource(R.string.msg_maximum_fee_blank_no_maximum)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().bringFocusedIntoView(),
            )
            listOf(
                Triple(tr(R.string.msg_multi_vendor_checkout, "Multi-vendor checkout"), dpMulti, { v: Boolean -> dpMulti = v }),
                Triple(tr(R.string.msg_multiple_restaurant_pickups, "Multiple restaurant pickups"), dpRestMulti, { v: Boolean -> dpRestMulti = v }),
                Triple(tr(R.string.msg_multiple_grocery_pickups, "Multiple grocery pickups"), dpGrocMulti, { v: Boolean -> dpGrocMulti = v }),
                Triple(tr(R.string.msg_mixed_restaurant_grocery_orders, "Mixed restaurant + grocery orders"), dpMixed, { v: Boolean -> dpMixed = v }),
            ).forEach { (label, checked, onChange) ->
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Text(label, fontSize = 13.5.sp, color = BuzzInk, modifier = Modifier.weight(1f))
                    Switch(checked = checked, onCheckedChange = onChange,
                        colors = SwitchDefaults.colors(checkedTrackColor = Maroon, checkedThumbColor = Color.White))
                }
            }
            previewFee()?.let { fee ->
                Text(
                    stringResource(R.string.msg_preview_example_2_restaurants_1_grocery_5_4_km_route, formatTaka(fee)),
                    fontSize = 12.5.sp,
                    color = BuzzSecondary,
                    lineHeight = 17.sp,
                )
            }
            dpStatus?.let { Text(it, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Maroon) }
            Row(horizontalArrangement = Arrangement.spacedBy(Buzz.gap)) {
                TextButton(enabled = !dpBusy, onClick = { saveDraftAndMaybePublish(false) }) {
                    Text(stringResource(R.string.msg_save_draft), fontSize = 13.sp, fontWeight = FontWeight.Bold, color = Maroon)
                }
                TextButton(enabled = !dpBusy, onClick = { saveDraftAndMaybePublish(true) }) {
                    Text(stringResource(R.string.msg_publish_pricing), fontSize = 13.sp, fontWeight = FontWeight.ExtraBold, color = Maroon)
                }
            }
            if (dpHistory.isNotEmpty()) {
                Text(
                    stringResource(R.string.msg_version_history_rollback_published_v_1, dpCurrentVersion),
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    color = BuzzInk,
                )
                dpHistory.take(8).forEach { (version, status, note) ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            "v$version · $status${if (note.isNotBlank()) " · $note" else ""}",
                            fontSize = 12.sp,
                            color = BuzzSecondary,
                            modifier = Modifier.weight(1f),
                            maxLines = 2,
                        )
                        if (status != "draft" && version != dpCurrentVersion) {
                            if (dpPendingRollback == version) {
                                TextButton(
                                    enabled = !dpBusy,
                                    onClick = { dpPendingRollback = null },
                                ) { Text(stringResource(R.string.cancel), fontSize = 12.sp, color = BuzzSecondary) }
                                TextButton(
                                    enabled = !dpBusy,
                                    onClick = { rollbackTo(version) },
                                ) { Text(stringResource(R.string.msg_confirm_rollback), fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Buzz.error) }
                            } else {
                                TextButton(
                                    enabled = !dpBusy,
                                    onClick = { dpPendingRollback = version },
                                ) { Text(stringResource(R.string.msg_roll_back), fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Maroon) }
                            }
                        }
                    }
                }
                Text(
                    stringResource(R.string.msg_rollback_publishes_the_chosen_version_as_a_new_versi),
                    fontSize = 11.5.sp,
                    color = Color(0xFF9A909D),
                )
            }
        }
    }
}

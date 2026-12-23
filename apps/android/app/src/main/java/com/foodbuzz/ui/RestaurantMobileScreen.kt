package com.foodbuzz.ui

import androidx.compose.ui.res.stringResource
import com.foodbuzz.R
import com.foodbuzz.BuildConfig

import com.foodbuzz.ui.profile.ProfileUi

import com.foodbuzz.ui.profile.ProfileRepository

import com.foodbuzz.ui.profile.FoodBuzzProfileSettings

import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.core.content.FileProvider
import coil.compose.AsyncImage
import com.foodbuzz.data.MenuCategory
import com.foodbuzz.data.PartnerCoupon
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.text.SimpleDateFormat
import java.util.Locale
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.material3.AlertDialog
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.ButtonDefaults
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.foodbuzz.data.ApiClient
import com.foodbuzz.data.ApiException
import com.foodbuzz.data.Order
import com.foodbuzz.data.PartnerMenuItem
import com.foodbuzz.data.PartnerReports
import com.foodbuzz.data.PartnerRestaurant
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private fun partnerModeLabel(mode: String): String = when (mode) {
    "platform" -> tr(R.string.msg_foodbuzz_riders_delivery, "FoodBuzz riders (Delivery)")
    "restaurant" -> tr(R.string.msg_your_own_riders_delivery, "Your own riders (Delivery)")
    else -> tr(R.string.msg_both_delivery_takeaway, "Both (Delivery & Takeaway)")
}

/** Editable variant row in the food form (price is the absolute taka price). */
private class VariantDraft(name: String = "", price: String = "") {
    var name by mutableStateOf(name)
    var price by mutableStateOf(price)
}

private class AddonOptionDraft(name: String = "", price: String = "") {
    var name by mutableStateOf(name)
    var price by mutableStateOf(price)
}

private class AddonGroupDraft(name: String = "", min: String = "0", max: String = "1") {
    var name by mutableStateOf(name)
    var min by mutableStateOf(min)
    var max by mutableStateOf(max)
    val options = mutableStateListOf<AddonOptionDraft>()
}

/** Downscales a picked/camera photo to a JPEG byte array for upload. */
internal fun compressImage(context: android.content.Context, uri: Uri): ByteArray? {
    val bmp = runCatching {
        context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it) }
    }.getOrNull() ?: return null
    val longest = maxOf(bmp.width, bmp.height)
    val scaled = if (longest > 900) {
        val r = 900f / longest
        android.graphics.Bitmap.createScaledBitmap(
                bmp,
                (bmp.width * r).toInt().coerceAtLeast(1),
                (bmp.height * r).toInt().coerceAtLeast(1),
                true,
            )
    } else {
        bmp
    }
    val out = ByteArrayOutputStream()
    scaled.compress(android.graphics.Bitmap.CompressFormat.JPEG, 82, out)
    return out.toByteArray()
}

/**
 * [compressImage] off the main thread: full-resolution decode + JPEG
 * re-encode froze the UI on partner saves. IO dispatcher only; callers
 * already run inside coroutines.
 */
internal suspend fun compressImageAsync(context: android.content.Context, uri: Uri): ByteArray? =
    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { compressImage(context, uri) }

/** Parses "yyyy-MM-dd HH:mm" (blank -> null); throws on invalid input. */
private fun parseDateTime(text: String): Long? {
    val t = text.trim()
    if (t.isEmpty()) return null
    val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.ENGLISH)
    fmt.isLenient = false
    return fmt.parse(t)?.time ?: throw IllegalArgumentException("invalid_date")
}

/**
 * Restaurant partner mobile app (maroon workspace UI): maroon restaurant
 * card with open toggle, stat tiles, order board (with payment gate),
 * own-rider assignment + tracking links, menu availability, reports.
 * Uses the same /v1/partner APIs as the web dashboard.
 */
@Composable
@OptIn(ExperimentalMaterial3Api::class)
fun RestaurantMobileScreen(
    email: String,
    onLogout: () -> Unit,
    onSwitchWorkspace: (() -> Unit)? = null,
    isActive: Boolean = true,
) {
    val isActiveNow = androidx.compose.runtime.rememberUpdatedState(isActive)
    var restaurant by remember { mutableStateOf<PartnerRestaurant?>(null) }
    var notPartner by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var orders by remember { mutableStateOf<List<Order>>(emptyList()) }
    var deliveredTotal by remember { mutableStateOf(0) }
    var activeOrdersCount by remember { mutableStateOf(0) }
    var editingItem by remember { mutableStateOf<PartnerMenuItem?>(null) }
    var priceText by remember { mutableStateOf("") }
    var showHistory by remember { mutableStateOf(false) }
    var menuItems by remember { mutableStateOf<List<PartnerMenuItem>>(emptyList()) }
    var busyId by remember { mutableStateOf<String?>(null) }
    var pendingDeliverOtpId by remember { mutableStateOf<String?>(null) }
    var riderInputs by remember { mutableStateOf<Map<String, Pair<String, String>>>(emptyMap()) }
    var trackingLinks by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var tab by remember { mutableStateOf(0) }
    // Menu management states
    var categories by remember { mutableStateOf<List<MenuCategory>>(emptyList()) }
    var globalCategories by remember { mutableStateOf<List<com.foodbuzz.data.GlobalCategory>>(emptyList()) }
    var coupons by remember { mutableStateOf<List<PartnerCoupon>>(emptyList()) }
    var menuSection by remember { mutableStateOf(0) }
    var menuSearch by remember { mutableStateOf("") }
    var menuFilter by remember { mutableStateOf("all") }
    var couponFilter by remember { mutableStateOf("all") }
    var showItemForm by remember { mutableStateOf(false) }
    var showPixabayPicker by remember { mutableStateOf(false) }
    // Grocery panel state (only used when business_type == grocery).
    var groceryOrders by remember { mutableStateOf<List<Order>>(emptyList()) }
    var groceryReports by remember { mutableStateOf<PartnerReports?>(null) }
    var groceryToday by remember { mutableStateOf<PartnerReports?>(null) }
    var groceryReportDays by remember { mutableStateOf(30) }
    var showGroceryForm by remember { mutableStateOf(false) }
    var groceryEditingItem by remember { mutableStateOf<PartnerMenuItem?>(null) }
    var groceryFormSaving by remember { mutableStateOf(false) }
    var groceryFormError by remember { mutableStateOf<String?>(null) }
    var showGroceryCategories by remember { mutableStateOf(false) }
    var groceryCatsSeeded by remember { mutableStateOf(false) }
    var editingItemId by remember { mutableStateOf<String?>(null) }
    var confirmDeleteItem by remember { mutableStateOf<PartnerMenuItem?>(null) }
    var confirmDeleteCoupon by remember { mutableStateOf<PartnerCoupon?>(null) }
    var analyticsCoupon by remember { mutableStateOf<PartnerCoupon?>(null) }
    var formSaving by remember { mutableStateOf(false) }
    var formError by remember { mutableStateOf<String?>(null) }
    var newCategoryName by remember { mutableStateOf("") }
    // Item form fields
    var fName by remember { mutableStateOf("") }
    var fDesc by remember { mutableStateOf("") }
    var fCategoryId by remember { mutableStateOf<String?>(null) }
    var fGlobalCategoryId by remember { mutableStateOf<String?>(null) }
    var fNewCategory by remember { mutableStateOf("") }
    var fImageUrl by remember { mutableStateOf("") }
    var fPickedUri by remember { mutableStateOf<Uri?>(null) }
    var fPrice by remember { mutableStateOf("") }
    var fDiscount by remember { mutableStateOf("") }
    var fStatus by remember { mutableStateOf(0) }
    var fPrep by remember { mutableStateOf("") }
    var fIngredients by remember { mutableStateOf("") }
    var fDietary by remember { mutableStateOf("") }
    var fVeg by remember { mutableStateOf(false) }
    var fFeatured by remember { mutableStateOf(false) }
    val fVariants = remember { mutableStateListOf<VariantDraft>() }
    val fAddonGroups = remember { mutableStateListOf<AddonGroupDraft>() }
    // Coupon form fields
    var showCouponForm by remember { mutableStateOf(false) }
    var editingCouponId by remember { mutableStateOf<String?>(null) }
    var cCode by remember { mutableStateOf("") }
    var cCampaign by remember { mutableStateOf("") }
    var cDesc by remember { mutableStateOf("") }
    var cType by remember { mutableStateOf("percent") }
    var cValue by remember { mutableStateOf("") }
    var cMaxDisc by remember { mutableStateOf("") }
    var cMinOrder by remember { mutableStateOf("") }
    var cStarts by remember { mutableStateOf("") }
    var cEnds by remember { mutableStateOf("") }
    var cUsageLimit by remember { mutableStateOf("") }
    var cMaxPerCust by remember { mutableStateOf("") }
    var cActive by remember { mutableStateOf(true) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val ptrState = rememberPullToRefreshState()
    var refreshing by remember { mutableStateOf(false) }
    // Phase 11: single-flight gate for board loads so the 10s poll, filter
    // switches, and transition follow-ups can never overlap or resurrect
    // stale lists over a newer transition response.
    val ordersGate = remember { OrderSyncGate() }
    // AI1 L5: grocery orders have their own gated loader so the 10s poll /
    // initial load / manual refresh can never overwrite a transition update.
    val groceryOrdersGate = remember { OrderSyncGate() }

    suspend fun loadOrders(supersede: Boolean = false) {
        val filter = if (showHistory) "history" else "active"
        val token = ordersGate.tryBegin(supersede = supersede) ?: return
        try {
            val fresh = ApiClient.fetchPartnerOrders(filter)
            // Discard when superseded (filter switch / manual reload) or
            // when a transition response was applied locally meanwhile.
            if (ordersGate.isCurrent(token) &&
                filter == if (showHistory) "history" else "active"
            ) {
                orders = fresh
                if (filter == "active") activeOrdersCount = fresh.size else deliveredTotal = fresh.size
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            // Keep the current board: poll/load failures never clear orders.
        } finally {
            ordersGate.finish(token)
        }
    }

    suspend fun loadGroceryOrders(supersede: Boolean = false) {
        val token = groceryOrdersGate.tryBegin(supersede = supersede) ?: return
        try {
            val fresh = ApiClient.fetchPartnerOrders("all")
            if (groceryOrdersGate.isCurrent(token)) groceryOrders = fresh
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            // Keep the current grocery board on poll/refresh failure.
        } finally {
            groceryOrdersGate.finish(token)
        }
    }

    suspend fun loadAll() {
        error = null
        val filterAtStart = if (showHistory) "history" else "active"
        // AI1 L5: gate the whole-screen load's board snapshot too so a
        // transition or filter switch during the parallel fetch cannot be
        // overwritten by a stale board result.
        val boardToken = ordersGate.tryBegin(supersede = true) ?: return
        try {
            // Independent fetches in parallel; the active-orders count is
            // derived from the already-fetched active list (no duplicate call).
            coroutineScope {
                val restD = async { ApiClient.fetchPartnerRestaurant() }
                val ordersD = async { runCatching { ApiClient.fetchPartnerOrders(filterAtStart) } }
                val historyD = async { runCatching { ApiClient.fetchPartnerOrders("history") } }
                val menuD = async { runCatching { ApiClient.fetchPartnerMenu() } }
                val couponsD = async { runCatching { ApiClient.fetchPartnerCoupons() } }
                restaurant = restD.await()
                if (restaurant?.businessType == "grocery") {
                    loadGroceryOrders(supersede = true)
                    runCatching { groceryToday = ApiClient.fetchPartnerReports(1) }
                }
                // Both business types get the full reports screen (the
                // restaurant tab previously showed only static rows).
                runCatching { groceryReports = ApiClient.fetchPartnerReports(groceryReportDays) }
                notPartner = false
                loading = false
                ordersD.await().onSuccess { fresh ->
                    if (ordersGate.isCurrent(boardToken) &&
                        filterAtStart == if (showHistory) "history" else "active"
                    ) {
                        orders = fresh
                        if (filterAtStart == "active") activeOrdersCount = fresh.size
                    }
                }
                historyD.await().onSuccess { fresh ->
                    if (ordersGate.isCurrent(boardToken)) deliveredTotal = fresh.size
                }
                menuD.await().onSuccess { pm ->
                    menuItems = pm.items
                    categories = pm.categories
                    globalCategories = pm.globalCategories
                }
                couponsD.await().onSuccess { coupons = it }
            }
        } catch (e: ApiException) {
            if (e.code == "not_a_partner") notPartner = true else error = friendlyError(e.code)
        } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
            error = e.message ?: tr(R.string.msg_couldn_t_load_your_business, "Couldn't load your business")
        } finally {
            ordersGate.finish(boardToken)
            loading = false
        }
    }

    fun pullRefresh() {
        if (refreshing) return
        refreshing = true
        scope.launch { try { loadAll() } finally { refreshing = false } }
    }

    LaunchedEffect(Unit) { loadAll() }
    LaunchedEffect(showHistory) {
        if (restaurant != null) loadOrders(supersede = true)
    }
    // Order board polling every 10s while this workspace is the active,
    // foreground layer (paused while hidden behind another preserved
    // workspace or while the app is backgrounded). Refreshes immediately
    // on (re)entry/resume so returning partners see fresh orders at once.
    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(isActive) {
        if (!isActive) return@LaunchedEffect
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            if (restaurant != null) loadOrders(supersede = true)
            while (true) {
                delay(PARTNER_ORDERS_POLL_MS)
                if (restaurant != null) {
                    loadOrders()
                    if (restaurant?.businessType == "grocery") {
                        loadGroceryOrders()
                    }
                }
            }
        }
    }

    fun transition(
        orderId: String,
        action: String,
        riderName: String? = null,
        riderPhone: String? = null,
        deliveryOtp: String? = null,
    ) {
        if (action == "delivered" && deliveryOtp == null) {
            val target = (orders + groceryOrders).firstOrNull { it.id == orderId }
            if (target?.deliveryOtpRequired == true) {
                pendingDeliverOtpId = orderId
                return
            }
        }
        busyId = orderId
        error = null
        val wasHistoryView = showHistory
        scope.launch {
            try {
                val updated = ApiClient.partnerTransition(
                    orderId = orderId,
                    action = action,
                    prepTimeMin = if (action == "accept") 25 else null,
                    riderName = riderName,
                    riderPhone = riderPhone,
                    deliveryOtp = deliveryOtp,
                )
                if (restaurant?.businessType == "grocery") {
                    groceryOrdersGate.noteLocalUpdate()
                    groceryOrders = groceryOrders.map { if (it.id == updated.id) updated else it }
                }
                // Apply the transition response immediately (no sequential
                // refetch): accept/prep/ready/pickup show at once, terminal
                // orders leave the active board, and any poll fetch that
                // started earlier is discarded instead of overwriting this.
                // AI1 L2: if the Active/History toggle changed while the
                // transition was in flight, reload the currently displayed
                // view instead of mutating it with old-view logic.
                val wasPresent = orders.any { it.id == updated.id }
                val nextOrders = applyPartnerTransitionToOrders(
                    orders = orders,
                    updated = updated,
                    wasHistoryView = wasHistoryView,
                    showHistory = showHistory,
                )
                if (nextOrders == null) {
                    loadOrders(supersede = true)
                } else {
                    ordersGate.noteLocalUpdate()
                    orders = nextOrders
                    if (!wasHistoryView) {
                        activeOrdersCount = orders.size
                        if (wasPresent && isTerminalOrderStatus(updated.status)) deliveredTotal += 1
                    }
                }
            } catch (e: ApiException) {
                error = when (e.code) {
                    "payment_not_verified" -> tr(R.string.msg_waiting_for_the_customer_s_bkash_nagad_payment_to_be, "Waiting for the customer's bKash/Nagad payment to be verified by admin.")
                    else -> friendlyError(e.code, e.attemptsRemaining)
                }
            } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
                error = e.message ?: tr(R.string.msg_action_failed, "Action failed")
            } finally {
                busyId = null
            }
        }
    }

    fun setOpen(checked: Boolean) {
        scope.launch {
            runCatching { restaurant = ApiClient.setPartnerOpen(checked) }
                .onFailure { e ->
                    error = (e as? ApiException)?.let { friendlyError(it.code) } ?: e.message
                }
        }
    }

    // Shared save path for both Settings store-details cards (grocery +
    // restaurant): PATCHes via the existing partner API and reports the
    // outcome to the card's inline saving/success/error states.
    val saveBusinessDetails: (org.json.JSONObject, (String?) -> Unit) -> Unit = { fields, done ->
        scope.launch {
            runCatching { restaurant = ApiClient.patchPartnerRestaurantFields(fields) }
                .onSuccess { done(null) }
                .onFailure { e ->
                    if (e is kotlinx.coroutines.CancellationException) throw e
                    val msg = friendlyNetworkError(e)
                    error = msg
                    done(msg)
                }
        }
    }


    // ── Menu/coupon management helpers ──────────────────────────────────────
    fun refreshMenu() {
        scope.launch {
            runCatching {
                val pm = ApiClient.fetchPartnerMenu()
                menuItems = pm.items
                categories = pm.categories
                globalCategories = pm.globalCategories
            }
            // Coupons are NOT refetched here: they only change via coupon
            // mutations (refreshCoupons) or the initial parallel load.
            // This removes one GET from every menu refresh.
        }
    }

    fun refreshCoupons() {
        scope.launch {
            runCatching { coupons = ApiClient.fetchPartnerCoupons() }
        }
    }

    fun statusFields(status: Int): Triple<Boolean, String, Boolean> = when (status) {
        1 -> Triple(true, "out_of_stock", false)
        2 -> Triple(false, "in_stock", true)
        else -> Triple(true, "in_stock", false)
    }

    fun statusIndexOf(item: PartnerMenuItem): Int = when (item.derivedStatus) {
        "out_of_stock" -> 1
        "hidden" -> 2
        else -> 0
    }

    fun resetItemForm() {
        fName = ""; fDesc = ""; fCategoryId = null; fGlobalCategoryId = null; fNewCategory = ""
        fImageUrl = ""; fPickedUri = null; fPrice = ""; fDiscount = ""
        fStatus = 0; fPrep = ""; fIngredients = ""; fDietary = ""
        fVeg = false; fFeatured = false
        fVariants.clear(); fAddonGroups.clear()
        formError = null
    }

    fun openNewItem() {
        editingItemId = null
        resetItemForm()
        showItemForm = true
    }

    fun openEditItem(item: PartnerMenuItem) {
        editingItemId = item.id
        resetItemForm()
        fName = item.name
        fDesc = item.description.orEmpty()
        fGlobalCategoryId = item.globalCategoryId
        fCategoryId = if (item.globalCategoryId != null) null else item.categoryId
        fImageUrl = item.imageUrl.orEmpty()
        fPrice = (item.compareAtPoisha ?: item.pricePoisha).let { (it / 100).toString() }
        fDiscount = if (item.compareAtPoisha != null && item.compareAtPoisha > item.pricePoisha) {
            (item.pricePoisha / 100).toString()
        } else {
            ""
        }
        fStatus = statusIndexOf(item)
        fPrep = item.prepTimeMin?.toString() ?: ""
        fIngredients = item.ingredients.orEmpty()
        fDietary = item.dietaryInfo.orEmpty()
        fVeg = item.isVeg
        fFeatured = item.isFeatured
        for (group in item.modifiers) {
            if (group.name.equals("Size", ignoreCase = true) && group.minSelect == 1 && group.maxSelect == 1) {
                for (opt in group.options) {
                    val abs = item.pricePoisha + opt.priceDeltaPoisha
                    fVariants.add(VariantDraft(opt.name, (abs / 100).toString()))
                }
            } else {
                val g = AddonGroupDraft(group.name, group.minSelect.toString(), group.maxSelect.toString())
                for (opt in group.options) {
                    g.options.add(AddonOptionDraft(opt.name, (opt.priceDeltaPoisha / 100).toString()))
                }
                fAddonGroups.add(g)
            }
        }
        showItemForm = true
    }

    fun takaToPoisha(text: String): Int? {
        val v = text.trim().toDoubleOrNull() ?: return null
        return Math.round(v * 100).toInt()
    }

    fun saveGroceryForm(draft: GroceryProductDraft) {
        groceryFormSaving = true
        groceryFormError = null
        scope.launch {
            try {
                val fields = JSONObject()
                    .put("name", draft.name)
                    .put("description", draft.description)
                    .put("pricePoisha", draft.pricePoisha)
                    .put("unit", draft.unit)
                    .put("isAvailable", draft.isAvailable)
                    .put("isHidden", draft.isHidden)
                    .put("isVeg", draft.isVeg)
                if (draft.categoryId != null) fields.put("categoryId", draft.categoryId)
                else fields.put("categoryId", JSONObject.NULL)
                draft.stockQuantity?.let { fields.put("stockQuantity", it) }
                val editing = groceryEditingItem
                if (draft.imageBytes != null) {
                    fields.put("imageUrl", ApiClient.uploadMenuImage(draft.imageBytes, draft.imageMime))
                } else if (!draft.imageUrl.isNullOrBlank()) {
                    // Pixabay selection (already permanent FoodBuzz storage URL)
                    fields.put("imageUrl", draft.imageUrl)
                } else if (draft.removeImage) {
                    fields.put("imageUrl", JSONObject.NULL)
                }
                val resp = if (editing == null) ApiClient.createPartnerMenuItem(fields)
                else ApiClient.patchPartnerMenuItemFull(editing.id, fields)
                showGroceryForm = false
                groceryEditingItem = null
                // Apply the mutation response locally; full refresh only
                // as fallback when the response carries no item.
                val updated = ApiClient.partnerItemFromResponse(resp)
                if (updated != null) {
                    menuItems = if (editing == null) menuItems + updated
                    else menuItems.map { if (it.id == updated.id) updated else it }
                } else {
                    refreshMenu()
                }
            } catch (e: ApiException) {
                groceryFormError = when (e.code) {
                    "invalid_stock_quantity" -> tr(R.string.msg_please_enter_a_valid_stock_quantity_0_or_more, "Please enter a valid stock quantity (0 or more).")
                    "valid_name_and_price_required" -> tr(R.string.msg_please_enter_a_product_name_and_a_valid_price, "Please enter a product name and a valid price.")
                    else -> friendlyError(e.code)
                }
            } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
                groceryFormError = e.message ?: tr(R.string.msg_couldn_t_save_the_product, "Couldn't save the product")
            } finally {
                groceryFormSaving = false
            }
        }
    }

    fun groceryCategoryError(e: Throwable) {
        error = (e as? ApiException)?.let { friendlyError(it.code) } ?: e.message
    }

    fun groceryAddCategory(name: String, imageBytes: ByteArray?) {
        scope.launch {
            runCatching {
                val url = imageBytes?.let { ApiClient.uploadMenuImage(it, "image/jpeg") }
                ApiClient.createPartnerCategory(name, url)
                refreshMenu()
            }.onFailure { groceryCategoryError(it) }
        }
    }

    fun groceryEditCategory(cat: MenuCategory, name: String, imageBytes: ByteArray?) {
        scope.launch {
            runCatching {
                val fields = JSONObject().put("name", name)
                if (imageBytes != null) fields.put("imageUrl", ApiClient.uploadMenuImage(imageBytes, "image/jpeg"))
                ApiClient.patchPartnerCategory(cat.id, fields)
                refreshMenu()
            }.onFailure { groceryCategoryError(it) }
        }
    }

    fun groceryToggleCategoryHidden(cat: MenuCategory) {
        scope.launch {
            runCatching {
                ApiClient.patchPartnerCategory(cat.id, JSONObject().put("isHidden", !cat.isHidden))
                refreshMenu()
            }.onFailure { groceryCategoryError(it) }
        }
    }

    fun groceryDeleteCategory(cat: MenuCategory) {
        scope.launch {
            runCatching {
                ApiClient.deletePartnerCategory(cat.id)
                refreshMenu()
            }.onFailure { groceryCategoryError(it) }
        }
    }

    // Seed suggested grocery categories once for shops that have none yet.
    LaunchedEffect(showGroceryCategories, categories.isEmpty(), restaurant?.businessType) {
        if (showGroceryCategories && restaurant?.businessType == "grocery" && categories.isEmpty() && !groceryCatsSeeded) {
            groceryCatsSeeded = true
            val defaults = listOf(
                tr(R.string.msg_vegetables, "Vegetables"), tr(R.string.msg_fruits, "Fruits"), tr(R.string.msg_rice_grains, "Rice & Grains"), tr(R.string.msg_dairy_eggs, "Dairy & Eggs"), tr(R.string.msg_cooking, "Cooking"),
                tr(R.string.msg_snacks, "Snacks"), tr(R.string.msg_beverages, "Beverages"), tr(R.string.msg_household, "Household"), tr(R.string.msg_personal_care, "Personal Care"),
            )
            for (n in defaults) runCatching { ApiClient.createPartnerCategory(n) }
            refreshMenu()
        }
    }

    fun saveItemForm() {
        val name = fName.trim()
        if (name.isEmpty()) { formError = tr(R.string.msg_food_name_is_required, "Food name is required"); return }
        val regular = takaToPoisha(fPrice)
        if (regular == null || regular <= 0) { formError = tr(R.string.msg_enter_a_valid_regular_price_in_taka, "Enter a valid regular price in taka"); return }
        val discount = if (fDiscount.isBlank()) null else takaToPoisha(fDiscount)
        if (fDiscount.isNotBlank() && (discount == null || discount <= 0 || discount >= regular)) {
            formError = tr(R.string.msg_discounted_price_must_be_below_the_regular_price, "Discounted price must be below the regular price"); return
        }
        val selling = discount ?: regular
        for (v in fVariants) {
            if (v.name.isBlank()) continue
            val abs = takaToPoisha(v.price)
            if (abs == null || abs < selling) { formError = tr(R.string.msg_variant_1_price_must_be_at_least_the_selling_price, "Variant '%1\$s' price must be at least the selling price", v.name); return }
        }
        formSaving = true
        formError = null
        scope.launch {
            try {
                var catId = fCategoryId
                if (fNewCategory.isNotBlank()) {
                    catId = ApiClient.createPartnerCategory(fNewCategory.trim()).id
                }
                val useGlobalId = if (fNewCategory.isBlank()) fGlobalCategoryId else null
                var imageUrl: String? = fImageUrl.trim().ifBlank { null }
                fPickedUri?.let { uri ->
                    val bytes = compressImageAsync(context, uri)
                        ?: throw IllegalStateException(tr(R.string.msg_could_not_read_that_image_try_another_photo, "Could not read that image — try another photo"))
                    imageUrl = ApiClient.uploadMenuImage(bytes, "image/jpeg")
                }
                val modifiers = JSONArray()
                val variantRows = fVariants.filter { it.name.isNotBlank() }
                if (variantRows.isNotEmpty()) {
                    val opts = JSONArray()
                    for (v in variantRows) {
                        val abs = takaToPoisha(v.price) ?: selling
                        opts.put(JSONObject().put("name", v.name.trim()).put("priceDeltaPoisha", abs - selling))
                    }
                    modifiers.put(
                        JSONObject().put("name", "Size").put("minSelect", 1).put("maxSelect", 1).put("options", opts),
                    )
                }
                for (g in fAddonGroups) {
                    if (g.name.isBlank()) continue
                    val opts = JSONArray()
                    for (o in g.options) {
                        if (o.name.isBlank()) continue
                        val delta = takaToPoisha(o.price) ?: 0
                        opts.put(JSONObject().put("name", o.name.trim()).put("priceDeltaPoisha", delta))
                    }
                    if (opts.length() == 0) continue
                    val minS = g.min.toIntOrNull()?.coerceIn(0, 10) ?: 0
                    val maxS = (g.max.toIntOrNull() ?: 1).coerceIn(minS, 20)
                    modifiers.put(
                        JSONObject().put("name", g.name.trim()).put("minSelect", minS).put("maxSelect", maxS).put("options", opts),
                    )
                }
                val (avail, stock, hidden) = statusFields(fStatus)
                val body = JSONObject()
                    .put("name", name)
                    .put("description", fDesc.trim())
                    .put("pricePoisha", selling)
                    .put("isVeg", fVeg)
                    .put("isAvailable", avail)
                    .put("stockStatus", stock)
                    .put("isHidden", hidden)
                    .put("isFeatured", fFeatured)
                    .put("modifiers", modifiers)
                if (discount != null) body.put("compareAtPoisha", regular) else body.put("compareAtPoisha", JSONObject.NULL)
                if (useGlobalId != null) body.put("globalCategoryId", useGlobalId)
                else if (catId != null) body.put("categoryId", catId) else body.put("categoryId", JSONObject.NULL)
                body.put("imageUrl", imageUrl ?: JSONObject.NULL)
                val prep = fPrep.trim().toIntOrNull()
                if (prep != null && prep > 0) body.put("prepTimeMin", prep) else body.put("prepTimeMin", JSONObject.NULL)
                body.put("ingredients", if (fIngredients.isBlank()) JSONObject.NULL else fIngredients.trim())
                body.put("dietaryInfo", if (fDietary.isBlank()) JSONObject.NULL else fDietary.trim())
                val editId = editingItemId
                val resp = if (editId == null) ApiClient.createPartnerMenuItem(body) else ApiClient.patchPartnerMenuItemFull(editId, body)
                showItemForm = false
                // Local apply unless a brand-new category was created inline
                // (the category list itself changed and needs a refresh).
                val updated = if (fNewCategory.isBlank()) ApiClient.partnerItemFromResponse(resp) else null
                if (updated != null) {
                    menuItems = if (editId == null) menuItems + updated
                    else menuItems.map { if (it.id == updated.id) updated else it }
                } else {
                    refreshMenu()
                }
            } catch (e: ApiException) {
                formError = friendlyError(e.code)
            } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
                formError = e.message ?: tr(R.string.msg_couldn_t_save_food, "Couldn't save food")
            } finally {
                formSaving = false
            }
        }
    }

    fun cycleItemStatus(item: PartnerMenuItem) {
        val next = (statusIndexOf(item) + 1) % 3
        val (avail, stock, hidden) = statusFields(next)
        scope.launch {
            runCatching {
                val resp = ApiClient.patchPartnerMenuItemFull(
                    item.id,
                    JSONObject().put("isAvailable", avail).put("stockStatus", stock).put("isHidden", hidden),
                )
                val updated = ApiClient.partnerItemFromResponse(resp)
                if (updated != null) {
                    menuItems = menuItems.map { if (it.id == updated.id) updated else it }
                } else {
                    refreshMenu()
                }
            }.onFailure { e ->
                error = (e as? ApiException)?.let { friendlyError(it.code) } ?: e.message
            }
        }
    }

    fun resetCouponForm() {
        cCode = ""; cCampaign = ""; cDesc = ""; cType = "percent"
        cValue = ""; cMaxDisc = ""; cMinOrder = ""; cStarts = ""; cEnds = ""
        cUsageLimit = ""; cMaxPerCust = ""; cActive = true
        formError = null
    }

    fun openNewCoupon() {
        editingCouponId = null
        resetCouponForm()
        showCouponForm = true
    }

    fun openEditCoupon(coupon: PartnerCoupon) {
        editingCouponId = coupon.id
        resetCouponForm()
        cCode = coupon.code
        cCampaign = coupon.campaignName.orEmpty()
        cDesc = coupon.description.orEmpty()
        cType = coupon.type
        cValue = if (coupon.type == "percent") coupon.value.toString() else (coupon.value / 100).toString()
        cMaxDisc = coupon.maxDiscountPoisha?.let { (it / 100).toString() } ?: ""
        cMinOrder = if (coupon.minOrderPoisha > 0) (coupon.minOrderPoisha / 100).toString() else ""
        val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.ENGLISH)
        cStarts = coupon.startsAt?.let { fmt.format(java.util.Date(it)) } ?: ""
        cEnds = coupon.endsAt?.let { fmt.format(java.util.Date(it)) } ?: ""
        cUsageLimit = coupon.usageLimit?.toString() ?: ""
        cMaxPerCust = coupon.maxPerCustomer?.toString() ?: ""
        cActive = coupon.isActive
        showCouponForm = true
    }

    fun saveCouponForm() {
        val code = cCode.trim().uppercase()
        if (code.length < 3) { formError = tr(R.string.msg_coupon_code_must_be_at_least_3_characters, "Coupon code must be at least 3 characters"); return }
        val rawValue = cValue.trim().toDoubleOrNull()
        if (rawValue == null || rawValue <= 0) { formError = tr(R.string.msg_enter_a_valid_discount_value, "Enter a valid discount value"); return }
        val value = if (cType == "percent") {
            if (rawValue > 90) { formError = tr(R.string.msg_percentage_discount_must_be_1_90, "Percentage discount must be 1–90"); return }
            Math.round(rawValue).toInt()
        } else {
            Math.round(rawValue * 100).toInt()
        }
        val startsAt = try { parseDateTime(cStarts) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { formError = tr(R.string.msg_start_date_must_look_like_2026_12_20_18_00, "Start date must look like 2026-12-20 18:00"); return }
        val endsAt = try { parseDateTime(cEnds) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { formError = tr(R.string.msg_expiry_date_must_look_like_2026_12_20_18_00, "Expiry date must look like 2026-12-20 18:00"); return }
        if (startsAt != null && endsAt != null && endsAt <= startsAt) { formError = tr(R.string.msg_expiry_must_be_after_start_1133, "Expiry must be after start"); return }
        formSaving = true
        formError = null
        scope.launch {
            try {
                val body = JSONObject()
                    .put("code", code)
                    .put("campaignName", if (cCampaign.isBlank()) JSONObject.NULL else cCampaign.trim())
                    .put("description", if (cDesc.isBlank()) JSONObject.NULL else cDesc.trim())
                    .put("type", cType)
                    .put("value", value)
                    .put("minOrderPoisha", (takaToPoisha(cMinOrder) ?: 0).coerceAtLeast(0))
                    .put("isActive", cActive)
                if (cType == "percent") {
                    val maxD = takaToPoisha(cMaxDisc)
                    if (maxD != null && maxD > 0) body.put("maxDiscountPoisha", maxD) else body.put("maxDiscountPoisha", JSONObject.NULL)
                }
                if (startsAt != null) body.put("startsAt", startsAt) else body.put("startsAt", JSONObject.NULL)
                if (endsAt != null) body.put("endsAt", endsAt) else body.put("endsAt", JSONObject.NULL)
                val ul = cUsageLimit.trim().toIntOrNull()
                if (ul != null && ul > 0) body.put("usageLimit", ul) else body.put("usageLimit", JSONObject.NULL)
                val mpc = cMaxPerCust.trim().toIntOrNull()
                if (mpc != null && mpc > 0) body.put("maxPerCustomer", mpc) else body.put("maxPerCustomer", JSONObject.NULL)
                val editId = editingCouponId
                if (editId == null) ApiClient.createPartnerCoupon(body) else ApiClient.patchPartnerCoupon(editId, body)
                showCouponForm = false
                refreshCoupons()
            } catch (e: ApiException) {
                formError = friendlyError(e.code)
            } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
                formError = e.message ?: tr(R.string.msg_couldn_t_save_coupon, "Couldn't save coupon")
            } finally {
                formSaving = false
            }
        }
    }

    // Photo pickers (gallery + camera)
    val galleryLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.GetContent(),
    ) { uri: Uri? -> if (uri != null) fPickedUri = uri }
    var cameraUri by remember { mutableStateOf<Uri?>(null) }
    val cameraLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.TakePicture(),
    ) { ok: Boolean -> if (ok) cameraUri?.let { fPickedUri = it } }
    fun launchCamera() {
        val dir = File(context.cacheDir, "images").apply { mkdirs() }
        val file = File(dir, "food_${System.currentTimeMillis()}.jpg")
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        cameraUri = uri
        runCatching { cameraLauncher.launch(uri) }
            .onFailure { formError = tr(R.string.msg_camera_is_unavailable_on_this_device_use_gallery_ins, "Camera is unavailable on this device — use Gallery instead") }
    }

    // System Back for the partner workspace (active layer only — hidden
    // preserved workspaces must not steal it). Registered BEFORE the
    // full-screen overlay returns below so those screens are covered:
    // topmost overlay first, then back to the dashboard tab; at the
    // dashboard root Back follows the system default. Confirmation
    // dialogs compose later and win via LIFO (they dismiss themselves).
    BackHandler(
        enabled = isActive && (showGroceryCategories || showGroceryForm || showItemForm || showCouponForm || tab != 0),
    ) {
        when {
            showGroceryCategories -> showGroceryCategories = false
            showGroceryForm -> {
                showGroceryForm = false
                groceryEditingItem = null
                groceryFormError = null
            }
            showItemForm -> showItemForm = false
            showCouponForm -> showCouponForm = false
            else -> tab = 0
        }
    }

    pendingDeliverOtpId?.let { otpOrderId ->
        DeliveryOtpDialog(
            onDismiss = { pendingDeliverOtpId = null },
            onConfirm = { code ->
                pendingDeliverOtpId = null
                transition(otpOrderId, "delivered", deliveryOtp = code)
            },
        )
    }

    // Pixabay picker (restaurant menu item photo): selection imports the
    // photo into permanent FoodBuzz storage server-side and returns its URL.
    if (showPixabayPicker) {
        PixabayImagePickerDialog(
            initialQuery = fName,
            onDismiss = { showPixabayPicker = false },
            onSelected = { url ->
                fImageUrl = url
                fPickedUri = null
                showPixabayPicker = false
            },
        )
    }


    if (showGroceryCategories) {
        GroceryCategoriesScreen(
            categories = categories,
            itemCounts = menuItems.groupingBy { it.categoryId ?: "" }.eachCount(),
            onBack = { showGroceryCategories = false },
            onAddCategory = { name, bytes -> groceryAddCategory(name, bytes) },
            onEditCategory = { cat, name, bytes -> groceryEditCategory(cat, name, bytes) },
            onToggleHidden = { cat -> groceryToggleCategoryHidden(cat) },
            onDeleteCategory = { cat -> groceryDeleteCategory(cat) },
        )
        return
    }
    if (showGroceryForm) {
        GroceryProductFormScreen(
            isEditing = groceryEditingItem != null,
            initial = groceryEditingItem,
            categories = categories,
            saving = groceryFormSaving,
            error = groceryFormError,
            onBack = { showGroceryForm = false; groceryEditingItem = null; groceryFormError = null },
            onSave = { draft -> saveGroceryForm(draft) },
        )
        return
    }
    if (showItemForm) {
        MenuItemFormScreen(
            isEditing = editingItemId != null,
            name = fName, onName = { fName = it },
            desc = fDesc, onDesc = { fDesc = it },
            categories = categories,
            globalCategories = globalCategories,
            selectedCategoryId = fCategoryId, onSelectCategory = { fCategoryId = it; if (it != null) fGlobalCategoryId = null },
            selectedGlobalCategoryId = fGlobalCategoryId, onSelectGlobalCategory = { fGlobalCategoryId = it; if (it != null) fCategoryId = null },
            newCategory = fNewCategory, onNewCategory = { fNewCategory = it },
            imageUrl = fImageUrl, onImageUrl = { fImageUrl = it },
            pickedUri = fPickedUri,
            onGallery = { galleryLauncher.launch("image/*") },
            onCamera = { launchCamera() },
            onRemoveImage = { fPickedUri = null; fImageUrl = "" },
            onFindImages = {
                android.util.Log.d("FBPixabay", "find_images_click (restaurant form)")
                showPixabayPicker = true
            },
            regularPrice = fPrice, onRegularPrice = { fPrice = it },
            discountPrice = fDiscount, onDiscountPrice = { fDiscount = it },
            statusIndex = fStatus, onStatus = { fStatus = it },
            prep = fPrep, onPrep = { fPrep = it },
            ingredients = fIngredients, onIngredients = { fIngredients = it },
            dietary = fDietary, onDietary = { fDietary = it },
            veg = fVeg, onVeg = { fVeg = it },
            featured = fFeatured, onFeatured = { fFeatured = it },
            variants = fVariants,
            addonGroups = fAddonGroups,
            error = formError,
            saving = formSaving,
            onBack = { showItemForm = false },
            onSave = { saveItemForm() },
        )
        return
    }
    if (showCouponForm) {
        CouponFormScreen(
            isEditing = editingCouponId != null,
            code = cCode, onCode = { cCode = it.uppercase() },
            campaign = cCampaign, onCampaign = { cCampaign = it },
            desc = cDesc, onDesc = { cDesc = it },
            typeIndex = if (cType == "flat") 1 else 0, onTypeIndex = { cType = if (it == 1) "flat" else "percent" },
            value = cValue, onValue = { cValue = it },
            maxDisc = cMaxDisc, onMaxDisc = { cMaxDisc = it },
            minOrder = cMinOrder, onMinOrder = { cMinOrder = it },
            starts = cStarts, onStarts = { cStarts = it },
            ends = cEnds, onEnds = { cEnds = it },
            usageLimit = cUsageLimit, onUsageLimit = { cUsageLimit = it },
            maxPerCust = cMaxPerCust, onMaxPerCust = { cMaxPerCust = it },
            active = cActive, onActive = { cActive = it },
            error = formError,
            saving = formSaving,
            onBack = { showCouponForm = false },
            onSave = { saveCouponForm() },
        )
        return
    }

    val headerListState = rememberLazyListState()
    val headerCollapse = rememberHeaderCollapseProgress(headerListState)
    var unifiedProfile by remember { mutableStateOf<ProfileUi?>(null) }
    var partnerReviews by remember { mutableStateOf<com.foodbuzz.data.ReviewsData?>(null) }
    LaunchedEffect(Unit) {
        runCatching { unifiedProfile = ProfileRepository.load(email) }
        runCatching { partnerReviews = ApiClient.fetchPartnerReviews() }
    }

    var support by remember { mutableStateOf(false) }
    if (support) {
        androidx.activity.compose.BackHandler(enabled = isActive) { support = false }
        SupportCenterScreen(onBack = { support = false }, isActive = isActive)
        return
    }

    Column(modifier = Modifier.fillMaxSize().background(CreamBg)) {
        MaroonHeader(
            subtitle = if (restaurant?.businessType == "grocery") tr(R.string.msg_grocery_shop, "Grocery Shop") else stringResource(R.string.business_partner),
            collapseProgress = headerCollapse,
        )
        AccountHeaderCard(
            email = email,
            roleLabel = if (restaurant?.businessType == "grocery") tr(R.string.msg_grocery_shop_partner, "Grocery shop partner") else tr(R.string.msg_business_partner_1142, "Business partner"),
            avatarIconRes = FoodBuzzIcons.Person,
            avatarUrl = unifiedProfile?.avatarUrl,
            avatarName = unifiedProfile?.displayName,
            trailing = {
                if (onSwitchWorkspace != null) SwitchWorkspacePill(onSwitchWorkspace) else LogoutPill(onLogout)
            },
        )
        Box(modifier = Modifier.padding(horizontal = 16.dp)) { ErrorText(error) }
        Spacer(Modifier.height(12.dp))

        when {
            loading -> Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                BrandLoader()
            }
            notPartner -> Column(modifier = Modifier.weight(1f).padding(16.dp)) {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(20.dp),
                    colors = CardDefaults.cardColors(containerColor = Color.White),
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text(stringResource(R.string.msg_no_restaurant_linked), fontWeight = FontWeight.Bold)
                        Text(
                            stringResource(R.string.msg_this_account_isn_t_linked_to_a_foodbuzz_business_yet),
                        )
                    }
                }
            }
            restaurant != null -> {
                val rest = restaurant!!
                val isGroceryShop = rest.businessType == "grocery"

                @Composable
                fun OrdersTabsRow() {
                    Row(horizontalArrangement = Arrangement.spacedBy(Buzz.gap), modifier = Modifier.fillMaxWidth()) {
                        Box(
                            modifier = Modifier
                                .weight(1.15f)
                                .clip(Buzz.pill)
                                .background(if (!showHistory) Maroon else Color.White)
                                .clickable { showHistory = false }
                                .padding(vertical = 12.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                FoodBuzzIcon(FoodBuzzIcons.Receipt, tint = if (!showHistory) Color.White else Color(0xFF4A4450), size = 15.dp)
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    stringResource(R.string.msg_active_orders_43),
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = if (!showHistory) Color.White else Color(0xFF4A4450),
                                )
                            }
                        }
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(Buzz.pill)
                                .background(if (showHistory) Maroon else Color.White)
                                .clickable { showHistory = true }
                                .padding(vertical = 12.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                FoodBuzzIcon(FoodBuzzIcons.Refresh, tint = if (showHistory) Color.White else Color(0xFF4A4450), size = 15.dp)
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    stringResource(R.string.history),
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = if (showHistory) Color.White else Color(0xFF4A4450),
                                )
                            }
                        }
                        Box(
                            modifier = Modifier
                                .clip(Buzz.pill)
                                .background(Color.White)
                                .clickable { scope.launch { loading = true; loadAll() } }
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                        ) {
                            Text(stringResource(R.string.msg_refresh), fontSize = 12.5.sp, fontWeight = FontWeight.Bold, color = Color(0xFFD97706))
                        }
                    }
                }

                @Composable
                fun OrdersList() {
                    if (orders.isEmpty()) {
                        EmptyState(
                            iconRes = if (showHistory) FoodBuzzIcons.Receipt else FoodBuzzIcons.Store,
                            title = if (showHistory) tr(R.string.msg_no_past_orders_yet, "No past orders yet.") else tr(R.string.msg_no_active_orders_right_now, "No active orders right now."),
                            subtitle = if (showHistory) tr(R.string.msg_completed_and_cancelled_orders_will_show_up_here, "Completed and cancelled orders will show up here.")
                            else tr(R.string.msg_new_orders_will_appear_here_when_customers_place_the, "New orders will appear here when customers place them."),
                        )
                    } else {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            orders.forEach { order ->
                                PartnerOrderCard(
                                    order = order,
                                    isActive = isActive,
                                    busy = busyId == order.id,
                                    riderName = riderInputs[order.id]?.first ?: order.restaurantRiderName.orEmpty(),
                                    riderPhone = riderInputs[order.id]?.second ?: order.restaurantRiderPhone.orEmpty(),
                                    onRiderChange = { name, phone ->
                                        riderInputs = riderInputs + (order.id to (name to phone))
                                    },
                                    trackingLink = trackingLinks[order.id],
                                    onAction = { action -> transition(order.id, action) },
                                    onAssignRider = { name, phone ->
                                        transition(order.id, "assign-rider", name, phone)
                                    },
                                    onTrackingLink = {
                                        scope.launch {
                                            runCatching { ApiClient.generateTrackingLink(order.id) }
                                                .onSuccess { path -> trackingLinks = trackingLinks + (order.id to path) }
                                                .onFailure { e ->
                                                    error = (e as? ApiException)?.let { friendlyError(it.code) } ?: e.message
                                                }
                                        }
                                    },
                                )
                            }
                        }
                    }
                }

                val filteredMenuItems = menuItems.filter { item ->
                    (menuFilter == "all" || item.derivedStatus == menuFilter) &&
                        (menuSearch.isBlank() || item.name.contains(menuSearch, ignoreCase = true))
                }
                val filteredCoupons = coupons.filter { coupon ->
                    couponFilter == "all" || coupon.status == couponFilter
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
                LazyColumn(
                    state = headerListState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    when {
                        isGroceryShop && tab == 0 -> item {
                            GroceryDashboardScreen(
                                shopName = rest.name,
                                shopImageUrl = rest.imageUrl,
                                isOpen = rest.isOpen,
                                isActive = isActive,
                                onToggleOpen = { setOpen(it) },
                                commissionPercent = rest.commissionPercent,
                                deliveryMode = rest.deliveryMode,
                                ratingAvg = rest.ratingAvg,
                                ratingCount = rest.ratingCount,
                                totalProducts = menuItems.size,
                                orders = groceryOrders,
                                busyId = busyId,
                                onOrderAction = { orderId, action -> transition(orderId, action) },
                                onAssignRider = { orderId, name, phone -> transition(orderId, "assign-rider", name, phone) },
                                // Reload everything without the full-screen
                                // loader so current content stays visible.
                                onRefresh = { scope.launch { loadAll() } },
                            )
                        }
                        isGroceryShop && tab == 1 -> item {
                            GroceryOrdersScreen(
                                orders = groceryOrders,
                                busyId = busyId,
                                isActive = isActive,
                                onAction = { orderId, action -> transition(orderId, action) },
                                onAssignRider = { orderId, name, phone -> transition(orderId, "assign-rider", name, phone) },
                                onRefresh = { scope.launch { loadGroceryOrders(supersede = true) } },
                            )
                        }
                        isGroceryShop && tab == 2 -> item {
                            GroceryProductsScreen(
                                items = menuItems,
                                categories = categories,
                                onAddProduct = { groceryEditingItem = null; groceryFormError = null; showGroceryForm = true },
                                onOpenCategories = { showGroceryCategories = true },
                                onEditItem = { item -> groceryEditingItem = item; groceryFormError = null; showGroceryForm = true },
                                onToggleHidden = { item ->
                                    scope.launch {
                                        runCatching {
                                            ApiClient.patchPartnerMenuItemFull(item.id, JSONObject().put("isHidden", !item.isHidden))
                                            refreshMenu()
                                        }.onFailure { e -> groceryCategoryError(e) }
                                    }
                                },
                                onDeleteItem = { item -> confirmDeleteItem = item },
                                onUpdateStock = { item, qty ->
                                    scope.launch {
                                        runCatching {
                                            ApiClient.patchPartnerMenuItemFull(item.id, JSONObject().put("stockQuantity", qty))
                                            refreshMenu()
                                        }.onFailure { e -> groceryCategoryError(e) }
                                    }
                                },
                            )
                        }
                        isGroceryShop && tab == 3 -> item {
                            GroceryReportsScreen(
                                reports = groceryReports,
                                selectedDays = groceryReportDays,
                                onRangeChange = { days ->
                                    groceryReportDays = days
                                    scope.launch {
                                        runCatching { groceryReports = ApiClient.fetchPartnerReports(days) }
                                    }
                                },
                                loading = groceryReports == null,
                            )
                        }
                        else -> when (tab) {
                        0 -> {
                            item {
                                // ── Maroon restaurant card ───────────────────
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(24.dp))
                                        .background(MaroonGradient)
                                        .padding(14.dp),
                                ) {
                                    FoodBuzzIcon(
                                        FoodBuzzIcons.Fork,
                                        tint = Color.White.copy(alpha = 0.22f),
                                        size = 66.dp,
                                        modifier = Modifier.align(Alignment.BottomEnd),
                                    )
                                    Row(verticalAlignment = Alignment.Top) {
                                        Box(
                                            modifier = Modifier
                                                .size(92.dp)
                                                .clip(RoundedCornerShape(16.dp))
                                                .background(Brush.horizontalGradient(listOf(Color(0xFF5B21B6), Color(0xFF7C2D12)))),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            FoodBuzzIcon(FoodBuzzIcons.Food, tint = Color.White, size = 44.dp)
                                            if (!rest.imageUrl.isNullOrBlank()) {
                                                AsyncImage(
                                                    model = com.foodbuzz.data.ApiClient.absoluteImageUrl(rest.imageUrl),
                                                    contentDescription = rest.name,
                                                    contentScale = ContentScale.Crop,
                                                    modifier = Modifier.fillMaxSize(),
                                                )
                                            }
                                        }
                                        Spacer(Modifier.width(12.dp))
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(rest.name, fontSize = 20.sp, fontWeight = FontWeight.ExtraBold, color = Color.White)
                                            Spacer(Modifier.height(3.dp))
                                            Text(
                                                if (rest.businessType == "grocery") tr(R.string.msg_grocery_shop_stacks_grocery_products, "Grocery Shop · stacks grocery products") else tr(R.string.msg_restaurant_food_menu, "Restaurant · food menu"),
                                                fontSize = 12.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                color = Color.White.copy(alpha = 0.85f),
                                            )
                                            Spacer(Modifier.height(4.dp))
                                            Row(verticalAlignment = Alignment.CenterVertically) {
                                                Box(
                                                    modifier = Modifier
                                                        .clip(Buzz.pill)
                                                        .background(if (rest.isOpen) Color(0xFFD9F5E3) else Color(0xFFFDE3E5))
                                                        .padding(horizontal = 10.dp, vertical = 4.dp),
                                                ) {
                                                    Text(
                                                        "● ${if (rest.isOpen) tr(R.string.msg_open, "Open") else tr(R.string.msg_closed, "Closed")}",
                                                        fontSize = 12.sp,
                                                        fontWeight = FontWeight.Bold,
                                                        color = if (rest.isOpen) Color(0xFF15803D) else Buzz.error,
                                                    )
                                                }
                                            }
                                            Spacer(Modifier.height(8.dp))
                                            Row(verticalAlignment = Alignment.CenterVertically) {
                                                FoodBuzzIcon(FoodBuzzIcons.Scooter, tint = BrandGold, size = 15.dp)
                                                Spacer(Modifier.width(6.dp))
                                                Text(
                                                    stringResource(R.string.msg_delivery_1, if (rest.deliveryMode == "restaurant") tr(R.string.msg_your_riders, "Your riders") else tr(R.string.msg_on, "On")),
                                                    fontSize = 13.sp,
                                                    color = Color.White.copy(alpha = 0.92f),
                                                )
                                            }
                                            Spacer(Modifier.height(3.dp))
                                            Row(verticalAlignment = Alignment.CenterVertically) {
                                                FoodBuzzIcon(FoodBuzzIcons.Coins, tint = BrandGold, size = 15.dp)
                                                Spacer(Modifier.width(6.dp))
                                                Text(
                                                    stringResource(R.string.msg_commission_1, rest.commissionPercent),
                                                    fontSize = 13.sp,
                                                    color = Color.White.copy(alpha = 0.92f),
                                                )
                                            }
                                            Spacer(Modifier.height(3.dp))
                                            Row(verticalAlignment = Alignment.CenterVertically) {
                                                FoodBuzzIcon(FoodBuzzIcons.Store, tint = BrandGold, size = 15.dp)
                                                Spacer(Modifier.width(6.dp))
                                                Text(
                                                    partnerModeLabel(rest.deliveryMode),
                                                    fontSize = 13.sp,
                                                    color = Color.White.copy(alpha = 0.92f),
                                                )
                                            }
                                        }
                                        Switch(
                                            checked = rest.isOpen,
                                            onCheckedChange = { setOpen(it) },
                                            colors = SwitchDefaults.colors(
                                                checkedTrackColor = Color(0xFF22C55E),
                                                checkedThumbColor = Color.White,
                                                uncheckedTrackColor = Color.White.copy(alpha = 0.35f),
                                                uncheckedThumbColor = Color.White,
                                            ),
                                        )
                                    }
                                }
                            }
                            item {
                                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                                    StatTile(
                                        modifier = Modifier.weight(1f),
                                        iconRes = FoodBuzzIcons.Bag,
                                        value = "$activeOrdersCount",
                                        label = tr(R.string.msg_active_orders_255, "Active orders"),
                                        background = Buzz.rose,
                                        iconBackground = Color(0xFFF8CDD2),
                                    )
                                    StatTile(
                                        modifier = Modifier.weight(1f),
                                        iconRes = FoodBuzzIcons.Check, iconTint = Color(0xFF15803D),
                                        value = "$deliveredTotal",
                                        label = tr(R.string.msg_delivered, "Delivered"),
                                        background = Color(0xFFE3F7EC),
                                        iconBackground = Color(0xFFBDEBCB),
                                    )
                                    StatTile(
                                        modifier = Modifier.weight(1f),
                                        iconRes = FoodBuzzIcons.Bell,
                                        value = "${menuItems.size}",
                                        label = tr(R.string.msg_menu_items, "Menu items"),
                                        background = Buzz.warm,
                                        iconBackground = Color(0xFFFCE3AC),
                                    )
                                }
                            }
                            item { OrdersTabsRow() }
                            item { OrdersList() }
                            item {
                                // ── Menu promo card ──────────────────────────
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(20.dp))
                                        .background(Color(0xFFFFF1DE))
                                        .padding(16.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    FoodBuzzIcon(FoodBuzzIcons.Receipt, tint = Maroon, size = 54.dp)
                                    Spacer(Modifier.width(14.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            if (restaurant?.businessType == "grocery") tr(R.string.msg_products, "Products") else tr(R.string.msg_menu, "Menu"),
                                            fontSize = 17.sp,
                                            fontWeight = FontWeight.ExtraBold,
                                        )
                                        Text(
                                            if (menuItems.isEmpty()) tr(R.string.msg_no_menu_items_yet_add_them_from_the_web_dashboard, "No menu items yet — add them from the web dashboard.")
                                            else tr(R.string.msg_1_items_live_tap_menu_below_to_manage_prices_availab, "%1\$s items live — tap Menu below to manage prices & availability.", menuItems.size),
                                            fontSize = 13.sp,
                                            color = BuzzSecondary,
                                            lineHeight = 18.sp,
                                        )
                                        Spacer(Modifier.height(10.dp))
                                        Box(
                                            modifier = Modifier
                                                .clip(Buzz.pill)
                                                .background(Maroon)
                                                .clickable { tab = 2 }
                                                .padding(horizontal = 16.dp, vertical = 11.dp),
                                        ) {
                                            Text(
                                                if (menuItems.isEmpty()) tr(R.string.msg_add_menu_items, "⊕ Add Menu Items") else tr(R.string.msg_manage_menu, "Manage Menu"),
                                                fontSize = 13.sp,
                                                fontWeight = FontWeight.Bold,
                                                color = Color.White,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                        1 -> {
                            item { OrdersTabsRow() }
                            item { OrdersList() }
                        }
                        2 -> {
                            item {
                                SegmentedPills(
                                    labels = listOf(tr(R.string.msg_food, "Food"), tr(R.string.msg_coupons, "Coupons"), tr(R.string.msg_categories, "Categories")),
                                    selected = menuSection,
                                    onSelect = { menuSection = it },
                                )
                            }
                            when (menuSection) {
                                0 -> {
                                    item {
                                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                                            StatTile(modifier = Modifier.weight(1f), iconRes = FoodBuzzIcons.Receipt, value = "${menuItems.size}", label = stringResource(R.string.total_items), background = Buzz.rose, iconBackground = Color(0xFFF8CDD2))
                                            StatTile(modifier = Modifier.weight(1f), iconRes = FoodBuzzIcons.Check, iconTint = Color(0xFF15803D), value = "${menuItems.count { it.derivedStatus == "available" }}", label = stringResource(R.string.available), background = Color(0xFFE3F7EC), iconBackground = Color(0xFFBDEBCB))
                                        }
                                    }
                                    item {
                                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                                            StatTile(modifier = Modifier.weight(1f), iconRes = FoodBuzzIcons.Blocked, iconTint = Buzz.error, value = "${menuItems.count { it.derivedStatus == "out_of_stock" }}", label = stringResource(R.string.out_of_stock), background = Buzz.warm, iconBackground = Color(0xFFFCE3AC))
                                            StatTile(modifier = Modifier.weight(1f), iconRes = FoodBuzzIcons.EyeOff, iconTint = Color(0xFF6B6159), value = "${menuItems.count { it.derivedStatus == "hidden" }}", label = stringResource(R.string.hidden), background = Color(0xFFF0E9FD), iconBackground = Color(0xFFDDD0FA))
                                        }
                                    }
                                    item {
                                        OutlinedTextField(
                                            value = menuSearch,
                                            onValueChange = { menuSearch = it },
                                            placeholder = { Text(stringResource(R.string.msg_search_food_by_name)) },
                                            leadingIcon = { FoodBuzzIcon(FoodBuzzIcons.Search, tint = BuzzSecondary, size = 19.dp) },
                                            singleLine = true,
                                            shape = Buzz.pill,
                                            modifier = Modifier.fillMaxWidth(),
                                        )
                                    }
                                    item {
                                        LazyRow(horizontalArrangement = Arrangement.spacedBy(Buzz.gap)) {
                                            val filters = listOf(
                                                "all" to tr(R.string.msg_all_1, "All · %1\$s", menuItems.size),
                                                "available" to tr(R.string.msg_available_1, "Available · %1\$s", menuItems.count { it.derivedStatus == "available" }),
                                                "out_of_stock" to tr(R.string.msg_out_of_stock_1, "Out of stock · %1\$s", menuItems.count { it.derivedStatus == "out_of_stock" }),
                                                "hidden" to tr(R.string.msg_hidden_1, "Hidden · %1\$s", menuItems.count { it.derivedStatus == "hidden" }),
                                            )
                                            items(filters, key = { it.first }) { (key, label) ->
                                                Box(
                                                    modifier = Modifier
                                                        .clip(Buzz.pill)
                                                        .background(if (menuFilter == key) Maroon else Color.White)
                                                        .border(1.dp, if (menuFilter == key) Maroon else Buzz.outline, Buzz.pill)
                                                        .clickable { menuFilter = key }
                                                        .padding(horizontal = 14.dp, vertical = 9.dp),
                                                ) {
                                                    Text(
                                                        label,
                                                        fontSize = 12.5.sp,
                                                        fontWeight = FontWeight.Bold,
                                                        color = if (menuFilter == key) Color.White else Color(0xFF4A4450),
                                                    )
                                                }
                                            }
                                        }
                                    }
                                    item {
                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clip(Buzz.pill)
                                                .background(MaroonGradient)
                                                .clickable { openNewItem() }
                                                .padding(vertical = 14.dp),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Text(stringResource(R.string.msg_add_new_food), fontSize = 14.5.sp, fontWeight = FontWeight.ExtraBold, color = Color.White)
                                        }
                                    }
                                    if (filteredMenuItems.isEmpty()) {
                                        item {
                                            EmptyState(
                                                iconRes = FoodBuzzIcons.Food,
                                                title = if (menuItems.isEmpty()) tr(R.string.msg_no_menu_items_yet, "No menu items yet.") else tr(R.string.msg_no_items_match, "No items match."),
                                                subtitle = if (menuItems.isEmpty()) tr(R.string.msg_tap_add_new_food_to_create_your_first_dish_with_phot, "Tap Add New Food to create your first dish with photo, price, variants and add-ons.")
                                                else tr(R.string.msg_try_another_search_or_filter, "Try another search or filter."),
                                            )
                                        }
                                    }
                                    items(filteredMenuItems, key = { it.id }) { item ->
                                        BuzzCard(
                                            modifier = Modifier.fillMaxWidth(),
                                            shape = RoundedCornerShape(20.dp),
                                        ) {
                                            Column(modifier = Modifier.padding(12.dp)) {
                                                Row(verticalAlignment = Alignment.Top) {
                                                    Box(
                                                        modifier = Modifier.size(64.dp).clip(RoundedCornerShape(16.dp)).background(Color(0xFFF8EFD9)),
                                                        contentAlignment = Alignment.Center,
                                                    ) {
                                                        FoodBuzzIcon(categoryIconResForText(item.name), tint = Maroon, size = 34.dp)
                                                        item.imageUrl?.let { url ->
                                                            AsyncImage(
                                                                model = com.foodbuzz.data.ApiClient.absoluteImageUrl(url),
                                                                contentDescription = item.name,
                                                                contentScale = ContentScale.Crop,
                                                                modifier = Modifier.fillMaxSize().clip(RoundedCornerShape(16.dp)),
                                                            )
                                                        }
                                                    }
                                                    Spacer(Modifier.width(12.dp))
                                                    Column(modifier = Modifier.weight(1f)) {
                                                        Text(item.name, fontWeight = FontWeight.Bold, fontSize = 15.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                                        Text(
                                                            categories.firstOrNull { it.id == item.categoryId }?.name ?: tr(R.string.msg_uncategorized, "Uncategorized"),
                                                            fontSize = 12.5.sp,
                                                            color = BuzzSecondary,
                                                        )
                                                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 3.dp)) {
                                                            Text(formatTaka(item.pricePoisha), fontWeight = FontWeight.ExtraBold, color = Color(0xFFD97706))
                                                            item.compareAtPoisha?.takeIf { it > item.pricePoisha }?.let { cmp ->
                                                                Spacer(Modifier.width(7.dp))
                                                                Text(
                                                                    formatTaka(cmp),
                                                                    fontSize = 12.5.sp,
                                                                    color = Color(0xFF9A909D),
                                                                    textDecoration = androidx.compose.ui.text.style.TextDecoration.LineThrough,
                                                                )
                                                            }
                                                            if (item.isVeg) {
                                                                Spacer(Modifier.width(7.dp))
                                                                Text(stringResource(R.string.msg_veg), fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, color = Color(0xFF15803D))
                                                            }
                                                        }
                                                    }
                                                    Box(
                                                        modifier = Modifier
                                                            .clip(Buzz.pill)
                                                            .background(
                                                                when (item.derivedStatus) {
                                                                    "available" -> Color(0xFFDCFCE7)
                                                                    "out_of_stock" -> Buzz.warm
                                                                    else -> Color(0xFFF1EDE8)
                                                                },
                                                            )
                                                            .clickable { cycleItemStatus(item) }
                                                            .padding(horizontal = 10.dp, vertical = 5.dp),
                                                    ) {
                                                        Text(
                                                            when (item.derivedStatus) {
                                                                "available" -> tr(R.string.msg_available_1168, "● Available")
                                                                "out_of_stock" -> tr(R.string.msg_out_of_stock_1169, "● Out of stock")
                                                                else -> tr(R.string.msg_hidden_1170, "● Hidden")
                                                            },
                                                            fontSize = 11.5.sp,
                                                            fontWeight = FontWeight.Bold,
                                                            color = when (item.derivedStatus) {
                                                                "available" -> Color(0xFF15803D)
                                                                "out_of_stock" -> Color(0xFF92400E)
                                                                else -> Color(0xFF6B6159)
                                                            },
                                                        )
                                                    }
                                                }
                                                Row(horizontalArrangement = Arrangement.spacedBy(Buzz.tight), modifier = Modifier.padding(top = 4.dp)) {
                                                    TextButton(onClick = { openEditItem(item) }) {
                                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                                        FoodBuzzIcon(FoodBuzzIcons.Edit, tint = Color(0xFFD97706), size = 15.dp)
                                                        Spacer(Modifier.width(5.dp))
                                                        Text(stringResource(R.string.msg_edit), fontSize = 13.sp, fontWeight = FontWeight.Bold, color = Color(0xFFD97706))
                                                    }
                                                    }
                                                    TextButton(onClick = {
                                                        scope.launch {
                                                            runCatching { ApiClient.duplicatePartnerMenuItem(item.id); refreshMenu() }
                                                                .onFailure { e -> error = (e as? ApiException)?.let { friendlyError(it.code) } ?: e.message }
                                                        }
                                                    }) { Text(stringResource(R.string.msg_duplicate), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = BuzzInk) }
                                                    Spacer(Modifier.weight(1f))
                                                    TextButton(onClick = { confirmDeleteItem = item }) {
                                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                                        FoodBuzzIcon(FoodBuzzIcons.Trash, tint = Color(0xFFDC2626), size = 15.dp)
                                                        Spacer(Modifier.width(4.dp))
                                                        Text(stringResource(R.string.delete), fontSize = 13.sp, fontWeight = FontWeight.Bold, color = Color(0xFFDC2626))
                                                    }
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                                1 -> {
                                    item {
                                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                                            StatTile(modifier = Modifier.weight(1f), iconRes = FoodBuzzIcons.Ticket, value = "${coupons.size}", label = tr(R.string.msg_total_coupons, "Total coupons"), background = Buzz.rose, iconBackground = Color(0xFFF8CDD2))
                                            StatTile(modifier = Modifier.weight(1f), iconRes = FoodBuzzIcons.Check, iconTint = Color(0xFF15803D), value = "${coupons.count { it.status == "active" }}", label = stringResource(R.string.active), background = Color(0xFFE3F7EC), iconBackground = Color(0xFFBDEBCB))
                                        }
                                    }
                                    item {
                                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                                            StatTile(modifier = Modifier.weight(1f), iconRes = FoodBuzzIcons.Clock, value = "${coupons.count { it.status == "scheduled" }}", label = tr(R.string.msg_scheduled, "Scheduled"), background = Buzz.warm, iconBackground = Color(0xFFFCE3AC))
                                            StatTile(modifier = Modifier.weight(1f), iconRes = FoodBuzzIcons.Pause, value = "${coupons.count { it.status == "paused" }}", label = tr(R.string.msg_paused, "Paused"), background = Color(0xFFF0E9FD), iconBackground = Color(0xFFDDD0FA))
                                        }
                                    }
                                    item {
                                        Text(
                                            stringResource(R.string.msg_1_redemptions_2_discounts_given_3_expired, coupons.sumOf { it.usedCount }, formatTaka(coupons.sumOf { it.discountGivenPoisha }), coupons.count { it.status == "expired" }),
                                            fontSize = 13.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = BuzzSecondary,
                                        )
                                    }
                                    item {
                                        LazyRow(horizontalArrangement = Arrangement.spacedBy(Buzz.gap)) {
                                            val tabs = listOf("all" to tr(R.string.msg_all_coupons, "All Coupons"), "active" to tr(R.string.msg_active_70, "Active"), "scheduled" to tr(R.string.msg_scheduled, "Scheduled"), "expired" to tr(R.string.msg_expired, "Expired"), "paused" to tr(R.string.msg_paused, "Paused"))
                                            items(tabs, key = { it.first }) { (key, label) ->
                                                Box(
                                                    modifier = Modifier
                                                        .clip(Buzz.pill)
                                                        .background(if (couponFilter == key) Maroon else Color.White)
                                                        .border(1.dp, if (couponFilter == key) Maroon else Buzz.outline, Buzz.pill)
                                                        .clickable { couponFilter = key }
                                                        .padding(horizontal = 14.dp, vertical = 9.dp),
                                                ) {
                                                    Text(
                                                        label,
                                                        fontSize = 12.5.sp,
                                                        fontWeight = FontWeight.Bold,
                                                        color = if (couponFilter == key) Color.White else Color(0xFF4A4450),
                                                    )
                                                }
                                            }
                                        }
                                    }
                                    item {
                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clip(Buzz.pill)
                                                .background(MaroonGradient)
                                                .clickable { openNewCoupon() }
                                                .padding(vertical = 14.dp),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Text(stringResource(R.string.msg_create_coupon_1175), fontSize = 14.5.sp, fontWeight = FontWeight.ExtraBold, color = Color.White)
                                        }
                                    }
                                    if (filteredCoupons.isEmpty()) {
                                        item {
                                            EmptyState(
                                                iconRes = FoodBuzzIcons.Ticket,
                                                title = if (coupons.isEmpty()) tr(R.string.msg_no_coupons_yet, "No coupons yet.") else tr(R.string.msg_no_coupons_in_this_tab, "No coupons in this tab."),
                                                subtitle = if (coupons.isEmpty()) tr(R.string.msg_create_your_first_restaurant_coupon_it_appears_on_yo, "Create your first restaurant coupon — it appears on your menu page for customers to copy.")
                                                else tr(R.string.msg_try_another_tab, "Try another tab."),
                                            )
                                        }
                                    }
                                    items(filteredCoupons, key = { it.id }) { coupon ->
                                        BuzzCard(
                                            modifier = Modifier.fillMaxWidth(),
                                            shape = RoundedCornerShape(20.dp),
                                        ) {
                                            Column(modifier = Modifier.padding(14.dp)) {
                                                Row(verticalAlignment = Alignment.Top) {
                                                    Box(
                                                        modifier = Modifier.size(48.dp).clip(RoundedCornerShape(14.dp)).background(Buzz.rose),
                                                        contentAlignment = Alignment.Center,
                                                    ) {
                                                        FoodBuzzIcon(FoodBuzzIcons.Ticket, tint = Maroon, size = 26.dp)
                                                    }
                                                    Spacer(Modifier.width(12.dp))
                                                    Column(modifier = Modifier.weight(1f)) {
                                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                                            Text(coupon.code, fontWeight = FontWeight.ExtraBold, fontSize = 16.sp, color = MaroonDark, modifier = Modifier.weight(1f))
                                                            Box(
                                                                modifier = Modifier
                                                                    .clip(Buzz.pill)
                                                                    .background(
                                                                        when (coupon.status) {
                                                                            "active" -> Color(0xFFDCFCE7)
                                                                            "scheduled" -> Buzz.warm
                                                                            "expired" -> Color(0xFFF1EDE8)
                                                                            else -> Buzz.rose
                                                                        },
                                                                    )
                                                                    .padding(horizontal = 9.dp, vertical = 4.dp),
                                                            ) {
                                                                Text(
                                                                    coupon.status.pretty(),
                                                                    fontSize = 11.5.sp,
                                                                    fontWeight = FontWeight.Bold,
                                                                    color = when (coupon.status) {
                                                                        "active" -> Color(0xFF15803D)
                                                                        "scheduled" -> Color(0xFF92400E)
                                                                        "expired" -> Color(0xFF6B6159)
                                                                        else -> Buzz.error
                                                                    },
                                                                )
                                                            }
                                                        }
                                                        coupon.campaignName?.let {
                                                            Text(it, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = BuzzInk)
                                                        }
                                                        Text(
                                                            couponSummaryText(coupon),
                                                            fontSize = 13.sp,
                                                            color = BuzzSecondary,
                                                        )
                                                        Text(
                                                            stringResource(R.string.msg_uses_1_2_3_given, coupon.usedCount, coupon.usageLimit?.let { "/$it" } ?: "", formatTaka(coupon.discountGivenPoisha)) +
                                                                (coupon.endsAt?.let { tr(R.string.msg_ends_1, "Ends %1\$s", formatTime(it)) } ?: tr(R.string.msg_no_expiry, "No expiry")),
                                                            fontSize = 12.5.sp,
                                                            color = Color(0xFF9A909D),
                                                        )
                                                    }
                                                }
                                                Row(horizontalArrangement = Arrangement.spacedBy(Buzz.tight), modifier = Modifier.padding(top = 4.dp)) {
                                                    TextButton(onClick = { analyticsCoupon = coupon }) {
                                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                                        FoodBuzzIcon(FoodBuzzIcons.Chart, tint = Color(0xFFD97706), size = 15.dp)
                                                        Spacer(Modifier.width(5.dp))
                                                        Text(stringResource(R.string.msg_analytics), fontSize = 13.sp, fontWeight = FontWeight.Bold, color = Color(0xFFD97706))
                                                    }
                                                    }
                                                    TextButton(onClick = { openEditCoupon(coupon) }) {
                                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                                        FoodBuzzIcon(FoodBuzzIcons.Edit, tint = Maroon, size = 15.dp)
                                                        Spacer(Modifier.width(5.dp))
                                                        Text(stringResource(R.string.msg_edit), fontSize = 13.sp, fontWeight = FontWeight.Bold, color = BuzzInk)
                                                    }
                                                    }
                                                    TextButton(onClick = {
                                                        scope.launch {
                                                            runCatching {
                                                                ApiClient.patchPartnerCoupon(coupon.id, JSONObject().put("isActive", !coupon.isActive))
                                                                refreshCoupons()
                                                            }.onFailure { e -> error = (e as? ApiException)?.let { friendlyError(it.code) } ?: e.message }
                                                        }
                                                    }) {
                                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                                            FoodBuzzIcon(if (coupon.isActive) FoodBuzzIcons.Pause else FoodBuzzIcons.Play, tint = Color(0xFF4A4450), size = 15.dp)
                                                            Spacer(Modifier.width(5.dp))
                                                            Text(if (coupon.isActive) tr(R.string.msg_pause, "Pause") else tr(R.string.msg_resume, "Resume"), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Color(0xFF4A4450))
                                                        }
                                                    }
                                                    Spacer(Modifier.weight(1f))
                                                    TextButton(onClick = { confirmDeleteCoupon = coupon }) {
                                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                                        FoodBuzzIcon(FoodBuzzIcons.Trash, tint = Color(0xFFDC2626), size = 15.dp)
                                                        Spacer(Modifier.width(4.dp))
                                                        Text(stringResource(R.string.delete), fontSize = 13.sp, fontWeight = FontWeight.Bold, color = Color(0xFFDC2626))
                                                    }
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                                else -> {
                                    item {
                                        BuzzCard(
                                            modifier = Modifier.fillMaxWidth(),
                                            shape = RoundedCornerShape(20.dp),
                                        ) {
                                            Column(modifier = Modifier.padding(14.dp)) {
                                                Text(stringResource(R.string.msg_add_category_1184), fontWeight = FontWeight.Bold, fontSize = 15.sp)
                                                Spacer(Modifier.height(8.dp))
                                                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                                                    OutlinedTextField(
                                                        value = newCategoryName,
                                                        onValueChange = { newCategoryName = it },
                                                        placeholder = { Text(stringResource(R.string.msg_e_g_biryani_drinks)) },
                                                        singleLine = true,
                                                        shape = RoundedCornerShape(14.dp),
                                                        modifier = Modifier.weight(1f),
                                                    )
                                                    Box(
                                                        modifier = Modifier
                                                            .clip(Buzz.pill)
                                                            .background(Maroon)
                                                            .clickable(enabled = newCategoryName.isNotBlank()) {
                                                                val n = newCategoryName.trim()
                                                                newCategoryName = ""
                                                                scope.launch {
                                                                    runCatching { ApiClient.createPartnerCategory(n); refreshMenu() }
                                                                        .onFailure { e -> error = (e as? ApiException)?.let { friendlyError(it.code) } ?: e.message }
                                                                }
                                                            }
                                                            .padding(horizontal = 16.dp, vertical = 12.dp),
                                                    ) {
                                                        Text(stringResource(R.string.msg_add), fontSize = 13.5.sp, fontWeight = FontWeight.Bold, color = Color.White)
                                                    }
                                                }
                                            }
                                        }
                                    }
                                    if (categories.isEmpty()) {
                                        item {
                                            EmptyState(
                                                iconRes = FoodBuzzIcons.Grid,
                                                title = tr(R.string.msg_no_categories_yet, "No categories yet."),
                                                subtitle = tr(R.string.msg_add_categories_like_biryani_or_drinks_to_organize_yo, "Add categories like Biryani or Drinks to organize your menu."),
                                            )
                                        }
                                    }
                                    items(categories, key = { it.id }) { cat ->
                                        val count = menuItems.count { it.categoryId == cat.id }
                                        BuzzCard(
                                            modifier = Modifier.fillMaxWidth(),
                                            shape = Buzz.card,
                                        ) {
                                            Row(modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                                                FoodBuzzIcon(FoodBuzzIcons.Grid, tint = Maroon, size = 22.dp)
                                                Spacer(Modifier.width(10.dp))
                                                Column(modifier = Modifier.weight(1f)) {
                                                    Text(cat.name, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                                                    Text(stringResource(R.string.msg_1_items, count), fontSize = 12.5.sp, color = BuzzSecondary)
                                                }
                                                TextButton(
                                                    enabled = count == 0,
                                                    onClick = {
                                                        scope.launch {
                                                            runCatching { ApiClient.deletePartnerCategory(cat.id); refreshMenu() }
                                                                .onFailure { e -> error = (e as? ApiException)?.let { friendlyError(it.code) } ?: e.message }
                                                        }
                                                    },
                                                ) { Row(verticalAlignment = Alignment.CenterVertically) {
                                                    FoodBuzzIcon(FoodBuzzIcons.Trash, tint = if (count == 0) Color(0xFFDC2626) else Color(0xFFC9BFB4), size = 15.dp)
                                                    Spacer(Modifier.width(4.dp))
                                                    Text(stringResource(R.string.delete), fontSize = 13.sp, fontWeight = FontWeight.Bold, color = if (count == 0) Color(0xFFDC2626) else Color(0xFFC9BFB4))
                                                } }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        3 -> {
                            item {
                                GroceryReportsScreen(
                                    reports = groceryReports,
                                    selectedDays = groceryReportDays,
                                    onRangeChange = { days ->
                                        groceryReportDays = days
                                        scope.launch {
                                            runCatching { groceryReports = ApiClient.fetchPartnerReports(days) }
                                        }
                                    },
                                    loading = groceryReports == null,
                                )
                            }
                            item {
                                BuzzCard(
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(20.dp),
                                ) {
                                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                        SectionHeading(FoodBuzzIcons.Chart, stringResource(R.string.reports))
                                        ReportRow(tr(R.string.msg_active_orders_255, "Active orders"), "$activeOrdersCount")
                                        ReportRow(tr(R.string.msg_delivered_all_time, "Delivered (all time)"), "$deliveredTotal")
                                        ReportRow(tr(R.string.msg_menu_items, "Menu items"), "${menuItems.size}")
                                        ReportRow(tr(R.string.msg_delivery_1191, "Delivery"), partnerModeLabel(rest.deliveryMode))
                                        ReportRow(tr(R.string.msg_status, "Status"), if (rest.isOpen) tr(R.string.msg_open_now, "Open now") else tr(R.string.msg_closed, "Closed"))
                                    }
                                }
                            }
                            item {
                                BuzzCard(
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(20.dp),
                                ) {
                                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                        SectionHeading(FoodBuzzIcons.Star, stringResource(R.string.customer_reviews))
                                        val prev = partnerReviews
                                        if (prev == null) {
                                            Text(stringResource(R.string.msg_loading_reviews), fontSize = 12.5.sp, color = BuzzSecondary)
                                        } else if (prev.ratingCount == 0) {
                                            Text(stringResource(R.string.msg_no_reviews_yet_ratings_appear_here_after_delivered_o), fontSize = 13.sp, color = BuzzSecondary)
                                        } else {
                                            RatingRow(ratingAvg = prev.ratingAvg, ratingCount = prev.ratingCount)
                                            Text(
                                                (5 downTo 1).joinToString("  ") { star -> "$star★ ${prev.distribution[star] ?: 0}" },
                                                fontSize = 12.sp,
                                                color = BuzzSecondary,
                                            )
                                            prev.items.take(10).forEach { review ->
                                                Column(modifier = Modifier.fillMaxWidth()) {
                                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                                        ReviewStars(review.rating, size = 13.dp)
                                                        Spacer(Modifier.width(8.dp))
                                                        Text(review.customerName, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = BuzzInk, maxLines = 1, modifier = Modifier.weight(1f))
                                                        Text(formatTime(review.createdAt), fontSize = 11.sp, color = Color(0xFF9A909D))
                                                    }
                                                    review.comment?.takeIf { it.isNotBlank() }?.let {
                                                        Text(it, fontSize = 12.5.sp, color = Color(0xFF4A4450), lineHeight = 17.sp)
                                                    }
                                                    if (!review.ownerReply.isNullOrBlank()) {
                                                        Spacer(Modifier.height(4.dp))
                                                        Text(stringResource(R.string.msg_your_reply_1, review.ownerReply), fontSize = 12.sp, color = Maroon)
                                                    }
                                                    var replyDraft by remember(review.id) { mutableStateOf(review.ownerReply.orEmpty()) }
                                                    var replyOpen by remember(review.id) { mutableStateOf(review.ownerReply.isNullOrBlank()) }
                                                    if (replyOpen) {
                                                        Spacer(Modifier.height(6.dp))
                                                        OutlinedTextField(
                                                            value = replyDraft,
                                                            onValueChange = { replyDraft = it },
                                                            label = { Text(stringResource(R.string.msg_reply_to_customer)) },
                                                            singleLine = true,
                                                            modifier = Modifier.fillMaxWidth(),
                                                        )
                                                        TextButton(
                                                            enabled = replyDraft.isNotBlank(),
                                                            onClick = {
                                                                scope.launch {
                                                                    runCatching {
                                                                        ApiClient.replyPartnerReview(review.id, replyDraft.trim())
                                                                        partnerReviews = ApiClient.fetchPartnerReviews()
                                                                    }
                                                                }
                                                            },
                                                        ) { Text(stringResource(R.string.msg_post_reply), fontWeight = FontWeight.Bold, color = Maroon) }
                                                    } else {
                                                        TextButton(onClick = { replyOpen = true }) {
                                                            Text(stringResource(R.string.msg_edit_reply), fontSize = 12.5.sp, color = Maroon)
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                            item {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(Buzz.card)
                                        .background(Color(0xFFFFF1DE))
                                        .padding(14.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    FoodBuzzIcon(FoodBuzzIcons.Info, tint = Color(0xFFD97706), size = 22.dp)
                                    Spacer(Modifier.width(10.dp))
                                    Text(
                                        stringResource(R.string.msg_delivered_orders_are_counted_automatically_as_you_co),
                                        fontSize = 13.sp,
                                        color = BuzzSecondary,
                                        lineHeight = 18.sp,
                                    )
                                }
                            }
                        }
                        else -> {
                            unifiedProfile?.let { prof ->
                                item {
                                    FoodBuzzProfileSettings(
                                        profile = prof,
                                        showHeader = false,
                                        brandingRestaurants = listOfNotNull(prof.ownBrandingTarget()),
                                        // Verification section is admin-oriented
                                        // (Admin → Riders/Payments own it); hide
                                        // its UI in partner settings only.
                                        showVerification = false,
                                        onProfileChanged = { scope.launch { runCatching { unifiedProfile = ProfileRepository.load(email, force = true) } } },
                                    )
                                }
                            }
                            item {
                                BuzzCard(
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(20.dp),
                                ) {
                                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(Buzz.inset)) {
                                        SectionHeading(FoodBuzzIcons.Gear, stringResource(R.string.settings))
                                        OutlinedButton(onClick = { support = true }) {
                                            FoodBuzzIcon(FoodBuzzIcons.Chat, size = Buzz.icon)
                                            Spacer(Modifier.width(Buzz.gap))
                                            Text(stringResource(R.string.help))
                                        }
                                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(rest.name, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                                                Text(partnerModeLabel(rest.deliveryMode), fontSize = 13.sp, color = BuzzSecondary)
                                                Text(stringResource(R.string.msg_commission_1_1199, rest.commissionPercent), fontSize = 13.sp, color = BuzzSecondary)
                                                Spacer(Modifier.height(8.dp))
                                                    Text(
                                                        if (isGroceryShop) tr(R.string.msg_shop_photo, "Shop photo") else tr(R.string.msg_restaurant_photo, "Restaurant photo"),
                                                        fontSize = 12.5.sp,
                                                        fontWeight = FontWeight.Bold,
                                                        color = MaroonDark,
                                                    )
                                                    com.foodbuzz.ui.profile.FoodBuzzImagePicker(
                                                        onImage = { bytes, mime ->
                                                            scope.launch {
                                                                runCatching {
                                                                    val url = ApiClient.uploadMenuImage(bytes, mime)
                                                                    restaurant = ApiClient.patchPartnerRestaurantImage(url)
                                                                }
                                                            }
                                                        },
                                                        galleryLabel = tr(R.string.msg_change_photo, "Change photo"),
                                                        cameraLabel = tr(R.string.msg_camera, "Camera"),
                                                    )
                                                    if (!rest.imageUrl.isNullOrBlank()) {
                                                        Text(
                                                            stringResource(R.string.msg_remove_photo),
                                                            fontSize = 12.5.sp,
                                                            fontWeight = FontWeight.Bold,
                                                            color = Color(0xFFB91C1C),
                                                            modifier = Modifier.clickable {
                                                                scope.launch {
                                                                    runCatching { restaurant = ApiClient.patchPartnerRestaurantImage(null) }
                                                                }
                                                            },
                                                        )
                                                    }
                                            }
                                            Switch(
                                                checked = rest.isOpen,
                                                onCheckedChange = { setOpen(it) },
                                                colors = SwitchDefaults.colors(
                                                    checkedTrackColor = Color(0xFF22C55E),
                                                    uncheckedTrackColor = Color(0xFFE5E0DC),
                                                ),
                                            )
                                        }
                                        Text(
                                            if (isGroceryShop) {
                                                if (rest.isOpen) tr(R.string.msg_your_shop_is_open_customers_can_place_orders, "Your shop is open — customers can place orders.") else tr(R.string.msg_your_shop_is_closed_it_won_t_appear_as_orderable, "Your shop is closed — it won't appear as orderable.")
                                            } else if (rest.isOpen) tr(R.string.msg_your_restaurant_is_open_customers_can_place_orders, "Your restaurant is open — customers can place orders.")
                                            else tr(R.string.msg_your_restaurant_is_closed_it_won_t_appear_as_orderab, "Your restaurant is closed — it won't appear as orderable."),
                                            fontSize = 13.sp,
                                            color = BuzzSecondary,
                                        )
                                    }
                                }
                            }
                            item {
                                if (isGroceryShop) {
                                    BusinessStoreSettingsCard(
                                        rest = rest,
                                        onSaveFields = saveBusinessDetails,
                                    )
                                } else {
                                    BusinessStoreSettingsCard(
                                        rest = rest,
                                        onSaveFields = saveBusinessDetails,
                                        title = tr(R.string.msg_restaurant_details, "Restaurant details"),
                                        nameLabel = tr(R.string.msg_restaurant_name, "Restaurant name"),
                                        saveLabel = tr(R.string.msg_save_restaurant_details, "Save restaurant details"),
                                        hoursHint = tr(R.string.msg_leave_hours_blank_if_your_restaurant_has_no_fixed_ho, "Leave hours blank if your restaurant has no fixed hours. Contact details and logo are managed in Profile settings above."),
                                    )
                                }
                            }
                            if (onSwitchWorkspace != null) {
                                item {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(Buzz.pill)
                                            .background(Maroon)
                                            .clickable(onClick = onSwitchWorkspace)
                                            .padding(vertical = 14.dp),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Text(stringResource(R.string.msg_switch_workspace), fontSize = 14.sp, fontWeight = FontWeight.Bold, color = Color.White)
                                    }
                                }
                            }
                            item {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(Buzz.pill)
                                        .background(Color.White)
                                        .clickable(onClick = onLogout)
                                        .padding(vertical = 14.dp),
                                        contentAlignment = Alignment.Center,
                                ) {
                                    Text(stringResource(R.string.logout), fontSize = 14.sp, fontWeight = FontWeight.Bold, color = Color(0xFFDC2626))
                                }
                            }
                        }
                        }
                    }
                }
                }

                WorkspaceBottomNav(
                    items = listOf(
                        BottomNavItem(if (restaurant?.businessType == "grocery") FoodBuzzIcons.Home else FoodBuzzIcons.Food, stringResource(R.string.home)),
                        BottomNavItem(FoodBuzzIcons.Receipt, stringResource(R.string.orders)),
                        BottomNavItem(if (restaurant?.businessType == "grocery") FoodBuzzIcons.Package else FoodBuzzIcons.Fork, if (restaurant?.businessType == "grocery") tr(R.string.msg_products, "Products") else stringResource(R.string.menu)),
                        BottomNavItem(FoodBuzzIcons.Chart, stringResource(R.string.reports)),
                        BottomNavItem(FoodBuzzIcons.Gear, stringResource(R.string.settings)),
                    ),
                    selected = tab,
                    onSelect = { tab = it },
                )
            }
        }
    }

    editingItem?.let { item ->
        AlertDialog(
            onDismissRequest = { editingItem = null },
            title = { Text(stringResource(R.string.msg_edit_price)) },
            text = {
                Column {
                    Text(item.name, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(10.dp))
                    OutlinedTextField(
                        value = priceText,
                        onValueChange = { priceText = it },
                        label = { Text(stringResource(R.string.msg_price_taka)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val poisha = Math.round((priceText.trim().toDoubleOrNull() ?: 0.0) * 100).toInt()
                    if (poisha <= 0) {
                        error = tr(R.string.msg_please_enter_a_valid_price_in_taka_e_g_350_or_349_50, "Please enter a valid price in taka, e.g. 350 or 349.50.")
                    } else {
                        scope.launch {
                            try {
                                ApiClient.patchPartnerMenuItemPrice(item.id, poisha)
                                editingItem = null
                                menuItems = ApiClient.fetchPartnerMenu().items
                            } catch (e: ApiException) {
                                error = friendlyError(e.code)
                            } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
                                error = e.message ?: tr(R.string.msg_couldn_t_update_price, "Couldn't update price")
                            }
                        }
                    }
                }) { Text(stringResource(R.string.save)) }
            },
            dismissButton = {
                TextButton(onClick = { editingItem = null }) { Text(stringResource(R.string.cancel)) }
            },
        )
    }
    confirmDeleteItem?.let { item ->
        BuzzDialog(
            onDismissRequest = { confirmDeleteItem = null },
            title = { Text(stringResource(R.string.msg_delete_food)) },
            text = { Text(stringResource(R.string.msg_1_will_be_removed_from_your_menu_and_customers_carts, item.name)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmDeleteItem = null
                    scope.launch {
                        runCatching { ApiClient.deletePartnerMenuItem(item.id); refreshMenu() }
                            .onFailure { e -> error = (e as? ApiException)?.let { friendlyError(it.code) } ?: e.message }
                    }
                }) { Text(stringResource(R.string.delete), color = Color(0xFFDC2626), fontWeight = FontWeight.Bold) }
            },
            dismissButton = {
                TextButton(onClick = { confirmDeleteItem = null }) { Text(stringResource(R.string.cancel)) }
            },
        )
    }

    confirmDeleteCoupon?.let { coupon ->
        AlertDialog(
            onDismissRequest = { confirmDeleteCoupon = null },
            title = { Text(stringResource(R.string.msg_delete_coupon)) },
            text = { Text(stringResource(R.string.msg_coupon_1_will_be_permanently_deleted_customers_can_n, coupon.code)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmDeleteCoupon = null
                    scope.launch {
                        runCatching { ApiClient.deletePartnerCoupon(coupon.id); refreshCoupons() }
                            .onFailure { e -> error = (e as? ApiException)?.let { friendlyError(it.code) } ?: e.message }
                    }
                }) { Text(stringResource(R.string.delete), color = Color(0xFFDC2626), fontWeight = FontWeight.Bold) }
            },
            dismissButton = {
                TextButton(onClick = { confirmDeleteCoupon = null }) { Text(stringResource(R.string.cancel)) }
            },
        )
    }

    analyticsCoupon?.let { coupon ->
        AlertDialog(
            onDismissRequest = { analyticsCoupon = null },
            title = { Text(stringResource(R.string.msg_1_analytics, coupon.code)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                    ReportRow(tr(R.string.msg_status, "Status"), coupon.status.pretty())
                    ReportRow(tr(R.string.msg_discount, "Discount"), couponSummaryText(coupon))
                    ReportRow(tr(R.string.msg_total_uses, "Total uses"), "${coupon.usedCount}")
                    ReportRow(tr(R.string.msg_remaining_uses, "Remaining uses"), coupon.remainingUses?.toString() ?: tr(R.string.msg_unlimited, "Unlimited"))
                    ReportRow(tr(R.string.msg_per_customer_limit, "Per-customer limit"), coupon.maxPerCustomer?.toString() ?: tr(R.string.msg_unlimited, "Unlimited"))
                    ReportRow(tr(R.string.msg_discount_given, "Discount given"), formatTaka(coupon.discountGivenPoisha))
                    ReportRow(tr(R.string.msg_orders_generated, "Orders generated"), "${coupon.ordersGenerated}")
                    ReportRow(tr(R.string.msg_created, "Created"), formatTime(coupon.createdAt))
                    ReportRow(tr(R.string.msg_starts, "Starts"), coupon.startsAt?.let { formatTime(it) } ?: tr(R.string.msg_now, "Now"))
                    ReportRow(tr(R.string.msg_expires, "Expires"), coupon.endsAt?.let { formatTime(it) } ?: tr(R.string.msg_no_expiry, "No expiry"))
                }
            },
            confirmButton = {
                TextButton(onClick = { analyticsCoupon = null }) { Text(stringResource(R.string.close)) }
            },
        )
    }
}

@Composable
internal fun ReportRow(label: String, value: String) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, fontSize = 14.sp, color = BuzzSecondary)
        Text(value, fontSize = 14.sp, fontWeight = FontWeight.Bold, color = BuzzInk)
    }

}

@Composable
private fun AssignmentStatusLine(order: com.foodbuzz.data.Order) {
    if (order.deliveryType != "platform") return
    val text = when {
        order.assignmentStatus == "assigned" ->
            order.riderName?.takeIf { it.isNotBlank() }?.let { tr(R.string.msg_rider_assigned_1, "Rider assigned: %1\$s", it) } ?: stringResource(R.string.rider_assigned)
        order.status in listOf("placed", "accepted", "preparing", "ready") -> stringResource(R.string.find_rider)
        else -> return
    }
    Text(text, fontSize = 12.5.sp, color = BuzzSecondary, modifier = Modifier.padding(top = 6.dp))
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PartnerOrderCard(
    order: Order,
    busy: Boolean,
    riderName: String,
    riderPhone: String,
    onRiderChange: (String, String) -> Unit,
    trackingLink: String?,
    onAction: (String) -> Unit,
    onAssignRider: (String, String) -> Unit,
    onTrackingLink: () -> Unit,
    showItemThumbs: Boolean = false,
    // Grocery Shop presentation (reference design): header multi-store chip,
    // inset item rows with thumbnails, address+navigation row, rider note
    // strip, View Details + primary action buttons. Default false keeps the
    // Restaurant Partner card rendering unchanged.
    groceryStyle: Boolean = false,
    isActive: Boolean = true,
) {
    val context = LocalContext.current
    var showChat by remember { mutableStateOf(false) }
    BuzzCard(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            // Header: code (+ grocery multi-store chip) left, total right.
            // On narrow grocery cards code+chip+total exceed the width, so
            // the chip drops to its own line under the code row.
            BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                val compactHeader = groceryStyle && maxWidth < 340.dp

                @Composable
                fun MultiStoreChip() {
                    Box(
                        modifier = Modifier
                            .clip(Buzz.pill)
                            .background(Color(0xFFEDE9FE))
                            .padding(horizontal = 9.dp, vertical = 4.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            FoodBuzzIcon(FoodBuzzIcons.Grid, tint = Color(0xFF6D28D9), size = 12.dp)
                            Spacer(Modifier.width(5.dp))
                            Text(stringResource(R.string.msg_multi_store_order), fontSize = 11.5.sp, color = Color(0xFF6D28D9), fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false)
                        }
                    }
                }

                Column {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = if (groceryStyle) Modifier.weight(1f) else Modifier) {
                            Text(
                                order.orderCode,
                                fontWeight = FontWeight.ExtraBold,
                                fontSize = 16.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = if (groceryStyle) Modifier.weight(1f, fill = false) else Modifier,
                            )
                            if (groceryStyle && !compactHeader && order.parentOrderId != null) {
                                Spacer(Modifier.width(8.dp))
                                MultiStoreChip()
                            }
                        }
                        Text(
                            formatTaka(order.totalPoisha),
                            fontWeight = FontWeight.ExtraBold,
                            color = Maroon,
                            fontSize = if (groceryStyle) 17.sp else 14.sp,
                            maxLines = if (groceryStyle) 1 else Int.MAX_VALUE,
                            softWrap = !groceryStyle,
                        )
                    }
                    if (compactHeader && order.parentOrderId != null) {
                        Spacer(Modifier.height(6.dp))
                        MultiStoreChip()
                    }
                }
            }
            Spacer(Modifier.height(3.dp))
            Text("${order.customerName ?: tr(R.string.msg_customer, "Customer")} • ${order.customerPhone ?: ""}", fontSize = 13.sp)
            // Wrap whole labels before the outlined multi-store badge can be
            // squeezed into a sliver by long order and payment statuses.
            FlowRow(
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(Buzz.gap),
                verticalArrangement = Arrangement.spacedBy(Buzz.tight),
            ) {
                StatusPill(orderStatusLabel(order.status), order.status)
                Text(
                    paymentStatusLabel(order.paymentStatus),
                    modifier = Modifier.align(Alignment.CenterVertically),
                    fontSize = 12.sp,
                    color = BuzzSecondary,
                )
                if (order.parentOrderId != null && !groceryStyle) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.CenterVertically)
                            .clip(Buzz.pill)
                            .background(Buzz.rose)
                            .border(1.dp, Maroon, Buzz.pill)
                            .padding(horizontal = 9.dp, vertical = 3.dp),
                    ) {
                        Text(stringResource(R.string.msg_multi_store_order_1227), fontSize = 11.sp, color = Maroon, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
            Text(formatTime(order.placedAt), fontSize = 12.sp, color = Color(0xFF9A909D))
            if (groceryStyle) {
                // Grocery items: inset rows with thumbnail, qty × unit price, line total.
                Spacer(Modifier.height(8.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(CreamBg)
                        .padding(10.dp),
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        order.items.forEach { item ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Box(
                                    modifier = Modifier.size(44.dp).clip(RoundedCornerShape(10.dp)).background(Color(0xFFF8EFD9)),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    if (!item.imageUrl.isNullOrBlank()) {
                                        AsyncImage(
                                            model = ApiClient.absoluteImageUrl(item.imageUrl),
                                            contentDescription = item.name,
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier.fillMaxSize(),
                                        )
                                    } else {
                                        FoodBuzzIcon(FoodBuzzIcons.GroceryCat, tint = Maroon, size = 24.dp)
                                    }
                                }
                                Spacer(Modifier.width(10.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(item.name, fontSize = 14.5.sp, fontWeight = FontWeight.ExtraBold, color = BuzzInk, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                    Text(
                                        "${item.qty} × ${formatTaka(item.unitPricePoisha)}",
                                        fontSize = 12.5.sp,
                                        color = BuzzSecondary,
                                    )
                                    if (item.modifiers.isNotEmpty()) {
                                        Text(
                                            item.modifiers.joinToString(", ") { m ->
                                                m.name + if (m.priceDeltaPoisha != 0) " (+${formatTaka(m.priceDeltaPoisha)})" else ""
                                            },
                                            fontSize = 11.5.sp,
                                            color = Color(0xFF9A909D),
                                        )
                                    }
                                }
                                Text(formatTaka(item.lineTotalPoisha), fontSize = 14.5.sp, fontWeight = FontWeight.ExtraBold, color = BuzzInk)
                            }
                        }
                    }
                }
            } else {
            for (item in order.items) {
                Text("${item.qty} × ${item.name} — ${formatTaka(item.lineTotalPoisha)}", fontSize = 14.sp)
            }
            if (showItemThumbs) {
                val withImages = order.items.filter { !it.imageUrl.isNullOrBlank() }
                if (withImages.isNotEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(Buzz.gap)) {
                        items(withImages.take(4)) { item ->
                            AsyncImage(
                                model = ApiClient.absoluteImageUrl(item.imageUrl),
                                contentDescription = item.name,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.size(52.dp).clip(RoundedCornerShape(12.dp)),
                            )
                        }
                        if (withImages.size > 4) {
                            item {
                                Box(
                                    modifier = Modifier.size(52.dp).clip(RoundedCornerShape(12.dp)).background(Color(0xFFF8EFD9)),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text("+${withImages.size - 4}", fontWeight = FontWeight.Bold, color = Maroon)
                                }
                            }
                        }
                    }
                }
            }
            }
            if (groceryStyle) {
                order.addressText?.let { address ->
                    Spacer(Modifier.height(10.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier.size(36.dp).clip(CircleShape).background(Buzz.rose),
                            contentAlignment = Alignment.Center,
                        ) {
                            FoodBuzzIcon(FoodBuzzIcons.Pin, tint = Maroon, size = 19.dp)
                        }
                        Spacer(Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(address, fontSize = 14.5.sp, fontWeight = FontWeight.Bold, color = BuzzInk)
                            // distanceKm is the shop→customer distance for
                            // single-vendor orders; omit it for multi-store
                            // subs where it holds the whole route distance.
                            if (order.parentOrderId == null) {
                                order.distanceKm?.let { dist ->
                                    Text(stringResource(R.string.msg_approx_1_km, "%.1f".format(dist)), fontSize = 12.5.sp, color = BuzzSecondary)
                                }
                            }
                        }
                        val navLat = order.lat
                        val navLng = order.lng
                        if (navLat != null && navLng != null) {
                            Box(
                                modifier = Modifier
                                    .size(36.dp)
                                    .clip(CircleShape)
                                    .background(Buzz.rose)
                                    .clickable {
                                        val navUri = Uri.parse("google.navigation:q=$navLat,$navLng&mode=driving")
                                        val webUri = Uri.parse("https://www.google.com/maps/search/?api=1&query=$navLat,$navLng")
                                        runCatching {
                                            context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, navUri))
                                        }.onFailure {
                                            runCatching {
                                                context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, webUri))
                                            }
                                        }
                                    },
                                contentAlignment = Alignment.Center,
                            ) {
                                FoodBuzzIcon(FoodBuzzIcons.Target, tint = Maroon, size = 19.dp)
                            }
                        }
                    }
                }
            } else {
                order.addressText?.let { Text(it, fontSize = 13.sp) }
            }

            if (order.status == "ready" && order.deliveryType == "restaurant") {
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = riderName,
                    onValueChange = { onRiderChange(it, riderPhone) },
                    label = { Text(stringResource(R.string.msg_your_rider_s_name)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().bringFocusedIntoView(),
                )
                Spacer(Modifier.height(6.dp))
                OutlinedTextField(
                    value = riderPhone,
                    onValueChange = { onRiderChange(riderName, it) },
                    label = { Text(stringResource(R.string.msg_rider_phone)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().bringFocusedIntoView(),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(Buzz.gap)) {
                    TextButton(
                        enabled = !busy && riderName.isNotBlank() && riderPhone.isNotBlank(),
                        onClick = { onAssignRider(riderName.trim(), riderPhone.trim()) },
                    ) { Text(stringResource(R.string.msg_assign_rider)) }
                    TextButton(enabled = !busy, onClick = onTrackingLink) { Text(stringResource(R.string.msg_tracking_link)) }
                }
                trackingLink?.let { Text(stringResource(R.string.msg_send_rider_1, it), fontSize = 13.sp) }
                if (order.restaurantRiderName != null) {
                    Text(stringResource(R.string.msg_rider_1, order.restaurantRiderName), fontSize = 13.sp)
                }
            }
            if (order.status == "ready" && order.deliveryType == "platform") {
                if (groceryStyle) {
                    Spacer(Modifier.height(8.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(CreamBg)
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                    ) {
                        FoodBuzzIcon(FoodBuzzIcons.Scooter, tint = Maroon, size = 20.dp)
                        Spacer(Modifier.width(8.dp))
                        Text(
                            if (order.riderId != null) tr(R.string.msg_foodbuzz_rider_assigned_they_ll_pick_up_from_you, "FoodBuzz rider assigned — they'll pick up from you.")
                            else tr(R.string.msg_waiting_for_foodbuzz_dispatch, "Waiting for FoodBuzz dispatch…"),
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = Color(0xFF4A4450),
                        )
                    }
                } else {
                    Text(
                        if (order.riderId != null) tr(R.string.msg_foodbuzz_rider_assigned_they_ll_pick_up_from_you, "FoodBuzz rider assigned — they'll pick up from you.")
                        else tr(R.string.msg_waiting_for_foodbuzz_dispatch, "Waiting for FoodBuzz dispatch…"),
                        fontSize = 13.sp,
                    )
                }
            }

            val awaitingPayment = order.paymentMethod != "cod" && order.paymentStatus != "paid"
            AssignmentStatusLine(order)
            if (groceryStyle) {
                var expanded by remember { mutableStateOf(false) }
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(52.dp)
                            .clip(Buzz.pill)
                            .background(Color.White)
                            .border(1.5.dp, Maroon, Buzz.pill)
                            .clickable { expanded = !expanded },
                        contentAlignment = Alignment.Center,
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            FoodBuzzIcon(FoodBuzzIcons.Receipt, tint = Maroon, size = 18.dp)
                            Spacer(Modifier.width(7.dp))
                            Text(
                                if (expanded) tr(R.string.msg_hide_details, "Hide Details") else tr(R.string.msg_view_details, "View Details"),
                                color = Maroon,
                                fontWeight = FontWeight.Bold,
                                fontSize = 14.5.sp,
                            )
                        }
                    }
                    val btnColors = ButtonDefaults.buttonColors(containerColor = Maroon)
                    @Composable
                    fun GroceryPrimary(text: String, iconRes: Int, enabled: Boolean, onClick: () -> Unit) {
                        Button(
                            modifier = Modifier.weight(1f).height(52.dp),
                            enabled = enabled,
                            onClick = onClick,
                            colors = btnColors,
                            shape = Buzz.pill,
                        ) {
                            if (busy) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    color = Color.White,
                                    strokeWidth = 2.5.dp,
                                )
                            } else {
                                FoodBuzzIcon(iconRes, tint = Color.White, size = 18.dp)
                                Spacer(Modifier.width(7.dp))
                                Text(text, fontWeight = FontWeight.Bold, fontSize = 14.5.sp)
                            }
                        }
                    }
                    when (order.status) {
                        "placed" -> GroceryPrimary(tr(R.string.msg_accept, "Accept"), FoodBuzzIcons.Check, !busy && !awaitingPayment) { onAction("accept") }
                        "accepted" -> GroceryPrimary(tr(R.string.msg_start_preparing, "Start Preparing"), FoodBuzzIcons.Package, !busy) { onAction("preparing") }
                        "preparing" -> GroceryPrimary(tr(R.string.msg_mark_ready, "Mark Ready"), FoodBuzzIcons.Package, !busy) { onAction("ready") }
                        "ready" -> if (order.deliveryType == "restaurant") {
                            GroceryPrimary(tr(R.string.msg_hand_over_to_rider, "Hand Over to Rider"), FoodBuzzIcons.Scooter, !busy && order.restaurantRiderName != null) { onAction("handover") }
                        }
                        "picked_up" -> GroceryPrimary(tr(R.string.msg_on_the_way_1240, "On the way"), FoodBuzzIcons.Scooter, !busy) { onAction("on-the-way") }
                        "on_the_way" -> GroceryPrimary(tr(R.string.msg_mark_delivered, "Mark Delivered"), FoodBuzzIcons.Check, !busy) { onAction("delivered") }
                    }
                }
                if (order.status == "placed") {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        TextButton(enabled = !busy, onClick = { onAction("reject") }) {
                            Text(stringResource(R.string.msg_reject_order), color = Buzz.error, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
                if (expanded) {
                    Spacer(Modifier.height(10.dp))
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(CreamBg)
                            .padding(12.dp),
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(Buzz.tight)) {
                            Text(
                                stringResource(R.string.msg_order_1_placed_2, order.orderCode, formatTime(order.placedAt)),
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold,
                                color = BuzzInk,
                            )
                            Text(
                                stringResource(R.string.msg_payment_1_2, if (order.paymentMethod == "cod") tr(R.string.msg_cash_on_delivery, "Cash on delivery") else order.paymentMethod.uppercase(), paymentStatusLabel(order.paymentStatus)),
                                fontSize = 13.sp,
                                color = Color(0xFF4A4450),
                            )
                            Text(
                                stringResource(R.string.msg_delivery_1, if (order.deliveryType == "platform") tr(R.string.msg_foodbuzz_rider_pick_up, "FoodBuzz rider pick-up") else tr(R.string.msg_shop_rider, "Shop rider")),
                                fontSize = 13.sp,
                                color = Color(0xFF4A4450),
                            )
                            order.promoCode?.let {
                                Text(stringResource(R.string.msg_promo_1, it), fontSize = 13.sp, color = Color(0xFF4A4450))
                            }
                            order.deliveryInstructions?.takeIf { it.isNotBlank() }?.let {
                                Text(stringResource(R.string.msg_instructions_1, it), fontSize = 13.sp, color = Color(0xFF4A4450))
                            }
                            Text(
                                stringResource(R.string.msg_customer_1_2, order.customerName ?: tr(R.string.msg_customer, "Customer"), order.customerPhone?.let { " · $it" } ?: ""),
                                fontSize = 13.sp,
                                color = Color(0xFF4A4450),
                            )
                        }
                    }
                }
            } else {
            Row(horizontalArrangement = Arrangement.spacedBy(Buzz.gap), modifier = Modifier.padding(top = 6.dp)) {
                val btnColors = ButtonDefaults.buttonColors(containerColor = Maroon)
                when (order.status) {
                    "placed" -> {
                        Button(modifier = Modifier.weight(1f), enabled = !busy && !awaitingPayment, onClick = { onAction("accept") }, colors = btnColors) { Text(stringResource(R.string.accept)) }
                        TextButton(modifier = Modifier.weight(1f), enabled = !busy, onClick = { onAction("reject") }) { Text(stringResource(R.string.reject)) }
                    }
                    "accepted" -> Button(enabled = !busy, onClick = { onAction("preparing") }, colors = btnColors) { Text(stringResource(R.string.start)) }
                    "preparing" -> Button(enabled = !busy, onClick = { onAction("ready") }, colors = btnColors) { Text(stringResource(R.string.mark_ready)) }
                    "ready" -> if (order.deliveryType == "restaurant") {
                        Button(
                            enabled = !busy && order.restaurantRiderName != null,
                            onClick = { onAction("handover") },
                            colors = btnColors,
                        ) { Text(stringResource(R.string.handover)) }
                    }
                    "picked_up" -> Button(enabled = !busy, onClick = { onAction("on-the-way") }, colors = btnColors) { Text(stringResource(R.string.on_the_way)) }
                    "on_the_way" -> Button(enabled = !busy, onClick = { onAction("delivered") }, colors = btnColors) { Text(stringResource(R.string.mark_delivered)) }
                }
            }
            }
            if (order.status !in listOf("cancelled", "rejected")) {
                TextButton(onClick = { showChat = true }) {
                    FoodBuzzIcon(FoodBuzzIcons.Chat, tint = Maroon, size = 16.dp)
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.chat), fontWeight = FontWeight.Bold, color = Maroon)
                }
                // P5: partners always use THIS order's thread (their sub-order
                // thread for parents) — never the shared parent delivery thread.
                OrderChatDialog(
                    workspace = ChatWorkspace.Shop,
                    targetId = if (showChat) order.id else null,
                    orderCode = order.orderCode,
                    onDismiss = { showChat = false },
                    note = tr(R.string.msg_this_shop_chat_includes_the_customer_assigned_rider, "This shop chat includes the customer, assigned rider and support. Other shops cannot see it."),
                    isActive = isActive,
                )
            }
            if (order.status == "placed" && awaitingPayment) {
                Text(stringResource(R.string.msg_waiting_for_admin_to_verify_the_customer_s_1_payment, order.paymentMethod.uppercase()), fontSize = 13.sp)
            }
        }
    }
}

private fun couponSummaryText(coupon: PartnerCoupon): String {
    val main = when (coupon.type) {
        "percent" -> tr(R.string.msg_1_off, "%1\$s%% OFF", coupon.value) + (coupon.maxDiscountPoisha?.let { tr(R.string.msg_up_to_1_29, " up to %1\$s", formatTaka(it)) } ?: "")
        else -> tr(R.string.msg_1_off_42, "%1\$s OFF", formatTaka(coupon.value))
    }
    val min = if (coupon.minOrderPoisha > 0) tr(R.string.msg_min_1, " · Min %1\$s", formatTaka(coupon.minOrderPoisha)) else ""
    return main + min
}

@Composable
internal fun FormTextField(
    label: String,
    value: String,
    onValue: (String) -> Unit,
    modifier: Modifier = Modifier,
    placeholder: String = "",
    singleLine: Boolean = true,
    minLines: Int = 1,
) {
    Column(modifier = modifier) {
        Text(label, fontSize = 13.sp, fontWeight = FontWeight.Bold, color = MaroonDark)
        Spacer(Modifier.height(5.dp))
        OutlinedTextField(
            value = value,
            onValueChange = onValue,
            placeholder = { Text(placeholder, color = Color(0xFF9A909D)) },
            singleLine = singleLine,
            minLines = minLines,
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.fillMaxWidth().bringFocusedIntoView(),
        )
    }
}

@Composable
internal fun FormHeader(title: String, subtitle: String, onBack: () -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaroonGradient, RoundedCornerShape(bottomStart = 24.dp, bottomEnd = 24.dp)),
    ) {
        Row(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(modifier = Modifier.clip(Buzz.pill).clickable { onBack() }.padding(6.dp)) {
                Text("←", fontSize = 24.sp, fontWeight = FontWeight.ExtraBold, color = Color.White)
            }
            Spacer(Modifier.width(10.dp))
            Column {
                Text(title, fontSize = 22.sp, fontWeight = FontWeight.ExtraBold, color = Color.White)
                Text(subtitle, fontSize = 13.sp, color = Color.White.copy(alpha = 0.78f))
            }
        }
    }
}

@Composable
private fun MenuItemFormScreen(
    isEditing: Boolean,
    name: String, onName: (String) -> Unit,
    desc: String, onDesc: (String) -> Unit,
    categories: List<MenuCategory>,
    globalCategories: List<com.foodbuzz.data.GlobalCategory>,
    selectedCategoryId: String?, onSelectCategory: (String?) -> Unit,
    selectedGlobalCategoryId: String?, onSelectGlobalCategory: (String?) -> Unit,
    newCategory: String, onNewCategory: (String) -> Unit,
    imageUrl: String, onImageUrl: (String) -> Unit,
    pickedUri: Uri?,
    onGallery: () -> Unit,
    onCamera: () -> Unit,
    onRemoveImage: () -> Unit,
    onFindImages: () -> Unit,
    regularPrice: String, onRegularPrice: (String) -> Unit,
    discountPrice: String, onDiscountPrice: (String) -> Unit,
    statusIndex: Int, onStatus: (Int) -> Unit,
    prep: String, onPrep: (String) -> Unit,
    ingredients: String, onIngredients: (String) -> Unit,
    dietary: String, onDietary: (String) -> Unit,
    veg: Boolean, onVeg: (Boolean) -> Unit,
    featured: Boolean, onFeatured: (Boolean) -> Unit,
    variants: SnapshotStateList<VariantDraft>,
    addonGroups: SnapshotStateList<AddonGroupDraft>,
    error: String?,
    saving: Boolean,
    onBack: () -> Unit,
    onSave: () -> Unit,
) {
    Column(modifier = Modifier.fillMaxSize().background(CreamBg)) {
        FormHeader(
            title = if (isEditing) tr(R.string.msg_edit_food, "Edit food") else tr(R.string.msg_add_new_food_1252, "Add new food"),
            subtitle = tr(R.string.msg_photo_price_variants_and_add_ons, "Photo, price, variants and add-ons"),
            onBack = onBack,
        )
        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            item {
                BuzzCard(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(20.dp),
                ) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        Box(
                            modifier = Modifier.fillMaxWidth().height(172.dp).clip(RoundedCornerShape(16.dp)).background(Color(0xFFF8EFD9)),
                            contentAlignment = Alignment.Center,
                        ) {
                            FoodBuzzIcon(FoodBuzzIcons.Biryani, tint = Maroon, size = 60.dp)
                            val previewModel: Any? = pickedUri ?: com.foodbuzz.data.ApiClient.absoluteImageUrl(imageUrl.ifBlank { null })
                            if (previewModel != null) {
                                AsyncImage(
                                    model = previewModel,
                                    contentDescription = tr(R.string.msg_food_photo, "Food photo"),
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize().clip(RoundedCornerShape(16.dp)),
                                )
                            }
                        }
                        Spacer(Modifier.height(10.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(Buzz.gap)) {
                            Box(
                                modifier = Modifier.weight(1f).clip(Buzz.pill)
                                    .background(Brush.horizontalGradient(listOf(BrandGold, BrandOrange)))
                                    .clickable { onFindImages() }.padding(vertical = 11.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    FoodBuzzIcon(FoodBuzzIcons.Search, tint = Color.White, size = 16.dp)
                                    Spacer(Modifier.width(6.dp))
                                    Text(stringResource(R.string.msg_find_images), fontSize = 13.sp, fontWeight = FontWeight.Bold, color = Color.White, maxLines = 1, softWrap = false)
                                }
                            }
                            Box(
                                modifier = Modifier.weight(1f).clip(Buzz.pill).background(Maroon)
                                    .clickable { onGallery() }.padding(vertical = 11.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    FoodBuzzIcon(FoodBuzzIcons.ImageIcon, tint = Color.White, size = 16.dp)
                                    Spacer(Modifier.width(6.dp))
                                    Text(stringResource(R.string.msg_gallery), fontSize = 13.sp, fontWeight = FontWeight.Bold, color = Color.White)
                                }
                            }
                            Box(
                                modifier = Modifier.weight(1f).clip(Buzz.pill).background(Color.White)
                                    .border(1.dp, Buzz.outline, Buzz.pill)
                                    .clickable { onCamera() }.padding(vertical = 11.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    FoodBuzzIcon(FoodBuzzIcons.Camera, tint = Maroon, size = 16.dp)
                                    Spacer(Modifier.width(6.dp))
                                    Text(stringResource(R.string.msg_camera), fontSize = 13.sp, fontWeight = FontWeight.Bold, color = BuzzInk)
                                }
                            }
                            if (pickedUri != null || imageUrl.isNotBlank()) {
                                Box(
                                    modifier = Modifier.clip(Buzz.pill).background(Buzz.rose)
                                        .clickable { onRemoveImage() }.padding(horizontal = 14.dp, vertical = 11.dp),
                                    contentAlignment = Alignment.Center,
                                ) { Text(stringResource(R.string.remove), fontSize = 13.sp, fontWeight = FontWeight.Bold, color = Color(0xFFDC2626)) }
                            }
                        }
                        Spacer(Modifier.height(10.dp))
                        OutlinedTextField(
                            value = imageUrl,
                            onValueChange = onImageUrl,
                            placeholder = { Text(stringResource(R.string.msg_or_paste_an_image_link_https), color = Color(0xFF9A909D)) },
                            singleLine = true,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
            item {
                BuzzCard(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(20.dp),
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(Buzz.inset)) {
                        FormTextField(tr(R.string.msg_food_name, "Food name *"), name, onName, placeholder = tr(R.string.msg_e_g_kacchi_biryani, "e.g. Kacchi Biryani"))
                        FormTextField(tr(R.string.msg_description, "Description"), desc, onDesc, placeholder = tr(R.string.msg_what_makes_it_special, "What makes it special?"), singleLine = false, minLines = 3)
                        Text(stringResource(R.string.msg_category), fontSize = 13.sp, fontWeight = FontWeight.Bold, color = MaroonDark)
                        Text(stringResource(R.string.msg_global_categories), fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = BuzzSecondary)
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(Buzz.gap)) {
                            items(globalCategories, key = { it.id }) { gcat ->
                                val selected = selectedGlobalCategoryId == gcat.id
                                Box(
                                    modifier = Modifier
                                        .clip(Buzz.pill)
                                        .background(if (selected) Maroon else Color.White)
                                        .border(1.dp, if (selected) Maroon else Buzz.outline, Buzz.pill)
                                        .clickable { onSelectGlobalCategory(if (selected) null else gcat.id) }
                                        .padding(horizontal = 13.dp, vertical = 8.dp),
                                ) {
                                    Text(gcat.name, fontSize = 12.5.sp, fontWeight = FontWeight.Bold, color = if (selected) Color.White else Color(0xFF4A4450))
                                }
                            }
                        }
                        if (categories.isNotEmpty()) {
                            Text(stringResource(R.string.msg_your_categories), fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = BuzzSecondary)
                        }
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(Buzz.gap)) {
                            items(categories, key = { it.id }) { cat ->
                                val selected = selectedCategoryId == cat.id
                                Box(
                                    modifier = Modifier
                                        .clip(Buzz.pill)
                                        .background(if (selected) Maroon else Color.White)
                                        .border(1.dp, if (selected) Maroon else Buzz.outline, Buzz.pill)
                                        .clickable { onSelectCategory(if (selected) null else cat.id) }
                                        .padding(horizontal = 13.dp, vertical = 8.dp),
                                ) {
                                    Text(cat.name, fontSize = 12.5.sp, fontWeight = FontWeight.Bold, color = if (selected) Color.White else Color(0xFF4A4450))
                                }
                            }
                        }
                        FormTextField(tr(R.string.msg_new_category_optional, "New category (optional)"), newCategory, onNewCategory, placeholder = tr(R.string.msg_type_to_create_a_new_one_on_save, "Type to create a new one on save"))
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                            FormTextField(tr(R.string.msg_regular_price, "Regular price (৳) *"), regularPrice, onRegularPrice, modifier = Modifier.weight(1f), placeholder = "320")
                            FormTextField(tr(R.string.msg_discounted_price, "Discounted price (৳)"), discountPrice, onDiscountPrice, modifier = Modifier.weight(1f), placeholder = tr(R.string.msg_optional, "Optional"))
                        }
                        Text(stringResource(R.string.msg_availability_status), fontSize = 13.sp, fontWeight = FontWeight.Bold, color = MaroonDark)
                        SegmentedPills(
                            labels = listOf(tr(R.string.msg_available, "Available"), tr(R.string.msg_out_of_stock_1266, "Out of stock"), tr(R.string.msg_hidden, "Hidden")),
                            selected = statusIndex,
                            onSelect = onStatus,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                            FormTextField(tr(R.string.msg_prep_time_min, "Prep time (min)"), prep, onPrep, modifier = Modifier.weight(1f), placeholder = tr(R.string.msg_optional, "Optional"))
                            FormTextField(tr(R.string.msg_dietary_info, "Dietary info"), dietary, onDietary, modifier = Modifier.weight(1f), placeholder = tr(R.string.msg_e_g_halal, "e.g. Halal"))
                        }
                        FormTextField(tr(R.string.msg_ingredients, "Ingredients"), ingredients, onIngredients, placeholder = tr(R.string.msg_e_g_basmati_rice_beef_aloo, "e.g. basmati rice, beef, aloo"), singleLine = false, minLines = 2)
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                            Text(stringResource(R.string.msg_vegetarian), fontSize = 14.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                            Switch(checked = veg, onCheckedChange = onVeg, colors = SwitchDefaults.colors(checkedTrackColor = Color(0xFF22C55E)))
                        }
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                            Text(stringResource(R.string.msg_featured_item), fontSize = 14.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                            Switch(checked = featured, onCheckedChange = onFeatured, colors = SwitchDefaults.colors(checkedTrackColor = BrandOrange))
                        }
                    }
                }
            }
            item {
                BuzzCard(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(20.dp),
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(stringResource(R.string.msg_variants_sizes), fontSize = 15.sp, fontWeight = FontWeight.ExtraBold, color = MaroonDark)
                        Text(stringResource(R.string.msg_optional_e_g_regular_250_large_350_customers_pick_on), fontSize = 12.5.sp, color = BuzzSecondary)
                        variants.forEachIndexed { index, variant ->
                            Row(horizontalArrangement = Arrangement.spacedBy(Buzz.gap), verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                                OutlinedTextField(
                                    value = variant.name,
                                    onValueChange = { variant.name = it },
                                    placeholder = { Text(stringResource(R.string.msg_variant_name)) },
                                    singleLine = true,
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier.weight(1f),
                                )
                                OutlinedTextField(
                                    value = variant.price,
                                    onValueChange = { variant.price = it },
                                    placeholder = { Text(stringResource(R.string.msg_price_1276)) },
                                    singleLine = true,
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier.width(110.dp),
                                )
                                FoodBuzzIcon(FoodBuzzIcons.Close, tint = Color(0xFFDC2626), size = 17.dp,
                                    modifier = Modifier.clickable { variants.removeAt(index) }.padding(6.dp))
                            }
                        }
                        Text(
                            stringResource(R.string.msg_add_variant),
                            fontSize = 13.5.sp, fontWeight = FontWeight.Bold, color = Color(0xFFD97706),
                            modifier = Modifier.clickable { variants.add(VariantDraft()) }.padding(6.dp),
                        )
                    }
                }
            }
            item {
                BuzzCard(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(20.dp),
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(stringResource(R.string.msg_add_ons), fontSize = 15.sp, fontWeight = FontWeight.ExtraBold, color = MaroonDark)
                        Text(stringResource(R.string.msg_optional_extras_with_selection_limits_e_g_extra_meat), fontSize = 12.5.sp, color = BuzzSecondary)
                        addonGroups.forEachIndexed { gi, group ->
                            Column(
                                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(CreamBg).padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(Buzz.gap),
                            ) {
                                Row(horizontalArrangement = Arrangement.spacedBy(Buzz.gap), verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                                    OutlinedTextField(
                                        value = group.name,
                                        onValueChange = { group.name = it },
                                        placeholder = { Text(stringResource(R.string.msg_group_name_e_g_extras)) },
                                        singleLine = true,
                                        shape = RoundedCornerShape(12.dp),
                                        modifier = Modifier.weight(1f),
                                    )
                                    FoodBuzzIcon(FoodBuzzIcons.Close, tint = Color(0xFFDC2626), size = 17.dp,
                                        modifier = Modifier.clickable { addonGroups.removeAt(gi) }.padding(6.dp))
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(Buzz.gap), modifier = Modifier.fillMaxWidth()) {
                                    OutlinedTextField(
                                        value = group.min,
                                        onValueChange = { group.min = it.asciiDigits().filter(Char::isDigit) },
                                        label = { Text(stringResource(R.string.msg_min)) },
                                        singleLine = true,
                                        shape = RoundedCornerShape(12.dp),
                                        modifier = Modifier.weight(1f),
                                    )
                                    OutlinedTextField(
                                        value = group.max,
                                        onValueChange = { group.max = it.asciiDigits().filter(Char::isDigit) },
                                        label = { Text(stringResource(R.string.msg_max)) },
                                        singleLine = true,
                                        shape = RoundedCornerShape(12.dp),
                                        modifier = Modifier.weight(1f),
                                    )
                                }
                                group.options.forEachIndexed { oi, opt ->
                                    Row(horizontalArrangement = Arrangement.spacedBy(Buzz.gap), verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                                        OutlinedTextField(
                                            value = opt.name,
                                            onValueChange = { opt.name = it },
                                            placeholder = { Text(stringResource(R.string.msg_add_on_name)) },
                                            singleLine = true,
                                            shape = RoundedCornerShape(12.dp),
                                            modifier = Modifier.weight(1f),
                                        )
                                        OutlinedTextField(
                                            value = opt.price,
                                            onValueChange = { opt.price = it },
                                            placeholder = { Text("+৳") },
                                            singleLine = true,
                                            shape = RoundedCornerShape(12.dp),
                                            modifier = Modifier.width(96.dp),
                                        )
                                        FoodBuzzIcon(FoodBuzzIcons.Close, tint = Color(0xFFDC2626), size = 16.dp,
                                            modifier = Modifier.clickable { group.options.removeAt(oi) }.padding(6.dp))
                                    }
                                }
                                Text(
                                    stringResource(R.string.msg_add_option),
                                    fontSize = 13.sp, fontWeight = FontWeight.Bold, color = Color(0xFFD97706),
                                    modifier = Modifier.clickable { group.options.add(AddonOptionDraft()) }.padding(4.dp),
                                )
                            }
                        }
                        Text(
                            stringResource(R.string.msg_add_add_on_group),
                            fontSize = 13.5.sp, fontWeight = FontWeight.Bold, color = Color(0xFFD97706),
                            modifier = Modifier.clickable { addonGroups.add(AddonGroupDraft()) }.padding(6.dp),
                        )
                    }
                }
            }
            if (error != null) {
                item { ErrorText(error) }
            }
            item { Spacer(Modifier.height(4.dp)) }
        }
        Box(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
            FoodBuzzPrimaryButton(
                    text = if (saving) tr(R.string.msg_saving, "Saving…") else if (isEditing) tr(R.string.msg_save_changes, "Save changes") else tr(R.string.msg_add_food, "✓ Add food"),
                    onClick = onSave,
                    enabled = !saving,
                    modifier = Modifier.fillMaxWidth(),
                )
        }
    }
}

@Composable
private fun CouponFormScreen(
    isEditing: Boolean,
    code: String, onCode: (String) -> Unit,
    campaign: String, onCampaign: (String) -> Unit,
    desc: String, onDesc: (String) -> Unit,
    typeIndex: Int, onTypeIndex: (Int) -> Unit,
    value: String, onValue: (String) -> Unit,
    maxDisc: String, onMaxDisc: (String) -> Unit,
    minOrder: String, onMinOrder: (String) -> Unit,
    starts: String, onStarts: (String) -> Unit,
    ends: String, onEnds: (String) -> Unit,
    usageLimit: String, onUsageLimit: (String) -> Unit,
    maxPerCust: String, onMaxPerCust: (String) -> Unit,
    active: Boolean, onActive: (Boolean) -> Unit,
    error: String?,
    saving: Boolean,
    onBack: () -> Unit,
    onSave: () -> Unit,
) {
    Column(modifier = Modifier.fillMaxSize().background(CreamBg)) {
        FormHeader(
            title = if (isEditing) tr(R.string.msg_edit_coupon, "Edit coupon") else tr(R.string.msg_create_coupon, "Create coupon"),
            subtitle = tr(R.string.msg_restaurant_only_applies_to_your_dishes_only, "Restaurant-only · applies to your dishes only"),
            onBack = onBack,
        )
        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            item {
                BuzzCard(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(20.dp),
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(Buzz.inset)) {
                        FormTextField(tr(R.string.msg_coupon_code, "Coupon code *"), code, onCode, placeholder = tr(R.string.msg_e_g_kacchi20, "e.g. KACCHI20"))
                        FormTextField(tr(R.string.msg_campaign_name_optional, "Campaign name (optional)"), campaign, onCampaign, placeholder = tr(R.string.msg_e_g_kacchi_fridays, "e.g. Kacchi Fridays"))
                        FormTextField(tr(R.string.msg_description, "Description"), desc, onDesc, placeholder = tr(R.string.msg_shown_to_customers_on_your_menu_page, "Shown to customers on your menu page"), singleLine = false, minLines = 2)
                        Text(stringResource(R.string.msg_discount_type), fontSize = 13.sp, fontWeight = FontWeight.Bold, color = MaroonDark)
                        SegmentedPills(
                            labels = listOf(tr(R.string.msg_percentage, "% Percentage"), tr(R.string.msg_fixed_amount, "৳ Fixed amount")),
                            selected = typeIndex,
                            onSelect = onTypeIndex,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                            FormTextField(
                                if (typeIndex == 0) tr(R.string.msg_discount_1297, "Discount % *") else tr(R.string.msg_discount_1298, "Discount ৳ *"),
                                value, onValue,
                                modifier = Modifier.weight(1f),
                                placeholder = if (typeIndex == 0) "20" else "50",
                            )
                            FormTextField(tr(R.string.msg_min_order, "Min order ৳"), minOrder, onMinOrder, modifier = Modifier.weight(1f), placeholder = "300")
                        }
                        if (typeIndex == 0) {
                            FormTextField(tr(R.string.msg_maximum_discount_optional, "Maximum discount ৳ (optional)"), maxDisc, onMaxDisc, placeholder = tr(R.string.msg_blank_no_cap_e_g_100, "Blank = no cap, e.g. 100"))
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                            FormTextField(tr(R.string.msg_start_yyyy_mm_dd_hh_mm, "Start (yyyy-MM-dd HH:mm)"), starts, onStarts, modifier = Modifier.weight(1f), placeholder = tr(R.string.msg_blank_now, "Blank = now"))
                            FormTextField(tr(R.string.msg_expiry_yyyy_mm_dd_hh_mm, "Expiry (yyyy-MM-dd HH:mm)"), ends, onEnds, modifier = Modifier.weight(1f), placeholder = tr(R.string.msg_blank_no_expiry, "Blank = no expiry"))
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                            FormTextField(tr(R.string.msg_max_redemptions, "Max redemptions"), usageLimit, onUsageLimit, modifier = Modifier.weight(1f), placeholder = tr(R.string.msg_blank_unlimited, "Blank = unlimited"))
                            FormTextField(tr(R.string.msg_per_customer, "Per customer"), maxPerCust, onMaxPerCust, modifier = Modifier.weight(1f), placeholder = tr(R.string.msg_blank_unlimited, "Blank = unlimited"))
                        }
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                            Text(stringResource(R.string.status), fontSize = 14.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                            Text(
                                if (active) tr(R.string.msg_active_1308, "● Active") else tr(R.string.msg_paused_1309, "● Paused"),
                                fontSize = 13.sp, fontWeight = FontWeight.Bold,
                                color = if (active) Color(0xFF15803D) else Buzz.error,
                                modifier = Modifier.clip(Buzz.pill)
                                    .background(if (active) Color(0xFFDCFCE7) else Buzz.rose)
                                    .clickable { onActive(!active) }
                                    .padding(horizontal = 12.dp, vertical = 7.dp),
                            )
                        }
                        Text(
                            stringResource(R.string.msg_this_coupon_only_discounts_orders_from_your_restaura),
                            fontSize = 12.5.sp, color = BuzzSecondary, lineHeight = 17.sp,
                        )
                    }
                }
            }
            if (error != null) {
                item { ErrorText(error) }
            }
            item { Spacer(Modifier.height(4.dp)) }
        }
        Box(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
            FoodBuzzPrimaryButton(
                    text = if (saving) tr(R.string.msg_saving, "Saving…") else if (isEditing) tr(R.string.msg_save_changes, "Save changes") else tr(R.string.msg_create_coupon_1311, "✓ Create coupon"),
                    onClick = onSave,
                    enabled = !saving,
                    modifier = Modifier.fillMaxWidth(),
                )
        }
    }
}


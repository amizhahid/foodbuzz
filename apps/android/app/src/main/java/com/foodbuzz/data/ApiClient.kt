package com.foodbuzz.data

import com.foodbuzz.BuildConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Response
import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import okhttp3.MediaType.Companion.toMediaType
import android.util.Log
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.MultipartBody
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/** API error carrying the server's machine-readable `error` code (e.g. "cart_has_other_restaurant"). */
class ApiException(val code: String, val attemptsRemaining: Int? = null) : IOException(code)

data class Session(
    val accessToken: String,
    val refreshToken: String,
    val email: String,
    val role: String,
)

data class Me(
    val email: String,
    val displayName: String?,
    val phone: String?,
    val role: String = "",
    val emailVerified: Boolean = false,
)

data class FavoriteProduct(
    val id: String,
    val type: String,
    val name: String,
    val description: String?,
    val pricePoisha: Int,
    val compareAtPoisha: Int?,
    val imageUrl: String?,
    val isAvailable: Boolean,
    val stockStatus: String,
    val storeId: String,
    val storeName: String,
    val storeImageUrl: String?,
    val storeOpen: Boolean,
    val hasModifiers: Boolean = false,
)

data class FavoritesData(
    val restaurants: List<RestaurantSummary>,
    val food: List<FavoriteProduct>,
    val grocery: List<FavoriteProduct>,
)

data class RestaurantSummary(
    val id: String,
    val name: String,
    val description: String?,
    val imageUrl: String?,
    val logoUrl: String? = null,
    val coverUrl: String? = null,
    val etaMinutes: Int? = null,
    val cuisine: String? = null,
    val cuisineId: String? = null,
    val businessType: String = "restaurant",
    val distanceKm: Double? = null,
    val offer: DiscoveryOffer? = null,
    val addressText: String?,
    val deliveryMode: String,
    val ratingAvg: Double,
    val ratingCount: Int,
    val minOrderPoisha: Int,
)

data class MenuCategory(
    val id: String,
    val name: String,
    val imageUrl: String? = null,
    val isHidden: Boolean = false,
)

data class ModifierOption(val id: String, val name: String, val priceDeltaPoisha: Int)

data class ModifierGroup(
    val id: String,
    val name: String,
    val minSelect: Int,
    val maxSelect: Int,
    val options: List<ModifierOption>,
)

data class MenuItem(
    val id: String,
    val categoryId: String?,
    val name: String,
    val description: String?,
    val pricePoisha: Int,
    val imageUrl: String?,
    val isVeg: Boolean,
    val isAvailable: Boolean,
    val modifiers: List<ModifierGroup>,
    val compareAtPoisha: Int? = null,
    val stockStatus: String = "in_stock",
    val isHidden: Boolean = false,
    val prepTimeMin: Int? = null,
    val ingredients: String? = null,
    val dietaryInfo: String? = null,
    val isFeatured: Boolean = false,
    val globalCategoryId: String? = null,
    val globalCategoryName: String? = null,
) {
    val isSoldOut: Boolean get() = stockStatus == "out_of_stock" || !isAvailable
}

data class GlobalCategory(
    val id: String,
    val name: String,
    val description: String? = null,
    val imageUrl: String? = null,
    val sortOrder: Int = 0,
    val isActive: Boolean = true,
)

data class MenuData(
    val restaurant: RestaurantSummary,
    val categories: List<MenuCategory>,
    val items: List<MenuItem>,
    val globalCategories: List<GlobalCategory> = emptyList(),
)

data class ModifierSnapshot(
    val optionId: String,
    val groupName: String,
    val name: String,
    val priceDeltaPoisha: Int,
)

data class CartItem(
    val id: String,
    val menuItemId: String,
    val name: String,
    val imageUrl: String? = null,
    val unitPricePoisha: Int,
    val qty: Int,
    val note: String?,
    val modifiers: List<ModifierSnapshot>,
    val lineTotalPoisha: Int,
)

data class CartBusiness(
    val restaurantId: String,
    val name: String,
    val deliveryMode: String,
    val businessType: String,
    val logoImageId: String? = null,
    val imageUrl: String? = null,
    val addressText: String? = null,
    val lat: Double? = null,
    val lng: Double? = null,
    val items: List<CartItem>,
    val subtotalPoisha: Int,
)

data class CartState(
    val restaurantId: String?,
    val restaurantName: String?,
    val restaurantLogoImageId: String? = null,
    val restaurantImageUrl: String? = null,
    val promoCode: String?,
    val items: List<CartItem>,
    val businesses: List<CartBusiness> = emptyList(),
    val itemCount: Int,
    val subtotalPoisha: Int,
    val discountPoisha: Int,
)

data class Address(
    val id: String,
    val label: String?,
    val addressText: String,
    val area: String?,
    val lat: Double?,
    val lng: Double?,
    val isDefault: Boolean,
)

data class PaymentConfig(val bkashNumber: String?, val nagadNumber: String?)

data class QuoteBusiness(
    val restaurantId: String,
    val name: String,
    val businessType: String,
    val subtotalPoisha: Int,
)

/** Server-computed membership preview from POST /v1/orders/quote (Test 25). */
data class MembershipPreview(
    val planName: String,
    val restaurantDiscountPoisha: Int,
    val groceryDiscountPoisha: Int,
    val voucherDiscountPoisha: Int,
    val deliveryDiscountPoisha: Int,
    val deliveryUsesRemaining: Int,
)

data class Quote(
    val subtotalPoisha: Int,
    val discountPoisha: Int,
    val deliveryFeePoisha: Int,
    val totalPoisha: Int,
    val distanceKm: Double,
    val deliveryType: String,
    val routeDistanceKm: Double? = null,
    val isMultiVendor: Boolean = false,
    val businesses: List<QuoteBusiness> = emptyList(),
    val membershipPreview: MembershipPreview? = null,
)

data class OrderItem(
    val name: String,
    val imageUrl: String? = null,
    val unitPricePoisha: Int,
    val qty: Int,
    val modifiers: List<ModifierSnapshot>,
    val note: String?,
    val lineTotalPoisha: Int,
)

data class OrderEvent(val status: String, val note: String?, val actorType: String, val createdAt: Long)

data class ReorderAddedItem(
    val menuItemId: String,
    val name: String,
    val restaurantId: String,
    val restaurantName: String,
    val qty: Int,
    val requestedQty: Int,
    val previousUnitPricePoisha: Int,
    val currentUnitPricePoisha: Int,
)

data class ReorderSkippedItem(
    val menuItemId: String?,
    val name: String,
    val restaurantName: String?,
    val reason: String,
)

data class ReorderResult(
    val added: List<ReorderAddedItem>,
    val skipped: List<ReorderSkippedItem>,
    val cart: CartState?,
    val replayed: Boolean = false,
)

data class WalletSummary(
    val availablePoisha: Int,
    val reservedPoisha: Int,
)

data class WalletTransaction(
    val id: String,
    val kind: String,
    val amountPoisha: Int,
    val status: String,
    val orderId: String?,
    val orderCode: String?,
    val parentOrderId: String?,
    val reservationId: String?,
    val refundId: String?,
    val reason: String?,
    val balanceAfterPoisha: Int,
    val createdAt: Long,
)

data class WalletTransactionDetail(
    val transaction: WalletTransaction,
    val chain: List<WalletTransaction>,
    val refundMethod: String?,
    val refundAmountPoisha: Int?,
    val refundStatus: String?,
)

data class PaymentClaim(
    val method: String,
    val trxId: String,
    val amountPoisha: Int,
    val status: String,
)

data class RestaurantReview(
    val id: String,
    val rating: Int,
    val comment: String?,
    val customerName: String,
    val createdAt: Long,
    val userId: String? = null,
    val orderId: String? = null,
    val isVerified: Boolean = false,
    val ownerReply: String? = null,
    val ownerReplyAt: Long? = null,
    val mine: Boolean = false,
)

data class ReviewsData(
    val ratingAvg: Double,
    val ratingCount: Int,
    val items: List<RestaurantReview>,
    val distribution: Map<Int, Int> = emptyMap(),
)

data class AdminReview(
    val id: String,
    val restaurantId: String,
    val restaurantName: String,
    val customerName: String,
    val rating: Int,
    val comment: String?,
    val createdAt: Long,
    val orderId: String?,
    val isHidden: Boolean,
    val moderationReason: String?,
)

data class PixabayImage(
    val id: Long,
    val previewUrl: String,
    val fullUrl: String,
    val sourcePage: String,
    val contributor: String,
    val width: Int,
    val height: Int,
)

data class PixabaySearchPage(
    val totalHits: Int,
    val page: Int,
    val perPage: Int,
    val results: List<PixabayImage>,
)

data class PartnerRestaurant(
    val id: String,
    val name: String,
    val imageUrl: String? = null,
    val logoImageId: String? = null,
    val logoUrl: String? = null,
    val coverImageId: String? = null,
    val coverUrl: String? = null,
    val galleryImageIds: List<String> = emptyList(),
    val galleryUrls: List<String> = emptyList(),
    val deliveryMode: String,
    val businessType: String = "restaurant",
    val commissionPercent: Double,
    val ratingAvg: Double = 0.0,
    val ratingCount: Int = 0,
    val isOpen: Boolean,
    val isActive: Boolean,
    val minOrderPoisha: Int,
    val description: String? = null,
    val addressText: String? = null,
    val opensAt: String? = null,
    val closesAt: String? = null,
)

data class DailySales(
    val day: String,
    val salesPoisha: Int,
    val orders: Int,
    val earningsPoisha: Int = 0,
)

data class TopProduct(
    val name: String,
    val qtySold: Double,
    val unit: String?,
    val revenuePoisha: Int = 0,
)

data class ReportPrevious(
    val totalSalesPoisha: Int = 0,
    val completedOrders: Int = 0,
    val earningsPoisha: Int = 0,
)

data class OrderFunnel(
    val total: Int = 0,
    val delivered: Int = 0,
    val rejected: Int = 0,
    val cancelled: Int = 0,
    val inProgress: Int = 0,
)

data class PaymentSplitRow(
    val tender: String,
    val orders: Int,
    val salesPoisha: Int,
)

data class TopCategory(
    val name: String,
    val qtySold: Double,
    val revenuePoisha: Int,
)

data class PartnerReports(
    val days: Int,
    val launchAt: Long = 0,
    val totalSalesPoisha: Int,
    val completedOrders: Int,
    val earningsPoisha: Int,
    val commissionPercent: Double,
    val commissionPoisha: Int = 0,
    val subtotalPoisha: Int = 0,
    val discountPoisha: Int = 0,
    val deliveryFeePoisha: Int = 0,
    val avgOrderValuePoisha: Int = 0,
    val previous: ReportPrevious = ReportPrevious(),
    val funnel: OrderFunnel = OrderFunnel(),
    val paymentSplit: List<PaymentSplitRow> = emptyList(),
    val avgPrepMinutes: Double? = null,
    val totalProducts: Int,
    val daily: List<DailySales>,
    val topProducts: List<TopProduct>,
    val topCategories: List<TopCategory> = emptyList(),
)

data class RiderDailyReport(
    val day: String,
    val deliveries: Int,
    val feesPoisha: Int,
    val codPoisha: Int,
)

data class RiderReportPrevious(
    val deliveredCount: Int = 0,
    val deliveryFeePoisha: Int = 0,
    val codCollectedPoisha: Int = 0,
)

data class RiderOffers(
    val accepted: Int = 0,
    val declined: Int = 0,
    val expired: Int = 0,
    val cancelled: Int = 0,
    val acceptanceRate: Double? = null,
)

data class RiderReports(
    val days: Int,
    val launchAt: Long = 0,
    val deliveredCount: Int,
    val deliveryFeePoisha: Int,
    val codCollectedPoisha: Int,
    val codOrders: Int = 0,
    val avgFeePerDeliveryPoisha: Int = 0,
    val previous: RiderReportPrevious = RiderReportPrevious(),
    val daily: List<RiderDailyReport> = emptyList(),
    val offers: RiderOffers = RiderOffers(),
    val avgDeliveryMinutes: Double? = null,
    val onlineMinutes: Int? = null,
    val codDepositedPoisha: Int? = null,
    val codOutstandingPoisha: Int? = null,
)

data class PartnerMenuItem(
    val id: String,
    val categoryId: String?,
    val name: String,
    val description: String?,
    val pricePoisha: Int,
    val isVeg: Boolean,
    val isAvailable: Boolean,
    val imageUrl: String? = null,
    val compareAtPoisha: Int? = null,
    val stockStatus: String = "in_stock",
    val isHidden: Boolean = false,
    val prepTimeMin: Int? = null,
    val ingredients: String? = null,
    val dietaryInfo: String? = null,
    val isFeatured: Boolean = false,
    val modifiers: List<ModifierGroup> = emptyList(),
    val globalCategoryId: String? = null,
    val unit: String? = null,
    val stockQuantity: Double? = null,
) {
    val derivedStatus: String get() = when {
        isHidden -> "hidden"
        stockStatus == "out_of_stock" || !isAvailable -> "out_of_stock"
        else -> "available"
    }
}

data class PartnerCoupon(
    val id: String,
    val code: String,
    val campaignName: String?,
    val description: String?,
    val type: String,
    val value: Int,
    val maxDiscountPoisha: Int?,
    val minOrderPoisha: Int,
    val startsAt: Long?,
    val endsAt: Long?,
    val usageLimit: Int?,
    val maxPerCustomer: Int?,
    val usedCount: Int,
    val remainingUses: Int?,
    val discountGivenPoisha: Int,
    val ordersGenerated: Int,
    val isActive: Boolean,
    val status: String,
    val createdAt: Long,
)

data class PartnerMenu(
    val categories: List<MenuCategory>,
    val items: List<PartnerMenuItem>,
    val globalCategories: List<GlobalCategory> = emptyList(),
)

data class AdminStats(
    val ordersToday: Int,
    val pendingClaims: Int,
    val activeOrders: Int,
    val ridersOnline: Int,
    val paidRevenuePoisha: Int,
    val codDuePoisha: Int,
    val launchAt: Long = 0,
)

data class GrowthRevenue(
    val gmvPoisha: Int = 0, val subtotalPoisha: Int = 0, val discountsPoisha: Int = 0,
    val deliveryFeesPoisha: Int = 0, val commissionPoisha: Int = 0,
    val partnerEarningsPoisha: Int = 0, val paidRevenuePoisha: Int = 0,
    val deliveredOrders: Int = 0, val takeRatePercent: Double = 0.0,
    val previousGmvPoisha: Int = 0, val previousCommissionPoisha: Int = 0,
)

data class GrowthFunnel(
    val browseDays: Int = 0, val browseToCartPercent: Double? = null,
    val reasons: List<Pair<String, Int>> = emptyList(),
    val cartsCreated: Int = 0, val placed: Int = 0, val delivered: Int = 0,
    val rejected: Int = 0, val cancelled: Int = 0,
    val cartToOrderPercent: Double? = null, val deliveredPercent: Double? = null,
)

data class GrowthBusiness(
    val id: String, val name: String, val kind: String,
    val salesPoisha: Int, val orders: Int, val commissionPoisha: Int,
    val earningsPoisha: Int, val commissionPercent: Double,
    val ratingAvg: Double, val ratingCount: Int,
    val previousSalesPoisha: Int = 0, val avgPrepMinutes: Double? = null,
)

data class GrowthRider(
    val id: String, val name: String?,
    val deliveries: Int, val feesPoisha: Int, val codPoisha: Int, val codOrders: Int,
    val offersAccepted: Int = 0, val offersDeclined: Int = 0, val acceptanceRate: Double? = null,
    val onlineMinutes: Int? = null,
)

data class CodAccount(val id: String, val name: String?, val deposited: Int, val outstanding: Int, val credit: Int = 0)
data class CodReceipt(val receipt: String, val amount: Int, val createdAt: Long)

data class GrowthCustomer(
    val id: String, val name: String?, val email: String?,
    val orders: Int, val salesPoisha: Int,
)

data class GrowthPromo(
    val code: String, val type: String, val redemptions: Int,
    val discountGivenPoisha: Int, val orders: Int, val revenuePoisha: Int,
)

data class GuestFunnel(val visits: Int, val carts: Int, val starts: Int, val signedIn: Int, val placed: Int, val delivered: Int)

data class AdminGrowth(
    val days: Int,
    val launchAt: Long = 0,
    val guestFunnel: GuestFunnel? = null,
    val codAccounts: List<CodAccount> = emptyList(),
    val revenue: GrowthRevenue = GrowthRevenue(),
    val funnel: GrowthFunnel = GrowthFunnel(),
    val newCustomers: Int = 0,
    val repeatCustomers: Int = 0,
    val topCustomers: List<GrowthCustomer> = emptyList(),
    val businesses: List<GrowthBusiness> = emptyList(),
    val zeroOrderBusinesses: Int = 0,
    val businessSplit: List<TopCategory> = emptyList(),
    val riders: List<GrowthRider> = emptyList(),
    val inactiveVerifiedRiders: Int = 0,
    val promos: List<GrowthPromo> = emptyList(),
    val membershipActiveNow: Int = 0,
    val membershipNewInPeriod: Int = 0,
    val membershipBenefitCostPoisha: Int = 0,
    val memberOrdersInPeriod: Int = 0,
    val memberAvgOrderPoisha: Int? = null,
    val demandPeakHour: Int? = null,
    val demandZones: List<TopCategory> = emptyList(),
    val walletOutstandingPoisha: Int = 0,
    val pointsOutstanding: Int = 0,
    val pointsValuePoisha: Int = 0,
    val refundDueCount: Int = 0,
    val refundDuePoisha: Int = 0,
    val pendingClaimsOver24h: Int = 0,
)

data class AdminPaymentClaim(
    val id: String,
    val orderId: String,
    val orderCode: String,
    val method: String,
    val trxId: String,
    val senderNumber: String?,
    val amountPoisha: Int,
    val createdAt: Long,
    val customerEmail: String?,
    val restaurantName: String,
)

data class AdminRider(
    val id: String,
    val name: String?,
    val avatarUrl: String? = null,
    val email: String,
    val phone: String?,
    val vehicleType: String?,
    val vehicleNumber: String?,
    val isOnline: Boolean,
    val isVerified: Boolean,
    val isActive: Boolean,
)

data class AssignmentOfferInfo(
    val id: String,
    val riderId: String,
    val riderName: String?,
    val status: String,
    val offeredAt: Long,
    val expiresAt: Long,
    val respondedAt: Long?,
)

data class OrderAssignment(
    val orderId: String,
    val orderCode: String,
    val orderStatus: String,
    val status: String,
    val assignedRiderId: String?,
    val assignedRiderName: String?,
    val currentOffer: AssignmentOfferInfo?,
    val history: List<AssignmentOfferInfo>,
)

data class AvailableRider(
    val id: String,
    val name: String?,
    val isOnline: Boolean,
    val distanceKm: Double?,
    val workload: Int,
    val lastSeenAt: Long?,
    val hasFreshGps: Boolean,
)

data class AdminUser(
    val id: String,
    val email: String,
    val name: String?,
    val phone: String?,
    val role: String,
    val emailVerified: Boolean,
    val isActive: Boolean,
    val createdAt: Long,
)

data class AdminRestaurant(
    val id: String,
    val name: String,
    val businessType: String = "restaurant",
    val deliveryMode: String,
    val commissionPercent: Double,
    val isOpen: Boolean,
    val isActive: Boolean,
    val ownerEmail: String?,
    val logoImageId: String? = null,
    val logoUrl: String? = null,
    val coverImageId: String? = null,
    val coverUrl: String? = null,
    val galleryImageIds: List<String> = emptyList(),
    val galleryUrls: List<String> = emptyList(),
)

/** Unified profile payload (GET /v1/profile) shared by all four workspaces. */
data class UnifiedProfile(
    val id: String,
    val email: String,
    val displayName: String?,
    val phone: String?,
    val role: String,
    val emailVerified: Boolean,
    val avatarUrl: String?,
    val notificationsEnabled: Boolean,
    val offersEnabled: Boolean,
    val canEditPhoto: Boolean,
    val canChangePassword: Boolean,
    val canEditNotifications: Boolean,
    val brandingAccess: String,
    val canManageVerification: Boolean,
    val restaurantId: String? = null,
    val restaurantName: String? = null,
    val restaurantImageUrl: String? = null,
    val logoImageId: String? = null,
    val logoUrl: String? = null,
    val coverImageId: String? = null,
    val coverUrl: String? = null,
    val galleryImageIds: List<String> = emptyList(),
    val galleryUrls: List<String> = emptyList(),
    val riderVerified: Boolean? = null,
    val riderVehicleType: String? = null,
    val riderVehicleNumber: String? = null,
)

data class HomeBanner(
    val id: String,
    val title: String,
    val subtitle: String?,
    val imageUrl: String?,
    val ctaLabel: String?,
    val targetType: String,
    val targetValue: String?,
    val sortOrder: Int = 0,
    val isActive: Boolean = true,
)

data class MerchCollection(
    val id: String,
    val slug: String,
    val title: String,
    val description: String?,
    val bannerImageId: String?,
    val bannerUrl: String?,
    val startTime: String,
    val endTime: String,
    val daysOfWeek: List<Int>,
    val campaignStartsAt: Long? = null,
    val campaignEndsAt: Long? = null,
    val displayOrder: Int,
    val isActive: Boolean,
    val itemCount: Int = 0,
    val cuisineIds: List<String> = emptyList(),
)

data class MerchPlacement(
    val id: String,
    val section: String,
    val restaurantId: String?,
    val restaurantName: String?,
    val menuItemId: String?,
    val menuItemName: String?,
    val sortOrder: Int,
    val isActive: Boolean,
    val startsAt: Long? = null,
    val endsAt: Long? = null,
    val collectionId: String? = null,
    val collectionTitle: String? = null,
)

data class MerchMenuItemOption(
    val id: String,
    val name: String,
    val pricePoisha: Int,
    val isAvailable: Boolean,
    val stockStatus: String,
)

data class DiscoveryOffer(
    val id: String = "",
    val code: String,
    val type: String,
    val value: Int,
    val maxDiscountPoisha: Int? = null,
    val minOrderPoisha: Int = 0,
    val description: String? = null,
    val campaignName: String? = null,
    val endsAt: Long? = null,
)

data class DiscoveryProduct(
    val id: String,
    val name: String,
    val imageUrl: String?,
    val pricePoisha: Int,
    val compareAtPoisha: Int?,
    val isVeg: Boolean,
    val isAvailable: Boolean,
    val stockStatus: String,
    val prepTimeMin: Int?,
    val modifiers: List<ModifierGroup>,
    val restaurantId: String,
    val restaurantName: String,
) {
    val isSoldOut: Boolean get() = stockStatus == "out_of_stock" || !isAvailable

    fun toMenuItem(): MenuItem = MenuItem(
        id = id,
        categoryId = null,
        name = name,
        description = null,
        pricePoisha = pricePoisha,
        imageUrl = imageUrl,
        isVeg = isVeg,
        isAvailable = isAvailable,
        modifiers = modifiers,
        compareAtPoisha = compareAtPoisha,
        stockStatus = stockStatus,
        prepTimeMin = prepTimeMin,
        isFeatured = true,
    )
}

data class DiscoveryPromo(
    val id: String,
    val code: String,
    val type: String,
    val value: Int,
    val maxDiscountPoisha: Int? = null,
    val minOrderPoisha: Int = 0,
    val description: String? = null,
    val campaignName: String? = null,
    val endsAt: Long? = null,
    val restaurantId: String? = null,
    val restaurantName: String? = null,
    val restaurantImageUrl: String? = null,
)

data class DiscoverySection(
    val key: String,
    val title: String,
    val type: String,
    val order: Int,
    val layout: String = "carousel",
    val seeAll: Boolean = true,
    val emptyBehavior: String = "hide",
    val card: RemoteCardConfig? = null,
    val description: String? = null,
    val bannerImageUrl: String? = null,
    val startTime: String? = null,
    val endTime: String? = null,
    val restaurants: List<RestaurantSummary> = emptyList(),
    val products: List<DiscoveryProduct> = emptyList(),
    val promos: List<DiscoveryPromo> = emptyList(),
)

data class ExploredPage(
    val items: List<RestaurantSummary>,
    val total: Int,
    val cuisines: List<GlobalCategory>,
)

data class HomeCoupon(
    val code: String,
    val description: String?,
    val type: String,
    val value: Int,
    val maxDiscountPoisha: Int?,
    val minOrderPoisha: Int,
    val campaignName: String? = null,
    val endsAt: Long? = null,
)

data class AdminPromo(
    val id: String,
    val code: String,
    val description: String?,
    val type: String,
    val value: Int,
    val maxDiscountPoisha: Int?,
    val minOrderPoisha: Int,
    val startsAt: Long?,
    val endsAt: Long?,
    val usageLimit: Int?,
    val maxPerCustomer: Int? = null,
    val usedCount: Int,
    val isActive: Boolean,
)

data class TrackingInfo(
    val available: Boolean,
    val status: String,
    val lat: Double?,
    val lng: Double?,
    val updatedAt: Long,
    val distanceKm: Double?,
)

data class RiderInfo(
    val id: String,
    val vehicleType: String?,
    val vehicleNumber: String?,
    val isOnline: Boolean,
    val isVerified: Boolean,
    val isActive: Boolean,
)

data class RiderEarnings(
    val deliveredCount: Int,
    val deliveryFeePoisha: Int,
    val codCollectedPoisha: Int,
    val launchAt: Long = 0,
    val todayDelivered: Int? = null,
    val todayCodPoisha: Int? = null,
)

data class ParentSubMeta(
    val id: String,
    val orderCode: String,
    val businessId: String,
    val businessType: String,
    val businessName: String,
    val pickupAddress: String?,
    val pickupLat: Double?,
    val pickupLng: Double?,
    val pickupSequence: Int?,
    val status: String,
    val subtotalPoisha: Int,
    val discountPoisha: Int,
    val totalPoisha: Int,
    val paymentStatus: String,
    val items: List<OrderItem>,
)

data class ParentInfo(
    val id: String,
    val orderCode: String,
    val status: String,
    val subtotalPoisha: Int,
    val discountPoisha: Int,
    val deliveryFeePoisha: Int,
    val totalPoisha: Int,
    val promoCode: String?,
    val paymentMethod: String,
    val paymentStatus: String,
    val riderId: String?,
    val routeDistanceKm: Double?,
    val placedAt: Long,
    val subs: List<ParentSubMeta>,
)

data class ParentBundle(
    val order: Order,
    val parent: ParentInfo,
    val subOrders: List<Order>,
)

data class RiderOfferPickupItem(
    val name: String,
    val qty: Int,
)

data class RiderOfferPickup(
    val subOrderId: String,
    val businessName: String,
    val pickupAddress: String?,
    val pickupLat: Double?,
    val pickupLng: Double?,
    val status: String,
    val pickupSequence: Int?,
    val items: List<RiderOfferPickupItem>,
)

data class RiderOffer(
    val id: String,
    val orderId: String,
    val parentOrderId: String? = null,
    val pickups: List<RiderOfferPickup>? = null,
    val orderCode: String,
    val restaurantName: String,
    val pickupAddress: String?,
    val deliveryAddress: String?,
    val distanceKm: Double?,
    val deliveryDistanceKm: Double?,
    val estimatedEarningsPoisha: Int,
    val totalPoisha: Int,
    val expiresAt: Long,
)

data class Order(
    val id: String,
    val orderCode: String,
    val status: String,
    val paymentMethod: String,
    val paymentStatus: String,
    val deliveryType: String,
    val restaurantName: String,
    val customerName: String?,
    val customerPhone: String?,
    val addressText: String?,
    val lat: Double?,
    val lng: Double?,
    val subtotalPoisha: Int,
    val discountPoisha: Int,
    val deliveryFeePoisha: Int,
    val totalPoisha: Int,
    val promoCode: String?,
    val scheduledAt: Long?,
    val riderId: String?,
    val restaurantRiderName: String?,
    val restaurantRiderPhone: String?,
    val items: List<OrderItem>,
    val events: List<OrderEvent>,
    val paymentClaim: PaymentClaim?,
    val placedAt: Long,
    val riderName: String? = null,
    val riderAvatarUrl: String? = null,
    val assignmentStatus: String = "none",
    val parentOrderId: String? = null,
    val distanceKm: Double? = null,
    val deliveryInstructions: String? = null,
    /** Owning-customer-view only (order detail); never sent to riders/partners. */
    val deliveryOtp: String? = null,
    val deliveryOtpRequired: Boolean = false,
    val deliveryOtpLocked: Boolean = false,
)

/** Loyalty/subscription catalogue + balance (Item 8). Points are server-derived; [redeemValuePoisha] is their wallet value. */
/** Server-configured benefit entitlements for a plan (Test 25). All values
 *  come from subscription_plans via the API — never hardcoded in Android. */
data class MembershipBenefits(
    val restaurantDiscountPct: Int = 0,
    val restaurantDiscountCapPoisha: Int = 0,
    val restaurantMinOrderPoisha: Int = 0,
    val groceryDiscountPct: Int = 0,
    val groceryDiscountCapPoisha: Int = 0,
    val deliveryDiscountCount: Int = 0,
    val deliveryDiscountCapPoisha: Int = 0,
    val monthlyVoucherCount: Int = 0,
    val voucherValuePoisha: Int = 0,
    val voucherMinOrderPoisha: Int = 0,
    val birthdayRewardPoints: Int = 0,
    val prioritySupport: Boolean = false,
    val memberDealsEnabled: Boolean = false,
    val earlyAccessEnabled: Boolean = false,
)

data class LoyaltyPlan(
    val id: String,
    val name: String,
    val pricePoisha: Int,
    val durationDays: Int,
    /** Earn multiplier in hundredths (150 = 1.5x). */
    val earnMultiplierX100: Int,
    val freeDeliveryWaived: Boolean,
    val benefits: MembershipBenefits = MembershipBenefits(),
    val pointsPer100: Int? = null,
)

/** One granted member voucher from GET /v1/loyalty/me membership block. */
data class MembershipVoucher(
    val id: String,
    val code: String,
    val valuePoisha: Int,
    val minOrderPoisha: Int,
    /** available | used | expired (server-effective, incl. cancel restore). */
    val status: String,
    val expiresAt: Long,
)

/** Active membership benefit state (usage counters, vouchers, birthday). */
data class MembershipInfo(
    val subscriptionId: String,
    val planId: String,
    val planName: String,
    val startsAt: Long,
    val endsAt: Long,
    val benefits: MembershipBenefits,
    val deliveryDiscountsUsed: Int,
    val deliveryDiscountsTotal: Int,
    val birthdayClaimedThisYear: Boolean,
    val birthdayRewardPoints: Int,
    val vouchers: List<MembershipVoucher> = emptyList(),
)

data class BirthdayClaimResult(
    val claimed: Boolean,
    val alreadyClaimed: Boolean,
    val pointsAwarded: Int,
    val replayed: Boolean,
)

data class LoyaltySubscription(
    val id: String,
    val planId: String,
    val planName: String,
    val startsAt: Long,
    val endsAt: Long,
    val earnMultiplierX100: Int,
    val pointsPer100: Int? = null,
)

/** One row of the server loyalty ledger history returned by GET /v1/loyalty/me. */
data class LoyaltyHistoryEntry(
    val id: String,
    /** earn | redeem (server ledger kinds). */
    val kind: String,
    /** Signed points delta (earn positive, redeem negative). */
    val points: Int,
    val orderId: String? = null,
    val parentOrderId: String? = null,
    val reason: String? = null,
    val createdAt: Long = 0L,
)

data class LoyaltyMe(
    val pointsBalance: Int,
    val redeemablePoints: Int,
    val redeemValuePoisha: Int,
    val subscription: LoyaltySubscription?,
    val plans: List<LoyaltyPlan>,
    /** Active membership benefit state; null without an active plan. */
    val membership: MembershipInfo? = null,
    /** Recent ledger entries (newest first); empty when the server sent none. */
    val history: List<LoyaltyHistoryEntry> = emptyList(),
    val pointsPer100: Int = 100,
)

data class LoyaltyRedeemResult(
    val redeemedPoints: Int,
    val creditedPoisha: Int,
    val replayed: Boolean,
)

/** One replyable private vendor thread in a merged parent order chat. */
data class ChatVendor(
    val vendorOrderId: String,
    val restaurantId: String,
    val restaurantName: String?,
    val status: String,
)

/** One in-app order-chat message (Item 7). [targetId] is a single order id or a parent order id. */
data class ChatMessage(
    val id: String,
    val senderUserId: String,
    /** customer | rider | restaurant | admin (server-resolved participant role). */
    val senderRole: String,
    val body: String,
    val createdAt: Long,
    val isMine: Boolean,
    /** delivery | vendor | order — which thread this message was posted to. */
    val threadKind: String = "order",
    val threadId: String = "",
    /** Sub-order id when [threadKind] is vendor; null for delivery/legacy threads. */
    val vendorOrderId: String? = null,
    val vendorName: String? = null,
)

/** A chat poll/read result: messages plus reply targets for merged parent chats. */
data class ChatFetchResult(
    val messages: List<ChatMessage>,
    val vendors: List<ChatVendor>,
    /** Last row fetched by GET, never a local POST receipt. */
    val cursor: ChatMessage? = messages.lastOrNull(),
)

/**
 * Phase 1 API client (OkHttp + org.json). Tokens live in memory + SessionStore
 * (see MainActivity); a 401 on an authenticated call triggers one refresh-and-retry.
 */
object ApiClient {

    // Cart mutations and reads share one FIFO gate. This prevents a refresh
    // started during a burst of add taps from publishing an older cart snapshot
    // after a newer mutation has completed.
    private val cartRequestMutex = Mutex()

    private val sessions = SessionGate()
    val accessToken: String? get() = sessions.current.session?.accessToken
    /** Set by the UI layer to persist rotated tokens. */
    var onTokensRefreshed: ((Session) -> Unit)? = null

    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        // Bound the WHOLE call (connect+write+read) so a stalled connection
        // can never hang a request indefinitely; coroutine-level timeouts
        // in screens bound total wait across retries on top of this.
        .callTimeout(60, TimeUnit.SECONDS)
        .build()

    private val jsonMedia = "application/json; charset=utf-8".toMediaType()

    private fun url(path: String) = baseUrl().trimEnd('/') + path

    // FoodBuzz Next (com.foodbuzz.next) is hard-pinned to staging at runtime,
    // independent of the build-time API_BASE_URL, so the testing app can
    // never reach production even if built with a production -Papi.base.url.
    // The standard app keeps its configured API_BASE_URL untouched.
    private fun baseUrl(): String =
        if (BuildConfig.IS_NEXT) "https://foodbuzz-api-staging.amiz.workers.dev/" else BuildConfig.API_BASE_URL

    /** Resolves API-relative image paths (e.g. /v1/partner/images/:id) for Coil. */
    fun absoluteImageUrl(path: String?): String? {
        if (path.isNullOrBlank()) return null
        return if (path.startsWith("http")) path else url(path)
    }

    /**
     * Cover/hero image for a business card or detail header: the wide cover
     * branding first, then the legacy photo, then the logo. Businesses that
     * only configured Store Details branding have image_url = null (e.g.
     * FoodBuzz Mart), so customer cards must never key off imageUrl alone.
     * Blank values count as absent.
     */
    fun shopCoverImageUrl(shop: RestaurantSummary): String? =
        listOf(shop.coverUrl, shop.imageUrl, shop.logoUrl).firstOrNull { !it.isNullOrBlank() }

    /** Small avatar/thumbnail image for a business: logo first, then legacy photo, then cover. */
    fun shopLogoImageUrl(shop: RestaurantSummary): String? =
        listOf(shop.logoUrl, shop.imageUrl, shop.coverUrl).firstOrNull { !it.isNullOrBlank() }

    private data class Raw(val status: Int, val body: String, val etag: String? = null)

    /**
     * Cancellable HTTP execution: uses OkHttp's async enqueue and cancels the
     * underlying call when the awaiting coroutine is cancelled (e.g. the
     * workspace screen is disposed during a switch), instead of blocking a
     * dispatcher thread until the socket times out. Resume-once is guarded
     * by the continuation's active state; the response body is fully read
     * inside use{} before resuming.
     */
    private suspend fun execute(request: Request): Raw = suspendCancellableCoroutine { cont ->
        val startedNs = System.nanoTime()
        val call = client.newCall(request)
        cont.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (BuildConfig.IS_NEXT) {
                    val ms = (System.nanoTime() - startedNs) / 1_000_000
                    Log.d("FBPerf", "${request.method} ${request.url.encodedPath} -> FAILED ${e.javaClass.simpleName} in ${ms}ms")
                }
                if (cont.isActive) cont.resumeWithException(e)
            }

            override fun onResponse(call: Call, response: Response) {
                val raw = response.use { Raw(it.code, it.body?.string().orEmpty(), it.header("ETag")) }
                if (BuildConfig.IS_NEXT) {
                    val ms = (System.nanoTime() - startedNs) / 1_000_000
                    Log.d("FBPerf", "${request.method} ${request.url.encodedPath} -> ${raw.status} in ${ms}ms")
                }
                if (cont.isActive) cont.resume(raw)
            }
        })
    }

    /**
     * JSON-null-safe string read. Android's org.json coerces JSONObject.NULL
     * to the literal string "null" via optString, which previously leaked
     * into UI text (promo cards showing "null"). Treat null/blank/"null"
     * uniformly as absent.
     */
    private fun JSONObject.optStr(key: String): String? {
        if (isNull(key)) return null
        val v = optString(key)
        return if (v.isBlank() || v == "null") null else v
    }

    private fun JSONObject.optStr(key: String, fallbackKey: String): String? =
        optStr(key) ?: optStr(fallbackKey)

    private fun parse(raw: Raw): JSONObject {
        val json = runCatching { JSONObject(raw.body) }.getOrElse { JSONObject() }
        if (raw.status !in 200..299) {
            throw ApiException(
                json.optString("error").ifBlank { "http_${raw.status}" },
                if (json.has("attemptsRemaining")) json.optInt("attemptsRemaining") else null,
            )
        }
        return json
    }

    private fun buildRequest(
        path: String, method: String, body: JSONObject?, token: String?,
        extraHeaders: Map<String, String> = emptyMap(),
    ): Request {
        val builder = Request.Builder().url(url(path))
        token?.let { builder.header("Authorization", "Bearer $it") }
        extraHeaders.forEach { (name, value) -> builder.header(name, value) }
        when {
            body != null -> builder.method(method, body.toString().toRequestBody(jsonMedia))
            method != "GET" -> builder.method(method, "".toRequestBody(null))
            else -> builder.get()
        }
        return builder.build()
    }

    // ── GET response cache (in-memory, session-keyed, TTL-bounded) ──
    // Complements in-flight dedupe below: returning to a screen within the
    // TTL re-renders instantly from cache while existing refresh loops fetch
    // fresh data in the background. NEVER cached: cart, orders (all list/
    // detail/tracking paths), payment claims — operational data must always
    // be live. Keys include the session generation, so entries can never be
    // shared across accounts/roles; any successful non-GET mutation (except
    // the internal auth refresh) clears the whole cache, as does logout.
    private data class CacheEntry(val body: String, val status: Int, val etag: String?, val expiresAtMs: Long)

    private val responseCache = java.util.concurrent.ConcurrentHashMap<String, CacheEntry>()

    private fun cacheTtlMs(path: String): Long {
        val clean = path.substringBefore("?")
        if (clean.startsWith(settlementAdmin) || clean.contains("/cod-deposits")) return 0
        if (clean.endsWith("/coupons") || clean == "/v1/partner/wallet" || clean.startsWith("/v1/admin/partner-wallet")) return 0
        if (clean == "/v1/admin/funding" || clean.startsWith("/v1/admin/operations/") || clean == "/v1/admin/order-routing") return 0
        // Always-live operational data: never cache.
        if (clean.contains("/orders") || clean.startsWith("/v1/cart") || clean.contains("payment-claims") || clean.contains("tracking")) return 0
        return when {
            clean.startsWith("/v1/discovery/") -> 30_000L
            clean.startsWith("/v1/grocery/") -> 30_000L
            clean.startsWith("/v1/home/") -> 30_000L
            clean.startsWith("/v1/restaurants") -> 30_000L
            clean.startsWith("/v1/categories") -> 60_000L
            clean == "/v1/me" || clean.startsWith("/v1/profile") -> 30_000L
            clean.startsWith("/v1/partner/") -> 15_000L
            clean.startsWith("/v1/admin/") -> 15_000L
            clean.startsWith("/v1/rider/me") || clean.startsWith("/v1/rider/earnings") -> 15_000L
            else -> 0L
        }
    }

    private fun cacheKey(path: String, owner: SessionGate.Snapshot?): String =
        path + "|" + (owner?.generation?.toString() ?: "-")

    fun clearResponseCache() {
        responseCache.clear()
    }

    // In-flight GET deduplication (no response caching): concurrent identical
    // GETs (e.g. rapid workspace switching re-entering a dashboard) share one
    // network call. Keys include the session generation, so data can never be
    // shared across accounts/roles; entries are removed on completion, so
    // nothing is ever served stale.
    private val inFlightLock = Any()
    private val inFlight = HashMap<String, Deferred<JSONObject>>()
    private val dedupeScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private suspend fun request(
        path: String,
        method: String = "GET",
        body: JSONObject? = null,
        auth: Boolean = false,
        extraHeaders: Map<String, String> = emptyMap(),
    ): JSONObject {
        val owner = if (auth) sessions.current else null
        if (method != "GET") {
            val result = requestInternal(path, method, body, owner, extraHeaders)
            if (path != "/v1/auth/refresh" && !path.startsWith("/v1/cart/guest-") && path != "/v1/orders/guest-fee") responseCache.clear()
            return result
        }
        val key = cacheKey(path, owner)
        val deferred: Deferred<JSONObject> = synchronized(inFlightLock) {
            inFlight[key] ?: dedupeScope.async { requestInternal(path, method, body, owner, extraHeaders) }
                .also { inFlight[key] = it }
        }
        try {
            return deferred.await()
        } finally {
            synchronized(inFlightLock) {
                if (inFlight[key] === deferred) inFlight.remove(key)
            }
        }
    }

    private suspend fun requestInternal(
        path: String,
        method: String = "GET",
        body: JSONObject? = null,
        owner: SessionGate.Snapshot?,
        extraHeaders: Map<String, String> = emptyMap(),
    ): JSONObject {
        val ttl = if (method == "GET") cacheTtlMs(path) else 0L
        val key = if (ttl > 0) cacheKey(path, owner) else null
        if (key != null) {
            val hit = responseCache[key]
            if (hit != null && System.currentTimeMillis() < hit.expiresAtMs) {
                if (BuildConfig.IS_NEXT) Log.d("FBPerf", "GET $path -> CACHE HIT")
                return parse(Raw(hit.status, hit.body, hit.etag))
            }
        }
        // Bounded retry for idempotent GETs on transient network failures
        // (DNS UnknownHostException flaps, connection resets): 350ms, 900ms.
        // Non-GETs never retry here (cart adds carry Idempotency-Key and
        // retry at the sync layer with the SAME key, so a lost-response
        // retry cannot double-apply); the 401 refresh retry is unchanged.
        suspend fun executeWithRetry(build: () -> Request): Raw {
            var attempt = 0
            while (true) {
                try {
                    return execute(build())
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: IOException) {
                    if (method != "GET" || attempt >= 2) throw e
                    delay(if (attempt == 0) 350 else 900)
                    attempt++
                }
            }
        }
        val raw = withContext(Dispatchers.IO) {
            withSessionRetry(owner) { token ->
                executeWithRetry { buildRequest(path, method, body, token, extraHeaders) }
            }
        }
        if (key != null && raw.status == 200) {
            if (responseCache.size > 256) responseCache.clear()
            responseCache[key] = CacheEntry(raw.body, raw.status, raw.etag, System.currentTimeMillis() + ttl)
        }
        return parse(raw)
    }

    private suspend fun withSessionRetry(
        owner: SessionGate.Snapshot?, send: suspend (String?) -> Raw,
    ): Raw {
        if (owner == null) return send(null)
        if (sessions.current.generation != owner.generation) throw ApiException("unauthorized")
        var result = send(owner.session?.accessToken)
        if (result.status == 401) {
            val rotated = sessions.recover(owner, ::refreshSession) { onTokensRefreshed?.invoke(it) }
            if (rotated != null) result = send(rotated.session?.accessToken)
        }
        if (sessions.current.generation != owner.generation) throw ApiException("unauthorized")
        return result
    }

    private suspend fun refreshSession(previous: Session): Session? {
        val body = JSONObject().put("refreshToken", previous.refreshToken)
        val req = Request.Builder()
            .url(url("/v1/auth/refresh"))
            .post(body.toString().toRequestBody(jsonMedia))
            .build()
        val raw = try { execute(req) } catch (_: IOException) { return null }
        if (raw.status !in 200..299) return null
        val json = runCatching { JSONObject(raw.body) }.getOrNull() ?: return null
        val user = json.optJSONObject("user")
        return Session(
            accessToken = json.optStr("accessToken") ?: return null,
            refreshToken = json.optStr("refreshToken") ?: return null,
            email = user?.optStr("email") ?: previous.email,
            role = user?.optStr("role") ?: previous.role,
        )
    }

    // In-memory history belongs only to this signed-in session.
    var chatHistory = mutableMapOf<String, ChatFetchResult>()
        private set

    fun applySession(session: Session) {
        chatHistory = mutableMapOf()
        sessions.replace(session)
        responseCache.clear()
    }

    /**
     * Conditional remote-config fetch (both variants, each against its
     * own environment: Next pinned to staging, Current to its configured
     * API_BASE_URL). Returns HTTP status so callers can keep
     * last-known-good on 304/errors/invalid payloads.
     */
    suspend fun fetchRemoteConfigRaw(ifNoneMatch: String?): ConfigFetchResult? {
        return withContext(Dispatchers.IO) {
            val builder = Request.Builder().url(url("/v1/config")).get()
            if (!ifNoneMatch.isNullOrBlank()) builder.header("If-None-Match", ifNoneMatch)
            val raw = execute(builder.build())
            ConfigFetchResult(raw.status, raw.etag, raw.body.takeIf { raw.status == 200 })
        }
    }

    suspend fun logout(deviceToken: String?, onSignedOut: () -> Unit) {
        chatHistory = mutableMapOf()
        val token = sessions.replace(null)?.refreshToken
        responseCache.clear()
        // Clear the persisted login and leave the authenticated UI even when offline.
        onSignedOut()
        if (!token.isNullOrBlank()) {
            runCatching {
                request("/v1/auth/logout", "POST",
                    JSONObject().put("refreshToken", token).put("deviceToken", deviceToken))
            }
        }
    }

    // ── Auth ────────────────────────────────────────────────────────────────

    /** Returns the dev-only OTP code when the API runs in ALLOW_DEV_OTP mode, else null. */
    suspend fun requestOtp(email: String): String? {
        val json = request("/v1/auth/email/otp/request", "POST", JSONObject().put("email", email))
        return json.optString("devCode").ifBlank { null }
    }

    private fun parseSession(json: JSONObject, emailFallback: String): Session {
        val user = json.optJSONObject("user") ?: JSONObject()
        val session = Session(
            accessToken = json.getString("accessToken"),
            refreshToken = json.getString("refreshToken"),
            email = user.optString("email", emailFallback),
            role = user.optString("role", "customer"),
        )
        applySession(session)
        return session
    }

    suspend fun verifyOtp(email: String, code: String): Session {
        val json = request(
            "/v1/auth/email/otp/verify", "POST",
            JSONObject().put("email", email).put("code", code),
        )
        return parseSession(json, email)
    }

    suspend fun loginPassword(email: String, password: String): Session {
        val json = request(
            "/v1/auth/login/password", "POST",
            JSONObject().put("email", email).put("password", password),
        )
        return parseSession(json, email)
    }

    suspend fun registerAccount(
        name: String,
        email: String,
        password: String,
        phone: String?,
        accountType: String,
        restaurantName: String? = null,
        restaurantAddress: String? = null,
        restaurantLat: Double? = null,
        restaurantLng: Double? = null,
        deliveryMode: String? = null,
        businessType: String? = null,
        vehicleType: String? = null,
        vehicleNumber: String? = null,
    ): Session {
        val body = JSONObject()
            .put("name", name)
            .put("email", email)
            .put("password", password)
            .put("accountType", accountType)
        if (!phone.isNullOrBlank()) body.put("phone", phone)
        if (accountType == "restaurant") {
            val restaurant = JSONObject()
                .put("name", restaurantName.orEmpty())
                .put("addressText", restaurantAddress.orEmpty())
                // New businesses are FoodBuzz-managed delivery only.
                .put("deliveryMode", deliveryMode ?: "platform")
            businessType?.let { restaurant.put("businessType", it) }
            if (restaurantLat != null && restaurantLng != null) {
                restaurant.put("lat", restaurantLat)
                restaurant.put("lng", restaurantLng)
            }
            body.put("restaurant", restaurant)
        }
        if (accountType == "rider") {
            body.put(
                "vehicle",
                JSONObject()
                    .put("type", vehicleType.orEmpty())
                    .put("number", vehicleNumber.orEmpty()),
            )
        }
        val json = request("/v1/auth/register", "POST", body)
        return parseSession(json, email)
    }

    /** Returns the dev-only reset code in local dev mode, else null. */
    suspend fun requestPasswordReset(email: String): String? {
        val json = request("/v1/auth/password/forgot/request", "POST", JSONObject().put("email", email))
        return json.optString("devCode").ifBlank { null }
    }

    suspend fun confirmPasswordReset(email: String, code: String, newPassword: String) {
        request(
            "/v1/auth/password/forgot/confirm", "POST",
            JSONObject().put("email", email).put("code", code).put("newPassword", newPassword),
        )
    }

    suspend fun requestEmailVerification(): String? {
        val json = request("/v1/auth/email/verification/request", "POST", JSONObject(), auth = true)
        return json.optString("devCode").ifBlank { null }
    }

    suspend fun verifyEmailCode(code: String) {
        request("/v1/auth/email/verify", "POST", JSONObject().put("code", code), auth = true)
    }

    suspend fun fetchMe(): Me {
        val user = request("/v1/me", auth = true).optJSONObject("user") ?: JSONObject()
        return Me(
            email = user.optString("email"),
            displayName = user.optStr("displayName"),
            phone = user.optStr("phone"),
            role = user.optString("role"),
            emailVerified = user.optBoolean("emailVerified"),
        )
    }

    suspend fun updatePhone(phone: String) {
        request("/v1/me", "PATCH", JSONObject().put("phone", phone), auth = true)
    }

    // ── Browse ──────────────────────────────────────────────────────────────

    private fun parseRestaurant(json: JSONObject): RestaurantSummary = RestaurantSummary(
        id = json.optString("id"),
        name = json.optString("name"),
        description = json.optStr("description"),
        imageUrl = json.optStr("image_url") ?: json.optStr("imageUrl"),
        logoUrl = json.optStr("logoUrl"),
        coverUrl = json.optStr("coverUrl"),
        etaMinutes = if (json.isNull("etaMinutes") && json.isNull("eta_minutes")) null
            else json.optInt("etaMinutes", json.optInt("eta_minutes")),
        cuisine = json.optStr("cuisine"),
        cuisineId = json.optStr("cuisineId"),
        businessType = json.optString("businessType").takeIf { it == "grocery" } ?: "restaurant",
        distanceKm = if (json.isNull("distanceKm")) null else json.optDouble("distanceKm"),
        offer = json.optJSONObject("offer")?.let { parseDiscoveryOffer(it) },
        addressText = json.optString("address_text", json.optString("addressText")).ifBlank { null },
        deliveryMode = json.optString("delivery_mode", json.optString("deliveryMode", "both")),
        ratingAvg = json.optDouble("rating_avg", json.optDouble("ratingAvg", 0.0)),
        ratingCount = json.optInt("rating_count", json.optInt("ratingCount", 0)),
        minOrderPoisha = json.optInt("min_order_poisha", json.optInt("minOrderPoisha", 0)),
    )

    suspend fun fetchRestaurants(query: String = ""): List<RestaurantSummary> {
        val path = if (query.isBlank()) "/v1/restaurants" else "/v1/restaurants?q=${java.net.URLEncoder.encode(query, "UTF-8")}"
        val items = request(path, auth = accessToken != null).optJSONArray("items") ?: JSONArray()
        // Defense in depth: restaurant surfaces never render grocery shops
        // (backend already enforces business_type server-side).
        return List(items.length()) { i -> parseRestaurant(items.optJSONObject(i) ?: JSONObject()) }
            .filter { it.businessType != "grocery" }
    }

    // ── Homepage slider + coupons (public) ──────────────────────────────────

    private fun parseBanner(json: JSONObject): HomeBanner = HomeBanner(
        id = json.optString("id"),
        title = json.optString("title"),
        subtitle = json.optString("subtitle").ifBlank { null },
        imageUrl = json.optString("imageUrl", json.optString("image_url")).ifBlank { null },
        ctaLabel = json.optStr("ctaLabel"),
        targetType = json.optString("targetType", "none"),
        targetValue = json.optString("targetValue").ifBlank { null },
        sortOrder = json.optInt("sortOrder"),
        isActive = json.optBoolean("isActive", true),
    )

    private fun parseGlobalCategory(json: JSONObject): GlobalCategory = GlobalCategory(
        id = json.optString("id"),
        name = json.optString("name"),
        description = json.optStr("description"),
        imageUrl = json.optString("imageUrl", json.optString("image_url")).ifBlank { null },
        sortOrder = json.optInt("sortOrder", json.optInt("sort_order")),
        isActive = json.optBoolean("isActive", true),
    )

    private fun parseGlobalCategories(json: JSONObject?, key: String = "globalCategories"): List<GlobalCategory> {
        val arr = json?.optJSONArray(key) ?: return emptyList()
        return List(arr.length()) { parseGlobalCategory(arr.optJSONObject(it) ?: JSONObject()) }
    }

    private fun parseDiscoveryOffer(json: JSONObject): DiscoveryOffer = DiscoveryOffer(
        id = json.optString("id"),
        code = json.optString("code"),
        type = json.optString("type"),
        value = json.optInt("value"),
        maxDiscountPoisha = if (json.isNull("maxDiscountPoisha")) null else json.optInt("maxDiscountPoisha"),
        minOrderPoisha = json.optInt("minOrderPoisha"),
        description = json.optStr("description"),
        campaignName = json.optStr("campaignName"),
        endsAt = if (json.isNull("endsAt")) null else json.optLong("endsAt"),
    )

    private fun parseModifierGroups(json: JSONArray?): List<ModifierGroup> {
        if (json == null) return emptyList()
        return List(json.length()) { g ->
            val group = json.optJSONObject(g) ?: JSONObject()
            val optsJson = group.optJSONArray("options") ?: JSONArray()
            val options = List(optsJson.length()) { o ->
                val opt = optsJson.optJSONObject(o) ?: JSONObject()
                ModifierOption(opt.optString("id"), opt.optString("name"), opt.optInt("priceDeltaPoisha"))
            }
            ModifierGroup(
                group.optString("id"),
                group.optString("name"),
                group.optInt("minSelect"),
                group.optInt("maxSelect"),
                options,
            )
        }
    }

    private fun parseDiscoveryProduct(json: JSONObject): DiscoveryProduct = DiscoveryProduct(
        id = json.optString("id"),
        name = json.optString("name"),
        imageUrl = json.optStr("imageUrl"),
        pricePoisha = json.optInt("pricePoisha"),
        compareAtPoisha = if (json.isNull("compareAtPoisha")) null else json.optInt("compareAtPoisha"),
        isVeg = json.optBoolean("isVeg"),
        isAvailable = json.optBoolean("isAvailable"),
        stockStatus = json.optString("stockStatus", "in_stock"),
        prepTimeMin = if (json.isNull("prepTimeMin")) null else json.optInt("prepTimeMin"),
        modifiers = parseModifierGroups(json.optJSONArray("modifiers")),
        restaurantId = json.optString("restaurantId"),
        restaurantName = json.optString("restaurantName"),
    )

    private fun parseDiscoveryPromo(json: JSONObject): DiscoveryPromo {
        val offer = parseDiscoveryOffer(json)
        return DiscoveryPromo(
            id = offer.id,
            code = offer.code,
            type = offer.type,
            value = offer.value,
            maxDiscountPoisha = offer.maxDiscountPoisha,
            minOrderPoisha = offer.minOrderPoisha,
            description = offer.description,
            campaignName = offer.campaignName,
            endsAt = offer.endsAt,
            restaurantId = json.optString("restaurantId").ifBlank { null },
            restaurantName = json.optStr("restaurantName"),
            restaurantImageUrl = json.optStr("restaurantImageUrl"),
        )
    }

    /** One homepage discovery request for every merchandising section. */
    suspend fun fetchDiscoveryHome(lat: Double? = null, lng: Double? = null, area: String? = null): List<DiscoverySection> {
        val params = mutableListOf<String>()
        if (lat != null && lng != null) {
            params.add("lat=$lat")
            params.add("lng=$lng")
        } else if (!area.isNullOrBlank()) {
            params.add("area=${java.net.URLEncoder.encode(area, "UTF-8")}")
        }
        val path = if (params.isEmpty()) "/v1/discovery/home" else "/v1/discovery/home?" + params.joinToString("&")
        val sectionsJson = request(path, auth = accessToken != null).optJSONArray("sections") ?: JSONArray()
        return List(sectionsJson.length()) { i ->
            val sec = sectionsJson.optJSONObject(i) ?: JSONObject()
            val itemsJson = sec.optJSONArray("items") ?: JSONArray()
            val type = sec.optString("type")
            DiscoverySection(
                key = sec.optString("key"),
                title = sec.optString("title"),
                type = type,
                order = sec.optInt("order"),
                description = sec.optStr("description"),
                bannerImageUrl = sec.optStr("bannerImageUrl"),
                startTime = sec.optStr("startTime"),
                endTime = sec.optStr("endTime"),
                restaurants = when (type) {
                    "restaurant_carousel", "banner" ->
                        List(itemsJson.length()) { j -> parseRestaurant(itemsJson.optJSONObject(j) ?: JSONObject()) }
                    "collection" -> {
                        val arr = sec.optJSONArray("restaurants") ?: JSONArray()
                        List(arr.length()) { j -> parseRestaurant(arr.optJSONObject(j) ?: JSONObject()) }
                    }
                    else -> emptyList()
                },
                products = when (type) {
                    "product_carousel" ->
                        List(itemsJson.length()) { j -> parseDiscoveryProduct(itemsJson.optJSONObject(j) ?: JSONObject()) }
                    "collection" -> {
                        val arr = sec.optJSONArray("products") ?: JSONArray()
                        List(arr.length()) { j -> parseDiscoveryProduct(arr.optJSONObject(j) ?: JSONObject()) }
                    }
                    else -> emptyList()
                },
                promos = if (type == "promo_carousel") {
                    List(itemsJson.length()) { j -> parseDiscoveryPromo(itemsJson.optJSONObject(j) ?: JSONObject()) }
                } else {
                    emptyList()
                },
            )
        }
    }

    data class FoodSearchItem(
        val id: String,
        val name: String,
        val description: String?,
        val pricePoisha: Int,
        val imageUrl: String?,
        val isVeg: Boolean,
        val stockStatus: String,
        val prepTimeMin: Int?,
        val categoryName: String?,
        val shopId: String,
        val shopName: String,
        val shopImageUrl: String?,
        val shopLogoUrl: String?,
    )

    data class RestaurantSearchResults(
        val restaurants: List<RestaurantSummary>,
        val foods: List<FoodSearchItem>,
    )

    /**
     * Unified restaurant-scope search: businesses matching the term (name/
     * description or any available menu item/category) plus matching food
     * items. Uses the existing /v1/restaurants endpoint (additive `foods`).
     */
    suspend fun fetchRestaurantSearch(query: String, foodOffset: Int = 0): RestaurantSearchResults {
        val q = java.net.URLEncoder.encode(query.trim(), "UTF-8")
        val json = request("/v1/restaurants?q=$q&limit=50&foodLimit=20&foodOffset=$foodOffset", auth = accessToken != null)
        val itemsJson = json.optJSONArray("items") ?: JSONArray()
        val foodsJson = json.optJSONArray("foods") ?: JSONArray()
        return RestaurantSearchResults(
            restaurants = List(itemsJson.length()) { parseRestaurant(itemsJson.optJSONObject(it) ?: JSONObject()) },
            foods = List(foodsJson.length()) { i ->
                val f = foodsJson.optJSONObject(i) ?: JSONObject()
                FoodSearchItem(
                    id = f.optString("id"),
                    name = f.optString("name"),
                    description = f.optStr("description"),
                    pricePoisha = f.optInt("pricePoisha"),
                    imageUrl = f.optStr("imageUrl"),
                    isVeg = f.optBoolean("isVeg"),
                    stockStatus = f.optString("stockStatus", "in_stock"),
                    prepTimeMin = if (f.isNull("prepTimeMin")) null else f.optInt("prepTimeMin"),
                    categoryName = f.optStr("categoryName"),
                    shopId = f.optString("shopId"),
                    shopName = f.optString("shopName"),
                    shopImageUrl = f.optStr("shopImageUrl"),
                    shopLogoUrl = f.optStr("shopLogoUrl"),
                )
            },
        )
    }

    /** Grocery shops only (backend-enforced business_type=grocery). */
    suspend fun fetchGroceryShops(cuisineId: String? = null, query: String? = null): List<RestaurantSummary> {
        val params = mutableListOf("limit=50")
        if (!cuisineId.isNullOrBlank()) params.add("cuisine=" + java.net.URLEncoder.encode(cuisineId, "UTF-8"))
        if (!query.isNullOrBlank()) params.add("q=" + java.net.URLEncoder.encode(query.trim(), "UTF-8"))
        val items = request("/v1/grocery/shops?" + params.joinToString("&")).optJSONArray("items") ?: JSONArray()
        return List(items.length()) { parseRestaurant(items.optJSONObject(it) ?: JSONObject()) }
    }

    data class GrocerySearchProduct(
        val id: String,
        val name: String,
        val description: String?,
        val pricePoisha: Int,
        val imageUrl: String?,
        val shopId: String,
        val shopName: String,
        val shopImageUrl: String?,
    )

    data class GrocerySearchResults(
        val shops: List<RestaurantSummary>,
        val products: List<GrocerySearchProduct>,
    )

    /** Typed grocery search: shops + products from grocery businesses only. */
    suspend fun fetchGrocerySearch(query: String): GrocerySearchResults {
        val json = request("/v1/grocery/search?q=" + java.net.URLEncoder.encode(query.trim(), "UTF-8"))
        val shopsJson = json.optJSONArray("shops") ?: JSONArray()
        val productsJson = json.optJSONArray("products") ?: JSONArray()
        return GrocerySearchResults(
            shops = List(shopsJson.length()) { parseRestaurant(shopsJson.optJSONObject(it) ?: JSONObject()) },
            products = List(productsJson.length()) { i ->
                val it = productsJson.optJSONObject(i) ?: JSONObject()
                GrocerySearchProduct(
                    id = it.optString("id"),
                    name = it.optString("name"),
                    description = it.optStr("description"),
                    pricePoisha = it.optInt("pricePoisha"),
                    imageUrl = it.optStr("imageUrl"),
                    shopId = it.optString("shopId"),
                    shopName = it.optString("shopName"),
                    shopImageUrl = it.optStr("shopImageUrl"),
                )
            },
        )
    }

    data class GroceryShopDetail(
        val shop: RestaurantSummary?,
        val items: List<MenuItem>,
    )

    /** Grocery shop detail with products (same MenuItem model as food menus). */
    suspend fun fetchGroceryShop(shopId: String): GroceryShopDetail {
        val json = request("/v1/grocery/shops/$shopId")
        val shop = json.optJSONObject("shop")?.let { parseRestaurant(it) }
        val itemsJson = json.optJSONArray("items") ?: JSONArray()
        val items = List(itemsJson.length()) { i ->
            val it = itemsJson.optJSONObject(i) ?: JSONObject()
            MenuItem(
                id = it.optString("id"),
                categoryId = it.optStr("categoryId"),
                name = it.optString("name"),
                description = it.optStr("description"),
                pricePoisha = it.optInt("pricePoisha"),
                imageUrl = it.optStr("imageUrl"),
                isVeg = it.optBoolean("isVeg"),
                isAvailable = it.optBoolean("isAvailable"),
                modifiers = emptyList(),
                compareAtPoisha = if (it.isNull("compareAtPoisha")) null else it.optInt("compareAtPoisha"),
                stockStatus = it.optString("stockStatus", "in_stock"),
                prepTimeMin = if (it.isNull("prepTimeMin")) null else it.optInt("prepTimeMin"),
                globalCategoryId = it.optStr("globalCategoryId"),
                globalCategoryName = it.optStr("categoryName"),
            )
        }
        return GroceryShopDetail(shop = shop, items = items)
    }

    /** Restaurant exploration with real backend filters/sort/pagination. */
    suspend fun fetchExploredRestaurants(
        sort: String = "recommended",
        minRating: Float? = null,
        cuisine: String? = null,
        offersOnly: Boolean = false,
        freeDelivery: Boolean = false,
        openOnly: Boolean = false,
        maxMinOrder: Int? = null,
        limit: Int = 20,
        offset: Int = 0,
    ): ExploredPage {
        val params = mutableListOf("sort=$sort", "limit=$limit", "offset=$offset")
        if (minRating != null && minRating > 0f) params.add("minRating=$minRating")
        if (!cuisine.isNullOrBlank()) params.add("cuisine=${java.net.URLEncoder.encode(cuisine, "UTF-8")}")
        if (offersOnly) params.add("offersOnly=1")
        if (freeDelivery) params.add("freeDelivery=1")
        if (openOnly) params.add("openOnly=1")
        if (maxMinOrder != null) params.add("maxMinOrder=$maxMinOrder")
        val json = request("/v1/restaurants?" + params.joinToString("&"), auth = accessToken != null)
        val itemsJson = json.optJSONArray("items") ?: JSONArray()
        val items = List(itemsJson.length()) { i -> parseRestaurant(itemsJson.optJSONObject(i) ?: JSONObject()) }
            .filter { it.businessType != "grocery" }
        val cuisinesJson = json.optJSONArray("cuisines") ?: JSONArray()
        val cuisines = List(cuisinesJson.length()) { i ->
            val entry = cuisinesJson.optJSONObject(i)
            if (entry != null) {
                parseGlobalCategory(entry)
            } else {
                GlobalCategory(id = cuisinesJson.optString(i), name = cuisinesJson.optString(i))
            }
        }.filter { it.id.isNotBlank() }
        return ExploredPage(items = items, total = json.optInt("total", items.size), cuisines = cuisines)
    }

    suspend fun fetchHomeBanners(): List<HomeBanner> {
        val items = request("/v1/home/banners").optJSONArray("items") ?: JSONArray()
        return List(items.length()) { i -> parseBanner(items.optJSONObject(i) ?: JSONObject()) }
    }

    suspend fun fetchHomeCoupons(): List<HomeCoupon> {
        // Authenticated when a session exists so the backend can apply
    // customer-only promotion eligibility; anonymous use stays public.
        val items = request("/v1/home/coupons", auth = true).optJSONArray("items") ?: JSONArray()
        return List(items.length()) { i ->
            val c = items.optJSONObject(i) ?: JSONObject()
            HomeCoupon(
                code = c.optString("code"),
                description = c.optStr("description"),
                type = c.optString("type"),
                value = c.optInt("value"),
                maxDiscountPoisha = if (c.isNull("maxDiscountPoisha")) null else c.optInt("maxDiscountPoisha"),
                minOrderPoisha = c.optInt("minOrderPoisha"),
                campaignName = c.optStr("campaignName"),
                endsAt = if (c.isNull("endsAt")) null else c.optLong("endsAt"),
            )
        }
    }

    suspend fun fetchMenu(restaurantId: String): MenuData {
        val json = request("/v1/restaurants/$restaurantId/menu")
        val restaurant = parseRestaurant(json.optJSONObject("restaurant") ?: JSONObject())
        val catsJson = json.optJSONArray("categories") ?: JSONArray()
        val categories = List(catsJson.length()) { i ->
            val c = catsJson.optJSONObject(i) ?: JSONObject()
            MenuCategory(c.optString("id"), c.optString("name"))
        }
        val itemsJson = json.optJSONArray("items") ?: JSONArray()
        val items = List(itemsJson.length()) { i ->
            val item = itemsJson.optJSONObject(i) ?: JSONObject()
            val groupsJson = item.optJSONArray("modifiers") ?: JSONArray()
            val groups = List(groupsJson.length()) { g ->
                val group = groupsJson.optJSONObject(g) ?: JSONObject()
                val optsJson = group.optJSONArray("options") ?: JSONArray()
                val options = List(optsJson.length()) { o ->
                    val opt = optsJson.optJSONObject(o) ?: JSONObject()
                    ModifierOption(
                        opt.optString("id"),
                        opt.optString("name"),
                        opt.optInt("priceDeltaPoisha"),
                    )
                }
                ModifierGroup(
                    group.optString("id"),
                    group.optString("name"),
                    group.optInt("minSelect"),
                    group.optInt("maxSelect"),
                    options,
                )
            }
            MenuItem(
                id = item.optString("id"),
                categoryId = item.optStr("category_id"),
                name = item.optString("name"),
                description = item.optStr("description"),
                pricePoisha = item.optInt("price_poisha"),
                imageUrl = item.optStr("image_url"),
                isVeg = item.optInt("is_veg") == 1,
                isAvailable = item.optInt("is_available") == 1,
                modifiers = groups,
                compareAtPoisha = if (item.isNull("compare_at_poisha")) null else item.optInt("compare_at_poisha"),
                stockStatus = item.optString("stock_status", "in_stock"),
                isHidden = item.optInt("is_hidden") == 1 || item.optBoolean("is_hidden"),
                prepTimeMin = if (item.isNull("prep_time_min")) null else item.optInt("prep_time_min"),
                ingredients = item.optStr("ingredients"),
                dietaryInfo = item.optStr("dietary_info"),
                isFeatured = item.optInt("is_featured") == 1 || item.optBoolean("is_featured"),
                globalCategoryId = item.optStr("global_category_id"),
                globalCategoryName = item.optStr("global_category_name"),
            )
        }
        return MenuData(restaurant, categories, items, parseGlobalCategories(json))
    }

    // ── Cart ────────────────────────────────────────────────────────────────

    private fun parseModifiers(json: JSONArray?): List<ModifierSnapshot> {
        if (json == null) return emptyList()
        return List(json.length()) { i ->
            val m = json.optJSONObject(i) ?: JSONObject()
            ModifierSnapshot(
                m.optString("optionId"),
                m.optString("groupName"),
                m.optString("name"),
                m.optInt("priceDeltaPoisha"),
            )
        }
    }

    internal fun parseCart(json: JSONObject): CartState {
        val restaurant = json.optJSONObject("restaurant")
        val promo = json.optJSONObject("promo")
        val itemsJson = json.optJSONArray("items") ?: JSONArray()
        val items = List(itemsJson.length()) { i ->
            val item = itemsJson.optJSONObject(i) ?: JSONObject()
            CartItem(
                id = item.optString("id"),
                menuItemId = item.optString("menuItemId"),
                name = item.optString("name"),
                imageUrl = item.optStr("imageUrl"),
                unitPricePoisha = item.optInt("unitPricePoisha"),
                qty = item.optInt("qty"),
                note = item.optStr("note"),
                modifiers = parseModifiers(item.optJSONArray("modifiers")),
                lineTotalPoisha = item.optInt("lineTotalPoisha"),
            )
        }
        val businessesJson = json.optJSONArray("businesses") ?: JSONArray()
        val businesses = List(businessesJson.length()) { i ->
            val b = businessesJson.optJSONObject(i) ?: JSONObject()
            val bItemsJson = b.optJSONArray("items") ?: JSONArray()
            val bItems = List(bItemsJson.length()) { j ->
                val item = bItemsJson.optJSONObject(j) ?: JSONObject()
                CartItem(
                    id = item.optString("id"),
                    menuItemId = item.optString("menuItemId"),
                    name = item.optString("name"),
                    imageUrl = item.optStr("imageUrl"),
                    unitPricePoisha = item.optInt("unitPricePoisha"),
                    qty = item.optInt("qty"),
                    note = item.optStr("note"),
                    modifiers = parseModifiers(item.optJSONArray("modifiers")),
                    lineTotalPoisha = item.optInt("lineTotalPoisha"),
                )
            }
            CartBusiness(
                restaurantId = b.optString("id"),
                name = b.optString("name"),
                deliveryMode = b.optString("deliveryMode", "both"),
                businessType = b.optString("businessType", "restaurant"),
                logoImageId = b.optStr("logoImageId"),
                imageUrl = b.optStr("imageUrl"),
                addressText = b.optStr("addressText"),
                lat = if (b.isNull("lat")) null else b.optDouble("lat"),
                lng = if (b.isNull("lng")) null else b.optDouble("lng"),
                items = bItems,
                subtotalPoisha = b.optInt("subtotalPoisha"),
            )
        }
        return CartState(
            restaurantId = restaurant?.optString("id")?.ifBlank { null },
            restaurantName = restaurant?.optString("name"),
            restaurantLogoImageId = restaurant?.optStr("logoImageId") ?: restaurant?.optStr("logo_image_id"),
            restaurantImageUrl = restaurant?.optStr("imageUrl") ?: restaurant?.optStr("image_url"),
            promoCode = promo?.optString("code")?.ifBlank { null },
            items = items,
            businesses = businesses,
            itemCount = json.optInt("itemCount"),
            subtotalPoisha = json.optInt("subtotalPoisha"),
            discountPoisha = json.optInt("discountPoisha"),
        )
    }

    fun trackGuest(stage: Int) {
        val id = GuestCart.visit()
        if (GuestCart.stage() >= stage) return
        GuestCart.reached(id,stage)
        dedupeScope.launch {
            runCatching {
                request("/v1/cart/guest-visit", "POST", JSONObject().put("id",id).put("stage",stage), auth = stage == 4)
            }
        }
    }

    suspend fun guestFee(ids: List<String>, lat: Double, lng: Double): Int =
        request("/v1/orders/guest-fee", "POST", JSONObject().put("ids",JSONArray(ids))
            .put("lat",lat).put("lng",lng)).getInt("deliveryFeePoisha")

    suspend fun fetchCart(): CartState = cartRequestMutex.withLock {
        if (accessToken == null) return@withLock GuestCart.read()
        parseCart(request("/v1/cart", auth = true))
    }

    suspend fun addToCart(
        menuItemId: String,
        qty: Int,
        note: String?,
        optionIds: List<String>,
        idempotencyKey: String? = null,
    ): CartState = cartRequestMutex.withLock {
        val body = JSONObject()
            .put("menuItemId", menuItemId)
            .put("qty", qty)
            .put("optionIds", JSONArray(optionIds))
        if (!note.isNullOrBlank()) body.put("note", note)
        if (accessToken == null) {
            val cart = GuestCart.add(body) { request("/v1/cart/guest-item", "POST", it) }
            trackGuest(2)
            return@withLock cart
        }
        val headers = if (idempotencyKey.isNullOrBlank()) emptyMap() else mapOf("Idempotency-Key" to idempotencyKey)
        parseCart(request("/v1/cart/items", "POST", body, auth = true, extraHeaders = headers))
    }

    suspend fun patchCartItemNote(itemId: String, note: String?): CartState = cartRequestMutex.withLock {
        if (accessToken == null) return@withLock GuestCart.edit(itemId, note = note)
        parseCart(request("/v1/cart/items/$itemId", "PATCH", JSONObject().put("note", note ?: JSONObject.NULL), auth = true))
    }

    suspend fun patchCartItem(itemId: String, qty: Int): CartState = cartRequestMutex.withLock {
        if (accessToken == null) return@withLock GuestCart.edit(itemId, qty)
        parseCart(request("/v1/cart/items/$itemId", "PATCH", JSONObject().put("qty", qty), auth = true))
    }

    suspend fun clearCart(): CartState = cartRequestMutex.withLock {
        if (accessToken == null) return@withLock GuestCart.clear()
        parseCart(request("/v1/cart/clear", "POST", JSONObject(), auth = true))
    }

    suspend fun applyPromo(code: String): CartState = cartRequestMutex.withLock {
        parseCart(request("/v1/cart/promo", "POST", JSONObject().put("code", code), auth = true))
    }

    suspend fun removePromo(): CartState = cartRequestMutex.withLock {
        parseCart(request("/v1/cart/promo", "DELETE", null, auth = true))
    }

    // ── Addresses ───────────────────────────────────────────────────────────

    private fun parseAddress(json: JSONObject): Address = Address(
        id = json.optString("id"),
        // optStr (not optString): a JSON-null label must become Kotlin null,
        // never the literal string "null" the header would display verbatim.
        label = json.optStr("label"),
        addressText = json.optStr("addressText") ?: "",
        area = json.optStr("area"),
        lat = if (json.isNull("lat")) null else json.optDouble("lat"),
        lng = if (json.isNull("lng")) null else json.optDouble("lng"),
        isDefault = json.optBoolean("isDefault"),
    )

    suspend fun fetchAddresses(): List<Address> {
        if (accessToken == null) return emptyList()
        val items = request("/v1/addresses", auth = true).optJSONArray("items") ?: JSONArray()
        return List(items.length()) { i -> parseAddress(items.optJSONObject(i) ?: JSONObject()) }
    }

    suspend fun createAddress(
        addressText: String,
        area: String?,
        lat: Double?,
        lng: Double?,
    ): Address {
        val body = JSONObject().put("addressText", addressText)
        if (!area.isNullOrBlank()) body.put("area", area)
        if (lat != null && lng != null) {
            body.put("lat", lat)
            body.put("lng", lng)
        }
        val json = request("/v1/addresses", "POST", body, auth = true)
        return parseAddress(json.optJSONObject("address") ?: JSONObject())
    }

    suspend fun setDefaultAddress(addressId: String): Address {
        val json = request("/v1/addresses/$addressId/default", "PATCH", JSONObject(), auth = true)
        return parseAddress(json.optJSONObject("address") ?: JSONObject())
    }

    suspend fun deleteAddress(addressId: String) {
        request("/v1/addresses/$addressId", "DELETE", null, auth = true)
    }

    // ── Payments config / quote / orders ────────────────────────────────────

    suspend fun fetchPaymentConfig(): PaymentConfig {
        val json = request("/v1/payments/config")
        return PaymentConfig(
            bkashNumber = json.optJSONObject("bkash")?.optString("number")?.ifBlank { null },
            nagadNumber = json.optJSONObject("nagad")?.optString("number")?.ifBlank { null },
        )
    }

    suspend fun quoteOrder(
        addressId: String?,
        lat: Double?,
        lng: Double?,
        membershipVoucherCode: String? = null,
    ): Quote {
        val body = JSONObject()
        if (addressId != null) body.put("addressId", addressId)
        if (lat != null && lng != null) {
            body.put("lat", lat)
            body.put("lng", lng)
        }
        if (!membershipVoucherCode.isNullOrBlank()) body.put("membershipVoucherCode", membershipVoucherCode.trim())
        val json = request("/v1/orders/quote", "POST", body, auth = true)
        val qBizJson = json.optJSONArray("businesses") ?: JSONArray()
        val previewJson = json.optJSONObject("membershipPreview")
        return Quote(
            subtotalPoisha = json.optInt("subtotalPoisha"),
            discountPoisha = json.optInt("discountPoisha"),
            deliveryFeePoisha = json.optInt("deliveryFeePoisha"),
            totalPoisha = json.optInt("totalPoisha"),
            distanceKm = json.optDouble("distanceKm"),
            deliveryType = json.optString("deliveryType"),
            routeDistanceKm = if (json.isNull("routeDistanceKm")) null else json.optDouble("routeDistanceKm"),
            isMultiVendor = json.optBoolean("isMultiVendor"),
            businesses = List(qBizJson.length()) { i ->
                val b = qBizJson.optJSONObject(i) ?: JSONObject()
                QuoteBusiness(
                    restaurantId = b.optString("restaurantId"),
                    name = b.optString("name"),
                    businessType = b.optString("businessType", "restaurant"),
                    subtotalPoisha = b.optInt("subtotalPoisha"),
                )
            },
            membershipPreview = previewJson?.let { pj ->
                MembershipPreview(
                    planName = pj.optString("planName"),
                    restaurantDiscountPoisha = pj.optInt("restaurantDiscountPoisha"),
                    groceryDiscountPoisha = pj.optInt("groceryDiscountPoisha"),
                    voucherDiscountPoisha = pj.optInt("voucherDiscountPoisha"),
                    deliveryDiscountPoisha = pj.optInt("deliveryDiscountPoisha"),
                    deliveryUsesRemaining = pj.optInt("deliveryUsesRemaining"),
                )
            },
        )
    }

    private fun parseOrder(json: JSONObject): Order {
        val itemsJson = json.optJSONArray("items") ?: JSONArray()
        val items = List(itemsJson.length()) { i ->
            val item = itemsJson.optJSONObject(i) ?: JSONObject()
            OrderItem(
                name = item.optString("name"),
                imageUrl = item.optStr("imageUrl"),
                unitPricePoisha = item.optInt("unitPricePoisha"),
                qty = item.optInt("qty"),
                modifiers = parseModifiers(item.optJSONArray("modifiers")),
                note = item.optStr("note"),
                lineTotalPoisha = item.optInt("lineTotalPoisha"),
            )
        }
        val eventsJson = json.optJSONArray("events") ?: JSONArray()
        val events = List(eventsJson.length()) { i ->
            val e = eventsJson.optJSONObject(i) ?: JSONObject()
            OrderEvent(e.optString("status"), e.optString("note").ifBlank { null }, e.optString("actorType"), e.optLong("createdAt"))
        }
        val claimJson = json.optJSONObject("paymentClaim")
        val claim = claimJson?.let {
            PaymentClaim(it.optString("method"), it.optString("trxId"), it.optInt("amountPoisha"), it.optString("status"))
        }
        return Order(
            id = json.optString("id"),
            orderCode = json.optString("orderCode"),
            status = json.optString("status"),
            paymentMethod = json.optString("paymentMethod"),
            paymentStatus = json.optString("paymentStatus"),
            deliveryType = json.optString("deliveryType"),
            restaurantName = json.optString("restaurantName"),
            customerName = json.optStr("customerName"),
            customerPhone = json.optStr("customerPhone"),
            addressText = json.optStr("addressText"),
            lat = if (json.isNull("lat")) null else json.optDouble("lat"),
            lng = if (json.isNull("lng")) null else json.optDouble("lng"),
            subtotalPoisha = json.optInt("subtotalPoisha"),
            discountPoisha = json.optInt("discountPoisha"),
            deliveryFeePoisha = json.optInt("deliveryFeePoisha"),
            totalPoisha = json.optInt("totalPoisha"),
            promoCode = json.optStr("promoCode"),
            scheduledAt = if (json.isNull("scheduledAt")) null else json.optLong("scheduledAt"),
            riderId = json.optStr("riderId"),
            riderAvatarUrl = json.optStr("riderAvatarUrl"),
            riderName = json.optStr("riderName"),
            assignmentStatus = json.optStr("assignmentStatus") ?: "none",
            // optStr, not optString: single orders carry JSON-null here and
            // optString surfaces it as the literal string "null", which
            // Buy Again then sent as the reorder target id (404 bug).
            parentOrderId = json.optStr("parentOrderId"),
            distanceKm = if (json.isNull("distanceKm")) null else json.optDouble("distanceKm"),
            deliveryInstructions = json.optStr("deliveryInstructions"),
            deliveryOtp = json.optStr("deliveryOtp"),
            deliveryOtpRequired = json.optBoolean("deliveryOtpRequired"),
            deliveryOtpLocked = json.optBoolean("deliveryOtpLocked"),
            restaurantRiderName = json.optStr("restaurantRiderName"),
            restaurantRiderPhone = json.optStr("restaurantRiderPhone"),
            items = items,
            events = events,
            paymentClaim = claim,
            placedAt = json.optLong("placedAt"),
        )
    }

    suspend fun placeOrderWithKey(
        paymentMethod: String,
        customerPhone: String,
        addressId: String?,
        addressText: String?,
        lat: Double?,
        lng: Double?,
        instructions: String?,
        idempotencyKey: String,
        scheduledAt: Long? = null,
        membershipVoucherCode: String? = null,
    ): Order = withContext(Dispatchers.IO) {
        val body = JSONObject()
            .put("paymentMethod", paymentMethod)
            .put("customerPhone", customerPhone)
        if (addressId != null) body.put("addressId", addressId)
        if (!addressText.isNullOrBlank()) body.put("addressText", addressText)
        if (lat != null && lng != null) {
            body.put("lat", lat)
            body.put("lng", lng)
        }
        if (!instructions.isNullOrBlank()) body.put("deliveryInstructions", instructions)
        if (scheduledAt != null) body.put("scheduledAt", scheduledAt)
        if (!membershipVoucherCode.isNullOrBlank()) body.put("membershipVoucherCode", membershipVoucherCode.trim())

        val json = request("/v1/orders", "POST", body, auth = true,
            extraHeaders = mapOf("Idempotency-Key" to idempotencyKey))
        parseOrder(json.optJSONObject("order") ?: JSONObject())
    }

    suspend fun createSupportTicket(category: String, subject: String, description: String, orderId: String?, refundPoisha: Int?, requestKey: String): JSONObject {
        val body = JSONObject().put("category", category).put("subject", subject).put("description", description)
            .put("idempotencyKey", requestKey)
        if (!orderId.isNullOrBlank()) body.put("orderId", orderId)
        if (refundPoisha != null) body.put("requestedRefundPoisha", refundPoisha)
        return request("/v1/support", "POST", body, auth = true).optJSONObject("ticket") ?: JSONObject()
    }

    suspend fun fetchSupportTickets(): List<JSONObject> {
        val items = request("/v1/support/mine", auth = true).optJSONArray("tickets") ?: JSONArray()
        return List(items.length()) { i -> items.optJSONObject(i) ?: JSONObject() }
    }

    suspend fun fetchSupportMessages(ticketId: String): List<JSONObject> {
        val items = request("/v1/support/$ticketId/messages", auth = true).optJSONArray("messages") ?: JSONArray()
        return List(items.length()) { i -> items.optJSONObject(i) ?: JSONObject() }
    }

    suspend fun sendSupportMessage(ticketId: String, body: String, clientKey: String): ChatMessage {
        val payload = JSONObject().put("body", body).put("clientKey", clientKey)
        val receipt = request("/v1/support/$ticketId/messages", "POST", payload, auth = true)
        return ChatMessage(receipt.getString("id"), "", "customer", body, receipt.getLong("createdAt"), true)
    }

    suspend fun fetchOrders(): List<Order> {
        val items = request("/v1/orders", auth = true).optJSONArray("items") ?: JSONArray()
        return List(items.length()) { i -> parseOrder(items.optJSONObject(i) ?: JSONObject()) }
    }

    suspend fun fetchOrder(id: String): Order =
        parseOrder(request("/v1/orders/$id", auth = true).optJSONObject("order") ?: JSONObject())

    /**
     * "Buy again": re-adds a delivered order's items at current
     * prices/stock (server-resolved, merged into the existing cart).
     * The idempotency key makes repeated taps/retries replay the stored
     * result instead of double-adding.
     */
    suspend fun reorderOrder(orderId: String, idempotencyKey: String): ReorderResult = cartRequestMutex.withLock {
        // Sanitized diagnostics: id kind + prefix only (never tokens/PII).
        android.util.Log.d(
            "FBReorder",
            "POST /v1/orders/${if (orderId.length == 36) "db-uuid" else "other"}:${orderId.take(8)}/reorder",
        )
        val json = try {
            request(
                "/v1/orders/$orderId/reorder", "POST",
                JSONObject().put("idempotencyKey", idempotencyKey), auth = true,
            )
        } catch (e: ApiException) {
            android.util.Log.d("FBReorder", "reorder failed id=${orderId.take(8)} code=${e.code}")
            throw e
        }
        val addedJson = json.optJSONArray("added") ?: JSONArray()
        val added = List(addedJson.length()) { i ->
            val o = addedJson.optJSONObject(i) ?: JSONObject()
            ReorderAddedItem(
                menuItemId = o.optString("menuItemId"),
                name = o.optString("name"),
                restaurantId = o.optString("restaurantId"),
                restaurantName = o.optString("restaurantName"),
                qty = o.optInt("qty"),
                requestedQty = o.optInt("requestedQty"),
                previousUnitPricePoisha = o.optInt("previousUnitPricePoisha"),
                currentUnitPricePoisha = o.optInt("currentUnitPricePoisha"),
            )
        }
        val skippedJson = json.optJSONArray("skipped") ?: JSONArray()
        val skipped = List(skippedJson.length()) { i ->
            val o = skippedJson.optJSONObject(i) ?: JSONObject()
            ReorderSkippedItem(
                menuItemId = o.optStr("menuItemId"),
                name = o.optString("name"),
                restaurantName = o.optStr("restaurantName"),
                reason = o.optString("reason"),
            )
        }
        ReorderResult(added, skipped, json.optJSONObject("cart")?.let { parseCart(it) }, json.optBoolean("replayed"))
    }

    suspend fun notices() = request("/v1/notices", auth = true).getJSONArray("notices")

    suspend fun readNotice(id: String) =
        request("/v1/notices/${android.net.Uri.encode(id)}/read", "POST", JSONObject(), auth = true)

    suspend fun markAllNoticesRead() =
        request("/v1/notices/read-all", "POST", JSONObject(), auth = true)

    suspend fun funding(admin: Boolean = false, offset: Int = 0) =
        request(if (admin) "/v1/admin/funding" else "/v1/wallet/funding?offset=$offset", auth = true)

    suspend fun requestFunds(method: String, amount: Int, sender: String, trx: String, key: String) =
        request("/v1/wallet/funding", "POST", JSONObject().put("method", method).put("amountPoisha", amount)
            .put("sender", sender).put("trxId", trx).put("idempotencyKey", key), auth = true)

    suspend fun reviewFunds(id: String, status: String, receipt: String, reason: String) =
        request("/v1/admin/funding/$id/review", "POST", JSONObject().put("status", status)
            .put("receipt", receipt).put("reason", reason.trim()), auth = true)

    suspend fun deliveryRates() = request("/v1/admin/funding/rate", auth = true)

    suspend fun saveDeliveryRates(version: Int, normal: Int, pro: Int, plus: Int) =
        request("/v1/admin/funding/rate", "POST", JSONObject().put("version", version)
            .put("pointsPer100", normal).put("proPointsPer100", pro).put("plusPointsPer100", plus), auth = true)

    suspend fun fetchWallet(): WalletSummary {
        val json = request("/v1/wallet", auth = true)
        return WalletSummary(
            availablePoisha = json.optInt("availablePoisha"),
            reservedPoisha = json.optInt("reservedPoisha"),
        )
    }

    suspend fun fetchWalletTransactions(limit: Int = 50, offset: Int = 0): List<WalletTransaction> {
        val items = request("/v1/wallet/transactions?limit=$limit&offset=$offset", auth = true)
            .optJSONArray("transactions") ?: JSONArray()
        return List(items.length()) { i -> parseWalletTransaction(items.optJSONObject(i) ?: JSONObject()) }
    }

    suspend fun fetchWalletTransaction(id: String): WalletTransactionDetail {
        val json = request("/v1/wallet/transactions/$id", auth = true)
        val refund = json.optJSONObject("refund")
        val chainJson = json.optJSONArray("chain") ?: JSONArray()
        return WalletTransactionDetail(
            transaction = parseWalletTransaction(json.optJSONObject("transaction") ?: JSONObject()),
            chain = List(chainJson.length()) { i -> parseWalletTransaction(chainJson.optJSONObject(i) ?: JSONObject()) },
            refundMethod = refund?.optStr("method"),
            refundAmountPoisha = refund?.optInt("amountPoisha"),
            refundStatus = refund?.optStr("status"),
        )
    }

    private fun parseWalletTransaction(json: JSONObject): WalletTransaction = WalletTransaction(
        id = json.optString("id"),
        kind = json.optString("kind"),
        amountPoisha = json.optInt("amountPoisha"),
        status = json.optStr("status") ?: "pending",
        orderId = json.optStr("orderId"),
        orderCode = json.optStr("orderCode"),
        parentOrderId = json.optStr("parentOrderId"),
        reservationId = json.optStr("reservationId"),
        refundId = json.optStr("refundId"),
        reason = json.optStr("reason"),
        balanceAfterPoisha = json.optInt("balanceAfterPoisha"),
        createdAt = json.optLong("createdAt"),
    )

    suspend fun claimPayment(orderId: String, method: String, trxId: String, senderNumber: String) {
        val body = JSONObject()
            .put("method", method)
            .put("trxId", trxId)
            .put("senderNumber", senderNumber)
        request("/v1/orders/$orderId/payment/claim", "POST", body, auth = true)
    }

    suspend fun cancelOrder(id: String, reason: String? = null): Order =
        parseOrder(
            request("/v1/orders/$id/cancel", "POST", JSONObject().put("reason", reason), auth = true)
                .optJSONObject("order") ?: JSONObject(),
        )

    /** Latest rider GPS for an order (Durable Object via the API). */
    suspend fun fetchTracking(orderId: String): TrackingInfo {
        val json = request("/v1/orders/$orderId/track", auth = true)
        return TrackingInfo(
            available = json.optBoolean("available"),
            status = json.optString("status"),
            lat = if (json.isNull("lat")) null else json.optDouble("lat"),
            lng = if (json.isNull("lng")) null else json.optDouble("lng"),
            updatedAt = json.optLong("updatedAt"),
            distanceKm = if (json.isNull("distanceKm")) null else json.optDouble("distanceKm"),
        )
    }

    // ── Order chat (Item 7) ─────────────────────────────────────────────────
    // Chat GETs are never response-cached (cacheTtlMs falls through to 0 for
    // /v1/chat) and poll with ?after= so only new messages transfer.

    private fun parseChatMessage(json: JSONObject): ChatMessage = ChatMessage(
        id = json.optString("id"),
        senderUserId = json.optString("senderUserId"),
        senderRole = json.optString("senderRole"),
        body = json.optString("body"),
        createdAt = json.optLong("createdAt"),
        isMine = json.optBoolean("isMine"),
        threadKind = json.optStr("threadKind") ?: "order",
        threadId = json.optStr("threadId") ?: "",
        vendorOrderId = json.optStr("vendorOrderId"),
        vendorName = json.optStr("vendorName"),
    )

    private fun parseChatVendor(json: JSONObject): ChatVendor = ChatVendor(
        vendorOrderId = json.optStr("vendorOrderId") ?: "",
        restaurantId = json.optStr("restaurantId") ?: "",
        restaurantName = json.optStr("restaurantName"),
        status = json.optStr("status") ?: "",
    )

    suspend fun fetchChatMessages(targetId: String, after: Long = 0L, afterId: String = ""): ChatFetchResult {
        val json = request("/v1/chat/$targetId/messages?after=$after&afterId=$afterId&limit=100", auth = true)
        val items = json.optJSONArray("messages") ?: JSONArray()
        val messages = List(items.length()) { i -> parseChatMessage(items.optJSONObject(i) ?: JSONObject()) }
        val vendorItems = json.optJSONArray("vendors") ?: JSONArray()
        val vendors = List(vendorItems.length()) { i -> parseChatVendor(vendorItems.optJSONObject(i) ?: JSONObject()) }
            .filter { it.vendorOrderId.isNotBlank() }
        return ChatFetchResult(messages = messages, vendors = vendors)
    }

    suspend fun sendChatMessage(
        targetId: String, workspace: String,
        body: String,
        clientMessageId: String? = null,
        vendorOrderId: String? = null,
    ): ChatMessage {
        val payload = JSONObject().put("body", body)
        payload.put("workspace", workspace)
        if (clientMessageId != null) payload.put("clientMessageId", clientMessageId)
        if (!vendorOrderId.isNullOrBlank()) payload.put("vendorOrderId", vendorOrderId)
        val json = request(
            "/v1/chat/$targetId/messages", "POST",
            payload, auth = true,
        )
        return parseChatMessage(json.optJSONObject("message") ?: JSONObject())
    }

    // ── Loyalty & subscriptions (Item 8) ────────────────────────────────────

    internal fun parseMembershipBenefits(json: JSONObject?): MembershipBenefits {
        if (json == null) return MembershipBenefits()
        return MembershipBenefits(
            restaurantDiscountPct = json.optInt("restaurantDiscountPct"),
            restaurantDiscountCapPoisha = json.optInt("restaurantDiscountCapPoisha"),
            restaurantMinOrderPoisha = json.optInt("restaurantMinOrderPoisha"),
            groceryDiscountPct = json.optInt("groceryDiscountPct"),
            groceryDiscountCapPoisha = json.optInt("groceryDiscountCapPoisha"),
            deliveryDiscountCount = json.optInt("deliveryDiscountCount"),
            deliveryDiscountCapPoisha = json.optInt("deliveryDiscountCapPoisha"),
            monthlyVoucherCount = json.optInt("monthlyVoucherCount"),
            voucherValuePoisha = json.optInt("voucherValuePoisha"),
            voucherMinOrderPoisha = json.optInt("voucherMinOrderPoisha"),
            birthdayRewardPoints = json.optInt("birthdayRewardPoints"),
            prioritySupport = json.optBoolean("prioritySupport"),
            memberDealsEnabled = json.optBoolean("memberDealsEnabled"),
            earlyAccessEnabled = json.optBoolean("earlyAccessEnabled"),
        )
    }

    private fun parseLoyaltyPlan(json: JSONObject): LoyaltyPlan = LoyaltyPlan(
        id = json.optString("id"),
        name = json.optString("name"),
        pricePoisha = json.optInt("pricePoisha"),
        durationDays = json.optInt("durationDays"),
        earnMultiplierX100 = json.optInt("earnMultiplierX100", 100),
        freeDeliveryWaived = json.optBoolean("freeDeliveryWaived"),
        benefits = parseMembershipBenefits(json.optJSONObject("benefits")),
        pointsPer100 = json.optInt("pointsPer100", -1).takeIf { it >= 0 },
    )

    private fun parseLoyaltySubscription(json: JSONObject?): LoyaltySubscription? {
        if (json == null) return null
        return LoyaltySubscription(
            id = json.optString("id"),
            planId = json.optString("planId"),
            planName = json.optString("planName"),
            startsAt = json.optLong("startsAt"),
            endsAt = json.optLong("endsAt"),
            earnMultiplierX100 = json.optInt("earnMultiplierX100", 100),
            pointsPer100 = json.optInt("pointsPer100", -1).takeIf { it >= 0 },
        )
    }

    suspend fun fetchLoyaltyMe(offset: Int = 0): LoyaltyMe {
        val json = request("/v1/loyalty/me?offset=$offset", auth = true)
        val plansJson = json.optJSONArray("plans") ?: JSONArray()
        // The server returns the last 20 ledger rows as "history"; parse them
        // so the rewards screen can show real earn/redeem activity (Test 23).
        val historyJson = json.optJSONArray("history") ?: JSONArray()
        val membershipJson = json.optJSONObject("membership")
        val membership = membershipJson?.let { mj ->
            val vouchersJson = mj.optJSONArray("vouchers") ?: JSONArray()
            MembershipInfo(
                subscriptionId = mj.optString("subscriptionId"),
                planId = mj.optString("planId"),
                planName = mj.optString("planName"),
                startsAt = mj.optLong("startsAt"),
                endsAt = mj.optLong("endsAt"),
                benefits = parseMembershipBenefits(mj.optJSONObject("benefits")),
                deliveryDiscountsUsed = mj.optInt("deliveryDiscountsUsed"),
                deliveryDiscountsTotal = mj.optInt("deliveryDiscountsTotal"),
                birthdayClaimedThisYear = mj.optBoolean("birthdayClaimedThisYear"),
                birthdayRewardPoints = mj.optInt("birthdayRewardPoints"),
                vouchers = List(vouchersJson.length()) { i ->
                    val v = vouchersJson.optJSONObject(i) ?: JSONObject()
                    MembershipVoucher(
                        id = v.optString("id"),
                        code = v.optString("code"),
                        valuePoisha = v.optInt("valuePoisha"),
                        minOrderPoisha = v.optInt("minOrderPoisha"),
                        status = v.optString("status", "available"),
                        expiresAt = v.optLong("expiresAt"),
                    )
                },
            )
        }
        return LoyaltyMe(
            pointsPer100 = json.optInt("pointsPer100", 100),
            pointsBalance = json.optInt("pointsBalance"),
            redeemablePoints = json.optInt("redeemablePoints"),
            redeemValuePoisha = json.optInt("redeemValuePoisha"),
            subscription = parseLoyaltySubscription(json.optJSONObject("subscription")),
            plans = List(plansJson.length()) { i -> parseLoyaltyPlan(plansJson.optJSONObject(i) ?: JSONObject()) },
            membership = membership,
            history = List(historyJson.length()) { i ->
                val h = historyJson.optJSONObject(i) ?: JSONObject()
                LoyaltyHistoryEntry(
                    id = h.optString("id"),
                    kind = h.optString("kind"),
                    points = h.optInt("points"),
                    orderId = h.optString("orderId").takeIf { it.isNotBlank() && it != "null" },
                    parentOrderId = h.optString("parentOrderId").takeIf { it.isNotBlank() && it != "null" },
                    reason = h.optString("reason").takeIf { it.isNotBlank() && it != "null" },
                    createdAt = h.optLong("createdAt"),
                )
            },
        )
    }

    suspend fun subscribePlan(planId: String, idempotencyKey: String): LoyaltySubscription {
        val json = request(
            "/v1/loyalty/subscribe", "POST",
            JSONObject().put("planId", planId).put("idempotencyKey", idempotencyKey), auth = true,
        )
        return parseLoyaltySubscription(json.optJSONObject("subscription")) ?: LoyaltySubscription("", planId, "", 0L, 0L, 100)
    }

    suspend fun claimBirthdayReward(idempotencyKey: String): BirthdayClaimResult {
        val json = request(
            "/v1/loyalty/birthday/claim", "POST",
            JSONObject().put("idempotencyKey", idempotencyKey), auth = true,
        )
        return BirthdayClaimResult(
            claimed = json.optBoolean("claimed"),
            alreadyClaimed = json.optBoolean("alreadyClaimed"),
            pointsAwarded = json.optInt("pointsAwarded"),
            replayed = json.optBoolean("replayed"),
        )
    }

    suspend fun redeemLoyaltyPoints(points: Int, idempotencyKey: String): LoyaltyRedeemResult {
        val json = request(
            "/v1/loyalty/redeem", "POST",
            JSONObject().put("points", points).put("idempotencyKey", idempotencyKey), auth = true,
        )
        return LoyaltyRedeemResult(
            redeemedPoints = json.optInt("redeemedPoints"),
            creditedPoisha = json.optInt("creditedPoisha"),
            replayed = json.optBoolean("replayed"),
        )
    }

    // ── Rider ───────────────────────────────────────────────────────────────

    private fun parseParentBundle(json: JSONObject): ParentBundle {
        val parentJson = json.optJSONObject("parent") ?: JSONObject()
        val subsJson = parentJson.optJSONArray("subOrders") ?: JSONArray()
        fun parseMetaItems(arr: JSONArray?): List<OrderItem> {
            if (arr == null) return emptyList()
            return List(arr.length()) { i ->
                val item = arr.optJSONObject(i) ?: JSONObject()
                OrderItem(
                    name = item.optString("name"),
                    imageUrl = item.optStr("imageUrl"),
                    unitPricePoisha = item.optInt("unitPricePoisha"),
                    qty = item.optInt("qty"),
                    modifiers = parseModifiers(item.optJSONArray("modifiers")),
                    note = item.optStr("note"),
                    lineTotalPoisha = item.optInt("lineTotalPoisha"),
                )
            }
        }
        val subsMeta = List(subsJson.length()) { i ->
            val sub = subsJson.optJSONObject(i) ?: JSONObject()
            ParentSubMeta(
                id = sub.optString("id"),
                orderCode = sub.optString("orderCode"),
                businessId = sub.optString("businessId"),
                businessType = sub.optString("businessType", "restaurant"),
                businessName = sub.optString("businessName"),
                pickupAddress = sub.optStr("pickupAddress"),
                pickupLat = if (sub.isNull("pickupLat")) null else sub.optDouble("pickupLat"),
                pickupLng = if (sub.isNull("pickupLng")) null else sub.optDouble("pickupLng"),
                pickupSequence = if (sub.isNull("pickupSequence")) null else sub.optInt("pickupSequence"),
                status = sub.optString("status"),
                subtotalPoisha = sub.optInt("subtotalPoisha"),
                discountPoisha = sub.optInt("discountPoisha"),
                totalPoisha = sub.optInt("totalPoisha"),
                paymentStatus = sub.optString("paymentStatus"),
                items = parseMetaItems(sub.optJSONArray("items")),
            )
        }
        val parentInfo = ParentInfo(
            id = parentJson.optString("id"),
            orderCode = parentJson.optString("orderCode"),
            status = parentJson.optString("status"),
            subtotalPoisha = parentJson.optInt("subtotalPoisha"),
            discountPoisha = parentJson.optInt("discountPoisha"),
            deliveryFeePoisha = parentJson.optInt("deliveryFeePoisha"),
            totalPoisha = parentJson.optInt("totalPoisha"),
            promoCode = parentJson.optString("promoCode").ifBlank { null },
            paymentMethod = parentJson.optString("paymentMethod"),
            paymentStatus = parentJson.optString("paymentStatus"),
            riderId = parentJson.optString("riderId").ifBlank { null },
            routeDistanceKm = if (parentJson.isNull("routeDistanceKm")) null else parentJson.optDouble("routeDistanceKm"),
            placedAt = parentJson.optLong("placedAt"),
            subs = subsMeta,
        )
        val subsJson2 = json.optJSONArray("subOrders") ?: JSONArray()
        val subOrders = List(subsJson2.length()) { i -> parseOrder(subsJson2.optJSONObject(i) ?: JSONObject()) }
        return ParentBundle(
            order = parseOrder(json.optJSONObject("order") ?: JSONObject()),
            parent = parentInfo,
            subOrders = subOrders,
        )
    }

    /** Customer/admin view of a parent (multi-vendor) delivery order. */
    suspend fun fetchParentBundle(orderId: String): ParentBundle =
        parseParentBundle(request("/v1/orders/$orderId", auth = true))

    /** Rider view of an assigned parent delivery (pickups + items). */
    suspend fun fetchRiderParentBundle(parentId: String): ParentBundle =
        parseParentBundle(request("/v1/rider/parent-orders/$parentId", auth = true))


    private fun parseRider(json: JSONObject): RiderInfo = RiderInfo(
        id = json.optString("id"),
        vehicleType = json.optStr("vehicleType"),
        vehicleNumber = json.optStr("vehicleNumber"),
        isOnline = json.optBoolean("isOnline"),
        isVerified = json.optBoolean("isVerified"),
        isActive = json.optBoolean("isActive"),
    )

    suspend fun fetchRiderMe(): RiderInfo =
        parseRider(request("/v1/rider/me", auth = true).optJSONObject("rider") ?: JSONObject())

    suspend fun changeVehicle(type: String, number: String): RiderInfo =
        parseRider(request("/v1/rider/vehicle", "POST", JSONObject()
            .put("vehicleType", type.trim()).put("vehicleNumber", number.trim()), auth = true).getJSONObject("rider"))

    suspend fun registerRider(vehicleType: String, vehicleNumber: String): RiderInfo {
        val body = JSONObject()
            .put("vehicleType", vehicleType)
            .put("vehicleNumber", vehicleNumber)
        return parseRider(request("/v1/rider/register", "POST", body, auth = true).optJSONObject("rider") ?: JSONObject())
    }

    suspend fun setRiderStatus(online: Boolean, lat: Double?, lng: Double?): RiderInfo {
        val body = JSONObject().put("online", online)
        if (lat != null && lng != null) {
            body.put("lat", lat)
            body.put("lng", lng)
        }
        return parseRider(request("/v1/rider/status", "POST", body, auth = true).optJSONObject("rider") ?: JSONObject())
    }

    suspend fun fetchRiderOrders(history: Boolean): List<Order> {
        val path = if (history) "/v1/rider/orders?history=1" else "/v1/rider/orders"
        val items = request(path, auth = true).optJSONArray("items") ?: JSONArray()
        return List(items.length()) { i -> parseOrder(items.optJSONObject(i) ?: JSONObject()) }
    }

    suspend fun fetchRiderOrder(id: String): Order =
        parseOrder(request("/v1/rider/orders/$id", auth = true).optJSONObject("order") ?: JSONObject())

    suspend fun riderTransition(orderId: String, action: String, deliveryOtp: String? = null): Order {
        val body = JSONObject().put("action", action)
        if (!deliveryOtp.isNullOrBlank()) body.put("deliveryOtp", deliveryOtp)
        return parseOrder(
            request("/v1/rider/orders/$orderId/transition", "POST", body, auth = true)
                .optJSONObject("order") ?: JSONObject(),
        )
    }

    suspend fun postRiderLocation(lat: Double, lng: Double, orderId: String?, ts: Long? = null) {
        val body = JSONObject().put("lat", lat).put("lng", lng)
        if (orderId != null) body.put("orderId", orderId)
        if (ts != null) body.put("ts", ts)
        request("/v1/rider/location", "POST", body, auth = true)
    }

    suspend fun fetchRiderOffers(): List<RiderOffer> {
        val items = request("/v1/rider/assignment-offers", auth = true).optJSONArray("items") ?: JSONArray()
        return List(items.length()) { i ->
            val o = items.optJSONObject(i) ?: JSONObject()
            RiderOffer(
                id = o.optString("id"),
                orderId = o.optString("orderId"),
                parentOrderId = o.optString("parentOrderId").ifBlank { null },
                pickups = o.optJSONArray("pickups")?.let { pickupsJson ->
                    List(pickupsJson.length()) { pi ->
                        val pk = pickupsJson.optJSONObject(pi) ?: JSONObject()
                        val pkItems = pk.optJSONArray("items") ?: JSONArray()
                        RiderOfferPickup(
                            subOrderId = pk.optString("subOrderId"),
                            businessName = pk.optString("businessName"),
                            pickupAddress = pk.optStr("pickupAddress"),
                            pickupLat = if (pk.isNull("pickupLat")) null else pk.optDouble("pickupLat"),
                            pickupLng = if (pk.isNull("pickupLng")) null else pk.optDouble("pickupLng"),
                            status = pk.optString("status"),
                            pickupSequence = if (pk.isNull("pickupSequence")) null else pk.optInt("pickupSequence"),
                            items = List(pkItems.length()) { pj ->
                                val it = pkItems.optJSONObject(pj) ?: JSONObject()
                                RiderOfferPickupItem(name = it.optString("name"), qty = it.optInt("qty"))
                            },
                        )
                    }
                },
                orderCode = o.optString("orderCode"),
                restaurantName = o.optString("restaurantName"),
                pickupAddress = o.optStr("pickupAddress"),
                deliveryAddress = o.optStr("deliveryAddress"),
                distanceKm = if (o.isNull("distanceKm")) null else o.optDouble("distanceKm"),
                deliveryDistanceKm = if (o.isNull("deliveryDistanceKm")) null else o.optDouble("deliveryDistanceKm"),
                estimatedEarningsPoisha = o.optInt("estimatedEarningsPoisha"),
                totalPoisha = o.optInt("totalPoisha"),
                expiresAt = o.optLong("expiresAt"),
            )
        }
    }

    suspend fun acceptRiderOffer(offerId: String): String =
        request("/v1/rider/assignment-offers/$offerId/accept", "POST", JSONObject(), auth = true).optString("orderId")

    suspend fun declineRiderOffer(offerId: String): String =
        request("/v1/rider/assignment-offers/$offerId/decline", "POST", JSONObject(), auth = true).optString("nextStatus")

    suspend fun fetchRiderEarnings(): RiderEarnings {
        val json = request("/v1/rider/earnings", auth = true)
        return RiderEarnings(
            launchAt = json.optLong("launchAt"),
            todayDelivered = json.optInt("todayDelivered").takeIf { json.has("todayDelivered") },
            todayCodPoisha = json.optInt("todayCodPoisha").takeIf { json.has("todayCodPoisha") },
            deliveredCount = json.optInt("deliveredCount"),
            deliveryFeePoisha = json.optInt("deliveryFeePoisha"),
            codCollectedPoisha = json.optInt("codCollectedPoisha"),
        )
    }

    // ── Restaurant partner (mobile) ─────────────────────────────────────────

    private fun brandingGalleryIds(json: JSONObject): List<String> {
        val arr = json.optJSONArray("galleryImageIds") ?: return emptyList()
        return List(arr.length()) { arr.optString(it) }.filter { it.isNotBlank() }
    }

    private fun brandingGalleryUrls(json: JSONObject): List<String> {
        val arr = json.optJSONArray("galleryUrls") ?: return emptyList()
        return List(arr.length()) { arr.optString(it) }.filter { it.isNotBlank() }
    }

    private fun parsePartnerRestaurant(json: JSONObject): PartnerRestaurant = PartnerRestaurant(
        id = json.optString("id"),
        name = json.optString("name"),
        imageUrl = json.optString("imageUrl", json.optString("image_url")).ifBlank { null },
        logoImageId = json.optString("logoImageId").ifBlank { null },
        logoUrl = json.optStr("logoUrl"),
        coverImageId = json.optString("coverImageId").ifBlank { null },
        coverUrl = json.optStr("coverUrl"),
        galleryImageIds = brandingGalleryIds(json),
        galleryUrls = brandingGalleryUrls(json),
        deliveryMode = json.optString("deliveryMode", "both"),
        businessType = json.optString("businessType").takeIf { it == "grocery" } ?: "restaurant",
        commissionPercent = json.optDouble("commissionPercent"),
        ratingAvg = json.optDouble("ratingAvg"),
        ratingCount = json.optInt("ratingCount"),
        isOpen = json.optBoolean("isOpen"),
        isActive = json.optBoolean("isActive"),
        minOrderPoisha = json.optInt("minOrderPoisha"),
        description = json.optStr("description"),
        addressText = json.optStr("addressText"),
        opensAt = json.optStr("opensAt"),
        closesAt = json.optStr("closesAt"),
    )

    suspend fun fetchPartnerRestaurant(): PartnerRestaurant =
        parsePartnerRestaurant(request("/v1/partner/restaurant", auth = true).optJSONObject("restaurant") ?: JSONObject())

    suspend fun setPartnerOpen(isOpen: Boolean): PartnerRestaurant =
        parsePartnerRestaurant(
            request("/v1/partner/restaurant", "PATCH", JSONObject().put("isOpen", isOpen), auth = true)
                .optJSONObject("restaurant") ?: JSONObject(),
        )

    suspend fun fetchPartnerOrders(filter: String): List<Order> {
        val items = request("/v1/partner/orders?filter=$filter", auth = true).optJSONArray("items") ?: JSONArray()
        return List(items.length()) { i -> parseOrder(items.optJSONObject(i) ?: JSONObject()) }
    }

    suspend fun partnerTransition(
        orderId: String,
        action: String,
        prepTimeMin: Int? = null,
        reason: String? = null,
        riderName: String? = null,
        riderPhone: String? = null,
        deliveryOtp: String? = null,
    ): Order {
        val body = JSONObject().put("action", action)
        if (prepTimeMin != null) body.put("prepTimeMin", prepTimeMin)
        if (reason != null) body.put("reason", reason)
        if (riderName != null) body.put("riderName", riderName)
        if (riderPhone != null) body.put("riderPhone", riderPhone)
        if (!deliveryOtp.isNullOrBlank()) body.put("deliveryOtp", deliveryOtp)
        return parseOrder(
            request("/v1/partner/orders/$orderId/transition", "POST", body, auth = true)
                .optJSONObject("order") ?: JSONObject(),
        )
    }

    suspend fun generateTrackingLink(orderId: String): String =
        request("/v1/partner/orders/$orderId/tracking-link", "POST", JSONObject(), auth = true)
            .optString("path")


    internal fun parsePartnerMenuItem(item: JSONObject): PartnerMenuItem {
        val groupsJson = item.optJSONArray("modifiers") ?: JSONArray()
        val groups = List(groupsJson.length()) { g ->
            val group = groupsJson.optJSONObject(g) ?: JSONObject()
            val optsJson = group.optJSONArray("options") ?: JSONArray()
            val options = List(optsJson.length()) { o ->
                val opt = optsJson.optJSONObject(o) ?: JSONObject()
                ModifierOption(
                    opt.optString("id"),
                    opt.optString("name"),
                    opt.optInt("priceDeltaPoisha"),
                )
            }
            ModifierGroup(
                group.optString("id"),
                group.optString("name"),
                group.optInt("minSelect"),
                group.optInt("maxSelect"),
                options,
            )
        }
        return PartnerMenuItem(
            id = item.optString("id"),
            categoryId = item.optStr("category_id"),
            name = item.optString("name"),
            description = item.optStr("description"),
            pricePoisha = item.optInt("price_poisha"),
            isVeg = item.optInt("is_veg") == 1 || item.optBoolean("is_veg"),
            isAvailable = item.optInt("is_available") == 1 || item.optBoolean("is_available"),
            imageUrl = item.optStr("image_url") ?: item.optStr("imageUrl"),
            compareAtPoisha = if (item.isNull("compare_at_poisha")) null else item.optInt("compare_at_poisha"),
            stockStatus = item.optString("stock_status", "in_stock"),
            isHidden = item.optInt("is_hidden") == 1 || item.optBoolean("is_hidden"),
            prepTimeMin = if (item.isNull("prep_time_min")) null else item.optInt("prep_time_min"),
            ingredients = item.optStr("ingredients"),
            dietaryInfo = item.optStr("dietary_info"),
            isFeatured = item.optInt("is_featured") == 1 || item.optBoolean("is_featured"),
            globalCategoryId = item.optStr("global_category_id"),
            unit = item.optStr("unit"),
            stockQuantity = if (item.isNull("stock_quantity")) null else item.optDouble("stock_quantity"),
            modifiers = groups,
        )
    }

    /**
     * Parses a partner menu-item mutation response ({ item: ... }) so the
     * partner panels can apply it locally instead of refetching the menu.
     */
    fun partnerItemFromResponse(json: JSONObject): PartnerMenuItem? =
        json.optJSONObject("item")?.let { parsePartnerMenuItem(it) }

    suspend fun fetchPartnerMenu(): PartnerMenu {
        val json = request("/v1/partner/menu", auth = true)
        val catsJson = json.optJSONArray("categories") ?: JSONArray()
        val categories = List(catsJson.length()) { i ->
            val c = catsJson.optJSONObject(i) ?: JSONObject()
            MenuCategory(
                id = c.optString("id"),
                name = c.optString("name"),
                imageUrl = c.optStr("image_url") ?: c.optStr("imageUrl"),
                isHidden = c.optInt("is_hidden") == 1 || c.optBoolean("isHidden"),
            )
        }
        val itemsJson = json.optJSONArray("items") ?: JSONArray()
        val items = List(itemsJson.length()) { i ->
            parsePartnerMenuItem(itemsJson.optJSONObject(i) ?: JSONObject())
        }
        return PartnerMenu(categories, items, parseGlobalCategories(json))
    }

    suspend fun createPartnerMenuItem(body: JSONObject): JSONObject =
        request("/v1/partner/menu-items", "POST", body, auth = true)

    suspend fun patchPartnerMenuItemFull(itemId: String, body: JSONObject): JSONObject =
        request("/v1/partner/menu-items/$itemId", "PATCH", body, auth = true)

    suspend fun deletePartnerMenuItem(itemId: String) {
        request("/v1/partner/menu-items/$itemId", "DELETE", null, auth = true)
    }

    suspend fun duplicatePartnerMenuItem(itemId: String): JSONObject =
        request("/v1/partner/menu-items/$itemId/duplicate", "POST", JSONObject(), auth = true)

    suspend fun createPartnerCategory(name: String, imageUrl: String? = null): MenuCategory {
        val body = JSONObject().put("name", name)
        if (!imageUrl.isNullOrBlank()) body.put("imageUrl", imageUrl)
        val cat = request("/v1/partner/categories", "POST", body, auth = true)
            .optJSONObject("category") ?: JSONObject()
        return MenuCategory(
            id = cat.optString("id"),
            name = cat.optString("name"),
            imageUrl = cat.optStr("imageUrl"),
            isHidden = cat.optBoolean("isHidden"),
        )
    }

    suspend fun patchPartnerCategory(categoryId: String, fields: JSONObject) {
        request("/v1/partner/categories/$categoryId", "PATCH", fields, auth = true)
    }

    suspend fun patchPartnerRestaurantFields(fields: JSONObject): PartnerRestaurant =
        parsePartnerRestaurant(
            request("/v1/partner/restaurant", "PATCH", fields, auth = true).optJSONObject("restaurant") ?: JSONObject(),
        )

    suspend fun fetchPartnerReports(days: Int): PartnerReports {
        val json = request("/v1/partner/reports?days=$days", auth = true)
        val dailyJson = json.optJSONArray("daily") ?: JSONArray()
        val topJson = json.optJSONArray("topProducts") ?: JSONArray()
        val prevJson = json.optJSONObject("previous") ?: JSONObject()
        val funnelJson = json.optJSONObject("funnel") ?: JSONObject()
        val splitJson = json.optJSONArray("paymentSplit") ?: JSONArray()
        val catJson = json.optJSONArray("topCategories") ?: JSONArray()
        return PartnerReports(
            launchAt = json.optLong("launchAt"),
            days = json.optInt("days", days),
            totalSalesPoisha = json.optInt("totalSalesPoisha"),
            completedOrders = json.optInt("completedOrders"),
            earningsPoisha = json.optInt("earningsPoisha"),
            commissionPercent = json.optDouble("commissionPercent"),
            commissionPoisha = json.optInt("commissionPoisha"),
            subtotalPoisha = json.optInt("subtotalPoisha"),
            discountPoisha = json.optInt("discountPoisha"),
            deliveryFeePoisha = json.optInt("deliveryFeePoisha"),
            avgOrderValuePoisha = json.optInt("avgOrderValuePoisha"),
            previous = ReportPrevious(
                totalSalesPoisha = prevJson.optInt("totalSalesPoisha"),
                completedOrders = prevJson.optInt("completedOrders"),
                earningsPoisha = prevJson.optInt("earningsPoisha"),
            ),
            funnel = OrderFunnel(
                total = funnelJson.optInt("total"),
                delivered = funnelJson.optInt("delivered"),
                rejected = funnelJson.optInt("rejected"),
                cancelled = funnelJson.optInt("cancelled"),
                inProgress = funnelJson.optInt("inProgress"),
            ),
            paymentSplit = List(splitJson.length()) { i ->
                val t = splitJson.optJSONObject(i) ?: JSONObject()
                PaymentSplitRow(
                    tender = t.optString("tender"),
                    orders = t.optInt("orders"),
                    salesPoisha = t.optInt("salesPoisha"),
                )
            },
            avgPrepMinutes = if (json.isNull("avgPrepMinutes")) null else json.optDouble("avgPrepMinutes"),
            totalProducts = json.optInt("totalProducts"),
            daily = List(dailyJson.length()) { i ->
                val d = dailyJson.optJSONObject(i) ?: JSONObject()
                DailySales(
                    day = d.optString("day"),
                    salesPoisha = d.optInt("salesPoisha"),
                    orders = d.optInt("orders"),
                    earningsPoisha = d.optInt("earningsPoisha"),
                )
            },
            topProducts = List(topJson.length()) { i ->
                val t = topJson.optJSONObject(i) ?: JSONObject()
                TopProduct(
                    name = t.optString("name"),
                    qtySold = t.optDouble("qtySold"),
                    unit = t.optStr("unit"),
                    revenuePoisha = t.optInt("revenuePoisha"),
                )
            },
            topCategories = List(catJson.length()) { i ->
                val t = catJson.optJSONObject(i) ?: JSONObject()
                TopCategory(name = t.optString("name"), qtySold = t.optDouble("qtySold"), revenuePoisha = t.optInt("revenuePoisha"))
            },
        )
    }

    private const val partnerFinance = "/v1/admin/partner-wallet"

    suspend fun partnerWallet(admin: Boolean, store: String? = null, page: Int = 0): JSONObject {
        val path = when {
            !admin -> "/v1/partner/wallet"
            store == null -> partnerFinance
            else -> "$partnerFinance/${java.net.URLEncoder.encode(store, "UTF-8")}"
        }
        return request("$path?page=$page", auth = true)
    }

    suspend fun partnerWalletRequest(body: JSONObject) =
        request("/v1/partner/wallet/requests", "POST", body, auth = true)

    suspend fun reviewPartnerRequest(id: String, approved: Boolean, evidence: String) =
        request("$partnerFinance/requests/$id/review", "POST", JSONObject()
            .put("status", if (approved) "approved" else "rejected")
            .put(if (approved) "reference" else "reason", evidence), auth = true)

    suspend fun savePartnerTerms(store: String, body: JSONObject) =
        request("$partnerFinance/${java.net.URLEncoder.encode(store, "UTF-8")}/limit", "POST", body, auth = true)

    private const val settlementAdmin = "/v1/admin/rider-settlement"
    private const val settlementRider = "/v1/rider/settlement"
    private fun statementPath(id: String) = "$settlementAdmin/riders/${java.net.URLEncoder.encode(id, "UTF-8")}"

    suspend fun settlement(riderId: String? = null): JSONObject =
        request(riderId?.let { statementPath(it) } ?: settlementRider, auth = true)

    suspend fun transferQueue(): JSONObject = request("$settlementAdmin?accounts=1", auth = true)

    internal fun codAccounts(accounts: JSONArray) = List(accounts.length()) { i ->
        val row = accounts.getJSONObject(i)
        CodAccount(row.getString("id"), row.optStr("name"), row.getInt("codDepositedPoisha"),
            row.getInt("codOutstandingPoisha"), row.optInt("riderCreditPoisha"))
    }

    suspend fun submitDeposit(method: String, sender: String, destination: String, amount: Int, reference: String): String =
        request("$settlementRider/transfers", "POST", JSONObject().put("method", method)
            .put("sender", sender).put("destination", destination).put("amountPoisha", amount).put("trxId", reference),
            auth = true).getString("status")

    suspend fun reviewDeposit(id: String, approved: Boolean, evidence: String) {
        request("$settlementAdmin/transfers/$id", "POST", JSONObject()
            .put("status", if (approved) "approved" else "rejected")
            .put(if (approved) "verifiedReference" else "reason", evidence), auth = true)
    }

    suspend fun updateCodLimit(version: Int, limit: Int) {
        request("$settlementAdmin/limit", "POST", JSONObject().put("version", version).put("limitPoisha", limit), auth = true)
    }

    suspend fun recordRiderPayout(id: String, amount: Int, receipt: String) {
        request("${statementPath(id)}/payout", "POST", JSONObject().put("amountPoisha", amount).put("receipt", receipt), auth = true)
    }

    private fun codPath(riderId: String?) = if (riderId == null) "/v1/rider/cod-deposits"
        else "/v1/admin/riders/${java.net.URLEncoder.encode(riderId, "UTF-8")}/cod-deposits"

    suspend fun codReceipts(riderId: String?): List<CodReceipt> {
        val rows = request(codPath(riderId), auth = true).getJSONArray("items")
        return List(rows.length()) { i ->
            val row = rows.getJSONObject(i)
            CodReceipt(row.getString("receipt"), row.getInt("amountPoisha"), row.getLong("createdAt"))
        }
    }

    suspend fun recordCod(riderId: String, amount: Int, receipt: String) {
        request(codPath(riderId), "POST", JSONObject().put("receipt", receipt).put("amountPoisha", amount), auth = true)
    }

    suspend fun fetchRiderReports(days: Int): RiderReports {
        val json = request("/v1/rider/reports?days=$days", auth = true)
        val dailyJson = json.optJSONArray("daily") ?: JSONArray()
        val prevJson = json.optJSONObject("previous") ?: JSONObject()
        val offersJson = json.optJSONObject("offers") ?: JSONObject()
        return RiderReports(
            launchAt = json.optLong("launchAt"),
            days = json.optInt("days", days),
            deliveredCount = json.optInt("deliveredCount"),
            deliveryFeePoisha = json.optInt("deliveryFeePoisha"),
            codCollectedPoisha = json.optInt("codCollectedPoisha"),
            codOrders = json.optInt("codOrders"),
            avgFeePerDeliveryPoisha = json.optInt("avgFeePerDeliveryPoisha"),
            previous = RiderReportPrevious(
                deliveredCount = prevJson.optInt("deliveredCount"),
                deliveryFeePoisha = prevJson.optInt("deliveryFeePoisha"),
                codCollectedPoisha = prevJson.optInt("codCollectedPoisha"),
            ),
            daily = List(dailyJson.length()) { i ->
                val d = dailyJson.optJSONObject(i) ?: JSONObject()
                RiderDailyReport(
                    day = d.optString("day"),
                    deliveries = d.optInt("deliveries"),
                    feesPoisha = d.optInt("feesPoisha"),
                    codPoisha = d.optInt("codPoisha"),
                )
            },
            offers = RiderOffers(
                accepted = offersJson.optInt("accepted"),
                declined = offersJson.optInt("declined"),
                expired = offersJson.optInt("expired"),
                cancelled = offersJson.optInt("cancelled"),
                acceptanceRate = if (offersJson.isNull("acceptanceRate")) null else offersJson.optDouble("acceptanceRate"),
            ),
            avgDeliveryMinutes = if (json.isNull("avgDeliveryMinutes")) null else json.optDouble("avgDeliveryMinutes"),
            onlineMinutes = if (json.isNull("onlineMinutes")) null else json.getInt("onlineMinutes"),
            codDepositedPoisha = if (json.isNull("codDepositedPoisha")) null else json.getInt("codDepositedPoisha"),
            codOutstandingPoisha = if (json.isNull("codOutstandingPoisha")) null else json.getInt("codOutstandingPoisha"),
        )
    }

    suspend fun deletePartnerCategory(categoryId: String) {
        request("/v1/partner/categories/$categoryId", "DELETE", null, auth = true)
    }

    /** THE shared multipart image upload used by menu photos, branding and avatars. */
    suspend fun uploadImageMultipart(path: String, bytes: ByteArray, mime: String): JSONObject = withContext(Dispatchers.IO) {
        val raw = withSessionRetry(sessions.current) { token ->
            val part = MultipartBody.Builder()
                .setType(MultipartBody.FORM)
                .addFormDataPart("image", "food.jpg", bytes.toRequestBody(mime.toMediaType()))
                .build()
            val b = Request.Builder().url(url(path)).post(part)
            token?.let { b.header("Authorization", "Bearer $it") }
            execute(b.build())
        }
        parse(raw)
    }

    /** Uploads a menu photo (multipart); returns the public path to store as imageUrl. */
    suspend fun uploadMenuImage(bytes: ByteArray, mime: String): String =
        uploadImageMultipart("/v1/partner/images", bytes, mime).optString("url")

    /** Pixabay search (backend-proxied; the API key never reaches the app). */
    suspend fun searchPixabayImages(query: String, page: Int, perPage: Int = 12): PixabaySearchPage {
        val q = java.net.URLEncoder.encode(query, "UTF-8")
        val json = request("/v1/partner/images/search?q=$q&page=$page&per_page=$perPage", auth = true)
        val arr = json.optJSONArray("results") ?: JSONArray()
        return PixabaySearchPage(
            totalHits = json.optInt("totalHits"),
            page = json.optInt("page", page),
            perPage = json.optInt("perPage", perPage),
            results = List(arr.length()) { i ->
                val o = arr.optJSONObject(i) ?: JSONObject()
                PixabayImage(
                    id = o.optLong("id"),
                    previewUrl = o.optString("previewUrl"),
                    fullUrl = o.optString("fullUrl"),
                    sourcePage = o.optStr("sourcePage") ?: "",
                    contributor = o.optStr("contributor") ?: "",
                    width = o.optInt("width"),
                    height = o.optInt("height"),
                )
            },
        )
    }

    /**
     * Imports a Pixabay photo into permanent FoodBuzz storage (server-side
     * download + validation) and returns its permanent image URL.
     */
    suspend fun selectPixabayImage(pixabayId: Long): String =
        request(
            "/v1/partner/images/from-pixabay", "POST",
            JSONObject().put("pixabayId", pixabayId), auth = true,
        ).optString("url")

    /** Uploads a branding image through the partner store; returns its image id. */
    suspend fun uploadPartnerImageId(bytes: ByteArray, mime: String): String =
        uploadImageMultipart("/v1/partner/images", bytes, mime).optString("id")

    /** Uploads a branding image through the admin-authorized store; returns its image id. */
    suspend fun uploadAdminImageId(bytes: ByteArray, mime: String): String =
        uploadImageMultipart("/v1/admin/images", bytes, mime).optString("id")

    // ── Unified profile (one system for all roles) ────────────────────────

    private fun parseUnifiedProfile(json: JSONObject): UnifiedProfile {
        val user = json.optJSONObject("user") ?: JSONObject()
        val caps = json.optJSONObject("capabilities") ?: JSONObject()
        val settings = json.optJSONObject("settings") ?: JSONObject()
        val restaurant = json.optJSONObject("restaurant")
        val rider = json.optJSONObject("rider")
        return UnifiedProfile(
            id = user.optString("id"),
            email = user.optString("email"),
            displayName = user.optStr("displayName"),
            phone = user.optStr("phone"),
            role = user.optString("role", "customer"),
            emailVerified = user.optBoolean("emailVerified"),
            avatarUrl = user.optStr("avatarUrl"),
            notificationsEnabled = settings.optBoolean("notificationsEnabled", true),
            offersEnabled = settings.optBoolean("offersEnabled", true),
            canEditPhoto = caps.optBoolean("canEditPhoto", true),
            canChangePassword = caps.optBoolean("canChangePassword", true),
            canEditNotifications = caps.optBoolean("canEditNotifications", true),
            brandingAccess = caps.optString("brandingAccess", "none"),
            canManageVerification = caps.optBoolean("canManageVerification", false),
            restaurantId = restaurant?.optString("id")?.ifBlank { null },
            restaurantName = restaurant?.optString("name")?.ifBlank { null },
            restaurantImageUrl = restaurant?.optStr("imageUrl"),
            logoImageId = restaurant?.optString("logoImageId")?.ifBlank { null },
            logoUrl = restaurant?.optStr("logoUrl"),
            coverImageId = restaurant?.optString("coverImageId")?.ifBlank { null },
            coverUrl = restaurant?.optStr("coverUrl"),
            galleryImageIds = restaurant?.let { brandingGalleryIds(it) } ?: emptyList(),
            galleryUrls = restaurant?.let { brandingGalleryUrls(it) } ?: emptyList(),
            riderVerified = rider?.optBoolean("isVerified"),
            riderVehicleType = rider?.optString("vehicleType")?.ifBlank { null },
            riderVehicleNumber = rider?.optString("vehicleNumber")?.ifBlank { null },
        )
    }

    suspend fun fetchUnifiedProfile(): UnifiedProfile =
        parseUnifiedProfile(request("/v1/profile", auth = true))

    suspend fun patchProfileDetails(displayName: String, phone: String?): UnifiedProfile {
        val body = JSONObject()
            .put("displayName", displayName)
            .put("phone", phone ?: JSONObject.NULL)
        return parseUnifiedProfile(request("/v1/profile", "PATCH", body, auth = true))
    }

    suspend fun patchProfileSettings(notificationsEnabled: Boolean, offersEnabled: Boolean) {
        val body = JSONObject()
            .put("notificationsEnabled", notificationsEnabled)
            .put("offersEnabled", offersEnabled)
        request("/v1/profile/settings", "PATCH", body, auth = true)
    }

    suspend fun changePassword(currentPassword: String, newPassword: String) {
        val body = JSONObject()
            .put("currentPassword", currentPassword)
            .put("newPassword", newPassword)
        request("/v1/profile/password", "POST", body, auth = true)
    }

    /** Removes the signed-in user's avatar (own account only, enforced server-side). */
    suspend fun deleteAvatar() {
        request("/v1/profile/photo", "DELETE", null, auth = true)
    }

    /** Uploads the signed-in user's avatar through the shared image infrastructure. */
    suspend fun uploadAvatar(bytes: ByteArray, mime: String): String =
        uploadImageMultipart("/v1/profile/photo", bytes, mime).optString("avatarUrl")

    private fun brandingBody(logoImageId: String?, coverImageId: String?, galleryImageIds: List<String>): JSONObject =
        JSONObject()
            .put("logoImageId", logoImageId ?: JSONObject.NULL)
            .put("coverImageId", coverImageId ?: JSONObject.NULL)
            .put("galleryImageIds", JSONArray(galleryImageIds))

    suspend fun updatePartnerBranding(logoImageId: String?, coverImageId: String?, galleryImageIds: List<String>) {
        request("/v1/partner/restaurant/branding", "PATCH", brandingBody(logoImageId, coverImageId, galleryImageIds), auth = true)
    }

    suspend fun updateAdminBranding(restaurantId: String, logoImageId: String?, coverImageId: String?, galleryImageIds: List<String>) {
        request("/v1/admin/restaurants/$restaurantId/branding", "PATCH", brandingBody(logoImageId, coverImageId, galleryImageIds), auth = true)
    }

    suspend fun fetchRestaurantCoupons(restaurantId: String): List<HomeCoupon> {
        val items = request("/v1/restaurants/$restaurantId/coupons", auth = true).optJSONArray("items") ?: JSONArray()
        return List(items.length()) { i ->
            val c = items.optJSONObject(i) ?: JSONObject()
            HomeCoupon(
                code = c.optString("code"),
                description = c.optStr("description"),
                type = c.optString("type"),
                value = c.optInt("value"),
                maxDiscountPoisha = if (c.isNull("maxDiscountPoisha")) null else c.optInt("maxDiscountPoisha"),
                minOrderPoisha = c.optInt("minOrderPoisha"),
                campaignName = c.optStr("campaignName"),
                endsAt = if (c.isNull("endsAt")) null else c.optLong("endsAt"),
            )
        }
    }

    private fun parsePartnerCoupon(json: JSONObject): PartnerCoupon = PartnerCoupon(
        id = json.optString("id"),
        code = json.optString("code"),
        campaignName = json.optStr("campaignName"),
        description = json.optStr("description"),
        type = json.optString("type"),
        value = json.optInt("value"),
        maxDiscountPoisha = if (json.isNull("maxDiscountPoisha")) null else json.optInt("maxDiscountPoisha"),
        minOrderPoisha = json.optInt("minOrderPoisha"),
        startsAt = if (json.isNull("startsAt")) null else json.optLong("startsAt"),
        endsAt = if (json.isNull("endsAt")) null else json.optLong("endsAt"),
        usageLimit = if (json.isNull("usageLimit")) null else json.optInt("usageLimit"),
        maxPerCustomer = if (json.isNull("maxPerCustomer")) null else json.optInt("maxPerCustomer"),
        usedCount = json.optInt("usedCount"),
        remainingUses = if (json.isNull("remainingUses")) null else json.optInt("remainingUses"),
        discountGivenPoisha = json.optInt("discountGivenPoisha"),
        ordersGenerated = json.optInt("ordersGenerated"),
        isActive = json.optBoolean("isActive"),
        status = json.optString("status", "active"),
        createdAt = json.optLong("createdAt"),
    )

    suspend fun fetchPartnerCoupons(): List<PartnerCoupon> {
        val items = request("/v1/partner/coupons", auth = true).optJSONArray("items") ?: JSONArray()
        return List(items.length()) { i -> parsePartnerCoupon(items.optJSONObject(i) ?: JSONObject()) }
    }

    suspend fun createPartnerCoupon(body: JSONObject): PartnerCoupon =
        parsePartnerCoupon(
            request("/v1/partner/coupons", "POST", body, auth = true).optJSONObject("coupon") ?: JSONObject(),
        )

    suspend fun patchPartnerCoupon(couponId: String, body: JSONObject): PartnerCoupon =
        parsePartnerCoupon(
            request("/v1/partner/coupons/$couponId", "PATCH", body, auth = true).optJSONObject("coupon") ?: JSONObject(),
        )

    suspend fun deletePartnerCoupon(couponId: String) {
        request("/v1/partner/coupons/$couponId", "DELETE", null, auth = true)
    }

    suspend fun setPartnerItemAvailable(itemId: String, available: Boolean) {
        request(
            "/v1/partner/menu-items/$itemId", "PATCH",
            JSONObject().put("isAvailable", available), auth = true,
        )
    }

    // ── Admin (mobile) ──────────────────────────────────────────────────────

    suspend fun fetchAdminStats(): AdminStats {
        val json = request("/v1/admin/stats", auth = true)
        return AdminStats(
            launchAt = json.optLong("launchAt"),
            ordersToday = json.optInt("ordersToday"),
            pendingClaims = json.optInt("pendingClaims"),
            activeOrders = json.optInt("activeOrders"),
            ridersOnline = json.optInt("ridersOnline"),
            paidRevenuePoisha = json.optInt("paidRevenuePoisha"),
            codDuePoisha = json.optInt("codDuePoisha"),
        )
    }

    internal fun parseAdminGrowth(json: JSONObject): AdminGrowth {
        val rev = json.optJSONObject("revenue") ?: JSONObject()
        val prev = rev.optJSONObject("previous") ?: JSONObject()
        val funnel = json.optJSONObject("funnel") ?: JSONObject()
        val cust = json.optJSONObject("customers") ?: JSONObject()
        val membership = json.optJSONObject("membership") ?: JSONObject()
        val demand = json.optJSONObject("demand") ?: JSONObject()
        val liabilities = json.optJSONObject("liabilities") ?: JSONObject()
        val claimsAging = liabilities.optJSONObject("pendingClaimsAging") ?: JSONObject()
        val topArr = cust.optJSONArray("top") ?: JSONArray()
        val bizArr = json.optJSONArray("businesses") ?: JSONArray()
        val riderArr = json.optJSONArray("riders") ?: JSONArray()
        val accounts = json.optJSONArray("codAccounts") ?: JSONArray()
        val reasons = funnel.optJSONArray("cancellationReasons") ?: JSONArray()
        val promoArr = json.optJSONArray("promos") ?: JSONArray()
        val splitArr = json.optJSONArray("businessSplit") ?: JSONArray()
        val zoneArr = demand.optJSONArray("byZone") ?: JSONArray()
        val hourArr = demand.optJSONArray("byHour") ?: JSONArray()
        val peakHour = (0 until hourArr.length()).maxByOrNull { i ->
            hourArr.optJSONObject(i)?.optInt("orders") ?: 0
        }?.let { hourArr.optJSONObject(it)?.optInt("hour") }
        return AdminGrowth(
            launchAt = json.optLong("launchAt"),
            guestFunnel = json.optJSONObject("guestFunnel")?.let {
                GuestFunnel(it.optInt("visits"),it.optInt("carts"),it.optInt("checkoutStarts"),
                    it.optInt("signedIn"),it.optInt("placed"),it.optInt("delivered"))
            },
            codAccounts = codAccounts(accounts).sortedByDescending { it.outstanding },
            days = json.optInt("days", 30),
            revenue = GrowthRevenue(
                gmvPoisha = rev.optInt("gmvPoisha"),
                subtotalPoisha = rev.optInt("subtotalPoisha"),
                discountsPoisha = rev.optInt("discountsPoisha"),
                deliveryFeesPoisha = rev.optInt("deliveryFeesPoisha"),
                commissionPoisha = rev.optInt("commissionPoisha"),
                partnerEarningsPoisha = rev.optInt("partnerEarningsPoisha"),
                paidRevenuePoisha = rev.optInt("paidRevenuePoisha"),
                deliveredOrders = rev.optInt("deliveredOrders"),
                takeRatePercent = rev.optDouble("takeRatePercent"),
                previousGmvPoisha = prev.optInt("gmvPoisha"),
                previousCommissionPoisha = prev.optInt("commissionPoisha"),
            ),
            funnel = GrowthFunnel(
                reasons = List(reasons.length()) { i ->
                    val row = reasons.getJSONObject(i)
                    row.getString("reason") to row.getInt("count")
                },
                cartsCreated = funnel.optInt("cartsCreated"),
                browseDays = funnel.optInt("browseDays"),
                browseToCartPercent = if (funnel.isNull("browseToCartPercent")) null else funnel.optDouble("browseToCartPercent"),
                placed = funnel.optInt("placed"),
                delivered = funnel.optInt("delivered"),
                rejected = funnel.optInt("rejected"),
                cancelled = funnel.optInt("cancelled"),
                cartToOrderPercent = if (funnel.isNull("cartToOrderPercent")) null else funnel.optDouble("cartToOrderPercent"),
                deliveredPercent = if (funnel.isNull("deliveredPercent")) null else funnel.optDouble("deliveredPercent"),
            ),
            newCustomers = cust.optInt("newCustomers"),
            repeatCustomers = cust.optInt("repeatCustomers"),
            topCustomers = List(topArr.length()) { i ->
                val c = topArr.optJSONObject(i) ?: JSONObject()
                GrowthCustomer(
                    id = c.optString("id"), name = c.optStr("name"), email = c.optStr("email"),
                    orders = c.optInt("orders"), salesPoisha = c.optInt("salesPoisha"),
                )
            },
            businesses = List(bizArr.length()) { i ->
                val b = bizArr.optJSONObject(i) ?: JSONObject()
                GrowthBusiness(
                    id = b.optString("id"), name = b.optString("name"), kind = b.optString("kind", "restaurant"),
                    salesPoisha = b.optInt("salesPoisha"), orders = b.optInt("orders"),
                    commissionPoisha = b.optInt("commissionPoisha"), earningsPoisha = b.optInt("earningsPoisha"),
                    commissionPercent = b.optDouble("commissionPercent"),
                    ratingAvg = b.optDouble("ratingAvg"), ratingCount = b.optInt("ratingCount"),
                    previousSalesPoisha = b.optInt("previousSalesPoisha"),
                    avgPrepMinutes = if (b.isNull("avgPrepMinutes")) null else b.optDouble("avgPrepMinutes"),
                )
            },
            zeroOrderBusinesses = json.optInt("zeroOrderBusinesses"),
            businessSplit = List(splitArr.length()) { i ->
                val s = splitArr.optJSONObject(i) ?: JSONObject()
                TopCategory(name = s.optString("kind"), qtySold = s.optInt("orders").toDouble(), revenuePoisha = s.optInt("salesPoisha"))
            },
            riders = List(riderArr.length()) { i ->
                val r = riderArr.optJSONObject(i) ?: JSONObject()
                GrowthRider(
                    id = r.optString("id"), name = r.optStr("name"),
                    deliveries = r.optInt("deliveries"), feesPoisha = r.optInt("feesPoisha"),
                    codPoisha = r.optInt("codPoisha"), codOrders = r.optInt("codOrders"),
                    offersAccepted = r.optInt("offersAccepted"), offersDeclined = r.optInt("offersDeclined"),
                    acceptanceRate = if (r.isNull("acceptanceRate")) null else r.optDouble("acceptanceRate"),
                    onlineMinutes = if (r.isNull("onlineMinutes")) null else r.getInt("onlineMinutes"),
                )
            },
            inactiveVerifiedRiders = json.optInt("inactiveVerifiedRiders"),
            promos = List(promoArr.length()) { i ->
                val p = promoArr.optJSONObject(i) ?: JSONObject()
                GrowthPromo(
                    code = p.optString("code"), type = p.optString("type"),
                    redemptions = p.optInt("redemptions"), discountGivenPoisha = p.optInt("discountGivenPoisha"),
                    orders = p.optInt("orders"), revenuePoisha = p.optInt("revenuePoisha"),
                )
            },
            membershipActiveNow = membership.optInt("activeNow"),
            membershipNewInPeriod = membership.optInt("newInPeriod"),
            membershipBenefitCostPoisha = membership.optInt("benefitCostPoisha"),
            memberOrdersInPeriod = membership.optInt("memberOrdersInPeriod"),
            memberAvgOrderPoisha = if (membership.isNull("memberAvgOrderPoisha")) null else membership.optInt("memberAvgOrderPoisha"),
            demandPeakHour = peakHour,
            demandZones = List(zoneArr.length()) { i ->
                val z = zoneArr.optJSONObject(i) ?: JSONObject()
                TopCategory(name = z.optString("zone"), qtySold = z.optInt("orders").toDouble(), revenuePoisha = z.optInt("salesPoisha"))
            },
            walletOutstandingPoisha = liabilities.optInt("walletOutstandingPoisha"),
            pointsOutstanding = liabilities.optInt("pointsOutstanding"),
            pointsValuePoisha = liabilities.optInt("pointsValuePoisha"),
            refundDueCount = liabilities.optInt("refundDueCount"),
            refundDuePoisha = liabilities.optInt("refundDuePoisha"),
            pendingClaimsOver24h = claimsAging.optInt("over24"),
        )
    }

    suspend fun fetchAdminGrowth(days: Int): AdminGrowth =
        parseAdminGrowth(request("/v1/admin/growth?days=$days", auth = true))

    suspend fun fetchAdminPaymentClaims(): List<AdminPaymentClaim> {
        val items = request("/v1/admin/payment-claims?status=pending", auth = true).optJSONArray("items") ?: JSONArray()
        return List(items.length()) { i ->
            val c = items.optJSONObject(i) ?: JSONObject()
            AdminPaymentClaim(
                id = c.optString("id"),
                orderId = c.optString("orderId"),
                orderCode = c.optString("orderCode"),
                method = c.optString("method"),
                trxId = c.optString("trxId"),
                senderNumber = c.optString("senderNumber").ifBlank { null },
                amountPoisha = c.optInt("amountPoisha"),
                createdAt = c.optLong("createdAt"),
                customerEmail = c.optString("customerEmail").ifBlank { null },
                restaurantName = c.optString("restaurantName"),
            )
        }
    }

    suspend fun verifyPaymentClaim(claimId: String) {
        request("/v1/admin/payment-claims/$claimId/verify", "POST", JSONObject(), auth = true)
    }

    suspend fun rejectPaymentClaim(claimId: String, reason: String = "Could not verify") {
        request("/v1/admin/payment-claims/$claimId/reject", "POST", JSONObject().put("reason", reason), auth = true)
    }

    suspend fun fetchAdminOrders(status: String = ""): List<Order> {
        val path = if (status.isBlank()) "/v1/admin/orders" else "/v1/admin/orders?status=$status"
        val items = request(path, auth = true).optJSONArray("items") ?: JSONArray()
        return List(items.length()) { i -> parseOrder(items.optJSONObject(i) ?: JSONObject()) }
    }

    suspend fun autoDispatch(orderId: String): Order =
        parseOrder(
            request("/v1/admin/orders/$orderId/auto-dispatch", "POST", JSONObject(), auth = true)
                .optJSONObject("order") ?: JSONObject(),
        )

    suspend fun fetchOrderAssignment(orderId: String): OrderAssignment {
        val a = request("/v1/admin/orders/$orderId/assignment", auth = true).optJSONObject("assignment") ?: JSONObject()
        fun parseOffer(o: JSONObject?): AssignmentOfferInfo? {
            if (o == null) return null
            return AssignmentOfferInfo(
                id = o.optString("id"),
                riderId = o.optString("rider_id").ifBlank { o.optString("riderId") },
                riderName = o.optString("rider_name").ifBlank { o.optString("riderName") }.ifBlank { null },
                status = o.optString("status"),
                offeredAt = o.optLong("offered_at").takeIf { it > 0 } ?: o.optLong("offeredAt"),
                expiresAt = o.optLong("expires_at").takeIf { it > 0 } ?: o.optLong("expiresAt"),
                respondedAt = when {
                    o.isNull("responded_at") && o.isNull("respondedAt") -> null
                    o.optLong("responded_at") > 0 -> o.optLong("responded_at")
                    else -> o.optLong("respondedAt").takeIf { it > 0 }
                },
            )
        }
        val historyJson = a.optJSONArray("history") ?: JSONArray()
        val assigned = a.optJSONObject("assignedRider")
        return OrderAssignment(
            orderId = a.optString("orderId"),
            orderCode = a.optString("orderCode"),
            orderStatus = a.optString("orderStatus"),
            status = a.optString("status", "none"),
            assignedRiderId = assigned?.optString("id")?.ifBlank { null },
            assignedRiderName = assigned?.optStr("name"),
            currentOffer = parseOffer(a.optJSONObject("currentOffer")),
            history = List(historyJson.length()) { i -> parseOffer(historyJson.optJSONObject(i)) }.filterNotNull(),
        )
    }

    suspend fun fetchAvailableRidersForOrder(orderId: String): List<AvailableRider> {
        val items = request("/v1/admin/riders/available-for-order/$orderId", auth = true).optJSONArray("items") ?: JSONArray()
        return List(items.length()) { i ->
            val r = items.optJSONObject(i) ?: JSONObject()
            AvailableRider(
                id = r.optString("id"),
                name = r.optStr("name"),
                isOnline = r.optBoolean("isOnline"),
                distanceKm = if (r.isNull("distanceKm")) null else r.optDouble("distanceKm"),
                workload = r.optInt("workload"),
                lastSeenAt = if (r.isNull("lastSeenAt")) null else r.optLong("lastSeenAt"),
                hasFreshGps = r.optBoolean("hasFreshGps"),
            )
        }
    }

    suspend fun assignRiderToOrderByAdmin(
        orderId: String, riderId: String, force: Boolean = false, reason: String = "", expectedRiderId: String? = null,
    ): Order {
        val body = JSONObject().put("riderId", riderId)
        if (expectedRiderId != null) body.put("expectedRiderId",expectedRiderId)
        if (force) body.put("force", true)
        if (reason.isNotBlank()) body.put("reason", reason)
        return parseOrder(request("/v1/admin/orders/$orderId/assign-rider", "POST", body, auth = true).optJSONObject("order") ?: JSONObject())
    }

    suspend fun cancelAssignmentOffer(orderId: String, reason: String = ""): Boolean {
        val body = JSONObject()
        if (reason.isNotBlank()) body.put("reason", reason)
        return request("/v1/admin/orders/$orderId/cancel-assignment-offer", "POST", body, auth = true).optBoolean("ok")
    }

    suspend fun retryAssignment(orderId: String): String =
        request("/v1/admin/orders/$orderId/retry-assignment", "POST", JSONObject(), auth = true).optString("assignmentStatus")

    suspend fun cancelAdminOrder(orderId: String): Order =
        parseOrder(
            request("/v1/admin/orders/$orderId/cancel", "POST", JSONObject(), auth = true)
                .optJSONObject("order") ?: JSONObject(),
        )

    /** Resets a locked delivery OTP; returns the new code for the customer. */
    suspend fun resetAdminDeliveryOtp(orderId: String): String =
        request("/v1/admin/orders/$orderId/delivery-otp/reset", "POST", JSONObject(), auth = true)
            .optString("deliveryOtp")

    suspend fun fetchAdminRiders(): List<AdminRider> {
        val items = request("/v1/admin/riders", auth = true).optJSONArray("items") ?: JSONArray()
        return List(items.length()) { i ->
            val r = items.optJSONObject(i) ?: JSONObject()
            AdminRider(
                id = r.optString("id"),
                name = r.optString("name").ifBlank { null },
                avatarUrl = r.optStr("avatarUrl"),
                email = r.optString("email"),
                phone = r.optStr("phone"),
                vehicleType = r.optString("vehicleType").ifBlank { null },
                vehicleNumber = r.optStr("vehicleNumber"),
                isOnline = r.optBoolean("isOnline"),
                isVerified = r.optBoolean("isVerified"),
                isActive = r.optBoolean("isActive"),
            )
        }
    }

    suspend fun patchAdminRider(riderId: String, isVerified: Boolean? = null, isActive: Boolean? = null) {
        val body = JSONObject()
        if (isVerified != null) body.put("isVerified", isVerified)
        if (isActive != null) body.put("isActive", isActive)
        request("/v1/admin/riders/$riderId", "PATCH", body, auth = true)
    }

    suspend fun fetchAdminRestaurants(): List<AdminRestaurant> {
        val items = request("/v1/admin/restaurants", auth = true).optJSONArray("items") ?: JSONArray()
        return List(items.length()) { i ->
            val r = items.optJSONObject(i) ?: JSONObject()
            AdminRestaurant(
                id = r.optString("id"),
                name = r.optString("name"),
                businessType = r.optString("businessType").takeIf { it == "grocery" } ?: "restaurant",
                deliveryMode = r.optString("deliveryMode"),
                commissionPercent = r.optDouble("commissionPercent"),
                isOpen = r.optBoolean("isOpen"),
                isActive = r.optBoolean("isActive"),
                ownerEmail = r.optStr("ownerEmail"),
                logoImageId = r.optString("logoImageId").ifBlank { null },
                logoUrl = r.optStr("logoUrl"),
                coverImageId = r.optString("coverImageId").ifBlank { null },
                coverUrl = r.optStr("coverUrl"),
                galleryImageIds = brandingGalleryIds(r),
                galleryUrls = brandingGalleryUrls(r),
            )
        }
    }

    // ── Admin merchandising placements (platform-wide homepage curation) ──

    suspend fun fetchMerchPlacements(section: String? = null): List<MerchPlacement> {
        val path = if (section == null) "/v1/admin/merchandising/placements"
            else "/v1/admin/merchandising/placements?section=$section"
        val items = request(path, auth = true).optJSONArray("items") ?: JSONArray()
        return List(items.length()) { i ->
            val r = items.optJSONObject(i) ?: JSONObject()
            MerchPlacement(
                id = r.optString("id"),
                section = r.optString("section"),
                restaurantId = r.optString("restaurantId").ifBlank { null },
                restaurantName = r.optStr("restaurantName"),
                menuItemId = r.optString("menuItemId").ifBlank { null },
                menuItemName = r.optString("menuItemName").ifBlank { null },
                sortOrder = r.optInt("sortOrder"),
                isActive = r.optBoolean("isActive"),
                startsAt = if (r.isNull("startsAt")) null else r.optLong("startsAt"),
                endsAt = if (r.isNull("endsAt")) null else r.optLong("endsAt"),
                collectionId = r.optString("collectionId").ifBlank { null },
                collectionTitle = r.optString("collectionTitle").ifBlank { null },
            )
        }
    }

    suspend fun createMerchPlacement(
        section: String,
        restaurantId: String?,
        menuItemId: String?,
        sortOrder: Int,
    ) {
        val body = JSONObject()
            .put("section", section)
            .put("sortOrder", sortOrder)
        if (restaurantId != null) body.put("restaurantId", restaurantId)
        if (menuItemId != null) body.put("menuItemId", menuItemId)
        request("/v1/admin/merchandising/placements", "POST", body, auth = true)
    }

    suspend fun patchMerchPlacement(id: String, isActive: Boolean? = null, sortOrder: Int? = null) {
        val body = JSONObject()
        if (isActive != null) body.put("isActive", isActive)
        if (sortOrder != null) body.put("sortOrder", sortOrder)
        request("/v1/admin/merchandising/placements/$id", "PATCH", body, auth = true)
    }

    suspend fun deleteMerchPlacement(id: String) {
        request("/v1/admin/merchandising/placements/$id", "DELETE", null, auth = true)
    }

    suspend fun fetchMerchMenuItems(restaurantId: String, query: String = ""): List<MerchMenuItemOption> {
        val q = java.net.URLEncoder.encode(query, "UTF-8")
        val items = request("/v1/admin/merchandising/menu-items?restaurantId=$restaurantId&q=$q", auth = true)
            .optJSONArray("items") ?: JSONArray()
        return List(items.length()) { i ->
            val r = items.optJSONObject(i) ?: JSONObject()
            MerchMenuItemOption(
                id = r.optString("id"),
                name = r.optString("name"),
                pricePoisha = r.optInt("pricePoisha"),
                isAvailable = r.optBoolean("isAvailable"),
                stockStatus = r.optString("stockStatus", "in_stock"),
            )
        }
    }

    // ── Admin time-based collections ────────────────────────────────────

    private fun parseMerchCollection(json: JSONObject): MerchCollection {
        val daysJson = json.optJSONArray("daysOfWeek") ?: JSONArray()
        return MerchCollection(
            id = json.optString("id"),
            slug = json.optString("slug"),
            title = json.optString("title"),
            description = json.optStr("description"),
            bannerImageId = json.optString("bannerImageId").ifBlank { null },
            bannerUrl = json.optStr("bannerUrl"),
            startTime = json.optString("startTime"),
            endTime = json.optString("endTime"),
            daysOfWeek = List(daysJson.length()) { daysJson.optInt(it) },
            campaignStartsAt = if (json.isNull("campaignStartsAt")) null else json.optLong("campaignStartsAt"),
            campaignEndsAt = if (json.isNull("campaignEndsAt")) null else json.optLong("campaignEndsAt"),
            displayOrder = json.optInt("displayOrder"),
            isActive = json.optBoolean("isActive"),
            itemCount = json.optInt("itemCount"),
            cuisineIds = run {
                val arr = json.optJSONArray("cuisineIds") ?: JSONArray()
                List(arr.length()) { arr.optString(it) }.filter { it.isNotBlank() }
            },
        )
    }

    suspend fun fetchMerchCollections(): List<MerchCollection> {
        val items = request("/v1/admin/merchandising/collections", auth = true).optJSONArray("items") ?: JSONArray()
        return List(items.length()) { i -> parseMerchCollection(items.optJSONObject(i) ?: JSONObject()) }
    }

    suspend fun createMerchCollection(
        title: String,
        description: String?,
        startTime: String,
        endTime: String,
        daysOfWeek: List<Int>,
        bannerImageId: String?,
        displayOrder: Int,
        cuisineIds: List<String> = emptyList(),
    ) {
        val body = JSONObject()
            .put("title", title)
            .put("description", description ?: JSONObject.NULL)
            .put("startTime", startTime)
            .put("endTime", endTime)
            .put("daysOfWeek", JSONArray(daysOfWeek))
            .put("bannerImageId", bannerImageId ?: JSONObject.NULL)
            .put("displayOrder", displayOrder)
            .put("cuisineIds", JSONArray(cuisineIds))
        request("/v1/admin/merchandising/collections", "POST", body, auth = true)
    }

    suspend fun patchMerchCollection(id: String, isActive: Boolean) {
        request(
            "/v1/admin/merchandising/collections/$id", "PATCH",
            JSONObject().put("isActive", isActive), auth = true,
        )
    }

    suspend fun deleteMerchCollection(id: String) {
        request("/v1/admin/merchandising/collections/$id", "DELETE", null, auth = true)
    }

    suspend fun fetchCollectionItems(collectionId: String): List<MerchPlacement> {
        val items = request("/v1/admin/merchandising/collections/$collectionId/items", auth = true)
            .optJSONArray("items") ?: JSONArray()
        return List(items.length()) { i ->
            val r = items.optJSONObject(i) ?: JSONObject()
            MerchPlacement(
                id = r.optString("id"),
                section = "collection",
                restaurantId = r.optString("restaurantId").ifBlank { null },
                restaurantName = r.optStr("restaurantName"),
                menuItemId = r.optString("menuItemId").ifBlank { null },
                menuItemName = r.optString("menuItemName").ifBlank { null },
                sortOrder = r.optInt("sortOrder"),
                isActive = r.optBoolean("isActive"),
                collectionId = collectionId,
            )
        }
    }

    suspend fun addCollectionItem(collectionId: String, restaurantId: String?, menuItemId: String?, sortOrder: Int) {
        val body = JSONObject().put("sortOrder", sortOrder)
        if (restaurantId != null) body.put("restaurantId", restaurantId)
        if (menuItemId != null) body.put("menuItemId", menuItemId)
        request("/v1/admin/merchandising/collections/$collectionId/items", "POST", body, auth = true)
    }

    /** The one global category registry (active definitions, display order). */
    suspend fun fetchGlobalCategories(): List<GlobalCategory> {
        val arr = request("/v1/categories").optJSONArray("categories") ?: JSONArray()
        return List(arr.length()) { parseGlobalCategory(arr.optJSONObject(it) ?: JSONObject()) }
    }

    suspend fun fetchAdminCategories(): List<GlobalCategory> {
        val arr = request("/v1/admin/categories", auth = true).optJSONArray("categories") ?: JSONArray()
        return List(arr.length()) { parseGlobalCategory(arr.optJSONObject(it) ?: JSONObject()) }
    }

    suspend fun createAdminCategory(name: String, description: String?, imageUrl: String?, sortOrder: Int) {
        val body = JSONObject()
            .put("name", name)
            .put("sortOrder", sortOrder)
        if (description != null) body.put("description", description)
        if (imageUrl != null) body.put("imageUrl", imageUrl)
        request("/v1/admin/categories", "POST", body, auth = true)
    }

    suspend fun patchAdminCategory(id: String, name: String? = null, isActive: Boolean? = null, sortOrder: Int? = null, imageUrl: String? = null, clearImage: Boolean = false) {
        val body = JSONObject()
        if (name != null) body.put("name", name)
        if (isActive != null) body.put("isActive", isActive)
        if (sortOrder != null) body.put("sortOrder", sortOrder)
        if (clearImage) body.put("imageUrl", JSONObject.NULL)
        else if (imageUrl != null) body.put("imageUrl", imageUrl)
        request("/v1/admin/categories/$id", "PATCH", body, auth = true)
    }

    internal suspend fun adminOperation(path: String, method: String = "GET", payload: JSONObject? = null): JSONObject {
        require(path.startsWith("/v1/admin/") || path.startsWith("/v1/support/"))
        return request(path, method, payload, auth = true)
    }

    suspend fun fetchAdminUsers(query: String = ""): List<AdminUser> {
        val path = if (query.isBlank()) "/v1/admin/users" else "/v1/admin/users?q=${java.net.URLEncoder.encode(query, "UTF-8")}"
        val items = request(path, auth = true).optJSONArray("items") ?: JSONArray()
        return List(items.length()) { i ->
            val u = items.optJSONObject(i) ?: JSONObject()
            AdminUser(
                id = u.optString("id"),
                email = u.optString("email"),
                name = u.optString("name").ifBlank { null },
                phone = u.optStr("phone"),
                role = u.optString("role"),
                emailVerified = u.optBoolean("emailVerified"),
                isActive = u.optBoolean("isActive"),
                createdAt = u.optLong("createdAt"),
            )
        }
    }

    // ── Admin: homepage banners + coupons ───────────────────────────────────

    suspend fun fetchAdminBanners(): List<HomeBanner> {
        val items = request("/v1/admin/banners", auth = true).optJSONArray("items") ?: JSONArray()
        return List(items.length()) { i -> parseBanner(items.optJSONObject(i) ?: JSONObject()) }
    }

    suspend fun createAdminBanner(
        title: String,
        subtitle: String?,
        imageUrl: String?,
        ctaLabel: String?,
        targetType: String,
        targetValue: String?,
        sortOrder: Int,
        isActive: Boolean,
    ): HomeBanner {
        val body = JSONObject().put("title", title).put("targetType", targetType)
            .put("sortOrder", sortOrder).put("isActive", isActive)
        if (!subtitle.isNullOrBlank()) body.put("subtitle", subtitle)
        if (!imageUrl.isNullOrBlank()) body.put("imageUrl", imageUrl)
        if (!ctaLabel.isNullOrBlank()) body.put("ctaLabel", ctaLabel)
        if (!targetValue.isNullOrBlank()) body.put("targetValue", targetValue)
        return parseBanner(request("/v1/admin/banners", "POST", body, auth = true).optJSONObject("banner") ?: JSONObject())
    }

    suspend fun patchAdminBanner(
        bannerId: String,
        title: String? = null,
        subtitle: String? = null,
        imageUrl: String? = null,
        ctaLabel: String? = null,
        targetType: String? = null,
        targetValue: String? = null,
        sortOrder: Int? = null,
        isActive: Boolean? = null,
    ) {
        val body = JSONObject()
        if (title != null) body.put("title", title)
        if (subtitle != null) body.put("subtitle", subtitle)
        if (imageUrl != null) body.put("imageUrl", imageUrl)
        if (ctaLabel != null) body.put("ctaLabel", ctaLabel)
        if (targetType != null) body.put("targetType", targetType)
        if (targetValue != null) body.put("targetValue", targetValue)
        if (sortOrder != null) body.put("sortOrder", sortOrder)
        if (isActive != null) body.put("isActive", isActive)
        request("/v1/admin/banners/$bannerId", "PATCH", body, auth = true)
    }

    suspend fun deleteAdminBanner(bannerId: String) {
        request("/v1/admin/banners/$bannerId", "DELETE", null, auth = true)
    }

    private fun parseAdminPromo(json: JSONObject): AdminPromo = AdminPromo(
        id = json.optString("id"),
        code = json.optString("code"),
        description = json.optStr("description"),
        type = json.optString("type"),
        value = json.optInt("value"),
        maxDiscountPoisha = if (json.isNull("maxDiscountPoisha")) null else json.optInt("maxDiscountPoisha"),
        minOrderPoisha = json.optInt("minOrderPoisha"),
        startsAt = if (json.isNull("startsAt")) null else json.optLong("startsAt"),
        endsAt = if (json.isNull("endsAt")) null else json.optLong("endsAt"),
        usageLimit = if (json.isNull("usageLimit")) null else json.optInt("usageLimit"),
        maxPerCustomer = if (json.isNull("maxPerCustomer")) null else json.optInt("maxPerCustomer"),
        usedCount = json.optInt("usedCount"),
        isActive = json.optBoolean("isActive"),
    )

    suspend fun fetchAdminPromos(): List<AdminPromo> {
        val items = request("/v1/admin/promos", auth = true).optJSONArray("items") ?: JSONArray()
        return List(items.length()) { i -> parseAdminPromo(items.optJSONObject(i) ?: JSONObject()) }
    }

    suspend fun promoBroadcastPreview(audience: String): Int =
        request("/v1/admin/broadcasts/preview?audience=$audience", auth = true).optInt("recipients")

    suspend fun sendPromoBroadcast(
        title: String, body: String, audience: String, promoId: String?, requestKey: String,
    ): JSONObject {
        val payload = JSONObject().put("title", title).put("body", body).put("audience", audience)
            .put("requestKey", requestKey)
        if (!promoId.isNullOrBlank()) payload.put("promoId", promoId)
        return request("/v1/admin/broadcasts", "POST", payload, auth = true)
    }

    suspend fun createAdminPromo(
        code: String,
        description: String?,
        type: String,
        value: Int,
        maxDiscountPoisha: Int?,
        minOrderPoisha: Int,
        isActive: Boolean,
        usageLimit: Int? = null,
        maxPerCustomer: Int? = null,
        endsAt: Long? = null,
    ): AdminPromo {
        val body = JSONObject().put("code", code).put("type", type).put("value", value)
            .put("minOrderPoisha", minOrderPoisha).put("isActive", isActive)
        if (!description.isNullOrBlank()) body.put("description", description)
        if (maxDiscountPoisha != null) body.put("maxDiscountPoisha", maxDiscountPoisha)
        if (usageLimit != null) body.put("usageLimit", usageLimit)
        if (maxPerCustomer != null) body.put("maxPerCustomer", maxPerCustomer)
        if (endsAt != null) body.put("endsAt", endsAt)
        return parseAdminPromo(request("/v1/admin/promos", "POST", body, auth = true).optJSONObject("promo") ?: JSONObject())
    }

    suspend fun patchAdminPromo(
        promoId: String,
        code: String? = null,
        description: String? = null,
        type: String? = null,
        value: Int? = null,
        maxDiscountPoisha: Int? = null,
        clearMaxDiscount: Boolean = false,
        minOrderPoisha: Int? = null,
        isActive: Boolean? = null,
        usageLimit: Int? = null,
        clearUsageLimit: Boolean = false,
        maxPerCustomer: Int? = null,
        clearMaxPerCustomer: Boolean = false,
        endsAt: Long? = null,
        clearEndsAt: Boolean = false,
    ) {
        val body = JSONObject()
        if (code != null) body.put("code", code)
        if (description != null) body.put("description", description)
        if (type != null) body.put("type", type)
        if (value != null) body.put("value", value)
        if (clearMaxDiscount) body.put("maxDiscountPoisha", JSONObject.NULL)
        else if (maxDiscountPoisha != null) body.put("maxDiscountPoisha", maxDiscountPoisha)
        if (minOrderPoisha != null) body.put("minOrderPoisha", minOrderPoisha)
        if (isActive != null) body.put("isActive", isActive)
        if (clearUsageLimit) body.put("usageLimit", JSONObject.NULL)
        else if (usageLimit != null) body.put("usageLimit", usageLimit)
        if (clearMaxPerCustomer) body.put("maxPerCustomer", JSONObject.NULL)
        else if (maxPerCustomer != null) body.put("maxPerCustomer", maxPerCustomer)
        if (clearEndsAt) body.put("endsAt", JSONObject.NULL)
        else if (endsAt != null) body.put("endsAt", endsAt)
        request("/v1/admin/promos/$promoId", "PATCH", body, auth = true)
    }

    suspend fun deleteAdminPromo(promoId: String) {
        request("/v1/admin/promos/$promoId", "DELETE", null, auth = true)
    }

    suspend fun patchPartnerMenuItemPrice(itemId: String, pricePoisha: Int) {
        request(
            "/v1/partner/menu-items/$itemId", "PATCH",
            JSONObject().put("pricePoisha", pricePoisha), auth = true,
        )
    }

    suspend fun patchAdminRestaurantName(restaurantId: String, name: String) {
        request(
            "/v1/admin/restaurants/$restaurantId", "PATCH",
            JSONObject().put("name", name), auth = true,
        )
    }

    suspend fun patchAdminRestaurant(restaurantId: String, isOpen: Boolean) {
        request(
            "/v1/admin/restaurants/$restaurantId", "PATCH",
            JSONObject().put("isOpen", isOpen), auth = true,
        )
    }

    // ── Favourites ──────────────────────────────────────────────────────────

    suspend fun fetchFavourites(): List<RestaurantSummary> {
        if (accessToken == null) return emptyList()
        val items = request("/v1/favourites", auth = true).optJSONArray("items") ?: JSONArray()
        return List(items.length()) { i -> parseRestaurant(items.optJSONObject(i) ?: JSONObject()) }
            .filter { it.businessType != "grocery" }
    }

    suspend fun addFavourite(restaurantId: String) {
        request("/v1/favourites", "POST", JSONObject().put("restaurantId", restaurantId), auth = true)
    }

    suspend fun removeFavourite(restaurantId: String) {
        request("/v1/favourites/$restaurantId", "DELETE", null, auth = true)
    }

    suspend fun fetchUnifiedFavorites(): FavoritesData {
        val json=request("/v1/favorites",auth=true)
        fun products(key:String):List<FavoriteProduct>{
            val rows=json.optJSONArray(key)?:JSONArray()
            return List(rows.length()){i->
                val x=rows.optJSONObject(i)?:JSONObject()
                FavoriteProduct(
                    id=x.optString("id"),type=x.optString("type"),name=x.optString("name"),
                    description=x.optStr("description"),pricePoisha=x.optInt("pricePoisha"),
                    compareAtPoisha=if(x.isNull("compareAtPoisha")) null else x.optInt("compareAtPoisha"),
                    imageUrl=x.optStr("imageUrl"),isAvailable=x.optBoolean("isAvailable"),
                    stockStatus=x.optString("stockStatus","in_stock"),storeId=x.optString("storeId"),
                    storeName=x.optString("storeName"),storeImageUrl=x.optStr("storeImageUrl"),
                    storeOpen=x.optBoolean("storeOpen"),hasModifiers=x.optBoolean("hasModifiers"),
                )
            }
        }
        val restaurantsJson=json.optJSONArray("restaurants")?:JSONArray()
        return FavoritesData(
            restaurants=List(restaurantsJson.length()){i->parseRestaurant(restaurantsJson.optJSONObject(i)?:JSONObject())},
            food=products("food"),grocery=products("grocery"),
        )
    }

    suspend fun addProductFavorite(type:String,id:String){
        request("/v1/favorites","POST",JSONObject().put("type",type).put("id",id),auth=true)
    }

    suspend fun removeProductFavorite(type:String,id:String){
        request("/v1/favorites/$type/$id","DELETE",null,auth=true)
    }

    // ── Reviews ─────────────────────────────────────────────────────────────

    private fun parseReview(json: JSONObject): RestaurantReview = RestaurantReview(
        id = json.optString("id"),
        rating = json.optInt("rating"),
        comment = json.optStr("comment"),
        customerName = json.optStr("customerName") ?: "Customer",
        createdAt = json.optLong("createdAt"),
        userId = json.optStr("userId"),
        orderId = json.optStr("orderId"),
        isVerified = json.optBoolean("isVerified"),
        ownerReply = json.optStr("ownerReply"),
        ownerReplyAt = if (json.isNull("ownerReplyAt")) null else json.optLong("ownerReplyAt"),
        mine = json.optBoolean("mine"),
    )

    private fun parseDistribution(json: JSONObject): Map<Int, Int> {
        val dist = json.optJSONObject("distribution") ?: return emptyMap()
        return (5 downTo 1).associateWith { star -> dist.optInt(star.toString()) }
    }

    suspend fun fetchRestaurantReviews(restaurantId: String, sort: String = "newest"): ReviewsData {
        val json = request("/v1/restaurants/$restaurantId/reviews?sort=$sort")
        val itemsJson = json.optJSONArray("items") ?: JSONArray()
        return ReviewsData(
            ratingAvg = json.optDouble("ratingAvg"),
            ratingCount = json.optInt("ratingCount"),
            items = List(itemsJson.length()) { i -> parseReview(itemsJson.optJSONObject(i) ?: JSONObject()) },
            distribution = parseDistribution(json),
        )
    }

    /** Submits a verified review (server auto-attaches the latest delivered order). */
    suspend fun submitRestaurantReview(restaurantId: String, rating: Int, comment: String?) {
        val body = JSONObject().put("rating", rating)
        if (!comment.isNullOrBlank()) body.put("comment", comment)
        request("/v1/restaurants/$restaurantId/reviews", "POST", body, auth = true)
    }

    suspend fun patchOwnReview(reviewId: String, rating: Int, comment: String?) {
        val body = JSONObject().put("rating", rating).put("comment", comment ?: JSONObject.NULL)
        request("/v1/reviews/$reviewId", "PATCH", body, auth = true)
    }

    suspend fun deleteOwnReview(reviewId: String) {
        request("/v1/reviews/$reviewId", "DELETE", null, auth = true)
    }

    suspend fun fetchPartnerReviews(): ReviewsData {
        val json = request("/v1/partner/reviews", auth = true)
        val itemsJson = json.optJSONArray("items") ?: JSONArray()
        return ReviewsData(
            ratingAvg = json.optDouble("ratingAvg"),
            ratingCount = json.optInt("ratingCount"),
            items = List(itemsJson.length()) { i -> parseReview(itemsJson.optJSONObject(i) ?: JSONObject()) },
            distribution = parseDistribution(json),
        )
    }

    suspend fun replyPartnerReview(reviewId: String, reply: String?) {
        val body = JSONObject().put("reply", reply ?: JSONObject.NULL)
        request("/v1/partner/reviews/$reviewId/reply", "PATCH", body, auth = true)
    }

    suspend fun patchPartnerRestaurantImage(imageUrl: String?): PartnerRestaurant {
        val body = JSONObject().put("imageUrl", imageUrl ?: JSONObject.NULL)
        return parsePartnerRestaurant(
            request("/v1/partner/restaurant", "PATCH", body, auth = true).optJSONObject("restaurant") ?: JSONObject(),
        )
    }

    suspend fun fetchAdminReviews(restaurantId: String = ""): List<AdminReview> {
        val path = if (restaurantId.isBlank()) "/v1/admin/reviews" else "/v1/admin/reviews?restaurantId=$restaurantId"
        val items = request(path, auth = true).optJSONArray("items") ?: JSONArray()
        return List(items.length()) { i ->
            val r = items.optJSONObject(i) ?: JSONObject()
            AdminReview(
                id = r.optString("id"),
                restaurantId = r.optString("restaurantId"),
                restaurantName = r.optStr("restaurantName").orEmpty(),
                customerName = r.optStr("customerName") ?: "Customer",
                rating = r.optInt("rating"),
                comment = r.optStr("comment"),
                createdAt = r.optLong("createdAt"),
                orderId = r.optStr("orderId"),
                isHidden = r.optBoolean("isHidden"),
                moderationReason = r.optStr("moderationReason"),
            )
        }
    }

    suspend fun patchAdminReview(reviewId: String, isHidden: Boolean, reason: String?) {
        val body = JSONObject()
            .put("isHidden", isHidden)
            .put("moderationReason", reason ?: JSONObject.NULL)
        request("/v1/admin/reviews/$reviewId", "PATCH", body, auth = true)
    }

    /** Admin remote-configuration management (existing config service). */
    suspend fun fetchAdminRemoteConfig(): JSONObject =
        request("/v1/admin/config", auth = true)

    suspend fun saveAdminConfigDraft(config: JSONObject, note: String?) {
        val body = JSONObject().put("config", config)
        if (!note.isNullOrBlank()) body.put("note", note)
        request("/v1/admin/config/draft", "PUT", body, auth = true)
    }

    suspend fun fetchAdminBusinessDetail(businessId: String): JSONObject =
        request("/v1/admin/businesses/$businessId", auth = true)

    suspend fun patchAdminBusinessType(businessId: String, businessType: String) {
        request("/v1/admin/businesses/$businessId", "PATCH", JSONObject().put("businessType", businessType), auth = true)
    }

    suspend fun deleteAdminBusiness(businessId: String, confirmName: String): JSONObject =
        request("/v1/admin/businesses/$businessId", "DELETE", JSONObject().put("confirmName", confirmName), auth = true)

    suspend fun publishAdminConfig() {
        request("/v1/admin/config/publish", "POST", JSONObject(), auth = true)
    }

    suspend fun rollbackAdminConfig(version: Int) {
        request("/v1/admin/config/rollback", "POST", JSONObject().put("version", version), auth = true)
    }

    suspend fun fetchOwnReview(orderId: String): RestaurantReview? {
        val review = request("/v1/orders/$orderId/review", auth = true).optJSONObject("review")
            ?: return null
        return parseReview(review)
    }

    suspend fun submitReview(orderId: String, rating: Int, comment: String?) {
        val body = JSONObject().put("rating", rating)
        if (!comment.isNullOrBlank()) body.put("comment", comment)
        request("/v1/orders/$orderId/review", "POST", body, auth = true)
    }

    // ── Push devices ────────────────────────────────────────────────────────

    suspend fun registerDevice(token: String) {
        request(
            "/v1/devices", "POST",
            JSONObject().put("token", token).put("platform", "android"),
            auth = true,
        )
    }
}

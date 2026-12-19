package com.foodbuzz.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.foodbuzz.data.ApiClient
import com.foodbuzz.data.ApiException
import com.foodbuzz.data.LoyaltyMe
import com.foodbuzz.data.LoyaltyPlan
import kotlinx.coroutines.launch

// ── FoodBuzz Pro screen (subscriptions only — points live in Rewards) ──────

/**
 * FoodBuzz Pro membership (Account banner / Become a pro): premium burgundy
 * hero, the customer's real membership status, server-defined Plus/Pro
 * plans with data-driven benefits, wallet-funded purchase with retained
 * idempotency keys, and single-active enforcement (shared helpers in
 * RewardsScreen.kt). Plans/prices/multipliers/active state all come from
 * GET /v1/loyalty/me — nothing is hardcoded or faked.
 */
@Composable
fun ProScreen(onBack: () -> Unit, onOpenWallet: () -> Unit = {}) {
    var me by remember { mutableStateOf<LoyaltyMe?>(null) }
    var walletAvailable by remember { mutableStateOf<Int?>(null) }
    var loading by remember { mutableStateOf(true) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    // Retain ambiguous subscribe idempotency keys until the server confirms
    // (same discipline as WalletScreen/Rewards redeem).
    var pendingSubscribeKeys by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var pendingBirthdayKey by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    fun load() {
        scope.launch {
            loading = true
            loadError = null
            try {
                me = ApiClient.fetchLoyaltyMe()
            } catch (e: ApiException) {
                loadError = friendlyError(e.code)
            } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
                loadError = friendlyNetworkError(e)
            } finally {
                loading = false
            }
            // Wallet balance drives the payment info; its failure surfaces
            // as a server error at purchase time instead of blocking plans.
            runCatching { walletAvailable = ApiClient.fetchWallet().availablePoisha }
                .onFailure { e -> if (e is kotlinx.coroutines.CancellationException) throw e }
        }
    }

    fun subscribe(planId: String, planName: String) {
        if (busy || me?.subscription != null) return
        busy = true
        message = null
        val key = pendingSubscribeKeys[planId] ?: java.util.UUID.randomUUID().toString()
            .also { pendingSubscribeKeys = pendingSubscribeKeys + (planId to it) }
        scope.launch {
            try {
                val subscription = ApiClient.subscribePlan(planId, key)
                pendingSubscribeKeys = pendingSubscribeKeys - planId
                // Apply the server-confirmed membership before re-enabling.
                me = me?.copy(subscription = subscription)
                message = "Welcome to $planName — paid from your wallet balance. Active until ${formatTime(subscription.endsAt)}."
                load()
            } catch (e: ApiException) {
                if (e.code == "wallet_reservation_expired") {
                    // Server guarantees this attempt never debited/activated;
                    // the next tap may start with a fresh purchase key.
                    pendingSubscribeKeys = pendingSubscribeKeys - planId
                }
                message = loyaltySubscribeError(e.code)
            } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
                message = friendlyNetworkError(e)
            } finally {
                busy = false
            }
        }
    }

    fun claimBirthday() {
        val current = me ?: return
        if (busy || current.membership?.birthdayClaimedThisYear == true) return
        busy = true
        message = null
        val key = pendingBirthdayKey ?: java.util.UUID.randomUUID().toString()
            .also { pendingBirthdayKey = it }
        scope.launch {
            try {
                val result = ApiClient.claimBirthdayReward(key)
                pendingBirthdayKey = null
                message = if (result.alreadyClaimed) {
                    "Birthday reward already claimed this year."
                } else {
                    "Birthday reward claimed — +${result.pointsAwarded} points added to your balance."
                }
                load()
            } catch (e: ApiException) {
                message = loyaltySubscribeError(e.code)
            } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
                message = friendlyNetworkError(e)
            } finally {
                busy = false
            }
        }
    }

    LaunchedEffect(Unit) { load() }

    Column(modifier = Modifier.fillMaxSize().background(CreamBg)) {
        FoodBuzzAppHeader(
            title = "FoodBuzz Pro",
            titleIcon = FoodBuzzIcons.Crown,
            onBack = onBack,
        )
        when {
            loading && me == null -> Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center,
            ) { BrandLoader() }

            loadError != null && me == null -> Column(
                modifier = Modifier.fillMaxSize().padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Text(
                    "Couldn't load membership",
                    fontSize = 17.sp,
                    fontWeight = FontWeight.ExtraBold,
                    color = Color(0xFF390014),
                )
                Spacer(Modifier.height(6.dp))
                Text(loadError ?: "", fontSize = 13.5.sp, color = Color(0xFF756B78))
                Spacer(Modifier.height(12.dp))
                Button(
                    onClick = { load() },
                    colors = ButtonDefaults.buttonColors(containerColor = Maroon),
                    shape = RoundedCornerShape(999.dp),
                ) { Text("Retry", fontWeight = FontWeight.Bold, color = Color.White) }
            }

            else -> me?.let { current ->
                ProContent(
                    me = current,
                    walletAvailablePoisha = walletAvailable,
                    busy = busy,
                    message = message,
                    onSubscribe = { plan -> subscribe(plan.id, plan.name) },
                    onClaimBirthday = { claimBirthday() },
                    onOpenWallet = onOpenWallet,
                )
            }
        }
    }
}

/** Stateless Pro content (screenshot-tested with fixture data). */
@Composable
internal fun ProContent(
    me: LoyaltyMe,
    walletAvailablePoisha: Int?,
    busy: Boolean,
    message: String?,
    onSubscribe: (LoyaltyPlan) -> Unit,
    onClaimBirthday: () -> Unit,
    onOpenWallet: () -> Unit,
) {
    val activePlanId = me.subscription?.planId
    val highestMultiplier = me.plans.maxOfOrNull { it.earnMultiplierX100 }
    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            // Premium burgundy hero (shared brand tokens only)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(24.dp))
                    .background(MaroonGradient)
                    .padding(20.dp),
            ) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .size(130.dp)
                        .clip(CircleShape)
                        .background(BrandGold.copy(alpha = 0.14f)),
                )
                Column {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(46.dp)
                                .clip(CircleShape)
                                .background(BrandGold.copy(alpha = 0.18f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            FoodBuzzIcon(FoodBuzzIcons.Crown, tint = BrandGold, size = 26.dp)
                        }
                        Spacer(Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                "FoodBuzz Pro",
                                fontSize = 22.sp,
                                fontWeight = FontWeight.ExtraBold,
                                color = Color.White,
                            )
                            Text(
                                "Membership",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color.White.copy(alpha = 0.8f),
                            )
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Text(
                        "Subscribe to Plus or Pro and earn more points on every delivery. One wallet payment activates your membership instantly.",
                        fontSize = 13.5.sp,
                        lineHeight = 19.sp,
                        color = Color.White.copy(alpha = 0.92f),
                    )
                }
            }
        }
        item {
            // Active membership status (real server state)
            Card(
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = Color.White),
                elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    val sub = me.subscription
                    if (sub != null) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            FoodBuzzIcon(FoodBuzzIcons.Crown, tint = Maroon, size = 20.dp)
                            Spacer(Modifier.width(8.dp))
                            Text(
                                "Active membership",
                                fontSize = 16.sp,
                                fontWeight = FontWeight.ExtraBold,
                                color = Color(0xFF24152A),
                            )
                        }
                        Spacer(Modifier.height(8.dp))
                        Text(
                            sub.planName,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.ExtraBold,
                            color = Color(0xFF780020),
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "Active until ${formatTime(sub.endsAt)} · earns ${loyaltyMultiplierLabel(sub.earnMultiplierX100)} points on every delivery",
                            fontSize = 13.sp,
                            color = Color(0xFF756B78),
                        )
                        me.membership?.let { membership ->
                            Spacer(Modifier.height(6.dp))
                            Text(
                                "Delivery discounts: ${membershipDeliveryUsesText(membership.deliveryDiscountsUsed, membership.deliveryDiscountsTotal)}",
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = Color(0xFF780020),
                            )
                            if (membership.birthdayRewardPoints > 0) {
                                Spacer(Modifier.height(6.dp))
                                if (membership.birthdayClaimedThisYear) {
                                    Text(
                                        "Birthday reward claimed this year (+${membership.birthdayRewardPoints} points)",
                                        fontSize = 13.sp,
                                        color = Color(0xFF756B78),
                                    )
                                } else {
                                    TextButton(enabled = !busy, onClick = onClaimBirthday) {
                                        Text(
                                            if (busy) "Please wait…" else "Claim birthday reward (+${membership.birthdayRewardPoints} points)",
                                            fontWeight = FontWeight.Bold,
                                            color = Maroon,
                                        )
                                    }
                                }
                            }
                        }
                    } else {
                        Text(
                            "No active membership",
                            fontSize = 16.sp,
                            fontWeight = FontWeight.ExtraBold,
                            color = Color(0xFF24152A),
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "Choose a plan below — your membership starts as soon as the wallet payment succeeds. Only one membership can be active at a time.",
                            fontSize = 13.sp,
                            color = Color(0xFF756B78),
                        )
                    }
                }
            }
        }
        message?.let { msg ->
            item {
                Text(msg, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, color = Color(0xFF780020))
            }
        }
        if (me.plans.isEmpty()) {
            item {
                Text(
                    "No membership plans are available right now. Please check again later.",
                    fontSize = 13.5.sp,
                    color = Color(0xFF756B78),
                )
            }
        } else {
            items(me.plans, key = { it.id }) { plan ->
                ProPlanCard(
                    plan = plan,
                    isHighestEarnRate = me.plans.size > 1 && plan.earnMultiplierX100 == highestMultiplier,
                    activePlanId = activePlanId,
                    busy = busy,
                    onSubscribe = { onSubscribe(plan) },
                )
            }
            item {
                ProComparisonCard(plans = me.plans)
            }
        }
        me.membership?.let { membership ->
            item {
                val clipboard = LocalClipboardManager.current
                Card(
                    shape = RoundedCornerShape(20.dp),
                    colors = CardDefaults.cardColors(containerColor = Color.White),
                    elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            FoodBuzzIcon(FoodBuzzIcons.Ticket, tint = Maroon, size = 20.dp)
                            Spacer(Modifier.width(8.dp))
                            Text(
                                "Your member vouchers",
                                fontSize = 16.sp,
                                fontWeight = FontWeight.ExtraBold,
                                color = Color(0xFF24152A),
                            )
                        }
                        Spacer(Modifier.height(8.dp))
                        if (membership.vouchers.isEmpty()) {
                            Text(
                                "No vouchers issued for this membership yet.",
                                fontSize = 13.sp,
                                color = Color(0xFF756B78),
                            )
                        } else {
                            membership.vouchers.forEach { voucher ->
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(vertical = 5.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            voucher.code,
                                            fontSize = 13.5.sp,
                                            fontWeight = FontWeight.ExtraBold,
                                            color = Color(0xFF24152A),
                                        )
                                        Text(
                                            "${formatTaka(voucher.valuePoisha)} off participating stores · min ${formatTaka(voucher.minOrderPoisha)} · expires ${formatTime(voucher.expiresAt)}",
                                            fontSize = 11.5.sp,
                                            color = Color(0xFF756B78),
                                        )
                                    }
                                    Text(
                                        membershipVoucherStatusLabel(voucher.status),
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = if (voucher.status == "available") Color(0xFF15803D) else Color(0xFF756B78),
                                    )
                                    if (voucher.status == "available") {
                                        TextButton(onClick = { clipboard.setText(AnnotatedString(voucher.code)) }) {
                                            Text("Copy", fontWeight = FontWeight.Bold, color = Maroon)
                                        }
                                    }
                                }
                            }
                            Spacer(Modifier.height(4.dp))
                            Text(
                                "Paste a voucher code at checkout instead of a promo code — one discount per order.",
                                fontSize = 12.sp,
                                color = Color(0xFF756B78),
                            )
                        }
                    }
                }
            }
        }
        item {
            // Wallet payment information
            Card(
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = Color.White),
                elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        FoodBuzzIcon(FoodBuzzIcons.Wallet, tint = Maroon, size = 20.dp)
                        Spacer(Modifier.width(8.dp))
                        Text(
                            "Paid from your wallet",
                            fontSize = 16.sp,
                            fontWeight = FontWeight.ExtraBold,
                            color = Color(0xFF24152A),
                        )
                    }
                    Spacer(Modifier.height(6.dp))
                    walletAvailablePoisha?.let { available ->
                        Text(
                            "Wallet balance: ${formatTaka(available)}",
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color(0xFF780020),
                        )
                        Spacer(Modifier.height(4.dp))
                    }
                    Text(
                        "Subscriptions are paid from your FoodBuzz wallet balance. If your balance is too low, top up via a refund or adjustment and try again — no charge is made on a failed purchase.",
                        fontSize = 13.sp,
                        color = Color(0xFF756B78),
                    )
                    Spacer(Modifier.height(6.dp))
                    TextButton(onClick = onOpenWallet) {
                        Text("Open Wallet", fontWeight = FontWeight.Bold, color = Maroon)
                    }
                }
            }
        }
        item { Spacer(Modifier.height(12.dp)) }
    }
}

@Composable
private fun ProPlanCard(
    plan: LoyaltyPlan,
    isHighestEarnRate: Boolean,
    activePlanId: String?,
    busy: Boolean,
    onSubscribe: () -> Unit,
) {
    val shape = RoundedCornerShape(22.dp)
    Card(
        shape = shape,
        colors = CardDefaults.cardColors(containerColor = Color.White),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
        modifier = Modifier
            .fillMaxWidth()
            .then(if (isHighestEarnRate) Modifier.border(2.dp, BrandGold, shape) else Modifier),
    ) {
        Column(modifier = Modifier.padding(18.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                FoodBuzzIcon(FoodBuzzIcons.Crown, tint = BrandGold, size = 22.dp)
                Spacer(Modifier.width(8.dp))
                Text(
                    plan.name,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.ExtraBold,
                    color = Color(0xFF24152A),
                    modifier = Modifier.weight(1f),
                )
                if (isHighestEarnRate) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(BrandGold.copy(alpha = 0.18f))
                            .padding(horizontal = 10.dp, vertical = 4.dp),
                    ) {
                        Text(
                            "Highest earn rate",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color(0xFF7A4A00),
                        )
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.Bottom) {
                Text(
                    formatTaka(plan.pricePoisha),
                    fontSize = 24.sp,
                    fontWeight = FontWeight.ExtraBold,
                    color = Maroon,
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    "/ ${plan.durationDays} days",
                    fontSize = 13.5.sp,
                    color = Color(0xFF756B78),
                    modifier = Modifier.padding(bottom = 3.dp),
                )
            }
            Spacer(Modifier.height(10.dp))
            // Every benefit line is rendered from the server plan row —
            // nothing is hardcoded per plan name.
            val benefits = plan.benefits
            val benefitLines = buildList {
                add("✓ Earns ${loyaltyMultiplierLabel(plan.earnMultiplierX100)} points on every delivery")
                if (benefits.restaurantDiscountPct > 0) {
                    add(
                        "✓ ${benefits.restaurantDiscountPct}% off participating restaurants" +
                            if (benefits.restaurantDiscountCapPoisha > 0) " (up to ${formatTaka(benefits.restaurantDiscountCapPoisha)})" else ""
                    )
                }
                if (benefits.groceryDiscountPct > 0) {
                    add(
                        "✓ ${benefits.groceryDiscountPct}% off participating grocery" +
                            if (benefits.groceryDiscountCapPoisha > 0) " (up to ${formatTaka(benefits.groceryDiscountCapPoisha)})" else ""
                    )
                }
                if (benefits.deliveryDiscountCount > 0) {
                    add(
                        "✓ ${benefits.deliveryDiscountCount} discounted delivery orders per period" +
                            if (benefits.deliveryDiscountCapPoisha > 0) " (up to ${formatTaka(benefits.deliveryDiscountCapPoisha)} each)" else ""
                    )
                }
                if (benefits.monthlyVoucherCount > 0 && benefits.voucherValuePoisha > 0) {
                    add("✓ ${benefits.monthlyVoucherCount} member vouchers of ${formatTaka(benefits.voucherValuePoisha)}")
                }
                if (benefits.birthdayRewardPoints > 0) {
                    add("✓ Birthday reward: +${benefits.birthdayRewardPoints} points yearly")
                }
                if (plan.freeDeliveryWaived) add("✓ Free delivery included")
                if (benefits.prioritySupport) add("✓ Priority customer support")
                if (benefits.memberDealsEnabled) add("✓ Exclusive member restaurant deals")
                if (benefits.earlyAccessEnabled) add("✓ Early access to selected promotions")
            }
            benefitLines.forEach { line ->
                Text(line, fontSize = 13.5.sp, color = Color(0xFF24152A))
                Spacer(Modifier.height(3.dp))
            }
            Spacer(Modifier.height(6.dp))
            Text(
                "Duration: ${plan.durationDays} days from activation",
                fontSize = 12.5.sp,
                color = Color(0xFF756B78),
            )
            Spacer(Modifier.height(14.dp))
            if (loyaltySubscribeEnabled(activePlanId, busy)) {
                Button(
                    onClick = onSubscribe,
                    enabled = !busy,
                    colors = ButtonDefaults.buttonColors(containerColor = Maroon),
                    shape = RoundedCornerShape(999.dp),
                    modifier = Modifier.fillMaxWidth().height(48.dp),
                ) {
                    Text(
                        if (busy) "Please wait…" else "Subscribe — ${formatTaka(plan.pricePoisha)}",
                        fontWeight = FontWeight.Bold,
                        color = Color.White,
                        fontSize = 15.sp,
                    )
                }
            } else {
                Text(
                    loyaltyPlanButtonLabel(plan.id, activePlanId),
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color(0xFF756B78),
                    modifier = Modifier.fillMaxWidth(),
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

/** Data-driven benefits comparison: every cell comes from the server plan. */
@Composable
private fun ProComparisonCard(plans: List<LoyaltyPlan>) {
    Card(
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = Color.White),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                "Compare plans",
                fontSize = 16.sp,
                fontWeight = FontWeight.ExtraBold,
                color = Color(0xFF24152A),
            )
            Spacer(Modifier.height(10.dp))
            ProCompareRow(label = "", values = plans.map { it.name })
            ProCompareRow(
                label = "Price",
                values = plans.map { "${formatTaka(it.pricePoisha)} / ${it.durationDays}d" },
            )
            ProCompareRow(
                label = "Earn rate",
                values = plans.map { loyaltyMultiplierLabel(it.earnMultiplierX100) },
            )
            ProCompareRow(
                label = "Free delivery",
                values = plans.map { if (it.freeDeliveryWaived) "Included" else "Standard charges" },
            )
            ProCompareRow(
                label = "Restaurant discount",
                values = plans.map { plan ->
                    if (plan.benefits.restaurantDiscountPct > 0) {
                        "${plan.benefits.restaurantDiscountPct}%" +
                            if (plan.benefits.restaurantDiscountCapPoisha > 0) " · up to ${formatTaka(plan.benefits.restaurantDiscountCapPoisha)}" else ""
                    } else "—"
                },
            )
            ProCompareRow(
                label = "Grocery discount",
                values = plans.map { plan ->
                    if (plan.benefits.groceryDiscountPct > 0) {
                        "${plan.benefits.groceryDiscountPct}%" +
                            if (plan.benefits.groceryDiscountCapPoisha > 0) " · up to ${formatTaka(plan.benefits.groceryDiscountCapPoisha)}" else ""
                    } else "—"
                },
            )
            ProCompareRow(
                label = "Delivery discounts",
                values = plans.map { plan ->
                    if (plan.benefits.deliveryDiscountCount > 0) {
                        "${plan.benefits.deliveryDiscountCount} · up to ${formatTaka(plan.benefits.deliveryDiscountCapPoisha)} each"
                    } else "—"
                },
            )
            ProCompareRow(
                label = "Vouchers",
                values = plans.map { plan ->
                    if (plan.benefits.monthlyVoucherCount > 0) {
                        "${plan.benefits.monthlyVoucherCount} × ${formatTaka(plan.benefits.voucherValuePoisha)}"
                    } else "—"
                },
            )
            ProCompareRow(
                label = "Birthday reward",
                values = plans.map { plan ->
                    if (plan.benefits.birthdayRewardPoints > 0) "+${plan.benefits.birthdayRewardPoints} pts" else "—"
                },
            )
            ProCompareRow(
                label = "Priority support",
                values = plans.map { if (it.benefits.prioritySupport) "Yes" else "No" },
            )
        }
    }
}

@Composable
private fun ProCompareRow(label: String, values: List<String>) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            label,
            fontSize = 12.5.sp,
            fontWeight = FontWeight.Bold,
            color = Color(0xFF756B78),
            modifier = Modifier.weight(1f),
        )
        values.forEach { value ->
            Text(
                value,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = Color(0xFF24152A),
                textAlign = TextAlign.End,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

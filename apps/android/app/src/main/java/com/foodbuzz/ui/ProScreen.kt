package com.foodbuzz.ui

import androidx.compose.ui.res.stringResource
import com.foodbuzz.R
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
    val requests = LocalRequests.current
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
        val intent = "subscribe:$planId"
        scope.launch {
            var key = ""
            try {
                key = requests.begin(intent)
                val subscription = ApiClient.subscribePlan(planId, key)
                requests.finish(intent, key)
                // Apply the server-confirmed membership before re-enabling.
                me = me?.copy(subscription = subscription)
                message = tr(R.string.msg_welcome_to_1_paid_from_your_wallet_balance_active_un, "Welcome to %1\$s — paid from your wallet balance. Active until %2\$s.", planName, formatTime(subscription.endsAt))
                load()
            } catch (e: ApiException) {
                if (e.code == "wallet_reservation_expired") {
                    // Server guarantees this attempt never debited/activated;
                    // the next tap may start with a fresh purchase key.
                    requests.finish(intent, key)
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
        val intent = "birthday"
        scope.launch {
            var key = ""
            try {
                key = requests.begin(intent)
                val result = ApiClient.claimBirthdayReward(key)
                requests.finish(intent, key)
                message = if (result.alreadyClaimed) {
                    tr(R.string.msg_birthday_reward_already_claimed_this_year, "Birthday reward already claimed this year.")
                } else {
                    tr(R.string.msg_birthday_reward_claimed_1_points_added_to_your_balan, "Birthday reward claimed — +%1\$s points added to your balance.", result.pointsAwarded)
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
                    stringResource(R.string.msg_couldn_t_load_membership),
                    fontSize = 17.sp,
                    fontWeight = FontWeight.ExtraBold,
                    color = MaroonDark,
                )
                Spacer(Modifier.height(6.dp))
                Text(loadError ?: "", fontSize = 13.5.sp, color = BuzzSecondary)
                Spacer(Modifier.height(12.dp))
                Button(
                    onClick = { load() },
                    colors = ButtonDefaults.buttonColors(containerColor = Maroon),
                    shape = Buzz.pill,
                ) { Text(stringResource(R.string.retry), fontWeight = FontWeight.Bold, color = Color.White) }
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
    val highestMultiplier = me.plans.maxOfOrNull { it.pointsPer100 ?: it.earnMultiplierX100 }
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
                                stringResource(R.string.msg_membership),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color.White.copy(alpha = 0.8f),
                            )
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Text(
                        stringResource(R.string.msg_subscribe_to_plus_or_pro_and_earn_more_points_on_eve),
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
                                stringResource(R.string.msg_active_membership),
                                fontSize = 16.sp,
                                fontWeight = FontWeight.ExtraBold,
                                color = BuzzInk,
                            )
                        }
                        Spacer(Modifier.height(8.dp))
                        Text(
                            sub.planName,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.ExtraBold,
                            color = Maroon,
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            sub.pointsPer100?.let { stringResource(R.string.tier_active_until, formatTime(sub.endsAt), stringResource(R.string.tier_points_per_100, it)) }
                                ?: stringResource(R.string.msg_active_until_1_earns_2_points_on_every_delivery, formatTime(sub.endsAt), loyaltyMultiplierLabel(sub.earnMultiplierX100)),
                            fontSize = 13.sp,
                            color = BuzzSecondary,
                        )
                        me.membership?.let { membership ->
                            Spacer(Modifier.height(6.dp))
                            Text(
                                stringResource(R.string.msg_delivery_discounts_1, membershipDeliveryUsesText(membership.deliveryDiscountsUsed, membership.deliveryDiscountsTotal)),
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = Maroon,
                            )
                            if (membership.birthdayRewardPoints > 0) {
                                Spacer(Modifier.height(6.dp))
                                if (membership.birthdayClaimedThisYear) {
                                    Text(
                                        stringResource(R.string.msg_birthday_reward_claimed_this_year_1_points, membership.birthdayRewardPoints),
                                        fontSize = 13.sp,
                                        color = BuzzSecondary,
                                    )
                                } else {
                                    TextButton(enabled = !busy, onClick = onClaimBirthday) {
                                        Text(
                                            if (busy) tr(R.string.msg_please_wait, "Please wait…") else tr(R.string.msg_claim_birthday_reward_1_points, "Claim birthday reward (+%1\$s points)", membership.birthdayRewardPoints),
                                            fontWeight = FontWeight.Bold,
                                            color = Maroon,
                                        )
                                    }
                                }
                            }
                        }
                    } else {
                        Text(
                            stringResource(R.string.msg_no_active_membership),
                            fontSize = 16.sp,
                            fontWeight = FontWeight.ExtraBold,
                            color = BuzzInk,
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            stringResource(R.string.msg_choose_a_plan_below_your_membership_starts_as_soon_a),
                            fontSize = 13.sp,
                            color = BuzzSecondary,
                        )
                    }
                }
            }
        }
        message?.let { msg ->
            item {
                Text(msg, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, color = Maroon)
            }
        }
        if (me.plans.isEmpty()) {
            item {
                Text(
                    stringResource(R.string.msg_no_membership_plans_are_available_right_now_please_c),
                    fontSize = 13.5.sp,
                    color = BuzzSecondary,
                )
            }
        } else {
            items(me.plans, key = { it.id }) { plan ->
                ProPlanCard(
                    plan = plan,
                    isHighestEarnRate = me.plans.size > 1 && (plan.pointsPer100 ?: plan.earnMultiplierX100) == highestMultiplier,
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
                                stringResource(R.string.msg_your_member_vouchers),
                                fontSize = 16.sp,
                                fontWeight = FontWeight.ExtraBold,
                                color = BuzzInk,
                            )
                        }
                        Spacer(Modifier.height(8.dp))
                        if (membership.vouchers.isEmpty()) {
                            Text(
                                stringResource(R.string.msg_no_vouchers_issued_for_this_membership_yet),
                                fontSize = 13.sp,
                                color = BuzzSecondary,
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
                                            color = BuzzInk,
                                        )
                                        Text(
                                            stringResource(R.string.msg_1_off_participating_stores_min_2_expires_3, formatTaka(voucher.valuePoisha), formatTaka(voucher.minOrderPoisha), formatTime(voucher.expiresAt)),
                                            fontSize = 11.5.sp,
                                            color = BuzzSecondary,
                                        )
                                    }
                                    Text(
                                        membershipVoucherStatusLabel(voucher.status),
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = if (voucher.status == "available") Color(0xFF15803D) else BuzzSecondary,
                                    )
                                    if (voucher.status == "available") {
                                        TextButton(onClick = { clipboard.setText(AnnotatedString(voucher.code)) }) {
                                            Text(stringResource(R.string.msg_copy), fontWeight = FontWeight.Bold, color = Maroon)
                                        }
                                    }
                                }
                            }
                            Spacer(Modifier.height(4.dp))
                            Text(
                                stringResource(R.string.msg_paste_a_voucher_code_at_checkout_instead_of_a_promo),
                                fontSize = 12.sp,
                                color = BuzzSecondary,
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
                            stringResource(R.string.msg_paid_from_your_wallet),
                            fontSize = 16.sp,
                            fontWeight = FontWeight.ExtraBold,
                            color = BuzzInk,
                        )
                    }
                    Spacer(Modifier.height(6.dp))
                    walletAvailablePoisha?.let { available ->
                        Text(
                            stringResource(R.string.msg_wallet_balance_1, formatTaka(available)),
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold,
                            color = Maroon,
                        )
                        Spacer(Modifier.height(4.dp))
                    }
                    Text(
                        stringResource(R.string.msg_subscriptions_are_paid_from_your_foodbuzz_wallet_bal),
                        fontSize = 13.sp,
                        color = BuzzSecondary,
                    )
                    Spacer(Modifier.height(6.dp))
                    TextButton(onClick = onOpenWallet) {
                        Text(stringResource(R.string.msg_open_wallet), fontWeight = FontWeight.Bold, color = Maroon)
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
                    color = BuzzInk,
                    modifier = Modifier.weight(1f),
                )
                if (isHighestEarnRate) {
                    Box(
                        modifier = Modifier
                            .clip(Buzz.pill)
                            .background(BrandGold.copy(alpha = 0.18f))
                            .padding(horizontal = 10.dp, vertical = 4.dp),
                    ) {
                        Text(
                            stringResource(R.string.msg_highest_earn_rate),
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
                    stringResource(R.string.msg_1_days, plan.durationDays),
                    fontSize = 13.5.sp,
                    color = BuzzSecondary,
                    modifier = Modifier.padding(bottom = 3.dp),
                )
            }
            Spacer(Modifier.height(10.dp))
            // Every benefit line is rendered from the server plan row —
            // nothing is hardcoded per plan name.
            val benefits = plan.benefits
            val benefitLines = buildList {
                add(plan.pointsPer100?.let { "✓ " + tr(R.string.tier_points_per_100, "%1\$d points per ৳100", it) }
                    ?: tr(R.string.msg_earns_1_points_on_every_delivery, "✓ Earns %1\$s points on every delivery", loyaltyMultiplierLabel(plan.earnMultiplierX100)))
                if (benefits.restaurantDiscountPct > 0) {
                    add(
                        tr(R.string.msg_1_off_participating_restaurants, "✓ %1\$s%% off participating restaurants", benefits.restaurantDiscountPct) +
                            if (benefits.restaurantDiscountCapPoisha > 0) tr(R.string.msg_up_to_1_166, " (up to %1\$s)", formatTaka(benefits.restaurantDiscountCapPoisha)) else ""
                    )
                }
                if (benefits.groceryDiscountPct > 0) {
                    add(
                        tr(R.string.msg_1_off_participating_grocery, "✓ %1\$s%% off participating grocery", benefits.groceryDiscountPct) +
                            if (benefits.groceryDiscountCapPoisha > 0) tr(R.string.msg_up_to_1_166, " (up to %1\$s)", formatTaka(benefits.groceryDiscountCapPoisha)) else ""
                    )
                }
                if (benefits.deliveryDiscountCount > 0) {
                    add(
                        tr(R.string.msg_1_discounted_delivery_orders_per_period, "✓ %1\$s discounted delivery orders per period", benefits.deliveryDiscountCount) +
                            if (benefits.deliveryDiscountCapPoisha > 0) tr(R.string.msg_up_to_1_each, " (up to %1\$s each)", formatTaka(benefits.deliveryDiscountCapPoisha)) else ""
                    )
                }
                if (benefits.monthlyVoucherCount > 0 && benefits.voucherValuePoisha > 0) {
                    add(tr(R.string.msg_1_member_vouchers_of_2, "✓ %1\$s member vouchers of %2\$s", benefits.monthlyVoucherCount, formatTaka(benefits.voucherValuePoisha)))
                }
                if (benefits.birthdayRewardPoints > 0) {
                    add(tr(R.string.msg_birthday_reward_1_points_yearly, "✓ Birthday reward: +%1\$s points yearly", benefits.birthdayRewardPoints))
                }
                if (plan.freeDeliveryWaived) add(tr(R.string.msg_free_delivery_included_602, "✓ Free delivery included"))
                if (benefits.prioritySupport) add(tr(R.string.msg_priority_customer_support, "✓ Priority customer support"))
                if (benefits.memberDealsEnabled) add(tr(R.string.msg_exclusive_member_restaurant_deals, "✓ Exclusive member restaurant deals"))
                if (benefits.earlyAccessEnabled) add(tr(R.string.msg_early_access_to_selected_promotions, "✓ Early access to selected promotions"))
            }
            benefitLines.forEach { line ->
                Text(line, fontSize = 13.5.sp, color = BuzzInk)
                Spacer(Modifier.height(3.dp))
            }
            Spacer(Modifier.height(6.dp))
            Text(
                stringResource(R.string.msg_duration_1_days_from_activation, plan.durationDays),
                fontSize = 12.5.sp,
                color = BuzzSecondary,
            )
            Spacer(Modifier.height(14.dp))
            if (loyaltySubscribeEnabled(activePlanId, busy)) {
                Button(
                    onClick = onSubscribe,
                    enabled = !busy,
                    colors = ButtonDefaults.buttonColors(containerColor = Maroon),
                    shape = Buzz.pill,
                    modifier = Modifier.fillMaxWidth().height(48.dp),
                ) {
                    Text(
                        if (busy) tr(R.string.msg_please_wait, "Please wait…") else tr(R.string.msg_subscribe_1, "Subscribe — %1\$s", formatTaka(plan.pricePoisha)),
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
                    color = BuzzSecondary,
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
                stringResource(R.string.msg_compare_plans),
                fontSize = 16.sp,
                fontWeight = FontWeight.ExtraBold,
                color = BuzzInk,
            )
            Spacer(Modifier.height(10.dp))
            ProCompareRow(label = "", values = plans.map { it.name })
            ProCompareRow(
                label = tr(R.string.msg_price_167, "Price"),
                values = plans.map { "${formatTaka(it.pricePoisha)} / ${it.durationDays}d" },
            )
            ProCompareRow(
                label = tr(R.string.msg_earn_rate, "Earn rate"),
                values = plans.map { plan -> plan.pointsPer100?.let { stringResource(R.string.tier_points_per_100, it) } ?: loyaltyMultiplierLabel(plan.earnMultiplierX100) },
            )
            ProCompareRow(
                label = tr(R.string.msg_free_delivery_168, "Free delivery"),
                values = plans.map { if (it.freeDeliveryWaived) tr(R.string.msg_included, "Included") else tr(R.string.msg_standard_charges, "Standard charges") },
            )
            ProCompareRow(
                label = tr(R.string.msg_restaurant_discount, "Restaurant discount"),
                values = plans.map { plan ->
                    if (plan.benefits.restaurantDiscountPct > 0) {
                        "${plan.benefits.restaurantDiscountPct}%" +
                            if (plan.benefits.restaurantDiscountCapPoisha > 0) tr(R.string.msg_up_to_1_169, " · up to %1\$s", formatTaka(plan.benefits.restaurantDiscountCapPoisha)) else ""
                    } else "—"
                },
            )
            ProCompareRow(
                label = tr(R.string.msg_grocery_discount, "Grocery discount"),
                values = plans.map { plan ->
                    if (plan.benefits.groceryDiscountPct > 0) {
                        "${plan.benefits.groceryDiscountPct}%" +
                            if (plan.benefits.groceryDiscountCapPoisha > 0) tr(R.string.msg_up_to_1_169, " · up to %1\$s", formatTaka(plan.benefits.groceryDiscountCapPoisha)) else ""
                    } else "—"
                },
            )
            ProCompareRow(
                label = tr(R.string.msg_delivery_discounts, "Delivery discounts"),
                values = plans.map { plan ->
                    if (plan.benefits.deliveryDiscountCount > 0) {
                        tr(R.string.msg_1_up_to_2_each, "%1\$s · up to %2\$s each", plan.benefits.deliveryDiscountCount, formatTaka(plan.benefits.deliveryDiscountCapPoisha))
                    } else "—"
                },
            )
            ProCompareRow(
                label = tr(R.string.msg_vouchers, "Vouchers"),
                values = plans.map { plan ->
                    if (plan.benefits.monthlyVoucherCount > 0) {
                        "${plan.benefits.monthlyVoucherCount} × ${formatTaka(plan.benefits.voucherValuePoisha)}"
                    } else "—"
                },
            )
            ProCompareRow(
                label = tr(R.string.msg_birthday_reward, "Birthday reward"),
                values = plans.map { plan ->
                    if (plan.benefits.birthdayRewardPoints > 0) tr(R.string.msg_1_pts, "+%1\$s pts", plan.benefits.birthdayRewardPoints) else "—"
                },
            )
            ProCompareRow(
                label = tr(R.string.msg_priority_support, "Priority support"),
                values = plans.map { if (it.benefits.prioritySupport) tr(R.string.msg_yes, "Yes") else tr(R.string.msg_no, "No") },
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
            color = BuzzSecondary,
            modifier = Modifier.weight(1f),
        )
        values.forEach { value ->
            Text(
                value,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = BuzzInk,
                textAlign = TextAlign.End,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

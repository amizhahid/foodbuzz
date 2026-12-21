package com.foodbuzz.ui

import androidx.compose.ui.res.stringResource
import com.foodbuzz.R
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.foodbuzz.data.ApiClient
import com.foodbuzz.data.ApiException
import com.foodbuzz.data.LoyaltyMe
import kotlinx.coroutines.launch

// ── Pure loyalty presentation logic (unit-tested in LoyaltyLogicTest) ──────
// Plan helpers are used by ProScreen; history/redeem helpers by this screen
// and WalletScreen. Backend constants (apps/api/src/lib/loyalty.ts):
// MIN_REDEEM_POINTS = 100, REDEEM_POINTS_PER_TAKA = 100 (100 pts = ৳1).

/** Button label for a plan given the caller's active subscription, if any. */
internal fun loyaltyPlanButtonLabel(planId: String, activePlanId: String?): String = when {
    activePlanId == null -> tr(R.string.msg_subscribe, "Subscribe")
    activePlanId == planId -> tr(R.string.msg_current_plan, "Current plan")
    else -> tr(R.string.msg_plan_already_active, "Plan already active")
}

/** Subscribe is only possible with no active subscription (server enforces
 *  single-active too) and while no loyalty action is already in flight. */
internal fun loyaltySubscribeEnabled(activePlanId: String?, busy: Boolean): Boolean =
    activePlanId == null && !busy

/** Human label for a server ledger kind (`earn` / `redeem`). */
internal fun loyaltyHistoryLabel(kind: String): String = when (kind) {
    "earn" -> tr(R.string.msg_earned_on_delivery, "Earned on delivery")
    "redeem" -> tr(R.string.msg_redeemed_to_wallet, "Redeemed to wallet")
    else -> kind.replace('_', ' ').replaceFirstChar { it.uppercase() }
}

/** Signed points text: "+120 pts" / "−80 pts" (minus is U+2212, wallet style). */
internal fun loyaltyHistoryPointsText(points: Int): String =
    if (points >= 0) tr(R.string.msg_1_pts, "+%1\$s pts", points) else tr(R.string.msg_1_pts_530, "−%1\$s pts", -points)

/** Delivery-discount allowance text, e.g. "1 of 3 used this period". */
internal fun membershipDeliveryUsesText(used: Int, total: Int): String = tr(R.string.msg_1_of_2_used_this_period, "%1\$s of %2\$s used this period", used, total)

/** Display label for a server-effective membership voucher status. */
internal fun membershipVoucherStatusLabel(status: String): String = when (status) {
    "available" -> tr(R.string.msg_available, "Available")
    "used" -> tr(R.string.msg_used, "Used")
    "expired" -> tr(R.string.msg_expired, "Expired")
    else -> status.replace('_', ' ').replaceFirstChar { it.uppercase() }
}

/** Wallet-funded subscription errors need subscription-specific wording:
 *  there is no alternate payment method for a plan purchase. */
internal fun loyaltySubscribeError(code: String): String = when (code) {
    "insufficient_wallet_balance" ->
        tr(R.string.msg_insufficient_wallet_balance_for_this_plan_wallet_fun, "Insufficient wallet balance for this plan. Wallet funds come from refunds and adjustments — check your Wallet balance.")
    else -> friendlyError(code)
}

// ── Rewards screen (points only — subscriptions live in FoodBuzz Pro) ──────

/**
 * FoodBuzz rewards (Account → FoodBuzz rewards): live points balance from
 * GET /v1/loyalty/me, how points are earned, redeem-to-wallet, and the
 * server ledger history (earns and redemptions). Subscription plans are
 * deliberately NOT shown here (Test 24 product separation) — they live on
 * the dedicated FoodBuzz Pro screen. No fake data: load failure shows a
 * Retry card; a new account honestly shows 0 points / no activity.
 */
@Composable
fun RewardsScreen(onBack: () -> Unit, onOpenWallet: () -> Unit = {}) {
    var me by remember { mutableStateOf<LoyaltyMe?>(null) }
    var walletAvailable by remember { mutableStateOf<Int?>(null) }
    var loading by remember { mutableStateOf(true) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    // Retain the ambiguous redeem idempotency key until the server confirms
    // (same discipline as WalletScreen): a retry after a lost response
    // replays the SAME redemption instead of redeeming twice.
    val requests = LocalRequests.current
    var hasOlder by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    fun load() {
        scope.launch {
            loading = true
            loadError = null
            try {
                me = ApiClient.fetchLoyaltyMe()
                hasOlder = me!!.history.size == 20
            } catch (e: ApiException) {
                loadError = friendlyError(e.code)
            } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
                loadError = friendlyNetworkError(e)
            } finally {
                loading = false
            }
            // Wallet balance is context for the redeemed credit; its failure
            // must not block the rewards themselves.
            runCatching { walletAvailable = ApiClient.fetchWallet().availablePoisha }
                .onFailure { e -> if (e is kotlinx.coroutines.CancellationException) throw e }
        }
    }

    fun redeemPoints() {
        val current = me ?: return
        if (busy || current.redeemablePoints <= 0) return
        busy = true
        message = null
        val intent = "redeem:${current.redeemablePoints}"
        scope.launch {
            try {
                val key = requests.begin(intent)
                val result = ApiClient.redeemLoyaltyPoints(current.redeemablePoints, key)
                requests.finish(intent, key)
                message = tr(R.string.msg_redeemed_1_points_2_added_to_your_wallet, "Redeemed %1\$s points — %2\$s added to your wallet.", result.redeemedPoints, formatTaka(result.creditedPoisha))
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
            title = tr(R.string.msg_foodbuzz_rewards_534, "FoodBuzz rewards"),
            titleIcon = FoodBuzzIcons.Star,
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
                    stringResource(R.string.msg_couldn_t_load_your_rewards),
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
                RewardsContent(
                    me = current,
                    walletAvailablePoisha = walletAvailable,
                    busy = busy,
                    message = message,
                    onRedeem = { redeemPoints() },
                    onOpenWallet = onOpenWallet,
                    onOlder = if (!hasOlder) null else ({
                        busy = true
                        scope.launch {
                            try {
                                val page = ApiClient.fetchLoyaltyMe(current.history.size)
                                me = page.copy(history = (current.history + page.history).distinctBy { it.id })
                                hasOlder = page.history.size == 20
                            } catch (e: kotlinx.coroutines.CancellationException) { throw e }
                            catch (e: Exception) { message = friendlyNetworkError(e) }
                            finally { busy = false }
                        }
                    }),
                )
            }
        }
    }
}

/** Stateless rewards content (screenshot-tested with fixture data). */
@Composable
internal fun RewardsContent(
    me: LoyaltyMe,
    walletAvailablePoisha: Int?,
    busy: Boolean,
    message: String?,
    onRedeem: () -> Unit,
    onOpenWallet: () -> Unit,
    onOlder: (() -> Unit)? = null,
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            // Points balance card
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(22.dp))
                    .background(MaroonGradient)
                    .padding(18.dp),
            ) {
                Column {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        FoodBuzzIcon(FoodBuzzIcons.Star, tint = Color.White, size = 20.dp)
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.msg_your_points), fontSize = 14.sp, color = Color.White.copy(alpha = 0.92f))
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(
                        stringResource(R.string.msg_1_points, me.pointsBalance),
                        fontSize = 28.sp,
                        fontWeight = FontWeight.ExtraBold,
                        color = Color.White,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        if (me.redeemablePoints > 0) {
                            tr(R.string.msg_1_redeemable_to_your_wallet, "%1\$s redeemable to your wallet", formatTaka(me.redeemValuePoisha))
                        } else {
                            tr(R.string.msg_earn_100_points_to_redeem_1_to_your_wallet, "Earn 100 points to redeem ৳1 to your wallet")
                        },
                        fontSize = 13.sp,
                        color = Color.White.copy(alpha = 0.88f),
                    )
                    if (me.redeemablePoints > 0) {
                        Spacer(Modifier.height(10.dp))
                        Box(
                            modifier = Modifier
                                .clip(Buzz.pill)
                                .background(Color.White)
                                .clickable(enabled = !busy) { onRedeem() }
                                .padding(horizontal = 16.dp, vertical = 9.dp),
                        ) {
                            Text(
                                if (busy) tr(R.string.msg_please_wait, "Please wait…") else tr(R.string.msg_redeem_1_to_wallet, "Redeem %1\$s to wallet", formatTaka(me.redeemValuePoisha)),
                                fontSize = 13.5.sp,
                                fontWeight = FontWeight.Bold,
                                color = Maroon,
                            )
                        }
                    }
                }
            }
        }
        message?.let { msg ->
            item {
                Text(msg, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, color = Maroon)
            }
        }
        item {
            // How points work + redemption options (no subscriptions here)
            Card(
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = Color.White),
                elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        stringResource(R.string.msg_how_to_earn_redeem),
                        fontSize = 16.sp,
                        fontWeight = FontWeight.ExtraBold,
                        color = BuzzInk,
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        if (me.pointsPer100 == 0) tr(R.string.msg_delivery_points_are_currently_paused, "• Delivery points are currently paused.")
                        else if (me.subscription == null || me.subscription.pointsPer100 != null) stringResource(R.string.tier_points_per_100, me.pointsPer100)
                        else tr(R.string.msg_earn_1_points_per_100_of_the_delivered_order_total_w, "• Earn %1\$s points per ৳100 of the delivered order total. We use whole taka, apply your membership multiplier, then round down to whole points.", me.pointsPer100),
                        fontSize = 13.5.sp,
                        color = BuzzSecondary,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        stringResource(R.string.msg_100_points_1_redeem_from_100_points_and_the_money_is),
                        fontSize = 13.5.sp,
                        color = BuzzSecondary,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        stringResource(R.string.msg_see_foodbuzz_pro_in_your_account_for_membership_bene),
                        fontSize = 13.5.sp,
                        color = BuzzSecondary,
                    )
                    if (me.pointsPer100 > 0) me.subscription?.takeIf { it.pointsPer100 == null }?.let { sub ->
                        Spacer(Modifier.height(4.dp))
                        Text(
                            stringResource(R.string.msg_your_1_membership_is_earning_2_points_on_every_deliv, sub.planName, loyaltyMultiplierLabel(sub.earnMultiplierX100)),
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = Maroon,
                        )
                    }
                    walletAvailablePoisha?.let { available ->
                        Spacer(Modifier.height(10.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                stringResource(R.string.msg_wallet_balance_1, formatTaka(available)),
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = Maroon,
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(onClick = onOpenWallet) {
                                Text(stringResource(R.string.msg_open_wallet), fontWeight = FontWeight.Bold, color = Maroon)
                            }
                        }
                    }
                }
            }
        }
        item {
            Text(
                stringResource(R.string.msg_points_redemption_history),
                fontSize = 16.sp,
                fontWeight = FontWeight.ExtraBold,
                color = BuzzInk,
            )
        }
        if (me.history.isEmpty()) {
            item {
                Text(
                    stringResource(R.string.msg_no_points_activity_yet_points_are_earned_when_your_o),
                    fontSize = 13.5.sp,
                    color = BuzzSecondary,
                )
            }
        } else {
            items(me.history, key = { it.id }) { entry ->
                Card(
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = Color.White),
                    elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(modifier = Modifier.padding(13.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                if (entry.reason == "Birthday reward") "Birthday reward" else loyaltyHistoryLabel(entry.kind),
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold,
                                color = BuzzInk,
                            )
                            val detail = listOfNotNull(
                                entry.reason?.takeIf { it.isNotBlank() && it != "Birthday reward" },
                                formatTime(entry.createdAt),
                            ).joinToString(" · ")
                            if (detail.isNotBlank()) {
                                Text(detail, fontSize = 12.sp, color = BuzzSecondary)
                            }
                        }
                        Text(
                            loyaltyHistoryPointsText(entry.points),
                            fontSize = 14.sp,
                            fontWeight = FontWeight.ExtraBold,
                            color = if (entry.points >= 0) Color(0xFF15803D) else Maroon,
                        )
                    }
                }
            }
        }
        if (onOlder != null) item {
            Button(onClick = onOlder, enabled = !busy) { Text(stringResource(R.string.msg_load_older_points)) }
        }
        item { Spacer(Modifier.height(12.dp)) }
    }
}

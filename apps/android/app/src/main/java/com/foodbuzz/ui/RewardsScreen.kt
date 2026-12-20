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
    activePlanId == null -> "Subscribe"
    activePlanId == planId -> "Current plan"
    else -> "Plan already active"
}

/** Subscribe is only possible with no active subscription (server enforces
 *  single-active too) and while no loyalty action is already in flight. */
internal fun loyaltySubscribeEnabled(activePlanId: String?, busy: Boolean): Boolean =
    activePlanId == null && !busy

/** Human label for a server ledger kind (`earn` / `redeem`). */
internal fun loyaltyHistoryLabel(kind: String): String = when (kind) {
    "earn" -> "Earned on delivery"
    "redeem" -> "Redeemed to wallet"
    else -> kind.replace('_', ' ').replaceFirstChar { it.uppercase() }
}

/** Signed points text: "+120 pts" / "−80 pts" (minus is U+2212, wallet style). */
internal fun loyaltyHistoryPointsText(points: Int): String =
    if (points >= 0) "+$points pts" else "−${-points} pts"

/** Delivery-discount allowance text, e.g. "1 of 3 used this period". */
internal fun membershipDeliveryUsesText(used: Int, total: Int): String = "$used of $total used this period"

/** Display label for a server-effective membership voucher status. */
internal fun membershipVoucherStatusLabel(status: String): String = when (status) {
    "available" -> "Available"
    "used" -> "Used"
    "expired" -> "Expired"
    else -> status.replace('_', ' ').replaceFirstChar { it.uppercase() }
}

/** Wallet-funded subscription errors need subscription-specific wording:
 *  there is no alternate payment method for a plan purchase. */
internal fun loyaltySubscribeError(code: String): String = when (code) {
    "insufficient_wallet_balance" ->
        "Insufficient wallet balance for this plan. Wallet funds come from refunds and adjustments — check your Wallet balance."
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
    var pendingRedeemKey by remember { mutableStateOf<String?>(null) }
    var pendingRedeemPoints by remember { mutableStateOf(0) }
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
        val key = if (pendingRedeemKey != null && pendingRedeemPoints == current.redeemablePoints) {
            pendingRedeemKey!!
        } else {
            java.util.UUID.randomUUID().toString().also {
                pendingRedeemKey = it
                pendingRedeemPoints = current.redeemablePoints
            }
        }
        scope.launch {
            try {
                val result = ApiClient.redeemLoyaltyPoints(current.redeemablePoints, key)
                pendingRedeemKey = null
                pendingRedeemPoints = 0
                message = "Redeemed ${result.redeemedPoints} points — ${formatTaka(result.creditedPoisha)} added to your wallet."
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
            title = "FoodBuzz rewards",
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
                    "Couldn't load your rewards",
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
                        Text("Your points", fontSize = 14.sp, color = Color.White.copy(alpha = 0.92f))
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "${me.pointsBalance} points",
                        fontSize = 28.sp,
                        fontWeight = FontWeight.ExtraBold,
                        color = Color.White,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        if (me.redeemablePoints > 0) {
                            "${formatTaka(me.redeemValuePoisha)} redeemable to your wallet"
                        } else {
                            "Earn 100 points to redeem ৳1 to your wallet"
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
                                if (busy) "Please wait…" else "Redeem ${formatTaka(me.redeemValuePoisha)} to wallet",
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
                        "How to earn & redeem",
                        fontSize = 16.sp,
                        fontWeight = FontWeight.ExtraBold,
                        color = BuzzInk,
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        if (me.pointsPer100 == 0) "• Delivery points are currently paused."
                        else "• Earn ${me.pointsPer100} points per ৳100 of the delivered order total. We use whole taka, apply your membership multiplier, then round down to whole points.",
                        fontSize = 13.5.sp,
                        color = BuzzSecondary,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "• 100 points = ৳1. Redeem from 100 points and the money is added to your wallet balance.",
                        fontSize = 13.5.sp,
                        color = BuzzSecondary,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "• See FoodBuzz Pro in your Account for membership benefits.",
                        fontSize = 13.5.sp,
                        color = BuzzSecondary,
                    )
                    if (me.pointsPer100 > 0) me.subscription?.let { sub ->
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "• Your ${sub.planName} membership is earning ${loyaltyMultiplierLabel(sub.earnMultiplierX100)} points on every delivery.",
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = Maroon,
                        )
                    }
                    walletAvailablePoisha?.let { available ->
                        Spacer(Modifier.height(10.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                "Wallet balance: ${formatTaka(available)}",
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = Maroon,
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(onClick = onOpenWallet) {
                                Text("Open Wallet", fontWeight = FontWeight.Bold, color = Maroon)
                            }
                        }
                    }
                }
            }
        }
        item {
            Text(
                "Points & redemption history",
                fontSize = 16.sp,
                fontWeight = FontWeight.ExtraBold,
                color = BuzzInk,
            )
        }
        if (me.history.isEmpty()) {
            item {
                Text(
                    "No points activity yet. Points are earned when your orders are delivered, and redemptions will appear here too.",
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
        item { Spacer(Modifier.height(12.dp)) }
    }
}

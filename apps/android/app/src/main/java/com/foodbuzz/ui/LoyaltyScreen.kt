package com.foodbuzz.ui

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
import com.foodbuzz.data.LoyaltyPlan
import kotlinx.coroutines.launch

// ── Pure loyalty presentation logic (unit-tested in LoyaltyLogicTest) ──────
// Backend constants (apps/api/src/lib/loyalty.ts): MIN_REDEEM_POINTS = 100,
// REDEEM_POINTS_PER_TAKA = 100 (100 points = ৳1). Keep the hint text in sync.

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

/** Wallet-funded subscription errors need subscription-specific wording:
 *  there is no alternate payment method for a plan purchase. */
internal fun loyaltySubscribeError(code: String): String = when (code) {
    "insufficient_wallet_balance" ->
        "Insufficient wallet balance for this plan. Wallet funds come from refunds and adjustments — check your Wallet balance."
    else -> friendlyError(code)
}

// ── Screen ──────────────────────────────────────────────────────────────────

/**
 * FoodBuzz rewards (Account → FoodBuzz rewards / Subscription): live points
 * balance from GET /v1/loyalty/me, ledger history, redeem-to-wallet, and
 * wallet-funded subscription plans with single-active enforcement. No fake
 * data: load failure shows a Retry card and an empty account honestly
 * shows 0 points / no activity.
 */
@Composable
fun LoyaltyScreen(onBack: () -> Unit, onOpenWallet: () -> Unit = {}) {
    var me by remember { mutableStateOf<LoyaltyMe?>(null) }
    var walletAvailable by remember { mutableStateOf<Int?>(null) }
    var loading by remember { mutableStateOf(true) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    // Retain ambiguous subscribe/redeem idempotency keys until the server
    // confirms (same discipline as WalletScreen): a retry after a lost
    // response replays the SAME intent instead of double-charging.
    var pendingSubscribeKeys by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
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
            // Wallet balance is context for plan purchase; its failure must
            // not block the rewards themselves.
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
                // Apply the server-confirmed plan before re-enabling actions.
                me = me?.copy(subscription = subscription)
                message = "$planName subscribed — paid from your wallet balance. Active until ${formatTime(subscription.endsAt)}."
                load()
            } catch (e: ApiException) {
                if (e.code == "wallet_reservation_expired") {
                    // Server guarantees this attempt never debited; the next
                    // tap may start with a fresh purchase key.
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
                LoyaltyContent(
                    me = current,
                    walletAvailablePoisha = walletAvailable,
                    busy = busy,
                    message = message,
                    onSubscribe = { plan -> subscribe(plan.id, plan.name) },
                    onRedeem = { redeemPoints() },
                    onOpenWallet = onOpenWallet,
                )
            }
        }
    }
}

/** Stateless rewards content (screenshot-tested with fixture data). */
@Composable
fun LoyaltyContent(
    me: LoyaltyMe,
    walletAvailablePoisha: Int?,
    busy: Boolean,
    message: String?,
    onSubscribe: (LoyaltyPlan) -> Unit,
    onRedeem: () -> Unit,
    onOpenWallet: () -> Unit,
) {
    val activePlanId = me.subscription?.planId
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
                                .clip(RoundedCornerShape(999.dp))
                                .background(Color.White)
                                .clickableEnabled(!busy) { onRedeem() }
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
                Text(msg, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, color = Color(0xFF780020))
            }
        }
        item {
            // Active subscription / plans card
            Card(
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = Color.White),
                elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        FoodBuzzIcon(FoodBuzzIcons.Crown, tint = Maroon, size = 20.dp)
                        Spacer(Modifier.width(8.dp))
                        Text("Subscription plans", fontSize = 16.sp, fontWeight = FontWeight.ExtraBold, color = Color(0xFF24152A))
                    }
                    Spacer(Modifier.height(6.dp))
                    val sub = me.subscription
                    if (sub != null) {
                        Text(
                            "Active: ${sub.planName} until ${formatTime(sub.endsAt)} · earns ${loyaltyMultiplierLabel(sub.earnMultiplierX100)} points on every delivery",
                            fontSize = 13.sp,
                            color = Color(0xFF756B78),
                        )
                    } else {
                        Text(
                            "Subscribe to earn points faster on every delivery. Plans are paid from your wallet balance.",
                            fontSize = 13.sp,
                            color = Color(0xFF756B78),
                        )
                    }
                    walletAvailablePoisha?.let { available ->
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "Wallet balance: ${formatTaka(available)}",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = Color(0xFF780020),
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    if (me.plans.isEmpty()) {
                        Text(
                            "No subscription plans are available right now.",
                            fontSize = 13.sp,
                            color = Color(0xFF756B78),
                        )
                    } else {
                        me.plans.forEach { plan ->
                            LoyaltyPlanRow(
                                plan = plan,
                                activePlanId = activePlanId,
                                busy = busy,
                                onSubscribe = { onSubscribe(plan) },
                            )
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    TextButton(onClick = onOpenWallet) {
                        Text("Open Wallet", fontWeight = FontWeight.Bold, color = Maroon)
                    }
                }
            }
        }
        item {
            // Points history from the server ledger (GET /v1/loyalty/me)
            Text("Points history", fontSize = 16.sp, fontWeight = FontWeight.ExtraBold, color = Color(0xFF24132F))
        }
        if (me.history.isEmpty()) {
            item {
                Text(
                    "No points activity yet. Points are earned when your orders are delivered.",
                    fontSize = 13.5.sp,
                    color = Color(0xFF756B78),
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
                                loyaltyHistoryLabel(entry.kind),
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color(0xFF24152A),
                            )
                            val detail = listOfNotNull(
                                entry.reason?.takeIf { it.isNotBlank() },
                                formatTime(entry.createdAt),
                            ).joinToString(" · ")
                            if (detail.isNotBlank()) {
                                Text(detail, fontSize = 12.sp, color = Color(0xFF756B78))
                            }
                        }
                        Text(
                            loyaltyHistoryPointsText(entry.points),
                            fontSize = 14.sp,
                            fontWeight = FontWeight.ExtraBold,
                            color = if (entry.points >= 0) Color(0xFF15803D) else Color(0xFF780020),
                        )
                    }
                }
            }
        }
        item { Spacer(Modifier.height(12.dp)) }
    }
}

@Composable
private fun LoyaltyPlanRow(
    plan: LoyaltyPlan,
    activePlanId: String?,
    busy: Boolean,
    onSubscribe: () -> Unit,
) {
    Column(modifier = Modifier.padding(vertical = 6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text(plan.name, fontSize = 14.5.sp, fontWeight = FontWeight.Bold, color = Color(0xFF24152A))
                Text(
                    buildString {
                        append("${formatTaka(plan.pricePoisha)} / ${plan.durationDays} days")
                        append(" · earns ${loyaltyMultiplierLabel(plan.earnMultiplierX100)} points")
                        if (plan.freeDeliveryWaived) append(" · free delivery")
                    },
                    fontSize = 12.5.sp,
                    color = Color(0xFF756B78),
                )
            }
            val enabled = loyaltySubscribeEnabled(activePlanId, busy)
            if (enabled) {
                TextButton(enabled = !busy, onClick = onSubscribe) {
                    Text("Subscribe", fontWeight = FontWeight.Bold, color = Maroon)
                }
            } else {
                Text(
                    loyaltyPlanButtonLabel(plan.id, activePlanId),
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = Color(0xFF756B78),
                )
            }
        }
    }
}

/** clickable that is a no-op (not just disabled-look) while [enabled] is false. */
private fun Modifier.clickableEnabled(enabled: Boolean, onClick: () -> Unit): Modifier =
    if (enabled) this.clickable(onClick = onClick) else this

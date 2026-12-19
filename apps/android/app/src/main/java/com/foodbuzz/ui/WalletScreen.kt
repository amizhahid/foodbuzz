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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.foodbuzz.data.ApiClient
import com.foodbuzz.data.ApiException
import com.foodbuzz.data.LoyaltyMe
import com.foodbuzz.data.WalletSummary
import com.foodbuzz.data.WalletTransaction
import com.foodbuzz.data.WalletTransactionDetail
import kotlinx.coroutines.launch

internal fun walletKindLabel(kind: String): String = when (kind) {
    "refund_credit" -> "Refund credited"
    "reversal" -> "Refund to wallet"
    "manual_adjustment" -> "Wallet adjustment"
    "reservation" -> "Payment reserved"
    "debit" -> "Wallet payment"
    "release" -> "Reservation released"
    else -> "Wallet transaction"
}

internal fun walletStatusLabel(status: String): String = when (status) {
    "credited" -> "Credited"
    "spent" -> "Spent"
    "pending" -> "Pending"
    "released" -> "Released"
    else -> status.replace('_', ' ').replaceFirstChar { it.uppercase() }
}

/** Signed display amount: credits green "+৳", debits/reservations "−৳". */
internal fun walletAmountText(txn: WalletTransaction): String {
    val signed = when (txn.kind) {
        "refund_credit", "reversal", "release" -> txn.amountPoisha
        "manual_adjustment" -> txn.amountPoisha
        else -> -txn.amountPoisha
    }
    val prefix = if (signed >= 0) "+" else "−"
    return prefix + formatTaka(kotlin.math.abs(signed))
}

/** Earn multiplier label from hundredths: 100 -> "1x", 150 -> "1.5x", 200 -> "2x". */
internal fun loyaltyMultiplierLabel(multiplierX100: Int): String =
    if (multiplierX100 % 100 == 0) "${multiplierX100 / 100}x" else "${multiplierX100 / 100.0}x"

/** Whether this entry increases the customer's spendable balance. */
internal fun walletIsCredit(txn: WalletTransaction): Boolean = when (txn.kind) {
    "refund_credit", "reversal", "release" -> true
    "manual_adjustment" -> txn.amountPoisha > 0
    else -> false
}

@Composable
fun WalletScreen(onBack: () -> Unit, onOpenLoyalty: (() -> Unit)? = null) {
    var summary by remember { mutableStateOf<WalletSummary?>(null) }
    var transactions by remember { mutableStateOf<List<WalletTransaction>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var detail by remember { mutableStateOf<WalletTransactionDetail?>(null) }
    var loyalty by remember { mutableStateOf<LoyaltyMe?>(null) }
    var loyaltyBusy by remember { mutableStateOf(false) }
    var loyaltyMsg by remember { mutableStateOf<String?>(null) }
    // AI1 H5: retain the idempotency key of an ambiguous (possibly
    // committed-but-response-lost) subscribe/redeem until success is
    // confirmed, so a retry is the SAME server intent instead of a fresh
    // charge/redemption. Keys are only consumed server-side on success.
    var pendingSubscribeKeys by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var pendingRedeemKey by remember { mutableStateOf<String?>(null) }
    var pendingRedeemPoints by remember { mutableStateOf(0) }
    val scope = rememberCoroutineScope()

    fun load() {
        scope.launch {
            loading = true
            error = null
            try {
                summary = ApiClient.fetchWallet()
                transactions = ApiClient.fetchWalletTransactions()
            } catch (e: ApiException) {
                error = friendlyError(e.code)
            } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
                error = e.message ?: "Couldn't load your wallet"
            } finally {
                loading = false
            }
            // Loyalty is additive: an older backend without it must not break the wallet.
            runCatching { loyalty = ApiClient.fetchLoyaltyMe() }
                .onFailure { e -> if (e is kotlinx.coroutines.CancellationException) throw e }
        }
    }

    fun subscribe(planId: String, planName: String) {
        if (loyaltyBusy) return
        loyaltyBusy = true
        loyaltyMsg = null
        val key = pendingSubscribeKeys[planId] ?: java.util.UUID.randomUUID().toString()
            .also { pendingSubscribeKeys = pendingSubscribeKeys + (planId to it) }
        scope.launch {
            try {
                val subscription = ApiClient.subscribePlan(planId, key)
                pendingSubscribeKeys = pendingSubscribeKeys - planId
                // Apply the server-confirmed active plan before re-enabling
                // controls; a fast second tap must not buy the same plan again.
                loyalty = loyalty?.copy(subscription = subscription)
                loyaltyMsg = "$planName subscribed — paid from your wallet balance."
                load()
            } catch (e: ApiException) {
                if (e.code == "wallet_reservation_expired") {
                    // The server guarantees this attempt never debited/activated;
                    // allow the next tap to start with a fresh purchase key.
                    pendingSubscribeKeys = pendingSubscribeKeys - planId
                }
                loyaltyMsg = loyaltySubscribeError(e.code)
            } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
                loyaltyMsg = friendlyNetworkError(e)
            } finally {
                loyaltyBusy = false
            }
        }
    }

    fun redeemPoints() {
        val me = loyalty ?: return
        if (loyaltyBusy || me.redeemablePoints <= 0) return
        loyaltyBusy = true
        loyaltyMsg = null
        // Reuse the pending key only for the same points amount (a changed
        // balance is a different intent and gets a fresh key).
        val key = if (pendingRedeemKey != null && pendingRedeemPoints == me.redeemablePoints) {
            pendingRedeemKey!!
        } else {
            java.util.UUID.randomUUID().toString().also {
                pendingRedeemKey = it
                pendingRedeemPoints = me.redeemablePoints
            }
        }
        scope.launch {
            try {
                val result = ApiClient.redeemLoyaltyPoints(me.redeemablePoints, key)
                pendingRedeemKey = null
                pendingRedeemPoints = 0
                loyaltyMsg = "Redeemed ${result.redeemedPoints} points — ${formatTaka(result.creditedPoisha)} added to your wallet."
                load()
            } catch (e: ApiException) {
                loyaltyMsg = friendlyError(e.code)
            } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
                loyaltyMsg = friendlyNetworkError(e)
            } finally {
                loyaltyBusy = false
            }
        }
    }

    LaunchedEffect(Unit) { load() }

    val reserved = summary?.reservedPoisha ?: 0
    Column(modifier = Modifier.fillMaxSize().background(CreamBg)) {
        FoodBuzzAppHeader(title = "Wallet", onBack = onBack)
        Column(modifier = Modifier.weight(1f).fillMaxSize().padding(16.dp)) {
            // ── Balance summary ──────────────────────────────────────────
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(22.dp))
                    .background(MaroonGradient)
                    .padding(18.dp),
            ) {
                Column {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        FoodBuzzIcon(FoodBuzzIcons.Wallet, tint = Color.White, size = 22.dp)
                        Spacer(Modifier.width(8.dp))
                        Text("Available balance", fontSize = 14.sp, color = Color.White.copy(alpha = 0.92f))
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(
                        summary?.let { formatTaka(it.availablePoisha) } ?: "—",
                        fontSize = 30.sp,
                        fontWeight = FontWeight.ExtraBold,
                        color = Color.White,
                    )
                    if (reserved > 0) {
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "Pending: ${formatTaka(reserved)}",
                            fontSize = 13.sp,
                            color = Color.White.copy(alpha = 0.85f),
                        )
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "Wallet funds can be spent inside FoodBuzz only.",
                        fontSize = 12.5.sp,
                        color = Color.White.copy(alpha = 0.8f),
                    )
                }
            }
            Spacer(Modifier.height(16.dp))
            // ── Loyalty points & subscription plans (Item 8) ────────────
            loyalty?.let { me ->
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(20.dp),
                    colors = CardDefaults.cardColors(containerColor = Color.White),
                    elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            FoodBuzzIcon(FoodBuzzIcons.Star, tint = Maroon, size = 20.dp)
                            Spacer(Modifier.width(8.dp))
                            Text("Loyalty points", fontSize = 16.sp, fontWeight = FontWeight.ExtraBold, color = Color(0xFF24152A))
                        }
                        Spacer(Modifier.height(8.dp))
                        Text(
                            "${me.pointsBalance} points (${formatTaka(me.redeemValuePoisha)} in wallet)",
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color(0xFF780020),
                        )
                        Spacer(Modifier.height(4.dp))
                        me.subscription?.let { sub ->
                            Text(
                                "Active: ${sub.planName} until ${formatTime(sub.endsAt)} · earns ${loyaltyMultiplierLabel(sub.earnMultiplierX100)} points",
                                fontSize = 13.sp,
                                color = Color(0xFF756B78),
                            )
                        } ?: Text(
                            "No active plan — subscribe to earn points faster on every delivery.",
                            fontSize = 13.sp,
                            color = Color(0xFF756B78),
                        )
                        loyaltyMsg?.let { msg ->
                            Spacer(Modifier.height(6.dp))
                            Text(msg, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Color(0xFF780020))
                        }
                        if (me.redeemablePoints > 0) {
                            TextButton(enabled = !loyaltyBusy, onClick = { redeemPoints() }) {
                                Text("Redeem ${formatTaka(me.redeemValuePoisha)} to wallet", fontWeight = FontWeight.Bold, color = Maroon)
                            }
                        }
                        Spacer(Modifier.height(4.dp))
                        me.plans.forEach { plan ->
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(plan.name, fontSize = 14.5.sp, fontWeight = FontWeight.Bold, color = Color(0xFF24152A))
                                    Text(
                                        "${formatTaka(plan.pricePoisha)} / ${plan.durationDays} days · earns ${loyaltyMultiplierLabel(plan.earnMultiplierX100)} points",
                                        fontSize = 12.5.sp,
                                        color = Color(0xFF756B78),
                                    )
                                }
                                if (me.subscription != null) {
                                    Text(
                                        if (me.subscription.planId == plan.id) "Current plan" else "Plan already active",
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = Color(0xFF756B78),
                                    )
                                } else {
                                    TextButton(enabled = !loyaltyBusy, onClick = { subscribe(plan.id, plan.name) }) {
                                        Text("Subscribe", fontWeight = FontWeight.Bold, color = Maroon)
                                    }
                                }
                            }
                        }
                        // Recent ledger activity (server history) + route to
                        // the full rewards screen (Test 23).
                        if (me.history.isNotEmpty()) {
                            Spacer(Modifier.height(8.dp))
                            Text(
                                "Recent points activity",
                                fontSize = 13.5.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color(0xFF24152A),
                            )
                            Spacer(Modifier.height(4.dp))
                            me.history.take(3).forEach { entry ->
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        loyaltyHistoryLabel(entry.kind),
                                        fontSize = 12.5.sp,
                                        color = Color(0xFF756B78),
                                        modifier = Modifier.weight(1f),
                                    )
                                    Text(
                                        loyaltyHistoryPointsText(entry.points),
                                        fontSize = 12.5.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = if (entry.points >= 0) Color(0xFF15803D) else Color(0xFF780020),
                                    )
                                }
                            }
                        }
                        if (onOpenLoyalty != null) {
                            TextButton(onClick = onOpenLoyalty) {
                                Text("View all rewards & history →", fontWeight = FontWeight.Bold, color = Maroon)
                            }
                        }
                    }
                }
                Spacer(Modifier.height(16.dp))
            }
            ErrorText(error)
            when {
                loading && summary == null -> Box(
                    modifier = Modifier.fillMaxWidth().height(240.dp),
                    contentAlignment = Alignment.Center,
                ) { BrandLoader() }

                error != null && summary == null -> Column(
                    modifier = Modifier.fillMaxWidth().padding(top = 40.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text("Couldn't load your wallet", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = Color(0xFF390014))
                    Spacer(Modifier.height(8.dp))
                    TextButton(onClick = { load() }) { Text("Retry", fontWeight = FontWeight.Bold, color = Maroon) }
                }

                transactions.isEmpty() -> Column(
                    modifier = Modifier.fillMaxWidth().padding(top = 48.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Box(
                        modifier = Modifier.size(104.dp).clip(RoundedCornerShape(30.dp)).background(Color(0xFFF8EFD9)),
                        contentAlignment = Alignment.Center,
                    ) {
                        FoodBuzzIcon(FoodBuzzIcons.Wallet, tint = Maroon, size = 52.dp)
                    }
                    Spacer(Modifier.height(14.dp))
                    Text("No wallet activity yet", fontSize = 17.sp, fontWeight = FontWeight.ExtraBold, color = Color(0xFF390014))
                    Spacer(Modifier.height(5.dp))
                    Text(
                        "Refunds and wallet payments will appear here.",
                        fontSize = 13.sp,
                        color = Color(0xFF756B78),
                    )
                }

                else -> LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    item {
                        Text("Transactions", fontSize = 16.5.sp, fontWeight = FontWeight.ExtraBold, color = Color(0xFF24132F))
                        Spacer(Modifier.height(4.dp))
                    }
                    items(transactions, key = { it.id }) { txn ->
                        Card(
                            modifier = Modifier.fillMaxWidth().clickable {
                                scope.launch {
                                    runCatching { detail = ApiClient.fetchWalletTransaction(txn.id) }
                                        .onFailure { e -> if (e is ApiException) error = friendlyError(e.code) }
                                }
                            },
                            shape = RoundedCornerShape(16.dp),
                            colors = CardDefaults.cardColors(containerColor = Color.White),
                            elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
                        ) {
                            Row(modifier = Modifier.padding(13.dp), verticalAlignment = Alignment.CenterVertically) {
                                Box(
                                    modifier = Modifier.size(44.dp).clip(RoundedCornerShape(13.dp)).background(Color(0xFFFFF3D9)),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    FoodBuzzIcon(
                                        if (walletIsCredit(txn)) FoodBuzzIcons.Wallet else FoodBuzzIcons.Receipt,
                                        tint = Maroon,
                                        size = 24.dp,
                                    )
                                }
                                Spacer(Modifier.width(11.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        walletKindLabel(txn.kind),
                                        fontSize = 14.5.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = Color(0xFF24132F),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        listOfNotNull(
                                            txn.orderCode?.let { "#$it" },
                                            walletStatusLabel(txn.status),
                                            formatTime(txn.createdAt),
                                        ).joinToString(" • "),
                                        fontSize = 12.sp,
                                        color = Color(0xFF756B78),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                Text(
                                    walletAmountText(txn),
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    color = if (walletIsCredit(txn)) Color(0xFF15803D) else Color(0xFF24132F),
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    detail?.let { d ->
        AlertDialog(
            onDismissRequest = { detail = null },
            title = { Text(walletKindLabel(d.transaction.kind), fontWeight = FontWeight.ExtraBold, color = Color(0xFF390014)) },
            text = {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    Text(
                        walletAmountText(d.transaction),
                        fontSize = 22.sp,
                        fontWeight = FontWeight.ExtraBold,
                        color = if (walletIsCredit(d.transaction)) Color(0xFF15803D) else Color(0xFF24132F),
                    )
                    Spacer(Modifier.height(8.dp))
                    WalletDetailRow("Status", walletStatusLabel(d.transaction.status))
                    WalletDetailRow("Date", formatTime(d.transaction.createdAt))
                    d.transaction.orderCode?.let { WalletDetailRow("Order", "#$it") }
                    d.refundMethod?.let { WalletDetailRow("Refund via", it.replaceFirstChar { c -> c.uppercase() }) }
                    d.refundAmountPoisha?.let { WalletDetailRow("Refund amount", formatTaka(it)) }
                    d.transaction.reason?.takeIf { it.isNotBlank() }?.let { WalletDetailRow("Note", it) }
                    WalletDetailRow("Balance after", formatTaka(d.transaction.balanceAfterPoisha))
                    if (d.chain.isNotEmpty()) {
                        Spacer(Modifier.height(10.dp))
                        Text("Related entries", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = Color(0xFF24132F))
                        d.chain.filter { it.id != d.transaction.id }.forEach { entry ->
                            Text(
                                "• ${walletKindLabel(entry.kind)} — ${walletAmountText(entry)} (${walletStatusLabel(entry.status)})",
                                fontSize = 13.sp,
                                color = Color(0xFF756B78),
                                modifier = Modifier.padding(top = 3.dp),
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { detail = null }) { Text("Done", fontWeight = FontWeight.Bold, color = Maroon) }
            },
        )
    }
}

@Composable
private fun WalletDetailRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(label, fontSize = 13.5.sp, color = Color(0xFF756B78))
        Text(value, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, color = Color(0xFF24132F))
    }
}

package com.foodbuzz.ui

import androidx.compose.material3.Button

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
    "refund_credit" -> tr(R.string.msg_refund_credited, "Refund credited")
    "reversal" -> tr(R.string.msg_refund_to_wallet, "Refund to wallet")
    "manual_adjustment" -> tr(R.string.msg_wallet_adjustment, "Wallet adjustment")
    "reservation" -> tr(R.string.msg_payment_reserved, "Payment reserved")
    "debit" -> tr(R.string.msg_wallet_payment, "Wallet payment")
    "release" -> tr(R.string.msg_reservation_released, "Reservation released")
    else -> tr(R.string.msg_wallet_transaction, "Wallet transaction")
}

internal fun walletStatusLabel(status: String): String = when (status) {
    "credited" -> tr(R.string.msg_credited, "Credited")
    "spent" -> tr(R.string.msg_spent, "Spent")
    "pending" -> tr(R.string.msg_pending, "Pending")
    "released" -> tr(R.string.msg_released, "Released")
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
fun WalletScreen(
    canFund: Boolean = true,
    onBack: () -> Unit,
    onOpenLoyalty: (() -> Unit)? = null,
    onOpenPro: (() -> Unit)? = null,
) {
    var summary by remember { mutableStateOf<WalletSummary?>(null) }
    var transactions by remember { mutableStateOf<List<WalletTransaction>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var detail by remember { mutableStateOf<WalletTransactionDetail?>(null) }
    var loyalty by remember { mutableStateOf<LoyaltyMe?>(null) }
    var loyaltyBusy by remember { mutableStateOf(false) }
    var loyaltyMsg by remember { mutableStateOf<String?>(null) }
    // AI1 H5: retain the idempotency key of an ambiguous (possibly
    // committed-but-response-lost) redeem until success is confirmed, so a
    // retry is the SAME server intent instead of a fresh redemption. Keys
    // are only consumed server-side on success. (Subscription purchase
    // lives solely on the FoodBuzz Pro screen — Test 24 separation.)
    val requests = LocalRequests.current
    var hasOlder by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    fun load() {
        scope.launch {
            loading = true
            error = null
            try {
                summary = ApiClient.fetchWallet()
                transactions = ApiClient.fetchWalletTransactions()
                hasOlder = transactions.size == 50
            } catch (e: ApiException) {
                error = friendlyError(e.code)
            } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
                error = e.message ?: tr(R.string.msg_couldn_t_load_your_wallet, "Couldn't load your wallet")
            } finally {
                loading = false
            }
            // Loyalty is additive: an older backend without it must not break the wallet.
            runCatching { loyalty = ApiClient.fetchLoyaltyMe() }
                .onFailure { e -> if (e is kotlinx.coroutines.CancellationException) throw e }
        }
    }

    fun redeemPoints() {
        val me = loyalty ?: return
        if (loyaltyBusy || me.redeemablePoints <= 0) return
        loyaltyBusy = true
        loyaltyMsg = null
        // Reuse the pending key only for the same points amount (a changed
        // balance is a different intent and gets a fresh key).
        val intent = "redeem:${me.redeemablePoints}"
        scope.launch {
            try {
                val key = requests.begin(intent)
                val result = ApiClient.redeemLoyaltyPoints(me.redeemablePoints, key)
                requests.finish(intent, key)
                loyaltyMsg = tr(R.string.msg_redeemed_1_points_2_added_to_your_wallet, "Redeemed %1\$s points — %2\$s added to your wallet.", result.redeemedPoints, formatTaka(result.creditedPoisha))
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

    LaunchedEffect(LocalInbox.current?.fundingRevision) { load() }

    WalletContent(summary, transactions, loyalty, loading, error, loyaltyBusy, loyaltyMsg,
        onBack, onOpenLoyalty, onOpenPro, ::load, ::redeemPoints, onTransaction = { id ->
            scope.launch {
                try { detail = ApiClient.fetchWalletTransaction(id) }
                catch (e: kotlinx.coroutines.CancellationException) { throw e }
                catch (e: Exception) { error = friendlyNetworkError(e) }
            }
        }, canFund = canFund, onOlder = if (!hasOlder) null else ({
            loading = true
            scope.launch {
                try {
                    val page = ApiClient.fetchWalletTransactions(offset = transactions.size)
                    transactions = (transactions + page).distinctBy { it.id }
                    hasOlder = page.size == 50
                } catch (e: kotlinx.coroutines.CancellationException) { throw e }
                catch (e: Exception) { error = friendlyNetworkError(e) }
                finally { loading = false }
            }
        }))

    detail?.let { d ->
        AlertDialog(
            onDismissRequest = { detail = null },
            title = { Text(walletKindLabel(d.transaction.kind), fontWeight = FontWeight.ExtraBold, color = MaroonDark) },
            text = {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    Text(
                        walletAmountText(d.transaction),
                        fontSize = 22.sp,
                        fontWeight = FontWeight.ExtraBold,
                        color = if (walletIsCredit(d.transaction)) Color(0xFF15803D) else BuzzInk,
                    )
                    Spacer(Modifier.height(8.dp))
                    WalletDetailRow(tr(R.string.msg_status, "Status"), walletStatusLabel(d.transaction.status))
                    WalletDetailRow(tr(R.string.msg_date, "Date"), formatTime(d.transaction.createdAt))
                    d.transaction.orderCode?.let { WalletDetailRow(tr(R.string.msg_order, "Order"), "#$it") }
                    d.refundMethod?.let { WalletDetailRow(tr(R.string.msg_refund_via, "Refund via"), it.replaceFirstChar { c -> c.uppercase() }) }
                    d.refundAmountPoisha?.let { WalletDetailRow(tr(R.string.msg_refund_amount, "Refund amount"), formatTaka(it)) }
                    d.transaction.reason?.takeIf { it.isNotBlank() }?.let { WalletDetailRow(tr(R.string.msg_note, "Note"), it) }
                    WalletDetailRow(tr(R.string.msg_balance_after, "Balance after"), formatTaka(d.transaction.balanceAfterPoisha))
                    if (d.chain.isNotEmpty()) {
                        Spacer(Modifier.height(10.dp))
                        Text(stringResource(R.string.msg_related_entries), fontSize = 13.sp, fontWeight = FontWeight.Bold, color = BuzzInk)
                        d.chain.filter { it.id != d.transaction.id }.forEach { entry ->
                            Text(
                                "• ${walletKindLabel(entry.kind)} — ${walletAmountText(entry)} (${walletStatusLabel(entry.status)})",
                                fontSize = 13.sp,
                                color = BuzzSecondary,
                                modifier = Modifier.padding(top = 3.dp),
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { detail = null }) { Text(stringResource(R.string.msg_done), fontWeight = FontWeight.Bold, color = Maroon) }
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
        Text(label, fontSize = 13.5.sp, color = BuzzSecondary)
        Text(value, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, color = BuzzInk)
    }
}

@Composable
internal fun WalletContent(
    summary: WalletSummary?, transactions: List<WalletTransaction>, loyalty: LoyaltyMe?,
    loading: Boolean, error: String?, loyaltyBusy: Boolean, loyaltyMsg: String?,
    onBack: () -> Unit, onOpenLoyalty: (() -> Unit)?, onOpenPro: (() -> Unit)?,
    load: () -> Unit, redeemPoints: () -> Unit, onTransaction: (String) -> Unit,
    state: androidx.compose.foundation.lazy.LazyListState = androidx.compose.foundation.lazy.rememberLazyListState(),
    canFund: Boolean = true, onOlder: (() -> Unit)? = null,
) {
    val reserved = summary?.reservedPoisha ?: 0
    Column(modifier = Modifier.fillMaxSize().background(CreamBg)) {
        FoodBuzzAppHeader(title = tr(R.string.msg_wallet, "Wallet"), onBack = onBack)
        LazyColumn(state = state, modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(Buzz.gap)) {
            item(key = "wallet-header") {
                Column {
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
                                Text(stringResource(R.string.msg_available_balance), fontSize = 14.sp, color = Color.White.copy(alpha = 0.92f))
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
                                    stringResource(R.string.msg_pending_1, formatTaka(reserved)),
                                    fontSize = 13.sp,
                                    color = Color.White.copy(alpha = 0.85f),
                                )
                            }
                            Spacer(Modifier.height(6.dp))
                            Text(
                                stringResource(R.string.msg_wallet_funds_can_be_spent_inside_foodbuzz_only),
                                fontSize = 12.5.sp,
                                color = Color.White.copy(alpha = 0.8f),
                            )
                        }
                    }
                    Spacer(Modifier.height(16.dp))
                    if (canFund) WalletFunding(onRefresh = { load() })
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
                                    Text(stringResource(R.string.msg_loyalty_points), fontSize = 16.sp, fontWeight = FontWeight.ExtraBold, color = BuzzInk)
                                }
                                Spacer(Modifier.height(8.dp))
                                Text(
                                    stringResource(R.string.msg_1_points_2_in_wallet, me.pointsBalance, formatTaka(me.redeemValuePoisha)),
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = Maroon,
                                )
                                Spacer(Modifier.height(4.dp))
                                me.subscription?.let { sub ->
                                    Text(
                                        stringResource(R.string.msg_active_1_until_2_earns_3_points, sub.planName, formatTime(sub.endsAt), loyaltyMultiplierLabel(sub.earnMultiplierX100)),
                                        fontSize = 13.sp,
                                        color = BuzzSecondary,
                                    )
                                } ?: Text(
                                    stringResource(R.string.msg_no_active_plan_subscribe_to_earn_points_faster_on_ev),
                                    fontSize = 13.sp,
                                    color = BuzzSecondary,
                                )
                                loyaltyMsg?.let { msg ->
                                    Spacer(Modifier.height(6.dp))
                                    Text(msg, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Maroon)
                                }
                                if (me.redeemablePoints > 0) {
                                    TextButton(enabled = !loyaltyBusy, onClick = { redeemPoints() }) {
                                        Text(stringResource(R.string.msg_redeem_1_to_wallet, formatTaka(me.redeemValuePoisha)), fontWeight = FontWeight.Bold, color = Maroon)
                                    }
                                }
                                Spacer(Modifier.height(4.dp))
                                // Subscription purchase lives only on FoodBuzz Pro
                                // (Test 24 separation) — Wallet links there instead
                                // of running a second purchase mechanism.
                                if (onOpenPro != null) {
                                    TextButton(onClick = onOpenPro) {
                                        Text(stringResource(R.string.msg_foodbuzz_pro_plans), fontWeight = FontWeight.Bold, color = Maroon)
                                    }
                                }
                                // Recent ledger activity (server history) + route to
                                // the full rewards screen (Test 23).
                                if (me.history.isNotEmpty()) {
                                    Spacer(Modifier.height(8.dp))
                                    Text(
                                        stringResource(R.string.msg_recent_points_activity),
                                        fontSize = 13.5.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = BuzzInk,
                                    )
                                    Spacer(Modifier.height(4.dp))
                                    me.history.take(3).forEach { entry ->
                                        Row(
                                            modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Text(
                                                if (entry.reason == "Birthday reward") "Birthday reward" else loyaltyHistoryLabel(entry.kind),
                                                fontSize = 12.5.sp,
                                                color = BuzzSecondary,
                                                modifier = Modifier.weight(1f),
                                            )
                                            Text(
                                                loyaltyHistoryPointsText(entry.points),
                                                fontSize = 12.5.sp,
                                                fontWeight = FontWeight.Bold,
                                                color = if (entry.points >= 0) Color(0xFF15803D) else Maroon,
                                            )
                                        }
                                    }
                                }
                                if (onOpenLoyalty != null) {
                                    TextButton(onClick = onOpenLoyalty) {
                                        Text(stringResource(R.string.msg_view_all_rewards_history), fontWeight = FontWeight.Bold, color = Maroon)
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
                            Text(stringResource(R.string.msg_couldn_t_load_your_wallet), fontSize = 16.sp, fontWeight = FontWeight.Bold, color = MaroonDark)
                            Spacer(Modifier.height(8.dp))
                            TextButton(onClick = { load() }) { Text(stringResource(R.string.retry), fontWeight = FontWeight.Bold, color = Maroon) }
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
                            Text(stringResource(R.string.msg_no_wallet_activity_yet), fontSize = 17.sp, fontWeight = FontWeight.ExtraBold, color = MaroonDark)
                            Spacer(Modifier.height(5.dp))
                            Text(
                                stringResource(R.string.msg_refunds_and_wallet_payments_will_appear_here),
                                fontSize = 13.sp,
                                color = BuzzSecondary,
                            )
                        }

                        else -> Unit
                    }
                }
            }
            if (transactions.isNotEmpty()) {
                item {
                    Text(stringResource(R.string.msg_transactions), fontSize = 16.5.sp, fontWeight = FontWeight.ExtraBold, color = BuzzInk)
                    Spacer(Modifier.height(4.dp))
                }
                items(transactions, key = { it.id }) { txn ->
                    Card(
                        modifier = Modifier.fillMaxWidth().clickable {
                            onTransaction(txn.id)
                        },
                        shape = RoundedCornerShape(16.dp),
                        colors = CardDefaults.cardColors(containerColor = Color.White),
                        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
                    ) {
                        Row(modifier = Modifier.padding(13.dp), verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                modifier = Modifier.size(44.dp).clip(RoundedCornerShape(13.dp)).background(Buzz.warm),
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
                                    if (txn.reason?.startsWith("Add funds: ") == true) txn.reason.substringBefore(" ·") else walletKindLabel(txn.kind),
                                    fontSize = 14.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = BuzzInk,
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
                                    color = BuzzSecondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Text(
                                walletAmountText(txn),
                                fontSize = 15.sp,
                                fontWeight = FontWeight.ExtraBold,
                                color = if (walletIsCredit(txn)) Color(0xFF15803D) else BuzzInk,
                            )
                        }
                    }
                }
            }
            if (onOlder != null) item {
                Button(onClick = onOlder, enabled = !loading) { Text(stringResource(R.string.msg_load_older_transactions)) }
            }
        }
    }
}

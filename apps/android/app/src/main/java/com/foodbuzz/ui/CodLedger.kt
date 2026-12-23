package com.foodbuzz.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.foodbuzz.R
import com.foodbuzz.data.ApiClient
import com.foodbuzz.data.ApiException
import com.foodbuzz.data.CodAccount
import com.foodbuzz.data.CodReceipt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

internal fun depositPoisha(text: String): Int? {
    val value = text.trim().map { it.digitToIntOrNull()?.digitToChar() ?: it }.joinToString("")
    if (!Regex("""\d{1,7}(\.\d{1,2})?""").matches(value)) return null
    return value.toBigDecimal().movePointRight(2).intValueExact().takeIf { it in 1..100_000_000 }
}

@Composable
internal fun OnlineDuration(minutes: Int) {
    Text(stringResource(R.string.cod_online, minutes / 60, minutes % 60))
}

@Composable
internal fun AdminLedger(refresh: Int) {
    var revision by remember { mutableIntStateOf(0) }
    var queue by remember { mutableStateOf<org.json.JSONObject?>(null) }
    var accounts by remember { mutableStateOf(emptyList<CodAccount>()) }
    var failed by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(true) }
    var section by rememberSaveable { mutableIntStateOf(0) }
    var riderId by rememberSaveable { mutableStateOf<String?>(null) }
    var choosing by remember { mutableStateOf(false) }
    LaunchedEffect(revision, refresh) {
        loading = true
        failed = false
        try {
            val data = ApiClient.transferQueue()
            accounts = data.optJSONArray("accounts")?.let(ApiClient::codAccounts)
                ?: ApiClient.fetchAdminGrowth(1).codAccounts
            queue = data
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { failed = true }
        finally { loading = false }
    }
    val rider = accounts.firstOrNull { it.id == riderId }
    BuzzCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                Text(stringResource(R.string.net_statement), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                TextButton(enabled = !loading, onClick = { revision++ }) { Text(stringResource(R.string.net_refresh)) }
            }
            if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (failed) { BuzzNotice(stringResource(R.string.cod_retry)); return@Column }
            val current = queue ?: return@Column
            FinanceAmount(R.string.finance_due_riders, accounts.sumOf { it.outstanding.toLong() })
            FinanceAmount(R.string.finance_pay_riders, accounts.sumOf { it.credit.toLong() })
            Text(stringResource(R.string.cod_prior), style = MaterialTheme.typography.bodySmall)
            FinanceTabs(section, current.rows("pending").size) { section = it }
            if (section == 0) {
                SettlementReview(current) { revision++ }
                return@Column
            }
            OutlinedButton(onClick = { choosing = true }, enabled = accounts.isNotEmpty(), modifier = Modifier.fillMaxWidth()) {
                Text(rider?.let { "${it.name.orEmpty()} · #${it.id.takeLast(6)}" }
                    ?: stringResource(if (accounts.isEmpty()) R.string.cod_empty else R.string.cod_choose))
            }
            if (rider != null) key(rider.id) {
                StatementPanel(rider.id, rider to (revision to refresh))
                ReceiptPanel(rider) { revision++ }
            }
        }
    }
    if (choosing) AlertDialog(
        onDismissRequest = { choosing = false },
        title = { Text(stringResource(R.string.cod_choose)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                accounts.forEach { account ->
                    TextButton(onClick = { riderId = account.id; choosing = false }) {
                        Text("${account.name.orEmpty()} · #${account.id.takeLast(6)}\n" +
                            if (account.credit > 0) stringResource(R.string.net_credit, formatTaka(account.credit))
                            else stringResource(R.string.cod_balance, formatTaka(account.outstanding)))
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { choosing = false }) { Text(stringResource(R.string.msg_cancel)) } },
    )
}

@Composable
internal fun ReceiptPanel(account: CodAccount? = null, refresh: () -> Unit = {}) {
    val scope = rememberCoroutineScope()
    var open by rememberSaveable { mutableStateOf(account != null) }
    var revision by remember { mutableIntStateOf(0) }
    var receipts by remember { mutableStateOf<List<CodReceipt>?>(null) }
    var failed by remember { mutableStateOf(false) }
    var amount by rememberSaveable { mutableStateOf("") }
    var receipt by rememberSaveable { mutableStateOf("") }
    var confirm by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var result by remember { mutableIntStateOf(0) }
    if (account == null) TextButton(onClick = { open = !open }) {
        Text(stringResource(if (open) R.string.cod_hide else R.string.cod_history))
    }
    if (!open) return
    LaunchedEffect(account?.id, account?.deposited, revision) {
        failed = false
        receipts = null
        try {
            receipts = ApiClient.codReceipts(account?.id)
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { failed = true }
    }
    if (result != 0) Text(stringResource(result))
    if (failed) {
        TextButton(onClick = { revision++ }) { Text(stringResource(R.string.cod_retry)) }
        return
    }
    val rows = receipts ?: run { LinearProgressIndicator(); return }
    if (account != null && (account.outstanding > 0 || account.credit > 0)) key(account.credit > 0) {
        val payout = account.credit > 0
        val action = if (payout) R.string.net_payout else R.string.cod_record
        val poisha = depositPoisha(amount)
        val valid = poisha != null && poisha <= maxOf(account.credit, account.outstanding) && Regex("[A-Z0-9][A-Z0-9/-]{2,63}").matches(receipt)
        OutlinedTextField(amount, { amount = it }, enabled = !busy, singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            label = { Text(stringResource(if (payout) R.string.net_paid_amount else R.string.cod_amount)) })
        OutlinedTextField(receipt, { receipt = it.trim().uppercase() }, enabled = !busy, singleLine = true,
            label = { Text(stringResource(R.string.cod_number)) },
            supportingText = { Text(stringResource(R.string.cod_hint)) })
        Button(onClick = { confirm = true }, enabled = valid && !busy) { Text(stringResource(action)) }
        if (confirm && valid && poisha != null) AlertDialog(
            onDismissRequest = { confirm = false },
            title = { Text(stringResource(if (payout) R.string.net_confirm_paid else R.string.cod_confirm)) },
            text = { Text("${account.name.orEmpty()} · #${account.id.takeLast(6)}\n${formatTaka(poisha)} · $receipt") },
            dismissButton = { TextButton(onClick = { confirm = false }) { Text(stringResource(R.string.msg_cancel)) } },
            confirmButton = {
                Button(enabled = !busy, onClick = {
                    confirm = false
                    busy = true
                    val reference = receipt
                    scope.launch {
                        try {
                            if (payout) ApiClient.recordRiderPayout(account.id, poisha, reference)
                            else ApiClient.recordCod(account.id, poisha, reference)
                            amount = ""
                            receipt = ""
                            result = R.string.cod_saved
                            refresh()
                        } catch (e: CancellationException) { throw e }
                        catch (e: Exception) {
                            result = when ((e as? ApiException)?.code) {
                                "receipt_already_used" -> R.string.cod_duplicate
                                "exceeds_cod_balance" -> R.string.cod_excess
                                "payout_conflict" -> R.string.finance_payout_conflict
                                else -> if (payout) R.string.net_failed else R.string.cod_uncertain
                            }
                            refresh()
                        } finally {
                            busy = false
                            revision++
                        }
                    }
                }) { Text(stringResource(action)) }
            },
        )
    }
    Text(stringResource(R.string.cod_recent, if (account == null) 50 else 100))
    if (rows.isEmpty()) Text(stringResource(R.string.cod_no_receipts))
    rows.forEach {
        Text("${it.receipt} · ${formatTaka(it.amount)}\n${formatTime(it.createdAt)}", style = MaterialTheme.typography.bodyMedium)
    }
}

internal val cancelOptions = listOf(
    "Changed my mind" to R.string.cod_mind,
    "Wrong items" to R.string.cod_items,
    "Wrong address" to R.string.cod_address,
    "Delivery taking too long" to R.string.cod_delay,
    "Other" to R.string.cod_other,
)

@Composable
internal fun reasonLabel(reason: String): String =
    cancelOptions.firstOrNull { it.first == reason }?.let { stringResource(it.second) } ?: reason

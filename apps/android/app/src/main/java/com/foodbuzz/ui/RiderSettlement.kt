package com.foodbuzz.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.foodbuzz.R
import com.foodbuzz.data.ApiClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.json.JSONObject

@Composable
internal fun StatementPanel(riderId: String?, update: Any) {
    var revision by remember { mutableIntStateOf(0) }
    var data by remember(riderId, update, revision) { mutableStateOf<JSONObject?>(null) }
    var failed by remember { mutableStateOf(false) }
    var show by remember { mutableStateOf(false) }
    LaunchedEffect(riderId, update, revision) {
        failed = false
        try { data = ApiClient.settlement(riderId) }
        catch (e: CancellationException) { throw e }
        catch (_: Exception) { failed = true }
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row {
            Text(stringResource(R.string.net_statement), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            TextButton(onClick = { revision++ }) {
                Text(stringResource(if (failed) R.string.cod_retry else R.string.net_refresh))
            }
        }
        val s = data ?: return@Column
        val balance = s.getInt("balancePoisha")
        val cap = s.getInt("limitPoisha")
        Text(stringResource(R.string.net_summary, formatTaka(s.getInt("collectedPoisha")),
            formatTaka(s.getInt("earnedPoisha")), formatTaka(s.getInt("paidPoisha"))))
        Text(stringResource(R.string.cod_paid_total, formatTaka(s.getInt("depositedPoisha"))))
        Text(stringResource(if (balance < 0) R.string.net_credit else R.string.net_due, formatTaka(kotlin.math.abs(balance))))
        if (cap > 0) {
            Text(stringResource(R.string.net_limit, formatTaka(cap)))
            if (balance >= cap) Text(stringResource(R.string.net_paused))
        }
        val transfers = s.rows("transfers")
        val available = balance - transfers.filter { it.optString("status") == "pending" }.sumOf { it.getInt("amountPoisha") }
        if (riderId == null && available >= 100) TransferForm(s, available) { revision++ }
        transfers.forEach {
            val status = when (it.getString("status")) {
                "approved" -> R.string.net_approved
                "rejected" -> R.string.net_rejected
                else -> R.string.net_pending
            }
            Text("${it.getString("reference")} · ${formatTaka(it.getInt("amountPoisha"))} · ${stringResource(status)}")
            if (!it.isNull("reason")) Text(it.getString("reason"))
        }
        TextButton(onClick = { show = !show }) { Text(stringResource(if (show) R.string.cod_hide else R.string.net_entries)) }
        if (show) s.rows("entries").forEach {
            val amount = it.getInt("amountPoisha")
            val label = when (it.getString("kind")) {
                "deposit" -> R.string.net_deposit
                "fee" -> R.string.net_fee
                "payout" -> R.string.net_payment
                else -> R.string.msg_cod_collected
            }
            Text("${stringResource(label)} · ${if (amount < 0) "−" else "+"}${formatTaka(kotlin.math.abs(amount))}\n" +
                "${it.getString("reference")} · ${formatTime(it.getLong("createdAt"))}", style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
internal fun TransferForm(data: JSONObject, available: Int, refresh: () -> Unit) {
    val options = listOf("bkash", "nagad").filter { !data.isNull(it) && data.optString(it).isNotBlank() }
    if (options.isEmpty()) { Text(stringResource(R.string.net_offline)); return }
    var method by remember { mutableStateOf(options.first()) }
    var sender by remember { mutableStateOf("") }
    var transaction by remember { mutableStateOf("") }
    var amount by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val destination = data.getString(method)
    val value = depositPoisha(amount)
    Text(stringResource(R.string.net_instructions, formatTaka(minOf(available, 5000000))))
    Row {
        options.forEach { choice ->
            TextButton(enabled = !busy, onClick = { method = choice }) {
                Text((if (choice == method) "✓ " else "") + if (choice == "bkash") "bKash" else "Nagad")
            }
        }
    }
    Text(stringResource(R.string.net_destination, destination))
    OutlinedTextField(amount, { amount = it }, enabled = !busy, singleLine = true,
        label = { Text(stringResource(R.string.net_sent)) }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
    OutlinedTextField(sender, { sender = it.trim().map { c -> c.digitToIntOrNull()?.digitToChar() ?: c }.joinToString("") },
        enabled = !busy, singleLine = true, label = { Text(stringResource(R.string.net_sender)) },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone))
    OutlinedTextField(transaction, { transaction = it.trim().uppercase() }, enabled = !busy, singleLine = true,
        label = { Text(stringResource(R.string.net_reference)) })
    if (failed) Text(stringResource(R.string.net_failed))
    Button(enabled = !busy && value != null && value in 100..minOf(available, 5000000) &&
        Regex("01[3-9][0-9]{8}").matches(sender) && Regex("[A-Z0-9]{6,20}").matches(transaction),
        onClick = {
            busy = true
            scope.launch {
                try {
                    ApiClient.submitDeposit(method, sender, destination, requireNotNull(value), transaction)
                    refresh()
                } catch (e: CancellationException) { throw e }
                catch (_: Exception) { failed = true }
                finally { busy = false }
            }
        }) { Text(stringResource(R.string.net_submit)) }
}

@Composable
internal fun SettlementReview(current: JSONObject, refresh: () -> Unit) {
    var message by remember { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    var limit by remember { mutableStateOf("") }
    var confirming by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    fun submit(action: suspend () -> Unit) {
        if (busy) return
        busy = true
        scope.launch {
            try {
                action()
                message = R.string.pw_saved
                refresh()
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { message = financeError(e) }
            finally { busy = false }
        }
    }
    if (message != 0) BuzzNotice(stringResource(message), message == R.string.pw_saved)
    val cap = current.getInt("limitPoisha")
    var editing by remember { mutableStateOf(false) }
    TextButton(onClick = { editing = !editing }) {
        Text(stringResource(if (cap == 0) R.string.net_disabled else R.string.net_limit, formatTaka(cap)) +
            " · " + stringResource(if (editing) R.string.msg_cancel else R.string.msg_change))
    }
    if (editing) {
        OutlinedTextField(limit, { limit = it }, enabled = !busy, singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            label = { Text(stringResource(R.string.net_set_limit)) })
        val newLimit = if (limit.trim() in listOf("0","০")) 0 else depositPoisha(limit)
        TextButton(enabled = !busy && newLimit != null && newLimit != cap, onClick = { confirming = true }) {
            Text(stringResource(R.string.net_save))
        }
        if (confirming && newLimit != null) AlertDialog(
            onDismissRequest = { confirming = false },
            title = { Text(stringResource(R.string.net_confirm_limit, formatTaka(newLimit))) },
            confirmButton = { Button(onClick = {
                confirming = false
                submit { ApiClient.updateCodLimit(current.getInt("version"), newLimit); limit = ""; editing = false }
            }) { Text(stringResource(R.string.net_save)) } },
            dismissButton = { TextButton(onClick = { confirming = false }) { Text(stringResource(R.string.msg_cancel)) } },
        )
    }
    val pending = current.rows("pending")
    Text(stringResource(R.string.net_queue, pending.size))
    pending.forEach { row -> key(row.getString("id")) {
        var evidence by remember { mutableStateOf("") }
        var reject by remember { mutableStateOf(false) }
        HorizontalDivider()
        Text("${row.text("name")} · #${row.getString("riderId").takeLast(6)}", style = MaterialTheme.typography.titleMedium)
        Text("${formatTaka(row.getInt("amountPoisha"))}\n" +
            "${row.getString("method")} · ${row.getString("sender")} → ${row.getString("destination")}\n" +
            "${row.getString("reference")} · ${formatTime(row.getLong("createdAt"))}")
        val mismatch = !reject && evidence.isNotBlank() && evidence.trim().uppercase() != row.getString("reference")
        OutlinedTextField(evidence, { evidence = it }, enabled = !busy, isError = mismatch,
            modifier = Modifier.fillMaxWidth().bringFocusedIntoView(),
            label = { Text(stringResource(if (reject) R.string.net_reason else R.string.net_verify)) },
            supportingText = { if (mismatch) Text(stringResource(R.string.finance_mismatch)) })
        Row {
            Button(enabled = !busy && evidence.isNotBlank() && !mismatch,
                onClick = { submit { ApiClient.reviewDeposit(row.getString("id"), !reject, evidence.trim()) } }) {
                Text(stringResource(if (reject) R.string.net_reject else R.string.net_approve))
            }
            TextButton(enabled = !busy, onClick = { reject = !reject; evidence = "" }) {
                Text(stringResource(if (reject) R.string.msg_cancel else R.string.net_reject))
            }
        }
    } }
}

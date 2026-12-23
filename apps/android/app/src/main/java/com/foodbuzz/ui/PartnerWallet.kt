package com.foodbuzz.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.foodbuzz.R
import com.foodbuzz.data.ApiClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.util.UUID

@Composable
internal fun PartnerWalletPanel(admin: Boolean) {
    var open by rememberSaveable { mutableStateOf(false) }
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    var choosing by remember { mutableStateOf(false) }
    var revision by remember { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableIntStateOf(0) }
    var summary by remember(revision, open) { mutableStateOf<JSONObject?>(null) }
    var page by remember(revision, open, selected) { mutableIntStateOf(0) }
    var statement by remember(revision, open, selected, page) { mutableStateOf<JSONObject?>(null) }
    val scope = rememberCoroutineScope()
    fun submit(action: suspend () -> Unit) {
        if (busy) return
        busy = true
        scope.launch {
            try {
                action()
                message = R.string.pw_saved
                revision++
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { message = R.string.net_failed }
            finally { busy = false }
        }
    }
    LaunchedEffect(revision, selected, open, page) {
        if (!open) return@LaunchedEffect
        try {
            if (admin && summary == null) summary = ApiClient.partnerWallet(true)
            if (!admin || selected != null) statement = ApiClient.partnerWallet(admin, selected, page)
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { message = R.string.cod_retry }
    }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth()) {
                OutlinedButton(enabled = !busy, onClick = { open = !open; message = 0 }) {
                    Text(stringResource(R.string.pw_title) + if (open) " −" else " +")
                }
                if (open) TextButton(enabled = !busy, onClick = { revision++; message = 0 }) {
                    Text(stringResource(R.string.net_refresh))
                }
            }
            if (!open) return@Column
            Text(stringResource(R.string.pw_schedule), style = MaterialTheme.typography.bodySmall)
            if (message != 0) Text(stringResource(message))
            if (admin) summary?.let { data ->
                val stores = data.rows("accounts")
                val commission = stores.sumOf { it.getInt("commission") }
                val outstanding = stores.sumOf { maxOf(0, -it.getInt("balance")) }
                Text(stringResource(R.string.pw_totals, formatTaka(commission), formatTaka(commission-outstanding), formatTaka(outstanding)))
                OutlinedButton(enabled = !busy, onClick = { choosing = true }) { Text(stringResource(R.string.pw_select)) }
                if (choosing) AlertDialog(
                    onDismissRequest = { choosing = false },
                    text = {
                        Column(Modifier.verticalScroll(rememberScrollState())) {
                            stores.forEach { store ->
                                TextButton(onClick = { selected = store.getString("id"); choosing = false; message = 0 }) {
                                    Text("${store.text("name")} · ${store.text("id")}")
                                }
                            }
                        }
                    },
                    confirmButton = { TextButton(onClick = { choosing = false }) { Text(stringResource(R.string.msg_cancel)) } },
                )
                data.rows("requests").forEach { row -> key(row.getString("id")) {
                    WalletReview(row, busy, ::submit)
                } }
            }
            if (page > 0 || statement?.optBoolean("more") == true) Row {
                TextButton(enabled = page > 0 && !busy, onClick = { page-- }) { Text(stringResource(R.string.previous)) }
                Text("${page + 1}")
                TextButton(enabled = statement?.optBoolean("more") == true && !busy, onClick = { page++ }) { Text(stringResource(R.string.next)) }
            }
            val data = statement ?: return@Column
            val a = data.getJSONObject("account")
            val balance = a.getInt("balance")
            val available = maxOf(0, balance - a.getInt("reserved"))
            val due = maxOf(0, -balance - a.getInt("pending"))
            Text("${a.text("name")} · ${a.getDouble("rate")}% ${stringResource(R.string.msg_commission)}",
                style = MaterialTheme.typography.titleMedium)
            listOf(
                R.string.msg_total_sales to "sales", R.string.msg_commission to "commission",
                R.string.msg_earnings to "earnings", R.string.pw_cash to "collected",
                R.string.pw_payments to "payments", R.string.pw_withdrawn to "withdrawals",
                R.string.pw_reserved to "reserved", R.string.net_pending to "pending",
            ).forEach { (label, field) -> Text("${stringResource(label)} · ${formatTaka(a.getInt(field))}") }
            Text(stringResource(R.string.pw_available, formatTaka(available), formatTaka(maxOf(0,-balance))))
            val cap = a.getInt("cap")
            if (cap > 0 && -balance >= cap) Text(stringResource(R.string.pw_paused))
            if (admin) WalletTerms(a, busy, ::submit)
            else if (due > 0 || available >= 50000) WalletRequest(data, due, available, busy, ::submit)
            WalletHistory(data)
        }
    }
}

private typealias SubmitWallet = (suspend () -> Unit) -> Unit

@Composable
private fun WalletReview(row: JSONObject, busy: Boolean, submit: SubmitWallet) {
    var reject by remember { mutableStateOf(false) }
    var evidence by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf(false) }
    val payment = row.text("kind") == "payment"
    val eligible = row.optInt("eligible",1) == 1
    if (!eligible) Text(stringResource(R.string.pw_hold))
    val info = "${row.text("name")} · ${row.text("storeId")}\n${row.text("method")} · ${formatTaka(row.getInt("amount"))}\n" +
        "${row.text("account")} · ${row.text("reference")}\n${formatTime(row.getLong("dueAt"))}"
    Text(stringResource(if (payment) R.string.pw_received else R.string.pw_paid))
    Text(info)
    OutlinedTextField(evidence, { evidence = it }, enabled = !busy,
        label = { Text(stringResource(if (reject) R.string.net_reason else R.string.pw_evidence)) })
    Row {
        Button(enabled = !busy && evidence.isNotBlank() && (reject || eligible), onClick = { confirm = true }) {
            Text(stringResource(if (reject) R.string.net_reject else R.string.pw_confirm))
        }
        TextButton(enabled = !busy, onClick = { reject = !reject; evidence = "" }) {
            Text(stringResource(if (reject) R.string.msg_cancel else R.string.net_reject))
        }
    }
    if (confirm) AlertDialog(
        onDismissRequest = { confirm = false },
        title = { Text(stringResource(if (reject) R.string.net_reject else if (payment) R.string.pw_received else R.string.pw_paid)) },
        text = { Text("$info\n$evidence") },
        confirmButton = { Button(onClick = {
            confirm = false
            submit { ApiClient.reviewPartnerRequest(row.getString("id"), !reject, evidence.trim()) }
        }) { Text(stringResource(R.string.pw_confirm)) } },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text(stringResource(R.string.msg_cancel)) } },
    )
}

@Composable
private fun WalletTerms(a: JSONObject, busy: Boolean, submit: SubmitWallet) {
    var rate by remember(a) { mutableStateOf(a.getDouble("rate").toString()) }
    var cap by remember(a) { mutableStateOf(a.getInt("cap").toBigDecimal().movePointLeft(2).toPlainString()) }
    OutlinedTextField(rate, { rate = it }, enabled = !busy, label = { Text(stringResource(R.string.msg_commission)+" %") })
    OutlinedTextField(cap, { cap = it }, enabled = !busy, label = { Text(stringResource(R.string.pw_limit)) })
    val limit = if (cap.matches(Regex("0(\\.0{1,2})?"))) 0 else depositPoisha(cap)
    val percent = rate.toDoubleOrNull()
    Button(enabled = !busy && limit != null && percent != null && percent in 0.0..50.0, onClick = {
        val body = JSONObject().put("cap",limit).put("previous",a.getInt("cap"))
            .put("commissionPercent",percent).put("previousRate",a.getDouble("rate"))
        submit { ApiClient.savePartnerTerms(a.getString("id"), body) }
    }) { Text(stringResource(R.string.pw_terms)) }
}

@Composable
private fun WalletRequest(data: JSONObject, due: Int, available: Int, busy: Boolean, submit: SubmitWallet) {
    val payment = due > 0
    var method by remember { mutableStateOf("cash") }
    var account by remember { mutableStateOf("") }
    var reference by remember { mutableStateOf("") }
    var amount by remember { mutableStateOf("") }
    val mobile = method == "bkash" || method == "nagad"
    val value = depositPoisha(amount)
    val destination = if (payment && mobile) data.text(method,"") else ""
    val requestKey = rememberSaveable(method,account,reference,amount,payment) { UUID.randomUUID().toString() }
    Text(stringResource(if (payment) R.string.pw_report else R.string.pw_withdraw))
    listOf("cash" to stringResource(R.string.pw_physical),"bkash" to "bKash","nagad" to "Nagad","bank" to stringResource(R.string.pw_bank)).chunked(2).forEach { pair ->
        Row { pair.forEach { (id, label) ->
            TextButton(enabled = !busy, onClick = { method = id; account = ""; reference = "" }) {
                Text((if (method == id) "✓ " else "") + label)
            }
        } }
    }
    if (payment && mobile) Text(if (destination.isBlank()) stringResource(R.string.net_offline) else stringResource(R.string.net_destination,destination))
    if (payment && method == "bank") Text(stringResource(R.string.pw_bank_check))
    OutlinedTextField(amount,{ amount = it }, enabled = !busy, label = { Text(stringResource(R.string.pw_amount)) })
    if (method != "cash") OutlinedTextField(account,{ account = it }, enabled = !busy,
        label = { Text(stringResource(if (payment) R.string.pw_sender else R.string.pw_recipient)) })
    if (payment && method != "cash") OutlinedTextField(reference,{ reference = it }, enabled = !busy, label = { Text(stringResource(R.string.net_reference)) })
    val valid = value != null && (if (payment) value <= due else value in 50000..available) &&
        (!mobile || (Regex("01[3-9][0-9]{8}").matches(account.trim()) && (!payment || destination.isNotBlank()))) &&
        (method != "bank" || account.trim().length in 5..120) && (!payment || method=="cash" || reference.trim().length in 6..64)
    Button(enabled = valid && !busy, onClick = {
        val body = JSONObject().put("kind",if (payment) "payment" else "withdrawal").put("method",method)
            .put("amount",value).put("account",account).put("reference",reference).put("destination",destination).put("requestKey",requestKey)
        submit { ApiClient.partnerWalletRequest(body) }
    }) { Text(stringResource(R.string.net_submit)) }
}

@Composable
private fun WalletHistory(data: JSONObject) {
    val entries = data.rows("entries")
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var csv by remember { mutableStateOf("") }
    var failed by remember { mutableStateOf(false) }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        if (uri != null) scope.launch {
            failed = withContext(Dispatchers.IO) {
                runCatching { requireNotNull(context.contentResolver.openOutputStream(uri)).bufferedWriter().use { it.write(csv) } }.isFailure
            }
        }
    }
    var expanded by remember { mutableStateOf(false) }
    data.rows("requests").forEach { row ->
        val status = when(row.text("status")) {
            "approved" -> R.string.net_approved
            "rejected" -> R.string.net_rejected
            else -> R.string.net_pending
        }
        Text("${stringResource(status)} · ${formatTaka(row.getInt("amount"))} · ${row.text("method")}\n" +
            "${row.text("reference")} · ${formatTime(row.getLong("createdAt"))} ${row.text("reason","")}")
    }
    TextButton(enabled = entries.isNotEmpty(), onClick = {
        csv = "UTC,Type,Reference,Subtotal poisha,Commission,Discount,Delivery,Collected,Change\n" +
            entries.joinToString("\n") { row ->
                val reference = row.text("reference").replace("\"","\"\"")
                "${java.time.Instant.ofEpochMilli(row.getLong("createdAt"))},${row.text("kind")},\"'$reference\"," +
                    listOf("subtotal","commission","discount","delivery","collected","change").joinToString(",") { row.getLong(it).toString() }
            }
        export.launch("FoodBuzz-partner-${data.optInt("page")+1}.csv")
    }) { Text(stringResource(R.string.pw_csv)) }
    if (failed) Text(stringResource(R.string.cod_retry))
    TextButton(onClick = { expanded = !expanded }) { Text(stringResource(R.string.net_entries)) }
    if (expanded) entries.forEach { row ->
        val change = row.getInt("change")
        Text("${row.text("reference")} · ${formatTime(row.getLong("createdAt"))}\n" +
            "${if (change < 0) "−" else "+"}${formatTaka(kotlin.math.abs(change))} · ${stringResource(R.string.msg_commission)} ${formatTaka(row.getInt("commission"))}")
    }
}

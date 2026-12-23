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
import androidx.compose.ui.text.font.FontWeight
import com.foodbuzz.data.ApiException
import com.foodbuzz.R
import com.foodbuzz.data.ApiClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.util.UUID

@Composable
internal fun FinanceTabs(section: Int, count: Int, select: (Int) -> Unit) {
    SegmentedPills(listOf(stringResource(R.string.finance_reviews, count), stringResource(R.string.finance_accounts)), section, select)
}

@Composable
internal fun FinanceAmount(label: Int, amount: Number) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(stringResource(label), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = BuzzSecondary)
        Text(formatTaka(amount.toLong()), fontWeight = FontWeight.Bold, color = Maroon)
    }
}

internal fun financeError(e: Exception) = when ((e as? ApiException)?.code) {
    "self_review_forbidden" -> R.string.finance_self
    "reference_conflict", "balance_or_reference_conflict", "payout_conflict" -> R.string.finance_payout_conflict
    "reference_mismatch" -> R.string.finance_mismatch
    "review_conflict", "refresh_required", "refresh_policy" -> R.string.finance_changed
    "evidence_required", "verification_required" -> R.string.cod_hint
    "invalid_request" -> R.string.finance_invalid
    "payment_unavailable" -> R.string.net_offline
    else -> R.string.net_failed
}

@Composable
private fun methodLabel(method: String) = when (method) {
    "cash" -> stringResource(R.string.pw_physical)
    "bank" -> stringResource(R.string.pw_bank)
    "bkash" -> "bKash"
    "nagad" -> "Nagad"
    else -> method
}

@Composable
internal fun PartnerWalletPanel(admin: Boolean, refresh: Int = 0) {
    var open by rememberSaveable { mutableStateOf(admin) }
    var section by rememberSaveable { mutableIntStateOf(0) }
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    var choosing by remember { mutableStateOf(false) }
    var revision by remember { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableIntStateOf(0) }
    var summary by remember(revision, open, refresh) { mutableStateOf<JSONObject?>(null) }
    var page by remember(revision, open, selected, refresh) { mutableIntStateOf(0) }
    var statement by remember(revision, open, selected, page, refresh) { mutableStateOf<JSONObject?>(null) }
    var loading by remember { mutableStateOf(false) }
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
            catch (e: Exception) { message = financeError(e) }
            finally { busy = false }
        }
    }
    LaunchedEffect(revision, selected, open, page, refresh, section) {
        if (!open) return@LaunchedEffect
        loading = true
        if (message == R.string.cod_retry) message = 0
        try {
            if (admin && summary == null) summary = ApiClient.partnerWallet(true)
            if (!admin || (section == 1 && selected != null && statement == null)) statement = ApiClient.partnerWallet(admin, selected, page)
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { message = R.string.cod_retry }
        finally { loading = false }
    }
    BuzzCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                if (admin) Text(stringResource(R.string.pw_title), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                else OutlinedButton(enabled = !busy, onClick = { open = !open; message = 0 }) {
                    Text(stringResource(R.string.pw_title) + if (open) " −" else " +")
                }
                if (open) TextButton(enabled = !busy, onClick = { revision++; message = 0 }) {
                    Text(stringResource(R.string.net_refresh))
                }
            }
            if (!open) return@Column
            Text(stringResource(R.string.pw_schedule), style = MaterialTheme.typography.bodySmall)
            if (loading || busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (message != 0) BuzzNotice(stringResource(message), message == R.string.pw_saved)
            if (admin) summary?.let { data ->
                val stores = data.rows("accounts")
                val commission = stores.sumOf { it.getLong("commission") }
                val outstanding = stores.sumOf { maxOf(0L, -it.getLong("balance")) }
                FinanceAmount(R.string.msg_commission, commission)
                FinanceAmount(R.string.finance_settled, commission - outstanding)
                FinanceAmount(R.string.finance_due_partners, outstanding)
                FinanceAmount(R.string.finance_pay_partners, stores.sumOf { maxOf(0L, it.getLong("balance")) })
                val requests = data.rows("requests")
                FinanceTabs(section, requests.size) { if (!busy) { section = it; message = 0 } }
                if (section == 0) {
                    if (requests.isEmpty()) Text(stringResource(R.string.finance_empty))
                    requests.forEach { row -> key(row.getString("id")) { WalletReview(row, busy, ::submit) } }
                    return@Column
                }
                OutlinedButton(enabled = !busy, onClick = { choosing = true }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.pw_select)) }
                if (choosing) AlertDialog(
                    onDismissRequest = { choosing = false },
                    text = {
                        Column(Modifier.verticalScroll(rememberScrollState())) {
                            stores.forEach { store ->
                                TextButton(onClick = { selected = store.getString("id"); choosing = false; message = 0 }) {
                                    Text("${store.text("name")} · #${store.text("id").takeLast(6)}")
                                }
                            }
                        }
                    },
                    confirmButton = { TextButton(onClick = { choosing = false }) { Text(stringResource(R.string.msg_cancel)) } },
                )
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
            FinanceAmount(R.string.finance_available, available)
            FinanceAmount(R.string.pw_reserved, a.getInt("reserved"))
            FinanceAmount(R.string.finance_owed, maxOf(0,-balance))
            FinanceAmount(R.string.finance_pending_payment, a.getInt("pending"))
            HorizontalDivider()
            listOf(
                R.string.msg_total_sales to "sales", R.string.msg_commission to "commission",
                R.string.msg_earnings to "earnings", R.string.pw_cash to "collected",
                R.string.pw_payments to "payments", R.string.pw_withdrawn to "withdrawals",
            ).forEach { (label, field) -> FinanceAmount(label, a.getLong(field)) }
            val cap = a.getInt("cap")
            if (cap > 0 && -balance >= cap) Text(stringResource(R.string.pw_paused))
            if (admin) {
                var editing by remember(selected) { mutableStateOf(false) }
                TextButton(onClick = { editing = !editing }) {
                    Text(stringResource(if (editing) R.string.msg_cancel else R.string.finance_terms))
                }
                if (editing) WalletTerms(a, busy, ::submit)
            }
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
    val reference = row.text("reference","")
    val info = listOf(
        "${row.text("name")} · #${row.text("storeId").takeLast(6)}",
        "${methodLabel(row.text("method"))} · ${formatTaka(row.getInt("amount"))}",
        row.text("account",""), reference,
        stringResource(R.string.finance_review_date, formatTime(row.getLong("dueAt")))
    ).filter { it.isNotBlank() }.joinToString("\n")
    HorizontalDivider()
    Text(stringResource(if (payment) R.string.finance_payment else R.string.finance_withdrawal),
        style = MaterialTheme.typography.titleMedium, color = Maroon)
    Text(info)
    if (row.optInt("selfReview") == 1) {
        BuzzNotice(stringResource(R.string.finance_self))
        return
    }
    if (!eligible) BuzzNotice(stringResource(R.string.pw_hold))
    val entered = evidence.trim().uppercase()
    val matches = reference.isEmpty() || entered == reference
    val valid = if (reject) evidence.isNotBlank() else eligible && matches && Regex("[A-Z0-9][A-Z0-9/-]{2,63}").matches(entered)
    if (!reject && eligible) Text(stringResource(if (payment) R.string.pw_received else R.string.pw_paid), fontWeight = FontWeight.Bold)
    if (reject || eligible) OutlinedTextField(evidence, { evidence = it.take(if (reject) 200 else 64) }, enabled = !busy,
        modifier = Modifier.fillMaxWidth().bringFocusedIntoView(),
        label = { Text(stringResource(if (reject) R.string.finance_reason else R.string.pw_evidence)) },
        supportingText = { if (!reject) Text(stringResource(if (entered.isNotEmpty() && !matches) R.string.finance_mismatch else R.string.finance_evidence)) })
    Row {
        Button(enabled = !busy && valid, onClick = { confirm = true }) {
            Text(stringResource(if (reject) R.string.net_reject else R.string.pw_confirm))
        }
        TextButton(enabled = !busy, onClick = { reject = !reject; evidence = "" }) {
            Text(stringResource(if (reject) R.string.msg_cancel else R.string.net_reject))
        }
    }
    if (confirm && valid) AlertDialog(
        onDismissRequest = { confirm = false },
        title = { Text(stringResource(if (reject) R.string.net_reject else if (payment) R.string.pw_received else R.string.pw_paid)) },
        text = { Text("$info\n$evidence") },
        confirmButton = { Button(onClick = {
            confirm = false
            val approve = !reject
            val proof = evidence.trim()
            submit { ApiClient.reviewPartnerRequest(row.getString("id"), approve, proof) }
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
        HorizontalDivider()
        FinanceAmount(if (row.text("kind") == "payment") R.string.finance_payment else R.string.finance_withdrawal, row.getInt("amount"))
        Text("${stringResource(status)} · ${methodLabel(row.text("method"))} · ${formatTime(row.getLong("createdAt"))}")
        if (status == R.string.net_pending) Text(stringResource(R.string.finance_review_date, formatTime(row.getLong("dueAt"))))
        row.text("reference","").takeIf { it.isNotEmpty() }?.let { Text("${stringResource(R.string.pw_evidence)}: $it") }
        row.text("reason","").takeIf { it.isNotEmpty() }?.let { Text(it, color = Buzz.error) }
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

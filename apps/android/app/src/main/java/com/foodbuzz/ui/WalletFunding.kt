package com.foodbuzz.ui

import androidx.compose.ui.res.stringResource
import com.foodbuzz.R
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.foodbuzz.data.ApiClient
import com.foodbuzz.data.ApiException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.json.JSONObject

private val methods get() = mapOf("bkash" to "bKash", "nagad" to tr(R.string.msg_nagad, "Nagad"), "office" to tr(R.string.msg_direct_cash_from_office, "Direct cash from office"))

internal fun String.asciiDigits() = map { if (it in '০'..'৯') '0' + (it - '০') else it }.joinToString("")

internal fun fundingPoisha(input: String): Int? {
    val text = input.asciiDigits()
    if (!Regex("[0-9]{1,5}(\\.[0-9]{1,2})?").matches(text)) return null
    return text.toBigDecimal().movePointRight(2).intValueExact().takeIf { it in 100..5_000_000 }
}

private fun fundingError(e: Exception): String = when ((e as? ApiException)?.code) {
    "funding_conflict" -> tr(R.string.msg_already_submitted_reviewed_or_duplicate_reference_re, "Already submitted, reviewed or duplicate reference. Refresh and check requests.")
    "rate_changed" -> tr(R.string.msg_the_rate_has_changed_refresh_before_editing, "The rate has changed. Refresh before editing.")
    "receipt_required" -> tr(R.string.msg_enter_the_unique_office_receipt_number, "Enter the unique office receipt number.")
    "payment_unavailable" -> tr(R.string.msg_this_payment_method_is_unavailable, "This payment method is unavailable.")
    "invalid_reward_rate" -> tr(R.string.msg_invalid_reward_rate, "Enter a whole number between 0 and 1000.")
    else -> tr(R.string.msg_could_not_confirm_the_request_refresh_and_check_its, "Could not confirm the request. Refresh and check its status before trying again.")
}

private fun JSONObject.requests(): List<JSONObject> {
    val rows = optJSONArray("requests") ?: return emptyList()
    return List(rows.length()) { rows.getJSONObject(it) }
}

private fun JSONObject.summary() = "${methods[getString("method")]} · ${formatTaka(getInt("amountPoisha"))} · ${getString("status").pretty()}"

@Composable
internal fun WalletFunding(onRefresh: () -> Unit) {
    var open by rememberSaveable { mutableStateOf(false) }
    var notice by remember { mutableStateOf("") }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Button(onClick = { open = true }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.msg_add_funds)) }
        Text(stringResource(R.string.msg_bkash_nagad_office_cash), color = BuzzSecondary)
        if (notice.isNotEmpty()) Text(notice, color = Maroon)
        Spacer(Modifier.height(8.dp))
    }
    if (open) FundingSheet(onClose = { open = false; onRefresh() }, onSubmitted = {
        notice = it
        open = false
        onRefresh()
    })
}

@Composable
private fun FundingSheet(onClose: () -> Unit, onSubmitted: (String) -> Unit) {
    var data by remember { mutableStateOf<JSONObject?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    var method by rememberSaveable { mutableStateOf("bkash") }
    var amount by rememberSaveable { mutableStateOf("") }
    var sender by rememberSaveable { mutableStateOf("") }
    var trx by rememberSaveable { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val requests = LocalRequests.current
    var rows by remember { mutableStateOf(emptyList<JSONObject>()) }
    var more by remember { mutableStateOf(false) }
    val office = method == "office"
    val number = data?.takeUnless { it.isNull(method) }?.optString(method)?.takeIf { it.isNotBlank() }
    val poisha = fundingPoisha(amount)
    val valid = office || (number != null && sender.matches(Regex("01[3-9][0-9]{8}")) && trx.matches(Regex("[A-Za-z0-9]{6,20}")))
    LaunchedEffect(reload, LocalInbox.current?.fundingRevision) {
        error = null
        try {
            data = ApiClient.funding()
            rows = data!!.requests()
            more = rows.size == 30
        }
        catch (e: CancellationException) { throw e }
        catch (_: Exception) { error = tr(R.string.msg_can_t_load_payment_options_tap_refresh, "Can't load payment options. Tap Refresh.") }
    }
    fun close() { if (!busy) onClose() }
    BuzzSheet(onDismissRequest = ::close, title = { Text(stringResource(R.string.msg_add_funds)) }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.msg_your_wallet_is_credited_only_after_staff_verify_the))
            methods.forEach { (id, label) ->
                FilterChip(method == id, { method = id; trx = ""; error = null }, { Text(label) }, enabled = !busy)
            }
            if (office) Text(stringResource(R.string.msg_submit_a_request_pay_the_exact_amount_at_the_foodbuz))
            else if (number != null) Text(stringResource(R.string.msg_pay_1_number_2_then_enter_your_payment_details, methods.getValue(method), number), fontWeight = FontWeight.Bold)
            else Text(if (data == null) tr(R.string.msg_checking_payment_number, "Checking payment number…") else tr(R.string.msg_number_unavailable_do_not_send_money, "Number unavailable. Do not send money."), color = Maroon)
            OutlinedTextField(amount, { amount = it.asciiDigits() }, enabled = !busy, singleLine = true, label = { Text(stringResource(R.string.msg_amount_1_50_000)) },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
            if (!office) {
                OutlinedTextField(sender, { sender = it.trim().asciiDigits() }, enabled = !busy, singleLine = true, label = { Text(stringResource(R.string.msg_sender_phone_01xxxxxxxxx)) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone))
                OutlinedTextField(trx, { trx = it.trim() }, enabled = !busy, singleLine = true, label = { Text(stringResource(R.string.msg_trxid_6_20_letters_digits)) })
            }
            error?.let { Text(it, color = Maroon) }
            TextButton({ reload++ }, enabled = !busy) { Text(stringResource(R.string.msg_refresh_requests)) }
            rows.forEach { row ->
                HorizontalDivider()
                Text(row.summary(), fontWeight = FontWeight.Bold)
                Text(stringResource(R.string.msg_1_id_2, formatTime(row.getLong("createdAt")), row.getString("id")))
                if (!row.isNull("reference")) Text(stringResource(R.string.msg_reference_1, row.getString("reference")))
                if (!row.isNull("reason")) Text(stringResource(R.string.msg_reason_1, row.getString("reason")), color = Maroon)
            }
            if (more) TextButton(enabled = !busy, onClick = {
                busy = true
                scope.launch {
                    try {
                        val page = ApiClient.funding(offset = rows.size).requests()
                        more = page.size == 30
                        rows = (rows + page).distinctBy { it.getString("id") }
                    } catch (e: CancellationException) { throw e }
                    catch (e: Exception) { error = friendlyNetworkError(e) }
                    finally { busy = false }
                }
            }) {
                Text(stringResource(R.string.msg_load_older_requests))
            }
        }
    }, dismissButton = { TextButton(::close, enabled = !busy) { Text(stringResource(R.string.msg_close)) } }, confirmButton = {
        Button(enabled = !busy && valid && poisha != null && data != null, onClick = {
            busy = true
            scope.launch {
                try {
                    val intent = if (office) "office:$poisha" else "$method:$poisha:$sender:${trx.uppercase()}"
                    val key = requests.begin(intent)
                    val result = ApiClient.requestFunds(method, poisha!!, sender, trx, key)
                    requests.finish(intent, key)
                    onSubmitted(tr(R.string.msg_request_1_2, "Request %1\$s · %2\$s", result.getString("id"), result.getString("status").pretty()))
                } catch (e: CancellationException) { throw e }
                catch (e: Exception) { error = fundingError(e) }
                finally { busy = false }
            }
        }) { Text(if (busy) tr(R.string.msg_submitting, "Submitting…") else tr(R.string.msg_submit_request, "Submit request")) }
    })
}

@Composable
internal fun FundingAdmin() {
    var open by remember { mutableStateOf(false) }
    var data by remember { mutableStateOf<JSONObject?>(null) }
    var rate by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    var review by remember { mutableStateOf<JSONObject?>(null) }
    var reason by remember { mutableStateOf("") }
    var receipt by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    fun run(action: suspend () -> Unit = {}) {
        if (busy) return
        busy = true
        message = ""
        scope.launch {
            try {
                action()
                // Reload best-effort: a failed refresh must not hide a
                // successful save/review message behind a generic error.
                runCatching { ApiClient.funding(admin = true) }
                    .onSuccess { loaded ->
                        data = loaded
                        rate = loaded.optInt("pointsPer100", rate.toIntOrNull() ?: 100).toString()
                    }
                    .onFailure { if (data == null) message = fundingError(it as? Exception ?: Exception("load_failed")) }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { message = fundingError(e) }
            finally { busy = false }
        }
    }
    LaunchedEffect(open) { if (open && data == null) run() }
    Button({ open = true }) { Text(stringResource(R.string.msg_loyalty_rate_wallet_requests)) }
    if (!open) return
    fun close() { if (!busy) open = false }
    BuzzSheet(onDismissRequest = ::close, title = { Text(stringResource(R.string.msg_loyalty_wallet)) }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(stringResource(R.string.msg_base_points_per_100_delivered_before_membership_mult))
            OutlinedTextField(rate, { rate = it.asciiDigits() }, label = { Text(stringResource(R.string.msg_points_0_1000)) }, singleLine = true, enabled = !busy,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
            Button(enabled = !busy && data != null && rate.toIntOrNull() in 0..1000 && rate != data?.optInt("pointsPer100").toString(),
                onClick = { run { ApiClient.saveDeliveryRate(data!!.getInt("version"), rate.toInt()); message = tr(R.string.msg_rate_saved, "Rate saved") } }) { Text(stringResource(R.string.msg_save_rate)) }
            Text(message, color = Maroon)
            Text(stringResource(R.string.msg_pending_wallet_requests), fontWeight = FontWeight.Bold)
            data?.requests()?.forEach { row ->
                HorizontalDivider()
                Text(row.summary())
                Text("${row.getString("email")} · ${formatTime(row.getLong("createdAt"))}")
                TextButton({ review = row; receipt = ""; reason = "" }, enabled = !busy) { Text(stringResource(R.string.msg_review_1, row.getString("id"))) }
            }
            if (data?.requests()?.isEmpty() == true) Text(stringResource(R.string.msg_no_pending_requests))
        }
    }, dismissButton = { TextButton(::close, enabled = !busy) { Text(stringResource(R.string.msg_close)) } },
        confirmButton = { TextButton({ run() }, enabled = !busy) { Text(stringResource(R.string.msg_refresh_1605)) } })
    review?.let { row ->
        val office = row.getString("method") == "office"
        fun decide(status: String) {
            review = null
            run { ApiClient.reviewFunds(row.getString("id"), status, receipt, reason); message = tr(R.string.msg_request_1, "Request %1\$s", status.pretty()) }
        }
        BuzzDialog(onDismissRequest = { review = null }, title = { Text(stringResource(R.string.msg_verify_payment)) }, text = {
            Column {
                Text(row.getString("email")); Text(row.summary()); Text(row.getString("id"))
                if (office) OutlinedTextField(receipt, { receipt = it.trim() }, label = { Text(stringResource(R.string.msg_paid_office_receipt)) }, singleLine = true)
                else Text(stringResource(R.string.msg_sender_1_trxid_2, row.getString("sender"), row.getString("reference")))
                OutlinedTextField(reason, { reason = it.take(300) }, label = { Text(stringResource(R.string.msg_reason_if_rejecting_visible_to_customer)) })
                Text(stringResource(R.string.msg_confirm_the_amount_and_payer_against_the_actual_stat))
            }
        }, dismissButton = { TextButton({ review = null }) { Text(stringResource(R.string.msg_cancel)) } }, confirmButton = {
            Row {
                TextButton({ decide("rejected") }, enabled = reason.isNotBlank()) { Text(stringResource(R.string.msg_reject)) }
                Button({ decide("approved") }, enabled = !office || receipt.matches(Regex("[A-Za-z0-9-]{4,40}"))) { Text(stringResource(R.string.msg_credit)) }
            }
        })
    }
}

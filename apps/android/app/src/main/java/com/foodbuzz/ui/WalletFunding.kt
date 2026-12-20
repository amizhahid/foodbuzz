package com.foodbuzz.ui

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
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.json.JSONObject

private val methods = mapOf("bkash" to "bKash", "nagad" to "Nagad", "office" to "Direct cash from office")

internal fun fundingPoisha(text: String): Int? {
    if (!Regex("[0-9]{1,5}(\\.[0-9]{1,2})?").matches(text)) return null
    return text.toBigDecimal().movePointRight(2).intValueExact().takeIf { it in 100..5_000_000 }
}

private fun fundingError(e: Exception): String = when ((e as? ApiException)?.code) {
    "funding_conflict" -> "Already submitted, reviewed or duplicate reference. Refresh and check requests."
    "rate_changed" -> "The rate has changed. Refresh before editing."
    "receipt_required" -> "Enter the unique office receipt number."
    "payment_unavailable" -> "This payment method is unavailable."
    else -> "Could not confirm the request. Refresh and check its status before trying again."
}

private fun JSONObject.requests(): List<JSONObject> {
    val rows = optJSONArray("requests") ?: return emptyList()
    return List(rows.length()) { rows.getJSONObject(it) }
}

private fun JSONObject.summary() = "${methods[getString("method")]} · ${formatTaka(getInt("amountPoisha"))} · ${getString("status")}"

@Composable
internal fun WalletFunding(onRefresh: () -> Unit) {
    var open by rememberSaveable { mutableStateOf(false) }
    var notice by remember { mutableStateOf("") }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Button(onClick = { open = true }, modifier = Modifier.fillMaxWidth()) { Text("Add funds") }
        Text("bKash · Nagad · Office cash", color = BuzzSecondary)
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
    val key = rememberSaveable(method, amount, sender, trx) { UUID.randomUUID().toString() }
    val office = method == "office"
    val number = data?.takeUnless { it.isNull(method) }?.optString(method)?.takeIf { it.isNotBlank() }
    val poisha = fundingPoisha(amount)
    val valid = office || (number != null && sender.matches(Regex("01[3-9][0-9]{8}")) && trx.matches(Regex("[A-Za-z0-9]{6,20}")))
    LaunchedEffect(reload) {
        error = null
        try { data = ApiClient.funding() }
        catch (e: CancellationException) { throw e }
        catch (_: Exception) { error = "Can't load payment options. Tap Refresh." }
    }
    fun close() { if (!busy) onClose() }
    BuzzSheet(onDismissRequest = ::close, title = { Text("Add funds") }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Your wallet is credited only after staff verify the payment.")
            methods.forEach { (id, label) ->
                FilterChip(method == id, { method = id; trx = ""; error = null }, { Text(label) }, enabled = !busy)
            }
            if (office) Text("Submit a request. Pay the exact amount at the FoodBuzz office and show your request ID. Keep your receipt.")
            else if (number != null) Text("Pay ${methods[method]} number $number, then enter your payment details.", fontWeight = FontWeight.Bold)
            else Text(if (data == null) "Checking payment number…" else "Number unavailable. Do not send money.", color = Maroon)
            OutlinedTextField(amount, { amount = it }, enabled = !busy, singleLine = true, label = { Text("Amount (৳1–50,000)") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
            if (!office) {
                OutlinedTextField(sender, { sender = it.trim() }, enabled = !busy, singleLine = true, label = { Text("Sender phone (01XXXXXXXXX)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone))
                OutlinedTextField(trx, { trx = it.trim() }, enabled = !busy, singleLine = true, label = { Text("TrxID (6–20 letters/digits)") })
            }
            error?.let { Text(it, color = Maroon) }
            TextButton({ reload++ }, enabled = !busy) { Text("Refresh requests") }
            data?.requests()?.forEach { row ->
                HorizontalDivider()
                Text(row.summary(), fontWeight = FontWeight.Bold)
                Text("${formatTime(row.getLong("createdAt"))} · ID: ${row.getString("id")}")
                if (!row.isNull("reference")) Text("Reference: ${row.getString("reference")}")
            }
        }
    }, dismissButton = { TextButton(::close, enabled = !busy) { Text("Close") } }, confirmButton = {
        Button(enabled = !busy && valid && poisha != null && data != null, onClick = {
            busy = true
            scope.launch {
                try {
                    val result = ApiClient.requestFunds(method, poisha!!, sender, trx, key)
                    onSubmitted("Request ${result.getString("id")} · ${result.getString("status")}")
                } catch (e: CancellationException) { throw e }
                catch (e: Exception) { error = fundingError(e) }
                finally { busy = false }
            }
        }) { Text(if (busy) "Submitting…" else "Submit request") }
    })
}

@Composable
internal fun FundingAdmin() {
    var open by remember { mutableStateOf(false) }
    Button({ open = true }) { Text("Loyalty rate & wallet requests") }
    if (!open) return
    var data by remember { mutableStateOf<JSONObject?>(null) }
    var rate by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    var review by remember { mutableStateOf<JSONObject?>(null) }
    var receipt by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    fun run(action: suspend () -> Unit = {}) {
        if (busy) return
        busy = true
        message = ""
        scope.launch {
            try {
                action()
                data = ApiClient.funding(admin = true)
                rate = data!!.getInt("pointsPer100").toString()
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { message = fundingError(e) }
            finally { busy = false }
        }
    }
    LaunchedEffect(Unit) { run() }
    fun close() { if (!busy) open = false }
    BuzzSheet(onDismissRequest = ::close, title = { Text("Loyalty & wallet") }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Base points per ৳100 delivered, before membership multipliers. 0 pauses earning. 100 points redeem for ৳1. Applies to future deliveries.")
            OutlinedTextField(rate, { rate = it }, label = { Text("Points (0–1000)") }, singleLine = true, enabled = !busy,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
            Button(enabled = !busy && data != null && rate.toIntOrNull() in 0..1000 && rate != data?.optInt("pointsPer100").toString(),
                onClick = { run { ApiClient.saveDeliveryRate(data!!.getInt("version"), rate.toInt()); message = "Rate saved" } }) { Text("Save rate") }
            Text(message, color = Maroon)
            Text("Pending wallet requests", fontWeight = FontWeight.Bold)
            data?.requests()?.forEach { row ->
                HorizontalDivider()
                Text(row.summary())
                Text("${row.getString("email")} · ${formatTime(row.getLong("createdAt"))}")
                TextButton({ review = row; receipt = "" }, enabled = !busy) { Text("Review ${row.getString("id")}") }
            }
            if (data?.requests()?.isEmpty() == true) Text("No pending requests")
        }
    }, dismissButton = { TextButton(::close, enabled = !busy) { Text("Close") } },
        confirmButton = { TextButton({ run() }, enabled = !busy) { Text("Refresh") } })
    review?.let { row ->
        val office = row.getString("method") == "office"
        fun decide(status: String) {
            review = null
            run { ApiClient.reviewFunds(row.getString("id"), status, receipt); message = "Request $status" }
        }
        BuzzDialog(onDismissRequest = { review = null }, title = { Text("Verify payment") }, text = {
            Column {
                Text(row.getString("email")); Text(row.summary()); Text(row.getString("id"))
                if (office) OutlinedTextField(receipt, { receipt = it.trim() }, label = { Text("Paid office receipt #") }, singleLine = true)
                else Text("Sender: ${row.getString("sender")} · TrxID: ${row.getString("reference")}")
                Text("Confirm the amount and payer against the actual statement or cash receipt before crediting.")
            }
        }, dismissButton = { TextButton({ review = null }) { Text("Cancel") } }, confirmButton = {
            Row {
                TextButton({ decide("rejected") }) { Text("Reject") }
                Button({ decide("approved") }, enabled = !office || receipt.matches(Regex("[A-Za-z0-9-]{4,40}"))) { Text("Credit") }
            }
        })
    }
}

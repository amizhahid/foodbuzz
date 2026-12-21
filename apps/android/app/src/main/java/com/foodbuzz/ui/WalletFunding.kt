package com.foodbuzz.ui

import androidx.compose.ui.res.stringResource
import com.foodbuzz.R
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.sp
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
internal fun AddFundsPage(
    currentBalancePoisha: Int?,
    onBack: () -> Unit,
    onSubmitted: () -> Unit,
) {
    var data by remember { mutableStateOf<JSONObject?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    var method by rememberSaveable { mutableStateOf("bkash") }
    var amount by rememberSaveable { mutableStateOf("") }
    var sender by rememberSaveable { mutableStateOf("") }
    var trx by rememberSaveable { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val requests = LocalRequests.current
    var rows by remember { mutableStateOf(emptyList<JSONObject>()) }
    var more by remember { mutableStateOf(false) }
    val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
    val context = androidx.compose.ui.platform.LocalContext.current
    val office = method == "office"
    val number = data?.takeUnless { it.isNull(method) }?.optString(method)?.takeIf { it.isNotBlank() }
    val poisha = fundingPoisha(amount)
    val valid = office || (number != null && sender.matches(Regex("01[3-9][0-9]{8}")) && trx.matches(Regex("[A-Za-z0-9]{6,20}")))
    val pendingTotal = rows.filter { it.optString("status") == "pending" }.sumOf { it.optInt("amountPoisha") }

    LaunchedEffect(reload, LocalInbox.current?.fundingRevision) {
        error = null
        try {
            data = ApiClient.funding()
            rows = data!!.requests()
            more = rows.size == 30
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { error = tr(R.string.msg_can_t_load_payment_options_tap_refresh, "Can't load payment options. Tap Refresh.") }
    }
    androidx.activity.compose.BackHandler(enabled = !busy) { onBack() }

    Column(Modifier.fillMaxSize().background(CreamBg)) {
        FoodBuzzAppHeader(
            title = tr(R.string.msg_add_funds_title, "Add Funds"),
            onBack = { if (!busy) onBack() },
        )
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(0.dp),
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                Column(
                    Modifier.weight(1f).clip(RoundedCornerShape(16.dp)).background(Color.White)
                        .border(1.dp, Buzz.outline, RoundedCornerShape(16.dp)).padding(12.dp),
                ) {
                    Text(tr(R.string.msg_current_balance, "Current balance"), fontSize = 11.sp, fontWeight = FontWeight.Bold, color = BuzzSecondary, letterSpacing = 0.7.sp)
                    Spacer(Modifier.height(3.dp))
                    Text(
                        currentBalancePoisha?.let { formatTaka(it) } ?: "—",
                        fontSize = 16.5.sp, fontWeight = FontWeight.ExtraBold, color = BuzzInk,
                    )
                }
                Column(
                    Modifier.weight(1f).clip(RoundedCornerShape(16.dp)).background(Color.White)
                        .border(1.dp, Buzz.outline, RoundedCornerShape(16.dp)).padding(12.dp),
                ) {
                    Text(tr(R.string.msg_pending_verification, "Pending verification"), fontSize = 11.sp, fontWeight = FontWeight.Bold, color = BuzzSecondary, letterSpacing = 0.7.sp)
                    Spacer(Modifier.height(3.dp))
                    Text(formatTaka(pendingTotal), fontSize = 16.5.sp, fontWeight = FontWeight.ExtraBold, color = Color(0xFF9A5B00))
                }
            }

            notice?.let { msg ->
                Spacer(Modifier.height(12.dp))
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Color(0xFFE3F3E8)).padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    FoodBuzzIcon(FoodBuzzIcons.Check, tint = Buzz.success, size = 20.dp)
                    Spacer(Modifier.width(10.dp))
                    Text(msg, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, color = Buzz.success)
                }
            }
            error?.let { msg ->
                Spacer(Modifier.height(12.dp))
                Text(msg, color = Buzz.error, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)
            }

            Text(
                tr(R.string.msg_payment_method, "Payment method"),
                fontSize = 12.sp, fontWeight = FontWeight.ExtraBold, color = BuzzSecondary,
                letterSpacing = 1.sp,
                modifier = Modifier.padding(top = 18.dp, bottom = 4.dp),
            )
            AddFundsMethodCard(
                id = "bkash", selected = method == "bkash", enabled = !busy && number != null || method == "bkash",
                available = number != null || data == null,
                onClick = { method = "bkash"; trx = ""; error = null; notice = null },
            )
            AddFundsMethodCard(
                id = "nagad", selected = method == "nagad", enabled = !busy && (data?.optString("nagad")?.isNotBlank() == true || method == "nagad"),
                available = data?.optString("nagad")?.isNotBlank() == true || data == null,
                onClick = { method = "nagad"; trx = ""; error = null; notice = null },
            )
            AddFundsMethodCard(
                id = "office", selected = office, enabled = !busy, available = true,
                onClick = { method = "office"; trx = ""; error = null; notice = null },
            )

            Spacer(Modifier.height(12.dp))
            Box(
                Modifier.fillMaxWidth()
                    .clip(RoundedCornerShape(18.dp))
                    .background(Color(0xFFFFFBF5))
                    .border(1.dp, Color(0xFFE9C9A8), RoundedCornerShape(18.dp))
                    .padding(14.dp),
            ) {
                Column {
                    if (office) {
                        Text(
                            tr(
                                R.string.msg_office_cash_hint,
                                "Pay cash at the FoodBuzz office, then submit the amount here. Staff will ask for your receipt number when approving.",
                            ),
                            fontSize = 13.5.sp, lineHeight = 19.sp, color = Color(0xFF5C5560),
                        )
                    } else if (number != null) {
                        Text(
                            tr(R.string.msg_send_money_first, "Send money first"),
                            fontSize = 13.5.sp, fontWeight = FontWeight.ExtraBold, color = Maroon,
                        )
                        Spacer(Modifier.height(6.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                tr(R.string.msg_send_money_step1, "1. Send money to %1\$s number %2\$s.", methods.getValue(method), number),
                                fontSize = 13.5.sp, lineHeight = 19.sp, color = Color(0xFF5C5560),
                                modifier = Modifier.weight(1f),
                            )
                            Spacer(Modifier.width(10.dp))
                            Box(
                                Modifier.clip(RoundedCornerShape(999.dp)).border(1.dp, Maroon, RoundedCornerShape(999.dp))
                                    .clickable {
                                        clipboard.setText(androidx.compose.ui.text.AnnotatedString(number))
                                        android.widget.Toast.makeText(context, tr(R.string.msg_number_copied, "Number copied"), android.widget.Toast.LENGTH_SHORT).show()
                                    }
                                    .padding(horizontal = 12.dp, vertical = 6.dp),
                            ) {
                                Text(tr(R.string.msg_copy, "Copy"), fontSize = 12.5.sp, fontWeight = FontWeight.ExtraBold, color = Maroon)
                            }
                        }
                        Spacer(Modifier.height(4.dp))
                        Text(
                            tr(R.string.msg_send_money_step2, "2. Fill the form below — staff verify the payment before credit."),
                            fontSize = 13.5.sp, lineHeight = 19.sp, color = Color(0xFF5C5560),
                        )
                    } else if (data == null) {
                        Text(
                            tr(R.string.msg_checking_payment_number, "Checking payment number…"),
                            fontSize = 13.5.sp, color = BuzzSecondary,
                        )
                    } else {
                        Text(
                            tr(R.string.msg_number_unavailable_do_not_send_money, "Number unavailable. Do not send money."),
                            fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, color = Buzz.error,
                        )
                    }
                }
            }

            Text(
                tr(R.string.msg_amount_label, "Amount"),
                fontSize = 13.sp, fontWeight = FontWeight.Bold, color = BuzzInk,
                modifier = Modifier.padding(top = 16.dp, bottom = 7.dp),
            )
            OutlinedTextField(
                amount, { amount = it.asciiDigits() }, enabled = !busy, singleLine = true,
                placeholder = { Text(tr(R.string.msg_enter_amount, "Enter amount")) },
                prefix = { Text("৳ ", fontWeight = FontWeight.ExtraBold, color = Maroon) },
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            )
            Row(Modifier.padding(top = 9.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(100, 500, 1000, 5000).forEach { taka ->
                    val selectedChip = poisha == taka * 100
                    Box(
                        Modifier.clip(RoundedCornerShape(999.dp))
                            .background(if (selectedChip) Maroon else Color.White)
                            .border(1.dp, if (selectedChip) Maroon else Buzz.outline, RoundedCornerShape(999.dp))
                            .clickable(enabled = !busy) { amount = taka.toString(); error = null }
                            .padding(horizontal = 14.dp, vertical = 8.dp),
                    ) {
                        Text(
                            formatTaka(taka * 100),
                            fontSize = 13.sp, fontWeight = FontWeight.Bold,
                            color = if (selectedChip) Color.White else Maroon,
                        )
                    }
                }
            }
            Text(
                tr(R.string.msg_amount_helper, "Between ৳1 and ৳50,000"),
                fontSize = 12.sp, color = BuzzSecondary,
                modifier = Modifier.padding(top = 6.dp),
            )

            if (!office) {
                Text(
                    tr(R.string.msg_sender_phone_label, "Sender phone"),
                    fontSize = 13.sp, fontWeight = FontWeight.Bold, color = BuzzInk,
                    modifier = Modifier.padding(top = 16.dp, bottom = 7.dp),
                )
                OutlinedTextField(
                    sender, { sender = it.trim().asciiDigits() }, enabled = !busy, singleLine = true,
                    placeholder = { Text(tr(R.string.msg_sender_phone_01xxxxxxxxx, "01XXXXXXXXX")) },
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                )
                Text(
                    tr(R.string.msg_sender_helper, "The number you sent from (11 digits)"),
                    fontSize = 12.sp, color = BuzzSecondary,
                    modifier = Modifier.padding(top = 6.dp),
                )
                Text(
                    tr(R.string.msg_trxid_label, "TrxID"),
                    fontSize = 13.sp, fontWeight = FontWeight.Bold, color = BuzzInk,
                    modifier = Modifier.padding(top = 16.dp, bottom = 7.dp),
                )
                OutlinedTextField(
                    trx, { trx = it.trim() }, enabled = !busy, singleLine = true,
                    placeholder = { Text("8H2K4M9PXQ") },
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(
                    tr(R.string.msg_trxid_helper, "6–20 letters/digits from your payment app"),
                    fontSize = 12.sp, color = BuzzSecondary,
                    modifier = Modifier.padding(top = 6.dp),
                )
            }

            Row(
                Modifier.fillMaxWidth().padding(top = 18.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    tr(R.string.msg_your_requests, "Your requests"),
                    fontSize = 12.sp, fontWeight = FontWeight.ExtraBold, color = BuzzSecondary,
                    letterSpacing = 1.sp,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = { reload++ }, enabled = !busy) {
                    Text(tr(R.string.msg_refresh_requests, "Refresh"), color = Maroon, fontWeight = FontWeight.Bold)
                }
            }
            if (rows.isEmpty()) {
                Text(
                    tr(R.string.msg_no_requests_yet, "No requests yet."),
                    fontSize = 13.sp, color = BuzzSecondary,
                    modifier = Modifier.padding(vertical = 4.dp),
                )
            } else {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(20.dp),
                    colors = CardDefaults.cardColors(containerColor = Color.White),
                    elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
                ) {
                    Column {
                        rows.forEachIndexed { index, row ->
                            if (index > 0) HorizontalDivider(color = Buzz.outline, modifier = Modifier.padding(horizontal = 16.dp))
                            AddFundsRequestRow(row)
                        }
                    }
                }
            }
            if (more) {
                TextButton(
                    enabled = !busy,
                    modifier = Modifier.align(Alignment.CenterHorizontally),
                    onClick = {
                        busy = true
                        scope.launch {
                            try {
                                val page = ApiClient.funding(offset = rows.size).requests()
                                more = page.size == 30
                                rows = (rows + page).distinctBy { it.getString("id") }
                            } catch (e: CancellationException) { throw e }
                            catch (e: Exception) { error = fundingError(e) }
                            finally { busy = false }
                        }
                    },
                ) {
                    Text(tr(R.string.msg_load_older_requests, "Load older requests"), color = Maroon, fontWeight = FontWeight.Bold)
                }
            }
            Spacer(Modifier.height(12.dp))
        }

        Column(
            Modifier.fillMaxWidth().background(Color.White)
                .padding(horizontal = 16.dp, vertical = 12.dp),
        ) {
            HorizontalDivider(color = Buzz.outline, modifier = Modifier.padding(bottom = 12.dp))
            Button(
                enabled = !busy && valid && poisha != null && data != null,
                onClick = {
                    busy = true
                    scope.launch {
                        try {
                            val intent = if (office) "office:$poisha" else "$method:$poisha:$sender:${trx.uppercase()}"
                            val key = requests.begin(intent)
                            val result = ApiClient.requestFunds(method, poisha!!, sender, trx, key)
                            requests.finish(intent, key)
                            notice = tr(
                                R.string.msg_request_received_for,
                                "Request received: %1\$s — awaiting verification.",
                                formatTaka(poisha),
                            )
                            amount = ""; trx = ""
                            onSubmitted()
                            reload++
                        } catch (e: CancellationException) { throw e }
                        catch (e: Exception) { error = fundingError(e) }
                        finally { busy = false }
                    }
                },
                shape = RoundedCornerShape(999.dp),
                colors = ButtonDefaults.buttonColors(containerColor = Maroon, contentColor = Color.White),
                modifier = Modifier.fillMaxWidth().height(52.dp),
            ) {
                Text(
                    if (busy) tr(R.string.msg_submitting, "Submitting…") else tr(R.string.msg_submit_request, "Submit request"),
                    fontWeight = FontWeight.ExtraBold, fontSize = 15.sp,
                )
            }
            Text(
                tr(R.string.msg_credited_after_verification, "Credited only after staff verification · usually within a few hours"),
                fontSize = 12.sp, color = BuzzSecondary, textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(top = 9.dp),
            )
        }
    }
}

@Composable
private fun AddFundsMethodCard(
    id: String,
    selected: Boolean,
    enabled: Boolean,
    available: Boolean,
    onClick: () -> Unit,
) {
    val (label, subtitle) = when (id) {
        "bkash" -> "bKash" to tr(R.string.msg_bkash_subtitle, "Send money, then submit TrxID")
        "nagad" -> tr(R.string.msg_nagad, "Nagad") to tr(R.string.msg_bkash_subtitle, "Send money, then submit TrxID")
        else -> tr(R.string.msg_direct_cash_from_office, "Direct cash from office") to
            tr(R.string.msg_office_subtitle, "Pay at office, keep the receipt number")
    }
    Row(
        Modifier.fillMaxWidth().padding(top = 9.dp)
            .clip(RoundedCornerShape(18.dp))
            .background(Color.White)
            .border(
                if (selected) 1.5.dp else 1.dp,
                if (selected) Maroon else Buzz.outline,
                RoundedCornerShape(18.dp),
            )
            .clickable(enabled = enabled && available, onClick = onClick)
            .padding(13.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(44.dp).clip(RoundedCornerShape(14.dp))
                .background(
                    when (id) {
                        "bkash" -> Color(0xFFFDE8F1)
                        "nagad" -> Color(0xFFFFF1E0)
                        else -> Color(0xFFE3F3E8)
                    },
                ),
            contentAlignment = Alignment.Center,
        ) {
            if (id == "office") {
                FoodBuzzIcon(FoodBuzzIcons.Cash, tint = Buzz.success, size = 22.dp)
            } else {
                Text(
                    if (id == "bkash") "b" else "N",
                    fontSize = 19.sp, fontWeight = FontWeight.ExtraBold,
                    color = if (id == "bkash") Color(0xFFD81B60) else Color(0xFFEE4023),
                )
            }
        }
        Spacer(Modifier.width(13.dp))
        Column(Modifier.weight(1f)) {
            Text(label, fontSize = 15.5.sp, fontWeight = FontWeight.ExtraBold, color = BuzzInk)
            Text(
                if (available) subtitle else tr(R.string.msg_method_unavailable, "Unavailable right now"),
                fontSize = 12.5.sp, color = BuzzSecondary,
            )
        }
        Box(
            Modifier.size(24.dp).clip(CircleShape)
                .background(if (selected) Maroon else Color.Transparent)
                .border(2.dp, if (selected) Maroon else Color(0xFFD8C9B4), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            if (selected) FoodBuzzIcon(FoodBuzzIcons.Check, tint = Color.White, size = 13.dp)
        }
    }
}

@Composable
private fun AddFundsRequestRow(row: JSONObject) {
    val methodId = row.optString("method")
    val status = row.optString("status")
    val (pillBg, pillFg) = when (status) {
        "approved" -> Color(0xFFE3F3E8) to Buzz.success
        "rejected" -> Buzz.rose to Buzz.error
        else -> Buzz.warm to Color(0xFF9A5B00)
    }
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(40.dp).clip(RoundedCornerShape(12.dp))
                .background(
                    when (methodId) {
                        "bkash" -> Color(0xFFFDE8F1)
                        "nagad" -> Color(0xFFFFF1E0)
                        else -> Color(0xFFE3F3E8)
                    },
                ),
            contentAlignment = Alignment.Center,
        ) {
            if (methodId == "office") {
                FoodBuzzIcon(FoodBuzzIcons.Cash, tint = Buzz.success, size = 20.dp)
            } else {
                Text(
                    if (methodId == "bkash") "b" else "N",
                    fontSize = 17.sp, fontWeight = FontWeight.ExtraBold,
                    color = if (methodId == "bkash") Color(0xFFD81B60) else Color(0xFFEE4023),
                )
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                "${methods[methodId]} • ${formatTaka(row.optInt("amountPoisha"))}",
                fontSize = 14.5.sp, fontWeight = FontWeight.Bold, color = BuzzInk,
            )
            val reference = row.optString("reference").takeIf { it.isNotBlank() && !row.isNull("reference") }
            Text(
                formatTime(row.optLong("createdAt")) + (reference?.let { " • $it" } ?: ""),
                fontSize = 12.5.sp, color = BuzzSecondary,
            )
            if (!row.isNull("reason")) {
                Text(row.optString("reason"), fontSize = 12.5.sp, color = Buzz.error)
            }
        }
        Box(
            Modifier.clip(RoundedCornerShape(999.dp)).background(pillBg).padding(horizontal = 9.dp, vertical = 4.dp),
        ) {
            Text(status.pretty(), fontSize = 11.sp, fontWeight = FontWeight.ExtraBold, color = pillFg)
        }
    }
}

internal enum class AdminPaymentPage(val title: Int, val subtitle: Int, val icon: Int) {
    Loyalty(R.string.admin_loyalty, R.string.admin_loyalty_hint, FoodBuzzIcons.Star),
    Wallet(R.string.admin_wallet, R.string.admin_wallet_hint, FoodBuzzIcons.Wallet),
}

@Composable
internal fun AdminPaymentOptions(open: (AdminPaymentPage) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        AdminPaymentPage.entries.forEach { page ->
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Color.White)
                .clickable { open(page) }.padding(16.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Box(Modifier.size(46.dp).background(CreamBg, CircleShape), contentAlignment = Alignment.Center) {
                    FoodBuzzIcon(page.icon, tint = if (page == AdminPaymentPage.Loyalty) BrandOrange else Maroon)
                }
                Column(Modifier.weight(1f)) {
                    Text(stringResource(page.title), fontSize = 17.sp, fontWeight = FontWeight.Bold, color = BuzzInk)
                    Text(stringResource(page.subtitle), fontSize = 13.sp, color = BuzzSecondary)
                }
                Text("›", color = Maroon, fontSize = 26.sp)
            }
        }
    }
}

@Composable
internal fun AdminPaymentScreen(page: AdminPaymentPage, isActive: Boolean, onBack: () -> Unit, onCount: (Int) -> Unit) {
    val loyalty = page == AdminPaymentPage.Loyalty
    var data by remember { mutableStateOf<JSONObject?>(null) }
    val keys = listOf("pointsPer100", "proPointsPer100", "plusPointsPer100")
    var rates by remember { mutableStateOf(listOf("", "", "")) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    var review by remember { mutableStateOf<JSONObject?>(null) }
    var reason by remember { mutableStateOf("") }
    var receipt by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    var error by remember { mutableStateOf("") }
    fun run(action: (suspend () -> JSONObject?)? = null) {
        if (busy) return
        busy = true
        message = ""
        error = ""
        scope.launch {
            try {
                val loaded = action?.invoke() ?: if (loyalty) ApiClient.deliveryRates() else ApiClient.funding(admin = true)
                if (loyalty) rates = keys.map { loaded.getInt(it).toString() }
                else onCount(loaded.requests().size)
                data = loaded
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { error = fundingError(e) }
            finally { busy = false }
        }
    }
    LaunchedEffect(page) { run() }
    androidx.activity.compose.BackHandler(enabled = isActive) { if (!busy) onBack() }
    Column(Modifier.fillMaxSize().background(CreamBg).imePadding()) {
        FoodBuzzAppHeader(title = stringResource(page.title), titleIcon = page.icon, onBack = { if (!busy) onBack() })
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(if (loyalty) R.string.admin_points_title else R.string.msg_pending_wallet_requests),
                    Modifier.weight(1f), fontWeight = FontWeight.ExtraBold, fontSize = 18.sp, color = BuzzInk)
                TextButton({ run() }, enabled = !busy) { Text(stringResource(R.string.msg_refresh_1605)) }
            }
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (message.isNotBlank()) Text(message, color = Buzz.success, fontWeight = FontWeight.Bold)
            if (error.isNotBlank()) Text(error, color = Buzz.error)
            val current = data
            if (loyalty && current != null) {
                Text(stringResource(R.string.admin_rates_help), color = BuzzSecondary, fontSize = 14.sp)
                val names = listOf(stringResource(R.string.admin_normal), "FoodBuzz Pro", "FoodBuzz Plus")
                names.forEachIndexed { index, name ->
                    Row(Modifier.fillMaxWidth().background(Color.White, RoundedCornerShape(18.dp)).padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Column(Modifier.weight(1f)) {
                            Text(name, fontWeight = FontWeight.Bold, color = BuzzInk, fontSize = 16.sp)
                            Text(stringResource(R.string.admin_current_points, current.getInt(keys[index])), color = BuzzSecondary, fontSize = 13.sp)
                        }
                        OutlinedTextField(rates[index], { input ->
                            val digits = input.asciiDigits()
                            if (digits.length <= 4 && digits.all { it in '0'..'9' }) {
                                rates = rates.toMutableList().also { it[index] = digits }
                                message = ""
                            }
                        }, modifier = Modifier.width(108.dp), label = { Text(stringResource(R.string.admin_points)) },
                            isError = rates[index].toIntOrNull() !in 0..1000, singleLine = true, enabled = !busy,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                    }
                }
                val changed = !current.optBoolean("tierRatesSet") || keys.indices.any { rates[it].toIntOrNull() != current.getInt(keys[it]) }
                Button(enabled = !busy && changed && rates.all { it.toIntOrNull() in 0..1000 },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
                    onClick = { run {
                        val saved = ApiClient.saveDeliveryRates(current.getInt("version"), rates[0].toInt(), rates[1].toInt(), rates[2].toInt())
                        message = tr(R.string.msg_rate_saved, "Rate saved")
                        saved
                    } }) { Text(stringResource(R.string.admin_save_rates)) }
            } else if (!loyalty && current != null) {
                val pending = current.requests()
                if (pending.isEmpty()) Text(stringResource(R.string.msg_no_pending_requests), color = BuzzSecondary)
                pending.forEach { row ->
                    Column(Modifier.fillMaxWidth().background(Color.White, RoundedCornerShape(18.dp)).padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(row.summary(), fontWeight = FontWeight.Bold, color = BuzzInk)
                        Text(row.getString("email"))
                        Text(formatTime(row.getLong("createdAt")), color = BuzzSecondary)
                        Button({ review = row; receipt = ""; reason = "" }, enabled = !busy) {
                            Text(stringResource(R.string.msg_verify_payment))
                        }
                    }
                }
            }
            Spacer(Modifier.navigationBarsPadding())
        }
    }
    review?.let { row ->
        val office = row.getString("method") == "office"
        fun decide(status: String) {
            review = null
            run {
                ApiClient.reviewFunds(row.getString("id"), status, receipt, reason)
                message = tr(R.string.msg_request_1, "Request %1\$s", status.pretty())
                data = null
                null
            }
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

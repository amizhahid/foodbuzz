package com.foodbuzz.ui

import androidx.compose.ui.res.stringResource
import com.foodbuzz.R
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.foodbuzz.data.ApiClient
import kotlinx.coroutines.launch
import org.json.JSONObject

internal fun requestedPoisha(text: String): Int? =
    text.takeIf { it.matches(Regex("""\d{1,7}(\.\d{1,2})?""")) }
        ?.toBigDecimalOrNull()?.movePointRight(2)?.toInt()?.takeIf { it in 1..100_000_000 }

@Composable
fun SupportCenterScreen(
    onBack: () -> Unit,
    initialOrderId: String? = null,
    fetchTickets: suspend () -> List<JSONObject> = ApiClient::fetchSupportTickets,
    isActive: Boolean = true,
) {
    val scope = rememberCoroutineScope()
    var tickets by remember { mutableStateOf<List<JSONObject>>(emptyList()) }
    var selected by remember { mutableStateOf<JSONObject?>(null) }
    var category by remember { mutableStateOf("other") }
    var subject by remember { mutableStateOf(if (initialOrderId == null) "" else tr(R.string.msg_help_with_my_order, "Help with my order")) }
    var description by remember { mutableStateOf("") }
    var refund by remember { mutableStateOf(false) }
    var refundAmount by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }
    val key = remember(subject, description, category, initialOrderId, refund, refundAmount) { java.util.UUID.randomUUID().toString() }
    val poisha = if (refund) requestedPoisha(refundAmount) else null
    val listState = androidx.compose.foundation.lazy.rememberLazyListState()
    fun loadTickets() { scope.launch { runCatching { fetchTickets() }.onSuccess { tickets = it }.onFailure { error = it.message } } }
    LaunchedEffect(Unit) { loadTickets() }
    selected?.takeIf { isActive }?.let { ticket ->
        ConversationDialog(
            targetId = ticket.getString("id"),
            orderCode = ticket.optString("ticket_code"),
            note = ticket.optString("subject"),
            support = true,
            closed = ticket.optString("status") == "closed",
            onDismiss = { selected = null; loadTickets() },
        )
    }
    Column(Modifier.fillMaxSize().background(CreamBg)) {
        FoodBuzzAppHeader(title = stringResource(R.string.help), titleIcon = FoodBuzzIcons.Chat, onBack = onBack, onBellClick = null, onAvatarClick = null)
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = listState, contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(Buzz.inset)) {
            item {
                Text(stringResource(R.string.help_heading), fontSize = 21.sp, fontWeight = FontWeight.ExtraBold, color = Maroon)
                Text(stringResource(R.string.help_description), color = BuzzSecondary)
            }
            item {
                BuzzCard(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(stringResource(R.string.new_ticket), fontWeight = FontWeight.Bold, fontSize = 17.sp)
                        var expanded by remember { mutableStateOf(false) }
                        Box {
                            OutlinedButton(onClick = { expanded = true }, modifier = Modifier.fillMaxWidth()) { Text(category.pretty()) }
                            DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                                listOf("refund","not_delivered","missing_items","wrong_items","damaged_food","payment","restaurant","rider","other").forEach { value ->
                                    DropdownMenuItem(text = { Text(value.pretty()) }, onClick = { category = value; expanded = false })
                                }
                            }
                        }
                        OutlinedTextField(value = subject, onValueChange = { subject = it }, label = { Text(stringResource(R.string.subject)) }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                        OutlinedTextField(value = description, onValueChange = { description = it }, label = { Text(stringResource(R.string.description)) }, modifier = Modifier.fillMaxWidth(), minLines = 3)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(checked = refund, onCheckedChange = { refund = it })
                            Text(stringResource(R.string.refund))
                        }
                        if (refund) OutlinedTextField(value = refundAmount, onValueChange = { refundAmount = it.asciiDigits().filter { ch -> ch.isDigit() || ch == '.' }.take(9) }, label = { Text(stringResource(R.string.refund_amount)) }, modifier = Modifier.fillMaxWidth())
                        Button(enabled = !busy && subject.trim().length >= 3 && description.trim().length >= 5 && (!refund || poisha != null), onClick = {
                            busy = true; error = null; notice = null
                            scope.launch {
                                try {
                                    ApiClient.createSupportTicket(category, subject.trim(), description.trim(), initialOrderId, poisha, key)
                                    subject = ""; description = ""; refund = false; refundAmount = ""
                                    notice = tr(R.string.msg_your_request_has_been_submitted, "Your request has been submitted."); loadTickets()
                                } catch (e: Exception) { error = e.message ?: tr(R.string.msg_couldn_t_submit_request, "Couldn't submit request") }
                                finally { busy = false }
                            }
                        }, modifier = Modifier.fillMaxWidth(), colors = ButtonDefaults.buttonColors(containerColor = Maroon)) {
                            Text(if (busy) tr(R.string.msg_submitting, "Submitting…") else stringResource(R.string.submit_ticket), color = Color.White, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
            item { Text(stringResource(R.string.tickets), fontSize = 18.sp, fontWeight = FontWeight.ExtraBold, color = Maroon) }
            if (tickets.isEmpty()) item { Text(stringResource(R.string.no_tickets), color = BuzzSecondary) }
            items(tickets, key = { it.optString("id") }) { ticket ->
                BuzzCard(Modifier.fillMaxWidth().clickable(enabled = !busy) { selected = ticket }) {
                    Column(Modifier.padding(14.dp)) {
                        Text(ticket.optString("ticket_code"), color = Maroon, fontWeight = FontWeight.Bold)
                        Text(ticket.optString("subject"), fontWeight = FontWeight.SemiBold)
                        BuzzBadge(ticket.optString("status").pretty(), ticket.optString("status"))
                        if (ticket.optString("refund_status") != "not_requested") Text(stringResource(R.string.msg_refund) + ticket.optString("refund_status").pretty(), color = BuzzSecondary, fontSize = 13.sp)
                    }
                }
            }
            error?.let { msg -> item { BuzzNotice(msg) } }
            notice?.let { msg -> item { BuzzNotice(msg, success = true) } }
        }
    }
}

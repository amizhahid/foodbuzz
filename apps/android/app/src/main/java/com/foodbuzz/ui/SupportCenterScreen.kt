package com.foodbuzz.ui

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
) {
    val scope = rememberCoroutineScope()
    var tickets by remember { mutableStateOf<List<JSONObject>>(emptyList()) }
    var selected by remember { mutableStateOf<JSONObject?>(null) }
    var messages by remember { mutableStateOf<List<JSONObject>>(emptyList()) }
    var category by remember { mutableStateOf("other") }
    var subject by remember { mutableStateOf(if (initialOrderId == null) "" else "Help with my order") }
    var description by remember { mutableStateOf("") }
    var refund by remember { mutableStateOf(false) }
    var refundAmount by remember { mutableStateOf("") }
    var reply by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }
    val key = remember(subject, description, category, initialOrderId, refund, refundAmount) { java.util.UUID.randomUUID().toString() }
    val poisha = if (refund) requestedPoisha(refundAmount) else null
    val listState = androidx.compose.foundation.lazy.rememberLazyListState()
    fun loadTickets() { scope.launch { runCatching { fetchTickets() }.onSuccess { tickets = it }.onFailure { error = it.message } } }
    LaunchedEffect(Unit) { loadTickets() }
    LaunchedEffect(selected?.optString("id")) {
        val id = selected?.optString("id").orEmpty()
        messages = emptyList()
        reply = ""
        if (id.isNotBlank()) {
            listState.scrollToItem(tickets.size + 3)
            runCatching { ApiClient.fetchSupportMessages(id) }.onSuccess { messages = it }.onFailure { error = it.message }
        }
    }
    Column(Modifier.fillMaxSize().background(CreamBg).imePadding().navigationBarsPadding()) {
        FoodBuzzAppHeader(title = "Help & Support", titleIcon = FoodBuzzIcons.Chat, onBack = onBack, onBellClick = null, onAvatarClick = null)
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = listState, contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                Text("How can we help?", fontSize = 21.sp, fontWeight = FontWeight.ExtraBold, color = Maroon)
                Text("Report an order or payment problem and our support team will review it.", color = Color(0xFF756B78))
            }
            item {
                Card(colors = CardDefaults.cardColors(containerColor = Color.White), shape = RoundedCornerShape(18.dp)) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("Create a support request", fontWeight = FontWeight.Bold, fontSize = 17.sp)
                        var expanded by remember { mutableStateOf(false) }
                        Box {
                            OutlinedButton(onClick = { expanded = true }, modifier = Modifier.fillMaxWidth()) { Text(category.replace('_',' ').replaceFirstChar { it.uppercase() }) }
                            DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                                listOf("refund","not_delivered","missing_items","wrong_items","damaged_food","payment","restaurant","rider","other").forEach { value ->
                                    DropdownMenuItem(text = { Text(value.replace('_',' ').replaceFirstChar { it.uppercase() }) }, onClick = { category = value; expanded = false })
                                }
                            }
                        }
                        OutlinedTextField(value = subject, onValueChange = { subject = it }, label = { Text("Subject") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                        OutlinedTextField(value = description, onValueChange = { description = it }, label = { Text("Describe the problem") }, modifier = Modifier.fillMaxWidth(), minLines = 3)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(checked = refund, onCheckedChange = { refund = it })
                            Text("I would like to request a refund")
                        }
                        if (refund) OutlinedTextField(value = refundAmount, onValueChange = { refundAmount = it.filter { ch -> ch.isDigit() || ch == '.' }.take(9) }, label = { Text("Requested refund amount (BDT)") }, modifier = Modifier.fillMaxWidth())
                        Button(enabled = !busy && subject.trim().length >= 3 && description.trim().length >= 5 && (!refund || poisha != null), onClick = {
                            busy = true; error = null; notice = null
                            scope.launch {
                                try {
                                    ApiClient.createSupportTicket(category, subject.trim(), description.trim(), initialOrderId, poisha, key)
                                    subject = ""; description = ""; refund = false; refundAmount = ""
                                    notice = "Your request has been submitted."; loadTickets()
                                } catch (e: Exception) { error = e.message ?: "Couldn't submit request" }
                                finally { busy = false }
                            }
                        }, modifier = Modifier.fillMaxWidth(), colors = ButtonDefaults.buttonColors(containerColor = Maroon)) {
                            Text(if (busy) "Submitting…" else "Submit request", color = Color.White, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
            item { Text("Your support requests", fontSize = 18.sp, fontWeight = FontWeight.ExtraBold, color = Maroon) }
            if (tickets.isEmpty()) item { Text("No support requests yet.", color = Color(0xFF756B78)) }
            items(tickets, key = { it.optString("id") }) { ticket ->
                Card(shape = RoundedCornerShape(16.dp), colors = CardDefaults.cardColors(containerColor = Color.White), modifier = Modifier.fillMaxWidth().clickable(enabled = !busy) { selected = ticket }) {
                    Column(Modifier.padding(14.dp)) {
                        Text(ticket.optString("ticket_code"), color = Maroon, fontWeight = FontWeight.Bold)
                        Text(ticket.optString("subject"), fontWeight = FontWeight.SemiBold)
                        Text("Status: " + ticket.optString("status").replace('_',' '), color = Color(0xFF756B78), fontSize = 13.sp)
                        if (ticket.optString("refund_status") != "not_requested") Text("Refund: " + ticket.optString("refund_status").replace('_',' '), color = Color(0xFF756B78), fontSize = 13.sp)
                    }
                }
            }
            selected?.let { ticket ->
                item {
                    Card(shape = RoundedCornerShape(16.dp), colors = CardDefaults.cardColors(containerColor = Color.White)) {
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("Ticket conversation", fontWeight = FontWeight.ExtraBold, modifier = Modifier.weight(1f))
                                TextButton(enabled = !busy, onClick = { selected = null; messages = emptyList() }) { Text("Close") }
                            }
                            messages.forEach { m ->
                                Text((if (m.optString("sender_role") == "admin") "FoodBuzz Support" else "You") + ": " + m.optString("body"), color = Color(0xFF24152A))
                            }
                            if (ticket.optString("status") != "closed") {
                            OutlinedTextField(value = reply, onValueChange = { reply = it }, label = { Text("Write a reply") }, modifier = Modifier.fillMaxWidth().bringFocusedIntoView())
                            Button(enabled = !busy && reply.isNotBlank(), onClick = {
                                busy = true
                                scope.launch { try { ApiClient.sendSupportMessage(ticket.optString("id"), reply.trim()); reply = ""; messages = ApiClient.fetchSupportMessages(ticket.optString("id")) } catch(e:Exception) { error = e.message } finally { busy = false } }
                            }, colors = ButtonDefaults.buttonColors(containerColor = Maroon)) { Text("Send reply", color = Color.White) }
                            }
                        }
                    }
                }
            }
            error?.let { msg -> item { Text(msg, color = Color(0xFFB3261E)) } }
            notice?.let { msg -> item { Text(msg, color = Color(0xFF15803D), fontWeight = FontWeight.Bold) } }
        }
    }
}

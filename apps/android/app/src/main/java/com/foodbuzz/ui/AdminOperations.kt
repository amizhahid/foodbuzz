package com.foodbuzz.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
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
import com.foodbuzz.data.ApiException
import java.net.URLEncoder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONObject

internal const val SUPPORT = "/v1/support/admin/tickets"
internal const val ROUTING = "/v1/admin/order-routing"
private const val OPS = "/v1/admin/operations"
internal val ticketStates = listOf("submitted","under_review","waiting_customer","approved","rejected","resolved","closed")
internal val priorities = listOf("low","normal","high","urgent")
internal fun String.pretty() = replace('_',' ').replaceFirstChar { it.uppercase() }
internal fun JSONObject.text(key: String, fallback: String = "—") =
    if (isNull(key)) fallback else optString(key).ifBlank { fallback }
internal fun JSONObject.rows(key: String = "items"): List<JSONObject> {
    val array = optJSONArray(key) ?: return emptyList()
    return List(array.length()) { array.getJSONObject(it) }
}

internal data class AdminQuery(
    val search: String = "", val filter: String = "", val priority: String = "",
    val refunds: Boolean = false, val page: Int = 0, val selected: String? = null, val detailPage: Int = 0,
) {
    fun path(tab: AdminTab): String {
        val base = when (tab) {
            AdminTab.Support -> SUPPORT
            AdminTab.Routing -> "$OPS/routing"
            AdminTab.Intervention -> return ROUTING
            AdminTab.Riders, AdminTab.Customers -> "$OPS/accounts"
            else -> error("Unsupported admin module")
        }
        if (selected != null) return "$base/${URLEncoder.encode(selected, "UTF-8")}?page=$detailPage"
        val prefix = "$base?page=$page&q=${URLEncoder.encode(search.trim(), "UTF-8")}"
        return when (tab) {
            AdminTab.Support -> "$prefix&status=$filter&priority=$priority&refunds=${if (refunds) 1 else 0}"
            AdminTab.Routing -> "$prefix&filter=$filter"
            else -> "$prefix&kind=${if (tab == AdminTab.Riders) "rider" else "customer"}&filter=$filter"
        }
    }
}

internal class AdminChange(
    val label: String, val explanation: String, val run: suspend () -> Unit,
)

@Composable
internal fun AdminOperations(tab: AdminTab, active: Boolean, onOrders: () -> Unit) {
    var query by remember { mutableStateOf(AdminQuery()) }
    var reload by remember { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf<AdminChange?>(null) }
    var notice by remember(query) { mutableStateOf<String?>(null) }
    var error by remember(query, reload) { mutableStateOf<String?>(null) }
    var data by remember(query, reload) { mutableStateOf<JSONObject?>(null) }
    var config by remember(query, reload) { mutableStateOf<JSONObject?>(null) }
    val scope = rememberCoroutineScope()
    val detail = query.selected != null
    val back = { query = query.copy(selected = null, detailPage = 0) }
    BackHandler(enabled = active && detail) { if (!busy) back() }
    fun failure(e: Exception) = if (e is ApiException) e.code.pretty() else friendlyNetworkError(e)
    LaunchedEffect(query, reload, active) {
        if (!active) return@LaunchedEffect
        try {
            if (query.search.isNotEmpty() && !detail) delay(320)
            val result = ApiClient.adminOperation(query.path(tab))
            if (!detail && tab == AdminTab.Routing) config = ApiClient.adminOperation(ROUTING).getJSONObject("config")
            if (!detail && tab == AdminTab.Support && !result.has("stats") ||
                tab == AdminTab.Intervention && !result.getJSONObject("config").has("version") ||
                config?.has("version") == false) throw ApiException("admin_backend_update_required")
            data = result
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { error = failure(e) }
    }
    val request: (AdminChange) -> Unit = { if (!busy) confirm = it }
    if (active) confirm?.let { action ->
        AlertDialog(
            onDismissRequest = { confirm = null },
            title = { Text(action.label) }, text = { Text(action.explanation) },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text("Cancel") } },
            confirmButton = {
                Button(enabled = !busy, onClick = {
                    if (busy) return@Button
                    confirm = null
                    busy = true
                    error = null
                    notice = null
                    scope.launch {
                        try {
                            action.run()
                            notice = "Saved · ${action.label}"
                            reload++
                        } catch (e: CancellationException) { throw e }
                        catch (e: Exception) { error = failure(e) }
                        finally { busy = false }
                    }
                }, colors = ButtonDefaults.buttonColors(containerColor = Maroon)) { Text("Confirm") }
            },
        )
    }
    Column(Modifier.fillMaxSize().background(Color(0xFFFFF9F2))) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (detail) TextButton(enabled = !busy, onClick = back) { Text("← List", color = Maroon) }
            Text(tab.label ?: tab.name, Modifier.weight(1f), color = Maroon, fontWeight = FontWeight.Bold, fontSize = 17.sp)
            TextButton(enabled = !busy, onClick = { reload++; notice = null }) {
                Text(if (error != null) "Retry" else "Refresh", color = Maroon)
            }
        }
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth(), color = Maroon)
        error?.let { Text(it, color = Maroon, fontSize = 13.sp) }
        notice?.let { Text(it, color = Color(0xFF176236), fontSize = 13.sp) }
        val result = data
        key(query.selected, query.page, query.detailPage) {
            LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp),
                contentPadding = PaddingValues(bottom = 20.dp)) {
                if (!detail && tab != AdminTab.Intervention) {
                    item { AdminFilters(tab, query) { query = it.copy(page = 0) } }
                }
                if (result == null) {
                    if (error == null) item { BrandLoader() }
                    return@LazyColumn
                }
                when {
                    tab == AdminTab.Intervention -> item { RoutingSettings(result.getJSONObject("config"), true, request) }
                    detail && tab == AdminTab.Support -> {
                        item { TicketEditor(result, request) }
                        item { Heading("Conversation") }
                        items(result.rows("messages")) { MessageRecord(it) }
                        if (result.rows("messages").isEmpty()) item { Text("No replies yet.") }
                        item { ReplyEditor(result.getJSONObject("ticket"), request) }
                        item { AuditTrail(result.rows("audit")) }
                    }
                    detail && tab == AdminTab.Routing -> {
                        item { RouteEditor(result.getJSONObject("order"), request, onOrders) }
                        item { Heading("Assignment & escalation history") }
                        if (result.rows().isEmpty()) item { Text("No assignment events recorded.") }
                        items(result.rows()) { event ->
                            Panel {
                                Heading(event.text("event_type").pretty())
                                Text("${event.text("actor_type")} · ${formatTime(event.getLong("created_at"))}")
                                if (!event.isNull("note")) Text(event.text("note"))
                            }
                        }
                    }
                    detail -> {
                        item { AccountEditor(result.getJSONObject("account"), request) }
                        item { Heading("Order history") }
                        if (result.rows().isEmpty()) item { Text("No orders found.") }
                        items(result.rows()) { order ->
                            Panel {
                                Heading("${order.text("order_code")} · ${order.text("status").pretty()}")
                                Text("${formatTime(order.getLong("placed_at"))} · ${formatTaka(order.getInt("total_poisha"))} · ${order.text("payment_status").pretty()}")
                            }
                        }
                    }
                    else -> {
                        if (tab == AdminTab.Support) item { TicketStats(result.getJSONObject("stats")) }
                        if (tab == AdminTab.Routing) {
                            item { RoutingSettings(checkNotNull(config), false, request) }
                            item { AssignmentRules(result.getJSONObject("assignment")) }
                        }
                        val rows = result.rows(if (tab == AdminTab.Support) "tickets" else "items")
                        if (rows.isEmpty()) item { Text("No matching records.") }
                        items(rows, key = { it.getString("id") }) { row ->
                            RecordCard(tab, row) { query = query.copy(selected = row.getString("id")) }
                        }
                    }
                }
                val page = if (detail) query.detailPage else query.page
                if (page > 0 || result.optBoolean("more")) item {
                    fun go(n: Int) { query = if (detail) query.copy(detailPage = n) else query.copy(page = n) }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        TextButton(enabled = page > 0 && !busy, onClick = { go(page - 1) }) { Text("Previous") }
                        Text("Page ${page + 1}")
                        TextButton(enabled = result.optBoolean("more") && !busy, onClick = { go(page + 1) }) { Text("Next") }
                    }
                }
            }
        }
    }
}

@Composable
private fun AdminFilters(tab: AdminTab, query: AdminQuery, update: (AdminQuery) -> Unit) {
    val options = when (tab) {
        AdminTab.Support -> ticketStates
        AdminTab.Routing -> listOf("delayed","unassigned","intervention")
        else -> listOf("active","suspended","deleted")
    }
    Column {
        Field(when (tab) {
            AdminTab.Support -> "Ticket, customer, phone or order"
            AdminTab.Routing -> "Order ID, code or restaurant"
            else -> "Name, email, ID or phone"
        }, query.search) { update(query.copy(search = it.take(100))) }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Box(Modifier.weight(1f)) { Choice(query.filter, listOf("") + options, "All statuses") { update(query.copy(filter = it)) } }
            if (tab == AdminTab.Support) Box(Modifier.weight(1f)) {
                Choice(query.priority, listOf("") + priorities, "All priorities") { update(query.copy(priority = it)) }
            }
        }
        if (tab == AdminTab.Support) Toggle("Refund requests only", query.refunds) { update(query.copy(refunds = it)) }
    }
}

@Composable
private fun RecordCard(tab: AdminTab, row: JSONObject, open: () -> Unit) {
    Card(onClick = open, modifier = Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Color.White)) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            when (tab) {
                AdminTab.Support -> {
                    Heading("${row.text("ticket_code")} · ${row.text("priority").pretty()}")
                    Text(row.text("subject"), fontWeight = FontWeight.SemiBold)
                    Text(row.text("display_name",row.text("email")))
                    Status(row.text("status").pretty())
                    if (!row.isNull("requested_refund_poisha")) Text("Refund: ${formatTaka(row.optInt("requested_refund_poisha"))} · ${row.text("refund_status").pretty()}")
                }
                AdminTab.Routing -> {
                    Heading("${row.text("order_code")} · ${row.text("restaurant")}")
                    Text("${row.text("status").pretty()} · ${row.text("strategy","Standard dispatch").pretty()}")
                    Status("Rider: ${row.text("rider_id","Unassigned")}")
                    if (!row.isNull("intervention_at") && row.isNull("resolved_at")) Text("Intervention required", color = Maroon)
                }
                else -> {
                    Heading(row.text("display_name",row.text("email",row.text("id"))))
                    if (!row.isNull("email")) Text(row.text("email"))
                    Status(row.text("state").pretty() + if (row.optInt("active_orders") == 1) " · Active orders" else "")
                    if (tab == AdminTab.Riders) Text(riderSummary(row))
                }
            }
        }
    }
}

internal fun riderSummary(row: JSONObject) = listOf(row.text("vehicle_type","Rider"),
    if (row.optInt("is_online")==1) "Online" else "Offline",
    if (row.optInt("is_verified")==1) "Verified" else "Unverified",
    if (row.optInt("rider_active")==1) "Dispatch enabled" else "Dispatch disabled").joinToString(" · ")

@Composable internal fun Panel(content: @Composable ColumnScope.() -> Unit) {
    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp), color = Color.White) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp), content = content)
    }
}
@Composable internal fun Heading(label: String) {
    Text(label, color = Maroon, fontSize = 16.sp, fontWeight = FontWeight.Bold)
}
@Composable internal fun Status(label: String) {
    Text(label, Modifier.background(Color(0xFFFFEFD0), RoundedCornerShape(12.dp)).padding(horizontal = 10.dp, vertical = 4.dp),
        color = Color(0xFF4A0015), fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
}
@Composable internal fun Field(label: String, value: String, multi: Boolean = false, change: (String) -> Unit) {
    OutlinedTextField(value, change, Modifier.fillMaxWidth().bringFocusedIntoView(), label = { Text(label) },
        singleLine = !multi, maxLines = if (multi) 5 else 1, shape = RoundedCornerShape(14.dp))
}
@Composable internal fun Toggle(label: String, value: Boolean, change: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), fontSize = 14.sp)
        Switch(value, change, colors = SwitchDefaults.colors(checkedTrackColor = Maroon))
    }
}
@Composable internal fun Action(label: String, enabled: Boolean = true, click: () -> Unit) {
    Button(click, Modifier.fillMaxWidth(), enabled = enabled, colors = ButtonDefaults.buttonColors(containerColor = Maroon)) { Text(label) }
}
@Composable internal fun Choice(
    value: String, options: List<String>, empty: String = "", labels: Map<String,String> = emptyMap(), change: (String) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    fun label(key: String) = if (key.isEmpty()) empty else labels[key] ?: key.pretty()
    Box {
        OutlinedButton({ expanded = true }, Modifier.fillMaxWidth()) { Text(label(value), color = Maroon) }
        DropdownMenu(expanded, { expanded = false }) {
            options.forEach { option ->
                DropdownMenuItem(text = { Text(label(option)) }, onClick = { expanded = false; change(option) })
            }
        }
    }
}

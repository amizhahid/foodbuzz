package com.foodbuzz.ui

import androidx.compose.ui.res.stringResource
import com.foodbuzz.R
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
            else -> error(tr(R.string.msg_unsupported_admin_module, "Unsupported admin module"))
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
        BuzzDialog(
            onDismissRequest = { confirm = null },
            title = { Text(action.label) }, text = { Text(action.explanation) },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text(stringResource(R.string.cancel)) } },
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
                            notice = tr(R.string.msg_saved_1, "Saved · %1\$s", action.label)
                            reload++
                        } catch (e: CancellationException) { throw e }
                        catch (e: Exception) { error = failure(e) }
                        finally { busy = false }
                    }
                }, colors = ButtonDefaults.buttonColors(containerColor = Maroon)) { Text(stringResource(R.string.confirm)) }
            },
        )
    }
    Column(Modifier.fillMaxSize().background(CreamBg)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (detail) TextButton(enabled = !busy, onClick = back) { Text(stringResource(R.string.msg_list), color = Maroon) }
            Text(tab.displayName(), Modifier.weight(1f), color = Maroon, style = MaterialTheme.typography.titleMedium)
            TextButton(enabled = !busy, onClick = { reload++; notice = null }) {
                Text(stringResource(if (error != null) R.string.retry else R.string.refresh), color = Maroon)
            }
        }
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth(), color = Maroon)
        error?.let { BuzzNotice(it) }
        notice?.let { BuzzNotice(it, success = true) }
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
                        item { Heading(stringResource(R.string.conversation)) }
                        items(result.rows("messages")) { MessageRecord(it) }
                        if (result.rows("messages").isEmpty()) item { Text(stringResource(R.string.msg_no_replies_yet)) }
                        item { ReplyEditor(result.getJSONObject("ticket"), request) }
                        item { AuditTrail(result.rows("audit")) }
                    }
                    detail && tab == AdminTab.Routing -> {
                        item { RouteEditor(result.getJSONObject("order"), request, onOrders) }
                        item { Heading(tr(R.string.msg_assignment_escalation_history, "Assignment & escalation history")) }
                        if (result.rows().isEmpty()) item { Text(stringResource(R.string.msg_no_assignment_events_recorded)) }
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
                        item { Heading(tr(R.string.msg_order_history, "Order history")) }
                        if (result.rows().isEmpty()) item { Text(stringResource(R.string.no_orders)) }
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
                        if (rows.isEmpty()) item { Text(stringResource(R.string.msg_no_matching_records)) }
                        items(rows, key = { it.getString("id") }) { row ->
                            RecordCard(tab, row) { query = query.copy(selected = row.getString("id")) }
                        }
                    }
                }
                val page = if (detail) query.detailPage else query.page
                if (page > 0 || result.optBoolean("more")) item {
                    fun go(n: Int) { query = if (detail) query.copy(detailPage = n) else query.copy(page = n) }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        TextButton(enabled = page > 0 && !busy, onClick = { go(page - 1) }) { Text(stringResource(R.string.previous)) }
                        Text(stringResource(R.string.msg_page_1, page + 1))
                        TextButton(enabled = result.optBoolean("more") && !busy, onClick = { go(page + 1) }) { Text(stringResource(R.string.next)) }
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
            AdminTab.Support -> tr(R.string.msg_ticket_customer_phone_or_order, "Ticket, customer, phone or order")
            AdminTab.Routing -> tr(R.string.msg_order_id_code_or_restaurant, "Order ID, code or restaurant")
            else -> tr(R.string.msg_name_email_id_or_phone, "Name, email, ID or phone")
        }, query.search) { update(query.copy(search = it.take(100))) }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Box(Modifier.weight(1f)) { Choice(query.filter, listOf("") + options, tr(R.string.msg_all_statuses, "All statuses")) { update(query.copy(filter = it)) } }
            if (tab == AdminTab.Support) Box(Modifier.weight(1f)) {
                Choice(query.priority, listOf("") + priorities, tr(R.string.msg_all_priorities, "All priorities")) { update(query.copy(priority = it)) }
            }
        }
        if (tab == AdminTab.Support) Toggle(tr(R.string.msg_refund_requests_only, "Refund requests only"), query.refunds) { update(query.copy(refunds = it)) }
    }
}

@Composable
private fun RecordCard(tab: AdminTab, row: JSONObject, open: () -> Unit) {
    Card(onClick = open, modifier = Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Color.White)) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(Buzz.tight)) {
            when (tab) {
                AdminTab.Support -> {
                    Heading("${row.text("ticket_code")} · ${row.text("priority").pretty()}")
                    Text(row.text("subject"), fontWeight = FontWeight.SemiBold)
                    Text(row.text("display_name",row.text("email")))
                    BuzzBadge(row.text("status").pretty(), row.text("status"))
                    if (!row.isNull("requested_refund_poisha")) Text(stringResource(R.string.msg_refund_1_2, formatTaka(row.optInt("requested_refund_poisha")), row.text("refund_status").pretty()))
                }
                AdminTab.Routing -> {
                    Heading("${row.text("order_code")} · ${row.text("restaurant")}")
                    Text("${row.text("status").pretty()} · ${row.text("strategy",tr(R.string.msg_standard_dispatch, "Standard dispatch")).pretty()}")
                    Status(tr(R.string.msg_rider_1, "Rider: %1\$s", row.text("rider_id",tr(R.string.msg_unassigned, "Unassigned"))))
                    if (!row.isNull("intervention_at") && row.isNull("resolved_at")) Text(stringResource(R.string.msg_intervention_required), color = Maroon)
                }
                else -> {
                    Heading(row.text("display_name",row.text("email",row.text("id"))))
                    if (!row.isNull("email")) Text(row.text("email"))
                    Status(row.text("state").pretty() + if (row.optInt("active_orders") == 1) tr(R.string.msg_active_orders, " · Active orders") else "")
                    if (tab == AdminTab.Riders) Text(riderSummary(row))
                }
            }
        }
    }
}

internal fun riderSummary(row: JSONObject) = listOf(row.text("vehicle_type",tr(R.string.msg_rider, "Rider")),
    if (row.optInt("is_online")==1) tr(R.string.msg_online, "Online") else tr(R.string.msg_offline, "Offline"),
    if (row.optInt("is_verified")==1) tr(R.string.msg_verified_346, "Verified") else tr(R.string.msg_unverified, "Unverified"),
    if (row.optInt("rider_active")==1) tr(R.string.msg_dispatch_enabled, "Dispatch enabled") else tr(R.string.msg_dispatch_disabled, "Dispatch disabled")).joinToString(" · ")

@Composable internal fun Panel(content: @Composable ColumnScope.() -> Unit) {
    BuzzCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(Buzz.inset), verticalArrangement = Arrangement.spacedBy(Buzz.gap), content = content)
    }
}
@Composable internal fun Heading(label: String) {
    Text(label, color = Maroon, style = MaterialTheme.typography.titleMedium)
}
@Composable internal fun Status(label: String) {
    BuzzBadge(label)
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
    FoodBuzzPrimaryButton(label, click, enabled = enabled)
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

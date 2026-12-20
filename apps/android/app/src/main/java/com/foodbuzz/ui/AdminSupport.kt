package com.foodbuzz.ui

import androidx.compose.ui.res.stringResource
import com.foodbuzz.R
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.foodbuzz.data.ApiClient
import java.math.BigDecimal
import java.util.UUID
import org.json.JSONObject

@Composable
internal fun TicketStats(stats: JSONObject) {
    Panel {
        Heading(stringResource(R.string.support_dashboard))
        listOf("total","open","pending","resolved","urgent","refunds").chunked(2).forEach { pair ->
            Row(horizontalArrangement = Arrangement.spacedBy(Buzz.gap)) {
                pair.forEach { key ->
                    Column(Modifier.weight(1f)) {
                        Text(stats.optInt(key).toString(), fontWeight = FontWeight.ExtraBold, fontSize = 20.sp,
                            color = if (key == "urgent") BrandOrange else Maroon)
                        Text(if (key == "refunds") "Pending refunds" else key.pretty(), fontSize = 13.sp)
                    }
                }
            }
        }
    }
}

@Composable
internal fun TicketEditor(data: JSONObject, request: (AdminChange) -> Unit) {
    val ticket = data.getJSONObject("ticket")
    val version = ticket.getLong("updated_at")
    val staff = data.rows("staff").associate { it.getString("id") to it.text("name") }
    var status by rememberSaveable(version) { mutableStateOf(ticket.getString("status")) }
    var priority by rememberSaveable(version) { mutableStateOf(ticket.getString("priority")) }
    var owner by rememberSaveable(version) { mutableStateOf(ticket.text("assigned_admin_id","")) }
    val code = ticket.text("ticket_code")
    val path = "$SUPPORT/${ticket.getString("id")}"
    fun save(label: String, info: String, fields: JSONObject) {
        fields.put("version",version)
        if (!fields.has("status")) fields.put("status",ticket.getString("status"))
        request(AdminChange(label,"$code · $info") { ApiClient.adminOperation(path,"PATCH",fields) })
    }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Panel {
            Heading("$code · ${ticket.text("subject")}")
            Text("${ticket.text("display_name")} · ${ticket.text("email")}")
            Text("${ticket.text("category").pretty()} · ${formatTime(ticket.getLong("created_at"))}")
            Text(ticket.text("description"))
            if (!ticket.isNull("order_code")) {
                Heading("Order ${ticket.text("order_code")}")
                Text("${ticket.text("order_status").pretty()} · ${formatTaka(ticket.optInt("total_poisha"))}")
                Text("Payment: ${ticket.text("payment_method").uppercase()} · ${ticket.text("payment_status").pretty()}")
                data.rows().forEach { Text("${it.optInt("qty")} × ${it.text("name")} · ${formatTaka(it.optInt("unit_price_poisha"))} each") }
            } else Text("No linked order")
        }
        if (!ticket.isNull("requested_refund_poisha")) {
            Panel {
                val state = ticket.getString("refund_status")
                val asked = ticket.getInt("requested_refund_poisha")
                val approved = ticket.optInt("refund_amount_poisha")
                var amount by rememberSaveable(version) { mutableStateOf(BigDecimal.valueOf(asked.toLong(),2).toPlainString()) }
                var reason by rememberSaveable(version) { mutableStateOf("") }
                Heading("Refund request · ${formatTaka(asked)}")
                Status(state.pretty())
                Text("Reason: ${ticket.text("description")}")
                if (approved > 0) Text("Decision amount: ${formatTaka(approved)}")
                if (!ticket.isNull("refund_reference")) Text("Reference: ${ticket.text("refund_reference")}")
                if (!ticket.isNull("rejection_reason")) Text("Rejected: ${ticket.text("rejection_reason")}")
                if (state == "requested") {
                    val poisha = requestedPoisha(amount)
                    val eligible = ticket.text("order_status") == "delivered" && ticket.text("payment_status") == "paid"
                    if (!eligible) Text("Wallet refunds require a paid, delivered order. Cancellation refunds are handled separately.")
                    Field("Approve amount (BDT)",amount) { amount = it }
                    Action("Approve only", eligible && poisha != null && poisha in 1..minOf(asked,ticket.optInt("total_poisha"))) {
                        save("Approve refund", "Reserve ${formatTaka(checkNotNull(poisha))}. No funds will move.",
                            JSONObject().put("refundStatus","approved").put("refundAmountPoisha",poisha))
                    }
                }
                if (state == "approved") {
                    Text("Approval is not payment. Confirm only if a FoodBuzz Wallet credit is appropriate.")
                    Action("Credit FoodBuzz Wallet",approved > 0) {
                        save("Credit ${formatTaka(approved)}", "Credit ${ticket.text("email")}’s FoodBuzz Wallet now? This cannot be undone.",
                            JSONObject().put("refundStatus","completed").put("creditWallet",true))
                    }
                }
                if (state in listOf("requested","approved","manual_pending")) {
                    Field("Rejection reason",reason,true) { reason = it.take(500) }
                    Action("Reject refund",reason.trim().length >= 3) {
                        save("Reject refund",reason.trim(),JSONObject().put("refundStatus","rejected").put("rejectionReason",reason.trim()))
                    }
                }
            }
        }
        Panel {
            Heading("Ticket management")
            Text(stringResource(R.string.status))
            Choice(status,ticketStates) { status = it }
            Text(stringResource(R.string.priority))
            Choice(priority,priorities) { priority = it }
            Text("Assigned administrator")
            Choice(owner,listOf("") + staff.keys,"Unassigned",staff) { owner = it }
            Action("Save ticket",status != ticket.text("status") || priority != ticket.text("priority") || owner != ticket.text("assigned_admin_id","")) {
                save("Update ticket","${status.pretty()} · ${priority.pretty()} · ${staff[owner] ?: "Unassigned"}",
                    JSONObject().put("status",status).put("priority",priority).put("assignedAdminId",owner.ifEmpty { JSONObject.NULL }))
            }
        }
    }
}

@Composable
internal fun MessageRecord(row: JSONObject) {
    Panel {
        val internal = row.optInt("internal")==1
        if (internal) Status("Internal · staff only")
        Text("${row.text("sender_role").pretty()} · ${formatTime(row.getLong("created_at"))}", fontSize = 12.sp)
        Text(row.text("body"))
    }
}

@Composable
internal fun ReplyEditor(ticket: JSONObject, request: (AdminChange) -> Unit) {
    val id = ticket.getString("id")
    if (ticket.text("status") == "closed") {
        Status("Closed · reopen before replying")
        return
    }
    var draft by rememberSaveable(id) { mutableStateOf("") }
    var internal by rememberSaveable(id) { mutableStateOf(false) }
    val clientKey = rememberSaveable(id,draft,internal) { UUID.randomUUID().toString() }
    Panel {
        Toggle("Internal note · hidden from customer",internal) { internal = it }
        val label = if (internal) "Save internal note" else "Reply to customer"
        Field(label,draft,true) { draft = it.take(4000) }
        Action(label,draft.isNotBlank()) {
            val payload = JSONObject().put("body",draft.trim()).put("internal",internal).put("clientKey",clientKey)
            request(AdminChange(label,"${ticket.text("ticket_code")} · ${draft.take(120)}") {
                ApiClient.adminOperation("/v1/support/$id/messages","POST",payload)
                draft = ""
            })
        }
    }
}

@Composable
internal fun AuditTrail(rows: List<JSONObject>) {
    Panel {
        Heading("Decision history")
        if (rows.isEmpty()) Text("No decisions yet.")
        rows.forEach { event ->
            val detail = runCatching { JSONObject(event.text("detail")) }.getOrNull()
            Text("${event.text("action").pretty()} · ${event.text("actor")}",fontWeight = FontWeight.Bold)
            Text(formatTime(event.optLong("created_at")),fontSize = 12.sp)
            if (detail != null) {
                Text("${detail.text("status").pretty()} · ${detail.text("priority").pretty()}")
                if (!detail.isNull("amount")) Text(formatTaka(detail.optInt("amount")))
                if (!detail.isNull("reason")) Text(detail.text("reason"))
                if (!detail.isNull("reference")) Text("Reference: ${detail.text("reference")}")
            }
        }
    }
}

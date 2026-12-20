package com.foodbuzz.ui

import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.unit.sp
import com.foodbuzz.data.ApiClient
import com.foodbuzz.data.AvailableRider
import kotlinx.coroutines.CancellationException
import org.json.JSONObject

internal fun validWindows(reminder: Int, deadline: Int, alert: Int, intervention: Int): Boolean =
    reminder in 30..1800 && deadline in 30..1800 && alert in 60..3600 && intervention in 60..7200 &&
        reminder < deadline && deadline <= alert && alert <= intervention

@Composable
internal fun RoutingSettings(cfg: JSONObject, intervention: Boolean, request: (AdminChange) -> Unit) {
    val version = cfg.getLong("version")
    var enabled by rememberSaveable(version) { mutableStateOf(cfg.getBoolean("enabled")) }
    var strategy by rememberSaveable(version) { mutableStateOf(cfg.getString("strategy")) }
    var auto by rememberSaveable(version) { mutableStateOf(!cfg.getBoolean("assignmentPaused")) }
    var escalate by rememberSaveable(version) { mutableStateOf(cfg.getBoolean("autoEscalation")) }
    var reminder by rememberSaveable(version) { mutableStateOf(cfg.text("reminderAfterSec")) }
    var deadline by rememberSaveable(version) { mutableStateOf(cfg.text("restaurantResponseTimeoutSec")) }
    var alert by rememberSaveable(version) { mutableStateOf(cfg.text("adminAlertAfterSec")) }
    var delay by rememberSaveable(version) { mutableStateOf(cfg.text("interventionAfterSec")) }
    var timeout by rememberSaveable(version) { mutableStateOf(cfg.text("offerTimeoutSec","")) }
    var distance by rememberSaveable(version) { mutableStateOf(cfg.text("offerDistanceKm","")) }
    var retries by rememberSaveable(version) { mutableStateOf(cfg.text("offerRetries","")) }
    val offersValid = (timeout.isBlank() || timeout.toIntOrNull() in 10..300) &&
        (distance.isBlank() || (distance.toDoubleOrNull() ?: 0.0) in 1.0..100.0) &&
        (retries.isBlank() || retries.toIntOrNull() in 0..10)
    val times = listOf(reminder,deadline,alert,delay).map { it.toIntOrNull() ?: 0 }
    val valid = validWindows(times[0],times[1],times[2],times[3])
    Panel {
        if (intervention) {
            Heading("Automatic dispatch")
            Toggle("Allow automatic rider offers",auto) { auto = it }
            Text("Pausing offers leaves manual dispatch available. The published assignment policy must also allow automatic offers.", fontSize = 13.sp)
            Text("Leave a limit blank to inherit the published value. Zero attempts stops automatic offers.",fontSize = 13.sp)
            Field("Offer timeout · 10–300 seconds",timeout) { timeout = it }
            Field("Search radius · 1–100 km",distance) { distance = it }
            Field("Offer attempts · 0–10",retries) { retries = it }
            if (!offersValid) Text("Enter limits within the ranges shown.",color = Maroon)
            Heading("Restaurant escalation")
            if (!enabled) Status("Smart routing off · escalation paused")
            Toggle("Reminders and admin alerts",escalate) { escalate = it }
            Field("Reminder · 30–1800 seconds",reminder) { reminder = it.take(4) }
            Field("Restaurant timeout · 30–1800 seconds",deadline) { deadline = it.take(4) }
            Field("Admin alert · 60–3600 seconds",alert) { alert = it.take(4) }
            Field("Intervention · 60–7200 seconds",delay) { delay = it.take(4) }
            if (!valid) Text("Reminder must precede timeout, followed by alert and intervention within the ranges shown.",color = Maroon)
            Text("Existing orders retain their original deadlines. No automatic cancellation or restaurant replacement.",fontSize = 13.sp)
        } else {
            Toggle("Smart order routing",enabled) { enabled = it }
            if (enabled) {
                Choice(strategy,listOf("parallel","restaurant_first","rider_first")) { strategy = it }
                Text(if (strategy=="restaurant_first") "Wait for kitchen acceptance before rider matching."
                    else "Match riders immediately while notifying the restaurant.")
            } else Text("New orders use standard immediate dispatch without response windows. Existing kitchen gates remain in effect.")
            Status(if (auto) "Automatic offers permitted locally" else "Automatic offers paused")
            Text("Reminder ${reminder}s · Timeout ${deadline}s · Alert ${alert}s · Intervention ${delay}s")
        }
        val label = if (intervention) "Save intervention settings" else "Save smart routing"
        Action(label,valid && offersValid) {
            val fields = JSONObject().put("version",version)
            if (intervention) fields.put("assignmentPaused",!auto).put("autoEscalation",escalate)
                .put("reminderAfterSec",times[0]).put("restaurantResponseTimeoutSec",times[1])
                .put("adminAlertAfterSec",times[2]).put("interventionAfterSec",times[3])
                .put("offerTimeoutSec",timeout.toIntOrNull() ?: JSONObject.NULL)
                .put("offerDistanceKm",distance.toDoubleOrNull() ?: JSONObject.NULL)
                .put("offerRetries",retries.toIntOrNull() ?: JSONObject.NULL)
            else fields.put("enabled",enabled).put("strategy",strategy)
            val summary = if (intervention) "Automatic offers: $auto · Escalation: $escalate\nOffer seconds / km / attempts: ${timeout.ifBlank { "default" }} / ${distance.ifBlank { "default" }} / ${retries.ifBlank { "default" }}\nReminder ${reminder}s, timeout ${deadline}s, alert ${alert}s, intervention ${delay}s."
                else if (enabled) "Use ${strategy.pretty()} for new orders?" else "Disable smart routing for new orders and pause escalation?"
            request(AdminChange(label,summary) { ApiClient.adminOperation(ROUTING,"PATCH",fields) })
        }
    }
}

@Composable
internal fun AssignmentRules(policy: JSONObject) {
    Panel {
        Heading("Effective assignment policy")
        Text("Automatic offers: ${if (policy.optBoolean("enabled")) "On" else "Off"} · ${policy.text("timeoutSec")}s per offer")
        Text("${policy.text("maxRetries")} attempts · ${policy.text("maxDistanceKm")} km maximum")
        Text("Eligible riders are ranked by distance, then workload and GPS freshness. No candidate or exhausted offers alert admins.",fontSize = 13.sp)
    }
}

@Composable
internal fun RouteEditor(order: JSONObject, request: (AdminChange) -> Unit, onOrders: () -> Unit) {
    val id = order.getString("id")
    val code = order.text("order_code")
    val assigned = !order.isNull("rider_id")
    var note by rememberSaveable(id) { mutableStateOf("") }
    var candidates by remember { mutableStateOf<List<AvailableRider>?>(null) }
    var fetch by remember { mutableIntStateOf(0) }
    var error by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(fetch) {
        if (fetch == 0) return@LaunchedEffect
        error = null
        candidates = null
        try { candidates = ApiClient.fetchAvailableRidersForOrder(id) }
        catch (e: CancellationException) { throw e }
        catch (e: Exception) { error = friendlyNetworkError(e) }
    }
    Panel {
        Heading("$code · ${order.text("restaurant")}")
        Text("Kitchen from checkout · ${order.text("status").pretty()}")
        Status(order.text("strategy","Standard dispatch").pretty())
        if (!order.isNull("restaurant_deadline_at")) Text("Response deadline: ${formatTime(order.getLong("restaurant_deadline_at"))}")
        Text("Delivery: ${order.text("delivery_status").pretty()} · ${order.text("delivery_type").pretty()}")
        Text("Rider: ${order.text("rider",order.text("rider_id","Unassigned"))}")
        if (order.isNull("resolved_at") && !order.isNull("strategy") && order.text("status")=="placed") {
            Action("Remind restaurant") {
                request(AdminChange("Send reminder","Request a response from ${order.text("restaurant")} for $code?") {
                    ApiClient.adminOperation("/v1/admin/orders/$id/routing/remind","POST",JSONObject())
                })
            }
            if (!order.isNull("intervention_at")) {
                Field("Resolution note",note,true) { note = it.take(300) }
                Action("Resolve intervention",note.trim().length >= 3) {
                    val payload = JSONObject().put("note",note.trim())
                    request(AdminChange("Resolve intervention","$code · This will not accept the order for the restaurant.") {
                        ApiClient.adminOperation("/v1/admin/orders/$id/routing/resolve","POST",payload)
                    })
                }
            }
        }
        if (order.text("delivery_type")=="platform" && order.text("delivery_status") in listOf("accepted","preparing","ready")) {
            if (assigned) Field("Reason for reassignment",note,true) { note = it.take(200) }
            Action(if (fetch==0) "Find available riders" else "Refresh riders") { fetch++ }
            if (fetch>0 && candidates==null && error==null) BrandLoader()
            error?.let { Text(it,color = Maroon) }
            if (candidates?.isEmpty()==true) Text("No riders available.")
            candidates?.filter { it.id != order.text("rider_id") }?.forEach { rider ->
                val label = "${if (assigned) "Reassign to" else "Assign"} ${rider.name ?: rider.id}"
                Text("${if (rider.isOnline) "Online" else "Offline"} · ${rider.workload} active · ${rider.distanceKm?.let { "%.1f km".format(it) } ?: "Distance unavailable"}")
                Action(label,!assigned || note.trim().length >= 3) {
                    request(AdminChange(label,"Change the delivery rider for $code? ${note.trim()}") {
                        ApiClient.assignRiderToOrderByAdmin(id,rider.id,force = assigned,reason = note.trim(),
                            expectedRiderId = if (assigned) order.getString("rider_id") else null)
                    })
                }
            }
        }
        Action("Open order management",click = onOrders)
    }
}

@Composable
internal fun AccountEditor(account: JSONObject, request: (AdminChange) -> Unit) {
    val state = account.getString("state")
    val id = account.getString("id")
    val name = account.text("display_name",account.text("email",id))
    val activeOrders = account.optInt("active_orders")==1
    var reason by rememberSaveable(id,state) { mutableStateOf("") }
    fun change(action: String) {
        val body = JSONObject().put("action",action).put("reason",reason.trim()).put("version",account.getLong("access_version"))
        val info = if (action=="delete") "Permanently disable login and dispatch; retain historical orders and finances." else "Current sessions will be revoked."
        request(AdminChange("${action.pretty()} account","$name · ${account.text("email")}\n$id\n$info\nReason: ${reason.trim()}") {
            ApiClient.adminOperation("/v1/admin/operations/accounts/$id","PATCH",body)
        })
    }
    Panel {
        Heading(name)
        Status(state.pretty())
        Text("$id · Joined ${formatTime(account.getLong("created_at"))}")
        if (state!="deleted") {
            Text("${account.text("email")} · ${account.text("phone")}")
            Text(if (account.isNull("email_verified_at")) "Email unverified" else "Email verified")
            if (!account.isNull("rider_id")) {
                Text("${riderSummary(account)} · ${account.text("vehicle_number")}")
                val verified = account.optInt("is_verified")==1
                val label = if (verified) "Unverify rider" else "Verify rider"
                Action(label,state=="active" && !activeOrders) {
                    request(AdminChange(label,"$name · ${account.text("vehicle_number")}") {
                        ApiClient.patchAdminRider(account.getString("rider_id"),isVerified = !verified)
                    })
                }
                if (state=="active" && account.optInt("rider_active")==0) Action("Reactivate dispatch") {
                    request(AdminChange("Reactivate dispatch",name) {
                        ApiClient.patchAdminRider(account.getString("rider_id"),isActive = true)
                    })
                }
            }
            Text(if (activeOrders) "Active orders · resolve or reassign first" else "No active orders")
            if (!account.isNull("blocker")) Text("Deletion blocked: ${account.text("blocker").pretty()}",color = Maroon)
            Field("Required reason",reason,true) { reason = it.take(500) }
            val valid = reason.trim().length >= 3
            if (state=="suspended") Action("Reactivate account",valid) { change("reactivate") }
            else Action("Suspend account",valid && !activeOrders) { change("suspend") }
            Action("Delete account",valid && account.isNull("blocker")) { change("delete") }
        }
    }
}

package com.foodbuzz.ui

import androidx.compose.ui.res.stringResource
import com.foodbuzz.R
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
            Heading(tr(R.string.msg_automatic_dispatch, "Automatic dispatch"))
            Toggle(tr(R.string.msg_allow_automatic_rider_offers, "Allow automatic rider offers"),auto) { auto = it }
            Text(stringResource(R.string.msg_pausing_offers_leaves_manual_dispatch_available_the), fontSize = 13.sp)
            Text(stringResource(R.string.msg_leave_a_limit_blank_to_inherit_the_published_value_z),fontSize = 13.sp)
            Field(tr(R.string.msg_offer_timeout_10_300_seconds, "Offer timeout · 10–300 seconds"),timeout) { timeout = it }
            Field(tr(R.string.msg_search_radius_1_100_km, "Search radius · 1–100 km"),distance) { distance = it }
            Field(tr(R.string.msg_offer_attempts_0_10, "Offer attempts · 0–10"),retries) { retries = it }
            if (!offersValid) Text(stringResource(R.string.msg_enter_limits_within_the_ranges_shown),color = Maroon)
            Heading(tr(R.string.msg_restaurant_escalation, "Restaurant escalation"))
            if (!enabled) Status(tr(R.string.msg_smart_routing_off_escalation_paused, "Smart routing off · escalation paused"))
            Toggle(tr(R.string.msg_reminders_and_admin_alerts, "Reminders and admin alerts"),escalate) { escalate = it }
            Field(tr(R.string.msg_reminder_30_1800_seconds, "Reminder · 30–1800 seconds"),reminder) { reminder = it.take(4) }
            Field(tr(R.string.msg_restaurant_timeout_30_1800_seconds, "Restaurant timeout · 30–1800 seconds"),deadline) { deadline = it.take(4) }
            Field(tr(R.string.msg_admin_alert_60_3600_seconds, "Admin alert · 60–3600 seconds"),alert) { alert = it.take(4) }
            Field(tr(R.string.msg_intervention_60_7200_seconds, "Intervention · 60–7200 seconds"),delay) { delay = it.take(4) }
            if (!valid) Text(stringResource(R.string.msg_reminder_must_precede_timeout_followed_by_alert_and),color = Maroon)
            Text(stringResource(R.string.msg_existing_orders_retain_their_original_deadlines_no_a),fontSize = 13.sp)
        } else {
            Toggle(tr(R.string.msg_smart_order_routing, "Smart order routing"),enabled) { enabled = it }
            if (enabled) {
                Choice(strategy,listOf("parallel","restaurant_first","rider_first")) { strategy = it }
                Text(if (strategy=="restaurant_first") tr(R.string.msg_wait_for_kitchen_acceptance_before_rider_matching, "Wait for kitchen acceptance before rider matching.")
                    else tr(R.string.msg_match_riders_immediately_while_notifying_the_restaur, "Match riders immediately while notifying the restaurant."))
            } else Text(stringResource(R.string.msg_new_orders_use_standard_immediate_dispatch_without_r))
            Status(if (auto) tr(R.string.msg_automatic_offers_permitted_locally, "Automatic offers permitted locally") else tr(R.string.msg_automatic_offers_paused, "Automatic offers paused"))
            Text(stringResource(R.string.msg_reminder_1s_timeout_2s_alert_3s_intervention_4s, reminder, deadline, alert, delay))
        }
        val label = if (intervention) tr(R.string.msg_save_intervention_settings, "Save intervention settings") else tr(R.string.msg_save_smart_routing, "Save smart routing")
        Action(label,valid && offersValid) {
            val fields = JSONObject().put("version",version)
            if (intervention) fields.put("assignmentPaused",!auto).put("autoEscalation",escalate)
                .put("reminderAfterSec",times[0]).put("restaurantResponseTimeoutSec",times[1])
                .put("adminAlertAfterSec",times[2]).put("interventionAfterSec",times[3])
                .put("offerTimeoutSec",timeout.toIntOrNull() ?: JSONObject.NULL)
                .put("offerDistanceKm",distance.toDoubleOrNull() ?: JSONObject.NULL)
                .put("offerRetries",retries.toIntOrNull() ?: JSONObject.NULL)
            else fields.put("enabled",enabled).put("strategy",strategy)
            val summary = if (intervention) tr(R.string.msg_automatic_offers_1_escalation_2_noffer_seconds_km_at, "Automatic offers: %1\$s · Escalation: %2\$s\nOffer seconds / km / attempts: %3\$s / %4\$s / %5\$s\nReminder %6\$ss, timeout %7\$ss, alert %8\$ss, intervention %9\$ss.", auto, escalate, timeout.ifBlank { "default" }, distance.ifBlank { "default" }, retries.ifBlank { "default" }, reminder, deadline, alert, delay)
                else if (enabled) tr(R.string.msg_use_1_for_new_orders, "Use %1\$s for new orders?", strategy.pretty()) else tr(R.string.msg_disable_smart_routing_for_new_orders_and_pause_escal, "Disable smart routing for new orders and pause escalation?")
            request(AdminChange(label,summary) { ApiClient.adminOperation(ROUTING,"PATCH",fields) })
        }
    }
}

@Composable
internal fun AssignmentRules(policy: JSONObject) {
    Panel {
        Heading(tr(R.string.msg_effective_assignment_policy, "Effective assignment policy"))
        Text(stringResource(R.string.msg_automatic_offers_1_2s_per_offer, if (policy.optBoolean("enabled")) tr(R.string.msg_on, "On") else tr(R.string.msg_off, "Off"), policy.text("timeoutSec")))
        Text(stringResource(R.string.msg_1_attempts_2_km_maximum, policy.text("maxRetries"), policy.text("maxDistanceKm")))
        Text(stringResource(R.string.msg_eligible_riders_are_ranked_by_distance_then_workload),fontSize = 13.sp)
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
        Text(stringResource(R.string.msg_kitchen_from_checkout_1, order.text("status").pretty()))
        Status(order.text("strategy",tr(R.string.msg_standard_dispatch, "Standard dispatch")).pretty())
        if (!order.isNull("restaurant_deadline_at")) Text(stringResource(R.string.msg_response_deadline_1, formatTime(order.getLong("restaurant_deadline_at"))))
        Text(stringResource(R.string.msg_delivery_1_2, order.text("delivery_status").pretty(), order.text("delivery_type").pretty()))
        Text(stringResource(R.string.msg_rider_1, order.text("rider",order.text("rider_id",tr(R.string.msg_unassigned, "Unassigned")))))
        if (order.isNull("resolved_at") && !order.isNull("strategy") && order.text("status")=="placed") {
            Action(tr(R.string.msg_remind_restaurant, "Remind restaurant")) {
                request(AdminChange(tr(R.string.msg_send_reminder, "Send reminder"),tr(R.string.msg_request_a_response_from_1_for_2, "Request a response from %1\$s for %2\$s?", order.text("restaurant"), code)) {
                    ApiClient.adminOperation("/v1/admin/orders/$id/routing/remind","POST",JSONObject())
                })
            }
            if (!order.isNull("intervention_at")) {
                Field(tr(R.string.msg_resolution_note, "Resolution note"),note,true) { note = it.take(300) }
                Action(tr(R.string.msg_resolve_intervention, "Resolve intervention"),note.trim().length >= 3) {
                    val payload = JSONObject().put("note",note.trim())
                    request(AdminChange(tr(R.string.msg_resolve_intervention, "Resolve intervention"),tr(R.string.msg_1_this_will_not_accept_the_order_for_the_restaurant, "%1\$s · This will not accept the order for the restaurant.", code)) {
                        ApiClient.adminOperation("/v1/admin/orders/$id/routing/resolve","POST",payload)
                    })
                }
            }
        }
        if (order.text("delivery_type")=="platform" && order.text("delivery_status") in listOf("accepted","preparing","ready")) {
            if (assigned) Field(tr(R.string.msg_reason_for_reassignment, "Reason for reassignment"),note,true) { note = it.take(200) }
            Action(if (fetch==0) tr(R.string.msg_find_available_riders, "Find available riders") else tr(R.string.msg_refresh_riders, "Refresh riders")) { fetch++ }
            if (fetch>0 && candidates==null && error==null) BrandLoader()
            error?.let { Text(it,color = Maroon) }
            if (candidates?.isEmpty()==true) Text(stringResource(R.string.msg_no_riders_available))
            candidates?.filter { it.id != order.text("rider_id") }?.forEach { rider ->
                val label = "${if (assigned) tr(R.string.msg_reassign_to, "Reassign to") else tr(R.string.msg_assign, "Assign")} ${rider.name ?: rider.id}"
                Text(stringResource(R.string.msg_1_2_active_3, if (rider.isOnline) tr(R.string.msg_online, "Online") else tr(R.string.msg_offline, "Offline"), rider.workload, rider.distanceKm?.let { tr(R.string.msg_1f_km, "%.1f km").format(it) } ?: tr(R.string.msg_distance_unavailable, "Distance unavailable")))
                Action(label,!assigned || note.trim().length >= 3) {
                    request(AdminChange(label,tr(R.string.msg_change_the_delivery_rider_for_1_2, "Change the delivery rider for %1\$s? %2\$s", code, note.trim())) {
                        ApiClient.assignRiderToOrderByAdmin(id,rider.id,force = assigned,reason = note.trim(),
                            expectedRiderId = if (assigned) order.getString("rider_id") else null)
                    })
                }
            }
        }
        Action(tr(R.string.msg_open_order_management, "Open order management"),click = onOrders)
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
        val info = if (action=="delete") tr(R.string.msg_permanently_disable_login_and_dispatch_retain_histor, "Permanently disable login and dispatch; retain historical orders and finances.") else tr(R.string.msg_current_sessions_will_be_revoked, "Current sessions will be revoked.")
        request(AdminChange(tr(R.string.msg_1_account, "%1\$s account", action.pretty()),tr(R.string.msg_1_2_n_3_n_4_nreason_5, "%1\$s · %2\$s\n%3\$s\n%4\$s\nReason: %5\$s", name, account.text("email"), id, info, reason.trim())) {
            ApiClient.adminOperation("/v1/admin/operations/accounts/$id","PATCH",body)
        })
    }
    Panel {
        Heading(name)
        Status(state.pretty())
        Text(stringResource(R.string.msg_1_joined_2, id, formatTime(account.getLong("created_at"))))
        if (state!="deleted") {
            Text("${account.text("email")} · ${account.text("phone")}")
            Text(if (account.isNull("email_verified_at")) tr(R.string.msg_email_unverified, "Email unverified") else tr(R.string.msg_email_verified, "Email verified"))
            if (!account.isNull("rider_id")) {
                Text("${riderSummary(account)} · ${account.text("vehicle_number")}")
                val verified = account.optInt("is_verified")==1
                val label = if (verified) tr(R.string.msg_unverify_rider, "Unverify rider") else tr(R.string.msg_verify_rider, "Verify rider")
                Action(label,state=="active" && !activeOrders) {
                    request(AdminChange(label,"$name · ${account.text("vehicle_number")}") {
                        ApiClient.patchAdminRider(account.getString("rider_id"),isVerified = !verified)
                    })
                }
                if (state=="active" && account.optInt("rider_active")==0) Action(tr(R.string.msg_reactivate_dispatch, "Reactivate dispatch")) {
                    request(AdminChange(tr(R.string.msg_reactivate_dispatch, "Reactivate dispatch"),name) {
                        ApiClient.patchAdminRider(account.getString("rider_id"),isActive = true)
                    })
                }
            }
            Text(if (activeOrders) tr(R.string.msg_active_orders_resolve_or_reassign_first, "Active orders · resolve or reassign first") else tr(R.string.msg_no_active_orders, "No active orders"))
            if (!account.isNull("blocker")) Text(stringResource(R.string.msg_deletion_blocked_1, account.text("blocker").pretty()),color = Maroon)
            Field(tr(R.string.msg_required_reason, "Required reason"),reason,true) { reason = it.take(500) }
            val valid = reason.trim().length >= 3
            if (state=="suspended") Action(tr(R.string.msg_reactivate_account, "Reactivate account"),valid) { change("reactivate") }
            else Action(tr(R.string.msg_suspend_account, "Suspend account"),valid && !activeOrders) { change("suspend") }
            Action(tr(R.string.msg_delete_account, "Delete account"),valid && account.isNull("blocker")) { change("delete") }
        }
    }
}

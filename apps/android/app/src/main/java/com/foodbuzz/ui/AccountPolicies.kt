package com.foodbuzz.ui

import androidx.compose.ui.res.stringResource
import com.foodbuzz.R
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import com.foodbuzz.data.ApiClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun AccountPolicies() {
    var confirm by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var feedback by rememberSaveable { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    Text(stringResource(R.string.msg_privacy_and_orders))
    Text(stringResource(R.string.msg_we_use_your_contact_details_address_and_delivery_loc))
    Text(stringResource(R.string.msg_for_cancellations_payment_disputes_or_refunds_open_h))
    Text(stringResource(R.string.msg_to_request_deletion_submit_a_support_ticket_below_st))
    TextButton({ confirm = true }, enabled = !busy) { Text(stringResource(R.string.msg_request_account_deletion)) }
    if (feedback.isNotBlank()) Text(feedback)
    if (confirm) BuzzDialog(onDismissRequest = { confirm = false },
        title = { Text(stringResource(R.string.msg_request_account_deletion_636)) },
        text = { Text(stringResource(R.string.msg_this_sends_a_request_to_support_your_account_stays_a)) },
        dismissButton = { TextButton({ confirm = false }) { Text(stringResource(R.string.msg_cancel)) } },
        confirmButton = {
            Button({
                confirm = false
                busy = true
                scope.launch {
                    try {
                        ApiClient.createSupportTicket("other", "Account deletion request",
                            "Please review my request to delete my account and personal information.",
                            null, null, "delete-account-${java.time.LocalDate.now()}")
                        feedback = tr(R.string.msg_request_submitted_follow_your_ticket_in_help, "Request submitted. Follow your ticket in Help.")
                    } catch (e: CancellationException) { throw e }
                    catch (e: Exception) { feedback = friendlyNetworkError(e) }
                    finally { busy = false }
                }
            }) { Text(stringResource(R.string.msg_submit_request)) }
        })
}

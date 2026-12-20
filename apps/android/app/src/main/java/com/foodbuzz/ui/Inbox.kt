package com.foodbuzz.ui

import androidx.compose.ui.res.stringResource
import com.foodbuzz.R
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.foodbuzz.data.ApiClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import org.json.JSONObject

internal class Inbox(val unread: Int, val fundingRevision: String?, val open: () -> Unit)
internal val LocalInbox = compositionLocalOf<Inbox?> { null }

internal fun noticeText(resources: android.content.res.Resources, kind: String, title: String, body: String): Pair<String, String> {
    if (resources.configuration.locales[0].language != "bn") return title to body
    val label = when (kind) {
        "funding_approved" -> R.string.notice_credited
        "funding_rejected" -> R.string.notice_rejected
        "chat_message" -> R.string.notice_chat
        "payment_verified" -> R.string.notice_paid
        "payment_rejected" -> R.string.notice_payment_problem
        "refund_completed" -> R.string.msg_refund_credited
        "assignment_offer" -> R.string.msg_new_delivery_offer
        "delivery_assigned" -> R.string.notice_assigned
        "rider_assigned" -> R.string.msg_rider_assigned
        "order_cancelled", "partner_cancelled" -> R.string.notice_cancelled
        "order_placed" -> R.string.notice_new_order
        else -> R.string.msg_order_updates
    }
    val code = Regex("""\bFB-[A-Z0-9-]+""").find("$title $body")?.value
    val detail = when (kind) {
        "payment_rejected", "order_cancelled" -> body
        "funding_approved", "funding_rejected" -> resources.getString(R.string.msg_open_wallet)
        else -> resources.getString(R.string.notice_details)
    }
    return listOfNotNull(resources.getString(label), code).joinToString(" · ") to detail
}

@Composable
internal fun InboxHost(pushId: String?, consume: () -> Unit, content: @Composable (JSONObject?, () -> Unit) -> Unit) {
    var notices by remember { mutableStateOf(emptyList<JSONObject>()) }
    var open by remember { mutableStateOf(false) }
    var target by remember { mutableStateOf<JSONObject?>(null) }
    var selected by remember { mutableStateOf<String?>(null) }
    var failed by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(true) }
    var reload by remember { mutableIntStateOf(0) }
    val owner = LocalLifecycleOwner.current
    LaunchedEffect(owner, open, reload) {
        owner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                try {
                    val rows = ApiClient.notices()
                    notices = List(rows.length()) { rows.getJSONObject(it) }
                    failed = false
                } catch (e: CancellationException) { throw e }
                catch (_: Exception) { failed = true }
                finally { loading = false }
                delay(30_000)
            }
        }
    }
    LaunchedEffect(pushId) {
        if (pushId != null) {
            selected = pushId
            consume()
        }
    }
    LaunchedEffect(selected) {
        val id = selected ?: return@LaunchedEffect
        try {
            // Resolve only via this user's authenticated inbox, never trust an Intent destination.
            target = ApiClient.readNotice(id)
            open = false
            reload++
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { open = true; failed = true }
        finally { selected = null }
    }
    val fundingRevision = notices.firstOrNull { it.optString("kind").startsWith("funding_") }?.getString("id")
    CompositionLocalProvider(LocalInbox provides Inbox(notices.count { it.isNull("readAt") }, fundingRevision) { open = true }) {
        content(target) { target = null }
    }
    if (open) BuzzSheet(onDismissRequest = { open = false }, title = { Text(stringResource(R.string.msg_notifications)) }, text = {
        Column {
            if (failed) Text(stringResource(R.string.msg_could_not_load_updates_try_again), color = Maroon)
            else if (loading) CircularProgressIndicator()
            else if (notices.isEmpty()) Text(stringResource(R.string.msg_no_notifications_yet))
            notices.forEach { notice ->
                Column(Modifier.fillMaxWidth().clickable(enabled = selected == null) {
                    selected = notice.getString("id")
                }.padding(vertical = 12.dp)) {
                    val unread = notice.isNull("readAt")
                    val (title, body) = noticeText(androidx.compose.ui.platform.LocalContext.current.resources,
                        notice.getString("kind"), notice.getString("title"), notice.getString("body"))
                    Text((if (unread) "● " else "") + title,
                        fontWeight = if (unread) FontWeight.Bold else FontWeight.Normal)
                    Text(body)
                    Text(formatTime(notice.getLong("createdAt")), color = BuzzSecondary)
                }
                HorizontalDivider()
            }
        }
    }, dismissButton = { TextButton({ open = false }) { Text(stringResource(R.string.msg_close)) } },
        confirmButton = { TextButton({ reload++ }) { Text(stringResource(R.string.msg_refresh_1605)) } })
}

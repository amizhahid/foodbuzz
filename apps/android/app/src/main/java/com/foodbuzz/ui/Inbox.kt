package com.foodbuzz.ui

import androidx.compose.ui.res.stringResource
import com.foodbuzz.R
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.foodbuzz.data.ApiClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun InboxHost(pushId: String?, consume: () -> Unit, content: @Composable (JSONObject?, () -> Unit) -> Unit) {
    var notices by remember { mutableStateOf(emptyList<JSONObject>()) }
    var open by remember { mutableStateOf(false) }
    var target by remember { mutableStateOf<JSONObject?>(null) }
    var selected by remember { mutableStateOf<String?>(null) }
    var failed by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(true) }
    var reload by remember { mutableIntStateOf(0) }
    var markAllBusy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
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
    if (open) {
        val unreadCount = notices.count { it.isNull("readAt") }
        val maxSheetHeight = LocalConfiguration.current.screenHeightDp.dp * 0.68f
        ModalBottomSheet(
            onDismissRequest = { open = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = Color.White,
            contentColor = BuzzInk,
        ) {
            Column(Modifier.fillMaxWidth().heightIn(max = maxSheetHeight)) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        Modifier.size(38.dp).clip(RoundedCornerShape(12.dp)).background(Buzz.rose),
                        contentAlignment = Alignment.Center,
                    ) {
                        FoodBuzzIcon(FoodBuzzIcons.Bell, tint = Maroon, size = 20.dp)
                    }
                    Spacer(Modifier.width(10.dp))
                    Text(
                        stringResource(R.string.msg_notifications),
                        fontSize = 20.sp,
                        lineHeight = 26.sp,
                        fontWeight = FontWeight.ExtraBold,
                        color = BuzzInk,
                    )
                    if (unreadCount > 0) {
                        Spacer(Modifier.width(10.dp))
                        Box(
                            Modifier.clip(RoundedCornerShape(999.dp)).background(BrandOrange)
                                .padding(horizontal = 10.dp, vertical = 4.dp),
                        ) {
                            Text(
                                tr(R.string.msg_notifications_new_count, "%1\$s new", unreadCount),
                                color = Color.White,
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.ExtraBold,
                            )
                        }
                        Spacer(Modifier.weight(1f))
                        TextButton(
                            enabled = !markAllBusy,
                            onClick = {
                                markAllBusy = true
                                scope.launch {
                                    try {
                                        ApiClient.markAllNoticesRead()
                                        val now = System.currentTimeMillis()
                                        notices = notices.map { n -> JSONObject(n.toString()).put("readAt", now) }
                                    } catch (e: CancellationException) { throw e } catch (_: Exception) {
                                    } finally {
                                        markAllBusy = false
                                    }
                                }
                            },
                        ) {
                            Text(
                                tr(R.string.msg_mark_all_read, "Mark all read"),
                                color = Maroon,
                                fontWeight = FontWeight.Bold,
                                fontSize = 13.sp,
                            )
                        }
                    }
                }
                Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                    when {
                        failed -> Column(Modifier.padding(horizontal = 20.dp, vertical = 16.dp)) {
                            Text(stringResource(R.string.msg_could_not_load_updates_try_again), color = Buzz.error, fontSize = 14.sp)
                            TextButton(onClick = { reload++ }) {
                                Text(tr(R.string.msg_refresh_1605, "Refresh"), color = Maroon, fontWeight = FontWeight.Bold)
                            }
                        }
                        loading -> Box(
                            Modifier.fillMaxWidth().padding(vertical = 36.dp),
                            contentAlignment = Alignment.Center,
                        ) { CircularProgressIndicator(color = Maroon) }
                        notices.isEmpty() -> Column(
                            Modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 28.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Box(
                                Modifier.size(64.dp).clip(RoundedCornerShape(20.dp)).background(Buzz.rose),
                                contentAlignment = Alignment.Center,
                            ) {
                                FoodBuzzIcon(FoodBuzzIcons.Bell, tint = Maroon, size = 30.dp)
                            }
                            Spacer(Modifier.height(14.dp))
                            Text(
                                stringResource(R.string.msg_no_notifications_yet),
                                fontSize = 16.sp,
                                fontWeight = FontWeight.ExtraBold,
                                color = BuzzInk,
                            )
                            Spacer(Modifier.height(6.dp))
                            Text(
                                tr(
                                    R.string.msg_no_notifications_hint,
                                    "New order, chat and wallet updates will appear here.",
                                ),
                                fontSize = 13.sp,
                                lineHeight = 18.sp,
                                color = BuzzSecondary,
                                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                            )
                        }
                        else -> notices.forEachIndexed { index, notice ->
                            if (index > 0) HorizontalDivider(color = Buzz.outline)
                            NoticeRow(notice = notice, onClick = { selected = notice.getString("id") })
                        }
                    }
                }
                HorizontalDivider(color = Buzz.outline)
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        tr(
                            R.string.msg_notifications_close_hint,
                            "Pull down or tap outside to close",
                        ),
                        fontSize = 12.5.sp,
                        color = BuzzSecondary,
                    )
                    TextButton(onClick = { open = false }) {
                        Text(stringResource(R.string.msg_close), fontWeight = FontWeight.ExtraBold, color = Maroon)
                    }
                }
            }
        }
    }
}

private data class NoticeKindStyle(val icon: Int, val tile: Color, val tint: Color, val category: String?)

@Composable
private fun noticeKindStyle(kind: String): NoticeKindStyle = when (kind) {
    "assignment_offer", "delivery_assigned", "rider_assigned" ->
        NoticeKindStyle(FoodBuzzIcons.Scooter, Buzz.warm, Maroon, stringResource(R.string.msg_delivery_label))
    "chat_message" ->
        NoticeKindStyle(FoodBuzzIcons.Chat, Buzz.rose, Maroon, stringResource(R.string.chat))
    "funding_approved", "refund_completed" ->
        NoticeKindStyle(FoodBuzzIcons.Wallet, Color(0xFFE3F3E8), Buzz.success, stringResource(R.string.wallet))
    "funding_rejected", "payment_rejected", "order_cancelled", "partner_cancelled" ->
        NoticeKindStyle(FoodBuzzIcons.Failed, Buzz.rose, Buzz.error, null)
    "payment_verified" ->
        NoticeKindStyle(FoodBuzzIcons.Paid, Color(0xFFFBF3EC), Maroon, null)
    "order_placed" ->
        NoticeKindStyle(FoodBuzzIcons.Bag, Buzz.warm, Maroon, null)
    else ->
        NoticeKindStyle(FoodBuzzIcons.Bell, Color(0xFFFBF3EC), Maroon, null)
}

@Composable
private fun NoticeRow(notice: JSONObject, onClick: () -> Unit) {
    val kind = notice.optString("kind")
    val style = noticeKindStyle(kind)
    val unread = notice.isNull("readAt")
    val (title, body) = noticeText(
        LocalContext.current.resources,
        kind,
        notice.optString("title"),
        notice.optString("body"),
    )
    val code = Regex("""\bFB-[A-Z0-9-]+""").find("${notice.optString("title")} ${notice.optString("body")}")?.value
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 13.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Box(
            Modifier.size(46.dp).clip(RoundedCornerShape(14.dp)).background(style.tile),
            contentAlignment = Alignment.Center,
        ) {
            FoodBuzzIcon(style.icon, tint = style.tint, size = 23.dp)
            if (unread) {
                Box(
                    Modifier.align(Alignment.TopEnd).padding(2.dp)
                        .size(11.dp).clip(CircleShape)
                        .background(BrandOrange)
                        .border(2.dp, Color.White, CircleShape),
                )
            }
        }
        Spacer(Modifier.width(13.dp))
        Column(Modifier.weight(1f)) {
            Text(
                title,
                fontSize = 15.sp,
                lineHeight = 20.sp,
                fontWeight = if (unread) FontWeight.ExtraBold else FontWeight.SemiBold,
                color = BuzzInk,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                body,
                fontSize = 13.5.sp,
                lineHeight = 18.sp,
                color = Color(0xFF5C5560),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(7.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (code != null) {
                    Box(
                        Modifier.clip(RoundedCornerShape(999.dp)).background(Buzz.warm)
                            .padding(horizontal = 8.dp, vertical = 3.dp),
                    ) {
                        Text(code, fontSize = 11.sp, fontWeight = FontWeight.ExtraBold, color = Maroon)
                    }
                    Spacer(Modifier.width(8.dp))
                }
                Text(formatTime(notice.optLong("createdAt")), fontSize = 12.sp, color = BuzzSecondary)
                style.category?.let { category ->
                    Spacer(Modifier.width(8.dp))
                    Text(
                        category.uppercase(),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.ExtraBold,
                        color = BrandOrange,
                    )
                }
            }
        }
    }
}

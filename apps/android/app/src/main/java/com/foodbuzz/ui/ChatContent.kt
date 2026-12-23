package com.foodbuzz.ui

import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.foodbuzz.R
import com.foodbuzz.data.ChatMessage
import com.foodbuzz.data.ChatVendor
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.launch

private val cream = CreamBg
private val ink = BuzzInk
private val muted = BuzzSecondary
private val dayFormat get() = DateTimeFormatter.ofPattern("EEE, d MMM yyyy", displayLocale).withDecimalStyle(java.time.format.DecimalStyle.of(displayLocale))
private val clockFormat get() = DateTimeFormatter.ofPattern(
    if (displayLocale.language == "bn") "HH:mm" else "h:mm a", displayLocale
).withDecimalStyle(java.time.format.DecimalStyle.of(displayLocale))
private fun ChatMessage.localTime() = Instant.ofEpochMilli(createdAt).atZone(ZoneId.systemDefault())

@Composable
internal fun OrderChatContent(
    orderCode: String,
    onBack: () -> Unit,
    note: String?,
    messages: List<ChatMessage>,
    optimistic: ChatMessage?,
    vendors: List<ChatVendor>,
    selectedVendorOrderId: String?,
    onSelectVendor: (String?) -> Unit,
    input: String,
    onInputChange: (String) -> Unit,
    onSend: () -> Unit,
    sending: Boolean,
    loading: Boolean,
    error: String?,
    onRetry: () -> Unit,
    bottomInsets: WindowInsets = WindowInsets.safeDrawing.union(WindowInsets.mandatorySystemGestures),
    closed: Boolean = false,
    sendError: String? = null,
    limit: Int = 1000,
    workspace: ChatWorkspace = ChatWorkspace.Customer,
    listState: LazyListState = key(selectedVendorOrderId) { rememberLazyListState() },
) {
    // Restaurant sub-order and legacy/support responses have no selector and
    // already contain only the caller's authorized thread.
    val visible = remember(messages, vendors, selectedVendorOrderId) {
        if (vendors.isEmpty()) messages else messages.filter { it.vendorOrderId == selectedVendorOrderId }
    }
    val seen = remember { mutableStateMapOf<String?, Long>() }
    LaunchedEffect(selectedVendorOrderId, visible) {
        seen[selectedVendorOrderId] = visible.lastOrNull()?.createdAt ?: 0L
    }
    fun tabLabel(id: String?, title: String): String {
        if (id == selectedVendorOrderId) return title
        val latest = messages.lastOrNull { it.vendorOrderId == id } ?: return title
        return if (!latest.fromWorkspace(workspace) && latest.createdAt > (seen[id] ?: 0L)) "● $title" else title
    }
    val target = vendors.find { it.vendorOrderId == selectedVendorOrderId }
    var details by remember { mutableStateOf(false) }
    if (details) BuzzDialog(
        onDismissRequest = { details = false },
        title = { Text(stringResource(R.string.msg_chat_1, orderCode)) },
        text = { Text(note ?: tr(R.string.msg_messages_are_visible_to_the_participants_in_this_con, "Messages are visible to the participants in this conversation.")) },
        confirmButton = { TextButton(onClick = { details = false }) { Text(stringResource(R.string.close)) } },
    )
    // Reserve the bottom bar FIRST, even with a multiline draft or a small
    // IME viewport. This dialog alone owns its safe areas.
    Scaffold(
        modifier = Modifier.fillMaxSize().background(MaroonDark).statusBarsPadding()
            .background(cream).windowInsetsPadding(
                bottomInsets.union(
                    WindowInsets.displayCutout.only(
                        WindowInsetsSides.Bottom + WindowInsetsSides.Start + WindowInsetsSides.End,
                    ),
                ),
            ),
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        containerColor = cream,
        bottomBar = {
            if (closed) {
                Text(stringResource(R.string.chat_closed), Modifier.fillMaxWidth().background(Color.White).padding(18.dp), color = muted)
            } else {
                Column(Modifier.background(Color.White)) {
                    if (vendors.isNotEmpty()) Text(
                        if (target == null) tr(R.string.msg_to_delivery_customer_rider_support, "To: Delivery · Customer, rider & support")
                        else tr(R.string.msg_to_1_customer_rider_support_can_see_this, "To: %1\$s · Customer, rider & support can see this", target.restaurantName ?: tr(R.string.msg_shop, "Shop")),
                        Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 6.dp),
                        fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.SemiBold, color = Maroon,
                    )
                    key(selectedVendorOrderId) {
                        ChatComposer(input, onInputChange, onSend, sending, limit, enabled = !loading && (messages.isNotEmpty() || error == null))
                    }
                }
            }
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            FoodBuzzAppHeader(
                title = tr(R.string.msg_chat, "Chat"), titleIcon = FoodBuzzIcons.Chat, subtitle = orderCode, onBack = onBack,
                titleAction = {
                    IconButton(onClick = { details = true }) {
                        FoodBuzzIcon(FoodBuzzIcons.Info, tr(R.string.msg_conversation_details, "Conversation details"), tint = Color.White, size = 21.dp)
                    }
                },
            )
            if (vendors.isNotEmpty()) {
                val selectedIndex = vendors.indexOfFirst { it.vendorOrderId == selectedVendorOrderId } + 1
                val recipients = rememberLazyListState(initialFirstVisibleItemIndex = selectedIndex)
                LaunchedEffect(selectedIndex) { recipients.scrollToItem(selectedIndex) }
                LazyRow(
                    state = recipients,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    item {
                        Recipient(tabLabel(null, tr(R.string.msg_delivery_updates, "Delivery updates")), selectedVendorOrderId == null, !sending) { onSelectVendor(null) }
                    }
                    items(vendors, key = { it.vendorOrderId }) { vendor ->
                        Recipient(tabLabel(vendor.vendorOrderId, vendor.restaurantName ?: tr(R.string.msg_shop_1, "Shop %1\$s", vendor.vendorOrderId.takeLast(4))),
                            selectedVendorOrderId == vendor.vendorOrderId, !sending) { onSelectVendor(vendor.vendorOrderId) }
                    }
                }
            }
            if (error != null && messages.isNotEmpty()) {
                Row(Modifier.padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.msg_couldn_t_refresh_messages), Modifier.weight(1f), color = Maroon, fontSize = 13.sp)
                    TextButton(onClick = onRetry) { Text(stringResource(R.string.retry), color = Maroon) }
                }
            }
            Box(Modifier.weight(1f).fillMaxWidth().foodPattern(), contentAlignment = Alignment.Center) {
                when {
                    visible.isNotEmpty() || optimistic != null -> MessageList(
                        visible, optimistic, sending, sendError, listState, workspace,
                    )
                    loading -> BrandLoader()
                    else -> Column(
                        Modifier.verticalScroll(rememberScrollState()).padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(Buzz.gap),
                    ) {
                        BrandIllustration(FoodBuzzIcons.Chat)
                        Text(if (error == null) stringResource(R.string.chat_empty) else tr(R.string.msg_couldn_t_load_this_conversation, "Couldn't load this conversation"),
                            fontWeight = FontWeight.Bold, color = ink)
                        Text(error ?: stringResource(R.string.chat_hint), color = muted, fontSize = 14.sp)
                        if (error != null) TextButton(onClick = onRetry) { Text(stringResource(R.string.retry), color = Maroon) }
                    }
                }
            }
        }
    }
}

@Composable
private fun Recipient(label: String, selected: Boolean, enabled: Boolean, select: () -> Unit) {
    FilterChip(
        selected, select, label = { Text(label, maxLines = 1) }, enabled = enabled,
        shape = CircleShape,
        colors = FilterChipDefaults.filterChipColors(selectedContainerColor = Maroon, selectedLabelColor = Color.White),
    )
}

@Composable
private fun Modifier.foodPattern(): Modifier {
    val icons = listOf(painterResource(R.drawable.ic_cat_pizza), painterResource(R.drawable.ic_cat_burger))
    return drawBehind {
        val step = 96.dp.toPx()
        val icon = 26.dp.toPx()
        for (row in 0..(size.height / step).toInt()) {
            for (col in 0..(size.width / step).toInt()) {
                val i = (row + col) % 2
                translate((col + if (row % 2 == 0) .15f else .55f) * step, (row + .25f) * step) {
                    rotate(if (i == 0) 18f else -18f, androidx.compose.ui.geometry.Offset.Zero) {
                        with(icons[i]) { draw(androidx.compose.ui.geometry.Size(icon, icon), alpha = .055f) }
                    }
                }
            }
        }
    }
}

@Composable
private fun MessageList(
    messages: List<ChatMessage>, optimistic: ChatMessage?, sending: Boolean, sendError: String?,
    list: LazyListState, workspace: ChatWorkspace,
) {
    val scope = rememberCoroutineScope()
    val rows = remember(messages, optimistic) { (messages + listOfNotNull(optimistic)).asReversed() }
    // Index zero is the newest bubble. Reverse layout keeps it at the bottom
    // through keyboard resizes; keys anchor readers higher up in the history.
    val newest = rows.first().id
    val lastPresented = remember { mutableStateOf<String?>(null) }
    SideEffect {
        if (lastPresented.value != newest) {
            if (!list.isScrollInProgress) {
                val index = list.firstVisibleItemIndex
                val offset = list.firstVisibleItemScrollOffset
                if (index == 0 && offset == 0) {
                    list.requestScrollToItem(0)
                } else {
                    // Preserve the exact visible message even after a list
                    // remount or replacement of a pending row by a receipt.
                    val anchor = list.layoutInfo.visibleItemsInfo.firstOrNull { it.index == index }?.key
                    val movedTo = rows.indexOfFirst { it.id == anchor }
                    if (movedTo >= 0 && movedTo != index) list.requestScrollToItem(movedTo, offset)
                }
            }
            lastPresented.value = newest
        }
    }
    Box(Modifier.fillMaxSize()) {
        LazyColumn(
            state = list, reverseLayout = true, modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp, Alignment.Top),
        ) {
            itemsIndexed(rows, key = { _, message -> message.id }) { index, message ->
                val time = message.localTime()
                Column(Modifier.fillMaxWidth()) {
                    if (time.toLocalDate() != rows.getOrNull(index + 1)?.localTime()?.toLocalDate()) {
                        Text(dayFormat.format(time), Modifier.align(Alignment.CenterHorizontally)
                            .padding(bottom = 12.dp).background(Color(0xFFF6E9DE), CircleShape)
                            .padding(horizontal = 12.dp, vertical = 4.dp),
                            color = Color(0xFF67545B), fontSize = 12.sp, lineHeight = 16.sp)
                    }
                    val pending = message == optimistic
                    Bubble(message, workspace, if (pending) {
                        if (sending) tr(R.string.msg_sending, "Sending…") else tr(R.string.msg_unconfirmed_retry_with_send, "Unconfirmed · Retry with Send")
                    } else clockFormat.format(time), !pending)
                    if (pending && sendError != null) {
                        Text(sendError, Modifier.align(if (message.customerSide) Alignment.End else Alignment.Start), color = Maroon, fontSize = 12.sp)
                    }

                }
            }
        }
        // canScrollBackward is false until the first measure, even when
        // restoring a position partway through the conversation.
        val awayFromNewest = remember(list) {
            androidx.compose.runtime.derivedStateOf {
                list.firstVisibleItemIndex > 0 || list.firstVisibleItemScrollOffset > 0
            }
        }
        if (awayFromNewest.value) {
            FilledIconButton(
                onClick = { scope.launch { list.scrollToItem(0) } },
                modifier = Modifier.align(Alignment.BottomEnd).padding(8.dp)
                    .semantics { contentDescription = tr(R.string.msg_jump_to_newest_message, "Jump to newest message") },
                colors = IconButtonDefaults.filledIconButtonColors(containerColor = Maroon),
            ) { Text("↓", color = Color.White, fontSize = 22.sp) }
        }
    }
}

// Keep the same transcript layout in every workspace, even when both
// participants share a login. Account ownership only controls the sent mark.
internal val ChatMessage.customerSide get() = senderRole == "customer"
private fun ChatMessage.fromWorkspace(workspace: ChatWorkspace) = isMine && senderRole == workspace.role

@Composable
private fun Bubble(message: ChatMessage, workspace: ChatWorkspace, caption: String, confirmed: Boolean) {
    val customer = message.customerSide
    val mine = message.fromWorkspace(workspace)
    val name = when (message.senderRole) {
        "customer" -> stringResource(R.string.chat_customer)
        "rider" -> stringResource(R.string.chat_rider)
        "admin" -> tr(R.string.msg_foodbuzz_support, "FoodBuzz Support")
        "restaurant", "grocery" -> message.vendorName?.takeIf { it.isNotBlank() }
            ?: stringResource(if (message.senderRole == "grocery") R.string.shop else R.string.chat_store)
        else -> stringResource(R.string.chat_participant)
    }
    Row(
        Modifier.fillMaxWidth().wrapContentWidth(if (customer) Alignment.End else Alignment.Start).fillMaxWidth(.86f),
        horizontalArrangement = if (customer) Arrangement.End else Arrangement.Start,
    ) {
        if (!customer) {
            Box(Modifier.size(34.dp).background(Maroon, CircleShape), contentAlignment = Alignment.Center) {
                if (message.senderRole == "admin") {
                    Image(painterResource(R.drawable.logo_cloche), null, Modifier.size(27.dp))
                } else Text(name.take(1), color = Color.White, fontWeight = FontWeight.Bold)
            }
            Spacer(Modifier.width(7.dp))
        }
        val shape = RoundedCornerShape(
            topStart = if (customer) 18.dp else 4.dp, topEnd = if (customer) 4.dp else 18.dp,
            bottomStart = 18.dp, bottomEnd = 18.dp,
        )
        Surface(
            modifier = Modifier.weight(1f, fill = false), shape = shape,
            color = if (customer) Maroon else Color.White, shadowElevation = 1.dp,
        ) {
            Column(Modifier.width(IntrinsicSize.Max).padding(horizontal = 13.dp, vertical = 8.dp)) {
                Text(if (mine) stringResource(R.string.chat_you, name) else name,
                    color = if (customer) BrandGold else Maroon, fontWeight = FontWeight.Bold,
                    fontSize = 13.sp, lineHeight = 18.sp)
                Text(message.body, color = if (customer) Color.White else ink, fontSize = 15.sp, lineHeight = 21.sp)
                Row(Modifier.align(Alignment.End).padding(top = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                    val tint = if (customer) Color.White.copy(alpha = .83f) else muted
                    Text(caption, color = tint, fontSize = 11.sp, lineHeight = 15.sp)
                    if (mine && confirmed) {
                        Spacer(Modifier.width(4.dp))
                        FoodBuzzIcon(FoodBuzzIcons.Check, tr(R.string.msg_sent, "Sent"), tint = tint, size = 14.dp)
                    }
                }
            }
        }
    }
}

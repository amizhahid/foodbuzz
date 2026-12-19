package com.foodbuzz.ui

import androidx.compose.runtime.*
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.foodbuzz.data.ApiClient
import com.foodbuzz.data.ApiException
import com.foodbuzz.data.ChatFetchResult
import com.foodbuzz.data.ChatMessage
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun OrderChatDialog(
    targetId: String?,
    orderCode: String,
    onDismiss: () -> Unit,
    note: String? = null,
    isActive: Boolean = true,
) {
    if (targetId != null && isActive) ConversationDialog(targetId, orderCode, onDismiss, note)
}

@Composable
internal fun ConversationDialog(
    targetId: String,
    orderCode: String,
    onDismiss: () -> Unit,
    note: String?,
    support: Boolean = false,
    closed: Boolean = false,
) {
    // This window is independent of the activity Surface and its IME padding.
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        key(targetId, support) {
            OrderChatScreen(targetId, orderCode, onDismiss, note, support, closed)
        }
    }
}

private suspend fun ticketHistory(id: String) = ChatFetchResult(
    messages = ApiClient.fetchSupportMessages(id).filter { it.optInt("internal") == 0 }.map {
        val role = it.getString("sender_role")
        ChatMessage(
            it.getString("id"), it.optString("sender_user_id"), role, it.getString("body"),
            it.getLong("created_at"), isMine = role == "customer",
        )
    },
    vendors = emptyList(),
)

private val chronological = compareBy<ChatMessage>({ it.createdAt }, { it.id })

/** One instance per open thread. Only reads advance the server cursor: a POST
 * receipt can be newer than messages we haven't fetched yet. */
internal class Conversation(
    private val support: Boolean,
    closedInitially: Boolean,
    cached: ChatFetchResult?,
    private val fetch: suspend (Long, String) -> ChatFetchResult,
    private val post: suspend (String, String, String?) -> ChatMessage,
) {
    var history by mutableStateOf(cached)
        private set
    var draft by mutableStateOf("")
    var vendor by mutableStateOf<String?>(null)
    var closed by mutableStateOf(closedInitially)
        private set
    var pending by mutableStateOf<ChatMessage?>(null)
        private set
    var sending by mutableStateOf(false)
        private set
    var loadError by mutableStateOf<String?>(null)
        private set
    var sendError by mutableStateOf<String?>(null)
        private set
    // Cached rows can include POST acknowledgements ahead of the poll cursor.
    private var cursor = cached?.cursor
    private var sendGeneration = 0
    private var beforeSend = emptySet<String>()

    private fun merge(rows: List<ChatMessage>) =
        (history?.messages.orEmpty() + rows).distinctBy { it.id }.sortedWith(chronological)

    suspend fun refresh() {
        try {
            do {
                val generation = sendGeneration
                val page = fetch(cursor?.createdAt ?: 0L, cursor?.id.orEmpty())
                if (generation != sendGeneration) return
                val last = page.messages.lastOrNull()
                val advanced = last != null && last.id != cursor?.id
                if (advanced) cursor = last
                val rows = if (support) page.messages.sortedWith(chronological) else merge(page.messages)
                history = page.copy(messages = rows, cursor = cursor)
                if (vendor != null && page.vendors.none { it.vendorOrderId == vendor }) vendor = null
                loadError = null
                // A lost ticket POST response has no idempotency key. Reconcile
                // only a new server row, never an older identical reply.
                val attempt = pending
                if (support && !sending && attempt != null && hasReceipt(attempt)) confirmed(attempt)
            } while (!support && advanced && page.messages.size == 100)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            loadError = friendlyNetworkError(e)
        }
    }

    private fun hasReceipt(attempt: ChatMessage) = history?.messages.orEmpty().any {
        it.id !in beforeSend && it.isMine && it.body == attempt.body
    }

    private fun confirmed(attempt: ChatMessage) {
        pending = null
        if (draft.trim() == attempt.body) draft = ""
        sendError = null
    }

    suspend fun send() {
        val body = draft.trim()
        if (sending || closed || history == null || body.isBlank() || body.length > (if (support) 4000 else 1000)) return
        val target = vendor
        val previous = pending?.takeIf { it.body == body && it.vendorOrderId == target }
        sending = true
        sendGeneration++
        try {
            if (support && previous != null) {
                // Check for an ambiguous success before manually retrying.
                refresh()
                if (loadError != null) return
                if (hasReceipt(previous)) {
                    confirmed(previous)
                    return
                }
            }
            val attempt = previous ?: ChatMessage(
                "pending-${UUID.randomUUID()}", "", "", body, System.currentTimeMillis(), true,
                threadKind = if (target == null) "order" else "vendor", vendorOrderId = target,
                vendorName = history?.vendors?.find { it.vendorOrderId == target }?.restaurantName,
            )
            beforeSend = history?.messages.orEmpty().mapTo(mutableSetOf()) { it.id }
            pending = attempt
            sendError = null
            val sent = post(body, attempt.id.removePrefix("pending-"), target)
            history = history?.copy(messages = merge(listOf(sent)))
            confirmed(attempt)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (e is ApiException && e.code in listOf("ticket_closed", "chat_closed")) {
                closed = true
                pending = null
            } else sendError = friendlyNetworkError(e)
        } finally {
            sending = false
        }
    }
}

@Composable
private fun OrderChatScreen(
    targetId: String, orderCode: String, onBack: () -> Unit, note: String?, support: Boolean, closed: Boolean,
) {
    val scope = rememberCoroutineScope()
    val cache = remember { ApiClient.chatHistory }
    val chat = remember {
        Conversation(
            support, closed, if (support) null else cache[targetId],
            fetch = { after, id ->
                if (support) ticketHistory(targetId) else ApiClient.fetchChatMessages(targetId, after, id)
            },
            post = { text, key, vendor ->
                if (support) ApiClient.sendSupportMessage(targetId, text)
                else ApiClient.sendChatMessage(targetId, text, key, vendor)
            },
        )
    }
    val owner = LocalLifecycleOwner.current
    var reload by remember { mutableIntStateOf(0) }
    LaunchedEffect(owner, reload) {
        owner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                if (!chat.sending) chat.refresh()
                delay(5_000)
            }
        }
    }
    val history = chat.history
    if (!support && history != null && !chat.sending) {
        SideEffect { cache[targetId] = history }
    }
    OrderChatContent(
        orderCode, onBack, note, history?.messages.orEmpty(), chat.pending,
        history?.vendors.orEmpty(), chat.vendor, { chat.vendor = it },
        chat.draft, { chat.draft = it }, { scope.launch { chat.send() } }, chat.sending,
        loading = history == null && chat.loadError == null,
        error = chat.loadError, onRetry = { reload++ }, closed = chat.closed,
        sendError = chat.sendError, limit = if (support) 4000 else 1000,
    )
}

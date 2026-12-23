package com.foodbuzz.ui

import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.WindowManager
import androidx.activity.ComponentDialog
import androidx.compose.runtime.*
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalContext
import androidx.core.view.WindowCompat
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

internal enum class ChatWorkspace(val role: String) {
    Customer("customer"), Rider("rider"), Shop("restaurant")
}

@Composable
internal fun OrderChatDialog(
    workspace: ChatWorkspace,
    targetId: String?,
    orderCode: String,
    onDismiss: () -> Unit,
    note: String? = null,
    isActive: Boolean = true,
) {
    if (targetId != null && isActive) ConversationDialog(targetId, orderCode, onDismiss, note, workspace = workspace)
}

@Composable
internal fun ConversationDialog(
    targetId: String,
    orderCode: String,
    onDismiss: () -> Unit,
    note: String?,
    support: Boolean = false,
    closed: Boolean = false,
    workspace: ChatWorkspace = ChatWorkspace.Customer,
) {
    val context = LocalContext.current
    val parent = rememberCompositionContext()
    val owner = LocalLifecycleOwner.current
    val dismiss by rememberUpdatedState(onDismiss)
    val content by rememberUpdatedState<@Composable () -> Unit> {
        // Pause polling when the host activity goes into the background.
        CompositionLocalProvider(LocalLifecycleOwner provides owner) {
            key(targetId, support, workspace) {
                OrderChatScreen(targetId, orderCode, dismiss, note, support, closed, workspace)
            }
        }
    }
    // A floating Compose Dialog can measure taller than the visible display.
    // Use a non-floating window so the Scaffold and its insets share real bounds.
    DisposableEffect(context, parent) {
        val dialog = ComponentDialog(context, android.R.style.Theme_Material_Light_NoActionBar)
        val window = requireNotNull(dialog.window)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(0xFF4A0015.toInt()))
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        dialog.setOnCancelListener { dismiss() }
        dialog.setContentView(ComposeView(dialog.context).apply {
            setParentCompositionContext(parent)
            setContent { content() }
        })
        window.setLayout(MATCH_PARENT, MATCH_PARENT)
        dialog.show()
        onDispose { dialog.dismiss() }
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
    private val workspace: ChatWorkspace = ChatWorkspace.Customer,
    private val drafts: Drafts = Drafts(),
) {
    var history by mutableStateOf(cached)
        private set
    var vendor by mutableStateOf<String?>(null)
    // Draft, retry key and closed state belong to a recipient, not the order.
    internal class Drafts {
        val threads = mutableMapOf<String?, ThreadState>()
        var beforeSend = emptySet<String>()
    }

    internal class ThreadState {
        var text by mutableStateOf("")
        var pending by mutableStateOf<ChatMessage?>(null)
        var error by mutableStateOf<String?>(null)
        var closed by mutableStateOf(false)
    }
    private val current get() = drafts.threads.getOrPut(vendor) { ThreadState() }
    private val initiallyClosed = closedInitially
    var draft: String
        get() = current.text
        set(value) { current.text = value }
    var closed: Boolean
        get() = initiallyClosed || current.closed || history?.vendors?.any {
            it.vendorOrderId == vendor && it.status in listOf("cancelled", "rejected")
        } == true
        private set(value) { current.closed = value }
    var pending: ChatMessage?
        get() = current.pending
        private set(value) { current.pending = value }
    var sending by mutableStateOf(false)
        private set
    var loadError by mutableStateOf<String?>(null)
        private set
    var sendError: String?
        get() = current.error
        private set(value) { current.error = value }
    // Cached rows can include POST acknowledgements ahead of the poll cursor.
    private var cursor = cached?.cursor
    private var sendGeneration = 0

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
                // Older Workers ignore clientKey. Keep reconciling new rows
                // after a lost receipt, never an older identical reply.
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
        it.id !in drafts.beforeSend && it.isMine && it.body == attempt.body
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
                "pending-${UUID.randomUUID()}", "", workspace.role, body, System.currentTimeMillis(), true,
                threadKind = if (target == null) "order" else "vendor", vendorOrderId = target,
                vendorName = history?.vendors?.find { it.vendorOrderId == target }?.restaurantName,
            )
            drafts.beforeSend = history?.messages.orEmpty().mapTo(mutableSetOf()) { it.id }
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
    targetId: String, orderCode: String, onBack: () -> Unit, note: String?, support: Boolean, closed: Boolean, workspace: ChatWorkspace,
) {
    val scope = rememberCoroutineScope()
    val cache = remember { ApiClient.chatHistory }
    val requests = LocalRequests.current
    val chat = remember {
        Conversation(
            support, closed, if (support) null else cache[targetId],
            workspace = workspace,
            drafts = requests.drafts(support, targetId, workspace),
            fetch = { after, id ->
                if (support) ticketHistory(targetId) else ApiClient.fetchChatMessages(targetId, after, id)
            },
            post = { text, key, vendor ->
                if (support) ApiClient.sendSupportMessage(targetId, text, key)
                else ApiClient.sendChatMessage(targetId, workspace.role, text, key, vendor)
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
        history?.vendors.orEmpty(), chat.vendor, { if (!chat.sending) chat.vendor = it },
        chat.draft, { chat.draft = it }, { scope.launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) { chat.send() } }, chat.sending,
        loading = history == null && chat.loadError == null,
        error = chat.loadError, onRetry = { reload++ }, closed = chat.closed,
        workspace = workspace, sendError = chat.sendError, limit = if (support) 4000 else 1000,
    )
}

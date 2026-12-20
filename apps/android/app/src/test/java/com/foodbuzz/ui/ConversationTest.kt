package com.foodbuzz.ui

import com.foodbuzz.data.ChatFetchResult
import com.foodbuzz.data.ChatMessage
import com.foodbuzz.data.ApiException
import java.io.IOException
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class ConversationTest {
    private fun row(id: String, time: Long, mine: Boolean = false) =
        ChatMessage(id, "sender", if (mine) "customer" else "admin", "hello", time, mine)
    private fun page(vararg rows: ChatMessage) = ChatFetchResult(rows.toList(), emptyList())

    @Test fun reopeningChatRestoresDraftAndOriginalRetryKey() = runBlocking {
        val drafts = Conversation.Drafts()
        val keys = mutableListOf<String>()
        fun reopen() = Conversation(false, false, page(), { _, _ -> page() }, { _, key, _ ->
            keys.add(key)
            throw IOException()
        }, drafts = drafts)
        reopen().apply { draft = "At the gate" }.send()
        val next = reopen()
        assertEquals("At the gate", next.draft)
        next.send()
        assertEquals(2, keys.size)
        assertEquals(keys.first(), keys.last())
    }

    @Test fun pendingMessagesUseTheSendingWorkspaceBeforeTheReceiptArrives() = runBlocking {
        for (workspace in ChatWorkspace.entries) {
            val chat = Conversation(false, false, page(), { _, _ -> page() },
                { _, _, _ -> throw IOException() }, workspace)
            chat.draft = "Hello"
            chat.send()
            val pending = requireNotNull(chat.pending)
            assertEquals(workspace.role, pending.senderRole)
            assertEquals(workspace == ChatWorkspace.Customer, pending.customerSide)
            assertEquals(pending.customerSide, pending.copy(isMine = false).customerSide)
        }
    }

    @Test fun draftsAndRetriesStayWithTheirOwnShop() = runBlocking {
        val sent = mutableListOf<Pair<String?, String>>()
        val chat = Conversation(false, false, page(), { _, _ -> page() }, { body, key, target ->
            sent.add(target to key)
            if (target == "shop-a" && sent.size == 1) throw IOException()
            row(key, 42, true).copy(body = body, vendorOrderId = target)
        })
        chat.vendor = "shop-a"
        chat.draft = "No onions"
        chat.send()
        chat.vendor = "shop-b"
        assertEquals("", chat.draft)
        assertNull(chat.pending)
        chat.draft = "Green bananas"
        chat.vendor = null
        assertEquals("", chat.draft)
        chat.draft = "At the gate"
        chat.send()
        chat.vendor = "shop-a"
        assertEquals("No onions", chat.draft)
        chat.send()
        assertEquals(sent.first(), sent.last())
        assertEquals(listOf("shop-a", null, "shop-a"), sent.map { it.first })
        chat.vendor = "shop-b"
        assertEquals("Green bananas", chat.draft)
    }

    @Test fun pollCatchesUpWithoutSkippingRowsBeforeSendReceipt() = runBlocking {
        val cursors = mutableListOf<Pair<Long, String>>()
        val chat = Conversation(false, false, null, { time, id ->
            cursors.add(time to id)
            if (id == "") page(row("a", 1)) else page(row("b", 1), row("c", 2, true))
        }, { _, _, _ -> row("c", 2, true) })
        chat.refresh()
        chat.draft = "hello"
        chat.send()
        chat.refresh()
        assertEquals(listOf(0L to "", 1L to "a"), cursors)
        assertEquals(listOf("a", "b", "c"), chat.history!!.messages.map { it.id })
    }

    @Test fun secondTapBlockedAndRetryReusesKeyAndRecipient() = runBlocking {
        val keys = mutableListOf<String>()
        val finish = CompletableDeferred<Unit>()
        val chat = Conversation(false, false, page(), { _, _ -> page() }, { text, key, vendor ->
            assertEquals("first\nsecond", text)
            assertEquals("private", vendor)
            keys.add(key)
            finish.await()
            if (keys.size == 1) throw IOException()
            row("ok", 42, true)
        })
        chat.vendor = "private"
        chat.draft = "first\nsecond"
        val send = launch(start = CoroutineStart.UNDISPATCHED) { chat.send() }
        assertEquals(chat.draft, chat.pending?.body)
        chat.send()
        finish.complete(Unit)
        send.join()
        assertNotNull(chat.sendError)
        assertEquals("first\nsecond", chat.draft)
        chat.send()
        assertEquals(2, keys.size)
        assertEquals(keys.first(), keys.last())
        assertEquals("", chat.draft)
        assertNull(chat.pending)
    }

    @Test fun ticketRetryChecksForLostResponse() = runBlocking {
        var posts = 0
        val chat = Conversation(true, false, page(row("old", 1, true)), { _, _ ->
            page(row("old", 1, true), row("new", 2, true))
        }, { _, _, _ -> posts++; throw IOException() })
        chat.draft = "hello"
        chat.send()
        chat.send()
        assertEquals(1, posts)
        assertEquals(2, chat.history!!.messages.size)
        assertNull(chat.pending)
    }

    @Test fun ticketRetryReusesKeyWhenReceiptIsNotYetVisible() = runBlocking {
        val keys = mutableListOf<String>()
        val old = page(row("old", 1, true))
        val chat = Conversation(true, false, old, { _, _ -> old }, { _, key, _ ->
            keys.add(key)
            if (keys.size == 1) throw IOException()
            row("sent-${keys.size}", keys.size.toLong(), true)
        })
        chat.draft = "hello"
        chat.send()
        chat.send()
        assertEquals(keys[0], keys[1])
        assertTrue(keys[0].matches(Regex("[a-zA-Z0-9-]{8,100}")))
        assertNull(chat.pending)
        chat.draft = "hello"
        chat.send()
        assertNotEquals(keys[1], keys[2])
    }

    @Test fun staleTicketRefreshCannotReplaceConfirmedReply() = runBlocking {
        val gate = CompletableDeferred<Unit>()
        val chat = Conversation(true, false, page(), { _, _ ->
            gate.await()
            page()
        }, { _, _, _ -> row("receipt", 42, true) })
        val poll = launch(start = CoroutineStart.UNDISPATCHED) { chat.refresh() }
        chat.draft = "hello"
        chat.send()
        gate.complete(Unit)
        poll.join()
        assertEquals("receipt", chat.history!!.messages.single().id)
    }

    @Test fun historyDrainsFullPagesAndRetainsRowsOnPollFailure() = runBlocking {
        var calls = 0
        val chat = Conversation(false, false, null, { _, id ->
            when (++calls) {
                1 -> ChatFetchResult(List(100) { row("m$it", it.toLong()) }, emptyList())
                2 -> { assertEquals("m99", id); page(row("m100", 100)) }
                else -> throw IOException()
            }
        }, { _, _, _ -> error("unexpected POST") })
        chat.refresh()
        assertEquals(101, chat.history!!.messages.size)
        chat.refresh()
        assertNotNull(chat.loadError)
        assertEquals(101, chat.history!!.messages.size)
    }

    @Test fun firstLoadFailureRetryAndClosedTicket() = runBlocking {
        var attempts = 0
        val chat = Conversation(true, false, null, { _, _ ->
            if (++attempts == 1) throw IOException()
            page()
        }, { _, _, _ -> throw ApiException("ticket_closed") })
        chat.refresh()
        assertNotNull(chat.loadError)
        assertNull(chat.history)
        chat.refresh()
        assertNull(chat.loadError)
        assertTrue(chat.history!!.messages.isEmpty())
        chat.draft = "hello"
        chat.send()
        assertTrue(chat.closed)
        assertNull(chat.pending)
    }
}

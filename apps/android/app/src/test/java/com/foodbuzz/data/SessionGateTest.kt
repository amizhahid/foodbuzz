package com.foodbuzz.data

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class SessionGateTest {
    private val buyer = Session("old", "one", "buyer@example.test", "customer")
    private val updated = buyer.copy(accessToken = "new", refreshToken = "two")

    @Test fun concurrentUnauthorizedRequestsRotateOnlyOnce() = runBlocking {
        val gate = SessionGate().apply { replace(buyer) }
        val original = gate.current
        val release = CompletableDeferred<Unit>()
        var calls = 0
        val saved = mutableListOf<Session>()
        val waiting = List(8) {
            async(start = CoroutineStart.UNDISPATCHED) {
                gate.recover(original, {
                    calls++
                    release.await()
                    updated
                }) { saved.add(it) }
            }
        }
        release.complete(Unit)
        waiting.awaitAll().forEach { assertSame(updated, it?.session) }
        assertEquals(1, calls)
        assertEquals(listOf(updated), saved)
    }

    @Test fun lateRefreshCannotRestoreLogoutOrReplaceNewLogin() = runBlocking {
        val gate = SessionGate()
        for (replacement in listOf(null, Session("other", "next", "staff@example.test", "admin"))) {
            gate.replace(buyer)
            val original = gate.current
            val release = CompletableDeferred<Unit>()
            val waiting = async(start = CoroutineStart.UNDISPATCHED) {
                gate.recover(original, { release.await(); updated }) { error("Stale session persisted") }
            }
            gate.replace(replacement)
            release.complete(Unit)
            assertNull(waiting.await())
            assertSame(replacement, gate.current.session)
            assertNull(gate.recover(original, { error("Wrong account refresh") }) { error("Unexpected save") })
        }
    }
}

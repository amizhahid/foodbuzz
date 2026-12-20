package com.foodbuzz.data

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** A request can follow a token rotation, but never a logout or a different login. */
internal class SessionGate {
    class Snapshot(val generation: Long, val session: Session?)

    @Volatile var current = Snapshot(0, null)
        private set
    private val rotation = Mutex()

    @Synchronized
    fun replace(session: Session?): Session? {
        val previous = current
        current = Snapshot(previous.generation + 1, session)
        return previous.session
    }

    suspend fun recover(
        sent: Snapshot,
        refresh: suspend (Session) -> Session?,
        persist: (Session) -> Unit,
    ): Snapshot? = rotation.withLock {
        val active = current
        if (sent.generation != active.generation || sent.session == null) return@withLock null
        if (active !== sent) return@withLock active
        val next = refresh(sent.session) ?: return@withLock null
        synchronized(this) {
            if (current !== sent) null
            else {
                current = Snapshot(sent.generation, next)
                persist(next)
                current
            }
        }
    }
}

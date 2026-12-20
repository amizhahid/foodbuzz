package com.foodbuzz.ui

import android.content.Context
import androidx.compose.runtime.staticCompositionLocalOf
import java.security.MessageDigest
import java.util.UUID

internal val LocalRequests = staticCompositionLocalOf<PendingRequests> { error("Signed-in session required") }

/** Persist the retry key before dispatch, never the phone, address or payment details. */
internal class PendingRequests(context: Context, email: String) {
    // Draft text stays in memory and is discarded with the signed-in session.
    private val chats = mutableMapOf<Triple<Boolean, String, ChatWorkspace>, Conversation.Drafts>()
    fun drafts(support: Boolean, target: String, workspace: ChatWorkspace) =
        chats.getOrPut(Triple(support, target, workspace)) { Conversation.Drafts() }

    private fun digest(value: String) = MessageDigest.getInstance("SHA-256")
        .digest(value.toByteArray()).joinToString("") { "%02x".format(it) }
    private val prefs = context.getSharedPreferences("requests_${digest(email)}", Context.MODE_PRIVATE)

    @Synchronized
    fun begin(intent: String, candidate: String = UUID.randomUUID().toString()): String {
        val name = digest(intent)
        prefs.getString(name, null)?.let { return it }
        check(prefs.edit().putString(name, candidate).commit())
        return candidate
    }

    @Synchronized
    fun finish(intent: String, key: String) {
        val name = digest(intent)
        if (prefs.getString(name, null) == key) prefs.edit().remove(name).commit()
    }
}

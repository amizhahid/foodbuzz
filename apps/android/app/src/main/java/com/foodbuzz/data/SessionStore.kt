package com.foodbuzz.data

import android.content.Context

/**
 * Phase 1 token persistence in SharedPreferences.
 * TODO(Phase 1.5/security): move to EncryptedSharedPreferences before production release.
 */
class SessionStore(context: Context) {
    private val prefs = context.getSharedPreferences("foodbuzz_session", Context.MODE_PRIVATE)

    fun save(session: Session) {
        prefs.edit()
            .putString("accessToken", session.accessToken)
            .putString("refreshToken", session.refreshToken)
            .putString("email", session.email)
            .putString("role", session.role)
            .apply()
    }

    fun load(): Session? {
        val access = prefs.getString("accessToken", null) ?: return null
        val refresh = prefs.getString("refreshToken", null) ?: return null
        return Session(
            accessToken = access,
            refreshToken = refresh,
            email = prefs.getString("email", "").orEmpty(),
            role = prefs.getString("role", "customer").orEmpty(),
        )
    }

    fun clear() {
        prefs.edit().clear().apply()
    }
}

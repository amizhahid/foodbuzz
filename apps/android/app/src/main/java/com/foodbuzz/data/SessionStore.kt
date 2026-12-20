package com.foodbuzz.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import org.json.JSONArray

class SessionStore(context: Context) {
    private val prefs = context.getSharedPreferences("foodbuzz_session", Context.MODE_PRIVATE)
    private val alias = "foodbuzz.session.v1"

    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(alias, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
            init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
            generateKey()
        }
    }

    fun save(session: Session) {
        try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, key())
            val json = JSONArray(listOf(session.accessToken, session.refreshToken, session.email, session.role))
            val sealed = cipher.iv + cipher.doFinal(json.toString().toByteArray())
            prefs.edit().clear().putString("v1", Base64.encodeToString(sealed, Base64.NO_WRAP)).commit()
        } catch (_: Exception) {
            // Never fall back to writing plaintext when the keystore is unavailable.
            clear()
        }
    }

    fun load(): Session? {
        val value = prefs.getString("v1", null)
        if (value == null) {
            val access = prefs.getString("accessToken", null) ?: return null
            val refresh = prefs.getString("refreshToken", null) ?: return null.also { clear() }
            return Session(access, refresh, prefs.getString("email", "").orEmpty(),
                prefs.getString("role", "customer").orEmpty()).also(::save)
        }
        return try {
            val bytes = Base64.decode(value, Base64.NO_WRAP)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes, 0, 12))
            val json = JSONArray(String(cipher.doFinal(bytes, 12, bytes.size - 12), Charsets.UTF_8))
            Session(json.getString(0), json.getString(1), json.getString(2), json.getString(3))
        } catch (_: Exception) {
            clear()
            null
        }
    }

    fun clear() { prefs.edit().clear().commit() }
}

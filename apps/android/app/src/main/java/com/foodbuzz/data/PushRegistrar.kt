package com.foodbuzz.data

import android.content.Context
import com.foodbuzz.BuildConfig
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.messaging.FirebaseMessaging
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume

/**
 * Opt-in FCM registration (Phase 3). Inactive unless the build was configured with
 * -Pfirebase.enabled=true plus real project credentials (see BuildConfig fields).
 * With placeholder values every entry point is a no-op, so debug builds without a
 * Firebase project behave exactly as before.
 */
object PushRegistrar {
    private const val PREFS = "fb_push"
    private const val KEY_TOKEN = "token"

    fun initIfEnabled(context: Context): Boolean {
        if (!BuildConfig.FIREBASE_ENABLED) return false
        if (BuildConfig.FIREBASE_APP_ID == "placeholder" || BuildConfig.FIREBASE_API_KEY == "placeholder") {
            return false
        }
        return try {
            if (FirebaseApp.getApps(context).isEmpty()) {
                FirebaseApp.initializeApp(
                    context,
                    FirebaseOptions.Builder()
                        .setApiKey(BuildConfig.FIREBASE_API_KEY)
                        .setApplicationId(BuildConfig.FIREBASE_APP_ID)
                        .setProjectId(BuildConfig.FIREBASE_PROJECT_ID)
                        .setGcmSenderId(BuildConfig.FIREBASE_GCM_SENDER_ID)
                        .build(),
                )
            }
            true
        } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
            false
        }
    }

    fun saveToken(context: Context, token: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY_TOKEN, token).apply()
    }

    fun storedToken(context: Context): String? =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_TOKEN, null)

    suspend fun registerCurrentToken(context: Context) = withContext(Dispatchers.IO) {
        if (!initIfEnabled(context)) return@withContext
        val token = fetchToken() ?: return@withContext
        saveToken(context, token)
        if (ApiClient.accessToken != null) {
            runCatching { ApiClient.registerDevice(token) }
        }
    }

    suspend fun registerStoredToken(context: Context) = withContext(Dispatchers.IO) {
        if (!initIfEnabled(context)) return@withContext
        val token = storedToken(context) ?: return@withContext
        if (ApiClient.accessToken != null) {
            runCatching { ApiClient.registerDevice(token) }
        }
    }

    private suspend fun fetchToken(): String? = suspendCancellableCoroutine { cont ->
        FirebaseMessaging.getInstance().token.addOnCompleteListener { task ->
            if (cont.isActive) {
                cont.resume(if (task.isSuccessful) task.result else null)
            }
        }
    }
}

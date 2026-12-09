package com.foodbuzz.data

import com.foodbuzz.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

data class Session(
    val accessToken: String,
    val refreshToken: String,
    val email: String,
    val role: String,
)

/**
 * Phase 0 API client (OkHttp + org.json, no extra serialization dependency).
 * Base URL comes from BuildConfig.API_BASE_URL (see app/build.gradle.kts).
 */
object AuthApi {

    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()

    private val jsonMedia = "application/json; charset=utf-8".toMediaType()

    private suspend fun post(path: String, body: JSONObject): JSONObject = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url(BuildConfig.API_BASE_URL.trimEnd('/') + path)
            .post(body.toString().toRequestBody(jsonMedia))
            .build()
        client.newCall(request).execute().use { response ->
            val text = response.body?.string().orEmpty()
            val json = runCatching { JSONObject(text) }.getOrElse { JSONObject() }
            if (!response.isSuccessful) {
                throw IOException(json.optString("error").ifBlank { "HTTP ${response.code}" })
            }
            json
        }
    }

    /** Returns the dev-only OTP code when the API runs in ALLOW_DEV_OTP mode, else null. */
    suspend fun requestOtp(email: String): String? {
        val json = post("/v1/auth/email/otp/request", JSONObject().put("email", email))
        return json.optString("devCode").ifBlank { null }
    }

    suspend fun verifyOtp(email: String, code: String): Session {
        val json = post(
            "/v1/auth/email/otp/verify",
            JSONObject().put("email", email).put("code", code),
        )
        val user = json.optJSONObject("user") ?: JSONObject()
        return Session(
            accessToken = json.getString("accessToken"),
            refreshToken = json.getString("refreshToken"),
            email = user.optString("email", email),
            role = user.optString("role", "customer"),
        )
    }

    /** Phase 0 smoke check: restaurant names from the public browse endpoint. */
    suspend fun fetchRestaurantNames(): List<String> = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url(BuildConfig.API_BASE_URL.trimEnd('/') + "/v1/restaurants")
            .get()
            .build()
        client.newCall(request).execute().use { response ->
            val text = response.body?.string().orEmpty()
            val items = JSONObject(text).optJSONArray("items") ?: return@withContext emptyList()
            List(items.length()) { i -> items.optJSONObject(i)?.optString("name").orEmpty() }
                .filter { it.isNotBlank() }
        }
    }
}

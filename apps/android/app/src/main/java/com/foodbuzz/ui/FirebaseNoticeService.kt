package com.foodbuzz.ui

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import com.foodbuzz.MainActivity
import com.foodbuzz.R
import com.foodbuzz.data.ApiClient
import com.foodbuzz.data.PushRegistrar
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * FCM service (Phase 3, opt-in via PushRegistrar's Firebase config).
 * Shows order-update notifications and keeps the device token registered.
 */
class FirebaseNoticeService : FirebaseMessagingService() {

    override fun onNewToken(token: String) {
        PushRegistrar.saveToken(applicationContext, token)
        if (ApiClient.accessToken != null) {
            CoroutineScope(Dispatchers.IO).launch {
                runCatching { ApiClient.registerDevice(token) }
            }
        }
    }

    override fun onMessageReceived(message: RemoteMessage) {
        val title = message.notification?.title ?: message.data["title"] ?: "FoodBuzz"
        val body = message.notification?.body ?: message.data["body"] ?: ""
        val language = if (Build.VERSION.SDK_INT < 33)
            getSharedPreferences("foodbuzz_display", MODE_PRIVATE).getString("language", null) else null
        val localized = language?.let {
            val config = android.content.res.Configuration(resources.configuration)
            config.setLocale(java.util.Locale.forLanguageTag(it))
            createConfigurationContext(config).resources
        } ?: resources
        val text = noticeText(localized, message.data["type"].orEmpty(), title, body)
        showNotification(text.first, text.second, message.data["noticeId"])
    }

    private fun showNotification(title: String, body: String, noticeId: String?) {
        try {
            val manager = getSystemService(NotificationManager::class.java) ?: return
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                manager.createNotificationChannel(
                    NotificationChannel("orders", getString(R.string.order_updates), NotificationManager.IMPORTANCE_DEFAULT),
                )
            }
            val intent = Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                putExtra("noticeId", noticeId)
            }
            val pendingIntent = PendingIntent.getActivity(
                this,
                noticeId.hashCode(),
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            val notification = NotificationCompat.Builder(this, "orders")
                .setSmallIcon(R.drawable.ic_launcher_monochrome)
                .setColor(getColor(R.color.burgundy))
                .setStyle(NotificationCompat.BigTextStyle().bigText(body))
                .setCategory(NotificationCompat.CATEGORY_STATUS)
                .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                .setContentTitle(title)
                .setContentText(body)
                .setAutoCancel(true)
                .setContentIntent(pendingIntent)
                .build()
            manager.notify(System.currentTimeMillis().toInt(), notification)
        } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
            // Notifications are best-effort (e.g. permission denied on Android 13+).
        }
    }
}

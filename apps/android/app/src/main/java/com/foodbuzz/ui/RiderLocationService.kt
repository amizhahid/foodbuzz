package com.foodbuzz.ui

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.foodbuzz.R
import com.foodbuzz.data.ApiClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

/**
 * Foreground location service with two modes:
 * - Delivery mode (order id set): started when the rider confirms
 *   "On the way"; posts GPS fixes (~7s / 10m) so the customer sees the
 *   rider move. Stops when the order leaves on_the_way, the session ends
 *   (token cleared), or permission is revoked.
 * - Availability mode (order id null): started while the rider is online
 *   but idle; pings POST /v1/rider/location (~30s / 25m, no order) purely
 *   to keep the rider's dispatch freshness (last_seen_at) alive so
 *   ranking keeps offering this rider orders. Without it, an idle-online
 *   rider silently turns ineligible ~2 minutes after toggling online.
 * A visible low-priority notification runs for the whole period, per
 * Android foreground-service rules.
 */
class RiderLocationService : Service() {

    companion object {
        private const val EXTRA_ORDER_ID = "order_id"
        private const val CHANNEL_ID = "delivery_tracking"
        private const val NOTIFICATION_ID = 4201
        private const val MIN_INTERVAL_MS = 7_000L
        private const val MIN_DISTANCE_M = 10f
        private const val AVAIL_INTERVAL_MS = 30_000L
        private const val AVAIL_DISTANCE_M = 25f

        /** Latest fix sent (or attempted) — the rider detail map previews from this. */
        val latestFix = MutableStateFlow<Pair<Double, Double>?>(null)

        /** First backend-accepted fix — drives the rider's "live" indicator. */
        val acceptedFix = MutableStateFlow<Pair<Double, Double>?>(null)

        /** True when every device location provider is currently disabled. */
        val gpsDisabled = MutableStateFlow(false)

        fun start(context: Context, orderId: String) {
            val intent = Intent(context, RiderLocationService::class.java)
                .putExtra(EXTRA_ORDER_ID, orderId)
            ContextCompat.startForegroundService(context, intent)
        }

        /** Availability mode: keep last_seen fresh while online-idle (no order). */
        fun startAvailability(context: Context) {
            val intent = Intent(context, RiderLocationService::class.java)
                .putExtra(EXTRA_ORDER_ID, null as String?)
            ContextCompat.startForegroundService(context, intent)
        }

        fun stop(context: Context) {
            acceptedFix.value = null
            gpsDisabled.value = false
            latestFix.value = null
            context.stopService(Intent(context, RiderLocationService::class.java))
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var locationManager: LocationManager? = null
    private var orderId: String? = null
    private var lastSentLat = 0.0
    private var lastSentLng = 0.0
    private var lastSentAtMs = 0L
    private var hasSent = false

    private val listener = object : LocationListener {
        override fun onLocationChanged(location: Location) {
            maybeSend(location.latitude, location.longitude, location.time)
        }

        override fun onLocationChanged(locations: List<Location>) {
            locations.forEach { onLocationChanged(it) }
        }

        override fun onProviderEnabled(provider: String) = refreshGpsDisabledState()
        override fun onProviderDisabled(provider: String) = refreshGpsDisabledState()
        override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // An explicit extra (even null) is a mode switch; absent extra keeps
        // the current mode (system restart redelivery).
        val newOrderId = if (intent?.hasExtra(EXTRA_ORDER_ID) == true) {
            intent.getStringExtra(EXTRA_ORDER_ID)
        } else {
            orderId
        }
        orderId = newOrderId
        startForegroundWithNotification()
        if (!hasLocationPermission(this)) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (locationManager == null) {
            startUpdates()
        } else {
            restartUpdates()
        }
        // Immediate position so the customer marker appears without waiting
        // for the first live fix.
        deviceLastLocation(this)?.let { (lat, lng) ->
            sendFix(lat, lng, System.currentTimeMillis(), force = true)
        }
        return START_STICKY
    }

    override fun onDestroy() {
        locationManager?.removeUpdates(listener)
        locationManager = null
        scope.cancel()
        super.onDestroy()
    }

    private fun refreshGpsDisabledState() {
        val manager = locationManager ?: return
        gpsDisabled.value = !listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER).any { provider ->
            runCatching { manager.isProviderEnabled(provider) }.getOrDefault(false)
        }
    }

    private fun startUpdates() {
        val manager = getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return
        locationManager = manager
        registerWithMode(manager)
        refreshGpsDisabledState()
    }

    private fun restartUpdates() {
        val manager = locationManager ?: return
        runCatching { manager.removeUpdates(listener) }
        registerWithMode(manager)
        refreshGpsDisabledState()
    }

    private fun registerWithMode(manager: LocationManager) {
        val avail = orderId == null
        val minTime = if (avail) AVAIL_INTERVAL_MS else MIN_INTERVAL_MS
        val minDist = if (avail) AVAIL_DISTANCE_M else MIN_DISTANCE_M
        for (provider in listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)) {
            runCatching {
                if (manager.isProviderEnabled(provider)) {
                    manager.requestLocationUpdates(provider, minTime, minDist, listener)
                }
            }
        }
    }

    private fun maybeSend(lat: Double, lng: Double, fixTimeMs: Long) {
        if (hasSent) {
            if (fixTimeMs <= lastSentAtMs) return // stale/out-of-order fix
            val result = FloatArray(1)
            Location.distanceBetween(lastSentLat, lastSentLng, lat, lng, result)
            val movedM = result[0]
            val elapsedMs = fixTimeMs - lastSentAtMs
            if (movedM < MIN_DISTANCE_M && elapsedMs < MIN_INTERVAL_MS) return // unchanged — skip
        }
        sendFix(lat, lng, fixTimeMs, force = false)
    }

    private fun sendFix(lat: Double, lng: Double, fixTimeMs: Long, force: Boolean) {
        // Null orderId = availability ping (updates dispatch freshness only).
        val oid = orderId
        if (ApiClient.accessToken == null) {
            // Session ended (logout) — never keep tracking without an account.
            stopSelf()
            return
        }
        if (hasSent && !force && fixTimeMs <= lastSentAtMs) return
        hasSent = true
        lastSentLat = lat
        lastSentLng = lng
        lastSentAtMs = fixTimeMs
        latestFix.value = lat to lng
        scope.launch {
            runCatching { ApiClient.postRiderLocation(lat, lng, oid, fixTimeMs) }
                .onSuccess { acceptedFix.value = lat to lng }
            // Network failures are transient: the next fix retries naturally.
        }
    }

    private fun startForegroundWithNotification() {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.tracking),
                NotificationManager.IMPORTANCE_LOW,
            ).apply { description = tr(R.string.msg_shows_while_your_live_location_is_shared_with_the_cu, "Shows while your live location is shared with the customer during a delivery") }
            manager.createNotificationChannel(channel)
        }
        val notification: Notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_monochrome)
            .setColor(getColor(R.color.burgundy))
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setContentTitle(getString(if (orderId == null) R.string.rider_online else R.string.rider_active))
            .setContentText(
                if (orderId == null) {
                    getString(R.string.sharing_nearby)
                } else {
                    getString(R.string.sharing_customer)
                },
            )
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }
}

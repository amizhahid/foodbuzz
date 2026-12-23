package com.foodbuzz.data

import android.content.Context
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import com.foodbuzz.ui.deviceLastLocation
import com.foodbuzz.ui.hasLocationPermission
import com.foodbuzz.ui.isDeviceLocationEnabled
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/**
 * Shared, observable delivery-location state for the customer experience.
 *
 * Two deliberately separate inputs:
 *  - [DeliveryLocationState.selectedAddress]: the saved address chosen by the
 *    user (backend default). GPS changes NEVER overwrite it.
 *  - device GPS fix: used for discovery only when no saved address exists.
 *
 * Home and other customer screens collect [state] instead of keeping stale
 * local copies, so enabling Location Services, returning from Settings, or
 * saving/selecting an address updates every observer immediately — no app
 * restart. Account change clears the selected address (never leaks across
 * accounts); the device fix is device-level and may persist.
 */
data class DeliveryLocationState(
    val guestPin: Pair<Double, Double>? = null,
    val selectedAddress: Address? = null,
    val deviceLat: Double? = null,
    val deviceLng: Double? = null,
    val permissionGranted: Boolean = false,
    val servicesEnabled: Boolean = false,
    val detecting: Boolean = false,
    val lastUpdatedAtMs: Long = 0L,
) {
    /** Never mix partial coordinates or suggest a saved account address to a guest. */
    val guestPickerPin: Pair<Double, Double>?
        get() = guestPin ?: if (deviceLat != null && deviceLng != null) deviceLat to deviceLng else null

    /** Saved address coordinates win; device GPS is the fallback. */
    val effectiveLat: Double? get() = selectedAddress?.lat ?: guestPin?.first ?: deviceLat
    val effectiveLng: Double? get() = selectedAddress?.lng ?: guestPin?.second ?: deviceLng

    /** Null-ish literals ("null"/"undefined" from JSON round-trips) count as absent — never displayable. */
    private fun String?.clean(): String? = this?.takeIf {
        it.isNotBlank() && !it.equals("null", ignoreCase = true) && !it.equals("undefined", ignoreCase = true)
    }

    val effectiveArea: String?
        get() = selectedAddress?.let {
            it.area.clean()
                ?: it.addressText.clean()?.substringBefore(",")?.trim()?.take(28)?.ifBlank { null }
        }

    /**
     * Header location text. Saved label → saved area → saved address text;
     * device fix → "Current location"; nothing yet → an explicit prompt.
     * Never a literal "null"/"undefined" and never a guessed city.
     */
    val label: String
        get() = selectedAddress?.let {
            it.label.clean()
                ?: it.area.clean()
                ?: it.addressText.clean()?.take(28)
        } ?: if (deviceLat != null && deviceLng != null) "Current location" else "Select your location"
}

object DeliveryLocationStore {
    val state = MutableStateFlow(DeliveryLocationState())

    /** Authoritative refresh from the backend (default address wins). Never throws. */
    suspend fun refreshFromBackend() {
        val list = runCatching { ApiClient.fetchAddresses() }.getOrNull() ?: return
        val selected = list.firstOrNull { it.isDefault } ?: list.firstOrNull()
        state.value = state.value.copy(
            selectedAddress = selected,
            lastUpdatedAtMs = System.currentTimeMillis(),
        )
    }

    /** Call after the backend confirms a create. Instant local update, then authoritative refresh. */
    suspend fun onAddressSaved(address: Address) {
        val cur = state.value.selectedAddress
        val selected = when {
            address.isDefault -> address
            cur == null -> address
            else -> cur
        }
        state.value = state.value.copy(
            selectedAddress = selected,
            lastUpdatedAtMs = System.currentTimeMillis(),
        )
        refreshFromBackend()
    }

    /** Call after the backend confirms a delete, then re-resolve the default. */
    suspend fun onAddressDeleted(addressId: String) {
        if (state.value.selectedAddress?.id == addressId) {
            state.value = state.value.copy(
                selectedAddress = null,
                lastUpdatedAtMs = System.currentTimeMillis(),
            )
        }
        refreshFromBackend()
    }

    /** Logout / account switch: selected address must never leak across accounts. */
    fun resetForAccountChange() {
        val cur = state.value
        state.value = DeliveryLocationState(
            deviceLat = cur.deviceLat,
            deviceLng = cur.deviceLng,
            permissionGranted = cur.permissionGranted,
            servicesEnabled = cur.servicesEnabled,
            lastUpdatedAtMs = cur.lastUpdatedAtMs,
        )
    }

    /**
     * Recheck services + permission and fetch a fresh device fix. Lifecycle
     * callers invoke this on ON_RESUME (e.g. returning from Location
     * Settings). Never touches the selected saved address. Never throws.
     */
    suspend fun detectDeviceLocation(context: Context) {
        val services = isDeviceLocationEnabled(context)
        val permitted = hasLocationPermission(context)
        state.value = state.value.copy(servicesEnabled = services, permissionGranted = permitted)
        if (!services || !permitted) return
        state.value = state.value.copy(detecting = true)
        try {
            val fix = freshFix(context) ?: deviceLastLocation(context)
            if (fix != null) {
                state.value = state.value.copy(
                    deviceLat = fix.first,
                    deviceLng = fix.second,
                    lastUpdatedAtMs = System.currentTimeMillis(),
                )
            }
        } catch (_: Exception) {
            // Detection is best-effort: keep any saved address untouched.
        } finally {
            state.value = state.value.copy(detecting = false)
        }
    }

    // Explicit delivery requests must not silently reuse an old cached position.
    internal suspend fun freshFix(context: Context): Pair<Double, Double>? =
        withContext(Dispatchers.Main) {
            val manager = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
                ?: return@withContext null
            var listenerRef: LocationListener? = null
            try {
                withTimeoutOrNull(8_000) {
                    suspendCancellableCoroutine<Pair<Double, Double>?> { cont ->
                        val listener = object : LocationListener {
                            override fun onLocationChanged(location: Location) {
                                if (cont.isActive) cont.resume(location.latitude to location.longitude)
                            }
                            override fun onProviderEnabled(provider: String) = Unit
                            override fun onProviderDisabled(provider: String) = Unit
                            override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit
                        }
                        listenerRef = listener
                        var requested = false
                        for (provider in listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)) {
                            val ok = runCatching {
                                if (manager.isProviderEnabled(provider)) {
                                    manager.requestLocationUpdates(provider, 0L, 0f, listener)
                                    true
                                } else {
                                    false
                                }
                            }.getOrDefault(false)
                            if (ok) requested = true
                        }
                        if (!requested && cont.isActive) cont.resume(null)
                        cont.invokeOnCancellation {
                            runCatching { manager.removeUpdates(listener) }
                        }
                    }
                }
            } finally {
                listenerRef?.let { runCatching { manager.removeUpdates(it) } }
            }
        }
}

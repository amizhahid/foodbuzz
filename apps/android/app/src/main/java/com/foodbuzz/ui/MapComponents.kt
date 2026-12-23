package com.foodbuzz.ui

import com.foodbuzz.R
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import android.content.Context
import android.view.MotionEvent
import android.widget.FrameLayout
import com.foodbuzz.BuildConfig
import org.maplibre.android.MapLibre
import org.maplibre.android.annotations.Marker
import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.key
import androidx.compose.ui.res.stringResource
import com.foodbuzz.data.DeliveryLocationStore
import org.maplibre.android.annotations.MarkerOptions
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView

/**
 * Touch-claiming wrapper for the map: a gesture that starts inside the map
 * belongs to the map (pan/zoom), so the surrounding scroll container must
 * not intercept it. Claims the sequence on ACTION_DOWN via
 * requestDisallowInterceptTouchEvent(true) and releases it on UP/CANCEL,
 * restoring normal page scrolling for touches outside the map.
 */
private class MapTouchFrame(context: Context) : FrameLayout(context) {
    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean = false

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> parent?.requestDisallowInterceptTouchEvent(true)
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL ->
                parent?.requestDisallowInterceptTouchEvent(false)
        }
        return super.dispatchTouchEvent(ev)
    }
}

/**
 * Shared MapLibre host: creates the MapView, forwards lifecycle events (RN-style
 * bugs around onResume/onDestroy are the common crash source), and invokes
 * [onMapReady] once the style (BuildConfig.MAP_STYLE_URL) has loaded.
 */
@Composable
private fun MapHost(
    modifier: Modifier = Modifier,
    onMapReady: (MapLibreMap) -> Unit,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val currentOnReady by rememberUpdatedState(onMapReady)

    val mapView = remember {
        MapLibre.getInstance(context)
        MapView(context).apply { onCreate(null) }
    }

    DisposableEffect(lifecycleOwner, mapView) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> mapView.onStart()
                Lifecycle.Event.ON_RESUME -> mapView.onResume()
                Lifecycle.Event.ON_PAUSE -> mapView.onPause()
                Lifecycle.Event.ON_STOP -> mapView.onStop()
                Lifecycle.Event.ON_DESTROY -> mapView.onDestroy()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    LaunchedEffect(mapView) {
        mapView.getMapAsync { map ->
            map.setStyle(BuildConfig.MAP_STYLE_URL) {
                currentOnReady(map)
            }
        }
    }

    val touchFrame = remember(mapView) {
        MapTouchFrame(context).apply {
            addView(mapView, android.widget.FrameLayout.LayoutParams(android.widget.FrameLayout.LayoutParams.MATCH_PARENT, android.widget.FrameLayout.LayoutParams.MATCH_PARENT))
        }
    }

    AndroidView(factory = { touchFrame }, modifier = modifier)
}

/** Changing the manual selection cancels any pending GPS result. */
@Composable
internal fun CurrentLocationButton(selection: Pair<*, *>?, onLocated: (Double, Double) -> Unit) = key(selection) {
    val context = LocalContext.current
    var locating by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<Int?>(null) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (hasLocationPermission(context)) locating = true else message = R.string.delivery_permission_denied
    }
    LaunchedEffect(locating) {
        if (!locating) return@LaunchedEffect
        if (!isDeviceLocationEnabled(context)) {
            message = R.string.delivery_location_off
        } else {
            val fix = DeliveryLocationStore.freshFix(context)
            if (fix == null) message = R.string.delivery_location_failed else onLocated(fix.first, fix.second)
        }
        locating = false
    }
    OutlinedButton(
        modifier = Modifier.fillMaxWidth(),
        enabled = !locating,
        onClick = {
            message = null
            if (hasLocationPermission(context)) locating = true
            else permission.launch(arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION))
        },
    ) {
        Text(stringResource(if (locating) R.string.msg_detecting_location else R.string.current_location))
    }
    message?.let { Text(stringResource(it), color = Buzz.error) }
}

/** The fallback city centers the map but must never masquerade as a delivery pin. */
@Composable
fun MapPinPicker(
    selection: Pair<Double, Double>?,
    onPinSelected: (lat: Double, lng: Double) -> Unit,
) {
    var ready by remember { mutableStateOf<MapLibreMap?>(null) }
    val currentOnPin by rememberUpdatedState(onPinSelected)

    MapHost(
        modifier = Modifier
            .fillMaxWidth()
            .height(240.dp)
            .clip(RoundedCornerShape(16.dp)),
    ) { map ->
        val start = LatLng(selection?.first ?: 23.239157, selection?.second ?: 90.680671)
        map.cameraPosition = CameraPosition.Builder().target(start).zoom(15.0).build()
        ready = map
        map.addOnMapClickListener { latLng ->
            currentOnPin(latLng.latitude, latLng.longitude)
            true
        }
        var movingByHand = false
        map.addOnCameraMoveStartedListener { reason ->
            movingByHand = reason == MapLibreMap.OnCameraMoveStartedListener.REASON_API_GESTURE
        }
        map.addOnCameraIdleListener {
            if (movingByHand) {
                movingByHand = false
                map.cameraPosition.target?.let { currentOnPin(it.latitude, it.longitude) }
            }
        }
    }
    DisposableEffect(ready, selection) {
        val map = ready
        val marker = if (map != null && selection != null) {
            val target = LatLng(selection.first, selection.second)
            map.cameraPosition = CameraPosition.Builder(map.cameraPosition).target(target).build()
            map.addMarker(MarkerOptions().position(target))
        } else null
        onDispose { marker?.remove() }
    }
}

/**
 * Live tracking map: rider + customer markers. The rider marker follows
 * [riderLat]/[riderLng] updates (polling from the order screen).
 */
@Composable
fun TrackingMapView(
    riderLat: Double,
    riderLng: Double,
    customerLat: Double?,
    customerLng: Double?,
    modifier: Modifier = Modifier,
) {
    var map by remember { mutableStateOf<MapLibreMap?>(null) }
    var riderMarker by remember { mutableStateOf<Marker?>(null) }
    var customerMarker by remember { mutableStateOf<Marker?>(null) }

    MapHost(
        modifier = modifier
            .fillMaxWidth()
            .height(220.dp)
            .clip(RoundedCornerShape(16.dp)),
    ) { readyMap ->
        map = readyMap
        val centerLat = if (customerLat != null) (riderLat + customerLat) / 2 else riderLat
        val centerLng = if (customerLng != null) (riderLng + customerLng) / 2 else riderLng
        readyMap.cameraPosition = CameraPosition.Builder()
            .target(LatLng(centerLat, centerLng))
            .zoom(13.5)
            .build()
        riderMarker = readyMap.addMarker(
            MarkerOptions().position(LatLng(riderLat, riderLng)).title(tr(R.string.msg_rider, "Rider")),
        )
        if (customerLat != null && customerLng != null) {
            customerMarker = readyMap.addMarker(
                MarkerOptions().position(LatLng(customerLat, customerLng)).title(tr(R.string.msg_you, "You")),
            )
        }
    }

    LaunchedEffect(riderLat, riderLng, map) {
        val activeMap = map ?: return@LaunchedEffect
        val existing = riderMarker
        if (existing == null) {
            riderMarker = activeMap.addMarker(
                MarkerOptions().position(LatLng(riderLat, riderLng)).title(tr(R.string.msg_rider, "Rider")),
            )
            return@LaunchedEffect
        }
        // Smoothly animate the marker to the newest fix (~0.6s).
        val from = existing.position
        val startMs = withFrameMillis { it }
        val durationMs = 600f
        while (true) {
            val elapsed = withFrameMillis { it } - startMs
            val fraction = (elapsed / durationMs).coerceIn(0f, 1f)
            existing.setPosition(
                LatLng(
                    from.latitude + (riderLat - from.latitude) * fraction,
                    from.longitude + (riderLng - from.longitude) * fraction,
                ),
            )
            if (fraction >= 1f) break
        }
    }
}

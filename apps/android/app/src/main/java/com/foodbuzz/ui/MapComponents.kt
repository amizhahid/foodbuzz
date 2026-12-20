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

/**
 * Tap-to-drop-pin address picker for checkout. Tapping anywhere on the map
 * moves the marker and reports the new coordinates.
 */
@Composable
fun MapPinPicker(
    initialLat: Double,
    initialLng: Double,
    onPinSelected: (lat: Double, lng: Double) -> Unit,
) {
    var marker by remember { mutableStateOf<Marker?>(null) }
    val currentOnPin by rememberUpdatedState(onPinSelected)

    MapHost(
        modifier = Modifier
            .fillMaxWidth()
            .height(240.dp)
            .clip(RoundedCornerShape(16.dp)),
    ) { map ->
        val start = LatLng(initialLat, initialLng)
        map.cameraPosition = CameraPosition.Builder().target(start).zoom(15.0).build()
        marker = map.addMarker(MarkerOptions().position(start))
        map.addOnMapClickListener { latLng ->
            marker?.remove()
            marker = map.addMarker(MarkerOptions().position(latLng))
            currentOnPin(latLng.latitude, latLng.longitude)
            true
        }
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

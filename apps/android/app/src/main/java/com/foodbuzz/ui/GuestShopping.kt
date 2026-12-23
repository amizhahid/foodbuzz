package com.foodbuzz.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.foodbuzz.R
import com.foodbuzz.data.*
import kotlinx.coroutines.CancellationException

@Composable
internal fun GuestCartHandoff(email: String, onReady: (Boolean) -> Unit) {
    var checkout by rememberSaveable { mutableStateOf(GuestCart.checkout(email)) }
    var attempt by remember { mutableIntStateOf(0) }
    var error by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(attempt) {
        error = null
        try {
            GuestCart.merge(email)
            onReady(checkout)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = if (e is ApiException) friendlyError(e.code) else tr(R.string.guest_offline, "Check your connection and retry.")
        }
    }
    Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally) {
        Text(stringResource(R.string.guest_merging), style = MaterialTheme.typography.titleLarge)
        Spacer(Modifier.height(16.dp))
        val message = error
        if (message == null) CircularProgressIndicator(color = Maroon) else {
            Text(GuestCart.firstName(email))
            Text(message)
            Button(onClick = { error = null; attempt++ }) { Text(stringResource(R.string.retry)) }
            TextButton(onClick = {
                error = null
                checkout = false
                GuestCart.removeFirst(email)
                attempt++
            }) { Text(stringResource(R.string.guest_skip)) }
        }
    }
}

@Composable
internal fun GuestPin(onDismiss: () -> Unit) {
    // Freeze the preview so a background discovery refresh cannot move a pin under review.
    var pin by remember { mutableStateOf(DeliveryLocationStore.state.value.guestPickerPin) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.delivery_pick_pin)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                CurrentLocationButton(pin) { lat, lng -> pin = lat to lng }
                Text(stringResource(R.string.delivery_map_hint))
                MapPinPicker(pin) { lat, lng -> pin = lat to lng }
            }
        },
        confirmButton = {
            Button(enabled = pin != null, colors = ButtonDefaults.buttonColors(containerColor = Maroon), onClick = {
                DeliveryLocationStore.state.value = DeliveryLocationStore.state.value.copy(guestPin = pin)
                onDismiss()
            }) { Text(stringResource(R.string.guest_use_pin)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
internal fun GuestEstimate(cart: CartState, active: Boolean) {
    val location by DeliveryLocationStore.state.collectAsState()
    val lat = location.effectiveLat
    val lng = location.effectiveLng
    val stores = cart.businesses.map { it.restaurantId }
    var picker by remember { mutableStateOf(false) }
    var fee by remember(stores, lat, lng) { mutableStateOf<Int?>(null) }
    var error by remember(stores, lat, lng) { mutableStateOf<String?>(null) }
    LaunchedEffect(stores, lat, lng, active) {
        if (!active || lat == null || lng == null || stores.isEmpty()) return@LaunchedEffect
        error = null
        fee = null
        try {
            fee = ApiClient.guestFee(stores, lat, lng)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = if (e is ApiException) friendlyError(e.code) else tr(R.string.guest_offline, "Check your connection and retry.")
        }
    }
    TextButton(onClick = { picker = true }) { Text(stringResource(R.string.guest_pin_fee)) }
    if (picker) GuestPin { picker = false }
    error?.let { Text(it, color = Buzz.error) }
    fee?.let {
        Text(stringResource(R.string.guest_estimate, formatTaka(it), formatTaka(cart.subtotalPoisha + it)), color = Maroon)
    }
    Text(stringResource(R.string.guest_recheck), style = MaterialTheme.typography.bodySmall)
}

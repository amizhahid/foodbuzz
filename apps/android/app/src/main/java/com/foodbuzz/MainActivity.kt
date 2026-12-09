package com.foodbuzz

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.foodbuzz.data.ApiClient
import com.foodbuzz.data.Session
import com.foodbuzz.data.SessionStore
import com.foodbuzz.ui.CartScreen
import com.foodbuzz.ui.CheckoutScreen
import com.foodbuzz.ui.HomeScreen
import com.foodbuzz.ui.LoginScreen
import com.foodbuzz.ui.OrderDetailScreen
import com.foodbuzz.ui.OrdersScreen
import com.foodbuzz.ui.RestaurantScreen
import kotlinx.coroutines.launch

private sealed interface CustomerScreen {
    object Home : CustomerScreen
    data class Restaurant(val id: String, val name: String) : CustomerScreen
    object Cart : CustomerScreen
    object Checkout : CustomerScreen
    object Orders : CustomerScreen
    data class OrderDetail(val id: String) : CustomerScreen
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val sessionStore = SessionStore(this)
        val isRider = packageName.endsWith(".rider")
        val appTitle = if (isRider) "FoodBuzz Rider" else "FoodBuzz"

        setContent {
            MaterialTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    // Restore a persisted session (if any) as the initial state,
                    // apply its tokens before children make API calls, and
                    // persist rotated tokens on refresh.
                    val restoredSession = remember { sessionStore.load() }
                    var session by remember { mutableStateOf(restoredSession) }
                    var screen by remember { mutableStateOf<CustomerScreen>(CustomerScreen.Home) }
                    val scope = rememberCoroutineScope()

                    remember {
                        if (restoredSession != null) {
                            ApiClient.applySession(restoredSession)
                        }
                        ApiClient.onTokensRefreshed = { refreshed ->
                            val previous = sessionStore.load()
                            val merged = refreshed.copy(
                                email = refreshed.email.ifBlank { previous?.email.orEmpty() },
                                role = refreshed.role.ifBlank { previous?.role.orEmpty() },
                            )
                            sessionStore.save(merged)
                        }
                        true
                    }

                    fun logout() {
                        scope.launch {
                            runCatching { ApiClient.logout() }
                            sessionStore.clear()
                            session = null
                            screen = CustomerScreen.Home
                        }
                    }

                    val currentSession = session
                    if (currentSession == null) {
                        LoginScreen(appTitle = appTitle) { loggedIn ->
                            ApiClient.applySession(loggedIn)
                            sessionStore.save(loggedIn)
                            session = loggedIn
                            screen = CustomerScreen.Home
                        }
                    } else if (isRider) {
                        RiderPlaceholder(session = currentSession, onLogout = { logout() })
                    } else {
                        BackHandler(enabled = screen !is CustomerScreen.Home) {
                            screen = when (val s = screen) {
                                is CustomerScreen.Restaurant -> CustomerScreen.Home
                                is CustomerScreen.Cart -> CustomerScreen.Home
                                is CustomerScreen.Checkout -> CustomerScreen.Cart
                                is CustomerScreen.Orders -> CustomerScreen.Home
                                is CustomerScreen.OrderDetail -> CustomerScreen.Orders
                                else -> CustomerScreen.Home
                            }
                        }
                        when (val s = screen) {
                            is CustomerScreen.Home -> HomeScreen(
                                email = currentSession.email,
                                onOpenRestaurant = { screen = CustomerScreen.Restaurant(it.id, it.name) },
                                onOpenCart = { screen = CustomerScreen.Cart },
                                onOpenOrders = { screen = CustomerScreen.Orders },
                                onLogout = { logout() },
                            )
                            is CustomerScreen.Restaurant -> RestaurantScreen(
                                restaurantId = s.id,
                                onBack = { screen = CustomerScreen.Home },
                                onOpenCart = { screen = CustomerScreen.Cart },
                            )
                            is CustomerScreen.Cart -> CartScreen(
                                onBack = { screen = CustomerScreen.Home },
                                onBrowseRestaurants = { screen = CustomerScreen.Home },
                                onCheckout = { screen = CustomerScreen.Checkout },
                            )
                            is CustomerScreen.Checkout -> CheckoutScreen(
                                onBack = { screen = CustomerScreen.Cart },
                                onOrderPlaced = { orderId -> screen = CustomerScreen.OrderDetail(orderId) },
                            )
                            is CustomerScreen.Orders -> OrdersScreen(
                                onBack = { screen = CustomerScreen.Home },
                                onOpenOrder = { screen = CustomerScreen.OrderDetail(it) },
                            )
                            is CustomerScreen.OrderDetail -> OrderDetailScreen(
                                orderId = s.id,
                                onBack = { screen = CustomerScreen.Orders },
                            )
                        }
                    }
                }
            }
        }
    }
}

/** Rider app Phase 2 placeholder. Proves login + API connectivity for now. */
@Composable
private fun RiderPlaceholder(session: Session, onLogout: () -> Unit) {
    var names by remember { mutableStateOf<List<String>>(emptyList()) }
    var status by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()

    Column(modifier = Modifier.padding(24.dp)) {
        Text("FoodBuzz Rider (Phase 0)")
        Spacer(Modifier.height(8.dp))
        Text("Signed in as ${session.email} (${session.role})")
        Spacer(Modifier.height(8.dp))
        Text("Rider offers, navigation and earnings arrive in Phase 2.")
        Spacer(Modifier.height(16.dp))
        Button(onClick = {
            scope.launch {
                status = "Loading restaurants…"
                try {
                    names = ApiClient.fetchRestaurants().map { it.name }
                    status = if (names.isEmpty()) "No restaurants yet — run the seed." else "Connected to API ✓"
                } catch (e: Exception) {
                    status = "Error: ${e.message}"
                }
            }
        }) {
            Text("Test API connection")
        }
        Spacer(Modifier.height(12.dp))
        Text(status)
        names.forEach { name ->
            Spacer(Modifier.height(6.dp))
            Text("• $name")
        }
        Spacer(Modifier.height(16.dp))
        TextButton(onClick = onLogout) { Text("Logout") }
    }
}

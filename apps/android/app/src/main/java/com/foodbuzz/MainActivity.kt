package com.foodbuzz

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Shapes
import androidx.compose.material3.lightColorScheme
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.foodbuzz.data.ApiClient
import com.foodbuzz.data.PushRegistrar
import com.foodbuzz.data.Session
import com.foodbuzz.data.SessionStore
import com.foodbuzz.ui.AdminMobileScreen
import com.foodbuzz.ui.CartScreen
import com.foodbuzz.ui.CheckoutScreen
import com.foodbuzz.ui.HomeScreen
import com.foodbuzz.ui.LoginScreen
import com.foodbuzz.ui.LogoWordmark
import com.foodbuzz.ui.OrderDetailScreen
import com.foodbuzz.ui.OrdersScreen
import com.foodbuzz.ui.RestaurantMobileScreen
import com.foodbuzz.ui.RestaurantScreen
import com.foodbuzz.ui.RiderScreen
import kotlinx.coroutines.launch

private sealed interface CustomerScreen {
    object Home : CustomerScreen
    data class Restaurant(val id: String, val name: String) : CustomerScreen
    object Cart : CustomerScreen
    object Checkout : CustomerScreen
    object Orders : CustomerScreen
    data class OrderDetail(val id: String) : CustomerScreen
}

private enum class Workspace { Picker, Customer, Rider, Partner, Admin }

/**
 * One unified FoodBuzz app: after email-OTP login, the workspace picker shows
 * every service this account qualifies for (probed from the API — the server
 * still enforces permissions on every call).
 */
private val FoodBuzzColors = lightColorScheme(
    primary = androidx.compose.ui.graphics.Color(0xFFE85D04),
    onPrimary = androidx.compose.ui.graphics.Color.White,
    primaryContainer = androidx.compose.ui.graphics.Color(0xFFFFF1E6),
    onPrimaryContainer = androidx.compose.ui.graphics.Color(0xFF9A3B00),
    secondary = androidx.compose.ui.graphics.Color(0xFF171210),
    background = androidx.compose.ui.graphics.Color(0xFFFFFAF5),
    surface = androidx.compose.ui.graphics.Color.White,
    surfaceVariant = androidx.compose.ui.graphics.Color(0xFFF7EEE4),
    onSurface = androidx.compose.ui.graphics.Color(0xFF1F1A17),
    onSurfaceVariant = androidx.compose.ui.graphics.Color(0xFF6B6159),
    error = androidx.compose.ui.graphics.Color(0xFFB3261E),
)

private val FoodBuzzShapes = Shapes(
    extraSmall = androidx.compose.foundation.shape.RoundedCornerShape(8.dp),
    small = androidx.compose.foundation.shape.RoundedCornerShape(12.dp),
    medium = androidx.compose.foundation.shape.RoundedCornerShape(16.dp),
    large = androidx.compose.foundation.shape.RoundedCornerShape(20.dp),
    extraLarge = androidx.compose.foundation.shape.RoundedCornerShape(28.dp),
)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val sessionStore = SessionStore(this)

        setContent {
            MaterialTheme(colorScheme = FoodBuzzColors, shapes = FoodBuzzShapes) {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background,
                ) {
                    // Restore a persisted session (if any) as the initial state,
                    // apply its tokens before children make API calls, and
                    // persist rotated tokens on refresh.
                    val restoredSession = remember { sessionStore.load() }
                    var session by remember { mutableStateOf(restoredSession) }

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

                    val scope = rememberCoroutineScope()
                    fun logout() {
                        scope.launch {
                            runCatching { ApiClient.logout() }
                            sessionStore.clear()
                            session = null
                        }
                    }

                    // Register the FCM token once signed in (no-op unless Firebase is configured).
                    LaunchedEffect(session) {
                        if (session != null) {
                            PushRegistrar.registerCurrentToken(this@MainActivity.applicationContext)
                        }
                    }

                    val currentSession = session
                    if (currentSession == null) {
                        LoginScreen(appTitle = "FoodBuzz") { loggedIn ->
                            ApiClient.applySession(loggedIn)
                            sessionStore.save(loggedIn)
                            session = loggedIn
                        }
                    } else {
                        UnifiedShell(
                            session = currentSession,
                            onLogout = { logout() },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun UnifiedShell(session: Session, onLogout: () -> Unit) {
    var workspace by remember { mutableStateOf(Workspace.Picker) }
    var hasRider by remember { mutableStateOf(false) }
    var hasPartner by remember { mutableStateOf(false) }
    var isAdmin by remember { mutableStateOf(session.role == "admin") }
    var probing by remember { mutableStateOf(true) }

    LaunchedEffect(session.email) {
        runCatching { ApiClient.fetchMe() }
            .onSuccess { me -> if (me.role.isNotBlank()) isAdmin = me.role == "admin" }
        hasRider = runCatching { ApiClient.fetchRiderMe() }.isSuccess
        hasPartner = runCatching { ApiClient.fetchPartnerRestaurant() }.isSuccess
        probing = false
    }

    val backToPicker: () -> Unit = { workspace = Workspace.Picker }

    when (workspace) {
        Workspace.Picker -> WorkspacePicker(
            email = session.email,
            probing = probing,
            hasRider = hasRider,
            hasPartner = hasPartner,
            isAdmin = isAdmin,
            onOpen = { workspace = it },
            onLogout = onLogout,
        )
        Workspace.Customer -> CustomerShell(
            email = session.email,
            onLogout = onLogout,
            onSwitchWorkspace = backToPicker,
        )
        Workspace.Rider -> RiderScreen(
            email = session.email,
            onLogout = onLogout,
            onSwitchWorkspace = backToPicker,
        )
        Workspace.Partner -> RestaurantMobileScreen(
            email = session.email,
            onLogout = onLogout,
            onSwitchWorkspace = backToPicker,
        )
        Workspace.Admin -> AdminMobileScreen(
            email = session.email,
            onLogout = onLogout,
            onSwitchWorkspace = backToPicker,
        )
    }
}

@Composable
private fun WorkspacePicker(
    email: String,
    probing: Boolean,
    hasRider: Boolean,
    hasPartner: Boolean,
    isAdmin: Boolean,
    onOpen: (Workspace) -> Unit,
    onLogout: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
    ) {
        LogoWordmark(subtitle = "Signed in as $email", markSize = 54.dp)
        Spacer(Modifier.height(4.dp))
        Text("Choose a service", fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
        if (probing) {
            Spacer(Modifier.height(12.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(modifier = Modifier.size(18.dp))
                Spacer(Modifier.height(4.dp))
                Text("  Checking your services…", fontSize = 13.sp)
            }
        }
        Spacer(Modifier.height(16.dp))

        WorkspaceCard(
            icon = "🍔",
            title = "Order food",
            subtitle = "Browse restaurants, cart, live tracking",
            onClick = { onOpen(Workspace.Customer) },
        )
        WorkspaceCard(
            icon = "🚴",
            title = if (hasRider) "Deliver — Rider" else "Become a rider",
            subtitle = if (hasRider) "Assigned deliveries, navigation, earnings" else "Register your vehicle to start delivering",
            onClick = { onOpen(Workspace.Rider) },
        )
        WorkspaceCard(
            icon = "🏪",
            title = "Restaurant",
            subtitle = if (hasPartner) "Order board, menu, your riders" else "No restaurant linked to this account yet",
            onClick = { onOpen(Workspace.Partner) },
        )
        if (isAdmin) {
            WorkspaceCard(
                icon = "🛡️",
                title = "Admin",
                subtitle = "Payment verification, dispatch, riders, restaurants",
                onClick = { onOpen(Workspace.Admin) },
            )
        }

        Spacer(Modifier.height(24.dp))
        TextButton(onClick = onLogout, modifier = Modifier.align(Alignment.CenterHorizontally)) {
            Text("Logout")
        }
    }
}

@Composable
private fun WorkspaceCard(
    icon: String,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp)
            .clickable(onClick = onClick),
    ) {
        Row(
            modifier = Modifier.padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(52.dp)
                    .clip(CircleShape)
                    .background(Color(0xFFFFF1E6)),
                contentAlignment = Alignment.Center,
            ) {
                Text(icon, fontSize = 24.sp)
            }
            Spacer(Modifier.height(4.dp))
            Column(modifier = Modifier.weight(1f).padding(start = 14.dp)) {
                Text(title, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                Text(subtitle, fontSize = 13.sp)
            }
            Text("›", fontSize = 28.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun CustomerShell(
    email: String,
    onLogout: () -> Unit,
    onSwitchWorkspace: (() -> Unit)? = null,
) {
    var screen by remember { mutableStateOf<CustomerScreen>(CustomerScreen.Home) }
    var cartCount by remember { mutableStateOf(0) }

    LaunchedEffect(screen) {
        runCatching { cartCount = ApiClient.fetchCart().itemCount }
    }

    Scaffold(
        bottomBar = {
            NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
                NavigationBarItem(
                    selected = screen is CustomerScreen.Home,
                    onClick = { screen = CustomerScreen.Home },
                    icon = { Text("⌂", fontSize = 22.sp) },
                    label = { Text("Home") },
                )
                NavigationBarItem(
                    selected = screen is CustomerScreen.Cart || screen is CustomerScreen.Checkout,
                    onClick = { screen = CustomerScreen.Cart },
                    icon = {
                        BadgedBox(
                            badge = {
                                if (cartCount > 0) {
                                    Badge { Text("$cartCount") }
                                }
                            },
                        ) {
                            Text("🛒", fontSize = 20.sp)
                        }
                    },
                    label = { Text("Cart") },
                )
                NavigationBarItem(
                    selected = screen is CustomerScreen.Orders || screen is CustomerScreen.OrderDetail,
                    onClick = { screen = CustomerScreen.Orders },
                    icon = { Text("🧾", fontSize = 20.sp) },
                    label = { Text("Orders") },
                )
            }
        },
    ) { padding ->
        Box(modifier = Modifier.padding(padding)) {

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
            email = email,
            onOpenRestaurant = { screen = CustomerScreen.Restaurant(it.id, it.name) },
            onOpenCart = { screen = CustomerScreen.Cart },
            onOpenOrders = { screen = CustomerScreen.Orders },
            onLogout = onLogout,
            onSwitchWorkspace = onSwitchWorkspace,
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

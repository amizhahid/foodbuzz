package com.foodbuzz

import com.foodbuzz.ui.PandaPinkDark
import com.foodbuzz.R
import com.foodbuzz.ui.Maroon
import com.foodbuzz.ui.MaroonGradient
import com.foodbuzz.ui.CreamBg
import android.Manifest
import android.content.Context
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Badge
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.SpanStyle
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
import com.foodbuzz.ui.LocationExplainer
import com.foodbuzz.ui.LogoMark
import com.foodbuzz.ui.BrandLoader
import com.foodbuzz.ui.LogoWordmark
import com.foodbuzz.ui.PandaPink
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
    object Search : CustomerScreen
    object Grocery : CustomerScreen
    object Account : CustomerScreen
    object Addresses : CustomerScreen
    object Favourites : CustomerScreen
}

private enum class Workspace { Picker, Customer, Rider, Partner, Admin }

/**
 * One unified FoodBuzz app: after email-OTP login, the workspace picker shows
 * every service this account qualifies for (probed from the API — the server
 * still enforces permissions on every call).
 */
private val FoodBuzzColors = lightColorScheme(
    primary = androidx.compose.ui.graphics.Color(0xFFC79A45),
    // Gold buttons need dark/plum text for contrast (reference design rule).
    onPrimary = androidx.compose.ui.graphics.Color(0xFF24132F),
    primaryContainer = androidx.compose.ui.graphics.Color(0xFFF8EFD9),
    onPrimaryContainer = androidx.compose.ui.graphics.Color(0xFF6D4E19),
    secondary = androidx.compose.ui.graphics.Color(0xFF24132F),
    background = androidx.compose.ui.graphics.Color(0xFFF8F3EA),
    surface = androidx.compose.ui.graphics.Color.White,
    surfaceContainerLow = androidx.compose.ui.graphics.Color.White,
    surfaceContainer = androidx.compose.ui.graphics.Color.White,
    surfaceContainerHigh = androidx.compose.ui.graphics.Color(0xFFF8F3EA),
    surfaceVariant = androidx.compose.ui.graphics.Color(0xFFF0E8DD),
    onSurface = androidx.compose.ui.graphics.Color(0xFF241F27),
    onSurfaceVariant = androidx.compose.ui.graphics.Color(0xFF756B78),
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
        // Edge-to-edge, globally: burgundy status-bar scrim with white icons
        // (all screens start with burgundy/plum headers) and a transparent
        // navigation bar with light gesture icons. Content avoids the bars
        // via statusBarsPadding/navigationBarsPadding applied exactly once
        // at the shell level (UnifiedShell / LoginScreen / bottom bars).
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.parseColor("#390014")),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.parseColor("#390014")),
        )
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
        // Regular customer accounts skip the workspace picker entirely and land
        // straight in ordering. The picker is only for accounts with a rider,
        // restaurant, or admin capability.
        if (!hasRider && !hasPartner && !isAdmin && workspace == Workspace.Picker) {
            workspace = Workspace.Customer
        }
    }

    val backToPicker: () -> Unit = { workspace = Workspace.Picker }

    // Single source of status-bar safe-area handling for every workspace:
    // the burgundy background is painted BEFORE statusBarsPadding so the
    // strip behind the system icons is burgundy (white icons readable),
    // while content itself starts below the status bar.
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF780020))
            .statusBarsPadding(),
    ) {
    when {
        probing && workspace == Workspace.Picker -> {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    LogoMark(size = 72.dp)
                    Spacer(Modifier.height(16.dp))
                    BrandLoader()
                }
            }
        }
        workspace == Workspace.Picker -> WorkspacePicker(
            email = session.email,
            probing = probing,
            hasRider = hasRider,
            hasPartner = hasPartner,
            isAdmin = isAdmin,
            onOpen = { workspace = it },
            onLogout = onLogout,
        )
        workspace == Workspace.Customer -> CustomerShell(
            email = session.email,
            onLogout = onLogout,
            // Pure customer accounts never see the picker or a Workspaces button.
            onSwitchWorkspace = if (hasRider || hasPartner || isAdmin) backToPicker else null,
        )
        workspace == Workspace.Rider -> RiderScreen(
            email = session.email,
            onLogout = onLogout,
            onSwitchWorkspace = backToPicker,
        )
        workspace == Workspace.Partner -> RestaurantMobileScreen(
            email = session.email,
            onLogout = onLogout,
            onSwitchWorkspace = backToPicker,
        )
        workspace == Workspace.Admin -> AdminMobileScreen(
            email = session.email,
            onLogout = onLogout,
            onSwitchWorkspace = backToPicker,
        )
    }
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
    Column(modifier = Modifier.fillMaxSize().background(CreamBg)) {
        // ── Maroon header: cloche logo, wordmark, signed-in account ──
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(MaroonGradient),
        ) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .offset(x = 40.dp, y = 30.dp)
                    .size(170.dp)
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.05f)),
            )
            Column(modifier = Modifier.padding(horizontal = 18.dp, vertical = 18.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Image(
                        painter = painterResource(R.drawable.logo_cloche),
                        contentDescription = "FoodBuzz logo",
                        contentScale = androidx.compose.ui.layout.ContentScale.Fit,
                        modifier = Modifier.height(50.dp).width(74.dp),
                    )
                    Spacer(Modifier.width(10.dp))
                    Column {
                        Text(
                            text = androidx.compose.ui.text.buildAnnotatedString {
                                withStyle(SpanStyle(color = Color.White, fontStyle = FontStyle.Italic)) { append("Food") }
                                withStyle(SpanStyle(color = Color(0xFFF97316), fontStyle = FontStyle.Italic)) { append("Buzz") }
                            },
                            fontSize = 26.sp,
                            fontWeight = FontWeight.ExtraBold,
                        )
                        Text(
                            "Your Food Delivery Platform",
                            fontSize = 13.5.sp,
                            color = Color.White.copy(alpha = 0.82f),
                        )
                    }
                }
                Spacer(Modifier.height(16.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(50.dp)
                            .clip(CircleShape)
                            .border(1.5.dp, Color.White.copy(alpha = 0.55f), CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text("👤", fontSize = 23.sp)
                    }
                    Spacer(Modifier.width(12.dp))
                    Column {
                        Text(
                            email,
                            fontSize = 16.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color.White,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text("Signed in", fontSize = 13.sp, color = Color.White.copy(alpha = 0.72f))
                    }
                }
                Spacer(Modifier.height(14.dp))
            }
        }

        // ── Cream sheet with workspace choices ───────────────────────
        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            Column(
                modifier = Modifier
                    .offset(y = (-20).dp)
                    .fillMaxSize()
                    .clip(RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp))
                    .background(Color(0xFFFFFBF7))
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 20.dp),
            ) {
                Text(
                    text = androidx.compose.ui.text.buildAnnotatedString {
                        append("Choose your ")
                        withStyle(SpanStyle(color = Color(0xFFF97316))) { append("workspace") }
                    },
                    fontSize = 25.sp,
                    fontWeight = FontWeight.ExtraBold,
                    color = Color(0xFF24132F),
                )
                Spacer(Modifier.height(3.dp))
                Text(
                    "Select how you want to use FoodBuzz",
                    fontSize = 14.sp,
                    color = Color(0xFF756B78),
                )
                Spacer(Modifier.height(8.dp))
                Box(
                    modifier = Modifier
                        .width(46.dp)
                        .height(5.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .background(Brush.horizontalGradient(listOf(Color(0xFFFBBF24), Color(0xFFF97316)))),
                )
                Spacer(Modifier.height(18.dp))

                if (probing) {
                    Box(
                        modifier = Modifier.fillMaxWidth().height(380.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            BrandLoader()
                            Spacer(Modifier.height(12.dp))
                            Text(
                                "Checking your services…",
                                fontSize = 13.5.sp,
                                color = Color(0xFF756B78),
                            )
                        }
                    }
                } else {
                    WorkspaceChoiceCard(
                        icon = "🍔",
                        tileBackground = Color(0xFFFFE3C2),
                        cardBackground = Color(0xFFFFF3E6),
                        accent = Color(0xFFFFE0B8),
                        illustration = "🛍️",
                        badge = "✨",
                        title = "Order Food",
                        subtitle = "Browse restaurants, add to cart and track your order live.",
                        onClick = { onOpen(Workspace.Customer) },
                    )
                    Spacer(Modifier.height(14.dp))
                    WorkspaceChoiceCard(
                        icon = "🛵",
                        tileBackground = Color(0xFFE3DCFA),
                        cardBackground = Color(0xFFF2EEFD),
                        accent = Color(0xFFDDD2F7),
                        illustration = "🛵",
                        badge = "📍",
                        title = if (hasRider) "Deliver – Rider" else "Become a rider",
                        subtitle = if (hasRider) "Assigned deliveries, navigation and track your earnings."
                        else "Register your vehicle to start delivering",
                        onClick = { onOpen(Workspace.Rider) },
                    )
                    Spacer(Modifier.height(14.dp))
                    WorkspaceChoiceCard(
                        icon = "🏪",
                        tileBackground = Color(0xFFFFEDBE),
                        cardBackground = Color(0xFFFFF8E8),
                        accent = Color(0xFFFFECBB),
                        illustration = "🏪",
                        badge = "✨",
                        title = "Restaurant Partner",
                        subtitle = if (hasPartner) "Manage orders, menu, earnings and restaurant settings."
                        else "No restaurant linked to this account yet",
                        onClick = { onOpen(Workspace.Partner) },
                    )
                    if (isAdmin) {
                        Spacer(Modifier.height(14.dp))
                        WorkspaceChoiceCard(
                            icon = "🛡️",
                            tileBackground = Color(0xFFD3E6FD),
                            cardBackground = Color(0xFFEAF3FE),
                            accent = Color(0xFFCBE2FC),
                            illustration = "💻",
                            badge = "⚙️",
                            title = "Admin",
                            subtitle = "Payment verification, dispatch, riders and restaurants.",
                            onClick = { onOpen(Workspace.Admin) },
                        )
                    }

                    Spacer(Modifier.height(22.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(999.dp))
                            .border(1.5.dp, Maroon, RoundedCornerShape(999.dp))
                            .clickable(onClick = onLogout)
                            .padding(vertical = 15.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("↪", fontSize = 18.sp, fontWeight = FontWeight.ExtraBold, color = Maroon)
                        Spacer(Modifier.width(8.dp))
                        Text("Logout", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = Maroon)
                    }
                    Spacer(Modifier.height(18.dp))
                }
            }
        }
    }
}

@Composable
private fun WorkspaceChoiceCard(
    icon: String,
    tileBackground: Color,
    cardBackground: Color,
    accent: Color,
    illustration: String,
    badge: String,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(26.dp))
            .background(cardBackground)
            .clickable(onClick = onClick)
            .padding(16.dp),
    ) {
        // Bottom wave decoration (screenshot-style soft accent blob).
        Box(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .offset(x = 34.dp, y = 52.dp)
                .size(150.dp)
                .clip(CircleShape)
                .background(accent.copy(alpha = 0.55f)),
        )
        Row(verticalAlignment = Alignment.Top) {
            Box(
                modifier = Modifier
                    .size(62.dp)
                    .clip(RoundedCornerShape(20.dp))
                    .background(tileBackground),
                contentAlignment = Alignment.Center,
            ) {
                Text(icon, fontSize = 31.sp)
            }
            Spacer(Modifier.width(14.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(title, fontSize = 20.sp, fontWeight = FontWeight.ExtraBold, color = Color(0xFF24132F))
                Spacer(Modifier.height(3.dp))
                Text(subtitle, fontSize = 13.5.sp, color = Color(0xFF6B6159), lineHeight = 19.sp)
                Spacer(Modifier.height(12.dp))
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(Maroon)
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Continue", fontSize = 13.5.sp, fontWeight = FontWeight.Bold, color = Color.White)
                    Spacer(Modifier.width(7.dp))
                    Text("→", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = Color.White)
                }
            }
            Spacer(Modifier.width(8.dp))
            Box(contentAlignment = Alignment.TopEnd) {
                Text(illustration, fontSize = 56.sp)
                Text(badge, fontSize = 17.sp, modifier = Modifier.offset(x = 4.dp, y = (-4).dp))
            }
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
    val context = LocalContext.current
    var showExplainer by remember {
        mutableStateOf(
            !context.getSharedPreferences("fb_onboarding", Context.MODE_PRIVATE)
                .getBoolean("loc_explained", false),
        )
    }
    var showPromo by remember { mutableStateOf(true) }
    val locPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) {
        context.getSharedPreferences("fb_onboarding", Context.MODE_PRIVATE)
            .edit().putBoolean("loc_explained", true).apply()
        showExplainer = false
    }

    LaunchedEffect(screen) {
        runCatching { cartCount = ApiClient.fetchCart().itemCount }
    }

    Scaffold(
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        bottomBar = {
            @Composable
            fun FloatingTab(
                icon: String,
                label: String,
                selected: Boolean,
                badgeCount: Int = 0,
                onClick: () -> Unit,
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.clickable(onClick = onClick).padding(horizontal = 2.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(if (selected) Maroon else Color.Transparent)
                            .padding(horizontal = 16.dp, vertical = 7.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(contentAlignment = Alignment.TopEnd) {
                            Text(icon, fontSize = 21.sp, color = if (selected) Color.White else Color(0xFF3E2A33))
                            if (badgeCount > 0) {
                                Box(
                                    modifier = Modifier
                                        .clip(androidx.compose.foundation.shape.CircleShape)
                                        .background(Color(0xFFF97316))
                                        .padding(horizontal = 5.dp, vertical = 1.dp),
                                ) {
                                    Text("$badgeCount", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = Color.White)
                                }
                            }
                        }
                    }
                    Text(
                        label,
                        fontSize = 12.sp,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                        color = if (selected) Maroon else Color(0xFF756B78),
                    )
                }
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(CreamBg)
                    .navigationBarsPadding()
                    .padding(horizontal = 12.dp, vertical = 10.dp),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .shadow(8.dp, RoundedCornerShape(28.dp))
                        .clip(RoundedCornerShape(28.dp))
                        .background(Color.White)
                        .border(1.dp, Color(0xFFF3E4D8), RoundedCornerShape(28.dp))
                        .padding(horizontal = 8.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    FloatingTab(
                        icon = "⌂",
                        label = "Food",
                        selected = screen is CustomerScreen.Home || screen is CustomerScreen.Restaurant ||
                            screen is CustomerScreen.Favourites,
                        onClick = { screen = CustomerScreen.Home },
                    )
                    FloatingTab(
                        icon = "🧺",
                        label = "Grocery",
                        selected = screen is CustomerScreen.Grocery,
                        onClick = { screen = CustomerScreen.Grocery },
                    )
                    FloatingTab(
                        icon = "🔍",
                        label = "Search",
                        selected = screen is CustomerScreen.Search,
                        onClick = { screen = CustomerScreen.Search },
                    )
                    FloatingTab(
                        icon = "🛒",
                        label = "Carts",
                        selected = screen is CustomerScreen.Cart || screen is CustomerScreen.Checkout,
                        badgeCount = cartCount,
                        onClick = { screen = CustomerScreen.Cart },
                    )
                    FloatingTab(
                        icon = "👤",
                        label = "Account",
                        selected = screen is CustomerScreen.Account || screen is CustomerScreen.Addresses,
                        onClick = { screen = CustomerScreen.Account },
                    )
                }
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

    if (showExplainer) {
        LocationExplainer(
            onContinue = {
                if (com.foodbuzz.ui.hasLocationPermission(context)) {
                    context.getSharedPreferences("fb_onboarding", Context.MODE_PRIVATE)
                        .edit().putBoolean("loc_explained", true).apply()
                    showExplainer = false
                } else {
                    locPermissionLauncher.launch(Manifest.permission.ACCESS_FINE_LOCATION)
                }
            },
        )
    } else when (val s = screen) {
        is CustomerScreen.Home -> HomeScreen(
            email = email,
            onOpenRestaurant = { screen = CustomerScreen.Restaurant(it.id, it.name) },
            onOpenCart = { screen = CustomerScreen.Cart },
            onOpenOrders = { screen = CustomerScreen.Orders },
            onLogout = onLogout,
            onSwitchWorkspace = onSwitchWorkspace,
            onOpenAccount = { screen = CustomerScreen.Account },
            onOpenGrocery = { screen = CustomerScreen.Grocery },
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
            onOpenOrders = { screen = CustomerScreen.Orders },
            onOpenAccount = { screen = CustomerScreen.Account },
        )
        is CustomerScreen.Checkout -> CheckoutScreen(
            onBack = { screen = CustomerScreen.Cart },
            onOrderPlaced = { orderId -> screen = CustomerScreen.OrderDetail(orderId) },
        )
        is CustomerScreen.Orders -> OrdersScreen(
            onBack = { screen = CustomerScreen.Home },
            onOpenOrder = { screen = CustomerScreen.OrderDetail(it) },
        )
        is CustomerScreen.Search -> com.foodbuzz.ui.SearchScreen(
            onOpenRestaurant = { screen = CustomerScreen.Restaurant(it.id, it.name) },
            onOpenGrocery = { screen = CustomerScreen.Grocery },
            onOpenOrders = { screen = CustomerScreen.Orders },
            onOpenAccount = { screen = CustomerScreen.Account },
        )
        is CustomerScreen.Grocery -> com.foodbuzz.ui.GroceryScreen(
            onOpenRestaurant = { screen = CustomerScreen.Restaurant(it.id, it.name) },
            onOpenCart = { screen = CustomerScreen.Cart },
            onOpenOrders = { screen = CustomerScreen.Orders },
            onOpenAccount = { screen = CustomerScreen.Account },
        )
        is CustomerScreen.Account -> com.foodbuzz.ui.AccountScreen(
            email = email,
            onOpenOrders = { screen = CustomerScreen.Orders },
            onOpenFavourites = { screen = CustomerScreen.Favourites },
            onOpenAddresses = { screen = CustomerScreen.Addresses },
            onLogout = onLogout,
        )
        is CustomerScreen.Addresses -> com.foodbuzz.ui.AddressesScreen(
            onBack = { screen = CustomerScreen.Account },
        )
        is CustomerScreen.Favourites -> HomeScreen(
            email = email,
            onOpenRestaurant = { screen = CustomerScreen.Restaurant(it.id, it.name) },
            onOpenCart = { screen = CustomerScreen.Cart },
            onOpenOrders = { screen = CustomerScreen.Orders },
            onLogout = onLogout,
            onSwitchWorkspace = onSwitchWorkspace,
            onOpenAccount = { screen = CustomerScreen.Account },
            onOpenGrocery = { screen = CustomerScreen.Grocery },
            initialFavouritesOnly = true,
        )
        is CustomerScreen.OrderDetail -> OrderDetailScreen(
            orderId = s.id,
            onBack = { screen = CustomerScreen.Orders },
        )
    }

    if (!showExplainer && showPromo && screen is CustomerScreen.Home) {
        val clipboard = LocalClipboardManager.current
        AlertDialog(
            onDismissRequest = { showPromo = false },
            shape = RoundedCornerShape(28.dp),
            containerColor = androidx.compose.ui.graphics.Color.White,
            icon = {
                Box(
                    modifier = Modifier
                        .size(72.dp)
                        .clip(CircleShape)
                        .background(androidx.compose.ui.graphics.Color(0xFFF8EFD9)),
                    contentAlignment = Alignment.Center,
                ) {
                    Text("🍕", fontSize = 38.sp)
                }
            },
            title = { Text("Hurry! Save up to Tk. 160", fontWeight = FontWeight.ExtraBold) },
            text = {
                Column {
                    Box(
                        modifier = Modifier.fillMaxWidth(),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text("🍕", fontSize = 48.sp)
                    }
                    Spacer(Modifier.height(10.dp))
                    Text("Order and enjoy your perks now. Use code WELCOME10 in your cart: 10% off up to ৳100 on orders over ৳300.")
                    Spacer(Modifier.height(12.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .background(MaterialTheme.colorScheme.primaryContainer)
                                .padding(horizontal = 14.dp, vertical = 8.dp),
                        ) {
                            Text("WELCOME10", fontWeight = FontWeight.Bold, color = PandaPinkDark)
                        }
                        TextButton(onClick = {
                            clipboard.setText(AnnotatedString("WELCOME10"))
                            showPromo = false
                            screen = CustomerScreen.Cart
                        }) { Text("Copy code") }
                    }
                }
            },
            confirmButton = {
                Button(
                    colors = ButtonDefaults.buttonColors(containerColor = PandaPink),
                    onClick = {
                        showPromo = false
                        screen = CustomerScreen.Cart
                    },
                ) { Text("Order now") }
            },
            dismissButton = {
                TextButton(onClick = { showPromo = false }) { Text("Maybe later") }
            },
        )
    }
        }
    }
}

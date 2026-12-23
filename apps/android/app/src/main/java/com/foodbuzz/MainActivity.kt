package com.foodbuzz

import com.foodbuzz.ui.tr
import androidx.compose.ui.res.stringResource
import com.foodbuzz.R
import com.foodbuzz.ui.Maroon
import com.foodbuzz.ui.MaroonGradient
import com.foodbuzz.ui.CustomerNavItem
import com.foodbuzz.ui.FoodBuzzBottomNavigation
import com.foodbuzz.ui.ExploreFilterState
import com.foodbuzz.ui.RestaurantExploreScreen
import com.foodbuzz.ui.profile.ProfileRepository
import com.foodbuzz.data.ApiException
import com.foodbuzz.ui.CartQuantitySync
import com.foodbuzz.ui.withOptimisticQtys
import com.foodbuzz.ui.friendlyError
import com.foodbuzz.ui.FoodBuzzIcon
import com.foodbuzz.ui.FoodBuzzIcons
import com.foodbuzz.ui.BrandGold
import com.foodbuzz.ui.BrandOrange
import com.foodbuzz.ui.CreamBg
import android.Manifest
import android.content.Context
import android.os.Bundle
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.Canvas
import androidx.compose.ui.graphics.Path
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.imePadding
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
import com.foodbuzz.ui.FoodBuzzTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.Alignment
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage
import com.foodbuzz.data.HomeCoupon
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.invisibleToUser
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.foodbuzz.data.ApiClient
import com.foodbuzz.data.PushRegistrar
import com.foodbuzz.data.Session
import com.foodbuzz.data.GuestCart
import com.foodbuzz.data.SessionStore
import com.foodbuzz.ui.AdminMobileScreen
import com.foodbuzz.ui.CartScreen
import com.foodbuzz.ui.CheckoutScreen
import com.foodbuzz.ui.HomeScreen
import com.foodbuzz.ui.LoginScreen
import com.foodbuzz.ui.GuestAuth
import com.foodbuzz.ui.LocalGuestAuth
import com.foodbuzz.ui.LocationExplainer
import com.foodbuzz.ui.LogoMark
import com.foodbuzz.ui.BrandLoader
import com.foodbuzz.ui.OrderDetailScreen
import com.foodbuzz.ui.OrdersScreen
import com.foodbuzz.ui.RestaurantMobileScreen
import com.foodbuzz.ui.RestaurantScreen
import com.foodbuzz.ui.RiderScreen
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner

internal sealed interface CustomerScreen {
    object Home : CustomerScreen
    data class Restaurant(val id: String, val name: String) : CustomerScreen
    object Cart : CustomerScreen
    object Checkout : CustomerScreen
    object Orders : CustomerScreen
    data class OrderDetail(val id: String) : CustomerScreen
    object Search : CustomerScreen
    object Grocery : CustomerScreen
    object Account : CustomerScreen
    data class Support(val orderId: String? = null) : CustomerScreen
    object Addresses : CustomerScreen
    object Wallet : CustomerScreen
    object Rewards : CustomerScreen
    object Pro : CustomerScreen
    object Favourites : CustomerScreen
    data class Explore(val presetSort: String = "") : CustomerScreen
}

/**
 * Customer back-stack transition for a forward `screen` change (call sites
 * assign `screen` directly; CustomerShell derives history with this):
 * tab roots reset to [Home, root], Home resets to [Home], detail screens
 * push, and a post-checkout OrderDetail replaces Checkout with an
 * Orders-based stack (so Back after ordering lands on Orders, not the
 * now-empty checkout form). Pure + unit-tested (BackStackTest).
 */
internal fun customerBackStackAfter(
    stack: List<CustomerScreen>,
    next: CustomerScreen,
): List<CustomerScreen> {
    val cur = stack.lastOrNull() ?: CustomerScreen.Home
    if (next == cur) return stack
    return when {
        next == CustomerScreen.Home -> listOf(CustomerScreen.Home)
        next is CustomerScreen.OrderDetail && cur is CustomerScreen.Checkout ->
            listOf(CustomerScreen.Home, CustomerScreen.Orders, next)
        next == CustomerScreen.Grocery || next == CustomerScreen.Search ||
            next == CustomerScreen.Cart || next == CustomerScreen.Account ->
            listOf(CustomerScreen.Home, next)
        else -> stack + next
    }
}

internal enum class Workspace { Picker, Customer, Rider, Partner, Admin }

private fun formatTakaPublic(poisha: Int): String = com.foodbuzz.ui.formatTaka(poisha)

class MainActivity : ComponentActivity() {
    private var pushId by mutableStateOf<String?>(null)
    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        pushId = intent.getStringExtra("noticeId")
    }
    override fun attachBaseContext(newBase: Context) {
        // Android 13+ manages the app locale, including changes from Settings.
        val language = if (android.os.Build.VERSION.SDK_INT < 33)
            newBase.getSharedPreferences("foodbuzz_display", Context.MODE_PRIVATE).getString("language", null)
        else null
        val localized = language?.let {
            val config = android.content.res.Configuration(newBase.resources.configuration)
            config.setLocale(java.util.Locale.forLanguageTag(it))
            newBase.createConfigurationContext(config)
        }
        super.attachBaseContext(localized ?: newBase)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        com.foodbuzz.ui.displayResources = resources
        if (savedInstanceState == null) pushId = intent.getStringExtra("noticeId")
        // Edge-to-edge, globally: burgundy status-bar scrim with white icons
        // (all screens start with burgundy/plum headers) and a transparent
        // navigation bar with light gesture icons. Content avoids the bars
        // via statusBarsPadding/navigationBarsPadding applied exactly once
        // at the shell level (UnifiedShell / LoginScreen / bottom bars).
        //
        // KEYBOARD STRATEGY (app-wide): targetSdk 35 edge-to-edge means the
        // window does NOT auto-resize for the IME (adjustResize alone leaves
        // content extending behind the keyboard — the registration bug).
        // IME insets are consumed EXACTLY ONCE at the root Surface below via
        // imePadding(), shrinking every screen's viewport above the keyboard
        // consistently. Per-screen imePadding() is forbidden (double-counts
        // into a blank block above the keyboard). Scroll containers +
        // bringFocusedIntoView() (Common.kt) handle focused-field visibility
        // inside the shrunk viewport. Status/nav paddings are separate insets
        // and stay as they are.
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.parseColor("#4A0015")),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.parseColor("#4A0015")),
        )
        val sessionStore = SessionStore(this)
        GuestCart.init(applicationContext)

        setContent {
            FoodBuzzTheme() {
                Surface(
                    modifier = Modifier.fillMaxSize().imePadding(),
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
                            if (previous != null) sessionStore.save(merged)
                        }
                        true
                    }

                    val scope = rememberCoroutineScope()
                    fun logout() {
                        scope.launch {
                            ApiClient.logout(PushRegistrar.storedToken(applicationContext)) {
                                sessionStore.clear()
                                com.foodbuzz.data.DeliveryLocationStore.resetForAccountChange()
                                ProfileRepository.clear()
                                session = null
                            }
                        }
                    }

                    // Remote configuration (FoodBuzz Next only): restore the
                    // last-known-good config synchronously, then refresh on
                    // start/foreground with conditional (ETag) requests.
                    // Standard build: init/refresh are no-ops.
                    remember {
                        com.foodbuzz.data.RemoteConfigRepository.init(this@MainActivity.applicationContext)
                        true
                    }
                    val remoteConfigLifecycleOwner = LocalLifecycleOwner.current
                    DisposableEffect(remoteConfigLifecycleOwner) {
                        val observer = LifecycleEventObserver { _, event ->
                            if (event == Lifecycle.Event.ON_START) {
                                scope.launch { com.foodbuzz.data.RemoteConfigRepository.refresh() }
                            }
                        }
                        remoteConfigLifecycleOwner.lifecycle.addObserver(observer)
                        onDispose { remoteConfigLifecycleOwner.lifecycle.removeObserver(observer) }
                    }

                    // Register the FCM token once signed in (no-op unless Firebase is configured).
                    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
                    LaunchedEffect(session) {
                        if (session != null && PushRegistrar.initIfEnabled(applicationContext)) {
                            if (android.os.Build.VERSION.SDK_INT >= 33 &&
                                checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                                permission.launch(Manifest.permission.POST_NOTIFICATIONS)
                            }
                            PushRegistrar.registerCurrentToken(this@MainActivity.applicationContext)
                        }
                    }

                    val currentSession = session
                    if (currentSession == null) {
                        var signIn by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf<GuestAuth?>(null) }
                        LaunchedEffect(Unit) { ApiClient.trackGuest(1) }
                        Box(Modifier.fillMaxSize()) {
                            Box(Modifier.then(if (signIn == null) Modifier.fillMaxSize() else Modifier.hiddenPreserved)
                                .background(Maroon).statusBarsPadding()) {
                                CustomerShell(null, {}, "", "guest", {}, isActive = signIn == null,
                                    requestLogin = { action ->
                                        if (action == GuestAuth.Checkout) ApiClient.trackGuest(3)
                                        signIn = action
                                    })
                            }
                            signIn?.let { action ->
                                val checkout = action == GuestAuth.Checkout
                                LoginScreen("FoodBuzz", checkout = checkout, startRegistration = action == GuestAuth.Register,
                                    onContinueBrowsing = { signIn = null }) { loggedIn ->
                                    ApiClient.applySession(loggedIn)
                                    if (loggedIn.role == "customer") {
                                        GuestCart.claim(loggedIn.email, checkout)
                                        if (checkout) ApiClient.trackGuest(4)
                                    }
                                    GuestCart.endVisit()
                                    sessionStore.save(loggedIn)
                                    session = loggedIn
                                }
                            }
                        }
                    } else {
                        var merging by remember(currentSession.email) { mutableStateOf(GuestCart.pending(currentSession.email)) }
                        var landing by remember(currentSession.email) { mutableStateOf<CustomerScreen?>(null) }
                        if (merging) {
                            com.foodbuzz.ui.GuestCartHandoff(currentSession.email) { checkout ->
                                landing = if (checkout) CustomerScreen.Checkout else CustomerScreen.Cart
                                merging = false
                            }
                        } else {
                            val requests = remember(currentSession.email) {
                                com.foodbuzz.ui.PendingRequests(applicationContext, currentSession.email)
                            }
                            androidx.compose.runtime.CompositionLocalProvider(com.foodbuzz.ui.LocalRequests provides requests) {
                                com.foodbuzz.ui.InboxHost(pushId, { pushId = null }) { notice, consumed ->
                                    UnifiedShell(currentSession, notice, consumed, landing) { logout() }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Preserved-but-inactive layer: measured at 0x0 so it has NO hit area and
 * cannot intercept touches meant for the active screen, while its
 * composition (state, scroll positions, loaded data) stays alive. Alpha 0
 * alone is NOT enough — alpha/semantics do not affect hit testing, which
 * was the cause of frozen scrolling on return visits (invisible layers
 * drawn after the active one swallowed every gesture).
 */
private val Modifier.hiddenPreserved: Modifier
    get() = layout { measurable, _ ->
        val placeable = measurable.measure(androidx.compose.ui.unit.Constraints(maxWidth = 0, maxHeight = 0))
        layout(0, 0) { placeable.place(0, 0) }
    }.alpha(0f).semantics { invisibleToUser() }

@Composable
private fun UnifiedShell(session: Session, notice: org.json.JSONObject?, consumed: () -> Unit, landing: CustomerScreen?, onLogout: () -> Unit) {
    // Pure customer sessions (role known synchronously from login) land in
    // Customer immediately — capability probes still run in the background
    // and light up workspace switching when they resolve. Other roles keep
    // the probe-gated picker.
    var workspace by remember {
        mutableStateOf(if (session.role == "customer") Workspace.Customer else Workspace.Picker)
    }
    var hasRider by remember { mutableStateOf(false) }
    var hasPartner by remember { mutableStateOf(false) }
    var isAdmin by remember { mutableStateOf(session.role == "admin") }
    var probing by remember { mutableStateOf(session.role != "customer") }
    var destination by remember { mutableStateOf(landing) }
    var chatNotice by remember { mutableStateOf<org.json.JSONObject?>(null) }
    LaunchedEffect(notice, probing) {
        if (notice == null || probing) return@LaunchedEffect
        val id = notice.optString("orderId").takeUnless { it.isBlank() || it == "null" }
        when (notice.optString("kind")) {
            "chat_message" -> if (id != null) chatNotice = notice
            "funding_approved", "funding_rejected" -> {
                workspace = Workspace.Customer
                destination = CustomerScreen.Wallet
            }
            "order_status", "rider_assigned", "payment_verified", "payment_rejected", "refund_completed", "order_cancelled" -> if (id != null) {
                workspace = Workspace.Customer
                destination = CustomerScreen.OrderDetail(id)
            }
            "assignment_offer", "assignment_cancelled", "rider_reassigned", "delivery_assigned" -> if (hasRider) workspace = Workspace.Rider
            "promotion" -> {
                workspace = Workspace.Customer
                destination = CustomerScreen.Home
            }
            "order_placed", "partner_cancelled", "order_reminder", "order_manual_reminder" -> if (hasPartner) workspace = Workspace.Partner
            else -> if (isAdmin) workspace = Workspace.Admin
        }
        consumed()
    }
    chatNotice?.let { row ->
        val sender = com.foodbuzz.ui.ChatWorkspace.entries.firstOrNull { it.role == row.optString("workspace") }
        if (sender != null) com.foodbuzz.ui.OrderChatDialog(sender, row.getString("orderId"),
            row.getString("orderCode"), { chatNotice = null })
    }

    LaunchedEffect(session.email) {
        // Background role refresh for the picker (admin flag) — never gates
        // first landing; session.role already carries it from login.
        launch {
            runCatching { ApiClient.fetchMe() }
                .onSuccess { me -> if (me.role.isNotBlank()) isAdmin = me.role == "admin" }
        }
        // Capability probes are independent — run concurrently (one round-trip
        // of latency instead of two) before showing the picker/destination.
        coroutineScope {
            val riderD = async { runCatching { ApiClient.fetchRiderMe() } }
            val partnerD = async { runCatching { ApiClient.fetchPartnerRestaurant() } }
            hasRider = riderD.await().isSuccess
            hasPartner = partnerD.await().isSuccess
        }
        probing = false
        // Regular customer accounts skip the workspace picker entirely and land
        // straight in ordering. The picker is only for accounts with a rider,
        // restaurant, or admin capability.
        if (!hasRider && !hasPartner && !isAdmin && workspace == Workspace.Picker) {
            workspace = Workspace.Customer
        }
    }

    val backToPicker: () -> Unit = { workspace = Workspace.Picker }

    // Preserved workspaces: once visited, a workspace stays composed (hidden
    // with alpha 0 + invisibleToUser) so its loaded data, scroll position and
    // UI state survive switching away and back instead of reloading. The
    // active workspace is drawn last (on top) and receives all touches.
    // Polling loops inside child screens gate on their isActive flag.
    var visitedWorkspaces by remember { mutableStateOf(setOf(Workspace.Customer)) }
    LaunchedEffect(workspace) {
        if (workspace != Workspace.Picker && workspace !in visitedWorkspaces) {
            visitedWorkspaces = visitedWorkspaces + workspace
        }
    }

    @Composable
    fun WorkspaceContent(ws: Workspace, active: Boolean) {
        when (ws) {
            Workspace.Customer -> CustomerShell(
                destination = destination,
                consumed = { destination = null },
                email = session.email,
                accountRole = session.role,
                onLogout = onLogout,
                // Pure customer accounts never see the picker or a Workspaces button.
                onSwitchWorkspace = if (hasRider || hasPartner || isAdmin) backToPicker else null,
                isActive = active,
            )
            Workspace.Rider -> RiderScreen(
                email = session.email,
                onLogout = onLogout,
                onSwitchWorkspace = backToPicker,
                isActive = active,
            )
            Workspace.Partner -> RestaurantMobileScreen(
                email = session.email,
                onLogout = onLogout,
                onSwitchWorkspace = backToPicker,
                isActive = active,
            )
            Workspace.Admin -> AdminMobileScreen(
                email = session.email,
                onLogout = onLogout,
                onSwitchWorkspace = backToPicker,
                isActive = active,
            )
            Workspace.Picker -> Unit
        }
    }

    // Lightweight switch-latency instrumentation (Next only, logcat tag FBPerf):
    // measures tap -> destination first composition. No user data logged.
    var switchStartNs by remember { mutableStateOf(0L) }
    LaunchedEffect(workspace) {
        if (switchStartNs > 0L && BuildConfig.IS_NEXT) {
            val ms = (System.nanoTime() - switchStartNs) / 1_000_000
            Log.d("FBPerf", "workspace switch -> $workspace first frame in ${ms}ms")
            switchStartNs = 0L
        }
    }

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
            onOpen = {
                switchStartNs = System.nanoTime()
                workspace = it
            },
            onLogout = onLogout,
        )
        else -> {
            Box(modifier = Modifier.fillMaxSize()) {
                for (ws in listOf(Workspace.Customer, Workspace.Rider, Workspace.Partner, Workspace.Admin).filter { it in visitedWorkspaces }) {
                    val wsActive = workspace == ws
                    Box(
                        Modifier.then(if (wsActive) Modifier.fillMaxSize() else Modifier.hiddenPreserved),
                    ) {
                        WorkspaceContent(ws, active = wsActive)
                    }
                }
            }
        }
    }
    }
}

@Composable
internal fun WorkspacePicker(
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
                        contentDescription = tr(R.string.msg_foodbuzz_logo, "FoodBuzz logo"),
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
                            tr(R.string.msg_your_food_delivery_platform, "Your Food Delivery Platform"),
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
                        FoodBuzzIcon(FoodBuzzIcons.Person, tint = Color.White, size = 24.dp)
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
                        Text(tr(R.string.msg_signed_in, "Signed in"), fontSize = 13.sp, color = Color.White.copy(alpha = 0.72f))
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
                        append(tr(R.string.msg_choose_your, "Choose your "))
                        withStyle(SpanStyle(color = Color(0xFFF97316))) { append("workspace") }
                    },
                    fontSize = 25.sp,
                    fontWeight = FontWeight.ExtraBold,
                    color = Color(0xFF24132F),
                )
                Spacer(Modifier.height(3.dp))
                Text(
                    tr(R.string.msg_select_how_you_want_to_use_foodbuzz, "Select how you want to use FoodBuzz"),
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
                                tr(R.string.msg_checking_your_services, "Checking your services…"),
                                fontSize = 13.5.sp,
                                color = Color(0xFF756B78),
                            )
                        }
                    }
                } else {
                    WorkspaceChoiceCard(
                        iconRes = FoodBuzzIcons.Burger,
                        tileBackground = Color(0xFFFFE3C2),
                        cardBackground = Color(0xFFFFF3E6),
                        accent = Color(0xFFFFE0B8),
                        illustrationRes = FoodBuzzIcons.Bag,
                        badgeRes = FoodBuzzIcons.Star, badgeTint = BrandGold,
                        title = tr(R.string.msg_order_food, "Order Food"),
                        subtitle = tr(R.string.msg_browse_restaurants_add_to_cart_and_track_your_order, "Browse restaurants, add to cart and track your order live."),
                        onClick = { onOpen(Workspace.Customer) },
                    )
                    // Rider Panel: registered riders only (backend probe).
                    // Never route non-riders here (no rider-registration upsell
                    // from the picker).
                    if (hasRider) {
                        Spacer(Modifier.height(14.dp))
                        WorkspaceChoiceCard(
                            iconRes = FoodBuzzIcons.Scooter,
                            tileBackground = Color(0xFFE3DCFA),
                            cardBackground = Color(0xFFF2EEFD),
                            accent = Color(0xFFDDD2F7),
                            illustrationRes = FoodBuzzIcons.Scooter,
                            badgeRes = FoodBuzzIcons.Pin, badgeTint = Maroon,
                            title = tr(R.string.msg_rider_panel, "Rider Panel"),
                            subtitle = tr(R.string.msg_assigned_deliveries_navigation_and_track_your_earnin, "Assigned deliveries, navigation and track your earnings."),
                            onClick = { onOpen(Workspace.Rider) },
                        )
                    }
                    // Business Partner: linked business owners only (backend
                    // probe). The shared partner workspace routes to the
                    // correct Restaurant/Grocery dashboard by business type.
                    if (hasPartner) {
                        Spacer(Modifier.height(14.dp))
                        WorkspaceChoiceCard(
                            iconRes = FoodBuzzIcons.Store,
                            tileBackground = Color(0xFFFFEDBE),
                            cardBackground = Color(0xFFFFF8E8),
                            accent = Color(0xFFFFECBB),
                            illustrationRes = FoodBuzzIcons.Store,
                            badgeRes = FoodBuzzIcons.Star, badgeTint = BrandGold,
                            title = tr(R.string.msg_business_partner, "Business Partner"),
                            subtitle = tr(R.string.msg_restaurant_grocery_shop, "Restaurant / Grocery Shop"),
                            description = tr(R.string.msg_manage_your_restaurant_or_grocery_shop_products_orde, "Manage your restaurant or grocery shop, products, orders and earnings."),
                            onClick = { onOpen(Workspace.Partner) },
                        )
                    }
                    if (isAdmin) {
                        Spacer(Modifier.height(14.dp))
                        WorkspaceChoiceCard(
                            iconRes = FoodBuzzIcons.Shield,
                            tileBackground = Color(0xFFD3E6FD),
                            cardBackground = Color(0xFFEAF3FE),
                            accent = Color(0xFFCBE2FC),
                            illustrationRes = FoodBuzzIcons.Chart,
                            badgeRes = FoodBuzzIcons.Gear, badgeTint = Maroon,
                            title = tr(R.string.msg_admin, "Admin"),
                            subtitle = tr(R.string.msg_payment_verification_dispatch_riders_and_restaurants, "Payment verification, dispatch, riders and restaurants."),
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
                        Text(stringResource(R.string.logout), fontSize = 16.sp, fontWeight = FontWeight.Bold, color = Maroon)
                    }
                    Spacer(Modifier.height(18.dp))
                }
            }
        }
    }
}

@Composable
private fun WorkspaceChoiceCard(
    iconRes: Int,
    tileBackground: Color,
    cardBackground: Color,
    accent: Color,
    illustrationRes: Int,
    badgeRes: Int,
    badgeTint: Color,
    title: String,
    subtitle: String,
    description: String? = null,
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
                FoodBuzzIcon(iconRes, tint = Maroon, size = 36.dp)
            }
            Spacer(Modifier.width(14.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(title, fontSize = 20.sp, fontWeight = FontWeight.ExtraBold, color = Color(0xFF24132F))
                Spacer(Modifier.height(3.dp))
                Text(subtitle, fontSize = 13.5.sp, color = Color(0xFF6B6159), lineHeight = 19.sp)
                if (description != null) {
                    Spacer(Modifier.height(3.dp))
                    Text(description, fontSize = 13.5.sp, color = Color(0xFF6B6159), lineHeight = 19.sp)
                }
                Spacer(Modifier.height(12.dp))
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(Maroon)
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(stringResource(R.string.continue_action), fontSize = 13.5.sp, fontWeight = FontWeight.Bold, color = Color.White)
                    Spacer(Modifier.width(7.dp))
                    Text("→", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = Color.White)
                }
            }
            Spacer(Modifier.width(8.dp))
            Box(contentAlignment = Alignment.TopEnd) {
                FoodBuzzIcon(illustrationRes, tint = Maroon, size = 58.dp)
                FoodBuzzIcon(badgeRes, tint = badgeTint, size = 17.dp, modifier = Modifier.offset(x = 4.dp, y = (-4).dp))
            }
        }
    }
}

@Composable
private fun CustomerShell(
    destination: CustomerScreen?,
    consumed: () -> Unit,
    email: String,
    accountRole: String,
    onLogout: () -> Unit,
    onSwitchWorkspace: (() -> Unit)? = null,
    isActive: Boolean = true,
    requestLogin: ((GuestAuth) -> Unit)? = null,
) {
    val guest = requestLogin != null
    var screen by remember { mutableStateOf<CustomerScreen>(destination ?: CustomerScreen.Home) }
    LaunchedEffect(destination) {
        if (destination != null) {
            screen = destination
            consumed()
        }
    }
    // Back stack derived from forward `screen` changes (see
    // customerBackStackAfter). System Back pops it; in-app back arrows keep
    // their existing callbacks (they assign `screen`, which re-derives).
    var backStack by remember { mutableStateOf(if (destination == CustomerScreen.Checkout)
        listOf<CustomerScreen>(CustomerScreen.Home, CustomerScreen.Cart) else listOf(CustomerScreen.Home)) }
    LaunchedEffect(screen) {
        backStack = customerBackStackAfter(backStack, screen)
    }
    // Home search-bar handoff: (text, tick) consumed by SearchScreen on arrival.
    var searchHandoff by remember { mutableStateOf<Pair<String, Int>?>(null) }
    var searchHandoffTick by remember { mutableStateOf(0) }
    // Tab-level screens stay composed once visited (see ScreenContent stack
    // below) so loaded data, scroll positions and filters survive navigation.
    var visitedScreens by remember { mutableStateOf(setOf<CustomerScreen>(CustomerScreen.Home)) }
    // Central cart state + sync (owned here, NOT per-screen): pending adds
    // survive navigation between Home/Grocery/Detail/Cart, and every
    // screen renders the same confirmed cart plus optimistic overlays.
    // This fixes lost adds when a screen's composition scope cancelled
    // its debounced writes mid-flight.
    var confirmedCart by remember { mutableStateOf<com.foodbuzz.data.CartState?>(null) }
    var cartOpError by remember { mutableStateOf<String?>(null) }
    val cartScope = rememberCoroutineScope()
    val cartSync = remember(cartScope) {
        lateinit var self: CartQuantitySync
        fun reconcileNow() {
            cartScope.launch {
                runCatching { ApiClient.fetchCart() }.onSuccess { fresh ->
                    confirmedCart = fresh
                    self.noteConfirmed(fresh)
                }
            }
        }
        self = CartQuantitySync(
            scope = cartScope,
            patchQty = { id, q -> ApiClient.patchCartItem(id, q) },
            addQty = { menuItemId, delta, key -> ApiClient.addToCart(menuItemId, delta, null, emptyList(), key) },
            onConfirmed = { server -> confirmedCart = server },
            onError = { e ->
                cartOpError = if (e is ApiException) friendlyError(e.code) else e.message ?: tr(R.string.msg_couldn_t_update_cart, "Couldn't update cart")
                reconcileNow()
            },
            onAddError = { _, _, e ->
                cartOpError = if (e is ApiException && e.code == "cart_has_other_restaurant") {
                    tr(R.string.msg_your_cart_has_items_from_another_restaurant_start_a, "Your cart has items from another restaurant. Start a new cart to add this item.")
                } else if (e is ApiException) {
                    friendlyError(e.code)
                } else {
                    e.message ?: tr(R.string.msg_couldn_t_add_item, "Couldn't add item")
                }
                reconcileNow()
            },
        )
        self
    }
    val cartToastContext = LocalContext.current
    fun showGuestAuth(action: GuestAuth) {
        cartScope.launch {
            cartSync.flush()
            requestLogin?.invoke(action)
        }
    }
    fun openAccountPage(page: CustomerScreen) {
        if (!guest) screen = page
        else showGuestAuth(if (page == CustomerScreen.Checkout) GuestAuth.Checkout else GuestAuth.Login)
    }
    val favorites = remember(email, cartScope) {
        com.foodbuzz.ui.ProductFavorites(cartScope, onError = { message ->
            android.widget.Toast.makeText(cartToastContext, message, android.widget.Toast.LENGTH_SHORT).show()
        }).also { if (guest) it.onGuestLogin = { openAccountPage(CustomerScreen.Account) } }
    }
    val inFavorites = screen == CustomerScreen.Favourites
    val waitingForWrites = inFavorites && favorites.writing
    LaunchedEffect(favorites, isActive, inFavorites, waitingForWrites) {
        if (!guest && isActive && !waitingForWrites && (inFavorites || favorites.data == null)) favorites.refresh()
    }
    LaunchedEffect(cartOpError) {
        cartOpError?.let { msg ->
            android.widget.Toast.makeText(cartToastContext, msg, android.widget.Toast.LENGTH_LONG).show()
            cartOpError = null
        }
    }
    // Badge follows the DISPLAYED cart (confirmed + optimistic overlays),
    // never a separately-fetched count.
    val derivedCartCount = (confirmedCart?.withOptimisticQtys(cartSync.optimisticQty)?.itemCount ?: 0) +
        cartSync.optimisticAdds.values.sumOf { it }
    fun acceptCart(cart: com.foodbuzz.data.CartState) {
        confirmedCart = cart
        cartSync.noteConfirmed(cart)
    }
    val exploreState = remember { ExploreFilterState() }
    val context = LocalContext.current
    var showExplainer by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        // Deferred off the first composition: SharedPreferences reads are
        // synchronous disk I/O and must not block the first frame on
        // budget storage. The explainer simply appears a frame later.
        showExplainer = !guest && destination == null && screen == CustomerScreen.Home && !context.getSharedPreferences("fb_onboarding", Context.MODE_PRIVATE)
            .getBoolean("loc_explained", false)
    }
    var showPromo by remember { mutableStateOf(true) }
    var promoCoupon by remember { mutableStateOf<HomeCoupon?>(null) }
    // Customer-only promotion eligibility: authenticated customer account AND
    // the Customer workspace is the active layer. The promo Dialog renders in
    // its own window, so without the isActive gate it leaks over the
    // preserved Rider/Partner/Admin layers after workspace switches.
    val promoEligible = isActive && accountRole == "customer"
    LaunchedEffect(showPromo, promoEligible) {
        if (showPromo && promoEligible && promoCoupon == null) {
            runCatching {
                val coupons = ApiClient.fetchHomeCoupons()
                promoCoupon = coupons.firstOrNull { it.type == "percent" } ?: coupons.firstOrNull()
            }
        }
    }
    val locPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) {
        context.getSharedPreferences("fb_onboarding", Context.MODE_PRIVATE)
            .edit().putBoolean("loc_explained", true).apply()
        showExplainer = false
    }

    // Cart flushes before entering Checkout. Checkout does its own
    // authoritative read, so the shell only needs the initial snapshot.
    LaunchedEffect(Unit) {
        runCatching { ApiClient.fetchCart() }.onSuccess(::acceptCart)
    }

    // Load the unified profile once so the shared header avatar (and later
    // screens) show the uploaded photo without per-screen requests.
    LaunchedEffect(Unit) { runCatching { ProfileRepository.load(email) } }

    Scaffold(
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        bottomBar = {
            FoodBuzzBottomNavigation(
                items = listOf(
                    CustomerNavItem(R.drawable.ic_nav2_food, stringResource(R.string.food)),
                    CustomerNavItem(R.drawable.ic_nav2_grocery, stringResource(R.string.grocery)),
                    CustomerNavItem(R.drawable.ic_nav2_search, stringResource(R.string.search)),
                    CustomerNavItem(R.drawable.ic_nav2_carts, stringResource(R.string.carts)),
                    CustomerNavItem(R.drawable.ic_nav2_account, stringResource(R.string.account)),
                ),
                selectedIndex = when (screen) {
                    is CustomerScreen.Grocery -> 1
                    is CustomerScreen.Search -> 2
                    is CustomerScreen.Cart, is CustomerScreen.Checkout -> 3
                    is CustomerScreen.Account, is CustomerScreen.Wallet, is CustomerScreen.Addresses, is CustomerScreen.Support,
                    is CustomerScreen.Orders, is CustomerScreen.OrderDetail, is CustomerScreen.Favourites -> 4
                    else -> 0
                },
                cartBadgeCount = derivedCartCount,
                onSelect = { idx ->
                    if (idx == 4) openAccountPage(CustomerScreen.Account) else screen = when (idx) {
                        1 -> CustomerScreen.Grocery
                        2 -> CustomerScreen.Search
                        3 -> CustomerScreen.Cart
                        else -> CustomerScreen.Home
                    }
                },
            )
        },
    ) { padding ->
        Box(modifier = Modifier.padding(padding)) {

    // System Back for the customer workspace. Gated on isActive: visited
    // workspaces stay composed (hidden preserved layers), and their handlers
    // must never steal Back from the visible workspace's detail screens.
    // Enabled only when this shell has somewhere to pop back to; at the
    // workspace root ([Home] only) the system default (exit) applies.
    // Dialogs registered later (promo popup etc.) win via LIFO ordering.
    BackHandler(enabled = isActive && backStack.size > 1) {
        val popped = backStack.dropLast(1)
        backStack = popped
        screen = popped.last()
    }

    if (showExplainer) {
        // Explainer overlay dismisses on Back before any stack navigation.
        BackHandler {
            context.getSharedPreferences("fb_onboarding", Context.MODE_PRIVATE)
                .edit().putBoolean("loc_explained", true).apply()
            showExplainer = false
        }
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
    } else {
        val preservedScreens = listOf<CustomerScreen>(
            CustomerScreen.Home,
            CustomerScreen.Grocery,
            CustomerScreen.Search,
            CustomerScreen.Account,
            CustomerScreen.Orders,
            CustomerScreen.Favourites,
            CustomerScreen.Cart,
        )
        LaunchedEffect(screen) {
            if (screen in preservedScreens && screen !in visitedScreens) {
                visitedScreens = visitedScreens + screen
            }
        }

        @Composable
        fun ScreenContent(s: CustomerScreen, active: Boolean) {
            androidx.compose.runtime.CompositionLocalProvider(
                com.foodbuzz.ui.LocalProductFavorites provides favorites,
                LocalGuestAuth provides (if (guest) ::showGuestAuth else null),
            ) {
            when (s) {
        is CustomerScreen.Home -> HomeScreen(
            email = email,
            onOpenRestaurant = { screen = CustomerScreen.Restaurant(it.id, it.name) },
            onOpenCart = { screen = CustomerScreen.Cart },
            onOpenOrders = { openAccountPage(CustomerScreen.Orders) },
            onLogout = onLogout,
            onSwitchWorkspace = onSwitchWorkspace,
            onOpenAccount = { openAccountPage(CustomerScreen.Account) },
            onOpenGrocery = { screen = CustomerScreen.Grocery },
            onOpenExplore = { preset -> screen = CustomerScreen.Explore(preset) },
            cartState = confirmedCart,
            onCartStateChange = ::acceptCart,
            cartSync = cartSync,
            isActive = active,
            onSearchSubmitted = { text ->
                searchHandoffTick++
                searchHandoff = text to searchHandoffTick
                screen = CustomerScreen.Search
            },
        )
        is CustomerScreen.Restaurant -> RestaurantScreen(
            restaurantId = s.id,
            onBack = { screen = CustomerScreen.Home },
            onOpenCart = { screen = CustomerScreen.Cart },
            onOpenOrders = { openAccountPage(CustomerScreen.Orders) },
            onOpenAccount = { openAccountPage(CustomerScreen.Account) },
            cartState = confirmedCart,
            onCartStateChange = { confirmedCart = it },
            sync = cartSync,
        )
        is CustomerScreen.Cart -> CartScreen(
            onBack = { screen = CustomerScreen.Home },
            onBrowseRestaurants = { screen = CustomerScreen.Home },
            onCheckout = { openAccountPage(CustomerScreen.Checkout) },
            onOpenOrders = { openAccountPage(CustomerScreen.Orders) },
            onOpenAccount = { openAccountPage(CustomerScreen.Account) },
            onOpenRestaurant = { id, name -> screen = CustomerScreen.Restaurant(id, name) },
            isActive = active,
            cartState = confirmedCart,
            onCartStateChange = { confirmedCart = it },
            sync = cartSync,
        )
        is CustomerScreen.Checkout -> CheckoutScreen(
            onBack = { screen = CustomerScreen.Cart },
            onOrderPlaced = { orderId ->
                confirmedCart = null
                cartScope.launch { runCatching { ApiClient.fetchCart() }.onSuccess(::acceptCart) }
                screen = CustomerScreen.OrderDetail(orderId)
            },
            onOpenOrders = { openAccountPage(CustomerScreen.Orders) },
        )
        is CustomerScreen.Orders -> OrdersScreen(
            onBack = { screen = CustomerScreen.Home },
            onOpenOrder = { screen = CustomerScreen.OrderDetail(it) },
            onOpenCart = { screen = CustomerScreen.Cart },
            beforeReorder = { cartSync.flush() },
            onCartConfirmed = ::acceptCart,
            isActive = active,
        )
        is CustomerScreen.Search -> com.foodbuzz.ui.SearchScreen(
            onOpenRestaurant = { screen = CustomerScreen.Restaurant(it.id, it.name) },
            onOpenGrocery = { screen = CustomerScreen.Grocery },
            onOpenOrders = { openAccountPage(CustomerScreen.Orders) },
            onOpenAccount = { openAccountPage(CustomerScreen.Account) },
            pendingSearch = searchHandoff,
        )
        is CustomerScreen.Grocery -> com.foodbuzz.ui.GroceryScreen(
            onOpenRestaurant = { screen = CustomerScreen.Restaurant(it.id, it.name) },
            cartState = confirmedCart,
            cartSync = cartSync,
            onOpenOrders = { openAccountPage(CustomerScreen.Orders) },
            onOpenAccount = { openAccountPage(CustomerScreen.Account) },
            onCartConfirmed = ::acceptCart,
            isActive = active,
        )
        is CustomerScreen.Account -> com.foodbuzz.ui.AccountScreen(
            email = email,
            isActive = active,
            onOpenOrders = { openAccountPage(CustomerScreen.Orders) },
            onOpenFavourites = { screen = CustomerScreen.Favourites },
            onOpenAddresses = { screen = CustomerScreen.Addresses },
            onLogout = onLogout,
            onOpenWallet = { screen = CustomerScreen.Wallet },
            onOpenRewards = { screen = CustomerScreen.Rewards },
            onOpenPro = { screen = CustomerScreen.Pro },
            onOpenSupport = { screen = CustomerScreen.Support() },
        )
        is CustomerScreen.Support -> com.foodbuzz.ui.SupportCenterScreen(
            onBack = { screen = s.orderId?.let { CustomerScreen.OrderDetail(it) } ?: CustomerScreen.Account },
            initialOrderId = s.orderId,
            isActive = active,
        )
        is CustomerScreen.Wallet -> com.foodbuzz.ui.WalletScreen(
            canFund = accountRole == "customer",
            onBack = { screen = CustomerScreen.Account },
            onOpenLoyalty = { screen = CustomerScreen.Rewards },
            onOpenPro = { screen = CustomerScreen.Pro },
        )
        is CustomerScreen.Rewards -> com.foodbuzz.ui.RewardsScreen(
            onBack = { screen = CustomerScreen.Account },
            onOpenWallet = { screen = CustomerScreen.Wallet },
        )
        is CustomerScreen.Pro -> com.foodbuzz.ui.ProScreen(
            onBack = { screen = CustomerScreen.Account },
            onOpenWallet = { screen = CustomerScreen.Wallet },
        )
        is CustomerScreen.Addresses -> com.foodbuzz.ui.AddressesScreen(
            onBack = { screen = CustomerScreen.Account },
        )
        is CustomerScreen.Favourites -> com.foodbuzz.ui.FavouritesHubScreen(
            onBack = { screen = CustomerScreen.Account },
            onOpenRestaurant = { id, name -> screen = CustomerScreen.Restaurant(id, name) },
            onOpenCart = { screen = CustomerScreen.Cart },
            isActive = active,
            cart = confirmedCart,
            sync = cartSync,
            onCartChanged = ::acceptCart,
        )
        is CustomerScreen.Explore -> RestaurantExploreScreen(
            state = exploreState,
            presetSort = s.presetSort,
            onBack = { screen = CustomerScreen.Home },
            onOpenRestaurant = { screen = CustomerScreen.Restaurant(it.id, it.name) },
        )
        is CustomerScreen.OrderDetail -> OrderDetailScreen(
            orderId = s.id,
            onBack = { screen = CustomerScreen.Orders },
            onOpenRestaurant = { screen = CustomerScreen.Restaurant(it.id, it.name) },
            onOpenAccount = { openAccountPage(CustomerScreen.Account) },
            onOpenCart = { screen = CustomerScreen.Cart },
            onOpenSupport = { screen = CustomerScreen.Support(s.id) },
            beforeReorder = { cartSync.flush() },
            onCartConfirmed = ::acceptCart,
            isActive = active,
        )
            }
            }
        }

        Box(modifier = Modifier.fillMaxSize()) {
            for (ps in preservedScreens.filter { it in visitedScreens }) {
                val isActiveScreen = screen == ps
                Box(
                    Modifier.then(if (isActiveScreen) Modifier.fillMaxSize() else Modifier.hiddenPreserved),
                ) {
                    ScreenContent(ps, active = isActiveScreen && isActive)
                }
            }
            if (screen !in preservedScreens) {
                ScreenContent(screen, active = isActive)
            }
        }
    }

    val activePromo = promoCoupon
    if (!showExplainer && promoEligible && showPromo && screen is CustomerScreen.Home && activePromo != null) {
        val clipboard = LocalClipboardManager.current
        var copied by remember { mutableStateOf(false) }
        val scaleAnim = androidx.compose.runtime.remember { Animatable(0.85f) }
        val alphaAnim = androidx.compose.runtime.remember { Animatable(0f) }
        LaunchedEffect(Unit) {
            alphaAnim.animateTo(1f, tween(220, easing = FastOutSlowInEasing))
            scaleAnim.animateTo(1f, spring(dampingRatio = 0.72f, stiffness = 260f))
        }
        LaunchedEffect(copied) {
            if (copied) {
                kotlinx.coroutines.delay(2400)
                copied = false
            }
        }
        val coupon = activePromo
        val savingsText = when (coupon.type) {
            "free_delivery" -> tr(R.string.msg_free_delivery, "Free Delivery")
            "percent" -> coupon.maxDiscountPoisha?.let { tr(R.string.msg_tk_1, "Tk. %1\$s", it / 100) } ?: tr(R.string.msg_1_off, "%1\$s%% OFF", coupon.value)
            else -> if (coupon.value % 100 == 0) tr(R.string.msg_tk_1, "Tk. %1\$s", coupon.value / 100) else formatTakaPublic(coupon.value)
        }
        val ticketRightTop = when (coupon.type) {
            "percent" -> tr(R.string.msg_1_off, "%1\$s%% OFF", coupon.value)
            "free_delivery" -> tr(R.string.msg_free, "FREE")
            else -> tr(R.string.msg_1_off_42, "%1\$s OFF", formatTakaPublic(coupon.value))
        }
        val ticketRightBottom = when (coupon.type) {
            "percent" -> coupon.maxDiscountPoisha?.let { tr(R.string.msg_up_to_1, "up to %1\$s", formatTakaPublic(it)) }
            "free_delivery" -> tr(R.string.msg_delivery, "DELIVERY")
            else -> null
        }
        val saveFact = when (coupon.type) {
            "free_delivery" -> tr(R.string.msg_free_delivery_included, "Free delivery included")
            "percent" -> coupon.maxDiscountPoisha?.let { tr(R.string.msg_save_up_to_1, "Save up to %1\$s", formatTakaPublic(it)) } ?: tr(R.string.msg_save_1, "Save %1\$s%%", coupon.value)
            else -> tr(R.string.msg_save_1_295, "Save %1\$s", formatTakaPublic(coupon.value))
        }
        Dialog(
            onDismissRequest = { showPromo = false },
            properties = DialogProperties(usePlatformDefaultWidth = false),
        ) {
            Box(
                modifier = Modifier.fillMaxSize().padding(horizontal = 20.dp),
                contentAlignment = Alignment.Center,
            ) {
                // ── Premium promotional modal (dynamic coupon data) ───────
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .widthIn(max = 400.dp)
                        .graphicsLayer(scaleX = scaleAnim.value, scaleY = scaleAnim.value, alpha = alphaAnim.value)
                        .clip(RoundedCornerShape(28.dp))
                        .background(CreamBg),
                ) {
                    // Burgundy photo header + gold wave + ribbon badge + close
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(158.dp)
                            .background(MaroonGradient),
                    ) {
                        Box(modifier = Modifier.align(Alignment.CenterEnd).width(230.dp).fillMaxHeight()) {
                            FoodBuzzIcon(FoodBuzzIcons.Biryani, tint = BrandGold, size = 84.dp, modifier = Modifier.align(Alignment.Center))
                            AsyncImage(
                                model = "https://thumb.wikimedia.org/wikipedia/commons/thumb/3/38/Dum_Biryani_Plate.jpg/960px-Dum_Biryani_Plate.jpg",
                                contentDescription = tr(R.string.msg_special_offer_food, "Special offer food"),
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize(),
                            )
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .background(Brush.horizontalGradient(listOf(Color(0xFF780020).copy(alpha = 0.95f), Color.Transparent))),
                            )
                        }
                        FoodBuzzIcon(FoodBuzzIcons.Star, tint = BrandGold, size = 19.dp, modifier = Modifier.align(Alignment.CenterStart).padding(start = 22.dp, bottom = 26.dp))
                        FoodBuzzIcon(FoodBuzzIcons.Star, tint = BrandGold, size = 15.dp, modifier = Modifier.align(Alignment.TopEnd).padding(top = 30.dp, end = 96.dp))
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .padding(12.dp)
                                .size(38.dp)
                                .clip(CircleShape)
                                .background(Color.White)
                                .clickable { showPromo = false }
                                .semantics { contentDescription = tr(R.string.msg_close_offer, "Close offer") },
                            contentAlignment = Alignment.Center,
                        ) {
                            FoodBuzzIcon(FoodBuzzIcons.Close, tint = Maroon, size = 17.dp)
                        }
                        // Curved gold divider along the header bottom
                        Canvas(modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(30.dp)) {
                            val wave = Path().apply {
                                moveTo(0f, size.height * 0.55f)
                                quadraticBezierTo(size.width * 0.30f, size.height * 1.30f, size.width * 0.58f, size.height * 0.75f)
                                quadraticBezierTo(size.width * 0.82f, size.height * 0.35f, size.width, size.height * 0.65f)
                                lineTo(size.width, size.height)
                                lineTo(0f, size.height)
                                close()
                            }
                            drawPath(wave, Brush.horizontalGradient(listOf(BrandGold, BrandOrange)))
                        }
                        // Ribbon badge overlapping the wave
                        Row(
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .padding(bottom = 6.dp)
                                .clip(RoundedCornerShape(16.dp))
                                .background(Brush.horizontalGradient(listOf(BrandGold, BrandOrange)))
                                .shadow(6.dp, RoundedCornerShape(16.dp))
                                .padding(horizontal = 18.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            FoodBuzzIcon(FoodBuzzIcons.Gift, tint = Color(0xFF390014), size = 20.dp)
                            Spacer(Modifier.width(8.dp))
                            Text(
                                tr(R.string.msg_special_offer_for_you, "Special Offer for You!"),
                                fontSize = 16.sp,
                                fontWeight = FontWeight.ExtraBold,
                                fontStyle = androidx.compose.ui.text.font.FontStyle.Italic,
                                color = Color(0xFF390014),
                            )
                        }
                    }

                    Column(
                        modifier = Modifier.padding(horizontal = 24.dp, vertical = 20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(
                            tr(R.string.msg_hurry_save_up_to, "Hurry! Save up to"),
                            fontSize = 26.sp,
                            fontWeight = FontWeight.ExtraBold,
                            fontStyle = androidx.compose.ui.text.font.FontStyle.Italic,
                            color = Color(0xFF780020),
                            textAlign = TextAlign.Center,
                        )
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
                            FoodBuzzIcon(FoodBuzzIcons.Star, tint = BrandGold, size = 18.dp)
                            Spacer(Modifier.width(10.dp))
                            Text(
                                savingsText,
                                fontSize = 42.sp,
                                fontWeight = FontWeight.ExtraBold,
                                fontStyle = androidx.compose.ui.text.font.FontStyle.Italic,
                                color = BrandOrange,
                            )
                            Spacer(Modifier.width(10.dp))
                            FoodBuzzIcon(FoodBuzzIcons.Star, tint = BrandGold, size = 18.dp)
                        }
                        Spacer(Modifier.height(8.dp))
                        Text(
                            tr(R.string.msg_order_and_enjoy_your_perks_now_use_code_1_in_your_ca, "Order and enjoy your perks now. Use code %1\$s in your cart:", coupon.code),
                            fontSize = 14.5.sp,
                            color = Color(0xFF4A4450),
                            textAlign = TextAlign.Center,
                            lineHeight = 20.sp,
                        )
                        Spacer(Modifier.height(16.dp))

                        // Ticket-style coupon (tap to copy)
                        Box(modifier = Modifier.fillMaxWidth()) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(68.dp)
                                    .clip(RoundedCornerShape(18.dp))
                                    .clickable {
                                        clipboard.setText(AnnotatedString(coupon.code))
                                        copied = true
                                    }
                                    .semantics { contentDescription = tr(R.string.msg_copy_coupon_code_1, "Copy coupon code %1\$s", coupon.code) },
                            ) {
                                Box(
                                    modifier = Modifier.weight(1.15f).fillMaxHeight().background(MaroonGradient),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        if (copied) tr(R.string.msg_copied, "✓ Copied!") else coupon.code,
                                        fontSize = 20.sp,
                                        fontWeight = FontWeight.ExtraBold,
                                        color = Color.White,
                                        letterSpacing = 1.sp,
                                    )
                                }
                                Box(
                                    modifier = Modifier.weight(0.85f).fillMaxHeight().background(Color(0xFFFDEBD2)),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                        Text(
                                            ticketRightTop,
                                            fontSize = 17.sp,
                                            fontWeight = FontWeight.ExtraBold,
                                            fontStyle = androidx.compose.ui.text.font.FontStyle.Italic,
                                            color = Color(0xFF780020),
                                        )
                                        ticketRightBottom?.let {
                                            Text(it, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Color(0xFF780020))
                                        }
                                    }
                                }
                            }
                            // Ticket notches
                            Box(
                                modifier = Modifier
                                    .align(Alignment.CenterStart)
                                    .offset(x = (-9).dp)
                                    .size(18.dp)
                                    .clip(CircleShape)
                                    .background(CreamBg),
                            )
                            Box(
                                modifier = Modifier
                                    .align(Alignment.CenterEnd)
                                    .offset(x = 9.dp)
                                    .size(18.dp)
                                    .clip(CircleShape)
                                    .background(CreamBg),
                            )
                        }
                        Text(
                            if (copied) tr(R.string.msg_code_copied_paste_it_in_your_cart, "✓ Code copied — paste it in your cart") else tr(R.string.msg_tap_the_ticket_to_copy_the_code, "⧉ Tap the ticket to copy the code"),
                            fontSize = 12.5.sp,
                            fontWeight = if (copied) FontWeight.Bold else FontWeight.Normal,
                            color = if (copied) Color(0xFF15803D) else Color(0xFF9A909D),
                            modifier = Modifier.padding(top = 8.dp),
                        )
                        Spacer(Modifier.height(14.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center,
                        ) {
                            FoodBuzzIcon(FoodBuzzIcons.Carts, tint = Maroon, size = 17.dp)
                            Spacer(Modifier.width(6.dp))
                            Text(
                                if (coupon.minOrderPoisha > 0) tr(R.string.msg_on_orders_over_1, "On orders over %1\$s", formatTakaPublic(coupon.minOrderPoisha)) else tr(R.string.msg_on_all_orders, "On all orders"),
                                fontSize = 13.5.sp,
                                color = Color(0xFF4A4450),
                            )
                            Spacer(Modifier.width(14.dp))
                            Box(modifier = Modifier.width(1.dp).height(18.dp).background(Color(0xFFEFE3D8)))
                            Spacer(Modifier.width(14.dp))
                            Text("％", fontSize = 15.sp, fontWeight = FontWeight.ExtraBold, color = Color(0xFF780020))
                            Spacer(Modifier.width(6.dp))
                            Text(saveFact, fontSize = 13.5.sp, color = Color(0xFF4A4450))
                        }
                        Spacer(Modifier.height(20.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .height(54.dp)
                                    .clip(RoundedCornerShape(999.dp))
                                    .background(Color.White)
                                    .border(1.5.dp, Maroon, RoundedCornerShape(999.dp))
                                    .clickable { showPromo = false },
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(tr(R.string.msg_maybe_later, "Maybe later"), fontSize = 15.sp, fontWeight = FontWeight.Bold, color = Color(0xFF780020))
                            }
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .height(54.dp)
                                    .clip(RoundedCornerShape(999.dp))
                                    .background(Brush.horizontalGradient(listOf(BrandGold, BrandOrange)))
                                    .clickable {
                                        showPromo = false
                                        screen = CustomerScreen.Cart
                                    },
                                contentAlignment = Alignment.Center,
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    FoodBuzzIcon(FoodBuzzIcons.Carts, tint = Color(0xFF390014), size = 20.dp)
                                    Spacer(Modifier.width(7.dp))
                                    Text(tr(R.string.msg_order_now, "Order now"), fontSize = 15.sp, fontWeight = FontWeight.ExtraBold, color = Color(0xFF390014))
                                }
                            }
                        }
                    }
                }
            }
        }
    }
        }
    }
}

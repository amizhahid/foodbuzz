package com.foodbuzz.ui

import com.foodbuzz.ui.profile.ProfileUi

import com.foodbuzz.ui.profile.ProfileRepository

import com.foodbuzz.ui.profile.FoodBuzzProfileSettings

import com.foodbuzz.ui.profile.FoodBuzzAvatar

import androidx.compose.foundation.verticalScroll

import androidx.compose.foundation.rememberScrollState

import android.Manifest
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.foodbuzz.data.Address
import com.foodbuzz.data.ApiClient
import com.foodbuzz.data.ApiException
import com.foodbuzz.data.Me
import kotlinx.coroutines.launch

/**
 * Account tab (foodpanda-style): profile header, Pro banner, Orders /
 * Favourites / Addresses shortcuts, wallet row, perks & general sections.
 */
@Composable
fun AccountScreen(
    email: String,
    onOpenOrders: () -> Unit,
    onOpenFavourites: () -> Unit,
    onOpenAddresses: () -> Unit,
    onLogout: () -> Unit,
    onOpenWallet: () -> Unit = {},
    onOpenRewards: () -> Unit = {},
    onOpenSubscription: () -> Unit = {},
) {
    var me by remember { mutableStateOf<Me?>(null) }
    var walletAvailable by remember { mutableStateOf<Int?>(null) }
    // Live loyalty summary for the rewards/subscription rows (Test 23): the
    // rows show the real server balance/plan and open LoyaltyScreen. A load
    // failure keeps the rows functional (tap still opens the screen, which
    // shows its own Retry state) — never fake points.
    var loyaltyMe by remember { mutableStateOf<com.foodbuzz.data.LoyaltyMe?>(null) }
    LaunchedEffect(Unit) {
        runCatching { walletAvailable = ApiClient.fetchWallet().availablePoisha }
        runCatching { loyaltyMe = ApiClient.fetchLoyaltyMe() }
    }
    var error by remember { mutableStateOf<String?>(null) }
    var showPro by remember { mutableStateOf(false) }
    var showVouchers by remember { mutableStateOf(false) }
    // Help / Terms / Partner each expand independently (Test 23: they
    // previously shared one flag, so toggling one showed the other's text).
    var showHelpCenter by remember { mutableStateOf(false) }
    var showPartner by remember { mutableStateOf(false) }
    var showTerms by remember { mutableStateOf(false) }
    var copiedCode by remember { mutableStateOf<String?>(null) }
    var verifySent by remember { mutableStateOf(false) }
    var verifyCode by remember { mutableStateOf("") }
    var verifyDevCode by remember { mutableStateOf<String?>(null) }
    var verifyBusy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current

    LaunchedEffect(Unit) {
        try {
            me = ApiClient.fetchMe()
        } catch (e: ApiException) {
            error = friendlyError(e.code)
        } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
            error = e.message ?: "Couldn't load profile"
        }
    }

    val displayName = me?.displayName?.takeIf { it.isNotBlank() }
        ?: email.substringBefore("@")
    val initial = displayName.take(1).uppercase()

    val listState = rememberLazyListState()
    val headerCollapse = rememberHeaderCollapseProgress(listState)

    var unifiedProfile by remember { mutableStateOf<ProfileUi?>(null) }
    var showProfileSettings by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { runCatching { unifiedProfile = ProfileRepository.load(email) } }

    if (showProfileSettings) {
        val currentProfile = unifiedProfile ?: me?.let { ProfileUi.fromMe(it, email) }
        if (currentProfile != null) {
            Column(modifier = Modifier.fillMaxSize().background(CreamBg)) {
                FoodBuzzAppHeader(title = "Profile Settings", titleIcon = FoodBuzzIcons.Person, onBack = { showProfileSettings = false }, onBellClick = null, onAvatarClick = null)
                Column(modifier = Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp)) {
                    FoodBuzzProfileSettings(profile = currentProfile, onProfileChanged = { scope.launch { runCatching { unifiedProfile = ProfileRepository.load(email, force = true) } } })
                    Spacer(Modifier.height(24.dp))
                }
            }
            return
        }
    }

    Column(modifier = Modifier.fillMaxSize().background(CreamBg)) {
        FoodBuzzAppHeader(
            title = "Account",
            titleIcon = FoodBuzzIcons.Account,
            onBellClick = onOpenOrders,
            onAvatarClick = null,
            avatarUrl = unifiedProfile?.avatarUrl,
            avatarName = displayName,
            collapseProgress = headerCollapse,
        )
    LazyColumn(
        state = listState,
        modifier = Modifier.weight(1f).fillMaxWidth(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item { ErrorText(error) }
        item {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().clickable { showProfileSettings = true }) {
                FoodBuzzAvatar(
                    avatarUrl = unifiedProfile?.avatarUrl,
                    name = displayName,
                    size = 58.dp,
                    background = Color(0xFFF5A623),
                    foreground = Color.White,
                )
                Spacer(Modifier.width(14.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(displayName, fontSize = 19.sp, fontWeight = FontWeight.Bold)
                    Text(email, fontSize = 13.sp, color = Color(0xFF756B78))
                    Text("View profile →", fontSize = 12.5.sp, color = BrandOrange, fontWeight = FontWeight.SemiBold)
                }
                me?.role?.takeIf { it.isNotBlank() && it != "customer" }?.let { role ->
                    Box(
                        modifier = Modifier.clip(RoundedCornerShape(999.dp)).background(Color(0xFFF3EDE6))
                            .padding(horizontal = 10.dp, vertical = 4.dp),
                    ) {
                        Text(role.replaceFirstChar { it.uppercase() }, fontSize = 11.5.sp, fontWeight = FontWeight.Bold, color = Color(0xFF756B78))
                    }
                }
            }
        }
        item {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(20.dp))
                    .background(MaroonGradient)
                    .clickable { showPro = !showPro },
            ) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .offset(x = 44.dp, y = 52.dp)
                        .size(150.dp)
                        .clip(CircleShape)
                        .background(BrandOrange.copy(alpha = 0.16f)),
                )
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        FoodBuzzIcon(FoodBuzzIcons.Crown, tint = BrandGold, size = 28.dp)
                        Spacer(Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Save on your future orders with FoodBuzz Pro", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.ExtraBold, lineHeight = 21.sp)
                            Spacer(Modifier.height(4.dp))
                            Text("Learn more →", color = Color.White.copy(alpha = 0.88f), fontSize = 12.5.sp, fontWeight = FontWeight.Bold)
                        }
                        FoodBuzzIcon(FoodBuzzIcons.Crown, tint = BrandGold, size = 44.dp)
                    }
                    if (showPro) {
                        Spacer(Modifier.height(10.dp))
                        Text(
                            "Members get free delivery on larger orders and member-only vouchers. Launching soon — the codes below already work in your cart today.",
                            color = Color.White.copy(alpha = 0.92f),
                            fontSize = 13.sp,
                            lineHeight = 18.sp,
                        )
                    }
                }
            }
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                AccountShortcut(modifier = Modifier.weight(1f), iconRes = FoodBuzzIcons.Receipt, label = "Orders") { onOpenOrders() }
                AccountShortcut(modifier = Modifier.weight(1f), iconRes = FoodBuzzIcons.Heart, label = "Favourites", iconTint = Color(0xFFE11D48)) { onOpenFavourites() }
                AccountShortcut(modifier = Modifier.weight(1f), iconRes = FoodBuzzIcons.Pin, label = "Addresses") { onOpenAddresses() }
            }
        }
        item {
            Card(
                shape = RoundedCornerShape(18.dp),
                modifier = Modifier.fillMaxWidth().clickable { onOpenWallet() },
            ) {
                Row(modifier = Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    FoodBuzzIcon(FoodBuzzIcons.Wallet, tint = Maroon, size = 28.dp)
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Wallet", fontSize = 16.sp, fontWeight = FontWeight.Bold)
                        Text(
                            walletAvailable?.let { "Available ${formatTaka(it)} — tap to view history" } ?: "Tap to view balance & history",
                            fontSize = 12.5.sp,
                            color = Color(0xFF756B78),
                            lineHeight = 17.sp,
                        )
                    }
                    Text(walletAvailable?.let { formatTaka(it) } ?: "—", fontSize = 16.sp, fontWeight = FontWeight.ExtraBold, color = BrandOrange)
                }
            }
        }
        item {
            Card(
                shape = RoundedCornerShape(18.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        FoodBuzzIcon(FoodBuzzIcons.Email, tint = Maroon, size = 20.dp)
                        Spacer(Modifier.width(8.dp))
                        Text("Email verification", fontSize = 16.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                        if (me?.emailVerified == true) {
                            Box(
                                modifier = Modifier.clip(RoundedCornerShape(999.dp)).background(Color(0xFFDCFCE7))
                                    .padding(horizontal = 10.dp, vertical = 4.dp),
                            ) {
                                Text("Verified ✓", fontSize = 11.5.sp, fontWeight = FontWeight.Bold, color = Color(0xFF166534))
                            }
                        }
                    }
                    Spacer(Modifier.height(4.dp))
                    if (me?.emailVerified == true) {
                        Text("Your email is verified. Thanks!", fontSize = 13.sp, color = Color(0xFF756B78))
                    } else if (!verifySent) {
                        Text(
                            "Optional — your account works without it. Verify to enable password resets by email code.",
                            fontSize = 13.sp,
                            color = Color(0xFF756B78),
                        )
                        Spacer(Modifier.height(10.dp))
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(999.dp))
                                .background(Brush.horizontalGradient(listOf(BrandGold, BrandOrange)))
                                .clickable(enabled = !verifyBusy) {
                                verifyBusy = true
                                scope.launch {
                                    try {
                                        verifyDevCode = ApiClient.requestEmailVerification()
                                        verifySent = true
                                    } catch (e: ApiException) {
                                        error = friendlyError(e.code)
                                    } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
                                        error = e.message ?: "Couldn't send verification code"
                                    } finally {
                                        verifyBusy = false
                                    }
                                }
                            }
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(vertical = 13.dp),
                                horizontalArrangement = Arrangement.Center,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text("➤", fontSize = 14.sp, fontWeight = FontWeight.ExtraBold, color = Color(0xFF390014))
                                Spacer(Modifier.width(7.dp))
                                Text("Send verification code", fontWeight = FontWeight.ExtraBold, fontSize = 14.sp, color = Color(0xFF390014))
                            }
                        }
                    } else {
                        Text("Enter the 6-digit code sent to your email.", fontSize = 13.sp, color = Color(0xFF756B78))
                        verifyDevCode?.let { Text("Dev mode code: $it", fontSize = 13.sp) }
                        Spacer(Modifier.height(10.dp))
                        OutlinedTextField(
                            value = verifyCode,
                            onValueChange = { verifyCode = it.filter(Char::isDigit).take(6) },
                            label = { Text("Verification code") },
                            singleLine = true,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.fillMaxWidth().bringFocusedIntoView(),
                        )
                        Spacer(Modifier.height(10.dp))
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(999.dp))
                                .background(
                                    brush = if (verifyBusy || verifyCode.length != 6) SolidColor(Color(0xFFF3E4D8))
                                    else Brush.horizontalGradient(listOf(BrandGold, BrandOrange)),
                                )
                                .clickable(enabled = !verifyBusy && verifyCode.length == 6) {
                                verifyBusy = true
                                scope.launch {
                                    try {
                                        ApiClient.verifyEmailCode(verifyCode.trim())
                                        me = me?.copy(emailVerified = true)
                                        verifySent = false
                                        verifyCode = ""
                                    } catch (e: ApiException) {
                                        error = friendlyError(e.code)
                                    } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
                                        error = e.message ?: "Couldn't verify email"
                                    } finally {
                                        verifyBusy = false
                                    }
                                }
                            }
                        ) {
                            Box(modifier = Modifier.fillMaxWidth().padding(vertical = 13.dp), contentAlignment = Alignment.Center) {
                                Text("Verify email", fontWeight = FontWeight.ExtraBold, fontSize = 14.sp, color = Color(0xFF390014))
                            }
                        }
                    }
                }
            }
        }
        item {
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    FoodBuzzIcon(FoodBuzzIcons.Gift, tint = Maroon, size = 19.dp)
                    Spacer(Modifier.width(7.dp))
                    Text("Perks for you", fontSize = 16.sp, fontWeight = FontWeight.ExtraBold)
                }
                Spacer(Modifier.height(8.dp))
                PerkRow(FoodBuzzIcons.Crown, "Become a pro") { showPro = !showPro }
                if (showPro) {
                    Text(
                        "FoodBuzz Pro: free delivery on orders over ৳500 plus member vouchers. Coming soon.",
                        fontSize = 13.sp, color = Color(0xFF756B78), modifier = Modifier.padding(start = 44.dp, bottom = 6.dp),
                    )
                }
                PerkRow(FoodBuzzIcons.Ticket, "Vouchers") { showVouchers = !showVouchers }
                if (showVouchers) {
                    Column(modifier = Modifier.padding(start = 44.dp, bottom = 6.dp)) {
                        VoucherRow("WELCOME10", "10% off up to ৳100 (min. order ৳300)") { code ->
                            clipboard.setText(AnnotatedString(code))
                            copiedCode = code
                        }
                        VoucherRow("FREEDEL", "Free delivery (min. order ৳500)") { code ->
                            clipboard.setText(AnnotatedString(code))
                            copiedCode = code
                        }
                        copiedCode?.let { Text("Copied $it — paste it in your cart", fontSize = 12.5.sp, color = PandaPink) }
                    }
                }
                PerkRow(FoodBuzzIcons.Gift, "Invite friends") {
                    val intent = Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_TEXT, "Hungry? Order on FoodBuzz with code WELCOME10 for 10% off your first order!")
                    }
                    runCatching { context.startActivity(Intent.createChooser(intent, "Invite friends")) }
                }
                // Test 23: rewards are live — show the real balance and open
                // the functional loyalty screen (was a "Launching soon"
                // placeholder that expanded inline and went nowhere).
                AccountPerkRowWithSubtitle(
                    iconRes = FoodBuzzIcons.Star,
                    title = "FoodBuzz rewards",
                    subtitle = loyaltyMe?.let { "${it.pointsBalance} points · tap to redeem & view history" }
                        ?: "Points, redeem & history",
                    onClick = onOpenRewards,
                )
                AccountPerkRowWithSubtitle(
                    iconRes = FoodBuzzIcons.Crown,
                    title = "FoodBuzz subscription",
                    subtitle = loyaltyMe?.let { loyalty ->
                        loyalty.subscription?.let { sub ->
                            "Active: ${sub.planName} until ${formatTime(sub.endsAt)}"
                        } ?: loyalty.plans.minByOrNull { it.pricePoisha }?.let { plan ->
                            "Plans from ${formatTaka(plan.pricePoisha)} · earn faster"
                        } ?: "View subscription plans"
                    } ?: "View subscription plans",
                    onClick = onOpenSubscription,
                )
            }
        }
        item {
            Column {
                Text("General", fontSize = 16.sp, fontWeight = FontWeight.ExtraBold)
                Spacer(Modifier.height(8.dp))
                PerkRow(FoodBuzzIcons.Chat, "Help center") { showHelpCenter = !showHelpCenter }
                if (showHelpCenter) {
                    Text(
                        "Need help with an order? Open Orders, tap your order, then Chat — the restaurant and your rider reply there. For payment issues, mention your order code (for example FB-XXXXXX) in that chat.",
                        fontSize = 13.sp, color = Color(0xFF756B78), modifier = Modifier.padding(start = 44.dp, bottom = 6.dp),
                    )
                }
                PerkRow(FoodBuzzIcons.Bell, "Order updates") { onOpenOrders() }
                PerkRow(FoodBuzzIcons.Store, "Become a partner") { showPartner = !showPartner }
                if (showPartner) {
                    Text(
                        "Partner and rider accounts are created at registration: sign out, tap sign up, and choose Restaurant, Grocery or Rider — then switch workspaces after signing in. Existing customer accounts can't be upgraded from here yet.",
                        fontSize = 13.sp, color = Color(0xFF756B78), modifier = Modifier.padding(start = 44.dp, bottom = 6.dp),
                    )
                }
                PerkRow(FoodBuzzIcons.Receipt, "Terms & policies") { showTerms = !showTerms }
                if (showTerms) {
                    Text(
                        "Demo terms: prices include all charges shown at checkout. bKash/Nagad payments are confirmed by TrxID verification before preparation; COD is collected on delivery. Scheduled orders are prepared at their scheduled time where possible.",
                        fontSize = 13.sp, color = Color(0xFF756B78), modifier = Modifier.padding(start = 44.dp, bottom = 6.dp),
                    )
                }
            }
        }
        item {
            Button(
                onClick = onLogout,
                colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Maroon),
                shape = RoundedCornerShape(999.dp),
                modifier = Modifier.fillMaxWidth().height(52.dp).border(1.5.dp, Maroon, RoundedCornerShape(999.dp)),
            ) { Text("↪ Logout", fontWeight = FontWeight.Bold, fontSize = 15.sp) }
            Spacer(Modifier.height(8.dp))
            Text("FoodBuzz • Version ${com.foodbuzz.BuildConfig.VERSION_NAME}", fontSize = 11.5.sp, color = Color(0xFF9A909D), modifier = Modifier.fillMaxWidth(), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        }
    }
    }
}

@Composable
private fun AccountShortcut(modifier: Modifier = Modifier, iconRes: Int, label: String, iconTint: Color = Maroon, onClick: () -> Unit) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .background(Color.White)
            .border(1.dp, Color(0xFFE9E0D4), RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 16.dp),
    ) {
        FoodBuzzIcon(iconRes, tint = iconTint, size = 27.dp)
        Spacer(Modifier.height(6.dp))
        Text(label, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun PerkRow(iconRes: Int, label: String, onClick: () -> Unit) {
    Column {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(Color.White)
                .border(1.dp, Color(0xFFF0E2D6), RoundedCornerShape(16.dp))
                .clickable(onClick = onClick)
                .padding(horizontal = 14.dp, vertical = 13.dp),
        ) {
            Box(modifier = Modifier.width(36.dp), contentAlignment = Alignment.Center) {
                FoodBuzzIcon(iconRes, tint = Maroon, size = 22.dp)
            }
            Text(label, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            Text("›", fontSize = 22.sp, color = Color(0xFF9A909D))
        }
        Spacer(Modifier.height(8.dp))
    }
}

/** Perks row with a live subtitle (rewards balance / active plan). Stateless
 *  so screenshot tests can render the exact Account rows. */
@Composable
internal fun AccountPerkRowWithSubtitle(iconRes: Int, title: String, subtitle: String, onClick: () -> Unit) {
    Column {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(Color.White)
                .border(1.dp, Color(0xFFF0E2D6), RoundedCornerShape(16.dp))
                .clickable(onClick = onClick)
                .padding(horizontal = 14.dp, vertical = 13.dp),
        ) {
            Box(modifier = Modifier.width(36.dp), contentAlignment = Alignment.Center) {
                FoodBuzzIcon(iconRes, tint = Maroon, size = 22.dp)
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(title, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                Text(subtitle, fontSize = 12.5.sp, color = Color(0xFF756B78))
            }
            Text("›", fontSize = 22.sp, color = Color(0xFF9A909D))
        }
        Spacer(Modifier.height(8.dp))
    }
}

@Composable
private fun VoucherRow(code: String, detail: String, onCopy: (String) -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().padding(vertical = 5.dp),
    ) {
        Box(
            modifier = Modifier.clip(RoundedCornerShape(10.dp)).background(Color(0xFFF8EFD9))
                .clickable { onCopy(code) }
                .padding(horizontal = 12.dp, vertical = 7.dp),
        ) {
            Text(code, fontSize = 13.sp, fontWeight = FontWeight.ExtraBold, color = PandaPinkDark)
        }
        Spacer(Modifier.width(10.dp))
        Text(detail, fontSize = 13.sp, color = Color(0xFF756B78), modifier = Modifier.weight(1f))
        Text("Copy", fontSize = 12.5.sp, fontWeight = FontWeight.Bold, color = PandaPink, modifier = Modifier.clickable { onCopy(code) })
    }
}

/** Saved-address management (Account → Addresses): list, add with device location, delete. */
@Composable
fun AddressesScreen(onBack: () -> Unit) {
    var addresses by remember { mutableStateOf<List<Address>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    // List LOAD failed (vs. genuinely empty): drives the Retry card and
    // suppresses the misleading "No saved addresses yet" text.
    var loadFailed by remember { mutableStateOf(false) }
    var saveSuccess by remember { mutableStateOf<String?>(null) }
    var addressText by remember { mutableStateOf("") }
    var area by remember { mutableStateOf("") }
    var latText by remember { mutableStateOf("") }
    var lngText by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var menuForId by remember { mutableStateOf<String?>(null) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            deviceLastLocation(context)?.let { (lat, lng) ->
                latText = "%.6f".format(lat)
                lngText = "%.6f".format(lng)
            }
        } else {
            error = "Location permission denied — enter coordinates manually."
        }
    }

    fun reload() {
        scope.launch {
            try {
                addresses = ApiClient.fetchAddresses()
                loadFailed = false
                error = null
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
                loadFailed = true
                error = friendlyNetworkError(e)
            } finally {
                loading = false
            }
        }
    }

    fun setDefaultAddress(address: Address) {
        scope.launch {
            runCatching { ApiClient.setDefaultAddress(address.id) }
                .onSuccess {
                    com.foodbuzz.data.DeliveryLocationStore.refreshFromBackend()
                    reload()
                }
                .onFailure { e ->
                    if (e is kotlinx.coroutines.CancellationException) throw e
                    error = friendlyNetworkError(e)
                }
        }
    }

    LaunchedEffect(Unit) { reload() }

    val listState = rememberLazyListState()
    val headerCollapse = rememberHeaderCollapseProgress(listState)

    Column(modifier = Modifier.fillMaxSize().background(CreamBg)) {
        FoodBuzzAppHeader(
            title = "Your Addresses",
            titleIcon = FoodBuzzIcons.Pin,
            onBack = onBack,
            onBellClick = null,
            onAvatarClick = null,
            collapseProgress = headerCollapse,
        )
    LazyColumn(
        state = listState,
        modifier = Modifier.weight(1f).fillMaxWidth(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (!loading && loadFailed && addresses.isEmpty()) {
            // Load failure is NOT an empty address book: say so, keep any
            // previously loaded list intact, and offer a direct Retry.
            item(key = "addresses-load-error") {
                Card(
                    shape = RoundedCornerShape(20.dp),
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = Color.White),
                    elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
                ) {
                    Column(modifier = Modifier.padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            "Couldn't load your saved addresses",
                            fontWeight = FontWeight.ExtraBold,
                            fontSize = 16.sp,
                            color = Color(0xFF24132F),
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            error ?: "Couldn't reach the server — check your connection and try again.",
                            color = Color(0xFF756B78),
                            fontSize = 13.sp,
                        )
                        Spacer(Modifier.height(12.dp))
                        Button(
                            onClick = {
                                loadFailed = false
                                error = null
                                loading = true
                                reload()
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = Maroon),
                            shape = RoundedCornerShape(999.dp),
                        ) { Text("Retry", fontWeight = FontWeight.Bold, color = Color.White) }
                    }
                }
            }
        } else if (error != null) {
            item { ErrorText(error) }
        }
        if (loading) {
            item { Box(modifier = Modifier.fillMaxWidth().height(400.dp), contentAlignment = Alignment.Center) { BrandLoader() } }
        } else if (!loadFailed && addresses.isEmpty()) {
            item { Text("No saved addresses yet. Add your home or office below.", color = Color(0xFF756B78)) }
        }
        items(addresses, key = { it.id }) { address ->
            Card(
                shape = RoundedCornerShape(20.dp),
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = Color.White),
                elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
            ) {
                Row(
                    modifier = Modifier
                        .padding(14.dp)
                        .clickable(enabled = !address.isDefault) { setDefaultAddress(address) },
                    verticalAlignment = Alignment.Top,
                ) {
                    Box(
                        modifier = Modifier.size(54.dp).clip(RoundedCornerShape(16.dp)).background(Color(0xFFFDECEC)),
                        contentAlignment = Alignment.Center,
                    ) {
                        FoodBuzzIcon(FoodBuzzIcons.Pin, tint = Maroon, size = 27.dp)
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                address.addressText,
                                fontWeight = FontWeight.ExtraBold,
                                fontSize = 16.5.sp,
                                color = Color(0xFF24132F),
                                modifier = Modifier.weight(1f),
                            )
                            if (address.isDefault) {
                                Spacer(Modifier.width(8.dp))
                                Box(
                                    modifier = Modifier.clip(RoundedCornerShape(999.dp)).background(Color(0xFFDCFCE7))
                                        .padding(horizontal = 9.dp, vertical = 4.dp),
                                ) {
                                    Text("✓ Default", fontSize = 11.5.sp, fontWeight = FontWeight.Bold, color = Color(0xFF15803D))
                                }
                            }
                        }
                        address.area?.let {
                            Spacer(Modifier.height(2.dp))
                            Text(it, fontSize = 13.5.sp, color = Color(0xFF756B78))
                        }
                        if (address.lat != null && address.lng != null) {
                            Spacer(Modifier.height(2.dp))
                            Text(
                                "%.6f, %.6f".format(address.lat, address.lng),
                                fontSize = 13.sp,
                                color = Color(0xFF756B78),
                            )
                        }
                    }
                    Box {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .clickable { menuForId = address.id }
                                .padding(horizontal = 8.dp, vertical = 4.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text("⋮", fontSize = 20.sp, fontWeight = FontWeight.ExtraBold, color = Color(0xFF4A4450))
                        }
                        DropdownMenu(
                            expanded = menuForId == address.id,
                            onDismissRequest = { menuForId = null },
                        ) {
                            if (!address.isDefault) {
                                DropdownMenuItem(
                                    text = { Text("Set as default") },
                                    onClick = {
                                        menuForId = null
                                        setDefaultAddress(address)
                                    },
                                )
                            }
                            DropdownMenuItem(
                                text = { Text("Delete", color = Color(0xFFDC2626), fontWeight = FontWeight.SemiBold) },
                                onClick = {
                                    menuForId = null
                                    scope.launch {
                                        runCatching { ApiClient.deleteAddress(address.id) }
                                            .onSuccess {
                                                com.foodbuzz.data.DeliveryLocationStore.onAddressDeleted(address.id)
                                                reload()
                                            }
                                            .onFailure { e ->
                                                if (e is kotlinx.coroutines.CancellationException) throw e
                                                error = friendlyNetworkError(e)
                                            }
                                    }
                                },
                            )
                        }
                    }
                }
            }
        }
        item {
            Card(
                shape = RoundedCornerShape(22.dp),
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = Color.White),
                elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(contentAlignment = Alignment.TopEnd) {
                            FoodBuzzIcon(FoodBuzzIcons.Pin, tint = Maroon, size = 22.dp)
                            Box(
                                modifier = Modifier
                                    .size(15.dp)
                                    .clip(CircleShape)
                                    .background(Color(0xFFDC2626)),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text("+", fontSize = 10.sp, fontWeight = FontWeight.ExtraBold, color = Color.White)
                            }
                        }
                        Spacer(Modifier.width(8.dp))
                        Text("Add a new address", fontSize = 18.sp, fontWeight = FontWeight.ExtraBold, color = Maroon)
                    }
                    Spacer(Modifier.height(14.dp))
                    OutlinedTextField(
                        value = addressText,
                        onValueChange = { addressText = it; saveSuccess = null },
                        placeholder = { Text("House / flat, road, landmark", color = Color(0xFF9A909D)) },
                        leadingIcon = { FoodBuzzIcon(FoodBuzzIcons.Home, tint = Maroon, size = 19.dp) },
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth().bringFocusedIntoView(),
                    )
                    Spacer(Modifier.height(10.dp))
                    OutlinedTextField(
                        value = area,
                        onValueChange = { area = it },
                        placeholder = { Text("Area (e.g. Chandpur)", color = Color(0xFF9A909D)) },
                        leadingIcon = { FoodBuzzIcon(FoodBuzzIcons.Pin, tint = Maroon, size = 18.dp) },
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth().bringFocusedIntoView(),
                    )
                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        OutlinedTextField(
                            value = latText,
                            onValueChange = { latText = it },
                            placeholder = { Text("Latitude", color = Color(0xFF9A909D)) },
                            leadingIcon = { FoodBuzzIcon(FoodBuzzIcons.Target, tint = Maroon, size = 18.dp) },
                            singleLine = true,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.weight(1f).bringFocusedIntoView(),
                        )
                        OutlinedTextField(
                            value = lngText,
                            onValueChange = { lngText = it },
                            placeholder = { Text("Longitude", color = Color(0xFF9A909D)) },
                            leadingIcon = { FoodBuzzIcon(FoodBuzzIcons.Target, tint = Maroon, size = 18.dp) },
                            singleLine = true,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.weight(1f).bringFocusedIntoView(),
                        )
                    }
                    Spacer(Modifier.height(12.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(Color(0xFFFDEFD3))
                            .clickable {
                                if (hasLocationPermission(context)) {
                                    deviceLastLocation(context)?.let { (lat, lng) ->
                                        latText = "%.6f".format(lat)
                                        lngText = "%.6f".format(lng)
                                    } ?: run { error = "Couldn't get your location. Turn on GPS or enter coordinates." }
                                } else {
                                    permissionLauncher.launch(Manifest.permission.ACCESS_FINE_LOCATION)
                                }
                            }
                            .padding(vertical = 13.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        FoodBuzzIcon(FoodBuzzIcons.Target, tint = Color(0xFFD97706), size = 18.dp)
                        Spacer(Modifier.width(7.dp))
                        Text("Use my current location", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = Color(0xFFD97706))
                    }
                    Spacer(Modifier.height(12.dp))
                    Button(
                        enabled = !busy && addressText.isNotBlank(),
                        colors = ButtonDefaults.buttonColors(containerColor = Maroon),
                        shape = RoundedCornerShape(999.dp),
                        modifier = Modifier.fillMaxWidth().height(52.dp),
                        onClick = {
                            val lat = latText.trim().toDoubleOrNull()
                            val lng = lngText.trim().toDoubleOrNull()
                            val coordsInvalid = (latText.isNotBlank() != lngText.isNotBlank()) ||
                                (latText.isNotBlank() && (lat == null || lng == null || lat !in -90.0..90.0 || lng !in -180.0..180.0))
                            if (coordsInvalid) {
                                error = "Enter both latitude and longitude correctly, or use your current location."
                                saveSuccess = null
                            } else {
                                busy = true
                                error = null
                                saveSuccess = null
                                scope.launch {
                                    try {
                                        val created = ApiClient.createAddress(
                                            addressText.trim(),
                                            area.ifBlank { null },
                                            lat,
                                            lng,
                                        )
                                        com.foodbuzz.data.DeliveryLocationStore.onAddressSaved(created)
                                        addressText = ""
                                        area = ""
                                        latText = ""
                                        lngText = ""
                                        saveSuccess = "Address saved"
                                        reload()
                                    } catch (e: kotlinx.coroutines.CancellationException) {
                                        throw e
                                    } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
                                        error = friendlyNetworkError(e)
                                    } finally {
                                        busy = false
                                    }
                                }
                            }
                        },
                    ) {
                        if (busy) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                color = Color.White,
                                strokeWidth = 2.5.dp,
                            )
                            Spacer(Modifier.width(10.dp))
                            Text("Saving…", fontWeight = FontWeight.ExtraBold, fontSize = 15.sp, color = Color.White)
                        } else {
                            Text("+ Add address", fontWeight = FontWeight.ExtraBold, fontSize = 15.sp, color = Color.White)
                        }
                    }
                    saveSuccess?.let { msg ->
                        Spacer(Modifier.height(10.dp))
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(Color(0xFFDCFCE7))
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.Center,
                        ) {
                            Text("✓ $msg", fontSize = 13.5.sp, fontWeight = FontWeight.Bold, color = Color(0xFF15803D))
                        }
                    }
                }
            }
        }
    }
    }
}

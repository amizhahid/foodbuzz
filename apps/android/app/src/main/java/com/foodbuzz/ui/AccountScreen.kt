package com.foodbuzz.ui

import androidx.compose.ui.res.stringResource
import com.foodbuzz.R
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
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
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
internal fun verifiedNoticeKey(email: String) = "email_verified_notice_seen_" + email.trim().lowercase()

internal fun showVerificationCard(me: Me?, isActive: Boolean, seen: (String) -> Boolean): Boolean =
    isActive && me != null && (!me.emailVerified || !seen(verifiedNoticeKey(me.email)))

@Composable
fun AccountScreen(
    email: String,
    onOpenOrders: () -> Unit,
    onOpenFavourites: () -> Unit,
    onOpenAddresses: () -> Unit,
    onLogout: () -> Unit,
    onOpenWallet: () -> Unit = {},
    onOpenRewards: () -> Unit = {},
    onOpenPro: () -> Unit = {},
    onOpenSupport: () -> Unit = {},
    isActive: Boolean = true,
) {
    var me by remember(email) { mutableStateOf<Me?>(null) }
    val context = LocalContext.current
    val prefs = remember(context) { context.getSharedPreferences("foodbuzz_account_ui", android.content.Context.MODE_PRIVATE) }
    // Account remains composed off-screen. Take one snapshot per visible
    // visit, and acknowledge only when the lazy card is actually visible.
    val showVerification = remember(isActive, me?.email, me?.emailVerified) {
        showVerificationCard(me, isActive) { prefs.getBoolean(it, false) }
    }
    var walletAvailable by remember { mutableStateOf<Int?>(null) }
    // Live loyalty summary for the rewards/subscription rows (Test 23): the
    // rows show the real server balance/plan and open Rewards/Pro. A load
    // failure keeps the rows functional (tap still opens the screen, which
    // shows its own Retry state) — never fake points.
    var loyaltyMe by remember { mutableStateOf<com.foodbuzz.data.LoyaltyMe?>(null) }
    LaunchedEffect(Unit) {
        runCatching { walletAvailable = ApiClient.fetchWallet().availablePoisha }
        runCatching { loyaltyMe = ApiClient.fetchLoyaltyMe() }
    }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(email) {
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

    val listState = rememberLazyListState()
    val headerCollapse = rememberHeaderCollapseProgress(listState)

    var unifiedProfile by remember { mutableStateOf<ProfileUi?>(null) }
    var showProfileSettings by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { runCatching { unifiedProfile = ProfileRepository.load(email) } }

    if (showProfileSettings) {
        val currentProfile = unifiedProfile ?: me?.let { ProfileUi.fromMe(it, email) }
        if (currentProfile != null) {
            Column(modifier = Modifier.fillMaxSize().background(CreamBg)) {
                FoodBuzzAppHeader(title = stringResource(R.string.profile_settings), titleIcon = FoodBuzzIcons.Person, onBack = { showProfileSettings = false }, onBellClick = null, onAvatarClick = null)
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
            title = stringResource(R.string.account),
            titleIcon = FoodBuzzIcons.Account,
            onBellClick = onOpenOrders,
            onAvatarClick = null,
            avatarUrl = unifiedProfile?.avatarUrl,
            avatarName = displayName,
            collapseProgress = headerCollapse,
        )
        AccountContent(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            email = email,
            displayName = displayName,
            avatarUrl = unifiedProfile?.avatarUrl,
            me = me,
            walletAvailable = walletAvailable,
            loyaltyMe = loyaltyMe,
            error = error,
            onOpenOrders = onOpenOrders,
            onOpenFavourites = onOpenFavourites,
            onOpenAddresses = onOpenAddresses,
            onLogout = onLogout,
            onOpenWallet = onOpenWallet,
            onOpenRewards = onOpenRewards,
            onOpenPro = onOpenPro,
            onOpenSupport = onOpenSupport,
            onOpenProfileSettings = { showProfileSettings = true },
            onEmailVerified = { me = me?.copy(emailVerified = true) },
            showVerification = showVerification,
            onVerifiedVisible = {
                me?.let { profile ->
                    val key = verifiedNoticeKey(profile.email)
                    if (!prefs.getBoolean(key, false)) prefs.edit().putBoolean(key, true).apply()
                }
            },
        )
    }
}

/** Stateless Account list content (screenshot-tested with fixtures). */
@Composable
internal fun AccountContent(
    modifier: Modifier = Modifier,
    email: String,
    displayName: String,
    avatarUrl: String?,
    me: com.foodbuzz.data.Me?,
    walletAvailable: Int?,
    loyaltyMe: com.foodbuzz.data.LoyaltyMe?,
    error: String?,
    onOpenOrders: () -> Unit,
    onOpenFavourites: () -> Unit,
    onOpenAddresses: () -> Unit,
    onLogout: () -> Unit,
    onOpenWallet: () -> Unit,
    onOpenRewards: () -> Unit,
    onOpenPro: () -> Unit,
    onOpenSupport: () -> Unit = {},
    onOpenProfileSettings: () -> Unit,
    onEmailVerified: () -> Unit = {},
    showVerification: Boolean = true,
    onVerifiedVisible: () -> Unit = {},
) {
    var localError by remember { mutableStateOf<String?>(null) }
    var showVouchers by remember { mutableStateOf(false) }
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
    val listState = rememberLazyListState()
    val headerCollapse = rememberHeaderCollapseProgress(listState)
    LazyColumn(
        state = listState,
        modifier = modifier,
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(Buzz.inset),
    ) {
        item { ErrorText(error) }
        item {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
                    .clip(RoundedCornerShape(24.dp))
                    .background(Color.White)
                    .border(1.dp, Buzz.outline, RoundedCornerShape(24.dp))
                    .clickable { onOpenProfileSettings() }
                    .padding(horizontal = 16.dp, vertical = 15.dp),
            ) {
                FoodBuzzAvatar(
                    avatarUrl = avatarUrl,
                    name = displayName,
                    size = 58.dp,
                    background = Color(0xFFF5A623),
                    foreground = Color.White,
                )
                Spacer(Modifier.width(14.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(displayName, fontSize = 19.sp, fontWeight = FontWeight.ExtraBold, color = BuzzInk)
                    Text(email, fontSize = 13.sp, color = BuzzSecondary)
                    Spacer(Modifier.height(3.dp))
                    Text("View profile →", fontSize = 13.sp, color = BrandOrange, fontWeight = FontWeight.Bold)
                }
                Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(Buzz.gap)) {
                    me?.role?.takeIf { it.isNotBlank() && it != "customer" }?.let { role ->
                        Box(
                            modifier = Modifier.clip(Buzz.pill)
                                .background(Color(0xFFFFE7D5))
                                .padding(horizontal = 12.dp, vertical = 7.dp),
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                FoodBuzzIcon(FoodBuzzIcons.Crown, tint = BrandOrange, size = 15.dp)
                                Spacer(Modifier.width(5.dp))
                                Text(role.replaceFirstChar { it.uppercase() }, fontSize = 11.5.sp, fontWeight = FontWeight.Bold, color = Maroon)
                            }
                        }
                    }
                    FoodBuzzIcon(FoodBuzzIcons.Person, tint = Maroon, size = 18.dp)
                }
            }
        }
        item {
            Box(
                modifier = Modifier.fillMaxWidth()
                    .clip(RoundedCornerShape(22.dp))
                    .background(Brush.linearGradient(listOf(Maroon, MaroonDark, Color(0xFF92002D))))
                    .clickable { onOpenPro() },
            ) {
                Box(
                    modifier = Modifier.align(Alignment.BottomEnd).offset(x = 35.dp, y = 48.dp)
                        .size(150.dp).clip(CircleShape).background(BrandOrange.copy(alpha = 0.13f)),
                )
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 20.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    FoodBuzzIcon(FoodBuzzIcons.Crown, tint = BrandGold, size = 34.dp)
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text("FoodBuzz Pro", color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.ExtraBold)
                        Spacer(Modifier.height(5.dp))
                        Text("Save more, earn more & enjoy exclusive member benefits", color = Color.White, fontSize = 13.sp, lineHeight = 18.sp)
                        Spacer(Modifier.height(12.dp))
                        Box(
                            modifier = Modifier.clip(Buzz.pill)
                                .background(Brush.horizontalGradient(listOf(BrandGold, BrandOrange)))
                                .padding(horizontal = 15.dp, vertical = 9.dp),
                        ) {
                            Text("See Plus & Pro Plans →", color = MaroonDark, fontSize = 12.5.sp, fontWeight = FontWeight.ExtraBold)
                        }
                    }
                    FoodBuzzIcon(FoodBuzzIcons.Gift, tint = BrandGold, size = 48.dp)
                }
            }
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(9.dp), modifier = Modifier.fillMaxWidth()) {
                AccountShortcut(modifier = Modifier.weight(1f), iconRes = FoodBuzzIcons.Receipt, label = stringResource(R.string.orders), subtitle = stringResource(R.string.track)) { onOpenOrders() }
                AccountShortcut(modifier = Modifier.weight(1f), iconRes = FoodBuzzIcons.Heart, label = stringResource(R.string.favourites), subtitle = stringResource(R.string.saved_items), iconTint = Color(0xFFE11D48)) { onOpenFavourites() }
                AccountShortcut(modifier = Modifier.weight(1f), iconRes = FoodBuzzIcons.Pin, label = stringResource(R.string.addresses), subtitle = stringResource(R.string.manage_delivery)) { onOpenAddresses() }
            }
        }
        item {
            Card(
                shape = RoundedCornerShape(22.dp),
                modifier = Modifier.fillMaxWidth().clickable { onOpenWallet() },
                colors = CardDefaults.cardColors(containerColor = Color(0xFFFFEEE6)),
                elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
            ) {
                Row(modifier = Modifier.padding(horizontal = 16.dp, vertical = 15.dp), verticalAlignment = Alignment.CenterVertically) {
                    FoodBuzzIcon(FoodBuzzIcons.Wallet, tint = Maroon, size = 31.dp)
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(stringResource(R.string.wallet), fontSize = 16.sp, fontWeight = FontWeight.ExtraBold)
                        Text(walletAvailable?.let { "Available balance · tap to view history" } ?: "Tap to view balance & history", fontSize = 12.5.sp, color = BuzzSecondary)
                    }
                    Text(walletAvailable?.let { formatTaka(it) } ?: "—", fontSize = 20.sp, fontWeight = FontWeight.ExtraBold, color = BrandOrange)
                }
            }
        }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    FoodBuzzIcon(FoodBuzzIcons.Gift, tint = Maroon, size = 20.dp)
                    Spacer(Modifier.width(8.dp))
                    Text("Perks for you", fontSize = 17.sp, fontWeight = FontWeight.ExtraBold)
                }
                AccountPerkRowWithSubtitle(
                    iconRes = FoodBuzzIcons.Crown,
                    title = "Become a Pro",
                    subtitle = loyaltyMe?.subscription?.let { sub -> "Active: ${sub.planName} until ${formatTime(sub.endsAt)}" }
                        ?: loyaltyMe?.plans?.minByOrNull { it.pricePoisha }?.let { plan -> "Plus & Pro plans from ${formatTaka(plan.pricePoisha)}" }
                        ?: "Plus & Pro membership plans",
                    onClick = onOpenPro,
                )
                AccountPerkRowWithSubtitle(
                    iconRes = FoodBuzzIcons.Star,
                    title = "FoodBuzz Rewards",
                    subtitle = loyaltyMe?.let { "${it.pointsBalance} points · Redeem & view history" } ?: "Points, redeem & history",
                    onClick = onOpenRewards,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(9.dp), modifier = Modifier.fillMaxWidth()) {
                    AccountCompactAction(Modifier.weight(1f), FoodBuzzIcons.Ticket, "Vouchers") { showVouchers = !showVouchers }
                    AccountCompactAction(Modifier.weight(1f), FoodBuzzIcons.Gift, "Invite friends") {
                        val intent = Intent(Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(Intent.EXTRA_TEXT, "Hungry? Order on FoodBuzz with code WELCOME10 for 10% off your first order!")
                        }
                        runCatching { context.startActivity(Intent.createChooser(intent, "Invite friends")) }
                    }
                }
                if (showVouchers) {
                    Column(modifier = Modifier.padding(start = 8.dp, end = 8.dp)) {
                        VoucherRow("WELCOME10", "10% off up to ৳100 (min. order ৳300)") { code ->
                            clipboard.setText(AnnotatedString(code)); copiedCode = code
                        }
                        VoucherRow("FREEDEL", "Free delivery (min. order ৳500)") { code ->
                            clipboard.setText(AnnotatedString(code)); copiedCode = code
                        }
                        copiedCode?.let { Text("Copied $it — paste it in your cart", fontSize = 12.5.sp, color = Maroon) }
                    }
                }
            }
        }
        item {
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    FoodBuzzIcon(FoodBuzzIcons.Gift, tint = Maroon, size = 20.dp)
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.general), fontSize = 17.sp, fontWeight = FontWeight.ExtraBold)
                }
                Spacer(Modifier.height(9.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(7.dp), modifier = Modifier.fillMaxWidth()) {
                    AccountGeneralAction(Modifier.weight(1f), FoodBuzzIcons.Chat, stringResource(R.string.help)) { onOpenSupport() }
                    AccountGeneralAction(Modifier.weight(1f), FoodBuzzIcons.Bell, "Order updates") { onOpenOrders() }
                    AccountGeneralAction(Modifier.weight(1f), FoodBuzzIcons.Store, "Become a partner") { showPartner = !showPartner }
                    AccountGeneralAction(Modifier.weight(1f), FoodBuzzIcons.Receipt, "Terms & policies") { showTerms = !showTerms }
                }
                if (showPartner) {
                    Text("Partner and rider accounts are created at registration: sign out, tap sign up, and choose Restaurant, Grocery or Rider — then switch workspaces after signing in.", fontSize = 12.5.sp, color = BuzzSecondary, modifier = Modifier.padding(8.dp))
                }
                if (showTerms) {
                    Text("Prices include charges shown at checkout. bKash/Nagad payments are confirmed by TrxID verification before preparation; COD is collected on delivery.", fontSize = 12.5.sp, color = BuzzSecondary, modifier = Modifier.padding(8.dp))
                }
            }
        }
        if (showVerification) item(key = "verify-email") {
            Card(
                shape = RoundedCornerShape(22.dp),
                modifier = Modifier.fillMaxWidth().onGloballyPositioned {
                    if (me?.emailVerified == true && it.boundsInWindow().height > 0) onVerifiedVisible()
                },
                colors = CardDefaults.cardColors(containerColor = Color.White),
                elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        FoodBuzzIcon(FoodBuzzIcons.Email, tint = Maroon, size = 20.dp)
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.verification), fontSize = 16.sp, fontWeight = FontWeight.ExtraBold, modifier = Modifier.weight(1f))
                        if (me?.emailVerified == true) {
                            Box(
                                modifier = Modifier.clip(Buzz.pill).background(Color(0xFFDCFCE7))
                                    .padding(horizontal = 10.dp, vertical = 4.dp),
                            ) {
                                Text("Verified ✓", fontSize = 11.5.sp, fontWeight = FontWeight.Bold, color = Buzz.success)
                            }
                        }
                    }
                    Spacer(Modifier.height(4.dp))
                    if (me?.emailVerified == true) {
                        Text("Your email is verified. Thanks!", fontSize = 13.sp, color = BuzzSecondary)
                    } else if (!verifySent) {
                        Text(
                            "Optional — your account works without it. Verify to enable password resets by email code.",
                            fontSize = 13.sp,
                            color = BuzzSecondary,
                        )
                        Spacer(Modifier.height(10.dp))
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(Buzz.pill)
                                .background(Brush.horizontalGradient(listOf(BrandGold, BrandOrange)))
                                .clickable(enabled = !verifyBusy) {
                                verifyBusy = true
                                scope.launch {
                                    try {
                                        verifyDevCode = ApiClient.requestEmailVerification()
                                        verifySent = true
                                    } catch (e: ApiException) {
                                        localError = friendlyError(e.code)
                                    } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
                                        localError = e.message ?: "Couldn't send verification code"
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
                                Text("➤", fontSize = 14.sp, fontWeight = FontWeight.ExtraBold, color = MaroonDark)
                                Spacer(Modifier.width(7.dp))
                                Text(stringResource(R.string.send_code), fontWeight = FontWeight.ExtraBold, fontSize = 14.sp, color = MaroonDark)
                            }
                        }
                    } else {
                        Text("Enter the 6-digit code sent to your email.", fontSize = 13.sp, color = BuzzSecondary)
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
                                .clip(Buzz.pill)
                                .background(
                                    brush = if (verifyBusy || verifyCode.length != 6) SolidColor(Color(0xFFF3E4D8))
                                    else Brush.horizontalGradient(listOf(BrandGold, BrandOrange)),
                                )
                                .clickable(enabled = !verifyBusy && verifyCode.length == 6) {
                                verifyBusy = true
                                scope.launch {
                                    try {
                                        ApiClient.verifyEmailCode(verifyCode.trim())
                                        onEmailVerified()
                                        verifySent = false
                                        verifyCode = ""
                                    } catch (e: ApiException) {
                                        localError = friendlyError(e.code)
                                    } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
                                        localError = e.message ?: "Couldn't verify email"
                                    } finally {
                                        verifyBusy = false
                                    }
                                }
                            }
                        ) {
                            Box(modifier = Modifier.fillMaxWidth().padding(vertical = 13.dp), contentAlignment = Alignment.Center) {
                                Text(stringResource(R.string.verify), fontWeight = FontWeight.ExtraBold, fontSize = 14.sp, color = MaroonDark)
                            }
                        }
                    }
                }
            }
        }
        item {
            Button(
                onClick = onLogout,
                colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Maroon),
                shape = Buzz.pill,
                modifier = Modifier.fillMaxWidth().height(52.dp).border(1.5.dp, Maroon, Buzz.pill),
            ) { Text("↪ Logout", fontWeight = FontWeight.Bold, fontSize = 15.sp) }
            Spacer(Modifier.height(8.dp))
            Text("FoodBuzz • Version ${com.foodbuzz.BuildConfig.VERSION_NAME}", fontSize = 11.5.sp, color = Color(0xFF9A909D), modifier = Modifier.fillMaxWidth(), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        }
    }
}

@Composable
private fun AccountShortcut(modifier: Modifier = Modifier, iconRes: Int, label: String, subtitle: String, iconTint: Color = Maroon, onClick: () -> Unit) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = modifier
            .clip(RoundedCornerShape(20.dp))
            .background(Color.White)
            .border(1.dp, Buzz.outline, RoundedCornerShape(20.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 5.dp, vertical = 13.dp),
    ) {
        FoodBuzzIcon(iconRes, tint = iconTint, size = 26.dp)
        Spacer(Modifier.height(6.dp))
        Text(label, fontSize = 12.5.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
        Text(subtitle, fontSize = 10.5.sp, color = BuzzSecondary, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
    }
}

@Composable
private fun AccountCompactAction(modifier: Modifier, iconRes: Int, label: String, onClick: () -> Unit) {
    Row(
        modifier = modifier.clip(Buzz.card).background(Color.White)
            .border(1.dp, Buzz.outline, Buzz.card)
            .clickable(onClick = onClick).padding(horizontal = 11.dp, vertical = 15.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FoodBuzzIcon(iconRes, tint = Maroon, size = 23.dp)
        Spacer(Modifier.width(8.dp))
        Text(label, fontSize = 12.5.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
    }
}

@Composable
private fun AccountGeneralAction(modifier: Modifier, iconRes: Int, label: String, onClick: () -> Unit) {
    Column(
        modifier = modifier.clip(RoundedCornerShape(15.dp)).background(Color.White)
            .border(1.dp, Buzz.outline, RoundedCornerShape(15.dp))
            .clickable(onClick = onClick).padding(horizontal = 3.dp, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        FoodBuzzIcon(iconRes, tint = Maroon, size = 21.dp)
        Text(
            label,
            fontSize = 10.sp,
            fontWeight = FontWeight.Bold,
            lineHeight = 12.sp,
            maxLines = 2,
            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        )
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
                .border(1.dp, Buzz.outline, RoundedCornerShape(16.dp))
                .clickable(onClick = onClick)
                .padding(horizontal = 14.dp, vertical = 13.dp),
        ) {
            Box(modifier = Modifier.width(36.dp), contentAlignment = Alignment.Center) {
                FoodBuzzIcon(iconRes, tint = Maroon, size = 22.dp)
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(title, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                Text(subtitle, fontSize = 12.5.sp, color = BuzzSecondary)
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
            Text(code, fontSize = 13.sp, fontWeight = FontWeight.ExtraBold, color = MaroonDark)
        }
        Spacer(Modifier.width(10.dp))
        Text(detail, fontSize = 13.sp, color = BuzzSecondary, modifier = Modifier.weight(1f))
        Text("Copy", fontSize = 12.5.sp, fontWeight = FontWeight.Bold, color = Maroon, modifier = Modifier.clickable { onCopy(code) })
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
            title = stringResource(R.string.address_book),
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
        verticalArrangement = Arrangement.spacedBy(Buzz.inset),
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
                            color = BuzzInk,
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            error ?: "Couldn't reach the server — check your connection and try again.",
                            color = BuzzSecondary,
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
                            shape = Buzz.pill,
                        ) { Text(stringResource(R.string.retry), fontWeight = FontWeight.Bold, color = Color.White) }
                    }
                }
            }
        } else if (error != null) {
            item { ErrorText(error) }
        }
        if (loading) {
            item { Box(modifier = Modifier.fillMaxWidth().height(400.dp), contentAlignment = Alignment.Center) { BrandLoader() } }
        } else if (!loadFailed && addresses.isEmpty()) {
            item { Text("No saved addresses yet. Add your home or office below.", color = BuzzSecondary) }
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
                        modifier = Modifier.size(54.dp).clip(RoundedCornerShape(16.dp)).background(Buzz.rose),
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
                                color = BuzzInk,
                                modifier = Modifier.weight(1f),
                            )
                            if (address.isDefault) {
                                Spacer(Modifier.width(8.dp))
                                Box(
                                    modifier = Modifier.clip(Buzz.pill).background(Color(0xFFDCFCE7))
                                        .padding(horizontal = 9.dp, vertical = 4.dp),
                                ) {
                                    Text("✓ Default", fontSize = 11.5.sp, fontWeight = FontWeight.Bold, color = Color(0xFF15803D))
                                }
                            }
                        }
                        address.area?.let {
                            Spacer(Modifier.height(2.dp))
                            Text(it, fontSize = 13.5.sp, color = BuzzSecondary)
                        }
                        if (address.lat != null && address.lng != null) {
                            Spacer(Modifier.height(2.dp))
                            Text(
                                "%.6f, %.6f".format(address.lat, address.lng),
                                fontSize = 13.sp,
                                color = BuzzSecondary,
                            )
                        }
                    }
                    Box {
                        Box(
                            modifier = Modifier
                                .clip(Buzz.pill)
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
                                text = { Text(stringResource(R.string.delete), color = Color(0xFFDC2626), fontWeight = FontWeight.SemiBold) },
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
                        placeholder = { Text(stringResource(R.string.house), color = Color(0xFF9A909D)) },
                        leadingIcon = { FoodBuzzIcon(FoodBuzzIcons.Home, tint = Maroon, size = 19.dp) },
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth().bringFocusedIntoView(),
                    )
                    Spacer(Modifier.height(10.dp))
                    OutlinedTextField(
                        value = area,
                        onValueChange = { area = it },
                        placeholder = { Text(stringResource(R.string.area), color = Color(0xFF9A909D)) },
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
                        Text(stringResource(R.string.current_location), fontSize = 14.sp, fontWeight = FontWeight.Bold, color = Color(0xFFD97706))
                    }
                    Spacer(Modifier.height(12.dp))
                    Button(
                        enabled = !busy && addressText.isNotBlank(),
                        colors = ButtonDefaults.buttonColors(containerColor = Maroon),
                        shape = Buzz.pill,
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

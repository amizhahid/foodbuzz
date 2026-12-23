package com.foodbuzz.ui

import androidx.compose.ui.res.stringResource
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Brush
import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import coil.compose.AsyncImage
import com.foodbuzz.R
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.foodbuzz.data.ApiClient
import com.foodbuzz.data.ApiException
import com.foodbuzz.data.Session
import com.foodbuzz.data.SessionStore
import kotlinx.coroutines.launch

private enum class AuthMode { Login, Register, Forgot }

internal enum class RegisterRole(val apiValue: String, val label: String) {
    Customer("customer", tr(R.string.msg_customer, "Customer")),
    Restaurant("restaurant", tr(R.string.msg_restaurant_grocery, "Restaurant / Grocery")),
    Rider("rider", tr(R.string.msg_rider, "Rider")),
}

/**
 * Auth screen (redesigned): password sign-in for every role (customer /
 * restaurant owner / rider / admin), email-code sign-in as a secondary option,
 * registration for Customer / Restaurant Owner / Rider (email verification is
 * optional — accounts work immediately), and forgot-password via email reset code.
 */

/** Segmented business-kind picker (Restaurant / Grocery Shop) for partner registration. */
@Composable
private fun BusinessKindSegment(label: String, selected: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(if (selected) Maroon else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(vertical = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            fontSize = 14.5.sp,
            fontWeight = FontWeight.Bold,
            color = if (selected) Color.White else BuzzInk,
        )
    }
}

@Composable
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
fun LoginScreen(appTitle: String, checkout: Boolean = false, onContinueBrowsing: (() -> Unit)? = null,
                startRegistration: Boolean = false, onLoginSuccess: (Session) -> Unit) {
    var mode by remember { mutableStateOf(if (startRegistration) AuthMode.Register else AuthMode.Login) }
    var role by remember { mutableStateOf(RegisterRole.Customer) }

    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var confirmPassword by remember { mutableStateOf("") }
    var name by remember { mutableStateOf("") }
    var phone by remember { mutableStateOf("") }
    var vehicleType by remember { mutableStateOf(tr(R.string.msg_motorbike, "Motorbike")) }
    var vehicleNumber by remember { mutableStateOf("") }
    // Required business-kind choice for Restaurant / Grocery registration
    // ("restaurant" | "grocery"); null = not chosen yet (submit is blocked).
    var businessKind by remember { mutableStateOf<String?>(null) }
    var restaurantName by remember { mutableStateOf("") }
    var restaurantAddress by remember { mutableStateOf("") }
    var restLat by remember { mutableStateOf("") }
    var restLng by remember { mutableStateOf("") }

    var showOtp by remember { mutableStateOf(false) }
    var showIconCatalog by remember { mutableStateOf(false) }
    var keepSignedIn by remember { mutableStateOf(true) }
    var showTerms by remember { mutableStateOf(false) }
    var otpCode by remember { mutableStateOf("") }
    var otpSent by remember { mutableStateOf(false) }
    var devCodeHint by remember { mutableStateOf<String?>(null) }

    var resetSent by remember { mutableStateOf(false) }
    var resetCode by remember { mutableStateOf("") }
    var newPassword by remember { mutableStateOf("") }
    var confirmNewPassword by remember { mutableStateOf("") }

    var busy by remember { mutableStateOf(false) }
    if (onContinueBrowsing != null) androidx.activity.compose.BackHandler { if (!busy) onContinueBrowsing() }
    var error by remember { mutableStateOf<String?>(null) }
    var info by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    // Collapse the tall branded header while any form field is focused (the
    // keyboard is open) so the sheet keeps a usable viewport on small
    // screens. Focus-based, not inset-based: reliable regardless of how the
    // platform dispatches IME insets under edge-to-edge.
    var formFocused by remember { mutableStateOf(false) }

    val locationLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            deviceLastLocation(context)?.let { (lat, lng) ->
                restLat = "%.6f".format(java.util.Locale.ROOT, lat)
                restLng = "%.6f".format(java.util.Locale.ROOT, lng)
            }
        } else {
            error = tr(R.string.msg_location_permission_denied_you_can_type_coordinates, "Location permission denied — you can type coordinates manually.")
        }
    }

    fun switchMode(next: AuthMode) {
        mode = next
        error = null
    }

    fun looksLikeEmail(v: String): Boolean {
        val at = v.indexOf('@')
        return v.none { it.isWhitespace() } && at > 0 && v.lastIndexOf('@') == at && v.substringAfter('@').contains('.') && !v.substringAfter('@').startsWith('.') && !v.substringAfter('@').endsWith('.')
    }

    fun failWith(e: Exception) {
        error = (e as? ApiException)?.let { friendlyError(it.code) } ?: e.message ?: tr(R.string.msg_something_went_wrong, "Something went wrong")
    }

    if (showIconCatalog) {
        IconCatalogScreen(onClose = { showIconCatalog = false })
        return
    }

    Column(modifier = Modifier.fillMaxSize().background(CreamBg)) {
        // ── Burgundy branded header: logo + motto + food photography ───
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(MaroonGradient)
                .statusBarsPadding(),
        ) {
            Column {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Image(
                        painter = painterResource(R.drawable.logo_mark),
                        contentDescription = tr(R.string.msg_foodbuzz_logo, "FoodBuzz logo"),
                        modifier = Modifier
                            .size(54.dp)
                            .clip(RoundedCornerShape(16.dp))
                            .combinedClickable(onClick = {}, onLongClick = { showIconCatalog = true }),
                    )
                    Spacer(Modifier.width(12.dp))
                    Column {
                        Text(
                            text = androidx.compose.ui.text.buildAnnotatedString {
                                withStyle(androidx.compose.ui.text.SpanStyle(color = Color.White, fontStyle = androidx.compose.ui.text.font.FontStyle.Italic)) { append("Food") }
                                withStyle(androidx.compose.ui.text.SpanStyle(color = BrandOrange, fontStyle = androidx.compose.ui.text.font.FontStyle.Italic)) { append("Buzz") }
                            },
                            fontSize = 24.sp,
                            fontWeight = FontWeight.ExtraBold,
                        )
                        Text(
                            BrandSlogan,
                            fontSize = 10.5.sp,
                            letterSpacing = 2.2.sp,
                            color = Color.White.copy(alpha = 0.75f),
                        )
                    }
                }
                if (!formFocused) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, bottom = 34.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = when (mode) {
                                AuthMode.Login -> stringResource(R.string.welcome)
                                AuthMode.Register -> stringResource(R.string.create_account)
                                AuthMode.Forgot -> stringResource(R.string.forgot)
                            },
                            fontSize = 27.sp,
                            fontWeight = FontWeight.ExtraBold,
                            color = Color.White,
                            lineHeight = 32.sp,
                        )
                        Spacer(Modifier.height(5.dp))
                        Text(
                            text = when (mode) {
                                AuthMode.Login -> stringResource(R.string.login_help)
                                AuthMode.Register -> stringResource(R.string.signup_help)
                                AuthMode.Forgot -> tr(R.string.msg_enter_your_account_email_and_we_ll_send_a_6_digit_re, "Enter your account email and we'll send a 6-digit reset code.")
                            },
                            fontSize = 13.5.sp,
                            color = Color.White.copy(alpha = 0.78f),
                            lineHeight = 18.sp,
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    Box(
                        modifier = Modifier.size(width = 132.dp, height = 104.dp).clip(Buzz.card),
                        contentAlignment = Alignment.Center,
                    ) {
                        FoodBuzzIcon(if (mode == AuthMode.Register) FoodBuzzIcons.Burger else FoodBuzzIcons.Biryani, tint = BrandGold, size = 58.dp)
                        // Supplied-illustration crop (customer / rider+owner)
                        // fitted into the existing photo container unchanged.
                        Image(
                            painter = painterResource(
                                if (mode == AuthMode.Register) R.drawable.foodbuzz_registration_illustration
                                else R.drawable.foodbuzz_login_illustration,
                            ),
                            contentDescription = "FoodBuzz",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize(),
                        )
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(
                                    Brush.horizontalGradient(
                                        listOf(Maroon.copy(alpha = 0.45f), Color.Transparent),
                                    ),
                                ),
                        )
                    }
                }
                }
            }
            // Orange wave swoosh along the header bottom edge.
            Canvas(modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(30.dp)) {
                val wave = Path().apply {
                    moveTo(0f, size.height * 0.62f)
                    quadraticBezierTo(size.width * 0.30f, size.height * 1.25f, size.width * 0.58f, size.height * 0.80f)
                    quadraticBezierTo(size.width * 0.82f, size.height * 0.42f, size.width, size.height * 0.70f)
                    lineTo(size.width, size.height)
                    lineTo(0f, size.height)
                    close()
                }
                drawPath(wave, BrandOrange)
            }
        }

        // ── Cream sheet overlapping the wave ─────────────────────────────
        Column(
            modifier = Modifier
                .weight(1f)
                .offset(y = (-2).dp)
                .fillMaxWidth()
                .clip(RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp))
                .background(CreamBg)
                .navigationBarsPadding()
                .onFocusChanged { formFocused = it.hasFocus }
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 20.dp),
        ) {
        CompositionLocalProvider(LocalContentColor provides BuzzInk) {
        if (onContinueBrowsing != null) {
            if (checkout) Text(stringResource(R.string.guest_checkout), color = Maroon, fontWeight = FontWeight.Bold)
            if (checkout) Spacer(Modifier.height(12.dp))
            OutlinedButton(
                onClick = onContinueBrowsing,
                enabled = !busy,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                shape = Buzz.pill,
                border = BorderStroke(1.5.dp, if (busy) Buzz.outline else Maroon),
                colors = ButtonDefaults.outlinedButtonColors(containerColor = Buzz.rose, contentColor = Maroon),
            ) {
                FoodBuzzIcon(FoodBuzzIcons.Back, tint = LocalContentColor.current, size = 18.dp)
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.guest_continue), fontWeight = FontWeight.Bold, fontSize = 15.sp)
            }
            Spacer(Modifier.height(16.dp))
        }
        // Segmented Sign in / Create account pill tabs (white card)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(Buzz.pill)
                .background(Color.White)
                .border(1.dp, Buzz.outline, Buzz.pill)
                .shadow(4.dp, Buzz.pill)
                .padding(4.dp),
        ) {
            SegmentButton(
                iconRes = FoodBuzzIcons.Person,
                label = stringResource(R.string.login),
                selected = mode == AuthMode.Login,
                modifier = Modifier.weight(1f),
            ) { switchMode(AuthMode.Login) }
            SegmentButton(
                iconRes = FoodBuzzIcons.PersonAdd,
                label = stringResource(R.string.signup),
                selected = mode == AuthMode.Register,
                modifier = Modifier.weight(1f),
            ) { switchMode(AuthMode.Register) }
        }
        if (mode == AuthMode.Login) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                LanguageChoice(enabled = !busy)
            }
        } else Spacer(Modifier.height(18.dp))

        info?.let {
            BuzzNotice(it, success = true)
            Spacer(Modifier.height(10.dp))
        }
        if (error != null) {
            Box(
                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Color.White).padding(12.dp),
            ) {
                ErrorText(error)
            }
            Spacer(Modifier.height(10.dp))
        }

        when (mode) {
            AuthMode.Login -> {
                AuthTextField(
                    value = email,
                    onValueChange = { email = it },
                    label = stringResource(R.string.email),
                    keyboardType = KeyboardType.Email,
                    iconRes = FoodBuzzIcons.Email,
                )
                Spacer(Modifier.height(12.dp))
                PasswordField(label = stringResource(R.string.password), value = password, onChange = { password = it })
                Spacer(Modifier.height(4.dp))
                Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.clickable { keepSignedIn = !keepSignedIn }.padding(vertical = 4.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(23.dp)
                                .clip(RoundedCornerShape(7.dp))
                                .background(if (keepSignedIn) Maroon else Color.White)
                                .border(1.5.dp, if (keepSignedIn) Maroon else Color(0xFFC9BFB4), RoundedCornerShape(7.dp)),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (keepSignedIn) FoodBuzzIcon(FoodBuzzIcons.Check, tint = Color.White, size = 14.dp)
                        }
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.keep), fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = BuzzInk)
                    }
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = { switchMode(AuthMode.Forgot) }) {
                        Text(stringResource(R.string.forgot), color = Maroon, fontWeight = FontWeight.Bold, fontSize = 13.5.sp)
                    }
                }
                Spacer(Modifier.height(6.dp))
                if (busy) {
                    Box(modifier = Modifier.fillMaxWidth().padding(vertical = 16.dp), contentAlignment = Alignment.Center) {
                        BrandLoader(darkBackground = true)
                    }
                } else {
                    FoodBuzzPrimaryButton(
                            text = stringResource(R.string.login_action),
                            onClick = {
                            if (!looksLikeEmail(email.trim())) { error = tr(R.string.msg_valid_email_no_spaces, "Please enter a valid email address without spaces \u2014 e.g. name@gmail.com."); return@FoodBuzzPrimaryButton }
                            busy = true
                            error = null
                            scope.launch {
                                try {
                                    val session = ApiClient.loginPassword(email.trim(), password)
                                    onLoginSuccess(session)
                                    if (!keepSignedIn) runCatching { SessionStore(context).clear() }
                                } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
                                    failWith(e)
                                } finally {
                                    busy = false
                                }
                            }
                        },
                            enabled = email.isNotBlank() && password.isNotEmpty(),
                            modifier = Modifier.fillMaxWidth(),
                        )
                }

                Spacer(Modifier.height(18.dp))
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Box(
                        modifier = Modifier.weight(1f).height(1.dp)
                            .background(MaterialTheme.colorScheme.surfaceVariant),
                    )
                    Text(stringResource(R.string.msg_or), fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Box(
                        modifier = Modifier.weight(1f).height(1.dp)
                            .background(MaterialTheme.colorScheme.surfaceVariant),
                    )
                }
                Spacer(Modifier.height(12.dp))
                OutlinedButton(
                    onClick = { showOtp = !showOtp },
                    shape = Buzz.pill,
                    border = BorderStroke(1.5.dp, Maroon),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = Maroon),
                    modifier = Modifier.fillMaxWidth().height(54.dp),
                ) { Row(verticalAlignment = Alignment.CenterVertically) {
                    FoodBuzzIcon(FoodBuzzIcons.Email, tint = Color.White, size = 18.dp)
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.code_login), fontWeight = FontWeight.Bold, fontSize = 15.sp)
                } }

                if (showOtp) {
                    Spacer(Modifier.height(14.dp))
                    if (otpSent) {
                        AuthTextField(
                            value = otpCode,
                            onValueChange = { otpCode = it.asciiDigits().filter(Char::isDigit).take(6) },
                            label = stringResource(R.string.code),
                            keyboardType = KeyboardType.NumberPassword,
                        )
                        devCodeHint?.let {
                            Spacer(Modifier.height(6.dp))
                            Text(stringResource(R.string.msg_dev_mode_code_1, it), fontSize = 13.sp)
                        }
                        Spacer(Modifier.height(12.dp))
                        FoodBuzzPrimaryButton(
                                text = tr(R.string.msg_verify_sign_in, "Verify & Sign In"),
                                onClick = {
                                if (!looksLikeEmail(email.trim())) { error = tr(R.string.msg_valid_email_no_spaces, "Please enter a valid email address without spaces \u2014 e.g. name@gmail.com."); return@FoodBuzzPrimaryButton }
                            busy = true
                                error = null
                                scope.launch {
                                    try {
                                        val session = ApiClient.verifyOtp(email.trim(), otpCode.trim())
                                        onLoginSuccess(session)
                                        if (!keepSignedIn) runCatching { SessionStore(context).clear() }
                                    } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
                                        failWith(e)
                                    } finally {
                                        busy = false
                                    }
                                }
                            },
                                enabled = !busy && otpCode.length == 6,
                                modifier = Modifier.fillMaxWidth(),
                            )
                    } else {
                        FoodBuzzPrimaryButton(
                                text = tr(R.string.msg_send_code, "Send Code"),
                                onClick = {
                                if (!looksLikeEmail(email.trim())) { error = tr(R.string.msg_valid_email_no_spaces, "Please enter a valid email address without spaces \u2014 e.g. name@gmail.com."); return@FoodBuzzPrimaryButton }
                            busy = true
                                error = null
                                scope.launch {
                                    try {
                                        devCodeHint = ApiClient.requestOtp(email.trim())
                                        otpSent = true
                                    } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
                                        failWith(e)
                                    } finally {
                                        busy = false
                                    }
                                }
                            },
                                enabled = !busy && email.isNotBlank(),
                                modifier = Modifier.fillMaxWidth(),
                            )
                    }
                }

                Spacer(Modifier.height(20.dp))
                // Role shortcuts: jump straight into Register with that role preselected.
                @Composable
                fun TrioItem(iconRes: Int, label: String, onClick: () -> Unit) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.clickable { onClick() }.padding(vertical = 4.dp),
                    ) {
                        FoodBuzzIcon(iconRes, tint = Maroon, size = 32.dp)
                        Spacer(Modifier.height(4.dp))
                        Text(label, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = Color(0xFF4A4450))
                    }
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(20.dp))
                        .background(Color(0xFFFFF1DE))
                        .padding(vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.Center) {
                        TrioItem(FoodBuzzIcons.Burger, tr(R.string.msg_order_food, "Order Food")) { switchMode(AuthMode.Register); role = RegisterRole.Customer }
                    }
                    Box(modifier = Modifier.width(1.dp).height(44.dp).background(Color(0xFFEFDFC8)))
                    Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.Center) {
                        TrioItem(FoodBuzzIcons.Scooter, tr(R.string.msg_deliver_orders, "Deliver Orders")) { switchMode(AuthMode.Register); role = RegisterRole.Rider }
                    }
                    Box(modifier = Modifier.width(1.dp).height(44.dp).background(Color(0xFFEFDFC8)))
                    Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.Center) {
                        TrioItem(FoodBuzzIcons.Store, tr(R.string.msg_restaurant_grocery, "Restaurant / Grocery")) { switchMode(AuthMode.Register); role = RegisterRole.Restaurant }
                    }
                }
            }

            AuthMode.Register -> {
                Text(stringResource(R.string.choose_role), fontSize = 17.sp, fontWeight = FontWeight.ExtraBold, color = BuzzInk)
                Spacer(Modifier.height(10.dp))
                RegisterRoleCards(role = role, onRole = { role = it })
                Spacer(Modifier.height(16.dp))
                AuthTextField(value = name, onValueChange = { name = it }, label = stringResource(R.string.name), iconRes = FoodBuzzIcons.Person)
                Spacer(Modifier.height(12.dp))
                AuthTextField(value = email, onValueChange = { email = it }, label = stringResource(R.string.email), keyboardType = KeyboardType.Email, iconRes = FoodBuzzIcons.Email)
                Spacer(Modifier.height(12.dp))
                AuthTextField(value = phone, onValueChange = { phone = it.asciiDigits() }, label = stringResource(R.string.phone), keyboardType = KeyboardType.Phone, iconRes = FoodBuzzIcons.Phone)
                Spacer(Modifier.height(12.dp))
                PasswordField(label = stringResource(R.string.password), value = password, onChange = { password = it })
                Spacer(Modifier.height(6.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        if (password.length >= 8) "✓" else "○",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.ExtraBold,
                        color = if (password.length >= 8) Color(0xFF16A34A) else Color(0xFF9A909D),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        stringResource(R.string.msg_at_least_8_characters),
                        fontSize = 12.5.sp,
                        color = if (password.length >= 8) Color(0xFF15803D) else Color(0xFF9A909D),
                    )
                }
                Spacer(Modifier.height(12.dp))
                PasswordField(label = stringResource(R.string.verify_password), value = confirmPassword, onChange = { confirmPassword = it })

                when (role) {
                    RegisterRole.Customer -> Unit
                    RegisterRole.Restaurant -> {
                        val isGrocery = businessKind == "grocery"
                        Spacer(Modifier.height(20.dp))
                        Text(stringResource(R.string.business_type), fontSize = 16.sp, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(8.dp))
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(Buzz.tight),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(16.dp))
                                .background(Color.White)
                                .border(1.dp, Buzz.outline, RoundedCornerShape(16.dp))
                                .padding(4.dp),
                        ) {
                            BusinessKindSegment(
                                label = stringResource(R.string.restaurant),
                                selected = businessKind == "restaurant",
                                modifier = Modifier.weight(1f),
                            ) { businessKind = "restaurant" }
                            BusinessKindSegment(
                                label = stringResource(R.string.shop),
                                selected = businessKind == "grocery",
                                modifier = Modifier.weight(1f),
                            ) { businessKind = "grocery" }
                        }
                        if (businessKind == null) {
                            Spacer(Modifier.height(6.dp))
                            Text(
                                stringResource(R.string.msg_required_please_select_restaurant_or_grocery_shop),
                                fontSize = 12.5.sp,
                                color = Buzz.error,
                            )
                        }
                        Spacer(Modifier.height(16.dp))
                        Text(
                            if (isGrocery) tr(R.string.msg_grocery_shop_details, "Grocery shop details") else tr(R.string.msg_restaurant_details, "Restaurant details"),
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold,
                        )
                        Spacer(Modifier.height(12.dp))
                        AuthTextField(
                            value = restaurantName,
                            onValueChange = { restaurantName = it },
                            label = if (isGrocery) tr(R.string.msg_grocery_shop_name, "Grocery shop name") else tr(R.string.msg_restaurant_name, "Restaurant name"),
                        )
                        Spacer(Modifier.height(12.dp))
                        AuthTextField(
                            value = restaurantAddress,
                            onValueChange = { restaurantAddress = it },
                            label = if (isGrocery) tr(R.string.msg_shop_address, "Shop address") else tr(R.string.msg_restaurant_address, "Restaurant address"),
                        )
                        Spacer(Modifier.height(12.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(Buzz.gap)) {
                            OutlinedTextField(
                                value = restLat,
                                onValueChange = { restLat = it },
                                placeholder = { Text(stringResource(R.string.msg_latitude), color = Color(0xFF9A909D)) },
                                leadingIcon = { Text("◎", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = Maroon) },
                                singleLine = true,
                                shape = Buzz.card,
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedContainerColor = Color.White,
                                    unfocusedContainerColor = Color.White,
                                    focusedTextColor = BuzzInk,
                                    unfocusedTextColor = BuzzInk,
                                    focusedLabelColor = BuzzSecondary,
                                    unfocusedLabelColor = BuzzSecondary,
                                    cursorColor = MaterialTheme.colorScheme.primary,
                                    focusedBorderColor = MaterialTheme.colorScheme.primary,
                                    unfocusedBorderColor = Color(0xFFE9E0D4),
                                ),
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                modifier = Modifier.weight(1f),
                            )
                            OutlinedTextField(
                                value = restLng,
                                onValueChange = { restLng = it },
                                placeholder = { Text(stringResource(R.string.msg_longitude), color = Color(0xFF9A909D)) },
                                leadingIcon = { Text("◎", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = Maroon) },
                                singleLine = true,
                                shape = Buzz.card,
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedContainerColor = Color.White,
                                    unfocusedContainerColor = Color.White,
                                    focusedTextColor = BuzzInk,
                                    unfocusedTextColor = BuzzInk,
                                    focusedLabelColor = BuzzSecondary,
                                    unfocusedLabelColor = BuzzSecondary,
                                    cursorColor = MaterialTheme.colorScheme.primary,
                                    focusedBorderColor = MaterialTheme.colorScheme.primary,
                                    unfocusedBorderColor = Color(0xFFE9E0D4),
                                ),
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                modifier = Modifier.weight(1f),
                            )
                        }
                        TextButton(onClick = {
                            if (hasLocationPermission(context)) {
                                deviceLastLocation(context)?.let { (lat, lng) ->
                                    restLat = "%.6f".format(java.util.Locale.ROOT, lat)
                                    restLng = "%.6f".format(java.util.Locale.ROOT, lng)
                                } ?: run { error = tr(R.string.msg_couldn_t_get_your_location_turn_on_gps_or_enter_coor, "Couldn't get your location. Turn on GPS or enter coordinates.") }
                            } else {
                                locationLauncher.launch(Manifest.permission.ACCESS_FINE_LOCATION)
                            }
                        }) { Text(stringResource(R.string.msg_use_my_current_location_for_the_business)) }
                    }
                    RegisterRole.Rider -> {
                        Spacer(Modifier.height(20.dp))
                        Text(stringResource(R.string.vehicle), fontSize = 16.sp, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(12.dp))
                        AuthTextField(value = vehicleType, onValueChange = { vehicleType = it }, label = stringResource(R.string.vehicle_type), iconRes = FoodBuzzIcons.Scooter)
                        Spacer(Modifier.height(12.dp))
                        AuthTextField(value = vehicleNumber, onValueChange = { vehicleNumber = it }, label = stringResource(R.string.vehicle_id), iconRes = FoodBuzzIcons.Tag)
                        Spacer(Modifier.height(6.dp))
                        Text(stringResource(R.string.msg_an_admin_verifies_riders_before_they_can_be_dispatch), fontSize = 12.5.sp, color = BuzzSecondary)
                    }
                }

                Spacer(Modifier.height(20.dp))
                if (busy) {
                    Box(modifier = Modifier.fillMaxWidth().padding(vertical = 16.dp), contentAlignment = Alignment.Center) {
                        BrandLoader(darkBackground = true)
                    }
                } else {
                    FoodBuzzPrimaryButton(
                            text = when (role) {
                                RegisterRole.Customer -> stringResource(R.string.register_customer)
                                RegisterRole.Restaurant -> if (businessKind == "grocery") stringResource(R.string.register_grocery) else stringResource(R.string.register_store)
                                RegisterRole.Rider -> stringResource(R.string.register_rider)
                            },
                            onClick = {
                            when {
                                name.isBlank() -> error = tr(R.string.msg_please_enter_your_name, "Please enter your name.")
                                !looksLikeEmail(email) -> error = tr(R.string.msg_valid_email_no_spaces, "Please enter a valid email address without spaces \u2014 e.g. name@gmail.com.")
                                password.length < 8 -> error = tr(R.string.msg_password_must_be_at_least_8_characters, "Password must be at least 8 characters.")
                                password != confirmPassword -> error = tr(R.string.msg_passwords_don_t_match, "Passwords don't match.")
                                role == RegisterRole.Restaurant && businessKind == null -> error = tr(R.string.msg_please_choose_restaurant_or_grocery_shop, "Please choose Restaurant or Grocery Shop.")
                                role == RegisterRole.Restaurant && restaurantName.isBlank() -> error = if (businessKind == "grocery") tr(R.string.msg_please_enter_your_grocery_shop_name, "Please enter your grocery shop name.") else tr(R.string.msg_please_enter_your_restaurant_name, "Please enter your restaurant name.")
                                role == RegisterRole.Rider && vehicleNumber.isBlank() -> error = tr(R.string.msg_please_enter_your_vehicle_number, "Please enter your vehicle number.")
                                else -> {
                                    busy = true
                                    error = null
                                    scope.launch {
                                        try {
                                            val session = ApiClient.registerAccount(
                                                name = name.trim(),
                                                email = email.trim(),
                                                password = password,
                                                phone = phone.ifBlank { null },
                                                accountType = role.apiValue,
                                                restaurantName = restaurantName.ifBlank { null },
                                                restaurantAddress = restaurantAddress.ifBlank { null },
                                                restaurantLat = restLat.asciiDigits().trim().toDoubleOrNull(),
                                                restaurantLng = restLng.asciiDigits().trim().toDoubleOrNull(),
                                                // FoodBuzz-managed delivery only:
                                                // no delivery choice at registration.
                                                deliveryMode = "platform",
                                                businessType = businessKind,
                                                vehicleType = vehicleType.ifBlank { null },
                                                vehicleNumber = vehicleNumber.ifBlank { null },
                                            )
                                            onLoginSuccess(session)
                                        } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
                                            failWith(e)
                                        } finally {
                                            busy = false
                                        }
                                    }
                                }
                            }
                        },
                            enabled = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                }
                Spacer(Modifier.height(14.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
                    Text(
                        stringResource(R.string.msg_by_creating_an_account_you_agree_to_our),
                        fontSize = 12.5.sp,
                        color = BuzzSecondary,
                    )
                    Text(
                        stringResource(R.string.msg_terms_privacy_policy),
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = Maroon,
                        textDecoration = androidx.compose.ui.text.style.TextDecoration.Underline,
                        modifier = Modifier.clickable { showTerms = true },
                    )
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    stringResource(R.string.msg_email_verification_is_optional_you_can_verify_later),
                    fontSize = 12.sp,
                    color = Color(0xFF9A909D),
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            AuthMode.Forgot -> {
                AuthTextField(value = email, onValueChange = { email = it }, label = stringResource(R.string.email), keyboardType = KeyboardType.Email, iconRes = FoodBuzzIcons.Email)
                Spacer(Modifier.height(16.dp))
                if (!resetSent) {
                    FoodBuzzPrimaryButton(
                            text = stringResource(R.string.send_reset),
                            onClick = {
                            if (!looksLikeEmail(email.trim())) { error = tr(R.string.msg_valid_email_no_spaces, "Please enter a valid email address without spaces \u2014 e.g. name@gmail.com."); return@FoodBuzzPrimaryButton }
                            busy = true
                            error = null
                            scope.launch {
                                try {
                                    devCodeHint = ApiClient.requestPasswordReset(email.trim())
                                    resetSent = true
                                } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
                                    failWith(e)
                                } finally {
                                    busy = false
                                }
                            }
                        },
                            enabled = !busy && email.isNotBlank(),
                            modifier = Modifier.fillMaxWidth(),
                        )
                } else {
                    devCodeHint?.let {
                        Text(stringResource(R.string.msg_dev_mode_code_1, it), fontSize = 13.sp)
                        Spacer(Modifier.height(10.dp))
                    }
                    AuthTextField(
                        value = resetCode,
                        onValueChange = { resetCode = it.asciiDigits().filter(Char::isDigit).take(6) },
                        label = stringResource(R.string.reset_code),
                        keyboardType = KeyboardType.NumberPassword,
                    )
                    Spacer(Modifier.height(12.dp))
                    PasswordField(label = stringResource(R.string.new_password), value = newPassword, onChange = { newPassword = it })
                    Spacer(Modifier.height(12.dp))
                    PasswordField(label = stringResource(R.string.repeat_new), value = confirmNewPassword, onChange = { confirmNewPassword = it })
                    Spacer(Modifier.height(16.dp))
                    FoodBuzzPrimaryButton(
                            text = tr(R.string.msg_reset_password, "Reset Password"),
                            onClick = {
                            when {
                                resetCode.length != 6 -> error = tr(R.string.msg_enter_the_6_digit_code_from_your_email, "Enter the 6-digit code from your email.")
                                newPassword.length < 8 -> error = tr(R.string.msg_password_must_be_at_least_8_characters, "Password must be at least 8 characters.")
                                newPassword != confirmNewPassword -> error = tr(R.string.msg_passwords_don_t_match, "Passwords don't match.")
                                else -> {
                                    busy = true
                                    error = null
                                    scope.launch {
                                        try {
                                            ApiClient.confirmPasswordReset(email.trim(), resetCode.trim(), newPassword)
                                            info = tr(R.string.msg_password_updated_sign_in_with_your_new_password, "Password updated — sign in with your new password.")
                                            resetSent = false
                                            resetCode = ""
                                            newPassword = ""
                                            confirmNewPassword = ""
                                            password = ""
                                            switchMode(AuthMode.Login)
                                        } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
                                            failWith(e)
                                        } finally {
                                            busy = false
                                        }
                                    }
                                }
                            }
                        },
                            enabled = !busy,
                            modifier = Modifier.fillMaxWidth(),
                        )
                }
                Spacer(Modifier.height(10.dp))
                TextButton(onClick = { switchMode(AuthMode.Login) }) { Text(stringResource(R.string.msg_back_to_sign_in), color = Maroon, fontWeight = FontWeight.Bold) }
            }
        }
        Spacer(Modifier.height(28.dp))
        }
        }
    }
    if (showTerms) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { showTerms = false },
            title = { Text(stringResource(R.string.msg_terms_privacy_policy_669)) },
            text = {
                Text(stringResource(R.string.msg_demo_terms_prices_include_all_charges_shown_at_check))
            },
            confirmButton = {
                TextButton(onClick = { showTerms = false }) { Text(stringResource(R.string.msg_got_it), color = Maroon, fontWeight = FontWeight.Bold) }
            },
        )
    }
}

@Composable
private fun SegmentButton(
    iconRes: Int = 0,
    label: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Box(
        modifier = modifier
            .clip(Buzz.pill)
            .background(if (selected) Maroon else Color.White)
            .clickable(onClick = onClick)
            .padding(vertical = 11.dp),
        contentAlignment = Alignment.Center,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (iconRes != 0) {
                FoodBuzzIcon(iconRes, tint = if (selected) Color.White else Maroon, size = 17.dp)
                Spacer(Modifier.width(6.dp))
            }
            Text(
                label,
                fontWeight = FontWeight.Bold,
                fontSize = 13.5.sp,
                color = if (selected) Color.White else BuzzInk,
            )
        }
    }
}


/** "I'm joining as" account-type cards: equal width (weight) and equal
 * height (IntrinsicSize.Max + fillMaxHeight), content centered. */
@Composable
internal fun RegisterRoleCards(role: RegisterRole, onRole: (RegisterRole) -> Unit) {
                // Equal-width (weight) AND equal-height (IntrinsicSize.Max +
                // fillMaxHeight): every card stretches to the tallest
                // intrinsic height, so differing subtitle wraps never change
                // card heights or misalign the row's top/bottom edges.
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Max),
                ) {
                    for (option in RegisterRole.entries) {
                        val selected = role == option
                        val iconRes = when (option) {
                            RegisterRole.Customer -> FoodBuzzIcons.Customers
                            RegisterRole.Restaurant -> FoodBuzzIcons.Store
                            RegisterRole.Rider -> FoodBuzzIcons.Scooter
                        }
                        val subtitle = when (option) {
                            RegisterRole.Customer -> tr(R.string.msg_order_food_nshop_easily, "Order food &\nshop easily")
                            RegisterRole.Restaurant -> tr(R.string.msg_manage_your_restaurant_or_grocery_shop, "Manage your restaurant or grocery shop.")
                            RegisterRole.Rider -> tr(R.string.msg_deliver_orders_n_earn, "Deliver orders\n& earn")
                        }
                        Box(modifier = Modifier.weight(1f).fillMaxHeight()) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.Center,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .clip(RoundedCornerShape(20.dp))
                                    .background(if (selected) Buzz.warm else Color.White)
                                    .border(
                                        if (selected) 2.dp else 1.dp,
                                        if (selected) BrandOrange else Buzz.outline,
                                        RoundedCornerShape(20.dp),
                                    )
                                    .clickable { onRole(option) }
                                    .padding(horizontal = 6.dp, vertical = 16.dp),
                            ) {
                                FoodBuzzIcon(iconRes, tint = Maroon, size = 38.dp)
                                Spacer(Modifier.height(7.dp))
                                Text(
                                    option.label,
                                    fontSize = 13.5.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    color = if (selected) Maroon else BuzzInk,
                                    textAlign = TextAlign.Center,
                                )
                                Spacer(Modifier.height(3.dp))
                                Text(
                                    subtitle,
                                    fontSize = 11.sp,
                                    color = BuzzSecondary,
                                    textAlign = TextAlign.Center,
                                    lineHeight = 14.sp,
                                )
                            }
                            if (selected) {
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.TopEnd)
                                        .offset(x = 5.dp, y = (-6).dp)
                                        .size(24.dp)
                                        .clip(CircleShape)
                                        .background(Maroon)
                                        .border(2.dp, Color.White, CircleShape),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    FoodBuzzIcon(FoodBuzzIcons.Check, tint = Color.White, size = 13.dp)
                                }
                            }
                        }
                    }
                }
}

@Composable
private fun AuthTextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    keyboardType: KeyboardType = KeyboardType.Text,
    iconRes: Int = 0,
) {
    FoodBuzzTextField(
        value = value,
        onValueChange = onValueChange,
        placeholder = label,
        iconRes = if (iconRes != 0) iconRes else null,
        keyboardType = keyboardType,
    )
}

@Composable
private fun PasswordField(label: String, value: String, onChange: (String) -> Unit) {
    FoodBuzzPasswordField(value = value, onValueChange = onChange, placeholder = label)
}


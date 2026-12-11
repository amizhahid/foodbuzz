package com.foodbuzz.ui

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
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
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

private enum class RegisterRole(val apiValue: String, val label: String) {
    Customer("customer", "Customer"),
    Restaurant("restaurant", "Restaurant / Grocery"),
    Rider("rider", "Rider"),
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
            color = if (selected) Color.White else Color(0xFF24132F),
        )
    }
}

@Composable
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
fun LoginScreen(appTitle: String, onLoginSuccess: (Session) -> Unit) {
    var mode by remember { mutableStateOf(AuthMode.Login) }
    var role by remember { mutableStateOf(RegisterRole.Customer) }

    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var confirmPassword by remember { mutableStateOf("") }
    var name by remember { mutableStateOf("") }
    var phone by remember { mutableStateOf("") }
    var vehicleType by remember { mutableStateOf("Motorbike") }
    var vehicleNumber by remember { mutableStateOf("") }
    // Required business-kind choice for Restaurant / Grocery registration
    // ("restaurant" | "grocery"); null = not chosen yet (submit is blocked).
    var businessKind by remember { mutableStateOf<String?>(null) }
    var restaurantName by remember { mutableStateOf("") }
    var restaurantAddress by remember { mutableStateOf("") }
    var deliveryMode by remember { mutableStateOf("both") }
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
    var error by remember { mutableStateOf<String?>(null) }
    var info by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current

    val locationLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            deviceLastLocation(context)?.let { (lat, lng) ->
                restLat = "%.6f".format(lat)
                restLng = "%.6f".format(lng)
            }
        } else {
            error = "Location permission denied — you can type coordinates manually."
        }
    }

    fun switchMode(next: AuthMode) {
        mode = next
        error = null
    }

    fun failWith(e: Exception) {
        error = (e as? ApiException)?.let { friendlyError(it.code) } ?: e.message ?: "Something went wrong"
    }

    if (showIconCatalog) {
        IconCatalogScreen(onClose = { showIconCatalog = false })
        return
    }

    Column(modifier = Modifier.fillMaxSize().background(CreamBg)) {
        // ── Illustrated brand header: supplied artwork per mode (login =
        // customer welcome banner, register = three-account-types banner).
        // Forgot-password keeps the legacy burgundy header below.
        if (mode == AuthMode.Forgot) {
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
                        contentDescription = "FoodBuzz logo",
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
                            "GOOD FOOD, GOOD MOOD —",
                            fontSize = 10.5.sp,
                            letterSpacing = 2.2.sp,
                            color = Color.White.copy(alpha = 0.75f),
                        )
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, bottom = 34.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = when (mode) {
                                AuthMode.Login -> "Welcome Back"
                                AuthMode.Register -> "Create Your Account"
                                AuthMode.Forgot -> "Forgot password?"
                            },
                            fontSize = 27.sp,
                            fontWeight = FontWeight.ExtraBold,
                            color = Color.White,
                            lineHeight = 32.sp,
                        )
                        Spacer(Modifier.height(5.dp))
                        Text(
                            text = when (mode) {
                                AuthMode.Login -> "Sign in to your FoodBuzz account"
                                AuthMode.Register -> "Join FoodBuzz and be part of our food community"
                                AuthMode.Forgot -> "Enter your account email and we'll send a 6-digit reset code."
                            },
                            fontSize = 13.5.sp,
                            color = Color.White.copy(alpha = 0.78f),
                            lineHeight = 18.sp,
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    Box(
                        modifier = Modifier.size(width = 132.dp, height = 104.dp).clip(RoundedCornerShape(18.dp)),
                        contentAlignment = Alignment.Center,
                    ) {
                        FoodBuzzIcon(if (mode == AuthMode.Register) FoodBuzzIcons.Burger else FoodBuzzIcons.Biryani, tint = BrandGold, size = 58.dp)
                        AsyncImage(
                            model = if (mode == AuthMode.Register) {
                                "https://thumb.wikimedia.org/wikipedia/commons/thumb/6/62/NCI_Visuals_Food_Hamburger.jpg/960px-NCI_Visuals_Food_Hamburger.jpg"
                            } else {
                                "https://thumb.wikimedia.org/wikipedia/commons/thumb/3/38/Dum_Biryani_Plate.jpg/960px-Dum_Biryani_Plate.jpg"
                            },
                            contentDescription = "FoodBuzz food",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize(),
                        )
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(
                                    Brush.horizontalGradient(
                                        listOf(Color(0xFF780020).copy(alpha = 0.85f), Color.Transparent),
                                    ),
                                ),
                        )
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
        } else {
            // Supplied banner artwork (contains its own logo/headline — no
            // duplicated text overlays). Aspect ratios match the source files
            // (login 1568x679, registration 1568x572) so nothing distorts.
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaroonGradient)
                    .statusBarsPadding(),
            ) {
                Image(
                    painter = painterResource(
                        if (mode == AuthMode.Login) R.drawable.foodbuzz_login_header
                        else R.drawable.foodbuzz_registration_header,
                    ),
                    contentDescription = if (mode == AuthMode.Login) {
                        "Welcome Customers — order your favourite food and groceries on FoodBuzz"
                    } else {
                        "Create your FoodBuzz account — join as customer, rider or restaurant owner"
                    },
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(if (mode == AuthMode.Login) 1568f / 679f else 1568f / 572f),
                )
                // Invisible long-press target preserving the icon-catalog
                // shortcut that used to sit on the logo (top-left corner).
                Box(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .size(84.dp)
                        .combinedClickable(onClick = {}, onLongClick = { showIconCatalog = true }),
                )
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
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 20.dp),
        ) {
        CompositionLocalProvider(LocalContentColor provides Color(0xFF241F27)) {
        // Segmented Sign in / Create account pill tabs (white card)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(999.dp))
                .background(Color.White)
                .border(1.dp, Color(0xFFF0E2D6), RoundedCornerShape(999.dp))
                .shadow(4.dp, RoundedCornerShape(999.dp))
                .padding(4.dp),
        ) {
            SegmentButton(
                iconRes = FoodBuzzIcons.Person,
                label = "Sign In",
                selected = mode == AuthMode.Login,
                modifier = Modifier.weight(1f),
            ) { switchMode(AuthMode.Login) }
            SegmentButton(
                iconRes = FoodBuzzIcons.PersonAdd,
                label = "Create Account",
                selected = mode == AuthMode.Register,
                modifier = Modifier.weight(1f),
            ) { switchMode(AuthMode.Register) }
        }
        Spacer(Modifier.height(18.dp))

        Spacer(Modifier.height(18.dp))

        info?.let {
            Text(it, color = Color(0xFF8FE3B0), fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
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
                    label = "Email",
                    keyboardType = KeyboardType.Email,
                    iconRes = FoodBuzzIcons.Email,
                )
                Spacer(Modifier.height(12.dp))
                PasswordField(label = "Password", value = password, onChange = { password = it })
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
                        Text("Keep me signed in", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = Color(0xFF24132F))
                    }
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = { switchMode(AuthMode.Forgot) }) {
                        Text("Forgot password?", color = Maroon, fontWeight = FontWeight.Bold, fontSize = 13.5.sp)
                    }
                }
                Spacer(Modifier.height(6.dp))
                if (busy) {
                    Box(modifier = Modifier.fillMaxWidth().padding(vertical = 16.dp), contentAlignment = Alignment.Center) {
                        BrandLoader(darkBackground = true)
                    }
                } else {
                    FoodBuzzPrimaryButton(
                            text = "Sign In  →",
                            onClick = {
                            busy = true
                            error = null
                            scope.launch {
                                try {
                                    val session = ApiClient.loginPassword(email.trim(), password)
                                    onLoginSuccess(session)
                                    if (!keepSignedIn) runCatching { SessionStore(context).clear() }
                                } catch (e: Exception) {
                                    failWith(e)
                                } finally {
                                    busy = false
                                }
                            }
                        },
                            enabled = email.contains("@") && password.length >= 8,
                            modifier = Modifier.fillMaxWidth(),
                        )
                }

                Spacer(Modifier.height(18.dp))
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Box(
                        modifier = Modifier.weight(1f).height(1.dp)
                            .background(MaterialTheme.colorScheme.surfaceVariant),
                    )
                    Text("  or  ", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Box(
                        modifier = Modifier.weight(1f).height(1.dp)
                            .background(MaterialTheme.colorScheme.surfaceVariant),
                    )
                }
                Spacer(Modifier.height(12.dp))
                OutlinedButton(
                    onClick = { showOtp = !showOtp },
                    shape = RoundedCornerShape(999.dp),
                    border = BorderStroke(1.5.dp, Maroon),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = Maroon),
                    modifier = Modifier.fillMaxWidth().height(54.dp),
                ) { Row(verticalAlignment = Alignment.CenterVertically) {
                    FoodBuzzIcon(FoodBuzzIcons.Email, tint = Color.White, size = 18.dp)
                    Spacer(Modifier.width(8.dp))
                    Text("Sign in with Email Code", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                } }

                if (showOtp) {
                    Spacer(Modifier.height(14.dp))
                    if (otpSent) {
                        AuthTextField(
                            value = otpCode,
                            onValueChange = { otpCode = it.filter(Char::isDigit).take(6) },
                            label = "6-digit code from email",
                            keyboardType = KeyboardType.NumberPassword,
                        )
                        devCodeHint?.let {
                            Spacer(Modifier.height(6.dp))
                            Text("Dev mode code: $it", fontSize = 13.sp)
                        }
                        Spacer(Modifier.height(12.dp))
                        FoodBuzzPrimaryButton(
                                text = "Verify & Sign In",
                                onClick = {
                                busy = true
                                error = null
                                scope.launch {
                                    try {
                                        val session = ApiClient.verifyOtp(email.trim(), otpCode.trim())
                                        onLoginSuccess(session)
                                        if (!keepSignedIn) runCatching { SessionStore(context).clear() }
                                    } catch (e: Exception) {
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
                                text = "Send Code",
                                onClick = {
                                busy = true
                                error = null
                                scope.launch {
                                    try {
                                        devCodeHint = ApiClient.requestOtp(email.trim())
                                        otpSent = true
                                    } catch (e: Exception) {
                                        failWith(e)
                                    } finally {
                                        busy = false
                                    }
                                }
                            },
                                enabled = !busy && email.contains("@"),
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
                        TrioItem(FoodBuzzIcons.Burger, "Order Food") { switchMode(AuthMode.Register); role = RegisterRole.Customer }
                    }
                    Box(modifier = Modifier.width(1.dp).height(44.dp).background(Color(0xFFEFDFC8)))
                    Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.Center) {
                        TrioItem(FoodBuzzIcons.Scooter, "Deliver Orders") { switchMode(AuthMode.Register); role = RegisterRole.Rider }
                    }
                    Box(modifier = Modifier.width(1.dp).height(44.dp).background(Color(0xFFEFDFC8)))
                    Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.Center) {
                        TrioItem(FoodBuzzIcons.Store, "Restaurant / Grocery") { switchMode(AuthMode.Register); role = RegisterRole.Restaurant }
                    }
                }
            }

            AuthMode.Register -> {
                Text("I'm joining as", fontSize = 17.sp, fontWeight = FontWeight.ExtraBold, color = Color(0xFF24132F))
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                    for (option in RegisterRole.entries) {
                        val selected = role == option
                        val iconRes = when (option) {
                            RegisterRole.Customer -> FoodBuzzIcons.Customers
                            RegisterRole.Restaurant -> FoodBuzzIcons.Store
                            RegisterRole.Rider -> FoodBuzzIcons.Scooter
                        }
                        val subtitle = when (option) {
                            RegisterRole.Customer -> "Order food &\nshop easily"
                            RegisterRole.Restaurant -> "Manage your restaurant or grocery shop."
                            RegisterRole.Rider -> "Deliver orders\n& earn"
                        }
                        Box(modifier = Modifier.weight(1f)) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(20.dp))
                                    .background(if (selected) Color(0xFFFFF3D9) else Color.White)
                                    .border(
                                        if (selected) 2.dp else 1.dp,
                                        if (selected) BrandOrange else Color(0xFFF0E2D6),
                                        RoundedCornerShape(20.dp),
                                    )
                                    .clickable { role = option }
                                    .padding(horizontal = 6.dp, vertical = 16.dp),
                            ) {
                                FoodBuzzIcon(iconRes, tint = Maroon, size = 38.dp)
                                Spacer(Modifier.height(7.dp))
                                Text(
                                    option.label,
                                    fontSize = 13.5.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    color = if (selected) Maroon else Color(0xFF24132F),
                                    textAlign = TextAlign.Center,
                                )
                                Spacer(Modifier.height(3.dp))
                                Text(
                                    subtitle,
                                    fontSize = 11.sp,
                                    color = Color(0xFF756B78),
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
                Spacer(Modifier.height(16.dp))
                AuthTextField(value = name, onValueChange = { name = it }, label = "Full name", iconRes = FoodBuzzIcons.Person)
                Spacer(Modifier.height(12.dp))
                AuthTextField(value = email, onValueChange = { email = it }, label = "Email", keyboardType = KeyboardType.Email, iconRes = FoodBuzzIcons.Email)
                Spacer(Modifier.height(12.dp))
                AuthTextField(value = phone, onValueChange = { phone = it }, label = "Phone (optional)", keyboardType = KeyboardType.Phone, iconRes = FoodBuzzIcons.Phone)
                Spacer(Modifier.height(12.dp))
                PasswordField(label = "Password", value = password, onChange = { password = it })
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
                        "At least 8 characters",
                        fontSize = 12.5.sp,
                        color = if (password.length >= 8) Color(0xFF15803D) else Color(0xFF9A909D),
                    )
                }
                Spacer(Modifier.height(12.dp))
                PasswordField(label = "Confirm password", value = confirmPassword, onChange = { confirmPassword = it })

                when (role) {
                    RegisterRole.Customer -> Unit
                    RegisterRole.Restaurant -> {
                        val isGrocery = businessKind == "grocery"
                        Spacer(Modifier.height(20.dp))
                        Text("Business type", fontSize = 16.sp, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(8.dp))
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(16.dp))
                                .background(Color.White)
                                .border(1.dp, Color(0xFFF0E2D6), RoundedCornerShape(16.dp))
                                .padding(4.dp),
                        ) {
                            BusinessKindSegment(
                                label = "Restaurant",
                                selected = businessKind == "restaurant",
                                modifier = Modifier.weight(1f),
                            ) { businessKind = "restaurant" }
                            BusinessKindSegment(
                                label = "Grocery Shop",
                                selected = businessKind == "grocery",
                                modifier = Modifier.weight(1f),
                            ) { businessKind = "grocery" }
                        }
                        if (businessKind == null) {
                            Spacer(Modifier.height(6.dp))
                            Text(
                                "Required — please select Restaurant or Grocery Shop.",
                                fontSize = 12.5.sp,
                                color = Color(0xFFB4232E),
                            )
                        }
                        Spacer(Modifier.height(16.dp))
                        Text(
                            if (isGrocery) "Grocery shop details" else "Restaurant details",
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold,
                        )
                        Spacer(Modifier.height(12.dp))
                        AuthTextField(
                            value = restaurantName,
                            onValueChange = { restaurantName = it },
                            label = if (isGrocery) "Grocery shop name" else "Restaurant name",
                        )
                        Spacer(Modifier.height(12.dp))
                        AuthTextField(
                            value = restaurantAddress,
                            onValueChange = { restaurantAddress = it },
                            label = if (isGrocery) "Shop address" else "Restaurant address",
                        )
                        Spacer(Modifier.height(12.dp))
                        Text("How will orders be delivered?", fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            DeliveryChip("FoodBuzz riders", deliveryMode == "platform") { deliveryMode = "platform" }
                            DeliveryChip("My own riders", deliveryMode == "restaurant") { deliveryMode = "restaurant" }
                            DeliveryChip("Both", deliveryMode == "both") { deliveryMode = "both" }
                        }
                        Spacer(Modifier.height(12.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                value = restLat,
                                onValueChange = { restLat = it },
                                placeholder = { Text("Latitude", color = Color(0xFF9A909D)) },
                                leadingIcon = { Text("◎", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = Maroon) },
                                singleLine = true,
                                shape = RoundedCornerShape(18.dp),
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedContainerColor = Color.White,
                                    unfocusedContainerColor = Color.White,
                                    focusedTextColor = Color(0xFF241F27),
                                    unfocusedTextColor = Color(0xFF241F27),
                                    focusedLabelColor = Color(0xFF756B78),
                                    unfocusedLabelColor = Color(0xFF756B78),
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
                                placeholder = { Text("Longitude", color = Color(0xFF9A909D)) },
                                leadingIcon = { Text("◎", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = Maroon) },
                                singleLine = true,
                                shape = RoundedCornerShape(18.dp),
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedContainerColor = Color.White,
                                    unfocusedContainerColor = Color.White,
                                    focusedTextColor = Color(0xFF241F27),
                                    unfocusedTextColor = Color(0xFF241F27),
                                    focusedLabelColor = Color(0xFF756B78),
                                    unfocusedLabelColor = Color(0xFF756B78),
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
                                    restLat = "%.6f".format(lat)
                                    restLng = "%.6f".format(lng)
                                } ?: run { error = "Couldn't get your location. Turn on GPS or enter coordinates." }
                            } else {
                                locationLauncher.launch(Manifest.permission.ACCESS_FINE_LOCATION)
                            }
                        }) { Text("Use my current location for the business") }
                    }
                    RegisterRole.Rider -> {
                        Spacer(Modifier.height(20.dp))
                        Text("Vehicle details", fontSize = 16.sp, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(12.dp))
                        AuthTextField(value = vehicleType, onValueChange = { vehicleType = it }, label = "Vehicle type", iconRes = FoodBuzzIcons.Scooter)
                        Spacer(Modifier.height(12.dp))
                        AuthTextField(value = vehicleNumber, onValueChange = { vehicleNumber = it }, label = "Vehicle number", iconRes = FoodBuzzIcons.Tag)
                        Spacer(Modifier.height(6.dp))
                        Text("An admin verifies riders before they can be dispatched.", fontSize = 12.5.sp, color = Color(0xFF756B78))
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
                                RegisterRole.Customer -> "Create Customer Account  →"
                                RegisterRole.Restaurant -> if (businessKind == "grocery") "Create Grocery Shop Account  →" else "Create Restaurant Account  →"
                                RegisterRole.Rider -> "Create Rider Account  →"
                            },
                            onClick = {
                            when {
                                name.isBlank() -> error = "Please enter your name."
                                !email.contains("@") -> error = "Please enter a valid email."
                                password.length < 8 -> error = "Password must be at least 8 characters."
                                password != confirmPassword -> error = "Passwords don't match."
                                role == RegisterRole.Restaurant && businessKind == null -> error = "Please choose Restaurant or Grocery Shop."
                                role == RegisterRole.Restaurant && restaurantName.isBlank() -> error = if (businessKind == "grocery") "Please enter your grocery shop name." else "Please enter your restaurant name."
                                role == RegisterRole.Rider && vehicleNumber.isBlank() -> error = "Please enter your vehicle number."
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
                                                restaurantLat = restLat.trim().toDoubleOrNull(),
                                                restaurantLng = restLng.trim().toDoubleOrNull(),
                                                deliveryMode = deliveryMode,
                                                businessType = businessKind,
                                                vehicleType = vehicleType.ifBlank { null },
                                                vehicleNumber = vehicleNumber.ifBlank { null },
                                            )
                                            onLoginSuccess(session)
                                        } catch (e: Exception) {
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
                        "By creating an account you agree to our ",
                        fontSize = 12.5.sp,
                        color = Color(0xFF756B78),
                    )
                    Text(
                        "Terms & Privacy Policy.",
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = Maroon,
                        textDecoration = androidx.compose.ui.text.style.TextDecoration.Underline,
                        modifier = Modifier.clickable { showTerms = true },
                    )
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    "Email verification is optional — you can verify later from your account settings.",
                    fontSize = 12.sp,
                    color = Color(0xFF9A909D),
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            AuthMode.Forgot -> {
                AuthTextField(value = email, onValueChange = { email = it }, label = "Email", keyboardType = KeyboardType.Email, iconRes = FoodBuzzIcons.Email)
                Spacer(Modifier.height(16.dp))
                if (!resetSent) {
                    FoodBuzzPrimaryButton(
                            text = "Send Reset Code",
                            onClick = {
                            busy = true
                            error = null
                            scope.launch {
                                try {
                                    devCodeHint = ApiClient.requestPasswordReset(email.trim())
                                    resetSent = true
                                } catch (e: Exception) {
                                    failWith(e)
                                } finally {
                                    busy = false
                                }
                            }
                        },
                            enabled = !busy && email.contains("@"),
                            modifier = Modifier.fillMaxWidth(),
                        )
                } else {
                    devCodeHint?.let {
                        Text("Dev mode code: $it", fontSize = 13.sp)
                        Spacer(Modifier.height(10.dp))
                    }
                    AuthTextField(
                        value = resetCode,
                        onValueChange = { resetCode = it.filter(Char::isDigit).take(6) },
                        label = "6-digit reset code",
                        keyboardType = KeyboardType.NumberPassword,
                    )
                    Spacer(Modifier.height(12.dp))
                    PasswordField(label = "New password", value = newPassword, onChange = { newPassword = it })
                    Spacer(Modifier.height(12.dp))
                    PasswordField(label = "Confirm new password", value = confirmNewPassword, onChange = { confirmNewPassword = it })
                    Spacer(Modifier.height(16.dp))
                    FoodBuzzPrimaryButton(
                            text = "Reset Password",
                            onClick = {
                            when {
                                resetCode.length != 6 -> error = "Enter the 6-digit code from your email."
                                newPassword.length < 8 -> error = "Password must be at least 8 characters."
                                newPassword != confirmNewPassword -> error = "Passwords don't match."
                                else -> {
                                    busy = true
                                    error = null
                                    scope.launch {
                                        try {
                                            ApiClient.confirmPasswordReset(email.trim(), resetCode.trim(), newPassword)
                                            info = "Password updated — sign in with your new password."
                                            resetSent = false
                                            resetCode = ""
                                            newPassword = ""
                                            confirmNewPassword = ""
                                            password = ""
                                            switchMode(AuthMode.Login)
                                        } catch (e: Exception) {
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
                TextButton(onClick = { switchMode(AuthMode.Login) }) { Text("← Back to sign in", color = Maroon, fontWeight = FontWeight.Bold) }
            }
        }
        Spacer(Modifier.height(28.dp))
        }
        }
    }
    if (showTerms) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { showTerms = false },
            title = { Text("Terms & Privacy Policy") },
            text = {
                Text("Demo terms: prices include all charges shown at checkout. bKash/Nagad payments are confirmed by TrxID verification before preparation; COD is collected on delivery. Scheduled orders are prepared at their scheduled time where possible. Your email is optional to verify — it only enables password resets by email code. We never sell your personal data.")
            },
            confirmButton = {
                TextButton(onClick = { showTerms = false }) { Text("Got it", color = Maroon, fontWeight = FontWeight.Bold) }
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
            .clip(RoundedCornerShape(999.dp))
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
                color = if (selected) Color.White else Color(0xFF24132F),
            )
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

@Composable
private fun DeliveryChip(label: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(if (selected) Maroon else Color.White)
            .border(
                1.dp,
                if (selected) Maroon else Color(0xFFF0E2D6),
                RoundedCornerShape(999.dp),
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 13.dp, vertical = 9.dp),
    ) {
        Text(
            label,
            fontSize = 12.5.sp,
            fontWeight = FontWeight.Bold,
            color = if (selected) Color.White else Color(0xFF4A4450),
        )
    }
}

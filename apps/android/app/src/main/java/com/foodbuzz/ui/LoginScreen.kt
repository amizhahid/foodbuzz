package com.foodbuzz.ui

import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Brush
import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.foodbuzz.data.ApiClient
import com.foodbuzz.data.ApiException
import com.foodbuzz.data.Session
import kotlinx.coroutines.launch

private enum class AuthMode { Login, Register, Forgot }

private enum class RegisterRole(val apiValue: String, val icon: String, val label: String) {
    Customer("customer", "👤", "Customer"),
    Restaurant("restaurant", "🏪", "Restaurant"),
    Rider("rider", "🚴", "Rider"),
}

/**
 * Auth screen (redesigned): password sign-in for every role (customer /
 * restaurant owner / rider / admin), email-code sign-in as a secondary option,
 * registration for Customer / Restaurant Owner / Rider (email verification is
 * optional — accounts work immediately), and forgot-password via email reset code.
 */
@Composable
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
    var restaurantName by remember { mutableStateOf("") }
    var restaurantAddress by remember { mutableStateOf("") }
    var deliveryMode by remember { mutableStateOf("both") }
    var restLat by remember { mutableStateOf("") }
    var restLng by remember { mutableStateOf("") }

    var showOtp by remember { mutableStateOf(false) }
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

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(Color(0xFF3B2548), Color(0xFF24132F))))
            .statusBarsPadding()
            .navigationBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
    ) {
        CompositionLocalProvider(LocalContentColor provides Color.White) {
        Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            LogoMark(size = 84.dp)
        }
        Spacer(Modifier.height(18.dp))
        Text(
            text = when (mode) {
                AuthMode.Login -> "Welcome to FoodBuzz"
                AuthMode.Register -> "Create your account"
                AuthMode.Forgot -> "Forgot password?"
            },
            fontSize = 25.sp,
            fontWeight = FontWeight.ExtraBold,
            color = Color.White,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = when (mode) {
                AuthMode.Login -> "Order food, deliver, or manage your restaurant — one app for everyone on the platform."
                AuthMode.Register -> "Join as a customer, restaurant owner, or rider. No email verification needed to get started."
                AuthMode.Forgot -> "Enter your account email and we'll send a 6-digit reset code."
            },
            fontSize = 14.sp,
            color = Color(0xFFD8CFC7),
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(22.dp))

        // Segmented Sign in / Create account
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant)
                .padding(4.dp),
        ) {
            SegmentButton(
                label = "Sign in",
                selected = mode == AuthMode.Login,
                modifier = Modifier.weight(1f),
            ) { switchMode(AuthMode.Login) }
            SegmentButton(
                label = "Create account",
                selected = mode == AuthMode.Register,
                modifier = Modifier.weight(1f),
            ) { switchMode(AuthMode.Register) }
        }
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
                )
                Spacer(Modifier.height(12.dp))
                PasswordField(label = "Password", value = password, onChange = { password = it })
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = { switchMode(AuthMode.Forgot) }) {
                        Text("Forgot password?", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold)
                    }
                }
                if (busy) {
                    Box(modifier = Modifier.fillMaxWidth().padding(vertical = 16.dp), contentAlignment = Alignment.Center) {
                        BrandLoader(darkBackground = true)
                    }
                } else {
                    Button(
                        onClick = {
                            busy = true
                            error = null
                            scope.launch {
                                try {
                                    onLoginSuccess(ApiClient.loginPassword(email.trim(), password))
                                } catch (e: Exception) {
                                    failWith(e)
                                } finally {
                                    busy = false
                                }
                            }
                        },
                        enabled = email.contains("@") && password.length >= 8,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth().height(54.dp),
                    ) { Text("Sign in", fontSize = 16.sp, fontWeight = FontWeight.Bold) }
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
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth().height(50.dp),
                ) { Text("Sign in with email code", fontWeight = FontWeight.SemiBold) }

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
                        Button(
                            onClick = {
                                busy = true
                                error = null
                                scope.launch {
                                    try {
                                        onLoginSuccess(ApiClient.verifyOtp(email.trim(), otpCode.trim()))
                                    } catch (e: Exception) {
                                        failWith(e)
                                    } finally {
                                        busy = false
                                    }
                                }
                            },
                            enabled = !busy && otpCode.length == 6,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.fillMaxWidth().height(52.dp),
                        ) { Text("Verify & sign in", fontWeight = FontWeight.Bold) }
                    } else {
                        Button(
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
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.fillMaxWidth().height(52.dp),
                        ) { Text("Send code", fontWeight = FontWeight.Bold) }
                    }
                }

                Spacer(Modifier.height(20.dp))
                Text(
                    "New to FoodBuzz?",
                    fontSize = 14.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth(),
                )
                TextButton(
                    onClick = { switchMode(AuthMode.Register) },
                    modifier = Modifier.align(Alignment.CenterHorizontally),
                ) { Text("Create an account", fontWeight = FontWeight.Bold) }
            }

            AuthMode.Register -> {
                Text("I'm joining as", fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                    for (option in RegisterRole.entries) {
                        val selected = role == option
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(18.dp))
                                .background(if (selected) Color(0xFFF8EFD9) else Color.White)
                                .border(
                                    if (selected) 2.dp else 1.dp,
                                    if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant,
                                    RoundedCornerShape(18.dp),
                                )
                                .clickable { role = option }
                                .padding(vertical = 14.dp),
                        ) {
                            Text(option.icon, fontSize = 26.sp)
                            Spacer(Modifier.height(6.dp))
                            Text(
                                option.label,
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.Bold,
                                color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                            )
                        }
                    }
                }
                Spacer(Modifier.height(16.dp))
                AuthTextField(value = name, onValueChange = { name = it }, label = "Full name")
                Spacer(Modifier.height(12.dp))
                AuthTextField(value = email, onValueChange = { email = it }, label = "Email", keyboardType = KeyboardType.Email)
                Spacer(Modifier.height(12.dp))
                AuthTextField(value = phone, onValueChange = { phone = it }, label = "Phone (optional)", keyboardType = KeyboardType.Phone)
                Spacer(Modifier.height(12.dp))
                PasswordField(label = "Password", value = password, onChange = { password = it })
                Spacer(Modifier.height(6.dp))
                Text("At least 8 characters", fontSize = 12.sp, color = Color(0xFFD8CFC7))
                Spacer(Modifier.height(12.dp))
                PasswordField(label = "Confirm password", value = confirmPassword, onChange = { confirmPassword = it })

                when (role) {
                    RegisterRole.Customer -> Unit
                    RegisterRole.Restaurant -> {
                        Spacer(Modifier.height(20.dp))
                        Text("Restaurant details", fontSize = 16.sp, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(12.dp))
                        AuthTextField(value = restaurantName, onValueChange = { restaurantName = it }, label = "Restaurant name")
                        Spacer(Modifier.height(12.dp))
                        AuthTextField(value = restaurantAddress, onValueChange = { restaurantAddress = it }, label = "Restaurant address")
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
                                label = { Text("Latitude") },
                                singleLine = true,
                                shape = RoundedCornerShape(14.dp),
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
                                label = { Text("Longitude") },
                                singleLine = true,
                                shape = RoundedCornerShape(14.dp),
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
                        }) { Text("Use my current location for the restaurant") }
                    }
                    RegisterRole.Rider -> {
                        Spacer(Modifier.height(20.dp))
                        Text("Vehicle details", fontSize = 16.sp, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(12.dp))
                        AuthTextField(value = vehicleType, onValueChange = { vehicleType = it }, label = "Vehicle type")
                        Spacer(Modifier.height(12.dp))
                        AuthTextField(value = vehicleNumber, onValueChange = { vehicleNumber = it }, label = "Vehicle number")
                        Spacer(Modifier.height(6.dp))
                        Text("An admin verifies riders before they can be dispatched.", fontSize = 12.5.sp, color = Color(0xFFD8CFC7))
                    }
                }

                Spacer(Modifier.height(20.dp))
                if (busy) {
                    Box(modifier = Modifier.fillMaxWidth().padding(vertical = 16.dp), contentAlignment = Alignment.Center) {
                        BrandLoader(darkBackground = true)
                    }
                } else {
                    Button(
                        onClick = {
                            when {
                                name.isBlank() -> error = "Please enter your name."
                                !email.contains("@") -> error = "Please enter a valid email."
                                password.length < 8 -> error = "Password must be at least 8 characters."
                                password != confirmPassword -> error = "Passwords don't match."
                                role == RegisterRole.Restaurant && restaurantName.isBlank() -> error = "Please enter your restaurant name."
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
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth().height(54.dp),
                    ) {
                        Text(
                            when (role) {
                                RegisterRole.Customer -> "Create customer account"
                                RegisterRole.Restaurant -> "Create restaurant account"
                                RegisterRole.Rider -> "Create rider account"
                            },
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }
                Spacer(Modifier.height(14.dp))
                Text(
                    "By creating an account you agree to our Terms & Privacy Policy (demo). Email verification is optional — you can verify later from your account settings.",
                    fontSize = 12.sp,
                    color = Color(0xFFD8CFC7),
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            AuthMode.Forgot -> {
                AuthTextField(value = email, onValueChange = { email = it }, label = "Email", keyboardType = KeyboardType.Email)
                Spacer(Modifier.height(16.dp))
                if (!resetSent) {
                    Button(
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
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth().height(54.dp),
                    ) { Text("Send reset code", fontWeight = FontWeight.Bold) }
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
                    Button(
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
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth().height(54.dp),
                    ) { Text("Reset password", fontWeight = FontWeight.Bold) }
                }
                Spacer(Modifier.height(10.dp))
                TextButton(onClick = { switchMode(AuthMode.Login) }) { Text("← Back to sign in") }
            }
        }
        Spacer(Modifier.height(28.dp))
        }
    }
}

@Composable
private fun SegmentButton(label: String, selected: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(if (selected) Color.White else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(vertical = 11.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            fontWeight = FontWeight.Bold,
            fontSize = 14.5.sp,
            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun AuthTextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    keyboardType: KeyboardType = KeyboardType.Text,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label) },
        singleLine = true,
        shape = RoundedCornerShape(14.dp),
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
        keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun PasswordField(label: String, value: String, onChange: (String) -> Unit) {
    var show by remember { mutableStateOf(false) }
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label) },
        singleLine = true,
        shape = RoundedCornerShape(14.dp),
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
        visualTransformation = if (show) VisualTransformation.None else PasswordVisualTransformation(),
        trailingIcon = {
            TextButton(onClick = { show = !show }) {
                Text(if (show) "Hide" else "Show", fontWeight = FontWeight.SemiBold)
            }
        },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun DeliveryChip(label: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(if (selected) MaterialTheme.colorScheme.primary else Color.White)
            .border(
                1.dp,
                if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant,
                RoundedCornerShape(999.dp),
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 13.dp, vertical = 9.dp),
    ) {
        Text(
            label,
            fontSize = 12.5.sp,
            fontWeight = FontWeight.SemiBold,
            color = if (selected) Color(0xFF24132F) else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

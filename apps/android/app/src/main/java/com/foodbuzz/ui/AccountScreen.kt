package com.foodbuzz.ui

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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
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
) {
    var me by remember { mutableStateOf<Me?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var showPro by remember { mutableStateOf(false) }
    var showVouchers by remember { mutableStateOf(false) }
    var showHelp by remember { mutableStateOf(false) }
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
        } catch (e: Exception) {
            error = e.message ?: "Couldn't load profile"
        }
    }

    val displayName = me?.displayName?.takeIf { it.isNotBlank() }
        ?: email.substringBefore("@")
    val initial = displayName.take(1).uppercase()

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            Column {
                Text("Account", fontSize = 22.sp, fontWeight = FontWeight.ExtraBold)
                ErrorText(error)
            }
        }
        item {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Box(
                    modifier = Modifier.size(58.dp).clip(CircleShape).background(PandaPink),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(initial, color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.ExtraBold)
                }
                Spacer(Modifier.width(14.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(displayName, fontSize = 19.sp, fontWeight = FontWeight.Bold)
                    Text(email, fontSize = 13.sp, color = Color(0xFF756B78))
                    Text("View profile", fontSize = 12.5.sp, color = PandaPink, fontWeight = FontWeight.SemiBold)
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
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(20.dp))
                    .background(Brush.horizontalGradient(listOf(Color(0xFF7C3AED), Color(0xFFA855F7))))
                    .clickable { showPro = !showPro }
                    .padding(18.dp),
            ) {
                Text("Save on your future orders with FoodBuzz Pro", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.ExtraBold, lineHeight = 21.sp)
                Spacer(Modifier.height(6.dp))
                Text("Learn more  ›", color = Color.White.copy(alpha = 0.9f), fontSize = 13.sp, fontWeight = FontWeight.Bold)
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
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                AccountShortcut(modifier = Modifier.weight(1f), icon = "🧾", label = "Orders") { onOpenOrders() }
                AccountShortcut(modifier = Modifier.weight(1f), icon = "♥", label = "Favourites") { onOpenFavourites() }
                AccountShortcut(modifier = Modifier.weight(1f), icon = "📍", label = "Addresses") { onOpenAddresses() }
            }
        }
        item {
            Card(
                shape = RoundedCornerShape(18.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Wallet", fontSize = 16.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                        Text("৳0", fontSize = 15.sp, fontWeight = FontWeight.ExtraBold, color = PandaPink)
                    }
                    Text("Refund account — wallet top-up & refunds are coming in the next release.", fontSize = 12.5.sp, color = Color(0xFF756B78))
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
                        Button(
                            enabled = !verifyBusy,
                            colors = ButtonDefaults.buttonColors(containerColor = PandaPink, contentColor = Color(0xFF24132F)),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.fillMaxWidth(),
                            onClick = {
                                verifyBusy = true
                                scope.launch {
                                    try {
                                        verifyDevCode = ApiClient.requestEmailVerification()
                                        verifySent = true
                                    } catch (e: ApiException) {
                                        error = friendlyError(e.code)
                                    } catch (e: Exception) {
                                        error = e.message ?: "Couldn't send verification code"
                                    } finally {
                                        verifyBusy = false
                                    }
                                }
                            },
                        ) { Text("Send verification code", fontWeight = FontWeight.Bold) }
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
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Spacer(Modifier.height(10.dp))
                        Button(
                            enabled = !verifyBusy && verifyCode.length == 6,
                            colors = ButtonDefaults.buttonColors(containerColor = PandaPink, contentColor = Color(0xFF24132F)),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.fillMaxWidth(),
                            onClick = {
                                verifyBusy = true
                                scope.launch {
                                    try {
                                        ApiClient.verifyEmailCode(verifyCode.trim())
                                        me = me?.copy(emailVerified = true)
                                        verifySent = false
                                        verifyCode = ""
                                    } catch (e: ApiException) {
                                        error = friendlyError(e.code)
                                    } catch (e: Exception) {
                                        error = e.message ?: "Couldn't verify email"
                                    } finally {
                                        verifyBusy = false
                                    }
                                }
                            },
                        ) { Text("Verify email", fontWeight = FontWeight.Bold) }
                    }
                }
            }
        }
        item {
            Column {
                Text("Perks for you", fontSize = 16.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(8.dp))
                PerkRow("👑", "Become a pro") { showPro = !showPro }
                if (showPro) {
                    Text(
                        "FoodBuzz Pro: free delivery on orders over ৳500 plus member vouchers. Coming soon.",
                        fontSize = 13.sp, color = Color(0xFF756B78), modifier = Modifier.padding(start = 44.dp, bottom = 6.dp),
                    )
                }
                PerkRow("🎟️", "Vouchers") { showVouchers = !showVouchers }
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
                PerkRow("🎁", "Invite friends") {
                    val intent = Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_TEXT, "Hungry? Order on FoodBuzz with code WELCOME10 for 10% off your first order!")
                    }
                    runCatching { context.startActivity(Intent.createChooser(intent, "Invite friends")) }
                }
                PerkRow("⭐", "FoodBuzz rewards") { showHelp = !showHelp }
                if (showHelp) {
                    Text(
                        "Earn points on every order and redeem them for food. Launching soon.",
                        fontSize = 13.sp, color = Color(0xFF756B78), modifier = Modifier.padding(start = 44.dp, bottom = 6.dp),
                    )
                }
            }
        }
        item {
            Column {
                Text("General", fontSize = 16.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(8.dp))
                PerkRow("💬", "Help center") { showTerms = !showTerms }
                if (showTerms) {
                    Text(
                        "Need help with an order? Email support@foodbuzz.demo (demo address) with your order code and we'll sort it out.",
                        fontSize = 13.sp, color = Color(0xFF756B78), modifier = Modifier.padding(start = 44.dp, bottom = 6.dp),
                    )
                }
                PerkRow("🔔", "Order updates") { onOpenOrders() }
                PerkRow("🏪", "Become a partner") { onOpenAddresses() }
                PerkRow("📄", "Terms & policies") { showTerms = !showTerms }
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
                colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = PandaPink),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth().height(50.dp).border(1.dp, PandaPink, RoundedCornerShape(14.dp)),
            ) { Text("Logout", fontWeight = FontWeight.Bold) }
            Spacer(Modifier.height(8.dp))
            Text("FoodBuzz • Version 0.3.0 (demo)", fontSize = 11.5.sp, color = Color(0xFF9A909D), modifier = Modifier.fillMaxWidth(), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        }
    }
}

@Composable
private fun AccountShortcut(modifier: Modifier = Modifier, icon: String, label: String, onClick: () -> Unit) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .background(Color.White)
            .border(1.dp, Color(0xFFE9E0D4), RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 16.dp),
    ) {
        Text(icon, fontSize = 24.sp)
        Spacer(Modifier.height(6.dp))
        Text(label, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun PerkRow(icon: String, label: String, onClick: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 11.dp),
    ) {
        Text(icon, fontSize = 19.sp, modifier = Modifier.width(34.dp))
        Text(label, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
        Text("›", fontSize = 22.sp, color = Color(0xFF9A909D))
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
    var addressText by remember { mutableStateOf("") }
    var area by remember { mutableStateOf("") }
    var latText by remember { mutableStateOf("") }
    var lngText by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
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
            } catch (e: ApiException) {
                error = friendlyError(e.code)
            } catch (e: Exception) {
                error = e.message ?: "Couldn't load addresses"
            } finally {
                loading = false
            }
        }
    }

    LaunchedEffect(Unit) { reload() }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = onBack) { Text("← Back") }
                Text("Your addresses", fontSize = 20.sp, fontWeight = FontWeight.ExtraBold)
            }
            ErrorText(error)
        }
        if (loading) {
            item { Box(Modifier.fillMaxWidth().padding(28.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = PandaPink) } }
        } else if (addresses.isEmpty()) {
            item { Text("No saved addresses yet. Add your home or office below.", color = Color(0xFF756B78)) }
        }
        items(addresses, key = { it.id }) { address ->
            Card(shape = RoundedCornerShape(18.dp), modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(address.addressText, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                        if (address.isDefault) {
                            Box(
                                modifier = Modifier.clip(RoundedCornerShape(999.dp)).background(Color(0xFFDCFCE7))
                                    .padding(horizontal = 9.dp, vertical = 3.dp),
                            ) { Text("Default", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Color(0xFF166534)) }
                        }
                        TextButton(
                            onClick = {
                                scope.launch {
                                    runCatching { ApiClient.deleteAddress(address.id) }
                                        .onSuccess { reload() }
                                        .onFailure { e -> error = (e as? ApiException)?.let { friendlyError(it.code) } ?: e.message }
                                }
                            },
                        ) { Text("Delete", color = PandaPink) }
                    }
                    address.area?.let { Text(it, fontSize = 13.sp, color = Color(0xFF756B78)) }
                    if (address.lat != null && address.lng != null) {
                        Text("${address.lat}, ${address.lng}", fontSize = 12.sp, color = Color(0xFF9A909D))
                    }
                }
            }
        }
        item {
            Card(shape = RoundedCornerShape(18.dp), modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text("Add a new address", fontSize = 16.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(10.dp))
                    OutlinedTextField(
                        value = addressText,
                        onValueChange = { addressText = it },
                        label = { Text("House / flat, road, landmark") },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = area,
                        onValueChange = { area = it },
                        label = { Text("Area (e.g. Mirpur 10)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = latText,
                            onValueChange = { latText = it },
                            label = { Text("Latitude") },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                        OutlinedTextField(
                            value = lngText,
                            onValueChange = { lngText = it },
                            label = { Text("Longitude") },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                    }
                    TextButton(onClick = {
                        if (hasLocationPermission(context)) {
                            deviceLastLocation(context)?.let { (lat, lng) ->
                                latText = "%.6f".format(lat)
                                lngText = "%.6f".format(lng)
                            } ?: run { error = "Couldn't get your location. Turn on GPS or enter coordinates." }
                        } else {
                            permissionLauncher.launch(Manifest.permission.ACCESS_FINE_LOCATION)
                        }
                    }) { Text("Use my current location") }
                    Spacer(Modifier.height(6.dp))
                    Button(
                        enabled = !busy && addressText.isNotBlank(),
                        colors = ButtonDefaults.buttonColors(containerColor = PandaPink),
                        modifier = Modifier.fillMaxWidth().height(50.dp),
                        onClick = {
                            busy = true
                            error = null
                            scope.launch {
                                try {
                                    ApiClient.createAddress(
                                        addressText.trim(),
                                        area.ifBlank { null },
                                        latText.trim().toDoubleOrNull(),
                                        lngText.trim().toDoubleOrNull(),
                                    )
                                    addressText = ""
                                    area = ""
                                    latText = ""
                                    lngText = ""
                                    reload()
                                } catch (e: ApiException) {
                                    error = friendlyError(e.code)
                                } catch (e: Exception) {
                                    error = e.message ?: "Couldn't save address"
                                } finally {
                                    busy = false
                                }
                            }
                        },
                    ) { Text("Add address", fontWeight = FontWeight.Bold) }
                }
            }
        }
    }
}

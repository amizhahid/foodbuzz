package com.foodbuzz.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.foodbuzz.data.ApiClient
import com.foodbuzz.data.ApiException
import com.foodbuzz.data.CartState
import kotlinx.coroutines.launch

@Composable
fun CartScreen(
    onBack: () -> Unit,
    onBrowseRestaurants: () -> Unit,
    onCheckout: () -> Unit,
) {
    var cart by remember { mutableStateOf<CartState?>(null) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var promoInput by remember { mutableStateOf("") }
    var deliverTo by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    fun reload() {
        scope.launch {
            try {
                cart = ApiClient.fetchCart()
                runCatching {
                    val first = ApiClient.fetchAddresses().firstOrNull()
                    deliverTo = first?.area?.takeIf { it.isNotBlank() } ?: first?.addressText?.take(42)
                }
            } catch (e: ApiException) {
                error = friendlyError(e.code)
            } catch (e: Exception) {
                error = e.message ?: "Couldn't load cart"
            } finally {
                loading = false
            }
        }
    }

    fun runBusy(block: suspend () -> CartState) {
        scope.launch {
            busy = true
            error = null
            try {
                cart = block()
            } catch (e: ApiException) {
                error = friendlyError(e.code)
            } catch (e: Exception) {
                error = e.message ?: "Something went wrong"
            } finally {
                busy = false
            }
        }
    }

    LaunchedEffect(Unit) { reload() }

    Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
        TextButton(onClick = onBack) { Text("← Back") }
        Text("Your Cart", fontSize = 22.sp, fontWeight = FontWeight.Bold)
        ErrorText(error)
        Spacer(Modifier.height(8.dp))

        val current = cart
        when {
            loading -> Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) { BrandLoader() }
            current == null || current.items.isEmpty() -> {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(top = 48.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    androidx.compose.foundation.layout.Box(
                        modifier = Modifier
                            .size(110.dp)
                            .clip(CircleShape)
                            .background(Color(0xFFF8EFD9)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text("🧺", fontSize = 52.sp)
                    }
                    Spacer(Modifier.height(18.dp))
                    Text("Hungry?", fontSize = 24.sp, fontWeight = FontWeight.ExtraBold)
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "You haven’t added anything to your cart!",
                        fontSize = 14.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(18.dp))
                    Button(
                        onClick = onBrowseRestaurants,
                        colors = ButtonDefaults.buttonColors(containerColor = PandaPink),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.height(50.dp),
                    ) { Text("Browse restaurants", fontWeight = FontWeight.Bold) }
                }
            }
            else -> {
                current.restaurantName?.let { Text("From $it", fontWeight = FontWeight.Bold) }
                deliverTo?.let {
                    Text(
                        "Deliver to: $it",
                        fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Spacer(Modifier.height(8.dp))
                LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.weight(1f)) {
                    items(current.items, key = { it.id }) { item ->
                        Card(modifier = Modifier.fillMaxWidth()) {
                            Column(modifier = Modifier.padding(12.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(item.name, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                                    Text(formatTaka(item.lineTotalPoisha), fontWeight = FontWeight.Bold)
                                }
                                if (item.modifiers.isNotEmpty()) {
                                    Text(
                                        item.modifiers.joinToString(", ") { m ->
                                            m.name + if (m.priceDeltaPoisha != 0) " (+${formatTaka(m.priceDeltaPoisha)})" else ""
                                        },
                                        fontSize = 13.sp,
                                    )
                                }
                                item.note?.let { Text("Note: $it", fontSize = 13.sp) }
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    TextButton(
                                        enabled = !busy,
                                        onClick = { runBusy { ApiClient.patchCartItem(item.id, item.qty - 1) } },
                                    ) { Text("−") }
                                    Text("${item.qty}")
                                    TextButton(
                                        enabled = !busy && item.qty < 20,
                                        onClick = { runBusy { ApiClient.patchCartItem(item.id, item.qty + 1) } },
                                    ) { Text("+") }
                                    TextButton(
                                        enabled = !busy,
                                        onClick = { runBusy { ApiClient.patchCartItem(item.id, 0) } },
                                    ) { Text("Remove") }
                                }
                            }
                        }
                    }
                }

                Spacer(Modifier.height(8.dp))
                if (current.promoCode != null) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Promo: ${current.promoCode}", fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                        TextButton(enabled = !busy, onClick = { runBusy { ApiClient.removePromo() } }) {
                            Text("Remove")
                        }
                    }
                } else {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = promoInput,
                            onValueChange = { promoInput = it },
                            label = { Text("Promo code") },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                        Button(enabled = !busy && promoInput.isNotBlank(), onClick = {
                            runBusy { ApiClient.applyPromo(promoInput.trim()) }
                        }) { Text("Apply") }
                    }
                }
                Spacer(Modifier.height(12.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Subtotal")
                    Text(formatTaka(current.subtotalPoisha))
                }
                if (current.discountPoisha > 0) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("Discount")
                        Text("-${formatTaka(current.discountPoisha)}")
                    }
                }
                Text("Delivery fee is calculated at checkout by distance.", fontSize = 13.sp)
                Spacer(Modifier.height(12.dp))
                Button(
                    onClick = onCheckout,
                    colors = ButtonDefaults.buttonColors(containerColor = PandaPink),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth().height(52.dp),
                    enabled = !busy,
                ) { Text("Proceed to Checkout", fontWeight = FontWeight.Bold) }
            }
        }
    }
}

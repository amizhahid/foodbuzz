package com.foodbuzz.ui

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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Icon catalog (verification surface, reached by long-pressing the auth
 * logo): every FoodBuzzIcons asset rendered in the unified burgundy
 * outline style, grouped by the library categories.
 */
@Composable
fun IconCatalogScreen(onClose: () -> Unit) {
    val sections: List<Pair<String, List<Pair<Int, String>>>> = listOf(
        "Navigation" to listOf(
            FoodBuzzIcons.Food to "Food",
            FoodBuzzIcons.Grocery to "Grocery",
            FoodBuzzIcons.Search to "Search",
            FoodBuzzIcons.Carts to "Carts",
            FoodBuzzIcons.Account to "Account",
            FoodBuzzIcons.Bell to "Notifications",
            FoodBuzzIcons.Receipt to "Orders",
            FoodBuzzIcons.Heart to "Favourites",
            FoodBuzzIcons.Pin to "Addresses",
            FoodBuzzIcons.Gear to "Settings",
            FoodBuzzIcons.Back to "Back",
            FoodBuzzIcons.Logout to "Logout",
        ),
        "Food categories" to listOf(
            FoodBuzzIcons.Biryani to "Biryani",
            FoodBuzzIcons.Kebab to "Grill & Kebab",
            FoodBuzzIcons.Burger to "Burger",
            FoodBuzzIcons.Pizza to "Pizza",
            FoodBuzzIcons.Bengali to "Bengali",
            FoodBuzzIcons.Chicken to "Chicken",
            FoodBuzzIcons.Beef to "Beef",
            FoodBuzzIcons.Fish to "Fish",
            FoodBuzzIcons.Dessert to "Desserts",
            FoodBuzzIcons.Drinks to "Drinks",
            FoodBuzzIcons.Snacks to "Snacks",
            FoodBuzzIcons.Healthy to "Healthy",
            FoodBuzzIcons.GroceryCat to "Grocery",
            FoodBuzzIcons.Haleem to "Haleem",
            FoodBuzzIcons.Tea to "Tea & Coffee",
            FoodBuzzIcons.More to "More",
        ),
        "Workspace roles" to listOf(
            FoodBuzzIcons.Customers to "Customer",
            FoodBuzzIcons.Store to "Restaurant",
            FoodBuzzIcons.Scooter to "Rider",
            FoodBuzzIcons.Shield to "Admin",
        ),
        "Forms" to listOf(
            FoodBuzzIcons.Email to "Email",
            FoodBuzzIcons.Phone to "Phone",
            FoodBuzzIcons.Lock to "Password",
            FoodBuzzIcons.Eye to "Show password",
            FoodBuzzIcons.EyeOff to "Hide password",
            FoodBuzzIcons.Calendar to "Calendar",
            FoodBuzzIcons.Camera to "Camera",
            FoodBuzzIcons.ImageIcon to "Image upload",
            FoodBuzzIcons.Edit to "Edit",
            FoodBuzzIcons.Trash to "Delete",
            FoodBuzzIcons.Plus to "Add",
            FoodBuzzIcons.Minus to "Remove",
            FoodBuzzIcons.Check to "Check",
            FoodBuzzIcons.Close to "Close",
            FoodBuzzIcons.Info to "Information",
            FoodBuzzIcons.Help to "Help",
        ),
        "Order & delivery status" to listOf(
            FoodBuzzIcons.Clock to "Pending",
            FoodBuzzIcons.Check to "Confirmed",
            FoodBuzzIcons.Flame to "Preparing",
            FoodBuzzIcons.Bag to "Ready",
            FoodBuzzIcons.Scooter to "Rider assigned",
            FoodBuzzIcons.Truck to "On the way",
            FoodBuzzIcons.Package to "Delivered",
            FoodBuzzIcons.Blocked to "Cancelled",
            FoodBuzzIcons.Refund to "Refund",
            FoodBuzzIcons.Cash to "Cash on delivery",
            FoodBuzzIcons.Paid to "Paid",
        ),
        "Payments & wallet" to listOf(
            FoodBuzzIcons.Wallet to "Wallet",
            FoodBuzzIcons.Card to "Credit card",
            FoodBuzzIcons.Cash to "Cash",
            FoodBuzzIcons.Ticket to "Coupon",
            FoodBuzzIcons.Percent to "Discount",
            FoodBuzzIcons.Paid to "Payment successful",
            FoodBuzzIcons.Failed to "Payment failed",
        ),
        "Utilities" to listOf(
            FoodBuzzIcons.Filter to "Filter",
            FoodBuzzIcons.Sort to "Sort",
            FoodBuzzIcons.Grid to "Grid",
            FoodBuzzIcons.Share to "Share",
            FoodBuzzIcons.Copy to "Copy",
            FoodBuzzIcons.Refresh to "Refresh",
            FoodBuzzIcons.Pin to "Location",
            FoodBuzzIcons.Star to "Rating",
            FoodBuzzIcons.Globe to "Internet",
            FoodBuzzIcons.ListIcon to "List",
            FoodBuzzIcons.Chat to "Support",
        ),
    )

    Column(modifier = Modifier.fillMaxSize().background(CreamBg)) {
        FoodBuzzAppHeader(title = "Icon Catalog", onBack = onClose, onBellClick = null, onAvatarClick = null)
        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            item {
                Text(
                    "One family: burgundy outline, 3.2dp round strokes, white when active.",
                    fontSize = 13.sp,
                    color = Color(0xFF756B78),
                )
            }
            items(sections, key = { it.first }) { (title, icons) ->
                Column {
                    Text(title, fontSize = 16.sp, fontWeight = FontWeight.ExtraBold, color = Color(0xFF390014))
                    Spacer(Modifier.height(10.dp))
                    icons.chunked(4).forEach { row ->
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                            row.forEach { (res, name) ->
                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    modifier = Modifier.weight(1f),
                                ) {
                                    Box(
                                        modifier = Modifier.size(62.dp).clip(RoundedCornerShape(18.dp)).background(Color.White)
                                            .border(1.dp, Color(0xFFF0E2D6), RoundedCornerShape(18.dp)),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        FoodBuzzIcon(res, contentDescription = name, tint = Maroon, size = 34.dp)
                                    }
                                    Spacer(Modifier.height(4.dp))
                                    Text(
                                        name,
                                        fontSize = 10.5.sp,
                                        color = Color(0xFF4A4450),
                                        textAlign = TextAlign.Center,
                                        maxLines = 2,
                                        lineHeight = 13.sp,
                                    )
                                }
                            }
                            repeat(4 - row.size) { Spacer(Modifier.weight(1f)) }
                        }
                        Spacer(Modifier.height(12.dp))
                    }
                }
            }
            item {
                Column {
                    Text("Active state (white on burgundy)", fontSize = 16.sp, fontWeight = FontWeight.ExtraBold, color = Color(0xFF390014))
                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                        listOf(FoodBuzzIcons.Food, FoodBuzzIcons.Grocery, FoodBuzzIcons.Search, FoodBuzzIcons.Carts, FoodBuzzIcons.Account)
                            .forEachIndexed { idx, res ->
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .clip(RoundedCornerShape(999.dp))
                                        .background(if (idx == 2) Maroon else Color.White)
                                        .border(1.dp, Color(0xFFF0E2D6), RoundedCornerShape(999.dp))
                                        .padding(vertical = 12.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    FoodBuzzIcon(res, tint = Maroon, active = idx == 2, size = 26.dp)
                                }
                            }
                    }
                    Spacer(Modifier.height(6.dp))
                    Box(
                        modifier = Modifier.clip(CircleShape).background(Color(0xFFFDECEC))
                            .border(1.dp, Color(0xFFF6E8DC), CircleShape)
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            FoodBuzzIcon(FoodBuzzIcons.Bell, tint = BrandOrange, size = 15.dp)
                            Spacer(Modifier.width(6.dp))
                            Text("Badge 1", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Color(0xFFB4232E))
                        }
                    }
                }
            }
            item { Spacer(Modifier.height(12.dp)) }
        }
    }
}

package com.foodbuzz.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.foodbuzz.R
import com.foodbuzz.data.AdminStats
import com.foodbuzz.data.Order

/** Orders needing admin eyes: unassigned dispatchable orders waiting 10+ minutes, or unaccepted after 10 minutes. */
internal fun isAdminAttentionOrder(order: Order, now: Long = System.currentTimeMillis()): Boolean {
    val age = now - order.placedAt
    if (age <= 600_000) return false
    return (order.status == "placed") ||
        (order.deliveryType == "platform" && order.riderId == null &&
            order.status in listOf("accepted", "preparing", "ready"))
}

@Composable
internal fun AdminOverviewContent(
    stats: AdminStats?,
    orders: List<Order>,
    fundingPending: Int?,
    onOpenOrders: (String) -> Unit,
    onOpenPayments: (Int) -> Unit,
    onOpenRiders: () -> Unit,
) {
    Column {
        Text(stringResource(R.string.dashboard), fontSize = 21.sp, fontWeight = FontWeight.ExtraBold, color = BuzzInk)
        Text(formatTime(System.currentTimeMillis()), fontSize = 12.5.sp, color = BuzzSecondary)
        Spacer(Modifier.height(12.dp))
        stats?.let { s ->
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                StatTile(modifier = Modifier.weight(1f), iconRes = FoodBuzzIcons.Carts, value = "${s.ordersToday}", label = stringResource(R.string.orders_today), background = Buzz.rose, iconBackground = Color(0xFFF8CDD2))
                StatTile(modifier = Modifier.weight(1f), iconRes = FoodBuzzIcons.Wallet, value = "${s.pendingClaims + (fundingPending ?: 0)}", label = tr(R.string.msg_admin_pending_payments, "Pending payments"), background = Color(0xFFE8F1FD), iconBackground = Color(0xFFC7DFFB))
            }
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                StatTile(modifier = Modifier.weight(1f), iconRes = FoodBuzzIcons.Bag, value = "${s.activeOrders}", label = stringResource(R.string.active_orders), background = Color(0xFFE3F7EC), iconBackground = Color(0xFFBDEBCB))
                StatTile(modifier = Modifier.weight(1f), iconRes = FoodBuzzIcons.Scooter, value = "${s.ridersOnline}", label = stringResource(R.string.online_riders), background = Color(0xFFF0E9FD), iconBackground = Color(0xFFDDD0FA))
            }
            Spacer(Modifier.height(12.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(20.dp))
                    .background(MaroonGradient)
                    .padding(16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                FoodBuzzIcon(FoodBuzzIcons.Cash, tint = BrandGold, size = 32.dp)
                Spacer(Modifier.width(12.dp))
                Box(modifier = Modifier.width(1.dp).height(38.dp).background(Color.White.copy(alpha = 0.25f)))
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(stringResource(R.string.revenue), fontSize = 12.sp, color = Color.White.copy(alpha = 0.75f))
                    Text(formatTaka(s.paidRevenuePoisha), fontSize = 19.sp, fontWeight = FontWeight.ExtraBold, color = Color.White)
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(stringResource(R.string.cod_due), fontSize = 12.sp, color = Color.White.copy(alpha = 0.75f))
                    Text(formatTaka(s.codDuePoisha), fontSize = 19.sp, fontWeight = FontWeight.ExtraBold, color = Color.White)
                }
                FoodBuzzIcon(FoodBuzzIcons.Food, tint = Color.White.copy(alpha = 0.3f), size = 30.dp)
            }
        }

        val now = System.currentTimeMillis()
        val unassignedOld = orders.count {
            it.deliveryType == "platform" && it.riderId == null &&
                it.status in listOf("accepted", "preparing", "ready") && now - it.placedAt > 600_000
        }
        val overduePlaced = orders.count { it.status == "placed" && now - it.placedAt > 600_000 }
        val pendingClaims = stats?.pendingClaims ?: 0
        val attentionRows = mutableListOf<Triple<Int, String, () -> Unit>>()
        if (unassignedOld > 0) {
            attentionRows += Triple(
                unassignedOld,
                tr(R.string.msg_admin_unassigned_orders, "Unassigned orders"),
            ) { onOpenOrders("attention") }
        }
        if ((fundingPending ?: 0) > 0) {
            attentionRows += Triple(
                fundingPending ?: 0,
                tr(R.string.msg_admin_funding_requests_waiting, "Funding requests awaiting verification"),
            ) { onOpenPayments(0) }
        }
        if (pendingClaims > 0) {
            attentionRows += Triple(
                pendingClaims,
                tr(R.string.msg_admin_claims_waiting, "Payment claims awaiting verification"),
            ) { onOpenPayments(1) }
        }
        if (overduePlaced > 0) {
            attentionRows += Triple(
                overduePlaced,
                tr(R.string.msg_admin_restaurant_overdue, "Restaurant response overdue"),
            ) { onOpenOrders("attention") }
        }

        Spacer(Modifier.height(16.dp))
        SectionHeading(FoodBuzzIcons.Bell, tr(R.string.msg_admin_needs_attention, "Needs attention"))
        Spacer(Modifier.height(8.dp))
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(containerColor = Color.White),
            elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
        ) {
            Column {
                if (attentionRows.isEmpty()) {
                    Row(
                        Modifier.fillMaxWidth().padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            Modifier.size(42.dp).clip(RoundedCornerShape(13.dp)).background(Color(0xFFE3F3E8)),
                            contentAlignment = Alignment.Center,
                        ) {
                            FoodBuzzIcon(FoodBuzzIcons.Check, tint = Buzz.success, size = 21.dp)
                        }
                        Spacer(Modifier.width(12.dp))
                        Text(
                            tr(R.string.msg_admin_all_caught_up, "All caught up"),
                            fontSize = 14.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = BuzzInk,
                        )
                    }
                }
                attentionRows.forEachIndexed { index, (_, label, action) ->
                    if (index > 0) HorizontalDivider(color = Buzz.outline, modifier = Modifier.padding(horizontal = 16.dp))
                    Row(
                        Modifier.fillMaxWidth().clickable(onClick = action).padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            Modifier.size(42.dp).clip(RoundedCornerShape(13.dp)).background(Buzz.warm),
                            contentAlignment = Alignment.Center,
                        ) {
                            FoodBuzzIcon(FoodBuzzIcons.Bell, tint = Maroon, size = 21.dp)
                        }
                        Spacer(Modifier.width(12.dp))
                        Text(label, fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold, color = BuzzInk, modifier = Modifier.weight(1f))
                        Box(
                            Modifier.clip(RoundedCornerShape(999.dp)).background(Maroon)
                                .padding(horizontal = 9.dp, vertical = 3.dp),
                        ) {
                            Text(
                                "${attentionRows[index].first}",
                                color = Color.White,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.ExtraBold,
                            )
                        }
                    }
                }
            }
        }

        val live = orders.filter { it.status !in listOf("delivered", "cancelled", "rejected") }.take(3)
        if (live.isNotEmpty()) {
            Spacer(Modifier.height(16.dp))
            SectionHeading(FoodBuzzIcons.Clock, tr(R.string.msg_admin_live_now, "Live now"))
            Spacer(Modifier.height(8.dp))
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = Color.White),
                elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
            ) {
                Column {
                    live.forEachIndexed { index, order ->
                        if (index > 0) HorizontalDivider(color = Buzz.outline, modifier = Modifier.padding(horizontal = 16.dp))
                        Row(
                            Modifier.fillMaxWidth().clickable { onOpenOrders("all") }.padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(order.orderCode, fontSize = 14.5.sp, fontWeight = FontWeight.Bold, color = BuzzInk)
                                Text(
                                    "${order.restaurantName} • ${order.riderName ?: tr(R.string.msg_unassigned, "Unassigned")}",
                                    fontSize = 12.5.sp,
                                    color = BuzzSecondary,
                                )
                            }
                            OrderBadge(order.status)
                            Spacer(Modifier.width(10.dp))
                            Text(formatTaka(order.totalPoisha), fontSize = 14.sp, fontWeight = FontWeight.ExtraBold, color = BuzzInk)
                        }
                    }
                }
            }
        }

        if (orders.isNotEmpty()) {
            Spacer(Modifier.height(16.dp))
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = Color.White),
                elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    SectionHeading(FoodBuzzIcons.Chart, stringResource(R.string.by_status))
                    Spacer(Modifier.height(10.dp))
                    for ((status, group) in orders.groupBy { it.status }.entries.sortedByDescending { it.value.size }) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 3.dp)
                                .clip(RoundedCornerShape(999.dp))
                                .background(Buzz.rose)
                                .padding(horizontal = 14.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(Modifier.weight(1f)) { OrderBadge(status) }
                            Box(
                                modifier = Modifier.clip(RoundedCornerShape(999.dp)).background(Color(0xFFF8CDD2)).padding(horizontal = 10.dp, vertical = 2.dp),
                            ) {
                                Text("${group.size}", fontWeight = FontWeight.Bold, fontSize = 13.sp, color = Buzz.error)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun AdminManageList(onOpen: (AdminTab) -> Unit) {
    val entries = listOf(
        AdminTab.Support to FoodBuzzIcons.Help,
        AdminTab.Routing to FoodBuzzIcons.Target,
        AdminTab.Intervention to FoodBuzzIcons.Shield,
        AdminTab.Banners to FoodBuzzIcons.ImageIcon,
        AdminTab.Coupons to FoodBuzzIcons.Ticket,
        AdminTab.Merchandising to FoodBuzzIcons.Bag,
        AdminTab.Categories to FoodBuzzIcons.Grid,
        AdminTab.Reviews to FoodBuzzIcons.Star,
        AdminTab.Announcement to FoodBuzzIcons.Globe,
    )
    Column {
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(containerColor = Color.White),
            elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
        ) {
            Column {
                entries.forEachIndexed { index, (tab, icon) ->
                    if (index > 0) HorizontalDivider(color = Buzz.outline, modifier = Modifier.padding(horizontal = 16.dp))
                    Row(
                        Modifier.fillMaxWidth().clickable { onOpen(tab) }.padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            Modifier.size(42.dp).clip(RoundedCornerShape(13.dp)).background(Color(0xFFFBF3EC)),
                            contentAlignment = Alignment.Center,
                        ) {
                            FoodBuzzIcon(icon, tint = Maroon, size = 21.dp)
                        }
                        Spacer(Modifier.width(12.dp))
                        Text(tab.displayName(), fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = BuzzInk, modifier = Modifier.weight(1f))
                        Text("›", fontSize = 22.sp, fontWeight = FontWeight.Bold, color = BuzzSecondary)
                    }
                }
            }
        }
    }
}

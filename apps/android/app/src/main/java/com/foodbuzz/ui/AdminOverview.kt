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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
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
            ReportingStart(s.launchAt)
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
                modifier = Modifier.fillMaxWidth().border(1.dp, Buzz.outline, RoundedCornerShape(20.dp)),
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
                modifier = Modifier.fillMaxWidth().border(1.dp, Buzz.outline, RoundedCornerShape(20.dp)),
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
        AdminTab.Reports to FoodBuzzIcons.Chart,
        AdminTab.BusinessFinance to FoodBuzzIcons.Store,
        AdminTab.RiderFinance to FoodBuzzIcons.Scooter,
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
                        Column(Modifier.weight(1f)) {
                            Text(tab.displayName(), fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = BuzzInk)
                            val hint = when (tab) {
                                AdminTab.BusinessFinance -> R.string.finance_business_hint
                                AdminTab.RiderFinance -> R.string.finance_rider_hint
                                else -> null
                            }
                            if (hint != null) Text(stringResource(hint), fontSize = 12.sp, color = BuzzSecondary)
                        }
                        Text("›", fontSize = 22.sp, fontWeight = FontWeight.Bold, color = BuzzSecondary)
                    }
                }
            }
        }
    }
}

/** Admin growth reports: revenue quality, funnel, business/rider/customer
 *  boards, promo ROI, membership, demand and liabilities for a period. */
@Composable
private fun GrowthSection(
    title: String, icon: Int, tint: Color, initiallyOpen: Boolean = false,
    content: @Composable () -> Unit,
) {
    var open by rememberSaveable { mutableStateOf(initiallyOpen) }
    val state = stringResource(if (open) R.string.growth_expanded else R.string.growth_collapsed)
    Row(
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
            .background(tint.copy(alpha = 0.09f))
            .semantics { heading(); stateDescription = state }
            .clickable(role = Role.Button) { open = !open }
            .padding(horizontal = 16.dp, vertical = 15.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        FoodBuzzIcon(icon, tint = tint, size = 22.dp)
        Text(title, modifier = Modifier.weight(1f), color = tint, fontSize = 16.sp, fontWeight = FontWeight.Bold)
        Text(if (open) "−" else "+", color = tint, fontSize = 21.sp, fontWeight = FontWeight.Bold)
    }
    if (open) content()
}

@Composable
internal fun AdminGrowthContent(
    growth: com.foodbuzz.data.AdminGrowth?,
    selectedDays: Int,
    onRangeChange: (Int) -> Unit,
    onOpenBusinesses: () -> Unit,
    onOpenRiders: () -> Unit,
    onOpenCustomers: () -> Unit,
    onOpenCoupons: () -> Unit,
) {
    val ranges = listOf(
        1 to tr(R.string.msg_today, "Today"),
        7 to tr(R.string.msg_7_days, "7 Days"),
        30 to tr(R.string.msg_30_days, "30 Days"),
        90 to tr(R.string.msg_90_days, "90 Days"),
    )
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(stringResource(R.string.msg_growth_reports), fontSize = 21.sp, fontWeight = FontWeight.ExtraBold, color = BuzzInk)
        Row(horizontalArrangement = Arrangement.spacedBy(Buzz.gap), modifier = Modifier.fillMaxWidth()) {
            ranges.forEach { (days, label) ->
                val selected = selectedDays == days
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .border(1.dp, if (selected) Maroon else Buzz.outline, Buzz.pill)
                        .clip(Buzz.pill)
                        .background(if (selected) Maroon else Color.White)
                        .clickable { onRangeChange(days) }
                        .padding(vertical = 9.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(label, fontSize = 12.5.sp, fontWeight = FontWeight.Bold, color = if (selected) Color.White else Color(0xFF4A4450))
                }
            }
        }
        val g = growth
        if (g == null) {
            Text(tr(R.string.msg_loading_growth_reports, "Loading growth reports…"), color = BuzzSecondary, fontSize = 13.sp)
            return@Column
        }
        ReportingStart(g.launchAt)
        val rev = g.revenue
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
            StatTile(
                modifier = Modifier.weight(1f), iconRes = FoodBuzzIcons.Cash,
                value = formatTaka(rev.gmvPoisha), label = tr(R.string.msg_gmv, "GMV (delivered)"),
                background = Buzz.rose, iconBackground = Color(0xFFF8CDD2),
            )
            StatTile(
                modifier = Modifier.weight(1f), iconRes = FoodBuzzIcons.Coins, iconTint = Color(0xFFD97706),
                value = formatTaka(rev.commissionPoisha), label = stringResource(R.string.msg_commission),
                background = Color(0xFFFFFBEB), iconBackground = Color(0xFFFDE8B0),
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
            StatTile(
                modifier = Modifier.weight(1f), iconRes = FoodBuzzIcons.Wallet,
                value = formatTaka(rev.partnerEarningsPoisha), label = tr(R.string.msg_partner_earnings, "Partner earnings"),
                background = Color(0xFFE3F7EC), iconBackground = Color(0xFFBDEBCB),
            )
            StatTile(
                modifier = Modifier.weight(1f), iconRes = FoodBuzzIcons.Percent, iconTint = Color(0xFF92400E),
                value = "${formatQty(rev.takeRatePercent)}%",
                label = tr(R.string.msg_take_rate, "Take rate"),
                background = Buzz.warm, iconBackground = Color(0xFFFCE3AC),
            )
        }
        deltaLabel(rev.gmvPoisha, rev.previousGmvPoisha)?.let { delta ->
            Text("${tr(R.string.msg_gmv, "GMV")} $delta ${tr(R.string.msg_vs_previous_period, "vs previous period")}", fontSize = 12.sp, color = BuzzSecondary)
        }

        @Composable
        fun growthCard(
            title: String,
            iconRes: Int = FoodBuzzIcons.Chart, accentBg: Color = Buzz.warm, accentTint: Color = Maroon,
            rows: List<Pair<String, String>>, onOpen: (() -> Unit)? = null,
        ) {
            Card(
                modifier = Modifier.fillMaxWidth().border(1.dp, Buzz.outline, RoundedCornerShape(20.dp)),
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = Color.White),
                elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier.size(34.dp).clip(RoundedCornerShape(10.dp)).background(accentBg),
                            contentAlignment = Alignment.Center,
                        ) { FoodBuzzIcon(iconRes, tint = accentTint, size = 19.dp) }
                        Spacer(Modifier.width(10.dp))
                        Text(title, fontSize = 16.sp, fontWeight = FontWeight.ExtraBold, color = BuzzInk, modifier = Modifier.weight(1f))
                        if (onOpen != null) {
                            Text(
                                "\u203a", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = BuzzSecondary,
                                modifier = Modifier.clickable { onOpen() }.padding(horizontal = 6.dp),
                            )
                        }
                    }
                    rows.forEachIndexed { idx, (label, value) ->
                        if (idx > 0) Box(Modifier.fillMaxWidth().height(1.dp).background(Color(0xFFF6EDE3)))
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(label, fontSize = 13.sp, color = BuzzSecondary, modifier = Modifier.weight(1f))
                            Text(value, fontSize = 13.sp, fontWeight = FontWeight.Bold, color = BuzzInk)
                        }
                    }
                }
            }
        }

        @Composable
        fun funnelCard(title: String, rows: List<Triple<String, String, Float?>>) {
            Card(
                modifier = Modifier.fillMaxWidth().border(1.dp, Buzz.outline, RoundedCornerShape(20.dp)),
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = Color.White),
                elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier.size(34.dp).clip(RoundedCornerShape(10.dp)).background(Buzz.rose),
                            contentAlignment = Alignment.Center,
                        ) { FoodBuzzIcon(FoodBuzzIcons.Chart, tint = Maroon, size = 19.dp) }
                        Spacer(Modifier.width(10.dp))
                        Text(title, fontSize = 16.sp, fontWeight = FontWeight.ExtraBold, color = BuzzInk)
                    }
                    rows.forEach { (label, value, frac) ->
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text(label, fontSize = 13.sp, color = BuzzSecondary, modifier = Modifier.weight(1f))
                                Text(value, fontSize = 13.sp, fontWeight = FontWeight.Bold, color = BuzzInk)
                            }
                            if (frac != null) {
                                Box(
                                    modifier = Modifier.fillMaxWidth().height(6.dp).clip(Buzz.pill)
                                        .background(Color(0xFFF3E8DD)),
                                ) {
                                    Box(
                                        modifier = Modifier.fillMaxWidth(frac.coerceIn(0f, 1f)).height(6.dp)
                                            .clip(Buzz.pill).background(Maroon),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        GrowthSection(stringResource(R.string.growth_revenue), FoodBuzzIcons.Coins, Color(0xFF854B08), initiallyOpen = true) {
            growthCard(
                stringResource(R.string.msg_revenue_quality),
                FoodBuzzIcons.Coins, Color(0xFFFFF1DE), Color(0xFFD97706),
                listOf(
                    tr(R.string.msg_subtotal, "Subtotal") to formatTaka(rev.subtotalPoisha),
                    stringResource(R.string.msg_discounts_given) to formatTaka(rev.discountsPoisha),
                    tr(R.string.msg_delivery_fees_collected, "Delivery fees") to formatTaka(rev.deliveryFeesPoisha),
                    tr(R.string.msg_paid_revenue_collected, "Paid revenue collected") to formatTaka(rev.paidRevenuePoisha),
                    stringResource(R.string.delivered_orders) to "${rev.deliveredOrders}",
                ),
            )
        }
        GrowthSection(stringResource(R.string.growth_orders), FoodBuzzIcons.Chart, Maroon) {
            val f = g.funnel
            fun share(count: Int, base: Int) = if (base > 0) count.toFloat() / base else null
            g.guestFunnel?.let { guest ->
                funnelCard(stringResource(R.string.guest_journey), listOf(
                    R.string.guest_visits to guest.visits,
                    R.string.guest_cart to guest.carts,
                    R.string.guest_started to guest.starts,
                    R.string.guest_signed_in to guest.signedIn,
                    R.string.msg_total_orders_placed to guest.placed,
                    R.string.delivered_orders to guest.delivered,
                ).map { (label, count) -> Triple(stringResource(label), "$count", share(count, guest.visits)) })
            }
            funnelCard(stringResource(R.string.growth_browsing), listOf(
                Triple(stringResource(R.string.browse_days), "${f.browseDays}", share(f.browseDays, f.browseDays)),
                Triple(stringResource(R.string.cart_days), "${f.cartsCreated}", share(f.cartsCreated, f.browseDays)),
                Triple(stringResource(R.string.browse_cart), f.browseToCartPercent?.let { "${formatQty(it)}%" } ?: "—", null),
                Triple(stringResource(R.string.msg_cart_to_order), f.cartToOrderPercent?.let { "${formatQty(it)}%" } ?: "—", null),
            ))
            funnelCard(stringResource(R.string.growth_order_status), listOf(
                Triple(stringResource(R.string.msg_total_orders_placed), "${f.placed}", share(f.placed, f.placed)),
                Triple(stringResource(R.string.delivered_orders), "${f.delivered}", share(f.delivered, f.placed)),
                Triple(stringResource(R.string.msg_rejected), "${f.rejected}", share(f.rejected, f.placed)),
                Triple(stringResource(R.string.msg_cancelled), "${f.cancelled}", share(f.cancelled, f.placed)),
                Triple(stringResource(R.string.growth_delivery_rate), f.deliveredPercent?.let { "${formatQty(it)}%" } ?: "—", null),
            ))
            if (g.funnel.reasons.isNotEmpty()) {
                growthCard(stringResource(R.string.cod_reasons), FoodBuzzIcons.Blocked, Buzz.rose, Buzz.error, g.funnel.reasons.map { (reason, count) ->
                    reasonLabel(reason) to count.toString()
                })
            }
            val demandRows = mutableListOf<Pair<String, String>>()
            g.demandPeakHour?.let { demandRows += stringResource(R.string.msg_peak_hour) to "$it:00" }
            g.businessSplit.forEach { s -> demandRows += stringResource(if (s.name == "grocery") R.string.grocery else R.string.restaurant) to "${s.qtySold.toInt()} · ${formatTaka(s.revenuePoisha)}" }
            g.demandZones.take(3).forEach { z -> demandRows += z.name to "${z.qtySold.toInt()} · ${formatTaka(z.revenuePoisha)}" }
            if (demandRows.isNotEmpty()) {
                growthCard(tr(R.string.msg_demand, "Demand"), FoodBuzzIcons.Clock, Color(0xFFE8F4FF), Color(0xFF1D4ED8), demandRows)
            }
        }
        GrowthSection(stringResource(R.string.growth_businesses), FoodBuzzIcons.Store, Color(0xFF116044)) {
            growthCard(stringResource(R.string.growth_activity), FoodBuzzIcons.Store, Color(0xFFE3F7EC), Color(0xFF15803D),
                listOf(
                    stringResource(R.string.msg_businesses_no_orders) to "${g.zeroOrderBusinesses}",
                    stringResource(R.string.msg_inactive_verified_riders) to "${g.inactiveVerifiedRiders}",
                ),
            )
            if (g.businesses.isNotEmpty()) {
                Card(
                    modifier = Modifier.fillMaxWidth().border(1.dp, Buzz.outline, RoundedCornerShape(20.dp)),
                    shape = RoundedCornerShape(20.dp),
                    colors = CardDefaults.cardColors(containerColor = Color.White),
                    elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(modifier = Modifier.size(34.dp).clip(RoundedCornerShape(10.dp)).background(Color(0xFFE3F7EC)), contentAlignment = Alignment.Center) {
                                FoodBuzzIcon(FoodBuzzIcons.Store, tint = Color(0xFF15803D), size = 19.dp)
                            }
                            Spacer(Modifier.width(10.dp))
                            Text(stringResource(R.string.msg_top_businesses), fontSize = 16.sp, fontWeight = FontWeight.ExtraBold, color = BuzzInk, modifier = Modifier.weight(1f))
                            Text("›", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = BuzzSecondary, modifier = Modifier.clickable { onOpenBusinesses() }.padding(horizontal = 6.dp))
                        }
                        g.businesses.forEach { b ->
                            Column {
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                    Text(b.name, fontSize = 14.sp, fontWeight = FontWeight.Bold, color = BuzzInk, modifier = Modifier.weight(1f))
                                    Text(formatTaka(b.salesPoisha), fontSize = 14.sp, fontWeight = FontWeight.Bold, color = Maroon)
                                }
                                Text(
                                    "${b.orders} ${tr(R.string.msg_orders, "orders")} · ${tr(R.string.msg_commission, "Commission")} ${formatTaka(b.commissionPoisha)} · ${tr(R.string.msg_earnings, "Earnings")} ${formatTaka(b.earningsPoisha)}",
                                    fontSize = 12.sp, color = BuzzSecondary,
                                )
                                Text(
                                    listOfNotNull(
                                        "★ ${formatQty(b.ratingAvg)} (${b.ratingCount})",
                                        deltaLabel(b.salesPoisha, b.previousSalesPoisha)?.let { "GMV $it" },
                                        b.avgPrepMinutes?.let { "${tr(R.string.msg_prep_avg, "Prep avg")} ${formatQty(it)} min" },
                                    ).joinToString(" · "),
                                    fontSize = 12.sp, color = BuzzSecondary,
                                )
                            }
                        }
                    }
                }
            }

            if (g.riders.isNotEmpty()) {
                Card(
                    modifier = Modifier.fillMaxWidth().border(1.dp, Buzz.outline, RoundedCornerShape(20.dp)),
                    shape = RoundedCornerShape(20.dp),
                    colors = CardDefaults.cardColors(containerColor = Color.White),
                    elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(modifier = Modifier.size(34.dp).clip(RoundedCornerShape(10.dp)).background(Color(0xFFE8F4FF)), contentAlignment = Alignment.Center) {
                                FoodBuzzIcon(FoodBuzzIcons.Scooter, tint = Color(0xFF1D4ED8), size = 19.dp)
                            }
                            Spacer(Modifier.width(10.dp))
                            Text(stringResource(R.string.msg_top_riders), fontSize = 16.sp, fontWeight = FontWeight.ExtraBold, color = BuzzInk, modifier = Modifier.weight(1f))
                            Text("›", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = BuzzSecondary, modifier = Modifier.clickable { onOpenRiders() }.padding(horizontal = 6.dp))
                        }
                        g.riders.forEach { r ->
                            Column {
                                r.onlineMinutes?.let { OnlineDuration(it) }
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                    Text(r.name ?: r.id, fontSize = 14.sp, fontWeight = FontWeight.Bold, color = BuzzInk, modifier = Modifier.weight(1f))
                                    Text(formatTaka(r.feesPoisha), fontSize = 14.sp, fontWeight = FontWeight.Bold, color = Maroon)
                                }
                                Text(
                                    "${r.deliveries} ${stringResource(R.string.delivered_orders)} · COD ${formatTaka(r.codPoisha)} (${r.codOrders})" +
                                        (r.acceptanceRate?.let { " · ${tr(R.string.msg_acceptance_rate, "Acceptance")} ${formatQty(it)}%" } ?: ""),
                                    fontSize = 12.sp, color = BuzzSecondary,
                                )
                            }
                        }
                    }
                }
            }
        }
        GrowthSection(stringResource(R.string.growth_customers), FoodBuzzIcons.Tag, Color(0xFF603AA0)) {
            growthCard(
                stringResource(R.string.msg_top_customers),
                FoodBuzzIcons.Person, Color(0xFFE3F7EC), Color(0xFF15803D),
                listOf(
                    stringResource(R.string.msg_new_customers) to "${g.newCustomers}",
                    stringResource(R.string.msg_repeat_customers) to "${g.repeatCustomers}",
                ) + g.topCustomers.take(5).map { c ->
                    (c.name ?: c.email ?: c.id) to "${c.orders} · ${formatTaka(c.salesPoisha)}"
                },
                onOpen = onOpenCustomers,
            )

            if (g.promos.isNotEmpty()) {
                growthCard(
                    tr(R.string.msg_coupons, "Coupons"),
                    FoodBuzzIcons.Tag, Color(0xFFEFEBFF), Color(0xFF6D28D9),
                    g.promos.take(5).map { p ->
                        "${p.code} (${p.type})" to "${p.redemptions} · −${formatTaka(p.discountGivenPoisha)} → ${formatTaka(p.revenuePoisha)}"
                    },
                    onOpen = onOpenCoupons,
                )
            }
        }
        GrowthSection(stringResource(R.string.growth_membership), FoodBuzzIcons.Crown, Color(0xFF214D8C)) {
            growthCard(
                stringResource(R.string.msg_membership_overview),
                FoodBuzzIcons.Crown, Color(0xFFFFF3D9), Color(0xFFB45309),
                listOf(
                    stringResource(R.string.msg_active_members) to "${g.membershipActiveNow}",
                    stringResource(R.string.msg_new_members) to "${g.membershipNewInPeriod}",
                    stringResource(R.string.msg_benefit_cost) to formatTaka(g.membershipBenefitCostPoisha),
                    stringResource(R.string.msg_member_orders) to "${g.memberOrdersInPeriod}",
                    g.memberAvgOrderPoisha?.let { stringResource(R.string.msg_avg_order_value) to formatTaka(it) }
                        ?: (stringResource(R.string.msg_avg_order_value) to "—"),
                ),
            )

            growthCard(
                stringResource(R.string.msg_liabilities),
                FoodBuzzIcons.Shield, Color(0xFFFFE9E4), Buzz.error,
                listOf(
                    stringResource(R.string.msg_wallet_outstanding) to formatTaka(g.walletOutstandingPoisha),
                    stringResource(R.string.msg_points_outstanding) to "${g.pointsOutstanding} (${formatTaka(g.pointsValuePoisha)})",
                    stringResource(R.string.msg_refund_due) to "${g.refundDueCount} · ${formatTaka(g.refundDuePoisha)}",
                    stringResource(R.string.msg_claims_over_24h) to "${g.pendingClaimsOver24h}",
                ),
            )
        }
    }
}

package com.foodbuzz.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.ui.graphics.Path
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.foodbuzz.R

/** Deep maroon palette from the FoodBuzz cloche artwork (workspace screens).
 * Spec: burgundy #780020, deep burgundy #390014, orange #FF7100, gold #FFB629. */
val BrandGold = Color(0xFFFFB629)
val BrandOrangeSolid = Color(0xFFFF7100)
val MaroonDark = Color(0xFF4A0619)
val Maroon = Color(0xFF780020)
val MaroonGradient = Brush.horizontalGradient(listOf(Color(0xFF780020), Color(0xFF390014)))
val CreamBg = Color(0xFFFFF9F2)
val BrandOrangeHi = Color(0xFFFFB629)

/** White account strip overlapping the maroon header (avatar, email, action pill). */
@Composable
fun AccountHeaderCard(
    email: String,
    roleLabel: String,
    avatarIconRes: Int,
    avatarBackground: Color = Maroon,
    trailing: @Composable () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(bottomStart = 22.dp, bottomEnd = 22.dp))
            .background(Color.White)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier.size(46.dp).clip(CircleShape).background(avatarBackground),
            contentAlignment = Alignment.Center,
        ) {
            FoodBuzzIcon(avatarIconRes, tint = Color.White, size = 24.dp)
        }
        Spacer(Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(email, fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(roleLabel, fontSize = 12.5.sp, color = Color(0xFF756B78))
        }
        trailing()
    }
}

/** Light-pink "Switch Workspace" pill used on partner/rider headers. */
@Composable
fun SwitchWorkspacePill(onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(Color(0xFFFBE7E8))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FoodBuzzIcon(FoodBuzzIcons.Refresh, tint = Color(0xFFB4232E), size = 15.dp)
        Spacer(Modifier.width(5.dp))
        Text("Switch Workspace", fontSize = 12.5.sp, fontWeight = FontWeight.Bold, color = Color(0xFFB4232E))
        Spacer(Modifier.width(3.dp))
        Text("⌄", fontSize = 13.sp, color = Color(0xFFB4232E))
    }
}

/** Red-outline Logout pill used on the admin header. */
@Composable
fun LogoutPill(onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(Color.White)
            .border(1.dp, Color(0xFFF3C1C6), RoundedCornerShape(999.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FoodBuzzIcon(FoodBuzzIcons.Logout, tint = Color(0xFFDC2626), size = 15.dp)
        Spacer(Modifier.width(5.dp))
        Text("Logout", fontSize = 12.5.sp, fontWeight = FontWeight.Bold, color = Color(0xFFDC2626))
    }
}

data class BottomNavItem(val iconRes: Int, val label: String)

/** Maroon bottom navigation bar (workspace screens). */
@Composable
fun WorkspaceBottomNav(items: List<BottomNavItem>, selected: Int, onSelect: (Int) -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp))
            .background(MaroonGradient)
            .navigationBarsPadding()
            .padding(horizontal = 8.dp, vertical = 10.dp),
    ) {
        Row(modifier = Modifier.fillMaxWidth()) {
            items.forEachIndexed { index, item ->
                val isSelected = index == selected
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .clickable { onSelect(index) }
                        .padding(vertical = 2.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    FoodBuzzIcon(item.iconRes, tint = if (isSelected) BrandOrangeHi else Color.White.copy(alpha = 0.75f), size = 23.dp)
                    Spacer(Modifier.height(2.dp))
                    Text(
                        item.label,
                        fontSize = 11.sp,
                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                        color = if (isSelected) BrandOrangeHi else Color.White.copy(alpha = 0.75f),
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

/** Tinted stat tile: icon in a tinted circle + big number + label. */
@Composable
fun StatTile(
    modifier: Modifier = Modifier,
    iconRes: Int,
    value: String,
    label: String,
    background: Color,
    iconBackground: Color,
    iconTint: Color = Maroon,
) {
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(18.dp))
            .background(background)
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier.size(42.dp).clip(CircleShape).background(iconBackground),
            contentAlignment = Alignment.Center,
        ) {
            FoodBuzzIcon(iconRes, tint = iconTint, size = 21.dp)
        }
        Spacer(Modifier.width(9.dp))
        Column {
            Text(value, fontSize = 19.sp, fontWeight = FontWeight.ExtraBold, color = Color(0xFF24132F), maxLines = 1)
            Text(label, fontSize = 11.5.sp, color = Color(0xFF756B78), lineHeight = 14.sp)
        }
    }
}

/** Maroon-selected segmented pill row (Active / History style tabs). */
@Composable
fun SegmentedPills(labels: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
        labels.forEachIndexed { index, label ->
            val isSelected = index == selected
            Box(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(999.dp))
                    .background(if (isSelected) Maroon else Color.White)
                    .border(1.dp, if (isSelected) Maroon else Color(0xFFF0E2D6), RoundedCornerShape(999.dp))
                    .clickable { onSelect(index) }
                    .padding(vertical = 12.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    label,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    color = if (isSelected) Color.White else Color(0xFF4A4450),
                    maxLines = 1,
                )
            }
        }
    }
}

/** Empty state: unified outline icon in a soft tinted circle. */
@Composable
fun EmptyState(iconRes: Int, title: String, subtitle: String) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(vertical = 18.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier.size(132.dp).clip(CircleShape).background(Color(0xFFFBF0DC)),
            contentAlignment = Alignment.Center,
        ) {
            FoodBuzzIcon(iconRes, tint = Maroon, size = 64.dp)
        }
        Spacer(Modifier.height(14.dp))
        Text(title, fontSize = 19.sp, fontWeight = FontWeight.ExtraBold, color = Color(0xFF2D1420))
        Spacer(Modifier.height(5.dp))
        Text(
            subtitle,
            fontSize = 13.5.sp,
            color = Color(0xFF756B78),
            lineHeight = 19.sp,
            modifier = Modifier.padding(horizontal = 24.dp),
        )
    }
}

/** Small section heading with a unified outline icon. */
@Composable
fun SectionHeading(iconRes: Int, title: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        FoodBuzzIcon(iconRes, tint = Maroon, size = 20.dp)
        Spacer(Modifier.width(7.dp))
        Text(title, fontSize = 17.sp, fontWeight = FontWeight.ExtraBold, color = Color(0xFF24132F))
    }
}

/**
 * THE global FoodBuzz header — one reusable component for every screen.
 *
 * Branding row (always identical): official cloche logo, FoodBuzz wordmark
 * (white Food + orange Buzz) with [tagline] beneath, notification bell with
 * unread badge, and profile avatar. Workspace screens pass their subtitle
 * as [tagline] and hide the avatar.
 *
 * Second row (exactly one of): location selector ([locationText], Home),
 * page title ([title] with optional [titleIcon] and optional [onBack]),
 * nothing (workspace headers). [bottomContent] renders extra header content
 * (e.g. the Home/Search search field) inside the burgundy area.
 *
 * The gold wave along the bottom edge is drawn over reserved spacer space,
 * so it never covers content. Status-bar inset padding is provided once by
 * the shell (UnifiedShell / LoginScreen) — this component adds none.
 */
@Composable
fun FoodBuzzAppHeader(
    title: String? = null,
    titleIcon: Int? = null,
    subtitle: String? = null,
    locationText: String? = null,
    tagline: String = "GOOD FOOD, GOOD MOOD",
    showAvatar: Boolean = true,
    onBack: (() -> Unit)? = null,
    onBellClick: (() -> Unit)? = null,
    onAvatarClick: (() -> Unit)? = null,
    bellBadgeCount: Int = 0,
    bottomContent: (@Composable () -> Unit)? = null,
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaroonGradient),
    ) {
        Column {
            // Branding row
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Image(
                    painter = painterResource(R.drawable.logo_cloche),
                    contentDescription = "FoodBuzz logo",
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.height(42.dp).width(62.dp),
                )
                Spacer(Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = androidx.compose.ui.text.buildAnnotatedString {
                            withStyle(
                                androidx.compose.ui.text.SpanStyle(color = Color.White, fontStyle = androidx.compose.ui.text.font.FontStyle.Italic),
                            ) { append("Food") }
                            withStyle(
                                androidx.compose.ui.text.SpanStyle(color = BrandOrange, fontStyle = androidx.compose.ui.text.font.FontStyle.Italic),
                            ) { append("Buzz") }
                        },
                        fontSize = 22.sp,
                        fontWeight = FontWeight.ExtraBold,
                    )
                    Text(
                        tagline,
                        fontSize = 9.5.sp,
                        letterSpacing = 2.sp,
                        color = Color.White.copy(alpha = 0.72f),
                    )
                }
                Box(
                    modifier = Modifier.clickable { onBellClick?.invoke() },
                    contentAlignment = Alignment.TopEnd,
                ) {
                    FoodBuzzIcon(FoodBuzzIcons.Bell, tint = BrandGold, size = 24.dp)
                    if (bellBadgeCount > 0) {
                        Box(
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(BrandOrange)
                                .padding(horizontal = 4.dp, vertical = 1.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                if (bellBadgeCount > 9) "9+" else "$bellBadgeCount",
                                fontSize = 9.sp,
                                fontWeight = FontWeight.ExtraBold,
                                color = Color.White,
                            )
                        }
                    } else {
                        Box(
                            modifier = Modifier
                                .size(10.dp)
                                .clip(CircleShape)
                                .background(BrandOrange),
                        )
                    }
                }
                if (showAvatar) {
                    Spacer(Modifier.width(12.dp))
                    Box(
                        modifier = Modifier
                            .size(42.dp)
                            .clip(CircleShape)
                            .border(1.5.dp, Color.White.copy(alpha = 0.5f), CircleShape)
                            .clickable { onAvatarClick?.invoke() },
                        contentAlignment = Alignment.Center,
                    ) {
                        FoodBuzzIcon(FoodBuzzIcons.Person, tint = Color.White, size = 22.dp)
                    }
                }
            }

            // Second row: location (Home) or page title (all other pages)
            if (locationText != null) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, bottom = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    FoodBuzzIcon(FoodBuzzIcons.Pin, tint = BrandGold, size = 15.dp)
                    Spacer(Modifier.width(4.dp))
                    Text(
                        locationText,
                        color = Color.White,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 14.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(" ⌄", color = Color.White, fontSize = 13.sp)
                }
            } else if (title != null || onBack != null) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, bottom = 18.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (onBack != null) {
                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .clip(CircleShape)
                                .border(1.5.dp, Color.White.copy(alpha = 0.45f), CircleShape)
                                .clickable { onBack() },
                            contentAlignment = Alignment.Center,
                        ) {
                            Text("←", fontSize = 19.sp, fontWeight = FontWeight.ExtraBold, color = Color.White)
                        }
                        Spacer(Modifier.width(12.dp))
                    }
                    if (titleIcon != null) {
                        FoodBuzzIcon(titleIcon, tint = Color.White, size = 24.dp)
                        Spacer(Modifier.width(9.dp))
                    }
                    Column {
                        if (title != null) {
                            Text(title, fontSize = 24.sp, fontWeight = FontWeight.ExtraBold, color = Color.White)
                        }
                        if (subtitle != null) {
                            Text(subtitle, fontSize = 13.sp, color = Color.White.copy(alpha = 0.78f))
                        }
                    }
                }
            }

            bottomContent?.invoke()

            // Reserved space for the wave drawn over the header bottom edge
            Spacer(Modifier.height(14.dp))
        }
        // Curved wave along the header bottom edge
        Canvas(modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(24.dp)) {
            val wave = Path().apply {
                moveTo(0f, size.height * 0.60f)
                quadraticBezierTo(size.width * 0.30f, size.height * 1.25f, size.width * 0.58f, size.height * 0.78f)
                quadraticBezierTo(size.width * 0.82f, size.height * 0.40f, size.width, size.height * 0.68f)
                lineTo(size.width, size.height)
                lineTo(0f, size.height)
                close()
            }
            drawPath(wave, Brush.horizontalGradient(listOf(Color(0xFFB3123F), Color(0xFF8A1238))))
        }
    }
}

/**
 * Workspace (Admin / Rider / Restaurant Partner) header: the same global
 * branding with the workspace name as tagline and no avatar/second row.
 */
@Composable
fun MaroonHeader(subtitle: String) {
    FoodBuzzAppHeader(tagline = subtitle, showAvatar = false)
}

data class CustomerNavItem(val iconRes: Int, val label: String)

/**
 * THE customer bottom navigation (reference design): floating white pill
 * container with soft shadow and thin cream border; five custom outline
 * icons in burgundy #780020, white inside the burgundy active pill;
 * orange cart badge at the icon's top-right (hidden at zero).
 */
@Composable
fun FoodBuzzBottomNavigation(
    items: List<CustomerNavItem>,
    selectedIndex: Int,
    cartBadgeCount: Int = 0,
    cartIndex: Int = 3,
    onSelect: (Int) -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .background(CreamBg)
            .navigationBarsPadding()
            .padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .shadow(8.dp, RoundedCornerShape(32.dp))
                .clip(RoundedCornerShape(32.dp))
                .background(Color.White)
                .border(1.dp, Color(0xFFF6E8DC), RoundedCornerShape(32.dp))
                .padding(horizontal = 8.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            items.forEachIndexed { index, item ->
                val selected = index == selectedIndex
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier
                        .weight(1f)
                        .clickable { onSelect(index) }
                        .padding(vertical = 2.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(if (selected) Maroon else Color.Transparent)
                            .padding(horizontal = 18.dp, vertical = 7.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(contentAlignment = Alignment.TopEnd) {
                            FoodBuzzIcon(
                                item.iconRes,
                                contentDescription = item.label,
                                tint = Maroon,
                                active = selected,
                                size = 28.dp,
                            )
                            if (index == cartIndex && cartBadgeCount > 0) {
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.TopEnd)
                                        .offset(x = 7.dp, y = (-6).dp)
                                        .clip(CircleShape)
                                        .background(BrandOrange)
                                        .padding(horizontal = 5.dp, vertical = 2.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        if (cartBadgeCount > 99) "99+" else "$cartBadgeCount",
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.ExtraBold,
                                        color = Color.White,
                                    )
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(
                        item.label,
                        fontSize = 12.sp,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                        color = if (selected) Maroon else Color(0xFF3E2A33),
                    )
                }
            }
        }
    }
}

/**
 * THE unified FoodBuzz icon system: one outline vector set (consistent
 * 3.2dp stroke, round caps/joins, 48dp grid), rendered through
 * [FoodBuzzIcon] tinted burgundy by default (white on burgundy active
 * states, orange badges, status colors only where meaning needs them).
 * No emojis, no mixed libraries — every glyph in the app is one of these.
 */
object FoodBuzzIcons {
    // Bottom navigation
    val Food = R.drawable.ic_nav2_food
    val Grocery = R.drawable.ic_nav2_grocery
    val Search = R.drawable.ic_nav2_search
    val Carts = R.drawable.ic_nav2_carts
    val Account = R.drawable.ic_nav2_account

    // Food categories (same outline language)
    val Biryani = R.drawable.ic_cat_biryani
    val Kebab = R.drawable.ic_cat_kebab
    val Burger = R.drawable.ic_cat_burger
    val Pizza = R.drawable.ic_cat_pizza
    val GroceryCat = R.drawable.ic_cat_grocery
    val Bengali = R.drawable.ic_cat_bengali
    val Haleem = R.drawable.ic_cat_haleem
    val Tea = R.drawable.ic_cat_tea
    val Healthy = R.drawable.ic_cat_healthy
    val Drinks = R.drawable.ic_cat_drinks
    val Dessert = R.drawable.ic_cat_dessert
    val More = R.drawable.ic_cat_more

    // UI glyphs
    val Bell = R.drawable.ic_fb_bell
    val Email = R.drawable.ic_fb_email
    val Phone = R.drawable.ic_fb_phone
    val Lock = R.drawable.ic_fb_lock
    val Eye = R.drawable.ic_fb_eye
    val EyeOff = R.drawable.ic_fb_eyeoff
    val Person = R.drawable.ic_fb_person
    val PersonAdd = R.drawable.ic_fb_person_add
    val Customers = R.drawable.ic_fb_customers
    val Store = R.drawable.ic_fb_store
    val Scooter = R.drawable.ic_fb_scooter
    val Tag = R.drawable.ic_fb_tag
    val Pin = R.drawable.ic_fb_pin
    val Home = R.drawable.ic_fb_home
    val Target = R.drawable.ic_fb_target
    val Star = R.drawable.ic_fb_star
    val Gift = R.drawable.ic_fb_gift
    val Crown = R.drawable.ic_fb_crown
    val Ticket = R.drawable.ic_fb_ticket
    val Receipt = R.drawable.ic_fb_receipt
    val Bag = R.drawable.ic_fb_bag
    val Truck = R.drawable.ic_fb_truck
    val Cash = R.drawable.ic_fb_cash
    val Flame = R.drawable.ic_fb_flame
    val Chart = R.drawable.ic_fb_chart
    val Gear = R.drawable.ic_fb_gear
    val Coins = R.drawable.ic_fb_coins
    val Card = R.drawable.ic_fb_card
    val Trash = R.drawable.ic_fb_trash
    val Wallet = R.drawable.ic_fb_wallet
    val Fork = R.drawable.ic_fb_fork
    val Heart = R.drawable.ic_fb_heart
    val Edit = R.drawable.ic_fb_edit
    val Pause = R.drawable.ic_fb_pause
    val Play = R.drawable.ic_fb_play
    val Check = R.drawable.ic_fb_check
    val Clock = R.drawable.ic_fb_clock
    val Blocked = R.drawable.ic_fb_blocked
    val Chat = R.drawable.ic_fb_chat
    val Shield = R.drawable.ic_fb_shield
    val ImageIcon = R.drawable.ic_fb_image
    val Camera = R.drawable.ic_fb_camera
    val Logout = R.drawable.ic_fb_logout
    val Calendar = R.drawable.ic_fb_calendar
    val Plus = R.drawable.ic_fb_plus
    val Minus = R.drawable.ic_fb_minus
    val Close = R.drawable.ic_fb_close
    val Info = R.drawable.ic_fb_info
    val Help = R.drawable.ic_fb_help
    val Refund = R.drawable.ic_fb_refund
    val Percent = R.drawable.ic_fb_percent
    val Paid = R.drawable.ic_fb_paid
    val Failed = R.drawable.ic_fb_failed
    val Filter = R.drawable.ic_fb_filter
    val Sort = R.drawable.ic_fb_sort
    val Grid = R.drawable.ic_fb_grid
    val Share = R.drawable.ic_fb_share
    val Copy = R.drawable.ic_fb_copy
    val Refresh = R.drawable.ic_fb_refresh
    val Globe = R.drawable.ic_fb_globe
    val Package = R.drawable.ic_fb_package

    // Extended food categories
    val Chicken = R.drawable.ic_cat_chicken
    val Beef = R.drawable.ic_cat_beef
    val Fish = R.drawable.ic_cat_fish
    val Snacks = R.drawable.ic_cat_snacks
}

/** Muted burgundy used for disabled icons. */
val IconDisabled = Color(0xFFB59A8E)

/** Renders one [FoodBuzzIcons] vector at a consistent size, tinted per state. */
@Composable
fun FoodBuzzIcon(
    res: Int,
    contentDescription: String? = null,
    modifier: Modifier = Modifier,
    tint: Color = Maroon,
    size: androidx.compose.ui.unit.Dp = 24.dp,
    active: Boolean = false,
) {
    Image(
        painter = painterResource(res),
        contentDescription = contentDescription,
        colorFilter = ColorFilter.tint(if (active) Color.White else tint),
        modifier = modifier.size(size),
    )
}

/** Premium shared text field: white 18dp-rounded, icon slot, maroon focus. */
@Composable
fun FoodBuzzTextField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    iconRes: Int? = null,
    keyboardType: KeyboardType = KeyboardType.Text,
    singleLine: Boolean = true,
    minLines: Int = 1,
    enabled: Boolean = true,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        placeholder = { Text(placeholder, color = Color(0xFF9A909D)) },
        leadingIcon = iconRes?.let { res ->
            { FoodBuzzIcon(res, tint = Maroon, size = 20.dp) }
        },
        singleLine = singleLine,
        minLines = minLines,
        enabled = enabled,
        shape = RoundedCornerShape(18.dp),
        colors = OutlinedTextFieldDefaults.colors(
            focusedContainerColor = Color.White,
            unfocusedContainerColor = Color.White,
            focusedTextColor = Color(0xFF241F27),
            unfocusedTextColor = Color(0xFF241F27),
            cursorColor = Maroon,
            focusedBorderColor = Maroon,
            unfocusedBorderColor = Color(0xFFEFE3D8),
        ),
        keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
        modifier = modifier.fillMaxWidth(),
    )
}

/** Password field with lock icon and eye visibility toggle (vector icons). */
@Composable
fun FoodBuzzPasswordField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    var show by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        placeholder = { Text(placeholder, color = Color(0xFF9A909D)) },
        leadingIcon = { FoodBuzzIcon(FoodBuzzIcons.Lock, tint = Maroon, size = 20.dp) },
        trailingIcon = {
            Box(
                modifier = Modifier.clickable { show = !show }.padding(horizontal = 10.dp, vertical = 6.dp),
                contentAlignment = Alignment.Center,
            ) {
                FoodBuzzIcon(
                    if (show) FoodBuzzIcons.EyeOff else FoodBuzzIcons.Eye,
                    tint = if (show) Maroon else Color(0xFF9A909D),
                    size = 21.dp,
                )
            }
        },
        singleLine = true,
        enabled = enabled,
        shape = RoundedCornerShape(18.dp),
        colors = OutlinedTextFieldDefaults.colors(
            focusedContainerColor = Color.White,
            unfocusedContainerColor = Color.White,
            focusedTextColor = Color(0xFF241F27),
            unfocusedTextColor = Color(0xFF241F27),
            cursorColor = Maroon,
            focusedBorderColor = Maroon,
            unfocusedBorderColor = Color(0xFFEFE3D8),
        ),
        visualTransformation = if (show) VisualTransformation.None else PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
        modifier = modifier.fillMaxWidth(),
    )
}

/** The one primary action button: burgundy pill, consistent height/disabled tint. */
@Composable
fun FoodBuzzPrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    iconRes: Int? = null,
) {
    Button(
        onClick = onClick,
        enabled = enabled,
        colors = ButtonDefaults.buttonColors(
            containerColor = Maroon,
            contentColor = Color.White,
            disabledContainerColor = Color(0xFFE8DCD2),
            disabledContentColor = Color(0xFF9A909D),
        ),
        shape = RoundedCornerShape(999.dp),
        modifier = modifier.fillMaxWidth().height(54.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (iconRes != null) {
                FoodBuzzIcon(iconRes, tint = if (enabled) Color.White else Color(0xFF9A909D), size = 19.dp)
                Spacer(Modifier.width(8.dp))
            }
            Text(text, fontSize = 15.5.sp, fontWeight = FontWeight.ExtraBold)
        }
    }
}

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
import androidx.compose.runtime.Composable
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
    avatarEmoji: String,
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
            Text(avatarEmoji, fontSize = 22.sp)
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
        Text("⇄", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = Color(0xFFB4232E))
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
        Text("↪", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = Color(0xFFDC2626))
        Spacer(Modifier.width(5.dp))
        Text("Logout", fontSize = 12.5.sp, fontWeight = FontWeight.Bold, color = Color(0xFFDC2626))
    }
}

data class BottomNavItem(val icon: String, val label: String)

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
                    Text(item.icon, fontSize = 21.sp, color = if (isSelected) BrandOrangeHi else Color.White.copy(alpha = 0.75f))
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
    icon: String,
    value: String,
    label: String,
    background: Color,
    iconBackground: Color,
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
            Text(icon, fontSize = 19.sp)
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

/** Big-emoji empty state in a soft tinted circle. */
@Composable
fun EmptyState(emoji: String, title: String, subtitle: String) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(vertical = 18.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier.size(132.dp).clip(CircleShape).background(Color(0xFFFBF0DC)),
            contentAlignment = Alignment.Center,
        ) {
            Text(emoji, fontSize = 64.sp)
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

/** Small section heading with an orange glyph (📊 Workspaces / Earnings snapshot). */
@Composable
fun SectionHeading(icon: String, title: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(icon, fontSize = 18.sp, color = BrandOrangeHi)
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
    titleIcon: String? = null,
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
                    Text("🔔", fontSize = 23.sp)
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
                        Text("👤", fontSize = 20.sp)
                    }
                }
            }

            // Second row: location (Home) or page title (all other pages)
            if (locationText != null) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, bottom = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("📍", fontSize = 13.sp)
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
                    if (!titleIcon.isNullOrBlank()) {
                        Text(titleIcon, fontSize = 22.sp)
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
                            Image(
                                painter = painterResource(item.iconRes),
                                contentDescription = item.label,
                                colorFilter = ColorFilter.tint(if (selected) Color.White else Maroon),
                                modifier = Modifier.size(28.dp),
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

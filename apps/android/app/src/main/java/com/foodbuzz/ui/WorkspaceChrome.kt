package com.foodbuzz.ui

import androidx.compose.ui.res.stringResource
import androidx.compose.animation.animateColorAsState
import androidx.compose.material3.MaterialTheme
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.draw.scale
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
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
import com.foodbuzz.ui.profile.FoodBuzzAvatar
import com.foodbuzz.ui.profile.ProfileRepository

internal enum class GuestAuth { Login, Register, Checkout }
internal val LocalGuestAuth = androidx.compose.runtime.compositionLocalOf<((GuestAuth) -> Unit)?> { null }

@Composable
private fun GuestHeaderActions(open: (GuestAuth) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        for (action in listOf(GuestAuth.Login, GuestAuth.Register)) {
            val login = action == GuestAuth.Login
            Box(
                modifier = Modifier.heightIn(min = 48.dp).clickable(role = Role.Button) { open(action) },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    stringResource(if (login) R.string.guest_login else R.string.guest_registration),
                    color = if (login) Color.White else MaroonDark,
                    fontWeight = FontWeight.Bold, fontSize = 13.sp,
                    modifier = Modifier.clip(Buzz.pill)
                        .then(if (login) Modifier.border(1.dp, Color.White, Buzz.pill) else Modifier.background(BrandGold))
                        .padding(horizontal = 12.dp, vertical = 9.dp),
                )
            }
        }
    }
}

/** White account strip overlapping the maroon header (avatar, email, action pill). */
@Composable
fun AccountHeaderCard(
    email: String,
    roleLabel: String,
    avatarIconRes: Int,
    avatarUrl: String? = null,
    avatarName: String? = null,
    onAvatarClick: (() -> Unit)? = null,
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
        FoodBuzzAvatar(
            avatarUrl = avatarUrl,
            name = avatarName ?: email,
            size = 46.dp,
            fallbackIcon = avatarIconRes,
            background = avatarBackground,
            foreground = Color.White,
            modifier = if (onAvatarClick != null) Modifier.clickable { onAvatarClick() } else Modifier,
        )
        Spacer(Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(email, fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(roleLabel, fontSize = 12.5.sp, color = BuzzSecondary)
        }
        trailing()
    }
}

/** Light-pink "Switch Workspace" pill used on partner/rider headers. */
@Composable
fun SwitchWorkspacePill(onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .clip(Buzz.pill)
            .background(Color(0xFFFBE7E8))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FoodBuzzIcon(FoodBuzzIcons.Refresh, tint = Buzz.error, size = 15.dp)
        Spacer(Modifier.width(5.dp))
        Text(stringResource(R.string.msg_switch_workspace_480), fontSize = 12.5.sp, fontWeight = FontWeight.Bold, color = Buzz.error)
        Spacer(Modifier.width(3.dp))
        Text("⌄", fontSize = 13.sp, color = Buzz.error)
    }
}

/** Red-outline Logout pill used on the admin header. */
@Composable
fun LogoutPill(onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .clip(Buzz.pill)
            .background(Color.White)
            .border(1.dp, Color(0xFFF3C1C6), Buzz.pill)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FoodBuzzIcon(FoodBuzzIcons.Logout, tint = Color(0xFFDC2626), size = 15.dp)
        Spacer(Modifier.width(5.dp))
        Text(stringResource(R.string.logout), fontSize = 12.5.sp, fontWeight = FontWeight.Bold, color = Color(0xFFDC2626))
    }
}

data class BottomNavItem(val iconRes: Int, val label: String, val badge: Int = 0)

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
                val tint by animateColorAsState(if (isSelected) BrandGold else Color.White.copy(alpha = .86f), label = tr(R.string.msg_workspace_tab, "Workspace tab"))
                val zoom by animateFloatAsState(if (isSelected) 1.08f else 1f, label = tr(R.string.msg_workspace_icon, "Workspace icon"))
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .selectable(isSelected, role = Role.Tab) { onSelect(index) }
                        .heightIn(min = 48.dp)
                        .padding(vertical = 2.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Box {
                        FoodBuzzIcon(item.iconRes, modifier = Modifier.scale(zoom), tint = tint, size = 23.dp)
                        if (item.badge > 0) {
                            Box(
                                Modifier.align(Alignment.TopEnd).offset(x = 7.dp, y = (-5).dp)
                                    .clip(RoundedCornerShape(999.dp)).background(BrandOrange)
                                    .padding(horizontal = 4.dp, vertical = 1.dp),
                            ) {
                                Text(
                                    if (item.badge > 99) "99+" else "${item.badge}",
                                    color = Color.White,
                                    fontSize = 9.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    lineHeight = 11.sp,
                                )
                            }
                        }
                    }
                    Spacer(Modifier.height(2.dp))
                    Text(
                        item.label,
                        fontSize = 11.sp,
                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                        color = tint, lineHeight = 16.sp,
                        maxLines = 2, overflow = TextOverflow.Ellipsis,
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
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
            .clip(Buzz.card)
            .background(background)
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier.size(34.dp).clip(CircleShape).background(iconBackground),
            contentAlignment = Alignment.Center,
        ) {
            FoodBuzzIcon(iconRes, tint = iconTint, size = 21.dp)
        }
        Spacer(Modifier.width(9.dp))
        Column(Modifier.weight(1f)) {
            Text(value, style = MaterialTheme.typography.titleMedium, color = BuzzInk)
            Text(label, style = MaterialTheme.typography.bodySmall, color = MaroonDark)
        }
    }
}

/** Maroon-selected segmented pill row (Active / History style tabs). */
@Composable
fun SegmentedPills(labels: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(Buzz.gap), modifier = Modifier.fillMaxWidth()) {
        labels.forEachIndexed { index, label ->
            val isSelected = index == selected
            Box(
                modifier = Modifier
                    .weight(1f)
                    .clip(Buzz.pill)
                    .background(if (isSelected) Maroon else Color.White)
                    .border(1.dp, if (isSelected) Maroon else Buzz.outline, Buzz.pill)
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
        BrandIllustration(iconRes)
        Spacer(Modifier.height(14.dp))
        Text(title, style = MaterialTheme.typography.titleLarge, color = BuzzInk, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        Spacer(Modifier.height(5.dp))
        Text(
            subtitle,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            fontSize = 13.5.sp,
            color = BuzzSecondary,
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
        Text(title, fontSize = 17.sp, fontWeight = FontWeight.ExtraBold, color = BuzzInk)
    }
}

/**
 * Adaptive-header scroll intelligence (direction-aware, threshold-gated).
 *
 * Returns a 0f (expanded) -> 1f (compact) progress for [FoodBuzzAppHeader].
 * State updates happen ONLY when scroll distance crosses the down/up
 * thresholds (150dp down / 48dp up, with hysteresis between them), so
 * scrolling does not recompose the app per pixel; the header itself
 * animates smoothly between the two states over 280ms.
 */
private fun headerLerp(a: Float, b: Float, t: Float): Float = a + (b - a) * t

@Composable
fun rememberHeaderCollapseProgress(listState: LazyListState): Float {
    var compact by remember(listState) { mutableStateOf(false) }
    val density = LocalDensity.current
    LaunchedEffect(listState) {
        val downPx = with(density) { 150.dp.toPx() }
        val upPx = with(density) { 48.dp.toPx() }
        snapshotFlow { listState.firstVisibleItemIndex to listState.firstVisibleItemScrollOffset }
            .collect { (index, offset) ->
                val target = when {
                    index > 0 || offset > downPx -> true
                    index == 0 && offset < upPx -> false
                    else -> compact
                }
                if (target != compact) compact = target
            }
    }
    val progress by animateFloatAsState(
        targetValue = if (compact) 1f else 0f,
        animationSpec = tween(durationMillis = 280),
        label = "FoodBuzzHeaderCollapse",
    )
    return progress
}

/** Same adaptive behavior for `verticalScroll` (ScrollState) screens. */
@Composable
fun rememberHeaderCollapseProgress(scrollState: ScrollState): Float {
    var compact by remember(scrollState) { mutableStateOf(false) }
    val density = LocalDensity.current
    LaunchedEffect(scrollState) {
        val downPx = with(density) { 150.dp.toPx() }
        val upPx = with(density) { 48.dp.toPx() }
        snapshotFlow { scrollState.value }
            .collect { value ->
                val target = when {
                    value > downPx -> true
                    value < upPx -> false
                    else -> compact
                }
                if (target != compact) compact = target
            }
    }
    val progress by animateFloatAsState(
        targetValue = if (compact) 1f else 0f,
        animationSpec = tween(durationMillis = 280),
        label = "FoodBuzzHeaderCollapse",
    )
    return progress
}

/**
 * THE global FoodBuzz header — one shared component for the whole app
 * (customer, restaurant, rider and admin share logo, wordmark, tagline,
 * colors, typography and proportions; page-specific rows are variants).
 *
 * Expanded (collapseProgress = 0): branding row (official logo asset,
 * italic wordmark, GOOD FOOD GOOD MOOD tagline, bell + avatar), then the
 * location row (location, optional Workspaces shortcut on the
 * right) OR the page-title row (optional back circle, title, subtitle),
 * then the optional [bottomContent] slot (search bar on Home/Search).
 * Compact (collapseProgress = 1, while scrolling down): logo and
 * wordmark shrink, tagline and location row collapse away, title row
 * tightens, search stays accessible. Scrolling back up / to the top
 * restores the expanded state. [bottomContent] is always shown.
 *
 * Status-bar inset padding is provided once by the shell
 * (UnifiedShell / LoginScreen) — this component adds none.
 */
@Composable
fun FoodBuzzAppHeader(
    title: String? = null,
    titleIcon: Int? = null,
    subtitle: String? = null,
    locationText: String? = null,
    tagline: String = BrandSlogan,
    showAvatar: Boolean = true,
    onBack: (() -> Unit)? = null,
    onBellClick: (() -> Unit)? = null,
    onAvatarClick: (() -> Unit)? = null,
    avatarUrl: String? = null,
    avatarName: String? = null,
    onWorkspacesClick: (() -> Unit)? = null,
    bellBadgeCount: Int = 0,
    collapseProgress: Float = 0f,
    compact: Boolean = false,
    titleAction: (@Composable () -> Unit)? = null,
    bottomContent: (@Composable () -> Unit)? = null,
) {
    val p = collapseProgress.coerceIn(0f, 1f)
    // Photo sync: fall back to the shared repository cache (loaded once by
    // the shell / workspace screens) so every page's header avatar shows
    // the uploaded photo without per-screen network requests.
    val inbox = LocalInbox.current
    val showInbox = inbox?.open ?: onBellClick
    val guestAuth = LocalGuestAuth.current
    val guestWidth = androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp / LocalDensity.current.fontScale
    val unread = inbox?.unread ?: bellBadgeCount
    val shellProfile = ProfileRepository.cached
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaroonGradient),
    ) {
        Column {
            // Branding row (shrinks in compact state)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = headerLerp(if (compact) 7f else 11f, if (compact) 5f else 7f, p).dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (guestAuth == null || guestWidth >= 365) {
                    Image(
                        painter = painterResource(R.drawable.logo_cloche),
                        contentDescription = tr(R.string.msg_foodbuzz_logo, "FoodBuzz logo"),
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .height(headerLerp(if (compact) 34f else 40f, 29f, p).dp)
                            .width(headerLerp(if (compact) 48f else 58f, 40f, p).dp),
                    )
                    Spacer(Modifier.width(10.dp))
                }
                Column(modifier = Modifier.weight(1f)) {
                    // Remote branding (both variants, per-environment config):
                    // published theme.brand_name wins; the compiled default
                    // ("FoodBuzz") renders the Food/Buzz wordmark below.
                    val brandDisplay = com.foodbuzz.data.RemoteConfigRepository.current().theme.brandName
                    if (brandDisplay == "FoodBuzz") {
                        Text(
                            text = androidx.compose.ui.text.buildAnnotatedString {
                                withStyle(
                                    androidx.compose.ui.text.SpanStyle(color = Color.White, fontStyle = androidx.compose.ui.text.font.FontStyle.Italic),
                                ) { append("Food") }
                                withStyle(
                                    androidx.compose.ui.text.SpanStyle(color = BrandOrange, fontStyle = androidx.compose.ui.text.font.FontStyle.Italic),
                                ) { append("Buzz") }
                            },
                            fontSize = headerLerp(if (compact || (guestAuth != null && guestWidth < 400)) 20f else 24f, 18f, p).sp,
                            maxLines = 1,
                            fontWeight = FontWeight.ExtraBold,
                        )
                    } else {
                        Text(
                            text = brandDisplay,
                            color = Color.White,
                            fontStyle = androidx.compose.ui.text.font.FontStyle.Italic,
                            fontSize = headerLerp(if (compact) 20f else 24f, 18f, p).sp,
                            fontWeight = FontWeight.ExtraBold,
                            maxLines = 1,
                        )
                    }
                    if (p < 0.98f && !compact && (guestAuth == null || guestWidth >= 440)) {
                        Box(
                            modifier = Modifier
                                .height(headerLerp(16f, 0f, p).dp)
                                .graphicsLayer { alpha = (1f - p * 1.25f).coerceIn(0f, 1f); clip = true },
                        ) {
                            Text(
                                tagline,
                                fontSize = 9.5.sp,
                                letterSpacing = 2.sp,
                                color = Color.White.copy(alpha = 0.72f),
                                maxLines = 1,
                            )
                        }
                    }
                }
                if (guestAuth != null) GuestHeaderActions(guestAuth)
                else if (showInbox != null) Box(
                    modifier = Modifier.clickable(onClick = showInbox),
                    contentAlignment = Alignment.TopEnd,
                ) {
                    FoodBuzzIcon(FoodBuzzIcons.Bell, tint = BrandGold, size = 24.dp)
                    if (unread > 0) {
                        Box(
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(BrandOrange)
                                .padding(horizontal = 4.dp, vertical = 1.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                if (unread > 9) "9+" else "$unread",
                                fontSize = 9.sp,
                                fontWeight = FontWeight.ExtraBold,
                                color = Color.White,
                            )
                        }
                    }
                }
                if (guestAuth == null && showAvatar) {
                    Spacer(Modifier.width(12.dp))
                    FoodBuzzAvatar(
                        avatarUrl = avatarUrl ?: shellProfile?.avatarUrl,
                        name = avatarName ?: shellProfile?.displayLabel,
                        size = headerLerp(if (compact) 38f else 42f, 34f, p).dp,
                        background = Color.White.copy(alpha = 0.16f),
                        foreground = Color.White,
                        modifier = Modifier
                            .border(1.5.dp, Color.White.copy(alpha = 0.5f), CircleShape)
                            .then(if (onAvatarClick == null) Modifier else Modifier.clickable(onClick = onAvatarClick)),
                    )
                }
            }

            // Second row: location + Workspaces (Home) collapses away when
            // compact; page-title row (all other pages) tightens instead.
            if (locationText != null) {
                val locationRowHeight = headerLerp(38f, 0f, p)
                if (locationRowHeight > 1f) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(locationRowHeight.dp)
                            .graphicsLayer { alpha = (1f - p * 1.35f).coerceIn(0f, 1f); clip = true }
                            .padding(horizontal = 20.dp),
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
                            modifier = Modifier.weight(1f),
                        )
                        if (onWorkspacesClick != null) {
                            Spacer(Modifier.width(10.dp))
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .clip(Buzz.pill)
                                    .background(Color.White.copy(alpha = 0.16f))
                                    .clickable { onWorkspacesClick() }
                                    .padding(horizontal = 10.dp, vertical = 5.dp),
                            ) {
                                Text(
                                    stringResource(R.string.msg_workspaces),
                                    color = Color.White,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                )
                            }
                        }
                    }
                }
            } else if (title != null || onBack != null) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(
                            start = 20.dp,
                            end = 20.dp,
                            top = headerLerp(2f, 0f, p).dp,
                            bottom = headerLerp(if (compact) 8f else 16f, 6f, p).dp,
                        ),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (onBack != null) {
                        Box(
                            modifier = Modifier
                                .size(headerLerp(if (compact) 34f else 38f, 32f, p).dp)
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
                        FoodBuzzIcon(titleIcon, tint = Color.White, size = headerLerp(if (compact) 20f else 24f, 18f, p).dp)
                        Spacer(Modifier.width(9.dp))
                    }
                    Column(if (titleAction == null) Modifier else Modifier.weight(1f)) {
                        if (title != null) {
                            Text(
                                title,
                                fontSize = headerLerp(if (compact) 18f else 24f, 17f, p).sp,
                                fontWeight = FontWeight.ExtraBold,
                                color = Color.White,
                                maxLines = 1,
                            )
                        }
                        if (subtitle != null && p < 0.98f) {
                            Box(
                                modifier = Modifier
                                    .height(headerLerp(18f, 0f, p).dp)
                                    .graphicsLayer { alpha = (1f - p * 1.25f).coerceIn(0f, 1f); clip = true },
                            ) {
                                Text(
                                    subtitle,
                                    fontSize = 13.sp,
                                    color = Color.White.copy(alpha = 0.78f),
                                    maxLines = 1,
                                )
                            }
                        }
                    }
                    titleAction?.invoke()
                }
            }

            // Search slot (Home/Search): stays visible in both states.
            bottomContent?.invoke()

            // Reserved space for the wave drawn over the header bottom edge
            Spacer(Modifier.height(headerLerp(if (compact) 8f else 14f, 6f, p).dp))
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

/** Preferred name for the one global header (same shared component). */
@Composable
fun FoodBuzzHeader(
    title: String? = null,
    titleIcon: Int? = null,
    subtitle: String? = null,
    locationText: String? = null,
    tagline: String = BrandSlogan,
    showAvatar: Boolean = true,
    onBack: (() -> Unit)? = null,
    onBellClick: (() -> Unit)? = null,
    onAvatarClick: (() -> Unit)? = null,
    avatarUrl: String? = null,
    avatarName: String? = null,
    onWorkspacesClick: (() -> Unit)? = null,
    bellBadgeCount: Int = 0,
    collapseProgress: Float = 0f,
    compact: Boolean = false,
    bottomContent: (@Composable () -> Unit)? = null,
) = FoodBuzzAppHeader(
    title = title,
    titleIcon = titleIcon,
    subtitle = subtitle,
    locationText = locationText,
    tagline = tagline,
    showAvatar = showAvatar,
    onBack = onBack,
    onBellClick = onBellClick,
    onAvatarClick = onAvatarClick,
    avatarUrl = avatarUrl,
    avatarName = avatarName,
    onWorkspacesClick = onWorkspacesClick,
    bellBadgeCount = bellBadgeCount,
    collapseProgress = collapseProgress,
    compact = compact,
    bottomContent = bottomContent,
)

/**
 * Workspace (Admin / Rider / Business Partner) header: the same global
 * branding with the workspace name as tagline and no avatar/second row.
 */
@Composable
fun MaroonHeader(subtitle: String, collapseProgress: Float = 0f) {
    FoodBuzzAppHeader(tagline = subtitle, showAvatar = false, collapseProgress = collapseProgress)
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
                val indicator by animateColorAsState(if (selected) Maroon else Color.Transparent, label = tr(R.string.msg_customer_tab, "Customer tab"))
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier
                        .weight(1f)
                        .selectable(selected, role = Role.Tab) { onSelect(index) }
                        .padding(vertical = 2.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .clip(Buzz.pill)
                            .background(indicator)
                            .padding(horizontal = 13.dp, vertical = 7.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(contentAlignment = Alignment.TopEnd) {
                            FoodBuzzIcon(
                                item.iconRes,
                                contentDescription = null,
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
                        lineHeight = 17.sp, maxLines = 2, overflow = TextOverflow.Ellipsis,
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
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
    val Back = R.drawable.ic_fb_back
    val ListIcon = R.drawable.ic_fb_list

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
        shape = Buzz.field,
        colors = OutlinedTextFieldDefaults.colors(
            focusedContainerColor = Color.White,
            unfocusedContainerColor = Color.White,
            focusedTextColor = BuzzInk,
            unfocusedTextColor = BuzzInk,
            cursorColor = Maroon,
            focusedBorderColor = Maroon,
            unfocusedBorderColor = Color(0xFFEFE3D8),
        ),
        keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
        modifier = modifier.fillMaxWidth().bringFocusedIntoView(),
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
        shape = Buzz.field,
        colors = OutlinedTextFieldDefaults.colors(
            focusedContainerColor = Color.White,
            unfocusedContainerColor = Color.White,
            focusedTextColor = BuzzInk,
            unfocusedTextColor = BuzzInk,
            cursorColor = Maroon,
            focusedBorderColor = Maroon,
            unfocusedBorderColor = Color(0xFFEFE3D8),
        ),
        visualTransformation = if (show) VisualTransformation.None else PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
        modifier = modifier.fillMaxWidth().bringFocusedIntoView(),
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
        shape = Buzz.pill,
        modifier = modifier.fillMaxWidth().heightIn(min = Buzz.actionHeight),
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

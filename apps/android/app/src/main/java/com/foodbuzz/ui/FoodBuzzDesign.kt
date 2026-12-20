package com.foodbuzz.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.foodbuzz.R
import com.foodbuzz.data.ApiClient

val Maroon = Color(0xFF780020)
val MaroonDark = Color(0xFF4A0015)
val BrandOrange = Color(0xFFFF7100)
val BrandGold = Color(0xFFFFB629)
val CreamBg = Color(0xFFFFF9F2)
val BuzzInk = Color(0xFF24152A)
val BuzzSecondary = Color(0xFF77717A)
val MaroonGradient = Brush.horizontalGradient(listOf(Maroon, MaroonDark))
val BrandSlogan get() = tr(R.string.msg_brand_slogan, "GOOD FOOD, GOOD MOOD")

object Buzz {
    val tight = 4.dp
    val gap = 8.dp
    val inset = 12.dp
    val gutter = 16.dp
    val icon = 20.dp
    val actionHeight = 52.dp
    val card = RoundedCornerShape(18.dp)
    val field = RoundedCornerShape(16.dp)
    val pill = RoundedCornerShape(999.dp)
    val outline = Color(0xFFF0E2D6)
    val success = Color(0xFF166534)
    val error = Color(0xFFB4232E)
    val warm = Color(0xFFFFF3D9)
    val rose = Color(0xFFFDECEC)
}

private val colors = lightColorScheme(
    primary = Maroon, onPrimary = Color.White, primaryContainer = Buzz.rose, onPrimaryContainer = MaroonDark,
    secondary = MaroonDark, onSecondary = Color.White, secondaryContainer = Buzz.warm, onSecondaryContainer = MaroonDark,
    tertiary = BrandGold, onTertiary = MaroonDark, tertiaryContainer = Buzz.warm, onTertiaryContainer = MaroonDark,
    background = CreamBg, onBackground = BuzzInk, surface = Color.White, onSurface = BuzzInk,
    surfaceVariant = CreamBg, onSurfaceVariant = BuzzSecondary, surfaceTint = Maroon,
    surfaceContainerLowest = Color.White, surfaceContainerLow = Color.White, surfaceContainer = Color.White,
    surfaceContainerHigh = Color.White, surfaceContainerHighest = CreamBg, outline = BuzzSecondary,
    outlineVariant = Buzz.outline, error = Buzz.error, errorContainer = Buzz.rose, onErrorContainer = MaroonDark,
    inverseSurface = MaroonDark, inverseOnSurface = Color.White, inversePrimary = BrandGold,
)

// Android's sans-serif fallback chain supplies Bengali glyphs and shaping.
// Keep the line box generous enough for above- and below-base vowel signs.
private fun type(size: Int, line: Int, weight: FontWeight) = TextStyle(
    fontFamily = FontFamily.SansSerif, fontWeight = weight, fontSize = size.sp, lineHeight = line.sp,
)
private val typography = Typography(
    headlineLarge = type(28, 38, FontWeight.ExtraBold),
    headlineMedium = type(24, 34, FontWeight.ExtraBold),
    headlineSmall = type(21, 30, FontWeight.Bold),
    titleLarge = type(19, 27, FontWeight.ExtraBold),
    titleMedium = type(16, 23, FontWeight.Bold),
    titleSmall = type(14, 21, FontWeight.Bold),
    bodyLarge = type(15, 22, FontWeight.Normal),
    bodyMedium = type(14, 21, FontWeight.Normal),
    bodySmall = type(12, 18, FontWeight.Normal),
    labelLarge = type(14, 20, FontWeight.Bold),
    labelMedium = type(12, 18, FontWeight.SemiBold),
    labelSmall = type(11, 16, FontWeight.Medium),
)
private val shapes = Shapes(RoundedCornerShape(8.dp), RoundedCornerShape(12.dp), Buzz.field, Buzz.card, RoundedCornerShape(24.dp))

@Composable
fun FoodBuzzTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = colors, typography = typography, shapes = shapes, content = content)
}

@Composable
internal fun LanguageChoice(enabled: Boolean = true) {
    val context = LocalContext.current
    val bangla = LocalConfiguration.current.locales[0].language == "bn"
    val target = if (bangla) "en" else "bn"
    TextButton(enabled = enabled, onClick = {
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            context.getSystemService(android.app.LocaleManager::class.java)?.applicationLocales =
                android.os.LocaleList.forLanguageTags(target)
        } else {
            val activity = generateSequence(context) { (it as? android.content.ContextWrapper)?.baseContext }
                .filterIsInstance<android.app.Activity>().firstOrNull() ?: return@TextButton
            context.getSharedPreferences("foodbuzz_display", android.content.Context.MODE_PRIVATE)
                .edit().putString("language", target).apply()
            activity.recreate()
        }
    }) {
        Text(if (bangla) "English" else "বাংলা", style = MaterialTheme.typography.titleSmall)
    }
}

@Composable
internal fun BuzzCard(
    modifier: Modifier = Modifier, shape: Shape = Buzz.card, content: @Composable ColumnScope.() -> Unit,
) {
    Card(
        modifier = modifier, shape = shape, border = BorderStroke(1.dp, Buzz.outline),
        colors = CardDefaults.cardColors(containerColor = Color.White, contentColor = BuzzInk),
        content = content,
    )
}

/** Never substitute an unrelated dish for a merchant's image. */
@Composable
internal fun CatalogPhoto(name: String, url: String?, modifier: Modifier, icon: Int = dishIconRes(name)) {
    Box(modifier.background(Brush.linearGradient(listOf(CreamBg, Buzz.warm))), contentAlignment = Alignment.Center) {
        FoodBuzzIcon(icon, tint = Maroon, size = 40.dp)
        if (!url.isNullOrBlank()) AsyncImage(
            model = ApiClient.absoluteImageUrl(url), contentDescription = name,
            contentScale = ContentScale.Crop, modifier = Modifier.matchParentSize(),
        )
    }
}

@Composable
internal fun BuzzNotice(message: String, success: Boolean = false) {
    val color = if (success) Buzz.success else Buzz.error
    Row(
        Modifier.fillMaxWidth().background(color.copy(alpha = .08f), Buzz.field).padding(Buzz.inset),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Buzz.gap),
    ) {
        FoodBuzzIcon(if (success) FoodBuzzIcons.Check else FoodBuzzIcons.Info, tint = color, size = Buzz.icon)
        Text(message, color = color, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
internal fun BuzzOption(value: String, title: String, subtitle: String, selected: String, onSelect: (String) -> Unit) {
    val active = selected == value
    val fill by animateColorAsState(if (active) Buzz.warm else Color.White, label = tr(R.string.msg_payment_selection, "Payment selection"))
    Surface(
        modifier = Modifier.fillMaxWidth().padding(vertical = Buzz.tight),
        shape = Buzz.field, color = fill, border = BorderStroke(1.dp, if (active) Maroon else Buzz.outline),
    ) {
        Row(
            Modifier.selectable(active, role = Role.RadioButton) { onSelect(value) }.padding(end = Buzz.inset),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RadioButton(active, onClick = null, modifier = Modifier.padding(14.dp))
            Column(Modifier.weight(1f).padding(vertical = Buzz.gap)) {
                Text(title, style = MaterialTheme.typography.titleSmall, color = MaroonDark)
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = BuzzInk)
            }
            FoodBuzzIcon(when (value) {
                "cod" -> FoodBuzzIcons.Cash
                "wallet" -> FoodBuzzIcons.Wallet
                else -> FoodBuzzIcons.Phone
            }, size = Buzz.icon)
        }
    }
}

@Composable
internal fun BuzzDialog(
    onDismissRequest: () -> Unit,
    title: @Composable () -> Unit,
    text: @Composable () -> Unit,
    confirmButton: @Composable () -> Unit,
    dismissButton: (@Composable () -> Unit)? = null,
) {
    AlertDialog(
        onDismissRequest = onDismissRequest,
        title = { ProvideTextStyle(MaterialTheme.typography.titleLarge, title) },
        text = text, confirmButton = confirmButton, dismissButton = dismissButton,
        shape = MaterialTheme.shapes.extraLarge, containerColor = Color.White,
        titleContentColor = Maroon, textContentColor = BuzzInk,
    )
}

/** Bounded, scrollable sheet with actions outside the scrolling form. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun BuzzSheet(
    onDismissRequest: () -> Unit, title: @Composable () -> Unit, text: @Composable () -> Unit,
    confirmButton: @Composable () -> Unit, dismissButton: @Composable () -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = onDismissRequest, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = Color.White, contentColor = BuzzInk,
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = Buzz.gutter)) {
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                ProvideTextStyle(MaterialTheme.typography.titleLarge, title)
                Spacer(Modifier.height(Buzz.inset))
                text()
            }
            HorizontalDivider(color = Buzz.outline)
            Row(Modifier.fillMaxWidth().padding(vertical = Buzz.gap), horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically) {
                dismissButton()
                confirmButton()
            }
        }
    }
}

@Composable
internal fun BrandIllustration(icon: Int) {
    Box(Modifier.size(112.dp).background(Buzz.warm, CircleShape), contentAlignment = Alignment.Center) {
        FoodBuzzIcon(icon, size = 52.dp)
        Box(Modifier.align(Alignment.TopEnd).size(14.dp).background(BrandOrange, CircleShape))
        Box(Modifier.align(Alignment.BottomStart).size(10.dp).background(BrandGold, CircleShape))
        Image(painterResource(R.drawable.logo_mark), null, Modifier.align(Alignment.BottomEnd).size(34.dp).clip(CircleShape))
    }
}

@Composable
internal fun FoodBuzzBanner(dinner: Boolean = java.time.LocalTime.now(java.time.ZoneId.of("Asia/Dhaka")).hour >= 17) {
    Box(Modifier.fillMaxWidth().clip(Buzz.card).background(MaroonDark)) {
        Box(Modifier.matchParentSize(), contentAlignment = Alignment.CenterEnd) {
            Image(
                painterResource(if (dinner) R.drawable.buzz_curry else R.drawable.buzz_biryani), null,
                Modifier.fillMaxHeight().fillMaxWidth(.61f), contentScale = ContentScale.Crop,
            )
        }
        Box(Modifier.matchParentSize().background(Brush.horizontalGradient(
            0f to MaroonDark, .40f to Maroon, .76f to MaroonDark.copy(alpha = .06f),
        )))
        Column(Modifier.fillMaxWidth(.65f).padding(18.dp), verticalArrangement = Arrangement.spacedBy(Buzz.gap)) {
            Text(stringResource(if (dinner) R.string.dinner else R.string.lunch),
                color = BrandGold, style = MaterialTheme.typography.labelLarge)
            Text(stringResource(if (dinner) R.string.curry else R.string.biryani),
                style = MaterialTheme.typography.headlineMedium, color = Color.White)
            Text(BrandSlogan, style = MaterialTheme.typography.labelSmall, color = Color.White)
        }
    }
}

@Composable
internal fun OrderBadge(status: String) {
    val res = when (status) {
        "placed" -> R.string.placed
        "accepted" -> R.string.accepted
        "preparing" -> R.string.preparing
        "ready" -> R.string.ready
        "picked_up" -> R.string.picked_up
        "on_the_way" -> R.string.on_the_way
        "delivered" -> R.string.delivered
        "cancelled" -> R.string.cancelled
        "rejected" -> R.string.rejected
        else -> null
    }
    BuzzBadge(if (res == null) status.replace('_', ' ') else stringResource(res), status)
}

@Composable
internal fun BuzzBadge(label: String, status: String = "") {
    val icon = when (status) {
        "delivered", "paid", "accepted", "resolved", "completed" -> FoodBuzzIcons.Check
        "cancelled", "rejected", "suspended" -> FoodBuzzIcons.Blocked
        "on_the_way", "picked_up" -> FoodBuzzIcons.Scooter
        "preparing" -> FoodBuzzIcons.Flame
        "ready" -> FoodBuzzIcons.Bag
        "placed", "submitted", "pending" -> FoodBuzzIcons.Clock
        else -> FoodBuzzIcons.Info
    }
    val color = when (status) {
        "delivered", "paid", "resolved", "completed" -> Buzz.success
        "cancelled", "rejected", "suspended" -> Buzz.error
        else -> MaroonDark
    }
    val background by animateColorAsState(
        if (color == MaroonDark) Buzz.warm else color.copy(alpha = .10f), label = tr(R.string.msg_status_update, "Status update"),
    )
    Row(Modifier.background(background, Buzz.pill).padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Buzz.tight)) {
        FoodBuzzIcon(icon, tint = color, size = 16.dp)
        Text(label, style = MaterialTheme.typography.labelMedium, color = color)
    }
}

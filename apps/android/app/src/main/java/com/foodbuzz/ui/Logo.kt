package com.foodbuzz.ui

import androidx.compose.foundation.border
import com.foodbuzz.R
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Brand orange gradient used by the logo mark, buttons and accents. */
val BrandGradient = Brush.linearGradient(listOf(Color(0xFFF4D58D), Color(0xFFC79A45)))
val BrandOrange = Color(0xFFF97316)

/** Deep maroon from the FoodBuzz cloche logo artwork. */
val BrandMaroon = Color(0xFF7D0A2B)

/** Customer accent (Warm Gold in the premium palette; name kept for compatibility). */
val PandaPink = Color(0xFFC79A45)
val PandaPinkDark = Color(0xFF24132F)
val PandaGradient = Brush.horizontalGradient(listOf(Color(0xFF24132F), Color(0xFF4A3156)))

/**
 * FoodBuzz logo mark: the gold serving-cloche artwork on maroon
 * (same artwork as the launcher icon).
 */
@Composable
fun LogoMark(size: Dp = 48.dp) {
    Box(
        modifier = Modifier
            .size(size)
            .clip(RoundedCornerShape(size * 0.28f))
            .border(1.dp, Color(0xFFF97316).copy(alpha = 0.5f), RoundedCornerShape(size * 0.28f)),
        contentAlignment = Alignment.Center,
    ) {
        androidx.compose.foundation.Image(
            painter = androidx.compose.ui.res.painterResource(R.drawable.logo_mark),
            contentDescription = "FoodBuzz logo",
            contentScale = androidx.compose.ui.layout.ContentScale.Crop,
            modifier = Modifier.size(size),
        )
    }
}

/** Logo mark + "FoodBuzz" wordmark (Buzz in warm gold). Set [darkBackground] on plum surfaces. */
@Composable
fun LogoWordmark(subtitle: String? = null, markSize: Dp = 46.dp, darkBackground: Boolean = false) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        LogoMark(size = markSize)
        Spacer(Modifier.width(12.dp))
        Column {
            Text(
                text = buildAnnotatedString {
                    withStyle(
                        SpanStyle(color = if (darkBackground) Color.White else BrandMaroon),
                    ) { append("Food") }
                    withStyle(
                        SpanStyle(color = if (darkBackground) Color(0xFFFB923C) else BrandOrange),
                    ) { append("Buzz") }
                },
                fontSize = 23.sp,
                fontWeight = FontWeight.ExtraBold,
            )
            if (subtitle != null) {
                Text(
                    subtitle,
                    fontSize = 12.sp,
                    color = if (darkBackground) {
                        Color(0xFFD8CFC7)
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                )
            }
        }
    }
}

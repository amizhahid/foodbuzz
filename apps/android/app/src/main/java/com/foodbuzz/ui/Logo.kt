package com.foodbuzz.ui

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.progressSemantics
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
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

/** Keep the mark still while a small wave of light indicates workspace discovery. */
@Composable
internal fun WorkspaceLoadingScreen() {
    val phase = rememberInfiniteTransition(label = "workspace").animateFloat(
        initialValue = 0f, targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1200, easing = LinearEasing)),
        label = "gold wave",
    )
    val loading = stringResource(R.string.msg_loading)
    Box(
        Modifier.fillMaxSize().background(Color(0xFF780020)).navigationBarsPadding(),
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.size(360.dp).background(Brush.radialGradient(
            listOf(Color(0xFFAC1635), Color(0x00780020)),
        )))
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            LogoMark(size = 108.dp)
            Spacer(Modifier.height(22.dp))
            Canvas(
                Modifier.size(44.dp, 14.dp).progressSemantics()
                    .semantics { contentDescription = loading },
            ) {
                repeat(3) { i ->
                    val t = (phase.value + 1f - i * 0.14f) % 1f
                    val lift = kotlin.math.sin(Math.PI * (t / 0.55f).coerceAtMost(1f)).toFloat()
                    drawCircle(
                        color = Color(0xFFFFC24B).copy(alpha = 0.55f + lift * 0.45f),
                        radius = (3f + lift * 0.6f).dp.toPx(),
                        center = Offset(center.x + ((i - 1) * 14).dp.toPx(), center.y + (2f - lift * 5f).dp.toPx()),
                    )
                }
            }
        }
    }
}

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
            contentDescription = tr(R.string.msg_foodbuzz_logo, "FoodBuzz logo"),
            contentScale = androidx.compose.ui.layout.ContentScale.Crop,
            modifier = Modifier.size(size),
        )
    }
}


package com.foodbuzz.ui

import com.foodbuzz.R
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Locale

/** One-decimal rating formatting shared by every restaurant surface. */
fun formatRating(ratingAvg: Double): String =
    if (ratingAvg.isNaN() || ratingAvg.isInfinite()) "0.0"
    else String.format(Locale.US, "%.1f", ratingAvg)

/**
 * THE shared rating row for every restaurant card/screen: fixed 18dp
 * height so card layouts never shift whether or not reviews exist.
 * Always renders star + numeric average + review count
 * (e.g. "★ 4.7 (9 reviews)" / "★ 0.0 (0 reviews)").
 */
@Composable
fun RatingRow(
    ratingAvg: Double,
    ratingCount: Int,
    modifier: Modifier = Modifier,
    showCount: Boolean = true,
    starTint: Color = BrandGold,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier.height(18.dp),
    ) {
        FoodBuzzIcon(FoodBuzzIcons.Star, tint = starTint, size = 13.dp)
        Spacer(Modifier.width(3.dp))
        Text(
            if (showCount) tr(R.string.msg_1_2_reviews_1397, "%1\$s (%2\$s reviews)", formatRating(ratingAvg), ratingCount) else formatRating(ratingAvg),
            fontSize = 12.5.sp,
            fontWeight = FontWeight.SemiBold,
            color = BuzzInk,
            maxLines = 1,
        )
    }
}

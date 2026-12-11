package com.foodbuzz.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.foodbuzz.data.ApiClient
import com.foodbuzz.data.RemoteAnnouncement

/**
 * Server-driven announcement banner (remote-config `announcement`).
 * Data-only: message + optional image + whitelisted theme color.
 * Only ever shown in FoodBuzz Next when the published config enables it.
 */
@Composable
fun AnnouncementBanner(
    announcement: RemoteAnnouncement,
    colorHex: String = "#780020",
    modifier: Modifier = Modifier,
) {
    val parsed = runCatching { Color(android.graphics.Color.parseColor(colorHex)) }.getOrElse { Maroon }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(Brush.horizontalGradient(listOf(parsed, Color(0xFF390014))))
            .padding(horizontal = 14.dp, vertical = 12.dp),
    ) {
        val image = ApiClient.absoluteImageUrl(announcement.imageUrl)
        if (image != null) {
            AsyncImage(
                model = image,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.size(44.dp).clip(RoundedCornerShape(12.dp)),
            )
            Spacer(Modifier.width(12.dp))
        } else {
            Box(
                modifier = Modifier.size(36.dp).clip(RoundedCornerShape(12.dp))
                    .background(Color.White.copy(alpha = 0.16f)),
                contentAlignment = Alignment.Center,
            ) {
                FoodBuzzIcon(FoodBuzzIcons.Bell, tint = BrandGold, size = 20.dp)
            }
            Spacer(Modifier.width(12.dp))
        }
        Text(
            announcement.message,
            fontSize = 13.5.sp,
            fontWeight = FontWeight.SemiBold,
            color = Color.White,
            lineHeight = 18.sp,
            modifier = Modifier.weight(1f),
        )
        Spacer(Modifier.height(0.dp))
    }
}

/** Parses a validated theme hex token (#RRGGBB) with a safe fallback. */
fun themeColor(hex: String?, fallback: Color): Color =
    if (hex.isNullOrBlank()) fallback
    else runCatching { Color(android.graphics.Color.parseColor(hex)) }.getOrElse { fallback }

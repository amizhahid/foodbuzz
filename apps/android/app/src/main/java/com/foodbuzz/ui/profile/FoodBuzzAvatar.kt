package com.foodbuzz.ui.profile

import com.foodbuzz.ui.tr
import com.foodbuzz.R
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.foodbuzz.data.ApiClient
import com.foodbuzz.ui.FoodBuzzIcon
import com.foodbuzz.ui.FoodBuzzIcons
import com.foodbuzz.ui.Maroon

/**
 * THE shared avatar for every workspace (customer header, account,
 * partner/rider/admin header cards, profile settings). Renders the
 * uploaded profile photo when present; otherwise the initial letter
 * (or [fallbackIcon]) — the fallback stays underneath the photo so a
 * slow/failed load never shows an empty circle.
 */
@Composable
fun FoodBuzzAvatar(
    avatarUrl: String?,
    name: String?,
    modifier: Modifier = Modifier,
    size: Dp = 48.dp,
    fallbackIcon: Int? = null,
    background: Color = Color(0xFFF8EFD9),
    foreground: Color = Maroon,
) {
    val initial = name?.trim()?.take(1)?.uppercase()
    Box(
        modifier = modifier.size(size).clip(CircleShape).background(background),
        contentAlignment = Alignment.Center,
    ) {
        if (!initial.isNullOrBlank()) {
            Text(
                initial,
                color = foreground,
                fontSize = (size.value * 0.42f).sp,
                fontWeight = FontWeight.ExtraBold,
            )
        } else {
            FoodBuzzIcon(
                fallbackIcon ?: FoodBuzzIcons.Person,
                contentDescription = tr(R.string.msg_profile_avatar, "Profile avatar"),
                tint = foreground,
                size = size * 0.55f,
            )
        }
        if (!avatarUrl.isNullOrBlank()) {
            AsyncImage(
                model = ApiClient.absoluteImageUrl(avatarUrl),
                contentDescription = tr(R.string.msg_profile_photo, "Profile photo"),
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

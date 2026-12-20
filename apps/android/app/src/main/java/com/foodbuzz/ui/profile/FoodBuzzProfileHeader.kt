package com.foodbuzz.ui.profile

import androidx.compose.ui.res.stringResource
import com.foodbuzz.ui.tr
import com.foodbuzz.R
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.foodbuzz.ui.FoodBuzzIcon
import com.foodbuzz.ui.FoodBuzzIcons
import com.foodbuzz.ui.Maroon

/**
 * Shared profile identity card (avatar + name + email + role chip +
 * verification state). Used by the customer Account screen and the
 * profile-settings surface in every workspace.
 */
@Composable
fun FoodBuzzProfileHeader(
    profile: ProfileUi,
    modifier: Modifier = Modifier,
    trailing: @Composable () -> Unit = {},
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(Color.White)
            .padding(14.dp),
    ) {
        FoodBuzzAvatar(
            avatarUrl = profile.avatarUrl,
            name = profile.displayName.ifBlank { profile.email },
            size = 56.dp,
        )
        Spacer(Modifier.width(14.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(profile.displayLabel, fontSize = 17.sp, fontWeight = FontWeight.ExtraBold, color = Color(0xFF24132F), maxLines = 1)
            Text(profile.email, fontSize = 13.sp, color = Color(0xFF756B78), maxLines = 1)
            Spacer(Modifier.width(0.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(Color(0xFFFDECEC))
                        .padding(horizontal = 9.dp, vertical = 3.dp),
                ) {
                    Text(roleLabel(profile.role), fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Color(0xFF780020))
                }
                if (profile.emailVerified) {
                    Spacer(Modifier.width(8.dp))
                    FoodBuzzIcon(FoodBuzzIcons.Check, tint = Color(0xFF15803D), size = 13.dp)
                    Spacer(Modifier.width(3.dp))
                    Text(stringResource(R.string.msg_email_verified), fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, color = Color(0xFF15803D))
                }
                if (profile.riderVerified == true) {
                    Spacer(Modifier.width(8.dp))
                    FoodBuzzIcon(FoodBuzzIcons.Shield, tint = Maroon, size = 13.dp)
                    Spacer(Modifier.width(3.dp))
                    Text(stringResource(R.string.msg_verified_rider), fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, color = Color(0xFF780020))
                }
            }
        }
        trailing()
    }
}

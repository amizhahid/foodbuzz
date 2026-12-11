package com.foodbuzz.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * First-run location explainer (foodpanda-style): explains why location is
 * asked for before the system permission dialog appears. Shown once per
 * install (flag persisted by the caller).
 */
@Composable
fun LocationExplainer(onContinue: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(28.dp),
    ) {
        Spacer(Modifier.height(36.dp))
        Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            LogoMark(size = 110.dp)
        }
        Spacer(Modifier.height(36.dp))
        Text(
            "Allow location access on the next screen for:",
            fontSize = 21.sp,
            fontWeight = FontWeight.ExtraBold,
            lineHeight = 27.sp,
        )
        Spacer(Modifier.height(24.dp))
        Row(verticalAlignment = Alignment.Top) {
            FoodBuzzIcon(FoodBuzzIcons.Pin, tint = Maroon, size = 26.dp)
            Spacer(Modifier.width(14.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text("Searching the best restaurants and shops near you", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, lineHeight = 21.sp)
                Text("So we only show places that can actually deliver to you.", fontSize = 13.sp, color = androidx.compose.material3.MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Spacer(Modifier.height(20.dp))
        Row(verticalAlignment = Alignment.Top) {
            FoodBuzzIcon(FoodBuzzIcons.Scooter, tint = Maroon, size = 26.dp)
            Spacer(Modifier.width(14.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text("Receiving more accurate and faster delivery", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, lineHeight = 21.sp)
                Text("Your rider's live location helps us estimate arrival times.", fontSize = 13.sp, color = androidx.compose.material3.MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Spacer(Modifier.weight(1f))
        Button(
            onClick = onContinue,
            colors = ButtonDefaults.buttonColors(containerColor = PandaPink),
            shape = androidx.compose.foundation.shape.RoundedCornerShape(14.dp),
            modifier = Modifier.fillMaxWidth().height(54.dp),
        ) {
            Text("Continue", fontSize = 16.sp, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.height(10.dp))
        Text(
            "You can also set your pin manually at checkout.",
            fontSize = 12.5.sp,
            color = androidx.compose.material3.MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.align(Alignment.CenterHorizontally),
        )
    }
}

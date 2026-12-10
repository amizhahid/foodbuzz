package com.foodbuzz.ui.profile

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.foodbuzz.ui.FoodBuzzIcon
import com.foodbuzz.ui.FoodBuzzIcons
import com.foodbuzz.ui.Maroon
import java.io.ByteArrayOutputStream

/**
 * THE shared image picker (gallery + camera) for profile photos and
 * restaurant branding — one picker, one downscale/compress path, and
 * uploads go through the single [com.foodbuzz.data.ApiClient] multipart
 * helper. Returns JPEG bytes (max 1024px, quality 82) to [onImage].
 */
@Composable
fun FoodBuzzImagePicker(
    onImage: (bytes: ByteArray, mime: String) -> Unit,
    modifier: Modifier = Modifier,
    galleryLabel: String = "Gallery",
    cameraLabel: String = "Camera",
) {
    val context = LocalContext.current
    val galleryLauncher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        uri?.let { bytesFromUri(context, it)?.let { bytes -> onImage(bytes, "image/jpeg") } }
    }
    val cameraLauncher = rememberLauncherForActivityResult(ActivityResultContracts.TakePicturePreview()) { bmp: Bitmap? ->
        bmp?.let { bytesFromBitmap(it)?.let { bytes -> onImage(bytes, "image/jpeg") } }
    }

    Row(modifier = modifier, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .clip(RoundedCornerShape(999.dp))
                .background(Maroon)
                .clickable { galleryLauncher.launch("image/*") }
                .padding(horizontal = 14.dp, vertical = 9.dp),
        ) {
            FoodBuzzIcon(FoodBuzzIcons.ImageIcon, tint = Color.White, size = 16.dp)
            Spacer(Modifier.width(6.dp))
            Text(galleryLabel, fontSize = 13.sp, fontWeight = FontWeight.Bold, color = Color.White)
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .clip(RoundedCornerShape(999.dp))
                .background(Color.White)
                .border(1.dp, Color(0xFFF0E2D6), RoundedCornerShape(999.dp))
                .clickable { cameraLauncher.launch(null) }
                .padding(horizontal = 14.dp, vertical = 9.dp),
        ) {
            FoodBuzzIcon(FoodBuzzIcons.Camera, tint = Maroon, size = 16.dp)
            Spacer(Modifier.width(6.dp))
            Text(cameraLabel, fontSize = 13.sp, fontWeight = FontWeight.Bold, color = Color(0xFF24132F))
        }
    }
}

private fun bytesFromUri(context: Context, uri: Uri): ByteArray? {
    val bitmap = context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it) }
        ?: return null
    return bytesFromBitmap(bitmap)
}

private fun bytesFromBitmap(source: Bitmap): ByteArray? {
    val maxDim = 1024
    val scaled = if (source.width > maxDim || source.height > maxDim) {
        val scale = maxDim.toFloat() / maxOf(source.width, source.height)
        Bitmap.createScaledBitmap(
            source,
            (source.width * scale).toInt().coerceAtLeast(1),
            (source.height * scale).toInt().coerceAtLeast(1),
            true,
        )
    } else {
        source
    }
    val out = ByteArrayOutputStream()
    return if (scaled.compress(Bitmap.CompressFormat.JPEG, 82, out)) out.toByteArray() else null
}

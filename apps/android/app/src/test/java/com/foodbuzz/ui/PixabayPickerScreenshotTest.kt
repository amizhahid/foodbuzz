package com.foodbuzz.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import app.cash.paparazzi.DeviceConfig
import app.cash.paparazzi.Paparazzi
import com.foodbuzz.data.PixabayImage
import org.junit.Rule
import org.junit.Test

/** Pixabay picker content render (pure state-in; no network in Paparazzi). */
class PixabayPickerScreenshotTest {
    @get:Rule
    val paparazzi = Paparazzi(deviceConfig = DeviceConfig.PIXEL_6.copy(screenHeight = 2400))

    @Test
    fun pickerWithResults() {
        val results = listOf(
            PixabayImage(1, "", "", "https://pixabay.com/photos/a-1/", "chefana", 6000, 4000),
            PixabayImage(2, "", "", "https://pixabay.com/photos/b-2/", "foodlens", 5472, 3648),
            PixabayImage(3, "", "", "https://pixabay.com/photos/c-3/", "dhakakitchen", 5000, 3333),
            PixabayImage(4, "", "", "https://pixabay.com/photos/d-4/", "biryanibros", 6000, 3376),
        )
        paparazzi.snapshot {
            MaterialTheme(colorScheme = lightColorScheme(primary = Color(0xFF780020))) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(CreamBg)
                        .padding(16.dp),
                    contentAlignment = Alignment.TopCenter,
                ) {
                    PixabayPickerContent(
                        query = "chicken biryani",
                        onQueryChange = {},
                        onSearch = {},
                        results = results,
                        selectedId = 2L,
                        onSelect = {},
                        loading = false,
                        loadingMore = false,
                        error = null,
                        canLoadMore = true,
                        onLoadMore = {},
                        onCancel = {},
                        confirming = false,
                        confirmEnabled = true,
                        onConfirm = {},
                    )
                }
            }
        }
    }
}

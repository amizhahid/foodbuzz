package com.foodbuzz.ui

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import app.cash.paparazzi.DeviceConfig
import app.cash.paparazzi.Paparazzi
import org.junit.Rule
import org.junit.Test

/**
 * Renders the support centre with an empty offline fixture.
 */
class SupportScreenshotTest {
    @get:Rule
    val paparazzi = Paparazzi(deviceConfig = DeviceConfig.PIXEL_6.copy(screenHeight = 2400))

    @Test
    fun supportCenterInitial() {
        paparazzi.snapshot {
            MaterialTheme(colorScheme = lightColorScheme(primary = Color(0xFF780020))) {
                androidx.compose.foundation.layout.Column(
                    modifier = Modifier.fillMaxSize(),
                ) {
                    SupportCenterScreen(onBack = {}, initialOrderId = null, fetchTickets = { emptyList() })
                }
            }
        }
    }
}

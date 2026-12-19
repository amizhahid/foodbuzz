package com.foodbuzz.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import app.cash.paparazzi.DeviceConfig
import app.cash.paparazzi.Paparazzi
import org.junit.Rule
import org.junit.Test

/**
 * Regression renders for the registration "I'm joining as" cards: all three
 * must share identical width/height with aligned top/bottom edges,
 * regardless of subtitle wrapping or which card is selected.
 */
class RegisterRoleCardsScreenshotTest {
    @get:Rule
    val paparazzi = Paparazzi(deviceConfig = DeviceConfig.PIXEL_6.copy(screenHeight = 1200))

    @Test
    fun restaurantSelected() {
        paparazzi.snapshot {
            MaterialTheme(colorScheme = lightColorScheme(primary = Color(0xFF780020))) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(CreamBg)
                        .padding(24.dp),
                ) {
                    RegisterRoleCards(role = RegisterRole.Restaurant, onRole = {})
                }
            }
        }
    }

    @Test
    fun customerSelected() {
        paparazzi.snapshot {
            MaterialTheme(colorScheme = lightColorScheme(primary = Color(0xFF780020))) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(CreamBg)
                        .padding(24.dp),
                ) {
                    RegisterRoleCards(role = RegisterRole.Customer, onRole = {})
                }
            }
        }
    }
}

class RegisterRoleCardsSmallScreenshotTest {
    @get:Rule
    val paparazzi = Paparazzi(deviceConfig = DeviceConfig.PIXEL_6.copy(screenWidth = 840, screenHeight = 1200))

    @Test
    fun restaurantSelectedSmall() {
        paparazzi.snapshot {
            MaterialTheme(colorScheme = lightColorScheme(primary = Color(0xFF780020))) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(CreamBg)
                        .padding(24.dp),
                ) {
                    RegisterRoleCards(role = RegisterRole.Restaurant, onRole = {})
                }
            }
        }
    }
}

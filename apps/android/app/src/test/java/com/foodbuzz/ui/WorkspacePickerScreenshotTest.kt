package com.foodbuzz.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import app.cash.paparazzi.DeviceConfig
import app.cash.paparazzi.Paparazzi
import com.foodbuzz.WorkspacePicker
import org.junit.Rule
import org.junit.Test

/**
 * Workspace-picker visibility by backend-probed capability:
 * customer = Order Food only; rider = + Rider Panel; business owner =
 * + Business Partner; admin sees Admin as before. Regression renders.
 */
class WorkspacePickerScreenshotTest {
    @get:Rule
    val paparazzi = Paparazzi(deviceConfig = DeviceConfig.PIXEL_6.copy(screenHeight = 2200))

    @androidx.compose.runtime.Composable
    private fun picker(hasRider: Boolean, hasPartner: Boolean, isAdmin: Boolean) {
        WorkspacePicker(
            email = "owner@foodbuzz.dev",
            probing = false,
            hasRider = hasRider,
            hasPartner = hasPartner,
            isAdmin = isAdmin,
            onOpen = {},
            onLogout = {},
        )
    }

    @Test
    fun customerOnly() {
        paparazzi.snapshot {
            MaterialTheme(colorScheme = lightColorScheme(primary = Color(0xFF780020))) {
                picker(hasRider = false, hasPartner = false, isAdmin = false)
            }
        }
    }

    @Test
    fun riderAccount() {
        paparazzi.snapshot {
            MaterialTheme(colorScheme = lightColorScheme(primary = Color(0xFF780020))) {
                picker(hasRider = true, hasPartner = false, isAdmin = false)
            }
        }
    }

    @Test
    fun businessPartnerAccount() {
        paparazzi.snapshot {
            MaterialTheme(colorScheme = lightColorScheme(primary = Color(0xFF780020))) {
                picker(hasRider = false, hasPartner = true, isAdmin = false)
            }
        }
    }

    @Test
    fun allCapabilities() {
        paparazzi.snapshot {
            MaterialTheme(colorScheme = lightColorScheme(primary = Color(0xFF780020))) {
                picker(hasRider = true, hasPartner = true, isAdmin = true)
            }
        }
    }
}

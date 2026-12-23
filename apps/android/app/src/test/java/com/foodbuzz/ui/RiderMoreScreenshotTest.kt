package com.foodbuzz.ui

import androidx.compose.ui.platform.LocalContext
import app.cash.paparazzi.DeviceConfig
import app.cash.paparazzi.Paparazzi
import com.foodbuzz.R
import com.foodbuzz.data.RiderInfo
import org.junit.After
import org.junit.Rule
import org.junit.Test

class RiderMoreScreenshotTest {
    @get:Rule val paparazzi = Paparazzi(
        deviceConfig = DeviceConfig.PIXEL_6.copy(screenHeight = 2200),
    )

    @After fun resetResources() { displayResources = null }

    @Test fun moreEditingVehicle() = paparazzi.snapshot("more-vehicle-editing") {
        displayResources = LocalContext.current.resources
        check(LocalContext.current.getString(R.string.rider_edit_vehicle) == "Edit vehicle")
        FoodBuzzTheme {
            RiderMoreContent(
                email = "rider@example.com",
                current = RiderInfo("r1", "Motorbike", "Old-123", false, true, true),
                onLogout = {},
                onSwitchWorkspace = {},
                onRefresh = {},
                onSaveVehicle = { _, _ -> },
                onBackToHome = {},
                initialEditing = true,
            )
        }
    }
}

class BanglaRiderMoreScreenshotTest {
    @get:Rule val paparazzi = Paparazzi(
        deviceConfig = DeviceConfig.PIXEL_6.copy(
            screenHeight = 2200, locale = "bn", fontScale = 1.1f,
        ),
    )

    @After fun resetResources() { displayResources = null }

    @Test fun moreEditingVehicleBangla() = paparazzi.snapshot("more-vehicle-editing-bn") {
        displayResources = LocalContext.current.resources
        check(LocalContext.current.getString(R.string.rider_edit_vehicle) == "যানবাহন পরিবর্তন করুন")
        FoodBuzzTheme {
            RiderMoreContent(
                email = "rider@example.com",
                current = RiderInfo("r1", "Motorbike", "Old-123", false, true, true),
                onLogout = {},
                onSwitchWorkspace = {},
                onRefresh = {},
                onSaveVehicle = { _, _ -> },
                onBackToHome = {},
                initialEditing = true,
            )
        }
    }
}

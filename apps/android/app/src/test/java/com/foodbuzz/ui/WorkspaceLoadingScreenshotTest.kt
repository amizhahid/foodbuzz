package com.foodbuzz.ui

import app.cash.paparazzi.DeviceConfig
import app.cash.paparazzi.Paparazzi
import org.junit.Rule
import org.junit.Test

class WorkspaceLoadingScreenshotTest {
    @get:Rule val paparazzi = Paparazzi(deviceConfig = DeviceConfig.PIXEL_6)

    @Test fun workspaceLoading() {
        paparazzi.snapshot { WorkspaceLoadingScreen() }
    }
}

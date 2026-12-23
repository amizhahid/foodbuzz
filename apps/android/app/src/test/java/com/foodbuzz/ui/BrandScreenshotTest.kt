package com.foodbuzz.ui

import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.core.app.ActivityOptionsCompat
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.cash.paparazzi.DeviceConfig
import app.cash.paparazzi.Paparazzi
import com.foodbuzz.R
import org.junit.Rule
import org.junit.Test

class BrandScreenshotTest {
    @get:Rule val paparazzi = Paparazzi(deviceConfig = DeviceConfig.PIXEL_6)

    @Test fun signIn() = renderSignIn(false)
    @Test fun guestCheckout() = renderSignIn(true)

    private fun renderSignIn(checkout: Boolean) {
        // Registration's permission launcher is registered even on the login tab.
        val owner = object : ActivityResultRegistryOwner {
            override val activityResultRegistry = object : ActivityResultRegistry() {
                override fun <I, O> onLaunch(
                    requestCode: Int, contract: ActivityResultContract<I, O>, input: I, options: ActivityOptionsCompat?,
                ) = error("Rendering sign-in must not request permissions")
            }
        }
        paparazzi.snapshot {
            val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
            val back = object : androidx.activity.OnBackPressedDispatcherOwner {
                override val lifecycle = lifecycle
                override val onBackPressedDispatcher = androidx.activity.OnBackPressedDispatcher()
            }
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides owner,
                androidx.activity.compose.LocalOnBackPressedDispatcherOwner provides back) {
                FoodBuzzTheme { LoginScreen("FoodBuzz", checkout, if (checkout) ({}) else null) {} }
            }
        }
    }
    @Test fun onboarding() = paparazzi.snapshot { FoodBuzzTheme { Surface(color = CreamBg) { LocationExplainer {} } } }
    @Test fun discoveryAndPayment() = paparazzi.snapshot { BrandControls() }
}

class BanglaBrandScreenshotTest {
    @get:Rule val paparazzi = Paparazzi(
        deviceConfig = DeviceConfig.PIXEL_6.copy(screenWidth = 840, screenHeight = 2240, locale = "bn", fontScale = 1.15f),
    )

    @org.junit.After fun resetResources() { displayResources = null }

    @Test fun compactBanglaControls() = paparazzi.snapshot {
        displayResources = androidx.compose.ui.platform.LocalContext.current.resources
        check(stringResource(R.string.app_name) == "FoodBuzz")
        check(stringResource(R.string.msg_your_food_delivery_platform) == "Your Food Delivery Platform")
        check(BrandSlogan == "GOOD FOOD, GOOD MOOD")
        check(formatTaka(35050) == "৳৩৫০.৫০")
        check(stringResource(R.string.payment) == "পেমেন্ট")
        BrandControls()
    }
}

@Composable
private fun BrandControls() {
    FoodBuzzTheme {
        check(MaterialTheme.colorScheme.primary == Maroon)
        Column(Modifier.fillMaxSize().background(CreamBg).padding(16.dp), verticalArrangement = Arrangement.spacedBy(Buzz.gap)) {
            FoodBuzzBanner(dinner = false)
            FoodBuzzBanner(dinner = true)
            SectionHeading(FoodBuzzIcons.Wallet, stringResource(R.string.payment))
            BuzzOption("cod", stringResource(R.string.cash), stringResource(R.string.cash_info), "cod") {}
            FoodBuzzPrimaryButton(stringResource(R.string.place) + " • " + formatTaka(35050), {})
            OrderBadge("preparing")
            OrderBadge("on_the_way")
            OrderBadge("delivered")
            BuzzNotice(stringResource(R.string.order_placed), success = true)
        }
    }
}

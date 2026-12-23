package com.foodbuzz.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/**
 * Regression tests for the homepage "null" location label: JSON-null fields
 * round-tripped through org.json can surface as the literal strings
 * "null"/"undefined"; the header must never display them.
 */
class DeliveryLocationLabelTest {

    private fun address(label: String?, area: String?, text: String) = Address(
        id = "a1",
        label = label,
        addressText = text,
        area = area,
        lat = 23.24,
        lng = 90.67,
        isDefault = true,
    )

    @Test
    fun guestPickerOffersDeviceCoordinatesUntilGuestChoosesAPin() {
        val device = DeliveryLocationState(deviceLat = 23.21, deviceLng = 90.69)
        assertEquals(23.21 to 90.69, device.guestPickerPin)
        val chosen = 23.22 to 90.71
        assertEquals(chosen, device.copy(guestPin = chosen).guestPickerPin)
    }

    @Test
    fun guestPickerNeverConfirmsFallbackCityPartialFixOrAccountAddress() {
        assertEquals(null, DeliveryLocationState().guestPickerPin)
        val partial = DeliveryLocationState(deviceLat = 23.21, selectedAddress = address("Home", null, "Road 5"))
        assertEquals(null, partial.guestPickerPin)
    }

    @Test
    fun literalNullLabelFallsBackToArea() {
        val state = DeliveryLocationState(selectedAddress = address("null", "Chandpur", "House 12, Road 5"))
        assertEquals("Chandpur", state.label)
        assertEquals("Chandpur", state.effectiveArea)
    }

    @Test
    fun literalNullLabelAndAreaFallBackToAddressText() {
        val state = DeliveryLocationState(selectedAddress = address("null", "undefined", "House 12, Road 5"))
        assertEquals("House 12, Road 5", state.label)
    }

    @Test
    fun undefinedLabelFallsBackToAddressText() {
        val state = DeliveryLocationState(selectedAddress = address("undefined", null, "Road 5, Chandpur"))
        assertEquals("Road 5, Chandpur", state.label)
    }

    @Test
    fun realLabelWins() {
        val state = DeliveryLocationState(selectedAddress = address("Home", "Chandpur", "House 12"))
        assertEquals("Home", state.label)
    }

    @Test
    fun noAddressNoDeviceShowsPrompt() {
        assertEquals("Select your location", DeliveryLocationState().label)
    }

    @Test
    fun deviceFixOnlyShowsCurrentLocation() {
        val state = DeliveryLocationState(deviceLat = 23.24, deviceLng = 90.67)
        assertEquals("Current location", state.label)
    }

    @Test
    fun labelIsNeverNullLiteral() {
        val cases = listOf(
            DeliveryLocationState(selectedAddress = address("null", "null", "null")),
            DeliveryLocationState(selectedAddress = address(null, null, "")),
            DeliveryLocationState(),
        )
        cases.forEach { state ->
            assertFalse(state.label.equals("null", ignoreCase = true))
            assertFalse(state.label.equals("undefined", ignoreCase = true))
            assertFalse(state.label.isBlank())
        }
    }
}

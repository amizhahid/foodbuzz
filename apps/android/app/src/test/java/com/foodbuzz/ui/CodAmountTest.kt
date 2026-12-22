package com.foodbuzz.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CodAmountTest {
    @Test fun preservesPoishaInBothLanguages() {
        assertEquals(50005, depositPoisha("৫০০.০৫"))
        assertEquals(29, depositPoisha("0.29"))
        assertEquals(100_000_000, depositPoisha("1000000"))
    }

    @Test fun rejectsRoundingAndOutOfRangeAmounts() {
        for (input in listOf("0", "-5", "5.001", "1e4", "1000000.01", "99999999999", "5,00", "")) {
            assertNull(input, depositPoisha(input))
        }
    }
}

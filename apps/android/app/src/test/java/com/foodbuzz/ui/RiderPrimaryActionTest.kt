package com.foodbuzz.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Shared-processing action mapping for the Rider Panel: the assigned
 * rider drives the same lifecycle the restaurant drives (prep actions
 * included), one primary action per status.
 */
class RiderPrimaryActionTest {

    @Test
    fun prepActionsMapToSharedTransitions() {
        assertEquals("accept", riderPrimaryAction("placed"))
        assertEquals("preparing", riderPrimaryAction("accepted"))
        assertEquals("ready", riderPrimaryAction("preparing"))
    }

    @Test
    fun deliveryActionsUnchanged() {
        assertEquals("pickup", riderPrimaryAction("ready"))
        assertEquals("on-the-way", riderPrimaryAction("picked_up"))
        assertEquals("deliver", riderPrimaryAction("on_the_way"))
    }

    @Test
    fun terminalAndUnknownStatusesHaveNoAction() {
        assertNull(riderPrimaryAction("delivered"))
        assertNull(riderPrimaryAction("cancelled"))
        assertNull(riderPrimaryAction("rejected"))
        assertNull(riderPrimaryAction("something_else"))
    }
}

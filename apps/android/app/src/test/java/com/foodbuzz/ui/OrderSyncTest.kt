package com.foodbuzz.ui

import com.foodbuzz.data.Order
import com.foodbuzz.data.ParentBundle
import com.foodbuzz.data.ParentInfo
import com.foodbuzz.data.ParentSubMeta
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

private fun fakeOrder(
    id: String = "o1",
    status: String = "placed",
    paymentStatus: String = "cod_due",
    parentOrderId: String? = null,
) = Order(
    id = id, orderCode = "FB-$id", status = status, paymentMethod = "cod",
    paymentStatus = paymentStatus, deliveryType = "platform", restaurantName = "R",
    customerName = null, customerPhone = null, addressText = null, lat = null, lng = null,
    subtotalPoisha = 10000, discountPoisha = 0, deliveryFeePoisha = 4500, totalPoisha = 14500,
    promoCode = null, scheduledAt = null, riderId = null, restaurantRiderName = null,
    restaurantRiderPhone = null, items = emptyList(), events = emptyList(),
    paymentClaim = null, placedAt = 1L, parentOrderId = parentOrderId,
)

private fun fakeSub(id: String, status: String, paymentStatus: String = "cod_due") = ParentSubMeta(
    id = id, orderCode = "FB-$id", businessId = "biz-$id", businessType = "restaurant",
    businessName = "Biz $id", pickupAddress = null, pickupLat = null, pickupLng = null,
    pickupSequence = 1, status = status, subtotalPoisha = 10000, discountPoisha = 0,
    totalPoisha = 10000, paymentStatus = paymentStatus, items = emptyList(),
)

private fun fakeBundle(
    parentStatus: String,
    subs: List<ParentSubMeta>,
    subOrders: List<Order> = emptyList(),
) = ParentBundle(
    order = fakeOrder(id = "parent-1", status = parentStatus, parentOrderId = "parent-1"),
    parent = ParentInfo(
        id = "parent-1", orderCode = "FB-parent-1", status = parentStatus,
        subtotalPoisha = 10000, discountPoisha = 0, deliveryFeePoisha = 4500,
        totalPoisha = 14500, promoCode = null, paymentMethod = "cod",
        paymentStatus = "cod_due", riderId = "rider-1", routeDistanceKm = null,
        placedAt = 1L, subs = subs,
    ),
    subOrders = subOrders,
)

/**
 * Phase 11 order synchronization: poll cadences, lifecycle classifier,
 * single-flight/latest-wins gate, and local parent-bundle application.
 */
class OrderSyncTest {

    // ── Cadences ────────────────────────────────────────────────────────

    @Test
    fun pollCadencesAreTenSecondsAndSevenForGps() {
        assertEquals(10_000L, ORDER_STATUS_POLL_MS)
        assertEquals(10_000L, PARTNER_ORDERS_POLL_MS)
        assertEquals(7_000L, ORDER_TRACKING_POLL_MS)
    }

    // ── Status classifier ───────────────────────────────────────────────

    @Test
    fun pollableStatusesKeepPolling() {
        for (s in listOf("placed", "accepted", "preparing", "ready", "picked_up", "on_the_way")) {
            assertTrue("$s must poll", isPollableOrderStatus(s))
            assertFalse("$s must not be terminal", isTerminalOrderStatus(s))
        }
    }

    @Test
    fun terminalStatusesStopPolling() {
        for (s in listOf("delivered", "cancelled", "rejected")) {
            assertTrue("$s must be terminal", isTerminalOrderStatus(s))
            assertFalse("$s must not poll", isPollableOrderStatus(s))
        }
    }

    @Test
    fun nullAndUnknownStatusesNeitherPollNorTerminate() {
        assertFalse(isPollableOrderStatus(null))
        assertFalse(isTerminalOrderStatus(null))
        assertFalse(isPollableOrderStatus("something_else"))
        assertFalse(isTerminalOrderStatus("something_else"))
        assertFalse(isPollableOrderStatus(""))
    }

    // ── OrderSyncGate ───────────────────────────────────────────────────

    @Test
    fun gateAllowsOnlyOneFlightAtATime() {
        val gate = OrderSyncGate()
        val t1 = gate.tryBegin()
        assertNotNull(t1)
        assertNull("second concurrent begin must be refused", gate.tryBegin())
        gate.finish(t1!!)
        val t2 = gate.tryBegin()
        assertNotNull("slot frees after finish", t2)
        gate.finish(t2!!)
    }

    @Test
    fun gateDiscardsFetchStartedBeforeLocalUpdate() {
        val gate = OrderSyncGate()
        val t1 = gate.tryBegin()!!
        assertTrue(gate.isCurrent(t1))
        gate.noteLocalUpdate()
        assertFalse("pre-mutation fetch must be stale", gate.isCurrent(t1))
        gate.finish(t1)
        val t2 = gate.tryBegin()!!
        assertTrue(gate.isCurrent(t2))
        gate.finish(t2)
    }

    @Test
    fun gateSupersedeInvalidatesPreviousAndStaleFinishKeepsSlot() {
        val gate = OrderSyncGate()
        val t1 = gate.tryBegin()!!
        val t2 = gate.tryBegin(supersede = true)!!
        assertNotEquals(t1, t2)
        assertFalse(gate.isCurrent(t1))
        assertTrue(gate.isCurrent(t2))
        gate.finish(t1) // stale finish must not release the new flight
        assertNull(gate.tryBegin())
        gate.finish(t2)
        assertNotNull(gate.tryBegin())
    }

    @Test
    fun gateGenerationIsMonotonicAcrossLocalUpdates() {
        val gate = OrderSyncGate()
        val g0 = gate.currentGeneration()
        gate.noteLocalUpdate()
        gate.noteLocalUpdate()
        assertEquals(g0 + 2, gate.currentGeneration())
    }

    @Test
    fun gateExactlyOneWinnerUnderConcurrency() {
        val gate = OrderSyncGate()
        val threads = 16
        val pool = Executors.newFixedThreadPool(threads)
        val start = CountDownLatch(1)
        val done = CountDownLatch(threads)
        val winners = AtomicInteger(0)
        repeat(threads) {
            pool.submit {
                start.await()
                if (gate.tryBegin() != null) winners.incrementAndGet()
                done.countDown()
            }
        }
        start.countDown()
        assertTrue(done.await(10, TimeUnit.SECONDS))
        pool.shutdownNow()
        assertEquals(1, winners.get())
    }

    // ── derivedParentStatus (mirrors server recomputeParentStatus) ──────

    @Test
    fun parentStatusStickyOnceOnTheWayOrTerminal() {
        assertEquals("on_the_way", derivedParentStatus("on_the_way", listOf("ready", "ready")))
        assertEquals("delivered", derivedParentStatus("delivered", listOf("ready")))
        assertEquals("cancelled", derivedParentStatus("cancelled", listOf("ready")))
    }

    @Test
    fun parentStatusDerivationMatchesServerRules() {
        assertEquals("picked_up", derivedParentStatus("ready", listOf("ready", "picked_up")))
        assertEquals("ready", derivedParentStatus("preparing", listOf("ready", "ready")))
        assertEquals("preparing", derivedParentStatus("accepted", listOf("ready", "preparing")))
        assertEquals("preparing", derivedParentStatus("placed", listOf("preparing", "accepted")))
        assertEquals("accepted", derivedParentStatus("placed", listOf("accepted", "placed")))
        assertEquals("placed", derivedParentStatus("placed", listOf("placed", "placed")))
        assertEquals("cancelled", derivedParentStatus("placed", listOf("rejected", "cancelled")))
        // Rejected subs are excluded from the active derivation.
        assertEquals("ready", derivedParentStatus("preparing", listOf("ready", "rejected")))
    }

    // ── applySubOrderToBundle ───────────────────────────────────────────

    @Test
    fun subTransitionAppliesLocallyAndRederivesParent() {
        val bundle = fakeBundle(
            parentStatus = "preparing",
            subs = listOf(fakeSub("s1", "ready"), fakeSub("s2", "preparing")),
            subOrders = listOf(
                fakeOrder(id = "s1", status = "ready", parentOrderId = "parent-1"),
                fakeOrder(id = "s2", status = "preparing", parentOrderId = "parent-1"),
            ),
        )
        val updated = fakeOrder(id = "s2", status = "picked_up", parentOrderId = "parent-1")
        val result = applySubOrderToBundle(bundle, updated)

        assertEquals("picked_up", result.parent.subs.first { it.id == "s2" }.status)
        assertEquals("ready", result.parent.subs.first { it.id == "s1" }.status)
        assertEquals("picked_up", result.parent.status)
        assertEquals("picked_up", result.order.status)
        assertEquals("picked_up", result.subOrders.first { it.id == "s2" }.status)
        // Untouched bundle is not mutated.
        assertEquals("preparing", bundle.parent.status)
        assertEquals("preparing", bundle.parent.subs.first { it.id == "s2" }.status)
    }

    @Test
    fun subTransitionAllReadyRederivesReadyParent() {
        val bundle = fakeBundle(
            parentStatus = "preparing",
            subs = listOf(fakeSub("s1", "ready"), fakeSub("s2", "preparing")),
        )
        val result = applySubOrderToBundle(bundle, fakeOrder(id = "s2", status = "ready"))
        assertEquals("ready", result.parent.status)
        assertEquals("ready", result.order.status)
    }

    @Test
    fun unknownSubReturnsBundleUnchanged() {
        val bundle = fakeBundle(parentStatus = "placed", subs = listOf(fakeSub("s1", "placed")))
        assertSame(bundle, applySubOrderToBundle(bundle, fakeOrder(id = "nope", status = "ready")))
    }

    // ── applyParentOrderToBundle ────────────────────────────────────────

    @Test
    fun parentDepartAppliesLocallyWithoutTouchingSubs() {
        val bundle = fakeBundle(
            parentStatus = "picked_up",
            subs = listOf(fakeSub("s1", "picked_up"), fakeSub("s2", "picked_up")),
        )
        val updated = fakeOrder(id = "parent-1", status = "on_the_way", parentOrderId = "parent-1")
        val result = applyParentOrderToBundle(bundle, updated)
        assertEquals("on_the_way", result.parent.status)
        assertEquals("on_the_way", result.order.status)
        assertEquals("picked_up", result.parent.subs.first { it.id == "s1" }.status)
    }

    @Test
    fun parentDeliverMarksActiveSubsDeliveredAndSettlesPayment() {
        val bundle = fakeBundle(
            parentStatus = "on_the_way",
            subs = listOf(
                fakeSub("s1", "picked_up"),
                fakeSub("s2", "rejected"),
                fakeSub("s3", "delivered"),
            ),
            subOrders = listOf(
                fakeOrder(id = "s1", status = "picked_up", parentOrderId = "parent-1"),
                fakeOrder(id = "s2", status = "rejected", parentOrderId = "parent-1"),
            ),
        )
        val updated = fakeOrder(
            id = "parent-1", status = "delivered", paymentStatus = "paid", parentOrderId = "parent-1",
        )
        val result = applyParentOrderToBundle(bundle, updated)
        assertEquals("delivered", result.parent.status)
        assertEquals("paid", result.parent.paymentStatus)
        assertEquals("paid", result.order.paymentStatus)
        assertEquals("delivered", result.parent.subs.first { it.id == "s1" }.status)
        assertEquals("rejected", result.parent.subs.first { it.id == "s2" }.status)
        assertEquals("delivered", result.parent.subs.first { it.id == "s3" }.status)
        assertEquals("delivered", result.subOrders.first { it.id == "s1" }.status)
        assertEquals("rejected", result.subOrders.first { it.id == "s2" }.status)
    }

    // ── applyPartnerTransitionToOrders (L2) ─────────────────────────────

    @Test
    fun partnerTransitionActiveTerminalRemovesFromActiveBoard() {
        val board = listOf(
            fakeOrder(id = "o1", status = "on_the_way"),
            fakeOrder(id = "o2", status = "preparing"),
        )
        val next = applyPartnerTransitionToOrders(
            orders = board,
            updated = fakeOrder(id = "o1", status = "delivered"),
            wasHistoryView = false,
            showHistory = false,
        )
        assertNotNull(next)
        assertEquals(listOf("o2"), next!!.map { it.id })
    }

    @Test
    fun partnerTransitionPatchesInPlaceWithinSameView() {
        val board = listOf(fakeOrder(id = "o1", status = "placed"), fakeOrder(id = "o2", status = "preparing"))
        val activeNext = applyPartnerTransitionToOrders(
            orders = board,
            updated = fakeOrder(id = "o1", status = "accepted"),
            wasHistoryView = false,
            showHistory = false,
        )!!
        assertEquals(listOf("o1", "o2"), activeNext.map { it.id })
        assertEquals("accepted", activeNext.first { it.id == "o1" }.status)

        // History view keeps terminal orders in place (patch, not remove).
        val history = listOf(fakeOrder(id = "o1", status = "on_the_way"))
        val historyNext = applyPartnerTransitionToOrders(
            orders = history,
            updated = fakeOrder(id = "o1", status = "delivered"),
            wasHistoryView = true,
            showHistory = true,
        )!!
        assertEquals(listOf("o1"), historyNext.map { it.id })
        assertEquals("delivered", historyNext.single().status)
    }

    @Test
    fun partnerTransitionReturningAfterFilterSwitchMustReloadCurrentView() {
        // Transition started in Active view, user switched to History before
        // the response arrived: caller must reload rather than mutate History.
        val next = applyPartnerTransitionToOrders(
            orders = listOf(fakeOrder(id = "o1", status = "placed")),
            updated = fakeOrder(id = "o1", status = "delivered"),
            wasHistoryView = false,
            showHistory = true,
        )
        assertNull(next)
        // And the reverse direction.
        assertNull(
            applyPartnerTransitionToOrders(
                orders = emptyList(),
                updated = fakeOrder(id = "o1", status = "accepted"),
                wasHistoryView = true,
                showHistory = false,
            ),
        )
    }
}

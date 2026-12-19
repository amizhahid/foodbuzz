package com.foodbuzz.ui

import com.foodbuzz.data.CartBusiness
import com.foodbuzz.data.CartItem
import com.foodbuzz.data.CartState
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Regression tests for the optimistic cart-quantity pipeline. Before this
 * controller, every tap on +/- awaited a full PATCH response (~600ms+ on
 * staging) with all steppers disabled, then recomposed the whole cart;
 * rapid taps were dropped or lost (stale qty + delta).
 */
class CartQuantitySyncTest {

    private fun cartItem(id: String, qty: Int, unitPrice: Int = 1000, menuItemId: String = "mi-$id") = CartItem(
        id = id,
        menuItemId = menuItemId,
        name = "Item $id",
        unitPricePoisha = unitPrice,
        qty = qty,
        note = null,
        modifiers = emptyList(),
        lineTotalPoisha = unitPrice * qty,
    )

    private fun cartOf(vararg items: CartItem): CartState {
        val subtotal = items.sumOf { it.lineTotalPoisha }
        return CartState(
            restaurantId = "r1",
            restaurantName = "Rest",
            promoCode = null,
            items = items.toList(),
            businesses = listOf(
                CartBusiness(
                    restaurantId = "r1",
                    name = "Rest",
                    deliveryMode = "platform",
                    businessType = "restaurant",
                    items = items.toList(),
                    subtotalPoisha = subtotal,
                ),
            ),
            itemCount = items.sumOf { it.qty },
            subtotalPoisha = subtotal,
            discountPoisha = 0,
        )
    }

    private suspend fun awaitTrue(timeoutMs: Long = 3_000, condition: () -> Boolean) {
        withTimeout(timeoutMs) {
            while (!condition()) delay(10)
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun burstOfTapsCoalescesToSinglePatchWithFinalQty() = runBlocking {
        val scope = CoroutineScope(coroutineContext + Job())
        val patchCalls = CopyOnWriteArrayList<Int>()
        val applied = CopyOnWriteArrayList<CartState>()
        val sync = CartQuantitySync(
            scope = scope,
            patchQty = { _, q -> patchCalls += q; cartOf(cartItem("ci1", q)) },
            addQty = { _, _, _ -> cartOf() },
            onConfirmed = { applied += it },
            onError = { throw AssertionError("unexpected error: $it") },
            debounceMs = 30,
            retryDelayMs = 20,
        )
        val serverItem = cartItem("ci1", 1)
        sync.noteConfirmed(cartOf(serverItem))

        // Three rapid "+" taps: 1 -> 2 -> 3 -> 4.
        var displayed = 1
        repeat(3) {
            sync.tap("ci1", displayed, 1)
            displayed = sync.displayedQtyByCartId("ci1", 1)
        }
        assertEquals(4, displayed)
        // Optimistic state is visible immediately, before any request.
        assertEquals(4, sync.optimisticQty["ci1"])

        awaitTrue { patchCalls.isNotEmpty() }
        awaitTrue { applied.isNotEmpty() }
        delay(120) // settle: no further sends
        assertEquals(listOf(4), patchCalls.toList())
        assertEquals(4, applied.last().items.single().qty)
        assertNull(sync.optimisticQty["ci1"])
    }

    @Test
    fun outOfOrderResponseDoesNotOverwriteNewerQuantity() = runBlocking {
        val scope = CoroutineScope(coroutineContext + Job())
        val gate = CompletableDeferred<Unit>()
        val patchCalls = CopyOnWriteArrayList<Int>()
        val applied = CopyOnWriteArrayList<CartState>()
        var callIndex = 0
        val sync = CartQuantitySync(
            scope = scope,
            patchQty = { _, q ->
                patchCalls += q
                callIndex++
                if (callIndex == 1) gate.await() // first (stale) response lands late
                cartOf(cartItem("ci1", q))
            },
            addQty = { _, _, _ -> cartOf() },
            onConfirmed = { applied += it },
            onError = { throw AssertionError("unexpected error: $it") },
            debounceMs = 30,
            retryDelayMs = 20,
        )
        sync.noteConfirmed(cartOf(cartItem("ci1", 1)))

        sync.tap("ci1", 1, 1) // -> 2, send #1 blocks on the gate
        awaitTrue { patchCalls == listOf(2) }
        sync.tap("ci1", 2, 3) // -> 5 while #1 in flight
        awaitTrue { applied.isNotEmpty() } // send #2 confirms qty 5 first
        assertEquals(5, applied.last().items.single().qty)

        gate.complete(Unit) // stale qty-2 response arrives afterwards
        delay(150)
        assertEquals(listOf(2, 5), patchCalls.toList())
        assertEquals(1, applied.size) // stale response never applied
        assertEquals(5, applied.last().items.single().qty)
    }

    @Test
    fun failureRetriesOnceThenRollsBackToConfirmedQty() = runBlocking {
        val scope = CoroutineScope(coroutineContext + Job())
        val patchCalls = CopyOnWriteArrayList<Int>()
        val errors = CopyOnWriteArrayList<Throwable>()
        val sync = CartQuantitySync(
            scope = scope,
            patchQty = { _, q -> patchCalls += q; throw IOException("offline") },
            addQty = { _, _, _ -> cartOf() },
            onConfirmed = { throw AssertionError("must not confirm") },
            onError = { errors += it },
            debounceMs = 30,
            retryDelayMs = 20,
        )
        sync.noteConfirmed(cartOf(cartItem("ci1", 1)))

        sync.tap("ci1", 1, 1)
        assertEquals(2, sync.optimisticQty["ci1"]) // optimistic before failure

        awaitTrue { errors.isNotEmpty() }
        delay(80)
        assertEquals(listOf(2, 2), patchCalls.toList()) // initial + exactly one retry
        assertEquals(1, errors.size)
        assertEquals(1, sync.displayedQty(cartItem("ci1", 1)))
        sync.flush()
        assertEquals(2, patchCalls.size)
    }

    @Test
    fun immediateCartEntryFlushesRapidTapsWithoutReplacingExistingOrCustomLines() = runBlocking {
        val gate = CompletableDeferred<Unit>()
        val started = CompletableDeferred<Unit>()
        val custom = cartItem("custom", 2, menuItemId = "a").copy(note = "no salt")
        val quantities = mutableMapOf("a" to 4)
        fun cart() = cartOf(custom, *quantities.map { (id, q) -> cartItem(id, q, menuItemId = id) }.toTypedArray())
        var shown = cartOf()
        val sync = CartQuantitySync(
            scope = this,
            addQty = { id, qty, _ ->
                if (id == "a") { started.complete(Unit); gate.await() }
                quantities[id] = (quantities[id] ?: 0) + qty
                cart()
            },
            patchQty = { id, qty -> quantities[id] = qty; cart() },
            onConfirmed = { shown = it },
            onError = { throw it },
            debounceMs = 10_000,
        )
        repeat(6) { sync.tapAdd("a", 0, 1) }
        repeat(23) { sync.tapAdd("b", 0, 1) }
        val entry = launch { sync.flush() }
        started.await()
        repeat(2) { sync.tapAdd("a", 6, -1) }
        gate.complete(Unit)
        entry.join()
        assertEquals(mapOf("a" to 8, "b" to 20), quantities)
        assertEquals(custom, shown.items.first())
        assertEquals(30, shown.itemCount)
        assertEquals(0, sync.pendingCount)
        assertEquals(0, sync.optimisticAdds.size)
        assertEquals(0, sync.optimisticQty.size)
    }

    @Test
    fun removeToZeroSendsZeroAndHidesItemOptimistically() = runBlocking {
        val scope = CoroutineScope(coroutineContext + Job())
        val patchCalls = CopyOnWriteArrayList<Int>()
        val applied = CopyOnWriteArrayList<CartState>()
        val sync = CartQuantitySync(
            scope = scope,
            patchQty = { _, q -> patchCalls += q; cartOf() },
            addQty = { _, _, _ -> cartOf() },
            onConfirmed = { applied += it },
            onError = { throw AssertionError("unexpected error: $it") },
            debounceMs = 30,
            retryDelayMs = 20,
        )
        val serverCart = cartOf(cartItem("ci1", 1))
        sync.noteConfirmed(serverCart)

        sync.setQty("ci1", 0)
        // Display derivation hides the item immediately.
        val displayed = serverCart.withOptimisticQtys(sync.optimisticQty)
        assertTrue(displayed.items.isEmpty())
        assertEquals(0, displayed.subtotalPoisha)
        assertEquals(0, displayed.itemCount)

        awaitTrue { applied.isNotEmpty() }
        assertEquals(listOf(0), patchCalls.toList()) // backend qty=0 removes server-side too
    }

    @Test
    fun optimisticDerivationRecomputesLinesSubtotalsAndCounts() {
        val serverCart = cartOf(cartItem("ci1", 2, 1000), cartItem("ci2", 1, 500))
        val derived = serverCart.withOptimisticQtys(mapOf("ci1" to 3, "ci2" to 0))
        assertEquals(1, derived.items.size)
        assertEquals(3, derived.items[0].qty)
        assertEquals(3000, derived.items[0].lineTotalPoisha)
        assertEquals(3000, derived.subtotalPoisha)
        assertEquals(3, derived.itemCount)
        assertEquals(3000, derived.businesses.single().subtotalPoisha)
        // No overrides: identical instance (no recomposition churn).
        assertSame(serverCart, serverCart.withOptimisticQtys(emptyMap()))
    }

    @Test
    fun addModeCoalescesDeltaAndPatchesRemainderTokenDuringFlight() = runBlocking {
        val scope = CoroutineScope(coroutineContext + Job())
        val gate = CompletableDeferred<Unit>()
        val addCalls = CopyOnWriteArrayList<Int>()
        val patchCalls = CopyOnWriteArrayList<Int>()
        val applied = CopyOnWriteArrayList<CartState>()
        var addIndex = 0
        val sync = CartQuantitySync(
            scope = scope,
            patchQty = { _, q -> patchCalls += q; cartOf(cartItem("ci9", q, menuItemId = "mi9")) },
            addQty = { _, delta, _ ->
                addCalls += delta
                addIndex++
                if (addIndex == 1) gate.await()
                cartOf(cartItem("ci9", delta, menuItemId = "mi9"))
            },
            onConfirmed = { applied += it },
            onError = { throw AssertionError("unexpected patch error: $it") },
            onAddError = { _, _, e -> throw AssertionError("unexpected add error: $e") },
            debounceMs = 30,
            retryDelayMs = 20,
        )

        // Three rapid taps on a not-in-cart item: one POST of delta 3.
        sync.tapAdd("mi9", 0, 1)
        sync.tapAdd("mi9", 1, 1)
        sync.tapAdd("mi9", 2, 1)
        assertEquals(3, sync.optimisticAdds["mi9"])
        awaitTrue { addCalls == listOf(3) }

        // One more tap while the POST is in flight (target 4 > confirmed 3).
        sync.tapAdd("mi9", 3, 1)
        gate.complete(Unit)
        awaitTrue { patchCalls == listOf(4) }
        delay(100)
        assertEquals(listOf(3), addCalls.toList())
        assertEquals(4, applied.last().items.single().qty)
        assertNull(sync.optimisticAdds["mi9"])
    }

    @Test
    fun addFailureRetriesOnceRollsBackAndReportsDelta() = runBlocking {
        val scope = CoroutineScope(coroutineContext + Job())
        val addCalls = CopyOnWriteArrayList<Int>()
        val addErrors = CopyOnWriteArrayList<Pair<String, Int>>()
        val sync = CartQuantitySync(
            scope = scope,
            patchQty = { _, _ -> cartOf() },
            addQty = { _, delta, _ -> addCalls += delta; throw IOException("offline") },
            onConfirmed = { throw AssertionError("must not confirm") },
            onError = { throw AssertionError("patch onError must not fire for adds") },
            onAddError = { menuItemId, attemptedDelta, _ -> addErrors += menuItemId to attemptedDelta },
            debounceMs = 30,
            retryDelayMs = 20,
        )

        sync.tapAdd("mi9", 0, 2)
        assertEquals(2, sync.optimisticAdds["mi9"])

        awaitTrue { addErrors.isNotEmpty() }
        delay(80)
        assertEquals(listOf(2, 2), addCalls.toList())
        assertEquals(listOf("mi9" to 2), addErrors.toList())
        assertNull(sync.optimisticAdds["mi9"]) // rolled back (nothing was confirmed)
    }

    @Test
    fun addRetryReusesSameIdempotencyKeyAndNextSendGetsFreshOne() = runBlocking {
        val scope = CoroutineScope(coroutineContext + Job())
        val keys = CopyOnWriteArrayList<String>()
        var attempts = 0
        val sync = CartQuantitySync(
            scope = scope,
            patchQty = { _, _ -> cartOf() },
            addQty = { _, _, key ->
                keys += key
                attempts++
                // First send "times out" after reaching the server: the
                // retry MUST carry the same key so the server replays it
                // as a no-op instead of applying the delta twice.
                if (attempts == 1) throw IOException("timeout")
                cartOf(cartItem("c1", 2, menuItemId = "mi9"))
            },
            onConfirmed = {},
            onError = { throw AssertionError("patch onError must not fire for adds") },
            debounceMs = 30,
            retryDelayMs = 20,
        )

        sync.tapAdd("mi9", 0, 2)
        awaitTrue { keys.size >= 2 }
        delay(80)
        assertEquals(2, keys.size)
        assertEquals(keys[0], keys[1]) // retry reuses the operation key
        assertTrue(keys[0].isNotBlank())

        // A later, distinct add operation gets a fresh key.
        val confirmed = cartItem("c1", 2, menuItemId = "mi9")
        sync.noteConfirmed(cartOf(confirmed))
        sync.tapAdd("mi9", 0, 1)
        awaitTrue { keys.size >= 3 }
        delay(80)
        assertEquals(3, keys.size)
        assertTrue(keys[2].isNotBlank() && keys[2] != keys[0])
    }
}

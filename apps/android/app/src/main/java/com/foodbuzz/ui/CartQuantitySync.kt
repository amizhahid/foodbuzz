package com.foodbuzz.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.setValue
import com.foodbuzz.data.CartItem
import com.foodbuzz.data.CartState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Hard quantity ceiling enforced everywhere (mirrors the backend limit). */
const val CART_MAX_QTY = 20

internal fun CartItem.isPlainLine() = modifiers.isEmpty() && note.isNullOrEmpty()

/**
 * Optimistic cart-quantity synchronization shared by the cart screen, the
 * shop-detail steppers, and home discovery cards.
 *
 * Taps update snapshot state immediately, so the quantity, line totals,
 * subtotal, and cart badge re-render in the same frame instead of after a
 * ~600ms+ server round-trip. Writes are debounced and coalesced: a burst of
 * taps on one item produces a single request carrying the final quantity.
 * Per-item sequence numbers stop out-of-order responses from overwriting
 * newer quantities, and a generation counter invalidates in-flight sends
 * when the whole cart is reconciled (promo/note/reload). Failures retry
 * once (absolute-qty PATCH is idempotent) and then roll the item back to
 * its last confirmed quantity, reporting via [onError] so the caller can
 * reconcile with a fresh fetch.
 *
 * Server responses stay authoritative: every confirmed [CartState] is
 * delivered through [onConfirmed], and checkout always revalidates
 * server-side. Nothing here computes checkout prices.
 */
class CartQuantitySync(
    private val scope: CoroutineScope,
    private val patchQty: suspend (cartItemId: String, qty: Int) -> CartState,
    private val addQty: suspend (menuItemId: String, delta: Int, idempotencyKey: String) -> CartState,
    private val onConfirmed: (CartState) -> Unit,
    private val onError: (Throwable) -> Unit,
    private val onAddError: (menuItemId: String, attemptedDelta: Int, error: Throwable) -> Unit = { _, _, _ -> },
    private val debounceMs: Long = 350,
    private val retryDelayMs: Long = 700,
) {
    /** Displayed quantity override per cart item id (0 means optimistically removed). */
    val optimisticQty = mutableStateMapOf<String, Int>()

    /** Displayed quantity for items not yet confirmed into the cart, per menu item id. */
    val optimisticAdds = mutableStateMapOf<String, Int>()

    /** Items with a debounce wait or an in-flight send (checkout gating/indicators). */
    var pendingCount by mutableIntStateOf(0)
        private set

    private val confirmedQty = mutableMapOf<String, Int>()
    private val seqByItem = mutableMapOf<String, Long>()
    private val lastSentQty = mutableMapOf<String, Int>()
    private val debounceJobs = mutableMapOf<String, Job>()
    private val sendJobs = mutableMapOf<String, Job>()

    private val addSentQty = mutableMapOf<String, Int>()
    private val addSeqByItem = mutableMapOf<String, Long>()
    private val addDebounceJobs = mutableMapOf<String, Job>()
    private val addSendJobs = mutableMapOf<String, Job>()
    private var generation = 0

    fun displayedQty(item: CartItem): Int = optimisticQty[item.id] ?: item.qty

    fun displayedQtyByCartId(cartItemId: String, confirmedQty: Int): Int =
        optimisticQty[cartItemId] ?: confirmedQty

    /** Quantity to display for a menu item not yet confirmed into the cart (0 when none). */
    fun addDisplayedQty(menuItemId: String): Int = optimisticAdds[menuItemId] ?: 0

    fun tap(itemId: String, currentDisplayedQty: Int, delta: Int) =
        setQty(itemId, (optimisticQty[itemId] ?: currentDisplayedQty) + delta)

    fun setQty(itemId: String, qty: Int) {
        optimisticQty[itemId] = qty.coerceIn(0, CART_MAX_QTY)
        schedulePatch(itemId)
    }

    /**
     * Tap on a not-yet-in-cart item's stepper. [currentDisplayedQty] is the
     * quantity currently shown for it (0 when absent from the cart).
     */
    fun tapAdd(menuItemId: String, currentDisplayedQty: Int, delta: Int) {
        val next = ((optimisticAdds[menuItemId] ?: currentDisplayedQty) + delta).coerceIn(0, CART_MAX_QTY)
        if (next <= 0) {
            optimisticAdds.remove(menuItemId)
            addDebounceJobs.remove(menuItemId)?.cancel()
            refreshPendingCount()
            return
        }
        optimisticAdds[menuItemId] = next
        scheduleAdd(menuItemId)
    }

    /** Server state is now the truth: drop overrides and invalidate in-flight sends. */
    fun reconcile(cart: CartState) {
        generation++
        debounceJobs.values.forEach { it.cancel() }
        sendJobs.values.forEach { it.cancel() }
        addDebounceJobs.values.forEach { it.cancel() }
        addSendJobs.values.forEach { it.cancel() }
        debounceJobs.clear()
        sendJobs.clear()
        addDebounceJobs.clear()
        addSendJobs.clear()
        optimisticQty.clear()
        optimisticAdds.clear()
        addSentQty.clear()
        noteConfirmed(cart)
        refreshPendingCount()
    }

    fun noteConfirmed(cart: CartState) {
        confirmedQty.clear()
        cart.items.forEach { confirmedQty[it.id] = it.qty }
    }

    /** Sends every pending quantity now and waits for sends (incl. follow-ups) to settle. */
    suspend fun flush() {
        debounceJobs.values.forEach { it.cancel() }
        debounceJobs.clear()
        addDebounceJobs.values.forEach { it.cancel() }
        addDebounceJobs.clear()
        var guard = 0
        while (guard++ < 50) {
            val patchIds = optimisticQty.keys.toList()
            val addIds = optimisticAdds.keys.toList()
            patchIds.forEach { itemId ->
                debounceJobs.remove(itemId)?.cancel()
                if (!sendJobs.containsKey(itemId)) sendPatchNow(itemId)
            }
            addIds.forEach { menuItemId ->
                addDebounceJobs.remove(menuItemId)?.cancel()
                if (!addSendJobs.containsKey(menuItemId)) sendAddNow(menuItemId)
            }
            val jobs = (sendJobs.values + addSendJobs.values).toList()
            if (jobs.isEmpty()) break
            jobs.forEach { it.join() }
        }
        refreshPendingCount()
    }

    private fun refreshPendingCount() {
        pendingCount = (debounceJobs.keys + sendJobs.keys + addDebounceJobs.keys + addSendJobs.keys).distinct().size
    }

    // ── Patch mode (existing cart items, absolute quantity) ─────────────────

    private fun schedulePatch(itemId: String) {
        debounceJobs[itemId]?.cancel()
        val gen = generation
        debounceJobs[itemId] = scope.launch {
            delay(debounceMs)
            debounceJobs.remove(itemId)
            if (gen == generation) sendPatchNow(itemId)
            refreshPendingCount()
        }
        refreshPendingCount()
    }

    private fun sendPatchNow(itemId: String) {
        val desired = optimisticQty[itemId] ?: return
        if (lastSentQty[itemId] == desired && sendJobs.containsKey(itemId)) return
        val gen = generation
        val seq = (seqByItem[itemId] ?: 0L) + 1
        seqByItem[itemId] = seq
        lastSentQty[itemId] = desired
        val self = scope.launch(start = CoroutineStart.LAZY) {
            try {
                val cart = patchQty(itemId, desired)
                applyPatchConfirmed(itemId, desired, cart, gen, seq)
            } catch (e: CancellationException) {
                throw e
            } catch (first: Exception) {
                if (gen == generation && seq == (seqByItem[itemId] ?: 0L)) {
                    try {
                        delay(retryDelayMs)
                        if (gen != generation || seq != (seqByItem[itemId] ?: 0L)) return@launch
                        val cart = patchQty(itemId, desired)
                        applyPatchConfirmed(itemId, desired, cart, gen, seq)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (second: Exception) {
                        if (gen == generation && seq == (seqByItem[itemId] ?: 0L)) {
                            // Falling back to the confirmed cart must not queue
                            // another write of the old value on the next flush.
                            optimisticQty.remove(itemId)
                            onError(second)
                        }
                    }
                }
            } finally {
                if (sendJobs[itemId] === this) sendJobs.remove(itemId)
                refreshPendingCount()
            }
        }
        sendJobs[itemId] = self
        self.start()
        refreshPendingCount()
    }

    private fun applyPatchConfirmed(itemId: String, sentQty: Int, cart: CartState, gen: Int, seq: Long) {
        if (gen != generation || seq != (seqByItem[itemId] ?: 0L)) return
        noteConfirmed(cart)
        val latest = optimisticQty[itemId]
        if (latest != null && latest != sentQty) {
            // Tapped again while this send was in flight: push the newest quantity.
            sendPatchNow(itemId)
            return
        }
        val serverQty = cart.items.firstOrNull { it.id == itemId }?.qty ?: 0
        if (latest == serverQty) optimisticQty.remove(itemId)
        onConfirmed(cart)
    }

    // ── Add mode (not-yet-in-cart items, delta POST) ─────────────────────────

    private fun scheduleAdd(menuItemId: String) {
        addDebounceJobs[menuItemId]?.cancel()
        val gen = generation
        addDebounceJobs[menuItemId] = scope.launch {
            delay(debounceMs)
            addDebounceJobs.remove(menuItemId)
            if (gen == generation) sendAddNow(menuItemId)
            refreshPendingCount()
        }
        refreshPendingCount()
    }

    private fun sendAddNow(menuItemId: String) {
        // Delta POSTs must not overlap for one item (the in-flight
        // completion resyncs any remainder). The completion path itself
        // (running in the send job) is exempt.
        val inFlight = addSendJobs[menuItemId]
        if (inFlight != null && inFlight.isActive) return
        val target = optimisticAdds[menuItemId] ?: return
        val alreadySent = addSentQty[menuItemId] ?: 0
        val delta = target - alreadySent
        if (delta <= 0) return
        val gen = generation
        val seq = (addSeqByItem[menuItemId] ?: 0L) + 1
        addSeqByItem[menuItemId] = seq
        // One idempotency key per logical add operation, reused verbatim
        // on the retry below: if the first attempt reached the server but
        // its response was lost, the retry replays as a no-op instead of
        // double-applying the delta. A later, distinct send (new taps
        // after confirmation) gets a fresh key.
        val opKey = java.util.UUID.randomUUID().toString()
        val self = scope.launch(start = CoroutineStart.LAZY) {
            try {
                val cart = addQty(menuItemId, delta, opKey)
                applyAddConfirmed(menuItemId, delta, cart, gen, seq)
            } catch (e: CancellationException) {
                throw e
            } catch (first: Exception) {
                if (gen == generation && seq == (addSeqByItem[menuItemId] ?: 0L)) {
                    try {
                        delay(retryDelayMs)
                        if (gen != generation || seq != (addSeqByItem[menuItemId] ?: 0L)) return@launch
                        val cart = addQty(menuItemId, delta, opKey)
                        applyAddConfirmed(menuItemId, delta, cart, gen, seq)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (second: Exception) {
                        if (gen == generation && seq == (addSeqByItem[menuItemId] ?: 0L)) {
                            val keepTarget = addSentQty[menuItemId] ?: 0
                            if (keepTarget > 0) optimisticAdds[menuItemId] = keepTarget else optimisticAdds.remove(menuItemId)
                            onAddError(menuItemId, delta, second)
                        }
                    }
                }
            } finally {
                if (addSendJobs[menuItemId] === this) addSendJobs.remove(menuItemId)
                refreshPendingCount()
            }
        }
        addSendJobs[menuItemId] = self
        self.start()
        refreshPendingCount()
    }

    private fun applyAddConfirmed(menuItemId: String, sentDelta: Int, cart: CartState, gen: Int, seq: Long) {
        if (gen != generation || seq != (addSeqByItem[menuItemId] ?: 0L)) return
        noteConfirmed(cart)
        val target = optimisticAdds[menuItemId] ?: 0
        val sentTotal = (addSentQty[menuItemId] ?: 0) + sentDelta
        val cartItem = cart.items.firstOrNull { it.menuItemId == menuItemId && it.isPlainLine() }
        if (cartItem != null) {
            // The item now lives in the confirmed cart; patch mode takes over.
            optimisticAdds.remove(menuItemId)
            addSentQty.remove(menuItemId)
            addDebounceJobs.remove(menuItemId)?.cancel()
            // POST is a delta: the server may already have a matching line
            // when the first Home tap beats the initial cart GET. Only the
            // *remaining taps* can be applied to the returned quantity.
            val adjusted = (cartItem.qty + target - sentTotal).coerceIn(0, CART_MAX_QTY)
            if (adjusted != cartItem.qty) {
                optimisticQty[cartItem.id] = adjusted
                schedulePatch(cartItem.id)
            }
            onConfirmed(cart)
            return
        }
        addSentQty[menuItemId] = sentTotal
        if (target > sentTotal) {
            addSendJobs.remove(menuItemId) // this job is completing; allow the remainder send
            sendAddNow(menuItemId)
        } else {
            optimisticAdds.remove(menuItemId)
            addSentQty.remove(menuItemId)
        }
        onConfirmed(cart)
    }
}

/**
 * Display cart with optimistic quantities applied: quantities and line
 * totals recomputed locally (`unitPricePoisha × qty`, the same snapshot
 * math the backend uses), optimistically removed items dropped, per-
 * business and grand subtotals/counts derived. The promo discount preview
 * is left at the last server value and reconciles on confirmation —
 * checkout always revalidates server-side. Returns `this` unchanged when
 * there are no overrides (stable identity for Compose).
 */
fun CartState.withOptimisticQtys(optimistic: Map<String, Int>): CartState {
    if (optimistic.isEmpty()) return this
    fun remap(items: List<CartItem>): Pair<List<CartItem>, Int> {
        var subtotal = 0
        val mapped = items.mapNotNull { item ->
            val q = optimistic[item.id] ?: item.qty
            if (q <= 0) null else item.copy(qty = q, lineTotalPoisha = item.unitPricePoisha * q)
        }
        mapped.forEach { subtotal += it.lineTotalPoisha }
        return mapped to subtotal
    }
    val (newItems, subtotal) = remap(items)
    val newBusinesses = businesses.map { biz ->
        val (bizItems, bizSubtotal) = remap(biz.items)
        biz.copy(items = bizItems, subtotalPoisha = bizSubtotal)
    }
    return copy(
        items = newItems,
        businesses = newBusinesses,
        subtotalPoisha = subtotal,
        itemCount = newItems.sumOf { it.qty },
    )
}

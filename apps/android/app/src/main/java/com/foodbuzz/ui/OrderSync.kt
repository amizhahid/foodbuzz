package com.foodbuzz.ui

import com.foodbuzz.data.Order
import com.foodbuzz.data.ParentBundle

/**
 * Phase 11 order-synchronization core (shared by customer Orders list,
 * customer Order Details, restaurant partner board, and the rider
 * multi-pickup detail).
 *
 * Poll cadences are deliberately coarse: status changes are server-side
 * transitions, so 10s is the freshness/battery compromise for every
 * order surface. GPS tracking while `on_the_way` keeps its existing,
 * tighter 7s cadence.
 */
const val ORDER_STATUS_POLL_MS: Long = 10_000
const val ORDER_TRACKING_POLL_MS: Long = 7_000
const val PARTNER_ORDERS_POLL_MS: Long = 10_000

/** Statuses that can still change server-side and must keep being polled. */
private val POLLABLE_ORDER_STATUSES = setOf(
    "placed", "accepted", "preparing", "ready", "picked_up", "on_the_way",
)

/** Statuses after which no further server-side transition can occur. */
private val TERMINAL_ORDER_STATUSES = setOf("delivered", "cancelled", "rejected")

/** True while [status] may still change and therefore must keep polling. */
internal fun isPollableOrderStatus(status: String?): Boolean =
    status != null && status in POLLABLE_ORDER_STATUSES

/** True once [status] can never change again (polling must stop). */
internal fun isTerminalOrderStatus(status: String?): Boolean =
    status != null && status in TERMINAL_ORDER_STATUSES

/**
 * Single-flight gate with latest-wins stale-response protection.
 *
 * Guarantees for one screen's refresh loop:
 * - at most one *applied* fetch at a time: [tryBegin] returns null while a
 *   fetch is in flight (unless the caller explicitly supersedes, e.g. a
 *   filter switch or pull-to-refresh racing the background poll);
 * - a fetch that started before a local mutation (transition response
 *   applied immediately) can never overwrite that newer state: its token
 *   stops being [isCurrent] the moment [noteLocalUpdate] bumps the
 *   generation, and its `finish` cannot release a newer fetch's slot;
 * - all operations are non-suspending (monitor-guarded), so `finish` in a
 *   `finally` block is safe even while the owning coroutine is being
 *   cancelled by lifecycle gating.
 *
 * Tokens are generation stamps, never reused within a gate instance.
 */
internal class OrderSyncGate {
    private val lock = Any()
    private var generation: Long = 0
    private var activeToken: Long? = null

    /**
     * Start a fetch. Returns its token, or null when a fetch is already in
     * flight and [supersede] is false. With [supersede] = true the in-flight
     * fetch is invalidated (its result will be discarded) and the caller
     * becomes the single applied fetch instead.
     */
    fun tryBegin(supersede: Boolean = false): Long? = synchronized(lock) {
        when {
            activeToken == null -> {
                activeToken = generation
                generation
            }
            supersede -> {
                generation += 1
                activeToken = generation
                generation
            }
            else -> null
        }
    }

    /** True only for the newest, still-active fetch token. */
    fun isCurrent(token: Long): Boolean = synchronized(lock) {
        token == generation && activeToken == token
    }

    /**
     * Release a fetch slot. A stale token (superseded or invalidated by a
     * local update) finishing must never clear a newer fetch's slot.
     */
    fun finish(token: Long) {
        synchronized(lock) {
            if (activeToken == token) activeToken = null
        }
    }

    /**
     * Record that state was just updated locally (e.g. a transition
     * response applied in place). Any fetch started earlier is now stale
     * and must be discarded when it returns.
     */
    fun noteLocalUpdate() {
        synchronized(lock) { generation += 1 }
    }

    /** Current generation stamp (diagnostics/tests). */
    fun currentGeneration(): Long = synchronized(lock) { generation }
}

/**
 * Local mirror of the server's `recomputeParentStatus` (apps/api
 * orders.ts): derives the parent (multi-vendor) status from its
 * sub-order statuses. `on_the_way` and terminal parents are sticky —
 * the server never recomputes them from subs.
 */
internal fun derivedParentStatus(currentParentStatus: String, subStatuses: List<String>): String {
    if (currentParentStatus == "on_the_way" || currentParentStatus == "delivered" ||
        currentParentStatus == "cancelled"
    ) {
        return currentParentStatus
    }
    val active = subStatuses.filter { it != "rejected" && it != "cancelled" }
    return when {
        active.isEmpty() -> "cancelled"
        active.any { it == "picked_up" } -> "picked_up"
        active.all { it == "ready" } -> "ready"
        active.any { it == "preparing" || it == "ready" } -> "preparing"
        active.any { it == "accepted" } -> "accepted"
        else -> "placed"
    }
}

/**
 * Apply a partner board transition response to the currently displayed
 * order list (L2). Returns null when the Active/History filter switched
 * while the transition was in flight: the caller must reload the newly
 * displayed view instead of mutating it with the old view's logic.
 * For an active view, terminal transitions remove the order from the
 * active board; every other same-view update patches it in place.
 */
internal fun applyPartnerTransitionToOrders(
    orders: List<Order>,
    updated: Order,
    wasHistoryView: Boolean,
    showHistory: Boolean,
): List<Order>? {
    if (wasHistoryView != showHistory) return null
    return if (!wasHistoryView && isTerminalOrderStatus(updated.status)) {
        orders.filter { it.id != updated.id }
    } else {
        orders.map { if (it.id == updated.id) updated else it }
    }
}

/**
 * Apply a sub-order transition response to a rider parent [bundle]
 * in place (no refetch): patches the sub's meta + full sub-order and
 * re-derives the parent status exactly as the server does after the
 * transition. Used by the rider multi-pickup screen so pickup/prep
 * taps update instantly instead of waiting on a sequential
 * transition-then-reload round trip.
 */
internal fun applySubOrderToBundle(bundle: ParentBundle, updated: Order): ParentBundle {
    if (bundle.parent.subs.none { it.id == updated.id } &&
        bundle.subOrders.none { it.id == updated.id }
    ) {
        return bundle
    }
    val newSubs = bundle.parent.subs.map { sub ->
        if (sub.id == updated.id) {
            sub.copy(status = updated.status, paymentStatus = updated.paymentStatus)
        } else {
            sub
        }
    }
    val newParentStatus = derivedParentStatus(bundle.parent.status, newSubs.map { it.status })
    return bundle.copy(
        order = bundle.order.copy(status = newParentStatus),
        parent = bundle.parent.copy(status = newParentStatus, subs = newSubs),
        subOrders = bundle.subOrders.map { if (it.id == updated.id) updated else it },
    )
}

/**
 * Apply a parent-level transition response (depart `on-the-way` /
 * `deliver`) to a rider parent [bundle] in place. The response is the
 * server-serialized parent pseudo-order, so it replaces `bundle.order`
 * wholesale; on delivery the server also marks every active sub
 * delivered, mirrored here so sub cards settle immediately.
 */
internal fun applyParentOrderToBundle(bundle: ParentBundle, updated: Order): ParentBundle {
    val newSubs = if (updated.status == "delivered") {
        bundle.parent.subs.map { sub ->
            if (sub.status == "rejected" || sub.status == "cancelled" || sub.status == "delivered") {
                sub
            } else {
                sub.copy(status = "delivered")
            }
        }
    } else {
        bundle.parent.subs
    }
    return bundle.copy(
        order = updated,
        parent = bundle.parent.copy(
            status = updated.status,
            paymentStatus = updated.paymentStatus,
            subs = newSubs,
        ),
        subOrders = if (updated.status == "delivered") {
            bundle.subOrders.map { sub ->
                if (sub.status == "rejected" || sub.status == "cancelled" || sub.status == "delivered") {
                    sub
                } else {
                    sub.copy(status = "delivered")
                }
            }
        } else {
            bundle.subOrders
        },
    )
}

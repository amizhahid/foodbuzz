package com.foodbuzz.ui

import android.content.res.Resources
import androidx.annotation.StringRes
import com.foodbuzz.R
import java.util.Locale

// Use the activity's configuration, including the per-app override on Android 8–12.
// Keep no reference to the activity. Callbacks and pure label helpers also use this locale.
@Volatile internal var displayResources: Resources? = null
internal val displayLocale: Locale get() = displayResources?.configuration?.locales?.get(0) ?: Locale.ENGLISH

internal fun tr(@StringRes id: Int, fallback: String, vararg args: Any?): String {
    val template = displayResources?.getString(id) ?: fallback
    return if (args.isEmpty()) template else String.format(displayLocale, template, *args)
}

internal fun unitLabel(unit: String): String = when (unit.lowercase(Locale.ROOT)) {
    "piece" -> tr(R.string.unit_piece, unit)
    "kg" -> tr(R.string.unit_kg, unit)
    "gram" -> tr(R.string.unit_gram, unit)
    "litre" -> tr(R.string.unit_litre, unit)
    "millilitre" -> tr(R.string.unit_millilitre, unit)
    "pack" -> tr(R.string.unit_pack, unit)
    "bottle" -> tr(R.string.unit_bottle, unit)
    "dozen" -> tr(R.string.unit_dozen, unit)
    "box" -> tr(R.string.unit_box, unit)
    else -> unit
}


/** Only use this on server enums. User text and identifiers must be shown verbatim. */
internal fun String.pretty(): String {
    val fallback = replace('_', ' ').replaceFirstChar { it.uppercase() }
    val id = when (this) {
        "approved" -> R.string.state_approved
        "rejected" -> R.string.state_rejected
        "pending" -> R.string.state_pending
        "submitted" -> R.string.state_submitted
        "under_review" -> R.string.state_under_review
        "waiting_customer" -> R.string.state_waiting_customer
        "resolved" -> R.string.state_resolved
        "closed" -> R.string.state_closed
        "requested" -> R.string.state_requested
        "manual_pending" -> R.string.state_manual_pending
        "processing" -> R.string.state_processing
        "completed" -> R.string.state_completed
        "high" -> R.string.state_high
        "low" -> R.string.state_low
        "normal" -> R.string.state_normal
        "urgent" -> R.string.state_urgent
        "refund" -> R.string.state_refund
        "not_delivered" -> R.string.state_not_delivered
        "missing_items" -> R.string.state_missing_items
        "wrong_items" -> R.string.state_wrong_items
        "damaged_food" -> R.string.state_damaged_food
        "payment" -> R.string.state_payment
        "restaurant" -> R.string.state_restaurant
        "rider" -> R.string.state_rider
        "customer" -> R.string.state_customer
        "admin" -> R.string.state_admin
        "other" -> R.string.state_other
        "active" -> R.string.state_active
        "inactive" -> R.string.state_inactive
        "blocked" -> R.string.state_blocked
        "suspended" -> R.string.state_suspended
        "deleted" -> R.string.state_deleted
        "scheduled" -> R.string.state_scheduled
        "expired" -> R.string.state_expired
        "paused" -> R.string.state_paused
        "placed" -> R.string.state_placed
        "accepted" -> R.string.state_accepted
        "preparing" -> R.string.state_preparing
        "ready" -> R.string.state_ready
        "picked_up" -> R.string.state_picked_up
        "on_the_way" -> R.string.state_on_the_way
        "delivered" -> R.string.state_delivered
        "cancelled" -> R.string.state_cancelled
        "cod_due" -> R.string.state_cod_due
        "paid" -> R.string.state_paid
        "unpaid" -> R.string.state_unpaid
        "refunded" -> R.string.state_refunded
        "refund_due" -> R.string.state_refund_due
        "pending_verification" -> R.string.state_pending_verification
        "available" -> R.string.state_available
        "out_of_stock" -> R.string.state_out_of_stock
        "low_stock" -> R.string.state_low_stock
        "percent" -> R.string.state_percent
        "fixed" -> R.string.state_fixed
        "free_delivery" -> R.string.state_free_delivery
        "grocery" -> R.string.state_grocery
        "food" -> R.string.state_food
        else -> return fallback
    }
    return tr(id, fallback)
}

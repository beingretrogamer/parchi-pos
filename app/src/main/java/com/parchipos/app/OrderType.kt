package com.parchipos.app

import android.content.Context

/**
 * How an order leaves the kitchen. Every bill carries one, so the BOM in
 * IceCreamOS / Parchi Cloud can add packing (boxes, bags, cutlery) to
 * takeaway and delivery orders and leave it off dine-in, and profit can be
 * read by order type.
 *
 * Table bills are always dine-in and Swiggy / Zomato orders always delivery;
 * a counter bill is whichever the cashier picks, starting from the outlet's
 * usual one ([counterDefault]).
 */
object OrderType {
    const val DINE_IN = "DINE_IN"
    const val TAKEAWAY = "TAKEAWAY"
    const val DELIVERY = "DELIVERY"
    val ALL = listOf(DINE_IN, TAKEAWAY, DELIVERY)

    private const val PREF = "orderType.counterDefault"

    /** For a bill rung up before order types: tables and platforms say it; a counter bill cannot. */
    fun implied(s: Sale): String? = when {
        s.channel != null || s.payment == ONLINE -> DELIVERY
        s.orderId != null || s.table != null -> DINE_IN
        else -> null
    }

    /** What a new counter bill starts as. */
    fun counterDefault(c: Context): String =
        Prefs.p(c).getString(PREF, DINE_IN)?.takeIf { it == DINE_IN || it == TAKEAWAY } ?: DINE_IN

    fun setCounterDefault(c: Context, type: String) {
        if (type == DINE_IN || type == TAKEAWAY) Prefs.p(c).edit().putString(PREF, type).apply()
    }

    fun label(c: Context, type: String?): String = c.getString(when (type) {
        DINE_IN -> R.string.order_dine_in
        TAKEAWAY -> R.string.order_takeaway
        DELIVERY -> R.string.order_delivery
        else -> R.string.order_unknown
    })

    /** Short, in capitals, for the slips: the kitchen packs by it. */
    fun slip(type: String?): String = when (type) {
        DINE_IN -> "DINE IN"
        TAKEAWAY -> "TAKEAWAY - PACK"
        DELIVERY -> "DELIVERY - PACK"
        else -> ""
    }
}

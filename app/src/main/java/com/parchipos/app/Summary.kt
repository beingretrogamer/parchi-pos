package com.parchipos.app

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * The day's summary shared from Sales, as plain text for WhatsApp.
 *
 * No Android calls, so it can be tested on its own. It always names the date,
 * never "Today": the message is read later, often on another day.
 */
object Summary {

    /** Item-wise quantities from bills that stand, bestseller first. Voided bills never count. */
    fun itemTotals(sales: List<Sale>): List<Pair<String, Int>> =
        sales.filterNot { it.voided }.flatMap { it.lines }.groupBy { it.name }
            .map { (name, lines) -> name to lines.sumOf { it.qty } }
            .sortedWith(compareByDescending<Pair<String, Int>> { it.second }.thenBy { it.first })

    /**
     * Sales of bills that stand, by how the food left: dine-in, takeaway,
     * delivery, then bills from before order types (null). Empty kinds are left out.
     */
    fun byType(sales: List<Sale>): List<Triple<String?, Int, Double>> {
        val live = sales.filterNot { it.voided }
        return (OrderType.ALL + listOf<String?>(null)).mapNotNull { t ->
            val l = live.filter { it.type == t }
            if (l.isEmpty()) null else Triple(t, l.size, l.sumOf { it.total })
        }
    }

    /** "Dine-in", "Takeaway" … in plain English for the shared text. */
    fun typeName(t: String?): String = when (t) {
        OrderType.DINE_IN -> "Dine-in"
        OrderType.TAKEAWAY -> "Takeaway"
        OrderType.DELIVERY -> "Delivery"
        else -> "Type not set"
    }

    /**
     * [sales] are the day's bills, voided ones included; [receipts] may be all
     * of them, and only those on [dayMillis]'s date are counted.
     */
    fun text(shopName: String, dayMillis: Long, sales: List<Sale>, receipts: List<Receipt>, expenses: List<Expenses.Expense> = emptyList(), wastage: List<Wastage.Entry> = emptyList()): String {
        val dayKey = key(dayMillis)
        val mine = sales.filter { it.day == dayKey }
        val live = mine.filterNot { it.voided }
        val voided = mine.filter { it.voided }
        val collected = receipts.filter { !it.voided && key(it.time) == dayKey }
        return buildString {
            append("$shopName — ${SimpleDateFormat("EEE, d MMM yyyy", Locale.ENGLISH).format(Date(dayMillis))}\n")
            append("Total: ${rs(live.sumOf { it.total })} (${bills(live.size)})\n")
            // A split bill's parts are in these two lines: its cash with the cash, its UPI with the UPI.
            append("Cash: ${rs(live.sumOf { it.paidCash })}\n")
            append("UPI: ${rs(live.sumOf { it.paidUpi })}\n")
            val split = live.filter { it.payment == SPLIT }
            if (split.isNotEmpty()) append("Split (in Cash and UPI above): ${bills(split.size)}, ${rs(split.sumOf { it.total })}\n")
            // Freebies: ₹0 on the bills, what they would have cost here.
            val free = live.flatMap { it.lines }.filter { it.foc != null }
            if (free.isNotEmpty()) append("Freebies (FOC): ${free.sumOf { it.qty }}, worth ${rs(free.sumOf { (it.mrp ?: 0.0) * it.qty })}\n")
            val types = byType(live)
            if (types.isNotEmpty()) append(types.joinToString(" · ") { (t, n, amt) -> "${typeName(t)} ${rs(amt)} ($n)" } + "\n")
            // Table bills printed and not paid yet: in the total, in no payment.
            val unsettled = live.filter { it.unsettled }
            if (unsettled.isNotEmpty()) append("Not settled yet: ${rs(unsettled.sumOf { it.total })} (${bills(unsettled.size)})\n")
            val serviceCharge = live.sumOf { it.serviceCharge }
            if (serviceCharge > 0) append("Service charge: ${rs(serviceCharge)}\n")
            val credit = live.filter { it.onCredit }.sumOf { it.total }
            if (credit > 0) append("On credit: ${rs(credit)}\n")
            // Swiggy and Zomato orders: in the total, paid by the platform.
            val online = live.filter { it.online }
            if (online.isNotEmpty()) append("Online: " + online.groupBy { it.channel }.entries.joinToString(", ") { (ch, l) ->
                (when (ch) { "SWIGGY" -> "Swiggy"; "ZOMATO" -> "Zomato"; else -> "Other online" }) + " " + rs(l.sumOf { it.total })
            } + "\n")
            val discount = live.sumOf { it.discount }
            if (discount > 0) append("Discounts: ${rs(discount)}\n")
            if (collected.isNotEmpty()) {
                append("Dues collected: Cash ${rs(collected.filter { it.mode == "CASH" }.sumOf { it.amount })}" +
                    ", UPI ${rs(collected.filter { it.mode == "UPI" }.sumOf { it.amount })}\n")
            }
            // Expenses (plan §16): cash ones came out of the drawer.
            val spent = Expenses.totals(expenses.filter { it.day == dayKey })
            if (spent.count > 0) {
                append("Expenses: ${rs(spent.all)}" + (if (spent.cash != spent.all) " (cash ${rs(spent.cash)})" else "") + "\n")
            }
            val cashIn = live.sumOf { it.paidCash } +collected.filter { it.mode == "CASH" }.sumOf { it.amount } - spent.cash
            append("Cash in hand: ${rs(cashIn)}\n")
            if (spent.count > 0) append("Sales after expenses: ${rs(live.sumOf { it.total } - spent.all)}\n")
            if (live.isNotEmpty()) {
                append("\nItems sold:\n")
                itemTotals(live).forEach { (name, qty) -> append("$qty × $name\n") }
            }
            // What was thrown away and why: quantities only, the BOM puts the rupees on it.
            val wasted = wastage.filter { it.day == dayKey && !it.voided }.sortedBy { it.time }
            if (wasted.isNotEmpty()) {
                append("\nWastage:\n")
                wasted.forEach { w -> append("${w.qtyText} ${w.name} — ${Wastage.reasonName(w.reason)}" + (if (w.note.isNotBlank()) " (${w.note})" else "") + "\n") }
            }
            // Listed apart and left out of every figure above, so the owner sees what was cancelled and why.
            if (voided.isNotEmpty()) {
                append("\nVoided (not counted): ${bills(voided.size)}, ${rs(voided.sumOf { it.total })}\n")
                voided.sortedBy { it.time }.forEach { s ->
                    append("#${s.label} ${rs(s.total)}" + (if (s.voidReason.isNotBlank()) " — ${s.voidReason}" else "") + "\n")
                }
            }
        }
    }

    private fun bills(n: Int) = if (n == 1) "1 bill" else "$n bills"

    private fun key(t: Long) = SimpleDateFormat("yyyyMMdd", Locale.US).format(Date(t))

    /** Same as the till's: whole rupees without ".00". */
    private fun rs(n: Double): String =
        if (n == Math.floor(n)) "₹" + n.toLong() else "₹" + String.format(Locale.US, "%.2f", n)
}

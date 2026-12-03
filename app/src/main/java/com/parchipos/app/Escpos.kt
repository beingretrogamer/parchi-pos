package com.parchipos.app

import java.io.ByteArrayOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * ESC/POS bytes for the two slips every sale prints: the customer's bill and
 * the kitchen's parchi.
 *
 * A port of IceCreamOS's src/lib/escpos.ts, trimmed to what a counter needs.
 * Epson-compatible commands only, so it drives the generic 80mm and 58mm
 * printers that shops actually buy.
 */
object Escpos {

    private const val ESC = 0x1b
    private const val GS = 0x1d
    private const val LF = 0x0a

    class Builder {
        private val out = ByteArrayOutputStream()

        init { raw(ESC, 0x40) } // ESC @ — reset whatever the last job left behind

        fun raw(vararg b: Int) = apply { b.forEach { out.write(it) } }
        fun image(raster: ByteArray) = apply { out.write(raster) }

        /**
         * Printers ship with a code page that has no ₹ and no Devanagari, so
         * anything outside printable ASCII would come out as junk glyphs —
         * "?" at least shows where something was lost.
         */
        fun text(s: String) = apply {
            s.replace("₹", "Rs.").forEach { ch -> out.write(if (ch.code in 0x20..0x7e) ch.code else '?'.code) }
        }

        fun line(s: String = "") = text(s).raw(LF)
        fun feed(n: Int) = apply { repeat(n) { out.write(LF) } }
        fun left() = raw(ESC, 0x61, 0)
        fun center() = raw(ESC, 0x61, 1)
        fun bold(on: Boolean) = raw(ESC, 0x45, if (on) 1 else 0)
        /** GS ! — 0x00 normal, 0x01 double height, 0x11 double, 0x22 triple width and height. */
        fun size(n: Int) = raw(GS, 0x21, n)
        /** ESC M — Font A (12x24) or the narrower, shorter Font B (9x17). */
        fun font(small: Boolean) = raw(ESC, 0x4d, if (small) 1 else 0)
        /** ESC 3 — line spacing in dots; the printer still never overlaps tall text. */
        fun spacing(dots: Int) = raw(ESC, 0x33, dots)
        /**
         * GS V B — feeds just far enough to get the last line past the cutter,
         * then partial cut. Any extra feed before this is wasted paper.
         */
        fun cut() = raw(GS, 0x56, 0x42, 0x00)
        fun bytes(): ByteArray = out.toByteArray()
    }

    /** Characters per line of body text. Font B fits a third more on the same paper. */
    fun cols(shop: Prefs.Shop): Int = when {
        !shop.small -> shop.width
        shop.width == 32 -> 42
        else -> 64
    }

    /** Printable dots across: 576 on 80mm paper, 384 on 58mm. */
    private fun dots(shop: Prefs.Shop) = if (shop.width == 32) 384 else 576

    private fun start(shop: Prefs.Shop): Builder {
        val b = Builder()
        if (shop.small) b.font(true).spacing(22)
        return b
    }

    /**
     * The customer's bill, laid out like the restaurant's own billing
     * software: logo and header centred, then name, date, order and bill
     * number, the items in Item / Qty. / Price / Amount columns, the totals
     * right-aligned with the GST split into CGST and SGST, and the grand total
     * large. Special instructions print as Remarks at the foot.
     */
    fun bill(shop: Prefs.Shop, sale: Sale): ByteArray {
        val w = cols(shop)
        val b = start(shop)
        val rule = "-".repeat(w)

        b.center()
        if (shop.brand) b.image(Logo.escpos(shop.logoPath, dots(shop)))
        // The name under the logo too, as text: the logo may be a picture without it.
        if (shop.name.isNotBlank() && !(shop.brand && shop.logoPath.isBlank())) {
            b.bold(true).size(0x01).line(shop.name.take(w)).size(0).bold(false)
        }
        if (shop.address.isNotBlank()) wrap(shop.address, w).forEach { b.line(it) }
        if (shop.phone.isNotBlank()) wrap("Phone: ${shop.phone}", w).forEach { b.line(it) }
        if (shop.gstin.isNotBlank()) b.line("GSTIN: ${shop.gstin}")

        b.left().line(rule)
        b.line("Name: ${sale.customer}")
        b.line(rule)
        // How the order goes: the table, the platform, or dine-in / takeaway at the counter.
        val how = when {
            sale.table != null -> "Dine In: ${sale.table}"
            sale.channel != null -> channelName(sale.channel) + (sale.channelOrderId?.let { " #$it" } ?: "")
            sale.type == OrderType.DINE_IN -> "Dine In"
            sale.type == OrderType.TAKEAWAY -> "Takeaway"
            else -> ""
        }
        b.bold(true).line(row2("Date: ${dateTime(sale.time)}", how, w)).bold(false)
        b.line(row2("Cashier: ${sale.origin.ifBlank { "biller" }}", "Bill No.: ${sale.invoiceNo ?: sale.id}", w))
        // The counter calls the order by its token.
        if (sale.table == null) b.bold(true).line(row2("Token: ${sale.label}", sale.covers?.let { "$it guests" } ?: "", w)).bold(false)
        else sale.covers?.let { b.line("Guests: $it") }
        b.line(rule)

        // Columns: item (the rest) | Qty. (4) | Price (7) | Amount (8)
        val qtyW = 4
        val rateW = 7
        val amtW = 8
        val nameW = w - qtyW - rateW - amtW - 3
        b.line("Item".padEnd(nameW) + " " + "Qty.".padStart(qtyW) + " " + "Price".padStart(rateW) + " " + "Amount".padStart(amtW))
        b.line(rule)
        for (l in sale.lines) {
            val names = wrap(l.name, nameW)
            b.line(
                names.first().padEnd(nameW) + " " +
                    l.qty.toString().padStart(qtyW) + " " +
                    Sales.money(if (l.foc != null) l.mrp ?: 0.0 else l.price).padStart(rateW) + " " +
                    (if (l.foc != null) "FREE" else Sales.money(l.amount)).padStart(amtW)
            )
            names.drop(1).forEach { b.line("  $it") }
            if (l.note.isNotBlank()) wrap("> ${l.note}", w - 2).forEach { b.line("  $it") }
        }
        b.line(rule)

        // Totals, right-aligned under the amounts.
        val valW = 10
        fun right(label: String, value: String) = b.line(label.padStart(w - valW - 1).takeLast(w - valW - 1) + " " + value.padStart(valW))
        right("Total Qty: ${sale.itemCount}   Sub Total", Sales.money(sale.subtotal))
        if (sale.discount > 0) {
            right("Discount" + if (sale.discountReason.isNotBlank()) " (${sale.discountReason.take(16)})" else "", "-" + Sales.money(sale.discount))
        }
        if (sale.serviceCharge > 0) right("Service charge ${plain(sale.serviceChargePct)}%", Sales.money(sale.serviceCharge))
        // GST in the prices, split half and half as CGST and SGST, rate by rate. Only for a registered shop.
        if (shop.gstin.isNotBlank()) {
            val figs = sale.totals.lines
            sale.lines.indices.groupBy { sale.lines[it].taxRate ?: 0.0 }.toSortedMap().forEach { (rate, idx) ->
                if (rate <= 0) return@forEach
                val tax = idx.sumOf { figs.getOrNull(it)?.tax ?: 0L }
                if (tax <= 0) return@forEach
                val half = tax / 2
                right("CGST ${pct(rate / 2)}% (incl.)", Sales.money(Protocol.rupees(tax - half)))
                right("SGST ${pct(rate / 2)}% (incl.)", Sales.money(Protocol.rupees(half)))
            }
        }
        b.line(rule)
        b.bold(true).size(0x01).line(row2("Grand Total", "Rs." + Sales.money(sale.total), w)).size(0).bold(false)
        b.line(rule)
        val paid = when {
            sale.unsettled -> "To pay: Rs." + Sales.money(sale.total)
            sale.onCredit -> "On credit - to pay"
            sale.online -> "Paid on " + channelName(sale.channel) + (sale.channelOrderId?.let { " #$it" } ?: "")
            // "Paid: Cash Rs.100.00 + UPI Rs.79.00"
            sale.payment == SPLIT -> "Paid: " + sale.splitText { "Rs." + Sales.money(it) }
            else -> "Paid: ${sale.payment}"
        }
        wrap(paid, w).forEach { b.line(it) }
        if (sale.remark.isNotBlank()) wrap("Remarks: ${sale.remark}", w).forEach { b.line(it) }
        if (sale.voided) b.bold(true).line("*** VOID: ${sale.voidReason} ***").bold(false)

        b.center()
        wrap(shop.footer.ifBlank { "Thanks For Visit" }, w).forEach { b.line(it) }
        b.cut()
        return b.bytes()
    }

    /**
     * The kitchen's copy: no prices, token and items large.
     *
     * The item lines stay in the big Font A even with small print on — they
     * are read at arm's length over a hot counter. The token is what ties
     * this slip to the customer holding the bill.
     */
    /** ASCII on the slip: printers only have the basic set. */
    private fun channelName(ch: String?) = when (ch) { "SWIGGY" -> "SWIGGY"; "ZOMATO" -> "ZOMATO"; else -> "ONLINE" }

    fun parchi(shop: Prefs.Shop, sale: Sale): ByteArray {
        val w = cols(shop)
        val big = shop.width
        val b = start(shop)

        // A platform's order says so first, large, with its order number: it goes in a bag, not to a table.
        sale.channel?.let { ch ->
            b.center().bold(true).size(0x11).line(channelName(ch) + (sale.channelOrderId?.let { " #$it" } ?: "")).size(0)
            // Which of the outlet's restaurants on it: the kitchen packs in that brand's box.
            sale.listingName?.let { b.bold(true).size(0x01).line(it.uppercase(Locale.US).take(shop.width)).size(0) }
        }
        b.center().bold(true).size(0x11).line("TOKEN ${sale.label}").size(0)
        // A counter order tells the kitchen whether to plate it or pack it.
        if (sale.channel == null && sale.table == null && sale.type != null) b.size(0x01).line(OrderType.slip(sale.type)).size(0)
        b.line("KITCHEN  " + time(sale.time) + if (sale.customer.isNotBlank()) "  ${sale.customer}" else "").bold(false)
        b.left().line("-".repeat(w))

        // Quantity first: the kitchen reads "how many" before "of what".
        // Double height only, so a long name still fits on one line.
        b.font(false).bold(true)
        for (l in sale.lines) {
            val qty = "${l.qty} x "
            val names = wrap(l.name, big - qty.length)
            b.size(0x01)
            b.line(qty + names.first())
            names.drop(1).forEach { b.line(" ".repeat(qty.length) + it) }
            // Normal size but bold: it must be noticed, not compete with the item.
            b.size(0)
            if (l.note.isNotBlank()) wrap(">> ${l.note}", big - 4).forEach { b.line("    $it") }
        }
        b.size(0).bold(false).font(shop.small)

        b.line("-".repeat(w))
        // Special instructions for the whole order, at the foot where the cook looks last.
        if (sale.remark.isNotBlank()) {
            b.font(false).bold(true).size(0x01)
            wrap("REMARKS: ${sale.remark}", big).forEach { b.line(it) }
            b.size(0).bold(false).font(shop.small)
            b.line("-".repeat(w))
        }
        b.line(row2("${sale.itemCount} items", "Bill ${sale.id}", w))
        b.cut()
        return b.bytes()
    }

    /**
     * A table's round for the kitchen, like [parchi]: the table large, then each item. A round
     * that takes items back prints as CANCEL, with the reason, so the kitchen stops making them.
     */
    fun round(shop: Prefs.Shop, table: String, round: Tables.Round, no: Int, covers: Int?): ByteArray {
        val w = cols(shop)
        val big = shop.width
        val b = start(shop)
        val cancel = round.lines.all { it.qty < 0 }

        b.center().bold(true).size(0x11).line(if (cancel) "CANCEL $table" else "TABLE $table").size(0)
        b.line((if (cancel) "TAKE BACK" else "ROUND $no") + "  " + time(round.time) + if (round.origin.isNotBlank()) "  ${round.origin}" else "").bold(false)
        b.left().line("-".repeat(w))
        b.font(false).bold(true)
        for (l in round.lines) {
            val qty = "${Math.abs(l.qty)} x "
            val names = wrap(l.name, big - qty.length)
            b.size(0x01)
            b.line(qty + names.first())
            names.drop(1).forEach { b.line(" ".repeat(qty.length) + it) }
            b.size(0)
            if (l.note.isNotBlank()) wrap(">> ${l.note}", big - 4).forEach { b.line("    $it") }
            if (l.qty < 0 && l.reason.isNotBlank()) wrap("!! ${l.reason}", big - 4).forEach { b.line("    $it") }
        }
        b.size(0).bold(false).font(shop.small)
        b.line("-".repeat(w))
        if (round.remark.isNotBlank()) {
            b.font(false).bold(true).size(0x01)
            wrap("REMARKS: ${round.remark}", big).forEach { b.line(it) }
            b.size(0).bold(false).font(shop.small)
            b.line("-".repeat(w))
        }
        b.line(row2("${round.lines.sumOf { Math.abs(it.qty) }} items", covers?.let { "$it guests" } ?: "", w))
        b.cut()
        return b.bytes()
    }

    /** Slip for money received from a credit customer, with what they still owe. */
    fun receipt(shop: Prefs.Shop, r: Receipt, balanceAfter: Double): ByteArray {
        val w = cols(shop)
        val b = start(shop).center()
        if (shop.name.isNotBlank()) b.bold(true).size(0x01).line(shop.name.take(w)).size(0).bold(false)
        if (shop.phone.isNotBlank()) b.line("Ph: ${shop.phone}")
        b.bold(true).line("PAYMENT RECEIVED").bold(false)
        b.left().line("-".repeat(w))
        b.line(row2("Date", dateTime(r.time), w))
        b.line(row2("From", r.customer, w))
        b.line(row2("Mode", r.mode, w))
        if (r.note.isNotBlank()) wrap("Note: ${r.note}", w).forEach { b.line(it) }
        b.line("-".repeat(w))
        b.bold(true).size(0x01).line(row2("RECEIVED", "Rs." + Sales.money(r.amount), w)).size(0).bold(false)
        if (r.discount > 0) b.line(row2("Discount allowed", "Rs." + Sales.money(r.discount), w))
        b.line(row2("Balance due", "Rs." + Sales.money(maxOf(0.0, balanceAfter)), w))
        if (balanceAfter < -0.005) b.line(row2("Advance with us", "Rs." + Sales.money(-balanceAfter), w))
        if (r.voided) b.bold(true).line("*** VOID: ${r.voidReason} ***").bold(false)
        b.line("-".repeat(w)).center().line("Thank you!")
        return b.cut().bytes()
    }

    fun test(shop: Prefs.Shop): ByteArray {
        val w = cols(shop)
        val b = start(shop).center()
        if (shop.brand) b.image(Logo.escpos(shop.logoPath, dots(shop)))
        return b.bold(true).size(0x01).line("TEST PRINT").size(0).bold(false)
            .line(dateTime(System.currentTimeMillis()))
            .line("-".repeat(w))
            .line("If you can read this,")
            .line("this device can reach the printer.")
            .line("$w columns" + if (shop.small) ", small print" else "")
            .line("-".repeat(w))
            .cut()
            .bytes()
    }

    /** Left label and right value, padded to `width`; the label gives way first. */
    fun row2(left: String, right: String, width: Int): String {
        if (left.length + right.length + 1 > width) {
            return left.take(maxOf(1, width - right.length - 1)) + " " + right
        }
        return left + " ".repeat(width - left.length - right.length) + right
    }

    /** Splits on spaces where it can, hard-breaks words longer than a line. */
    fun wrap(text: String, width: Int): List<String> {
        val out = ArrayList<String>()
        var line = ""
        for (word0 in text.trim().split(Regex("\\s+"))) {
            var word = word0
            while (word.length > width) {
                if (line.isNotEmpty()) { out.add(line); line = "" }
                out.add(word.take(width))
                word = word.drop(width)
            }
            line = when {
                line.isEmpty() -> word
                line.length + 1 + word.length <= width -> "$line $word"
                else -> { out.add(line); word }
            }
        }
        if (line.isNotEmpty() || out.isEmpty()) out.add(line)
        return out
    }

    /** 60 rather than 60.00 — the column is narrow and paise are rare. */
    private fun plain(n: Double): String =
        if (n == Math.floor(n)) n.toLong().toString() else Sales.money(n)

    /** 2.5, 9, 0.25: a rate without trailing zeros. */
    private fun pct(n: Double): String = java.math.BigDecimal(n).setScale(2, java.math.RoundingMode.HALF_UP).stripTrailingZeros().toPlainString()

    private fun dateTime(t: Long) = SimpleDateFormat("dd/MM/yy HH:mm", Locale.US).format(Date(t))
    private fun time(t: Long) = SimpleDateFormat("HH:mm", Locale.US).format(Date(t))
}

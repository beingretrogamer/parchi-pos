package com.parchipos.app

import android.content.Context
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * Swiggy / Zomato payouts: what each platform should pay for a week's
 * orders, and whether what arrived matches.
 *
 * The owner enters each platform's terms once ([Terms]: commission, GST on
 * it, fees, TDS, packing, payout cycle). Every platform order then has an
 * expected payout ([forOrder]), orders are grouped into the platform's
 * payout weeks ([weeks]), and the money received for a week is recorded
 * against it ([recordReceived]) so the difference shows.
 *
 * The arithmetic is plain and pure (no Android calls), so it is tested on
 * its own. It follows the platforms' statements: order value = food +
 * packing - the restaurant's discounts; commission and payment fees are a
 * percentage of it, with 18% GST on them; under GST section 9(5) the
 * platform pays the 5% GST on food and, when menu prices include it, takes
 * it back out of the order value (5/105). A week is worked out on its
 * totals, as the statement does, not order by order.
 */
object Payouts {

    data class Terms(
        /** Commission, percent. */
        val commissionPct: Double = 0.0,
        /** Whether the commission is also charged on the packing charge. */
        val commissionOnPacking: Boolean = true,
        /** Payment collection / other percentage fee, on the order value. */
        val feePct: Double = 0.0,
        /** Fixed fee per order, rupees (before GST). */
        val feePerOrder: Double = 0.0,
        /** GST on the commission and fees, percent. */
        val gstOnFeesPct: Double = 18.0,
        /** Income-tax TDS (194-O) the platform holds back, percent of the order value. */
        val tdsPct: Double = 0.0,
        /**
         * Food GST the platform pays under section 9(5) and takes back from
         * GST-inclusive prices, percent (5); 0 when it charges the customer on top.
         */
        val platformGstPct: Double = 0.0,
        /**
         * GST the platform adds on top of your price for the customer, percent
         * (Zomato: 5), when its commission, fees and ads are charged on that
         * GST-inclusive "commissionable value". The GST itself goes to the
         * government, so it never reaches you or costs you. 0: fees on your price.
         */
        val feesOnGstPct: Double = 0.0,
        /** How much of a discount on the order the restaurant pays, percent; the platform pays the rest. */
        val restaurantDiscountSharePct: Double = 100.0,
        /** Day the payout week starts: Calendar.MONDAY … SUNDAY. */
        val weekStart: Int = Calendar.MONDAY,
        /** The week's money arrives this many days after the week starts. */
        val payoutAfterDays: Int = 10,
        /** Ads (Zomato Grow Maxx), percent of the same value as the commission, with GST on fees on top. */
        val adsPct: Double = 0.0,
        /** Whether the ads run: the switch on the payouts screen. */
        val adsOn: Boolean = false,
        /** The first day ads are charged, yyyyMMdd; orders before it never are. Blank: from the start. */
        val adsFrom: String = "",
    ) {
        /** Whether an order on [day] (yyyyMMdd) pays for ads. */
        fun adsOnDay(day: String): Boolean = adsOn && adsPct > 0 && (adsFrom.isBlank() || day >= adsFrom)

        fun toJson(): JSONObject = JSONObject()
            .put("commissionPct", commissionPct).put("commissionOnPacking", commissionOnPacking)
            .put("feePct", feePct).put("feePerOrder", feePerOrder).put("gstOnFeesPct", gstOnFeesPct)
            .put("tdsPct", tdsPct).put("platformGstPct", platformGstPct).put("restaurantDiscountSharePct", restaurantDiscountSharePct)
            .put("feesOnGstPct", feesOnGstPct).put("adsPct", adsPct).put("adsOn", adsOn).put("adsFrom", adsFrom)
            .put("weekStart", weekStart).put("payoutAfterDays", payoutAfterDays)

        companion object {
            fun from(o: JSONObject?): Terms {
                if (o == null) return Terms()
                fun d(k: String, def: Double) = o.optDouble(k, def).takeIf { !it.isNaN() } ?: def
                return Terms(
                    commissionPct = d("commissionPct", 0.0), commissionOnPacking = o.optBoolean("commissionOnPacking", true),
                    feePct = d("feePct", 0.0), feePerOrder = d("feePerOrder", 0.0), gstOnFeesPct = d("gstOnFeesPct", 18.0),
                    tdsPct = d("tdsPct", 0.0), platformGstPct = d("platformGstPct", 0.0), restaurantDiscountSharePct = d("restaurantDiscountSharePct", 100.0),
                    weekStart =o.optInt("weekStart", Calendar.MONDAY).coerceIn(1, 7),
                    payoutAfterDays = o.optInt("payoutAfterDays", 10).coerceIn(0, 60),
                    feesOnGstPct = d("feesOnGstPct", 0.0), adsPct = d("adsPct", 0.0), adsOn = o.optBoolean("adsOn", false),
                    adsFrom = o.optString("adsFrom", "").filter { it.isDigit() }.take(8),
                )
            }
        }
    }

    /** One order's money, as the platform's statement shows it. */
    data class Breakdown(
        val food: Double,
        val packing: Double,
        /** The restaurant's share of the discount. */
        val discount: Double,
        val commission: Double,
        val fees: Double,
        val gst: Double,
        val tds: Double,
        /** Food GST (9(5)) taken back out of GST-inclusive prices. */
        val foodGst: Double = 0.0,
        /** Ads (Grow Maxx), before their GST (which is in [gst]). */
        val ads: Double = 0.0,
        /** What the commission and fees were charged on: the order value, with GST when the platform charges on it. */
        val commissionable: Double = 0.0,
    ) {
        /** What the customer's order is worth to the restaurant before the platform's cut. */
        val gross: Double get() = r2(food + packing - discount)
        val deductions: Double get() = r2(commission + fees + gst + tds + foodGst + ads)
        val payout: Double get() = r2(gross - deductions)

        operator fun plus(o: Breakdown) = Breakdown(
            r2(food + o.food), r2(packing + o.packing), r2(discount + o.discount),
            r2(commission + o.commission), r2(fees + o.fees), r2(gst + o.gst), r2(tds + o.tds), r2(foodGst + o.foodGst),
            r2(ads + o.ads), r2(commissionable + o.commissionable),
        )

        companion object { val ZERO = Breakdown(0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0) }
    }

    /** Expected payout for one platform order. Voided orders are worth nothing. */
    fun forOrder(s: Sale, t: Terms, ads: Boolean = t.adsOnDay(s.day)): Breakdown =
        if (s.voided) Breakdown.ZERO else compute(s.subtotal, s.packing, s.discount * t.restaurantDiscountSharePct / 100, 1, t,
            adsGross0 = if (ads) s.subtotal + s.packing - s.discount * t.restaurantDiscountSharePct / 100 else 0.0)

    /**
     * The arithmetic, on totals: [orders] orders of [food0] + [packing0] - [discount0].
     * [adsGross0]: the part of that order value that pays for ads (orders since ads started).
     */
    fun compute(food0: Double, packing0: Double, discount0: Double, orders: Int, t: Terms, adsGross0: Double = 0.0): Breakdown {
        if (orders == 0) return Breakdown.ZERO
        // In whole paise, each figure rounded half up once, as the statements print them.
        val food = Protocol.paise(food0)
        val packing = Protocol.paise(packing0)
        val discount = Protocol.paise(discount0)
        val gross = food + packing - discount
        // Zomato charges on the value with the customer's GST in it ("commissionable value").
        val withGst = 1 + t.feesOnGstPct / 100
        fun onGst(p: Long): Long = Math.round(p * withGst)
        val base = onGst(food - discount + if (t.commissionOnPacking) packing else 0)
        val commissionable = onGst(gross)
        fun pct(of: Long, p: Double): Long = Math.round(of * p / 100)
        val commission = pct(base, t.commissionPct)
        val fees = pct(commissionable, t.feePct) + Protocol.paise(t.feePerOrder) * orders
        val ads = pct(onGst(Protocol.paise(adsGross0)), t.adsPct)
        val gst = pct(commission + fees + ads, t.gstOnFeesPct)
        val tds = pct(gross, t.tdsPct)
        val foodGst = Math.round(gross * t.platformGstPct / (100 + t.platformGstPct))
        fun rs(p: Long) = Protocol.rupees(p)
        return Breakdown(rs(food), rs(packing), rs(discount), rs(commission), rs(fees), rs(gst), rs(tds), rs(foodGst), rs(ads), rs(commissionable))
    }

    /**
     * A week's (or any set's) expected payout, worked out on its totals as the platform's statement is.
     * [ads]: null follows the terms (the switch and the start day); true or false forces it, to compare.
     */
    fun forOrders(sales: List<Sale>, t: Terms, ads: Boolean? = null): Breakdown {
        val live = sales.filterNot { it.voided }
        val share = t.restaurantDiscountSharePct / 100
        val paying = live.filter { s -> ads ?: t.adsOnDay(s.day) }.takeIf { ads != false }.orEmpty()
        return compute(live.sumOf { it.subtotal }, live.sumOf { it.packing }, live.sumOf { it.discount } * share, live.size, t,
            adsGross0 = paying.sumOf { it.subtotal + it.packing - it.discount * share })
    }

    /** Midnight of the first day of the payout week [time] falls in. */
    fun weekStartOf(time: Long, t: Terms): Long {
        val c = Calendar.getInstance().apply {
            timeInMillis = time
            set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }
        while (c.get(Calendar.DAY_OF_WEEK) != t.weekStart) c.add(Calendar.DAY_OF_MONTH, -1)
        return c.timeInMillis
    }

    fun dayKey(t: Long): String = SimpleDateFormat("yyyyMMdd", Locale.US).format(Date(t))

    private fun addDays(t: Long, n: Int): Long = Calendar.getInstance().apply { timeInMillis = t; add(Calendar.DAY_OF_MONTH, n) }.timeInMillis

    /**
     * What was recorded as received for one week, and the platform's own
     * adjustments in it (penalties, refunds, a deduction carried from
     * another week): negative takes money off, positive adds.
     */
    data class Received(val amount: Double, val on: Long, val ref: String, val note: String, val adjustment: Double = 0.0)

    // ── Listings: one platform, several restaurants ─────────────────────

    /**
     * A restaurant the outlet is listed as on a platform. One kitchen may be
     * two restaurants on Swiggy (Scoops and Sips for waffles and shakes,
     * Chaska Club for snacks), each with its own commission, statement and
     * payout.
     */
    data class Listing(val id: String, val name: String)

    /**
     * Whose payout: a platform, or one of its listings. A platform with no
     * listings set up is one account.
     */
    data class Account(val channel: String, val listing: Listing? = null) {
        val key: String get() = channel + (listing?.let { ":" + it.id } ?: "")
    }

    private fun listingsKey(ch: String) = "payout.listings.$ch"

    fun listings(c: Context, channel: String): List<Listing> = try {
        val a = org.json.JSONArray(Prefs.p(c).getString(listingsKey(channel), "[]"))
        (0 until a.length()).map { a.getJSONObject(it) }.map { Listing(it.optString("id"), it.optString("name")) }.filter { it.id.isNotBlank() }
    } catch (_: Exception) { emptyList() }

    fun setListings(c: Context, channel: String, list: List<Listing>) = Prefs.p(c).edit().putString(listingsKey(channel),
        org.json.JSONArray().apply { list.forEach { put(JSONObject().put("id", it.id).put("name", it.name)) } }.toString()).apply()

    /** Every account of [channels]: each listing, or the platform itself when it has none. */
    fun accounts(c: Context, channels: List<String>): List<Account> =
        channels.flatMap { ch -> listings(c, ch).map { Account(ch, it) }.ifEmpty { listOf(Account(ch)) } }

    /**
     * Whether [s] belongs to [a]. An order from before the platform's
     * listings were set up (no listing on it) counts towards the first one.
     */
    fun belongs(s: Sale, a: Account, firstListingId: String?): Boolean =
        s.channel == a.channel && (a.listing == null || (s.listing ?: firstListingId) == a.listing.id)

    data class Week(
        val account: Account,
        /** Midnight of its first day. */
        val start: Long,
        val orders: List<Sale>,
        val expected: Breakdown,
        val received: Received?,
        val terms: Terms,
    ) {
        val channel: String get() = account.channel
        val key: String get() = dayKey(start)
        /** Last day of the week (midnight). */
        val end: Long get() = addDays(start, 6)
        /** When the platform should pay it. */
        val due: Long get() = addDays(start, terms.payoutAfterDays)
        /** Received minus (expected + the platform's adjustments): negative means it paid less than it should. */
        val difference: Double? get() = received?.let { r2(it.amount - expected.payout - it.adjustment) }
    }

    /**
     * One account's payout weeks, newest first, from its orders (voided ones
     * included, worth nothing) and what was recorded as received.
     * [firstListingId]: the platform's first listing, which takes orders that name none.
     */
    fun weeks(account: Account, sales: List<Sale>, terms: Terms, received: Map<String, Received>, firstListingId: String? = account.listing?.id): List<Week> =
        sales.filter { belongs(it, account, firstListingId) }
            .groupBy { weekStartOf(it.time, terms) }
            .map { (start, list) ->
                val orders = list.sortedBy { it.time }
                Week(account, start, orders, forOrders(orders, terms), received[dayKey(start)], terms)
            }
            .sortedByDescending { it.start }

    /** [weeks] for an account, its terms and recorded payouts read from the device. */
    fun weeks(c: Context, account: Account): List<Week> =
        weeks(account, Sales.all(c), terms(c, account), received(c, account), listings(c, account.channel).firstOrNull()?.id)

    // ── Packing charges on platform orders ──────────────────────────────

    /**
     * One packing charge: [amount] rupees for items of [category] (blank:
     * every item), either once per order that has any ([perItem] false, ₹10
     * for waffles) or for each piece ([perItem] true, ₹6 a snack).
     */
    data class PackingRule(val category: String, val amount: Double, val perItem: Boolean)

    /** What a platform order's packing comes to, from its lines (category, quantity). The cashier can still change it. */
    fun packingFor(lines: List<Pair<String, Int>>, rules: List<PackingRule>): Double {
        var total = 0.0
        for (r in rules) {
            val mine = lines.filter { r.category.isBlank() || Menu.catKey(it.first) == Menu.catKey(r.category) }
            val qty = mine.sumOf { it.second }
            if (qty <= 0) continue
            total += if (r.perItem) r.amount * qty else r.amount
        }
        return r2(total)
    }

    private const val PACKING_KEY = "payout.packing"

    /** The outlet's packing rules, the same on every platform. */
    fun packingRules(c: Context): List<PackingRule> = try {
        val a = org.json.JSONArray(Prefs.p(c).getString(PACKING_KEY, "[]"))
        (0 until a.length()).map { a.getJSONObject(it) }.map { PackingRule(it.optString("category"), it.optDouble("amount", 0.0), it.optBoolean("perItem")) }
    } catch (_: Exception) { emptyList() }

    fun setPackingRules(c: Context, rules: List<PackingRule>) = Prefs.p(c).edit().putString(PACKING_KEY,
        org.json.JSONArray().apply { rules.forEach { put(JSONObject().put("category", it.category).put("amount", it.amount).put("perItem", it.perItem)) } }.toString()).apply()

    // ── Storage: terms in preferences, received payouts as local records ──

    private fun termsKey(a: Account) = "payout.terms.${a.key}"

    /** An account's terms; a listing without its own starts from its platform's. */
    fun terms(c: Context, a: Account): Terms =
        (Prefs.p(c).getString(termsKey(a), null) ?: a.listing?.let { Prefs.p(c).getString(termsKey(Account(a.channel)), null) })
            ?.let { try { Terms.from(JSONObject(it)) } catch (_: Exception) { null } } ?: Terms()

    fun setTerms(c: Context, a: Account, t: Terms) = Prefs.p(c).edit().putString(termsKey(a), t.toJson().toString()).apply()

    /** Kept on this device only: Parchi Cloud has no payout records yet. */
    const val KIND = "payout"

    private fun recId(a: Account, weekKey: String) = "pay_${a.key.replace(':', '_')}_$weekKey"

    fun received(c: Context, a: Account): Map<String, Received> =
        Store.records(c, KIND).filter { it.data.optString("account", it.data.optString("channel")) == a.key }.associate { r ->
            r.data.optString("week") to Received(r.data.optDouble("amount", 0.0), r.data.optLong("on"), r.data.optString("ref"), r.data.optString("note"), r.data.optDouble("adjustment", 0.0))
        }

    /** Records (or replaces) what arrived for a week, with the expected figures at that moment for the record. */
    fun recordReceived(c: Context, week: Week, amount: Double, on: Long, ref: String, note: String, adjustment: Double = 0.0) {
        val e = week.expected
        val data = JSONObject().put("channel", week.channel).put("account", week.account.key)
            .put("listing", week.account.listing?.name ?: JSONObject.NULL).put("week", week.key)
            .put("amount", amount).put("adjustment", adjustment).put("on", on).put("ref", ref.trim().take(60)).put("note", note.trim().take(200))
            .put("expected", JSONObject().put("food", e.food).put("packing", e.packing).put("discount", e.discount)
                .put("commission", e.commission).put("fees", e.fees).put("gst", e.gst).put("tds", e.tds).put("foodGst", e.foodGst).put("payout", e.payout)
                .put("orders", week.orders.count { !it.voided }))
            .put("terms", week.terms.toJson())
        Store.saveRecord(c, Store.Rec(KIND, recId(week.account, week.key), data, updatedAt = System.currentTimeMillis(), dirty = false))
    }

    fun clearReceived(c: Context, week: Week) {
        Store.db(c).delete("records", "kind = ? AND id = ?", arrayOf(KIND, recId(week.account, week.key)))
    }

    /** One row per order, to set beside the platform's own statement. */
    fun csv(week: Week): String {
        val date = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US)
        val sb = StringBuilder("date,platform_order_no,token,status,food,packing,discount_restaurant,commission,fees,gst_on_fees,tds,food_gst_9_5,ads,expected_payout\n")
        for (s in week.orders) {
            val b = forOrder(s, week.terms)
            sb.append(listOf(date.format(Date(s.time)), s.channelOrderId ?: "", s.label, if (s.voided) "VOID" else "OK",
                m(b.food), m(b.packing), m(b.discount), m(b.commission), m(b.fees), m(b.gst), m(b.tds), m(b.foodGst), m(b.ads), m(b.payout)).joinToString(",")).append('\n')
        }
        val e = week.expected
        // The week's figures on its totals (as the statement has them): they may differ from the column sums by paise.
        sb.append(listOf("WEEK TOTAL", "", "", "", m(e.food), m(e.packing), m(e.discount), m(e.commission), m(e.fees), m(e.gst), m(e.tds), m(e.foodGst), m(e.ads), m(e.payout)).joinToString(",")).append('\n')
        week.received?.let {
            if (it.adjustment != 0.0) sb.append("ADJUSTMENTS,,,,,,,,,,,,,${m(it.adjustment)}\n")
            sb.append("RECEIVED,${it.ref},,,,,,,,,,,,${m(it.amount)}\nDIFFERENCE,,,,,,,,,,,,,${m(week.difference ?: 0.0)}\n")
        }
        return sb.toString()
    }

    private fun m(n: Double) = String.format(Locale.US, "%.2f", n)

    fun r2(n: Double): Double = Math.round(n * 100) / 100.0
}

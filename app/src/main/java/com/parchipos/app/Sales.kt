package com.parchipos.app

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.UUID

data class SaleLine(
    val name: String,
    /** Rupees each, as agreed at the counter. Stored as paise. */
    val price: Double,
    val qty: Int,
    /** "less spicy", "Mint mojito" — printed under the item on both slips. */
    val note: String = "",
    /** The menu item it was rung up from; null for a custom item. Reports follow renames by it. */
    val itemId: String? = null,
    /** The size or flavour picked, "Half"; null for a single-price item. */
    val variant: String? = null,
    /** Typed in at the counter rather than picked from the menu. */
    val custom: Boolean = false,
    /** GST percent in force when it was rung up; later rate changes never rewrite old bills. */
    val taxRate: Double? = null,
    /**
     * Given free of charge (price 0): the offer or reason, "Free Mini waffle on ₹399+".
     * Null for a line the customer pays for.
     */
    val foc: String? = null,
    /** A free line's usual price each, rupees: what the freebie was worth. */
    val mrp: Double? = null,
) {
    val amount: Double get() = price * qty
}

/**
 * An owner's or manager's PIN let a restricted action through (till rules):
 * which action, who, when, and a proof made with their PIN's key.
 */
data class ApprovalNote(val action: String, val userId: String, val name: String, val at: Long, val proof: String) {
    fun toJson(): JSONObject = JSONObject().put("action", action).put("userId", userId).put("name", name).put("at", at).put("proof", proof)

    companion object {
        fun from(o: JSONObject) = ApprovalNote(o.optString("action"), o.optString("userId"), o.optString("name"), o.optLong("at"), o.optString("proof"))

        fun listFrom(a: JSONArray?): List<ApprovalNote> = (0 until (a?.length() ?: 0)).mapNotNull { a!!.optJSONObject(it)?.let(::from) }

        fun toArray(list: List<ApprovalNote>) = JSONArray().apply { list.forEach { put(it.toJson()) } }
    }
}

/** The payment mode of a bill put on the customer's account (udhaar). */
const val CREDIT = "CREDIT"
/** Paid to Swiggy or Zomato, which pays the shop later (plan §17). */
const val ONLINE = "ONLINE"
/** Paid partly in cash and partly by UPI: the parts are in [Sale.split]. */
const val SPLIT = "SPLIT"

data class Sale(
    val id: String,
    val token: Int,
    val time: Long,
    val lines: List<SaleLine>,
    val payment: String,
    val customer: String,
    val voided: Boolean = false,
    /**
     * Never changes, unlike [id], which follows the bill to a new day. It is
     * how IceCreamOS tells this sale apart from every other phone's.
     */
    val uid: String = UUID.randomUUID().toString(),
    /** Bumped by every edit (void, payment, date); the cloud keeps the newest state. */
    val updatedAt: Long = System.currentTimeMillis(),
    /**
     * Token letter of the phone that rang it up (A, B, …), from IceCreamOS.
     * Empty before this phone first synced. Phones bill at the same time and
     * each counts tokens from 1, so the letter is what tells "A5" from "B5".
     */
    val letter: String = "",
    /** Empty for this phone's own bills; otherwise the name of the phone that rang it up. */
    val phone: String = "",
    /** Rupees off the whole bill, already worked out from a percent if one was given. */
    val discount: Double = 0.0,
    val discountReason: String = "",
    /** Why it was voided; required when voiding, cleared on restore. */
    val voidReason: String = "",
    /** Parchi Cloud id of the phone that rang it up; null before the cloud. */
    val deviceId: String? = null,
    /** That phone's name when it rang it up ("Counter"). */
    val origin: String = "",
    /** The customer record a credit bill goes on (Parchi Cloud); null for name-only bills. */
    val customerId: String? = null,
    /** "A/26-27/000123", from the first cloud connection on; null before. */
    val invoiceNo: String? = null,
    /** Edit time of each field group (void, payment, date, content), so edits on two phones both survive. */
    val fieldTimes: Map<String, Long> = emptyMap(),
    /** PINs that let restricted actions through on this bill: a price change, a void… */
    val approvals: List<ApprovalNote> = emptyList(),
    /** A table bill: the order it settles, the table's name as printed, and the rounds it covers. */
    val orderId: String? = null,
    val table: String? = null,
    val roundIds: List<String> = emptyList(),
    /** Guests at the table, when someone counted them. */
    val covers: Int? = null,
    /** On table bills only (outlet setting); 0 for none, or after the guest asked for it off. */
    val serviceChargePct: Double = 0.0,
    /** When a table bill was paid; null until then, and on counter bills. */
    val settledAt: Long? = null,
    /** A Swiggy or Zomato order (plan §17): paid to the platform (payment ONLINE), its order number if typed. */
    val channel: String? = null,
    val channelOrderId: String? = null,
    /**
     * DINE_IN, TAKEAWAY or DELIVERY ([OrderType]): how the food leaves the
     * kitchen, so the BOM in IceCreamOS / Parchi Cloud adds packing for
     * takeaway and delivery. Null on bills from before it was recorded; see [type].
     */
    val orderType: String? = null,
    /** Special instructions for the whole order ("less spicy, no onion"), printed as Remarks at the foot of both slips. */
    val remark: String = "",
    /**
     * Packing charge on a Swiggy / Zomato order, rupees. The platform collects
     * it from the customer and pays it on with the order; it is not in [total]
     * (the food sale) but is in the expected payout ([Payouts]).
     */
    val packing: Double = 0.0,
    /**
     * Which of the outlet's restaurants on that platform took the order
     * ([Payouts.Listing]: Scoops and Sips, Chaska Club…): its id, and its
     * name as it was then, for the slip and for other phones.
     */
    val listing: String? = null,
    val listingName: String? = null,
    /**
     * A [SPLIT] bill's parts, rupees: "CASH" and "UPI", adding up to [total].
     * Empty for every other payment.
     */
    val split: Map<String, Double> = emptyMap(),
) {
    /** What came into the drawer in cash for this bill: all of a cash bill, a split bill's cash part. */
    val paidCash: Double get() = when (payment) { "CASH" -> total; SPLIT -> split["CASH"] ?: 0.0; else -> 0.0 }
    /** What came in by UPI: all of a UPI bill, a split bill's UPI part. */
    val paidUpi: Double get() = when (payment) { "UPI" -> total; SPLIT -> split["UPI"] ?: 0.0; else -> 0.0 }
    /** "Cash ₹100 + UPI ₹79", for a split bill's slip and rows. */
    fun splitText(rs: (Double) -> String): String = "Cash ${rs(split["CASH"] ?: 0.0)} + UPI ${rs(split["UPI"] ?: 0.0)}"
    /** [orderType], or what an older bill must have been: a table bill was eaten in, a platform's order delivered. */
    val type: String? get() = orderType ?: OrderType.implied(this)
    /** Paid to a platform, not at the counter: in the day's sales, in no drawer. */
    val online: Boolean get() = payment == ONLINE
    /** What the slip and the screen call it: "A12", or "12" without a letter. */
    val label: String get() = letter + token
    val mine: Boolean get() = phone.isEmpty()
    /** Before the discount. */
    val subtotal: Double get() = lines.sumOf { it.amount }
    /** The shared arithmetic (paise, tax, service charge), exactly as the server works it out. */
    val totals: Protocol.Totals get() = Protocol.billTotals(
        lines.map { Protocol.Line(Protocol.paise(it.price), it.qty, it.taxRate ?: 0.0) }, Protocol.paise(discount), true, serviceChargePct,
    )
    /** What the customer pays (a service charge included). */
    val total: Double get() = if (serviceChargePct > 0) Protocol.rupees(totals.total) else maxOf(0.0, subtotal - discount)
    /** The service charge with its tax, as the bill prints it (prices include tax). */
    val serviceCharge: Double get() = if (serviceChargePct > 0) Protocol.rupees(totals.serviceChargeShown(true)) else 0.0
    /** A table bill printed but not paid yet: in the day's sales, in no payment. */
    val unsettled: Boolean get() = payment.isEmpty()
    /** On the customer's account rather than paid at the counter; see [Ledger]. */
    val onCredit: Boolean get() = payment == CREDIT
    val itemCount: Int get() = lines.sumOf { it.qty }
    /** The day it belongs to, as yyyyMMdd — what the Sales screen groups by. */
    val day: String get() = SimpleDateFormat("yyyyMMdd", Locale.US).format(Date(time))
}

/**
 * Every bill, in parchi.db (see [Store]).
 *
 * The functions are the ones the screens always called. Each edit stamps the
 * time on the field group it touched (void, payment, date), so an edit made
 * here and a different one made on another phone both survive a sync.
 */
object Sales {

    fun record(c: Context, sale: Sale) {
        Store.saveBill(c, sale.copy(fieldTimes = sale.fieldTimes.ifEmpty { Bills.allGroups(sale.updatedAt) }))
    }

    fun all(c: Context): List<Sale> = shown(c, null, null)

    fun forDay(c: Context, day: String): List<Sale> = shown(c, "day = ?", arrayOf(day))

    /** Credit bills, voided ones included, for the dues screens. */
    fun onCredit(c: Context): List<Sale> = shown(c, "payment = ?", arrayOf(CREDIT))

    /**
     * The bills the screens show. A device in an account shows the account's
     * sales, the same on every device of the outlet: a copy of another phone's
     * bill that came through the IceCreamOS feed shows only once the account
     * has that bill too (it then has a sequence number), which it does when
     * that phone connects and uploads its own. The copy stays on this device,
     * and shows again if the device leaves the account.
     */
    private fun shown(c: Context, where: String?, args: Array<String>?): List<Sale> {
        if (!Cloud.connected(c)) return Store.bills(c, where, args)
        val hide = "NOT (src = '${Src.FEED}' AND seq = 0)"
        return Store.bills(c, if (where == null) hide else "($where) AND $hide", args)
    }

    // Edits find a bill by uid: bill ids from before token letters repeat
    // across phones, and any phone may edit any phone's bill.

    fun setVoided(c: Context, uid: String, voided: Boolean, reason: String = "", approval: Manager.Approval? = null) = edit(c, uid, "void", approval) {
        it.copy(voided = voided, voidReason = if (voided) reason else "")
    }

    /**
     * For a bill rung up as Cash that was paid by UPI, or the other way round,
     * or put on the customer's account (connected, that account is a customer record).
     */
    fun setPayment(c: Context, uid: String, payment: String, approval: Manager.Approval? = null, split: Map<String, Double> = emptyMap()) = edit(c, uid, "payment", approval) {
        it.copy(payment = payment, split = if (payment == SPLIT) split else emptyMap(),
            customerId = if (payment == CREDIT) it.customerId ?: Customers.ensure(c, it.customer) else it.customerId,
            // Moved off a platform, it is the counter's again.
            channel = if (payment == ONLINE) it.channel else null, channelOrderId = if (payment == ONLINE) it.channelOrderId else null)
    }

    /**
     * A printed table bill is paid: how (credit goes on [customer]'s dues), and when. The first
     * payment of a bill is part of the sale, so it needs no PIN; changing it later is [setPayment].
     */
    fun settle(c: Context, uid: String, payment: String, customer: String = "", split: Map<String, Double> = emptyMap()) = edit(c, uid, "payment", null) {
        val name = customer.trim().ifBlank { it.customer }
        it.copy(payment = payment, split = if (payment == SPLIT) split else emptyMap(), customer = name, customerId = if (payment == CREDIT) Customers.ensure(c, name) else null, settledAt = Cloud.now(c))
    }

    /**
     * A platform order put on the wrong platform or restaurant (Swiggy for
     * Zomato, say). Its lines take the right platform's prices from the menu
     * (a line the menu doesn't price there keeps its own), so its total and
     * expected payout follow. Both the payment group (the platform) and the
     * content (the listing and lines) are stamped.
     */
    fun setChannel(c: Context, uid: String, channel: String, listing: Payouts.Listing?, approval: Manager.Approval? = null) {
        val menu = Menu.all(c).associateBy { it.id }
        val key = channel + (listing?.let { ":" + it.id } ?: "")
        edit(c, uid, "payment", approval) { s ->
            val lines = s.lines.map { l ->
                val item = l.itemId?.let(menu::get) ?: return@map l
                val price = if (l.variant != null) item.sizesOn(key).find { it.label == l.variant }?.priceOn(key) else item.priceOn(key)
                if (price == null) l else l.copy(price = price)
            }
            s.copy(channel = channel, payment = ONLINE, listing = listing?.id, listingName = listing?.name, lines = lines)
        }
        // The listing and the lines are content: stamp it too, so the change wins a merge there as well.
        edit(c, uid, "content", null) { it }
    }

    /** Dine-in rung up as takeaway, or the other way round: the packing in the BOM follows. */
    fun setOrderType(c: Context, uid: String, type: String) = edit(c, uid, "content", null) { it.copy(orderType = type) }

    /** Takes the service charge off a table bill (the guest's choice), or puts it back, before it is settled. */
    fun setServiceCharge(c: Context, uid: String, pct: Double) = edit(c, uid, "content", null) { it.copy(serviceChargePct = pct) }

    /** One edit: [group]'s time moves to now, and so does content's when an approval is added to the bill. */
    private fun edit(c: Context, uid: String, group: String, approval: Manager.Approval?, change: (Sale) -> Sale) {
        Store.tx(c) {
            val s = Store.bill(c, uid) ?: return@tx
            val now = editTime(c, s)
            var times = stamp(s, group, now)
            var next = change(s)
            if (approval != null) {
                next = next.copy(approvals = s.approvals + ApprovalNote.from(approval.toJson(s.uid)))
                times = times + ("content" to now)
            }
            Store.saveBill(c, next.copy(updatedAt = now, fieldTimes = times))
        }
    }

    /**
     * When an edit happens: now, but always after the state it was made on.
     * Another phone's clock may be ahead of this one's, and an edit stamped
     * earlier than the bill it changed would lose every merge.
     */
    internal fun editTime(c: Context, s: Sale): Long = maxOf(Cloud.now(c), s.updatedAt + 1, (s.fieldTimes.values.maxOrNull() ?: 0) + 1)

    /** The bill's group times with [group] moved to [now]. */
    private fun stamp(s: Sale, group: String, now: Long): Map<String, Long> =
        s.fieldTimes.ifEmpty { Bills.allGroups(s.updatedAt) } + (group to now)

    /** "yyMMdd-A007": date, the phone's letter, the token. Unique across phones. */
    fun billId(time: Long, letter: String, token: Int): String =
        SimpleDateFormat("yyMMdd", Locale.US).format(Date(time)) + "-" + letter + token.toString().padStart(3, '0')

    /** Highest token one phone (this one when [phone] is empty) used on [day]; tokens only need to be unique per phone. */
    fun maxToken(c: Context, day: String, phone: String, letter: String): Int = Store.maxToken(c, day, phone, letter)

    /**
     * Merges bills from the IceCreamOS feed: other phones' bills, and this
     * phone's own if another phone edited them. Whichever state is newer wins,
     * so an edit made here and not yet sent is kept. Returns the uids whose
     * local state now equals the server's, which need no sending.
     */
    fun applyRemote(c: Context, remote: List<Sale>): Set<String> {
        if (remote.isEmpty()) return emptySet()
        return Store.tx(c) {
            val settled = HashSet<String>()
            for (r in remote) {
                val l = Store.bill(c, r.uid)
                when {
                    l == null || l.updatedAt < r.updatedAt -> {
                        // The feed knows nothing of cloud ids; keep any this phone has.
                        val merged = r.copy(
                            origin = r.origin.ifBlank { l?.origin?.ifBlank { null } ?: r.phone },
                            deviceId = l?.deviceId,
                            customerId = l?.customerId,
                            invoiceNo = l?.invoiceNo,
                            fieldTimes = Bills.allGroups(r.updatedAt),
                        )
                        Store.saveBill(c, merged, dirty = false, src = Src.FEED) // a bill already here keeps its own source
                        settled.add(r.uid)
                    }
                    l.updatedAt == r.updatedAt -> settled.add(r.uid)
                }
            }
            settled
        }
    }

    /**
     * Moves a bill to another day, keeping its clock time. It takes the next
     * token on that day, and a new id to match, since the id is date + token
     * and must not collide with a bill already there.
     */
    fun moveToDay(c: Context, uid: String, day: Long, approval: Manager.Approval? = null): Sale? = Store.tx(c) {
        val old = Store.bill(c, uid) ?: return@tx null
        val time = Calendar.getInstance().apply {
            val clock = Calendar.getInstance().apply { timeInMillis = old.time }
            timeInMillis = day
            set(Calendar.HOUR_OF_DAY, clock.get(Calendar.HOUR_OF_DAY))
            set(Calendar.MINUTE, clock.get(Calendar.MINUTE))
            set(Calendar.SECOND, clock.get(Calendar.SECOND))
        }.timeInMillis
        val key = SimpleDateFormat("yyyyMMdd", Locale.US).format(Date(time))
        if (key == old.day) return@tx old
        // Next token of the same phone on that day, keeping its letter.
        val token = maxToken(c, key, old.phone, old.letter) + 1
        val now = editTime(c, old)
        // Into another financial year: the invoice number restarts in that year's series.
        val invoice = old.invoiceNo?.let { no -> if (Protocol.parseInvoice(no)?.fy == Protocol.fyOf(key)) no else Cloud.nextInvoice(c, key) }
        val moved = old.copy(
            id = billId(time, old.letter, token),
            token = token,
            time = time,
            updatedAt = now,
            fieldTimes = stamp(old, "date", now) + (if (approval != null) mapOf("content" to now) else emptyMap()),
            invoiceNo = invoice,
            approvals = if (approval != null) old.approvals + ApprovalNote.from(approval.toJson(old.uid)) else old.approvals,
        )
        Store.saveBill(c, moved)
        moved
    }

    /** One row per item line, which is what a spreadsheet wants to pivot on. */
    fun toCsv(sales: List<Sale>): String {
        val date = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        val time = SimpleDateFormat("HH:mm", Locale.US)
        val sb = StringBuilder("date,time,token,bill_id,phone,customer,payment,status,void_reason,item,note,qty,rate,amount,bill_discount,discount_reason,bill_total,order_type,channel,channel_order_id,listing_name,packing,paid_cash,paid_upi,foc,foc_worth\n")
        for (s in sales) {
            val d = Date(s.time)
            for (l in s.lines) {
                sb.append(listOf(
                    date.format(d), time.format(d), s.label, s.id, s.phone.ifEmpty { "this phone" }, s.customer, s.payment,
                    if (s.voided) "VOID" else "OK", s.voidReason,
                    l.name, l.note, l.qty.toString(), money(l.price), money(l.amount),
                    money(s.discount), s.discountReason, money(s.total), s.type ?: "",
                    // Swiggy / Zomato orders: which platform and restaurant, its order number, the packing it paid on.
                    // Blank on counter bills, so a reader can tell platform orders by a channel being there.
                    channelName(s.channel), s.channelOrderId ?: "", s.listingName ?: "", if (s.packing > 0) money(s.packing) else "",
                    // What came in by cash and by UPI: all of a Cash or UPI bill, each part of a split one.
                    // A voided bill brought nothing in.
                    if (!s.voided && s.paidCash > 0) money(s.paidCash) else "", if (!s.voided && s.paidUpi > 0) money(s.paidUpi) else "",
                    // Given free: the offer or reason, and what it would have cost.
                    l.foc ?: "", if (l.foc != null) money((l.mrp ?: 0.0) * l.qty) else "",
                ).joinToString(",") { csvCell(it) }).append('\n')
            }
        }
        return sb.toString()
    }

    /** "Swiggy", "Zomato", "Other online"; blank for the counter. Plain English, as a spreadsheet shows it. */
    fun channelName(ch: String?): String = when (ch) {
        null, "" -> ""
        Channels.SWIGGY -> "Swiggy"
        Channels.ZOMATO -> "Zomato"
        else -> "Other online"
    }

    fun money(n: Double): String = String.format(Locale.US, "%.2f", n)

    internal fun csvCell(s: String): String =
        if (s.any { it == ',' || it == '"' || it == '\n' }) "\"" + s.replace("\"", "\"\"") + "\"" else s
}

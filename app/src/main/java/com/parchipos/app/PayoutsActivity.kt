package com.parchipos.app

import android.app.Activity
import android.app.AlertDialog
import android.app.DatePickerDialog
import android.content.Intent
import android.graphics.Typeface
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * Swiggy / Zomato payout reconciliation (Settings → Swiggy & Zomato payouts).
 *
 * Pick a platform; its terms are shown and can be edited; below, its payout
 * weeks, newest first, each with the expected payout, when it is due, and
 * what was received against it. A week opens to its breakdown, the order
 * list (to tick off against the platform's statement), a CSV, and the place
 * to record the money that arrived.
 */
class PayoutsActivity : Activity() {

    private lateinit var root: LinearLayout
    /** The platform, or the one restaurant listing on it, being looked at. */
    private var account = Payouts.Account(Channels.SWIGGY)
    private val channel: String get() = account.channel

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val pad = resources.getDimensionPixelSize(R.dimen.side_padding)
        root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(pad, dp(16), pad, dp(16)) }
        setContentView(ScrollView(this).apply { setBackgroundColor(getColor(R.color.bg)); isFillViewport = true; addView(root) })
        account = Payouts.accounts(this, platforms()).first()
        render()
    }

    /** "Swiggy · Chaska Club", or just "Zomato". */
    private fun label(a: Payouts.Account): String = Channels.label(this, a.channel) + (a.listing?.let { " · " + it.name } ?: "")

    override fun onResume() {
        super.onResume()
        render()
    }

    /** The outlet's platforms; both when none is turned on yet, so terms can be set up first. */
    private fun platforms(): List<String> =
        Channels.available(this).filter { it != Channels.OTHER }.ifEmpty { listOf(Channels.SWIGGY, Channels.ZOMATO) }

    private fun render() {
        root.removeAllViews()
        root.addView(TextView(this, null, 0, R.style.PageTitle).apply { text = getString(R.string.title_payouts) })

        // One chip per account: each restaurant listing, or the platform when it has none.
        val accounts = Payouts.accounts(this, platforms())
        if (accounts.none { it.key == account.key }) account = accounts.first()
        val chips = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        accounts.forEachIndexed { i, a ->
            val on = a.key == account.key
            chips.addView(TextView(this).apply {
                text = (if (on) "✓ " else "") + (a.listing?.let { it.name + "\n" + Channels.label(this@PayoutsActivity, a.channel) } ?: Channels.label(this@PayoutsActivity, a.channel))
                Type.scaled(this, if (accounts.any { it.listing != null }) 13f else 15f)
                gravity = Gravity.CENTER; maxLines = 2
                setTextColor(getColor(if (on) R.color.on_accent else R.color.ink))
                setBackgroundResource(if (on) R.drawable.chip_selected else R.drawable.chip)
                setOnClickListener { account = a; render() }
            }, LinearLayout.LayoutParams(0, dp(52), 1f).apply { if (i > 0) marginStart = dp(8) })
        }
        root.addView(chips)

        val terms = Payouts.terms(this, account)
        val weeks = Payouts.weeks(this, account)

        // The platform's restaurants: one kitchen can be listed as several (Swiggy: waffles and shakes, snacks).
        card(getString(R.string.section_listings, Channels.label(this, channel))).apply {
            val listings = Payouts.listings(this@PayoutsActivity, channel)
            addView(text(if (listings.isEmpty()) getString(R.string.listings_none, Channels.label(this@PayoutsActivity, channel))
                else listings.joinToString("\n") { it.name }, 14f, if (listings.isEmpty()) R.color.ink_faint else R.color.ink))
            addView(button(getString(R.string.btn_manage_listings)) { manageListings() })
        }

        // Terms.
        card(getString(R.string.section_payout_terms_of, label(account))).apply {
            addView(text(termsLine(terms), 14f, R.color.ink_soft))
            // Grow Maxx (ads): one tap on or off; every week's expected payout follows.
            if (terms.adsPct > 0) addView(button(getString(if (terms.adsOn) R.string.ads_switch_on else R.string.ads_switch_off, pct(terms.adsPct))) {
                Payouts.setTerms(this@PayoutsActivity, account, terms.copy(adsOn = !terms.adsOn))
                render()
            })
            addView(button(getString(R.string.btn_edit_terms)) { editTerms() })
        }

        // Packing: the same rules on every platform; the till adds them up for each order.
        card(getString(R.string.section_packing)).apply {
            val rules = Payouts.packingRules(this@PayoutsActivity)
            if (rules.isEmpty()) addView(text(getString(R.string.packing_none), 14f, R.color.ink_faint))
            rules.forEachIndexed { i, r ->
                addView(LinearLayout(this@PayoutsActivity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    minimumHeight = dp(48)
                    setBackgroundResource(R.drawable.row_bg)
                    setOnClickListener { editPackingRule(i) }
                    addView(text(r.category.ifBlank { getString(R.string.packing_every_item) }, 15f, R.color.ink, bold = true), LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                    addView(text(getString(if (r.perItem) R.string.packing_per_item else R.string.packing_per_order, MainActivity.rs(r.amount)), 15f, R.color.ink))
                })
            }
            addView(button(getString(R.string.btn_add_packing)) { editPackingRule(null) })
        }

        // Where things stand.
        val today = System.currentTimeMillis()
        val due = weeks.filter { it.received == null && it.due <= today && it.expected.payout > 0 }
        val received = weeks.filter { it.received != null }
        card(getString(R.string.section_payout_status)).apply {
            addView(text(MainActivity.rs(due.sumOf { it.expected.payout }), 30f, R.color.ink, bold = true))
            addView(text(resources.getQuantityString(R.plurals.weeks_awaiting, due.size, due.size), 14f, R.color.ink_soft))
            if (received.isNotEmpty()) {
                val diff = Payouts.r2(received.sumOf { it.difference ?: 0.0 })
                addView(text(getString(R.string.payout_total_difference, signed(diff)), 14f, diffColour(diff)))
            }
        }

        // Weeks.
        card(getString(R.string.section_payout_weeks)).apply {
            if (weeks.isEmpty()) addView(text(getString(R.string.no_platform_orders, label(account)), 14f, R.color.ink_faint))
            weeks.forEach { w -> addView(weekRow(w, today)) }
        }
    }

    private fun termsLine(t: Payouts.Terms): String = listOfNotNull(
        getString(R.string.terms_commission, pct(t.commissionPct), pct(t.gstOnFeesPct)) + if (!t.commissionOnPacking) " " + getString(R.string.terms_not_on_packing) else "",
        if (t.feePct > 0 || t.feePerOrder > 0) getString(R.string.terms_fees, pct(t.feePct), MainActivity.rs(t.feePerOrder)) else null,
        if (t.tdsPct > 0) getString(R.string.terms_tds, pct(t.tdsPct)) else null,
        if (t.platformGstPct > 0) getString(R.string.terms_food_gst, pct(t.platformGstPct)) else null,
        if (t.feesOnGstPct > 0) getString(R.string.terms_fees_on_gst, pct(t.feesOnGstPct)) else null,
        if (t.adsPct > 0) getString(if (t.adsOn) R.string.terms_ads_on else R.string.terms_ads_off, pct(t.adsPct),
            if (t.adsFrom.length == 8) "${t.adsFrom.takeLast(2)}/${t.adsFrom.substring(4, 6)}/${t.adsFrom.take(4)}" else "-") else null,
        getString(R.string.terms_discount_share, pct(t.restaurantDiscountSharePct)),
        getString(R.string.terms_cycle, dayName(t.weekStart), t.payoutAfterDays),
    ).joinToString("\n")

    private fun weekRow(w: Payouts.Week, today: Long): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(56)
            setPadding(0, dp(6), 0, dp(6))
            setBackgroundResource(R.drawable.row_bg)
            setOnClickListener { weekDetail(w) }
        }
        val left = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        left.addView(text(range(w), 15f, R.color.ink, bold = true))
        val live = w.orders.count { !it.voided }
        left.addView(text(listOf(resources.getQuantityString(R.plurals.n_orders, live, live),
            getString(R.string.payout_expected, MainActivity.rs(w.expected.payout)),
            getString(R.string.payout_due_on, short(w.due))).joinToString("  ·  "), 13f, R.color.ink_soft))
        row.addView(left, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        val r = w.received
        val (status, colour) = when {
            r != null -> getString(R.string.payout_received_short, MainActivity.rs(r.amount)) + "\n" + signed(w.difference ?: 0.0) to diffColour(w.difference ?: 0.0)
            w.due <= today -> getString(R.string.payout_status_due) to R.color.warn
            else -> getString(R.string.payout_status_not_due) to R.color.ink_faint
        }
        row.addView(text(status, 14f, colour, bold = true).apply { gravity = Gravity.END }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginStart = dp(8) })
        return row
    }

    private fun weekDetail(w: Payouts.Week) {
        val e = w.expected
        val lines = buildString {
            append(getString(R.string.payout_line_food, MainActivity.rs(e.food))).append('\n')
            append(getString(R.string.payout_line_packing, MainActivity.rs(e.packing))).append('\n')
            append(getString(R.string.payout_line_discount, MainActivity.rs(e.discount))).append('\n')
            append(getString(R.string.payout_line_gross, MainActivity.rs(e.gross))).append("\n\n")
            append(getString(R.string.payout_line_commission, MainActivity.rs(e.commission))).append('\n')
            if (e.fees > 0) append(getString(R.string.payout_line_fees, MainActivity.rs(e.fees))).append('\n')
            append(getString(R.string.payout_line_gst, MainActivity.rs(e.gst))).append('\n')
            if (e.tds > 0) append(getString(R.string.payout_line_tds, MainActivity.rs(e.tds))).append('\n')
            if (e.foodGst > 0) append(getString(R.string.payout_line_food_gst, MainActivity.rs(e.foodGst))).append('\n')
            if (e.ads > 0) append(getString(R.string.payout_line_ads, MainActivity.rs(e.ads))).append('\n')
            append('\n').append(getString(R.string.payout_line_expected, MainActivity.rs(e.payout)))
            // The same week with and without the ads, to see what Grow Maxx costs.
            if (w.terms.adsPct > 0) {
                val other = Payouts.forOrders(w.orders, w.terms, ads = e.ads <= 0)
                append('\n').append(getString(if (e.ads > 0) R.string.payout_without_ads else R.string.payout_with_ads, MainActivity.rs(other.payout)))
            }
            append('\n').append(getString(R.string.payout_due_on, short(w.due)))
            w.received?.let { r ->
                if (r.adjustment != 0.0) append("\n\n").append(getString(R.string.payout_line_adjustment, signed(r.adjustment)))
                append("\n\n").append(getString(R.string.payout_line_received, MainActivity.rs(r.amount), short(r.on)))
                if (r.ref.isNotBlank()) append(" · ").append(r.ref)
                append('\n').append(getString(R.string.payout_line_difference, signed(w.difference ?: 0.0)))
                if (r.note.isNotBlank()) append('\n').append(r.note)
            }
        }
        val voided = w.orders.count { it.voided }
        val title = label(w.account) + "  ·  " + range(w)
        val items = arrayOf(
            getString(if (w.received == null) R.string.btn_record_payout else R.string.btn_edit_payout),
            getString(R.string.btn_payout_orders, w.orders.size - voided),
            getString(R.string.btn_share_payout_csv),
        ) + (if (w.received != null) arrayOf(getString(R.string.btn_clear_payout)) else emptyArray())
        val header = text(title + "\n\n" + lines, 15f, R.color.ink).apply { maxLines = Int.MAX_VALUE; setPadding(dp(24), dp(20), dp(24), dp(8)) }
        AlertDialog.Builder(this)
            .setCustomTitle(header)
            .setItems(items) { _, which ->
                when (which) {
                    0 -> recordPayout(w)
                    1 -> orders(w)
                    2 -> share(w)
                    3 -> { Payouts.clearReceived(this, w); render() }
                }
            }
            .show()
    }

    /** Every order of the week with its expected payout, to tick off against the platform's statement. */
    private fun orders(w: Payouts.Week) {
        val fmt = SimpleDateFormat("EEE d MMM, HH:mm", Locale.getDefault())
        val text = w.orders.joinToString("\n\n") { s ->
            val b = Payouts.forOrder(s, w.terms)
            fmt.format(Date(s.time)) + "  ·  #" + (s.channelOrderId ?: s.label) + (if (s.voided) "  ·  VOID" else "") + "\n" +
                getString(R.string.payout_order_line, MainActivity.rs(b.food), MainActivity.rs(b.packing), MainActivity.rs(b.discount), MainActivity.rs(b.deductions), MainActivity.rs(b.payout))
        }
        AlertDialog.Builder(this)
            .setTitle(range(w))
            .setMessage(text.ifEmpty { getString(R.string.no_platform_orders, label(w.account)) })
            .setPositiveButton(android.R.string.ok, null)
            .show()
    }

    private fun share(w: Payouts.Week) {
        val send = Intent(Intent.ACTION_SEND).setType("text/plain")
            .putExtra(Intent.EXTRA_SUBJECT, "${label(w.account)} payout ${range(w)}")
            .putExtra(Intent.EXTRA_TEXT, Payouts.csv(w))
        startActivity(Intent.createChooser(send, getString(R.string.btn_share_payout_csv)))
    }

    private fun recordPayout(w: Payouts.Week) {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(24), dp(8), dp(24), 0) }
        box.addView(text(getString(R.string.payout_expected, MainActivity.rs(w.expected.payout)), 14f, R.color.ink_soft))
        val amount = field(getString(R.string.label_amount_received), number = true).also { box.addView(it) }
        w.received?.let { amount.setText(Sales.money(it.amount).removeSuffix(".00")) }
        // Penalties, refunds or a deduction carried over, as the statement lists them: minus takes off.
        box.addView(TextView(this, null, 0, R.style.FieldLabel).apply { text = getString(R.string.label_adjustment) })
        val adjustment = field("0", number = false).apply {
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL or InputType.TYPE_NUMBER_FLAG_SIGNED
            w.received?.adjustment?.takeIf { it != 0.0 }?.let { setText(plain(it)) }
            box.addView(this)
        }
        var on = w.received?.on ?: System.currentTimeMillis()
        val date = button(getString(R.string.payout_received_on, short(on))) {}
        date.setOnClickListener {
            val c = Calendar.getInstance().apply { timeInMillis = on }
            DatePickerDialog(this, { _, y, m, d ->
                on = Calendar.getInstance().apply { clear(); set(y, m, d) }.timeInMillis
                date.text = getString(R.string.payout_received_on, short(on))
            }, c.get(Calendar.YEAR), c.get(Calendar.MONTH), c.get(Calendar.DAY_OF_MONTH)).show()
        }
        box.addView(date)
        val ref = field(getString(R.string.payout_ref_hint), number = false).also { box.addView(it) }
        w.received?.let { ref.setText(it.ref) }
        val note = field(getString(R.string.label_note_optional), number = false).also { box.addView(it) }
        w.received?.let { note.setText(it.note) }
        val d = AlertDialog.Builder(this)
            .setTitle(getString(R.string.title_record_payout, label(w.account), range(w)))
            .setView(ScrollView(this).apply { addView(box) })
            .setPositiveButton(R.string.btn_save, null)
            .setNegativeButton(android.R.string.cancel, null)
            .create()
        d.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
        d.show()
        amount.requestFocus()
        d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val a = amount.text.toString().trim().replace(",", "").toDoubleOrNull()
            if (a == null || a < 0) { amount.error = getString(R.string.err_amount); return@setOnClickListener }
            val adj = adjustment.text.toString().trim().replace(",", "").ifEmpty { "0" }.toDoubleOrNull()
            if (adj == null) { adjustment.error = getString(R.string.err_terms_value); return@setOnClickListener }
            Payouts.recordReceived(this, w, Payouts.r2(a), on, ref.text.toString(), note.text.toString(), Payouts.r2(adj))
            d.dismiss()
            val diff = Payouts.r2(a - w.expected.payout - adj)
            Toast.makeText(this, if (Math.abs(diff) < 0.01) getString(R.string.payout_matches) else getString(R.string.payout_mismatch, signed(diff)), Toast.LENGTH_LONG).show()
            render()
        }
    }

    private fun editTerms() {
        val t = Payouts.terms(this, account)
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(24), dp(8), dp(24), 0) }
        fun num(label: Int, v: Double): EditText {
            box.addView(TextView(this, null, 0, R.style.FieldLabel).apply { text = getString(label) })
            return field("", number = true).apply { setText(plain(v)); box.addView(this) }
        }
        val commission = num(R.string.terms_label_commission, t.commissionPct)
        val onPacking = CheckBox(this).apply { text = getString(R.string.terms_label_on_packing); isChecked = t.commissionOnPacking; setTextColor(getColor(R.color.ink)) }
        box.addView(onPacking)
        val gst = num(R.string.terms_label_gst, t.gstOnFeesPct)
        val feePct = num(R.string.terms_label_fee_pct, t.feePct)
        val feeFixed = num(R.string.terms_label_fee_fixed, t.feePerOrder)
        val tds = num(R.string.terms_label_tds, t.tdsPct)
        val foodGst = num(R.string.terms_label_food_gst, t.platformGstPct)
        // Zomato: GST added on top for the customer, and commission, fees and ads charged on that value.
        val feesOnGst = num(R.string.terms_label_fees_on_gst, t.feesOnGstPct)
        val share = num(R.string.terms_label_discount_share, t.restaurantDiscountSharePct)
        // Ads (Grow Maxx): a % of the same value, GST on fees on top, from a start day; switched on the main screen.
        val ads = num(R.string.terms_label_ads, t.adsPct)
        val adsOn = CheckBox(this).apply { text = getString(R.string.terms_label_ads_on); isChecked = t.adsOn; setTextColor(getColor(R.color.ink)) }
        box.addView(adsOn)
        box.addView(TextView(this, null, 0, R.style.FieldLabel).apply { text = getString(R.string.terms_label_ads_from) })
        val adsFrom = field("2026-11-24", number = false).apply {
            inputType = InputType.TYPE_CLASS_DATETIME or InputType.TYPE_DATETIME_VARIATION_DATE
            if (t.adsFrom.length == 8) setText("${t.adsFrom.take(4)}-${t.adsFrom.substring(4, 6)}-${t.adsFrom.takeLast(2)}")
            box.addView(this)
        }
        box.addView(TextView(this, null, 0, R.style.FieldLabel).apply { text = getString(R.string.terms_label_week_start) })
        val days = listOf(Calendar.MONDAY, Calendar.TUESDAY, Calendar.WEDNESDAY, Calendar.THURSDAY, Calendar.FRIDAY, Calendar.SATURDAY, Calendar.SUNDAY)
        var weekStart = t.weekStart
        val dayBtn = button(dayName(weekStart)) {}
        dayBtn.setOnClickListener {
            AlertDialog.Builder(this).setItems(days.map(::dayName).toTypedArray()) { _, i -> weekStart = days[i]; dayBtn.text = dayName(weekStart) }.show()
        }
        box.addView(dayBtn)
        val after = num(R.string.terms_label_after_days, t.payoutAfterDays.toDouble())
        box.addView(text(getString(R.string.terms_help), 12f, R.color.ink_faint).apply { maxLines = Int.MAX_VALUE; setPadding(0, dp(8), 0, 0) })

        val d = AlertDialog.Builder(this)
            .setTitle(getString(R.string.title_terms, label(account)))
            .setView(ScrollView(this).apply { addView(box) })
            .setPositiveButton(R.string.btn_save, null)
            .setNegativeButton(android.R.string.cancel, null)
            .create()
        d.show()
        d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            fun read(e: EditText, max: Double): Double? = e.text.toString().trim().ifEmpty { "0" }.toDoubleOrNull()?.takeIf { it in 0.0..max }
                .also { if (it == null) e.error = getString(R.string.err_terms_value) }
            val values = listOf(read(commission, 100.0), read(gst, 100.0), read(feePct, 100.0), read(feeFixed, 100000.0),
                read(tds, 100.0), read(share, 100.0), read(after, 60.0), read(foodGst, 100.0), read(feesOnGst, 100.0), read(ads, 100.0))
            if (values.any { it == null }) return@setOnClickListener
            val v = values.map { it!! }
            // A start day as YYYY-MM-DD (or blank: from the start).
            val from = adsFrom.text.toString().trim().filter { it.isDigit() }
            if (from.isNotEmpty() && (from.length != 8 || from.substring(4, 6).toInt() !in 1..12 || from.takeLast(2).toInt() !in 1..31)) {
                adsFrom.error = getString(R.string.err_ads_from); return@setOnClickListener
            }
            Payouts.setTerms(this, account, Payouts.Terms(
                commissionPct = v[0], commissionOnPacking = onPacking.isChecked, gstOnFeesPct = v[1], feePct = v[2], feePerOrder = v[3],
                tdsPct = v[4], restaurantDiscountSharePct = v[5], weekStart = weekStart, payoutAfterDays = v[6].toInt(),
                platformGstPct = v[7], feesOnGstPct = v[8], adsPct = v[9], adsOn = adsOn.isChecked, adsFrom = from,
            ))
            d.dismiss()
            render()
        }
    }

    /**
     * The restaurants the outlet is listed as on this platform. With two or
     * more, the till asks which one each order came to, and each has its own
     * terms and payout weeks here.
     */
    private fun manageListings() {
        val list = Payouts.listings(this, channel)
        val items = list.map { it.name }.toTypedArray() + getString(R.string.btn_add_listing)
        AlertDialog.Builder(this)
            .setTitle(getString(R.string.section_listings, Channels.label(this, channel)))
            .setItems(items) { _, i -> if (i < list.size) editListing(list[i]) else editListing(null) }
            .setNegativeButton(R.string.btn_close, null)
            .show()
    }

    private fun editListing(old: Payouts.Listing?) {
        val list = Payouts.listings(this, channel).toMutableList()
        val name = field(getString(R.string.listing_name_hint), number = false).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS
            setText(old?.name ?: "")
        }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(24), dp(8), dp(24), 0)
            addView(name)
            if (old == null && list.isEmpty()) addView(text(getString(R.string.listing_first_hint), 13f, R.color.ink_faint).apply { maxLines = Int.MAX_VALUE })
        }
        val b = AlertDialog.Builder(this)
            .setTitle(if (old == null) R.string.btn_add_listing else R.string.title_edit_listing)
            .setView(box)
            .setPositiveButton(R.string.btn_save, null)
            .setNegativeButton(android.R.string.cancel, null)
        if (old != null) b.setNeutralButton(R.string.btn_delete) { _, _ ->
            // Its orders stay; they count towards the first listing left (or the platform).
            Payouts.setListings(this, channel, list.filterNot { it.id == old.id })
            render()
        }
        val d = b.create()
        d.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
        d.show()
        name.requestFocus()
        d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val n = name.text.toString().trim().take(40)
            if (n.isEmpty()) { name.error = getString(R.string.err_name); return@setOnClickListener }
            if (old != null) list[list.indexOfFirst { it.id == old.id }] = old.copy(name = n)
            else list.add(Payouts.Listing("l" + java.util.UUID.randomUUID().toString().replace("-", "").take(10), n))
            Payouts.setListings(this, channel, list)
            d.dismiss()
            render()
        }
    }

    /** Adds a packing rule ([index] null) or changes / removes one. */
    private fun editPackingRule(index: Int?) {
        val rules = Payouts.packingRules(this).toMutableList()
        val old = index?.let { rules[it] }
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(24), dp(8), dp(24), 0) }
        box.addView(TextView(this, null, 0, R.style.FieldLabel).apply { text = getString(R.string.packing_label_category) })
        val category = android.widget.AutoCompleteTextView(this).apply {
            hint = getString(R.string.packing_every_item)
            setSingleLine(true)
            threshold = 0
            setAdapter(android.widget.ArrayAdapter(this@PayoutsActivity, android.R.layout.simple_dropdown_item_1line, Menu.categories(this@PayoutsActivity)))
            setOnClickListener { showDropDown() }
            setText(old?.category ?: "")
        }
        box.addView(category)
        box.addView(TextView(this, null, 0, R.style.FieldLabel).apply { text = getString(R.string.packing_label_amount) })
        val amount = field("", number = true).apply { old?.let { setText(plain(it.amount)) }; box.addView(this) }
        val group = android.widget.RadioGroup(this).apply { orientation = android.widget.RadioGroup.VERTICAL }
        val perOrder = android.widget.RadioButton(this).apply { id = View.generateViewId(); text = getString(R.string.packing_choice_order); setTextColor(getColor(R.color.ink)) }
        val perItem = android.widget.RadioButton(this).apply { id = View.generateViewId(); text = getString(R.string.packing_choice_item); setTextColor(getColor(R.color.ink)) }
        group.addView(perOrder); group.addView(perItem)
        group.check(if (old?.perItem == true) perItem.id else perOrder.id)
        box.addView(group)
        val b = AlertDialog.Builder(this)
            .setTitle(if (old == null) R.string.btn_add_packing else R.string.title_edit_packing)
            .setView(ScrollView(this).apply { addView(box) })
            .setPositiveButton(R.string.btn_save, null)
            .setNegativeButton(android.R.string.cancel, null)
        if (index != null) b.setNeutralButton(R.string.btn_delete) { _, _ -> rules.removeAt(index); Payouts.setPackingRules(this, rules); render() }
        val d = b.create()
        d.show()
        d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val a = amount.text.toString().trim().toDoubleOrNull()
            if (a == null || a <= 0) { amount.error = getString(R.string.err_terms_value); return@setOnClickListener }
            val rule = Payouts.PackingRule(category.text.toString().trim(), Payouts.r2(a), group.checkedRadioButtonId == perItem.id)
            if (index != null) rules[index] = rule else rules.add(rule)
            Payouts.setPackingRules(this, rules)
            d.dismiss()
            render()
        }
    }

    // ── helpers ──────────────────────────────────────────────────────

    private fun card(label: String): LinearLayout {
        val c = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundResource(R.drawable.card); setPadding(dp(18), dp(18), dp(18), dp(18)) }
        c.addView(TextView(this, null, 0, R.style.SectionLabel).apply { text = label })
        root.addView(c, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(12) })
        return c
    }

    private fun text(s: String, size: Float, colour: Int, bold: Boolean = false) = TextView(this).apply {
        text = s; Type.scaled(this, size); setTextColor(getColor(colour))
        if (bold) setTypeface(typeface, Typeface.BOLD)
    }

    private fun button(label: String, onClick: () -> Unit) = Button(this).apply {
        text = label; isAllCaps = false; Type.size(this, Type.Role.TITLE)
        setTextColor(getColor(R.color.ink))
        setBackgroundResource(R.drawable.btn_secondary)
        setOnClickListener { onClick() }
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(48)).apply { topMargin = dp(10) }
    }

    private fun field(hint: String, number: Boolean) = EditText(this).apply {
        this.hint = hint
        setSingleLine(true)
        inputType = if (number) InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL else InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
    }

    private fun range(w: Payouts.Week) = short(w.start) + " – " + short(w.end)
    private fun short(t: Long) = SimpleDateFormat("EEE d MMM", Locale.getDefault()).format(Date(t))
    private fun dayName(d: Int) = Calendar.getInstance().apply { set(Calendar.DAY_OF_WEEK, d) }.getDisplayName(Calendar.DAY_OF_WEEK, Calendar.LONG, Locale.getDefault()) ?: ""
    private fun pct(n: Double) = plain(n) + "%"
    private fun plain(n: Double) = if (n == Math.floor(n)) n.toLong().toString() else String.format(Locale.US, "%.2f", n).trimEnd('0').trimEnd('.')
    private fun signed(n: Double) = when {
        Math.abs(n) < 0.01 -> getString(R.string.payout_exact)
        n > 0 -> "+" + MainActivity.rs(n)
        else -> "−" + MainActivity.rs(-n)
    }
    private fun diffColour(n: Double) = if (Math.abs(n) < 0.01) R.color.accent else if (n < 0) R.color.danger else R.color.warn
    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
}

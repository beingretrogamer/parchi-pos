package com.parchipos.app

import android.app.Activity
import android.app.AlertDialog
import android.app.DatePickerDialog
import android.content.Intent
import android.graphics.Paint
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.text.InputType
import android.widget.AutoCompleteTextView
import android.widget.Button
import android.widget.EditText
import android.widget.ScrollView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.concurrent.thread

/**
 * One day's takings, the bills behind them, and the way out to a spreadsheet.
 *
 * Voided bills stay listed (struck through) rather than disappearing, so the
 * count of tokens handed out still adds up at closing.
 */
class SalesActivity : ParchiActivity() {

    private lateinit var dayLabel: TextView
    private lateinit var dayTotal: TextView
    private lateinit var dayCount: TextView
    private lateinit var daySummary: LinearLayout
    private lateinit var dayItems: LinearLayout
    private lateinit var payTiles: LinearLayout
    private lateinit var expenseList: LinearLayout
    private lateinit var expensesTotal: TextView
    private lateinit var noBills: TextView
    private lateinit var billList: LinearLayout

    private val day: Calendar = Calendar.getInstance()
    private var sales: List<Sale> = emptyList()
    /** Held across the document picker, which is a round trip through another app. */
    private var pendingCsv: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_sales)

        dayLabel = findViewById(R.id.dayLabel)
        dayTotal = findViewById(R.id.dayTotal)
        dayCount = findViewById(R.id.dayCount)
        daySummary = findViewById(R.id.daySummary)
        dayItems = findViewById(R.id.dayItems)
        payTiles = findViewById(R.id.payTiles)
        expenseList = findViewById(R.id.expenseList)
        expensesTotal = findViewById(R.id.expensesTotal)
        findViewById<Button>(R.id.btnAddExpense).setOnClickListener { addExpense() }
        findViewById<Button>(R.id.btnAddWastage).setOnClickListener { addWastage() }
        noBills = findViewById(R.id.noBills)
        billList = findViewById(R.id.billList)

        findViewById<Button>(R.id.btnPrevDay).setOnClickListener { day.add(Calendar.DAY_OF_MONTH, -1); load() }
        findViewById<Button>(R.id.btnNextDay).setOnClickListener {
            if (!isToday()) { day.add(Calendar.DAY_OF_MONTH, 1); load() }
        }
        findViewById<Button>(R.id.btnShare).setOnClickListener { shareSummary() }
        // Back to the till, which bills the day shown here until told otherwise.
        findViewById<Button>(R.id.btnAddMissed).setOnClickListener {
            startActivity(Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra(MainActivity.EXTRA_BILL_DAY, day.timeInMillis))
            finish()
        }
        findViewById<Button>(R.id.btnExportDay).setOnClickListener {
            export(Sales.toCsv(sales), "sales-${fileDay()}.csv")
        }
        findViewById<Button>(R.id.btnExportAll).setOnClickListener {
            export(Sales.toCsv(Sales.all(this)), "sales-all-${SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())}.csv")
        }
        // Every wastage entry, voided ones marked, for the dashboard to cost: wastage-<date>.csv.
        findViewById<Button>(R.id.btnExportWastage).setOnClickListener {
            val all = Wastage.all(this)
            if (all.isEmpty()) toast(getString(R.string.wastage_export_none))
            else export(Wastage.toCsv(all), "wastage-${SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())}.csv")
        }
    }

    /** What [load] last showed; a sync that brought nothing new leaves the screen alone. */
    private var shownVersion = ""
    /** Other devices' bills, payments and expenses show as they arrive, not only on opening Sales. */
    private val refresh: () -> Unit = { if (!isFinishing && Store.version(this) != shownVersion) load(kick = false) }

    override fun onResume() {
        super.onResume()
        SyncEngine.listen(refresh)
        load()
    }

    override fun onPause() {
        super.onPause()
        SyncEngine.unlisten(refresh)
    }

    /** uids of bills IceCreamOS has not got in their current state; empty when sync is off. */
    private var unsynced: Set<String> = emptySet()

    private fun load(kick: Boolean = true) {
        val shownDay = SimpleDateFormat("yyyyMMdd", Locale.US).format(day.time)
        // A day older than this phone's first download: fetch it, then show it.
        if (SyncEngine.needsFetch(this, shownDay)) {
            toast(getString(R.string.loading_day))
            thread { if (SyncEngine.loadDay(this, shownDay)) runOnUiThread { if (!isFinishing) load(kick = false) } }
        }
        shownVersion = Store.version(this)
        sales = Sales.forDay(this, shownDay).sortedByDescending { it.time }
        // load() follows every edit here, so this is also what sends one; when
        // the sync finishes, other phones' bills and edits are shown too.
        if (Sync.configured(this)) {
            unsynced = Sync.pending(this).map { it.uid }.toSet()
            if (kick) Sync.kick(this) { runOnUiThread { if (!isFinishing) load(kick = false) } }
        }
        dayLabel.text = if (isToday()) getString(R.string.today) else SimpleDateFormat("EEE, d MMM yyyy", Locale.getDefault()).format(day.time)

        val live = sales.filterNot { it.voided }
        // The till rules may keep the day's totals for managers; the bills themselves always show.
        val hideTotals = Rules.needsPin(this, Rules.STAFF_SEES_TOTALS) && Manager.current(this) == null
        dayTotal.setOnClickListener(if (hideTotals) View.OnClickListener { Manager.unlock(this) { load(kick = false) } } else null)
        dayTotal.isClickable = hideTotals
        Type.style(dayTotal, if (hideTotals) Type.Role.TITLE else Type.Role.FIGURE)
        dayTotal.typeface = if (hideTotals) Fonts.sans(this) else Fonts.display(this)
        dayCount.visibility = if (hideTotals) View.GONE else View.VISIBLE
        daySummary.visibility = if (hideTotals) View.GONE else View.VISIBLE
        payTiles.visibility = if (hideTotals || live.isEmpty()) View.GONE else View.VISIBLE
        findViewById<Button>(R.id.btnShare).visibility = if (hideTotals) View.GONE else View.VISIBLE
        dayTotal.text = if (hideTotals) getString(R.string.totals_hidden) else MainActivity.rs(live.sumOf { it.total })
        if (!hideTotals) Type.fit(dayTotal, cardWidth())
        // A split bill's parts go to their own tiles: its cash into the drawer, its UPI to UPI.
        val cash = live.sumOf { it.paidCash }
        val upi = live.sumOf { it.paidUpi }
        val credit = live.filter { it.onCredit }.sumOf { it.total }
        // Swiggy and Zomato orders: sales, but the platform has the money.
        val online = live.filter { it.online }
        val discount = live.sumOf { it.discount }
        val voided = sales.size - live.size
        // Dues collected today are money in the drawer, though not today's sales.
        val dayKey = SimpleDateFormat("yyyyMMdd", Locale.US).format(day.time)
        val collected = Ledger.receipts(this).filter { !it.voided && SimpleDateFormat("yyyyMMdd", Locale.US).format(Date(it.time)) == dayKey }
        // Every phone's bills arrive through IceCreamOS; say how much was this one's.
        val others = live.filterNot { it.mine }
        val unsettled = live.filter { it.unsettled }
        // Expenses (plan §16): cash ones come out of the drawer.
        val expenses = Expenses.forDay(this, dayKey)
        val spent = Expenses.totals(expenses)
        val cashInHand = cash + collected.filter { it.mode == "CASH" }.sumOf { it.amount } - spent.cash
        renderExpenses(expenses, spent)
        renderWastage(Wastage.forDay(this, dayKey))
        renderPayTiles(listOf(
            getString(R.string.pay_cash) to cash, getString(R.string.pay_upi) to upi,
        ) + (if (credit > 0) listOf(getString(R.string.pay_credit) to credit) else emptyList())
          + (if (online.isNotEmpty()) listOf(getString(R.string.pay_tile_online) to online.sumOf { it.total }) else emptyList())
          + (if (unsettled.isNotEmpty()) listOf(getString(R.string.pay_tile_unsettled) to unsettled.sumOf { it.total }) else emptyList()))
        dayCount.text = resources.getQuantityString(R.plurals.n_bills, live.size, live.size) + if (voided > 0) " · " + getString(R.string.day_voided, voided) else ""
        val rs: (Double) -> String = { MainActivity.rs(it) }
        renderSummary(listOf(
            // What the drawer should hold, and what the day made after spending.
            listOfNotNull(
                if (cash > 0 || collected.isNotEmpty() || spent.cash > 0) Row(getString(R.string.sum_cash_in_hand), rs(cashInHand), strong = true) else null,
                if (spent.count > 0) Row(getString(R.string.sum_spent), rs(spent.all)) else null,
                if (spent.count > 0) Row(getString(R.string.sum_after_expenses), rs(live.sumOf { it.total } - spent.all), strong = true) else null,
            ),
            Summary.byType(live).map { (t, n, amt) -> Row(getString(R.string.sum_type, OrderType.label(this, t), n), rs(amt)) },
            online.groupBy { it.channel }.map { (ch, l) -> Row(getString(R.string.sum_platform, Channels.label(this, ch)), rs(l.sumOf { it.total })) } +
                listOfNotNull(
                    live.sumOf { it.serviceCharge }.takeIf { it > 0 }?.let { Row(getString(R.string.sum_service_charge), rs(it)) },
                    discount.takeIf { it > 0 }?.let { Row(getString(R.string.sum_discounts), rs(it)) },
                    if (collected.isNotEmpty()) Row(getString(R.string.sum_collected), getString(R.string.sum_collected_value,
                        rs(collected.filter { it.mode == "CASH" }.sumOf { it.amount }), rs(collected.filter { it.mode == "UPI" }.sumOf { it.amount }))) else null,
                ),
            if (others.isNotEmpty()) listOf(
                Row(getString(R.string.sum_this_device), rs(live.filter { it.mine }.sumOf { it.total })),
                Row(getString(R.string.sum_other_devices), rs(others.sumOf { it.total })),
            ) else emptyList(),
        ))

        renderItems(live)
        dayItems.visibility = if (live.isEmpty() || hideTotals) View.GONE else View.VISIBLE

        noBills.visibility = if (sales.isEmpty()) View.VISIBLE else View.GONE
        findViewById<Button>(R.id.btnAddMissed).visibility = if (isToday()) View.GONE else View.VISIBLE
        billList.removeAllViews()
        // Tokens in a column as wide as the widest one today ("#B9" or "#D125"), so every row's text starts in line.
        val tokenWidth = Type.widest(this, sales.map { "#${it.label}" }, Type.Role.TITLE, bold = true, mono = true) + dp(12)
        // And the amounts in one right-hand column, as wide as the widest amount or pill.
        val endWidth = maxOf(Type.widest(this, sales.map { MainActivity.rs(it.total) }, Type.Role.AMOUNT, bold = true, figures = true),
            Type.widest(this, sales.map { payStyle(it).first }, Type.Role.PILL, bold = true) + dp(14)) + dp(2)
        sales.forEach { billList.addView(billRow(it, tokenWidth, endWidth)) }
    }

    /**
     * Two lines, whatever the width: the token; what was on it, then when,
     * how, which device and any discount; the amount over how it was paid.
     * Nothing wraps, so rows keep one height and amounts one column.
     */
    private fun billRow(s: Sale, tokenWidth: Int, endWidth: Int): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(56)
            setPadding(0, dp(9), 0, dp(9))
            setBackgroundResource(R.drawable.row_bg)
            setOnClickListener { billActions(s) }
        }
        val dim = if (s.voided) R.color.ink_faint else R.color.ink
        val token = Type.text(this, "#${s.label}", Type.Role.TITLE, dim, bold = true, mono = true)
        row.addView(token, LinearLayout.LayoutParams(tokenWidth, LinearLayout.LayoutParams.WRAP_CONTENT))

        // "2× Cheese Balls, KitKat Shake": which bill it is, at a glance (so no item count below). A table or a customer leads.
        val items = s.lines.joinToString(", ") { if (it.qty > 1) "${it.qty}× ${it.name}" else it.name }
        val what = (listOfNotNull(s.table, s.customer.takeIf { it.isNotBlank() }) + items).joinToString(" · ")
        val time = SimpleDateFormat("HH:mm", Locale.US).format(Date(s.time))
        val meta = android.text.SpannableStringBuilder()
        fun part(t: String, colour: Int? = null) {
            if (t.isBlank()) return
            if (meta.isNotEmpty()) meta.append(" · ")
            val at = meta.length
            meta.append(t)
            if (colour != null) meta.setSpan(android.text.style.ForegroundColorSpan(getColor(colour)), at, meta.length, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        if (s.voided) part(getString(R.string.voided_because, s.voidReason), R.color.danger)
        part(time)
        if (s.table == null && s.channel == null && s.type != null) part(OrderType.label(this, s.type))
        part(s.phone)
        if (s.discount > 0) part(getString(R.string.disc_short, MainActivity.rs(s.discount)))
        if (s.uid in unsynced) part(getString(R.string.not_synced), R.color.warn)
        val middle = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        middle.addView(Type.text(this, what, Type.Role.TITLE, dim).apply { if (s.voided) paintFlags = paintFlags or Paint.STRIKE_THRU_TEXT_FLAG })
        middle.addView(Type.text(this, meta, Type.Role.META, R.color.ink_faint), LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(2) })
        row.addView(middle, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

        val end = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.END }
        end.addView(Type.text(this, MainActivity.rs(s.total), Type.Role.AMOUNT, dim, bold = true, figures = true).apply {
            gravity = Gravity.END
            if (s.voided) paintFlags = paintFlags or Paint.STRIKE_THRU_TEXT_FLAG
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        end.addView(payPill(s).apply { if (s.voided) alpha = 0.5f }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(4) })
        row.addView(end, LinearLayout.LayoutParams(endWidth, LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginStart = dp(12) })
        return row
    }

    /** A label and its figure on the right; [strong] for the ones counted at closing. */
    private data class Row(val label: String, val value: String, val strong: Boolean = false)

    /**
     * The day's figures as label / amount rows, in groups split by a hairline.
     * On a wide screen the groups sit two abreast, so a label is never a long
     * way from its amount.
     */
    private fun renderSummary(groups: List<List<Row>>) {
        daySummary.removeAllViews()
        val perLine = if (resources.configuration.screenWidthDp >= 600) 2 else 1
        groups.filter { it.isNotEmpty() }.chunked(perLine).forEach { line ->
            daySummary.addView(View(this).apply { setBackgroundColor(getColor(R.color.line)) },
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1)).apply { topMargin = dp(12); bottomMargin = dp(8) })
            val across = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            line.forEachIndexed { i, rows ->
                val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
                rows.forEach { r ->
                    box.addView(LinearLayout(this).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        setPadding(0, dp(3), 0, dp(3))
                        addView(Type.text(this@SalesActivity, r.label, Type.Role.BODY, if (r.strong) R.color.ink else R.color.ink_soft, bold = r.strong, lines = 2),
                            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                        addView(Type.text(this@SalesActivity, r.value, Type.Role.BODY, R.color.ink, bold = r.strong, figures = true).apply { gravity = Gravity.END },
                            LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginStart = dp(12) })
                    })
                }
                across.addView(box, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { if (i > 0) marginStart = dp(32) })
            }
            if (line.size < perLine) across.addView(View(this), LinearLayout.LayoutParams(0, 0, 1f).apply { marginStart = dp(32) })
            daySummary.addView(across)
        }
    }

    /** The width inside a card on this screen, in px: the window less the page's and the card's padding. */
    private fun cardWidth(): Int = (resources.configuration.screenWidthDp * resources.displayMetrics.density).toInt() -
        2 * resources.getDimensionPixelSize(R.dimen.side_padding) - 2 * resources.getDimensionPixelSize(R.dimen.card_padding)

    private fun billActions(s: Sale) {
        val detail = s.lines.joinToString("\n") { "${it.qty} × ${it.name}   ${MainActivity.rs(it.amount)}" } +
            (if (s.discount > 0) "\n" + getString(R.string.discount_line, MainActivity.rs(s.discount), s.discountReason) else "") +
            (if (s.payment == SPLIT) "\n" + getString(R.string.split_paid_line, s.splitText(MainActivity::rs)) else "") +
            (if (s.voided) "\n\n" + getString(R.string.voided_because, s.voidReason) else "")
        // A table bill printed and not paid yet: settling it comes first.
        if (s.unsettled && !s.voided) {
            AlertDialog.Builder(this)
                .setTitle(getString(R.string.bill_title, s.label, MainActivity.rs(s.total)) + (s.table?.let { "  ·  $it" } ?: ""))
                .setItems(arrayOf(getString(R.string.settle_bill), getString(R.string.reprint_bill), getString(R.string.void_bill),
                    getString(R.string.change_order_type, OrderType.label(this, s.type)))) { _, which ->
                    when (which) {
                        0 -> TableUi.settle(this, s, s.table ?: s.label) { load() }
                        1 -> reprint(s, bill = true, parchi = false)
                        2 -> Manager.approve(this, Rules.VOID_BILL) { confirmVoid(s, it) }
                        3 -> changeOrderType(s)
                    }
                }
                .show()
            return
        }
        val labels = arrayOf(
            getString(R.string.reprint_both),
            getString(R.string.reprint_bill),
            getString(R.string.reprint_parchi),
            getString(if (s.voided) R.string.restore_bill else R.string.void_bill),
            getString(R.string.change_date),
            getString(R.string.change_payment_any),
        ) + (if (!s.voided) arrayOf(getString(R.string.change_order_type, OrderType.label(this, s.type))) else emptyArray()) +
            // A Swiggy / Zomato order on the wrong platform or restaurant.
            (if (s.online && !s.voided) arrayOf(getString(R.string.change_platform, platformLabel(s))) else emptyArray())
        // A custom title, because a stock one cuts off after two lines and the
        // point is to see what was on the bill before reprinting or voiding it.
        val header = text(getString(R.string.bill_title, s.label, MainActivity.rs(s.total)) +
            (if (s.mine) "" else "  ·  ${s.phone}") + "\n\n" + detail, 15f).apply {
            maxLines = Int.MAX_VALUE
            setPadding(dp(24), dp(20), dp(24), dp(8))
        }
        AlertDialog.Builder(this)
            .setCustomTitle(header)
            .setItems(labels) { _, which ->
                when (which) {
                    0 -> reprint(s, bill = true, parchi = true)
                    1 -> reprint(s, bill = true, parchi = false)
                    2 -> reprint(s, bill = false, parchi = true)
                    3 -> Manager.approve(this, Rules.VOID_BILL) { confirmVoid(s, it) }
                    4 -> Manager.approve(this, Rules.BACK_DATE) { changeDate(s, it) }
                    5 -> Manager.approve(this, Rules.CHANGE_PAYMENT) { changePayment(s, it) }
                    6 -> changeOrderType(s)
                    7 -> Manager.approve(this, Rules.CHANGE_PAYMENT) { changePlatform(s, it) }
                }
            }
            .show()
    }

    private fun changeOrderType(s: Sale) {
        // Any bill can be put right: a table that took its food away, a
        // counter bill rung as the wrong one, a platform order picked up.
        val types = if (s.online) listOf(OrderType.DELIVERY, OrderType.TAKEAWAY) else listOf(OrderType.DINE_IN, OrderType.TAKEAWAY)
        AlertDialog.Builder(this)
            .setTitle(getString(R.string.order_type_title, s.label))
            .setSingleChoiceItems(types.map { OrderType.label(this, it) }.toTypedArray(), types.indexOf(s.type)) { d, which ->
                d.dismiss()
                if (types[which] == s.type) return@setSingleChoiceItems
                Sales.setOrderType(this, s.uid, types[which])
                load()
                toast(getString(R.string.order_type_changed, s.label, OrderType.label(this, types[which])))
            }
            .show()
    }

    private fun reprint(s: Sale, bill: Boolean, parchi: Boolean) {
        // The parchi toggle in Settings governs new sales; an explicit
        // "reprint parchi" should print one even with it switched off.
        Printer.sale(this, s, bill, parchi) { failed ->
            toast(if (failed.isEmpty()) getString(R.string.reprint_ok, s.label)
                else getString(R.string.reprint_failed, failed.joinToString("; ") { "${it.printer}: ${it.reason}" }))
        }
    }

    /** For bills that landed on the wrong day. The bill follows to its new day's list. */
    private fun changeDate(s: Sale, approval: Manager.Approval?) {
        val c = Calendar.getInstance().apply { timeInMillis = s.time }
        DatePickerDialog(this, { _, y, m, d ->
            val day = Calendar.getInstance().apply { clear(); set(y, m, d) }
            val moved = Sales.moveToDay(this, s.uid, day.timeInMillis, approval) ?: return@DatePickerDialog
            if (moved.id == s.id) return@DatePickerDialog
            this.day.timeInMillis = day.timeInMillis
            load()
            toast(getString(R.string.date_changed, s.label, SimpleDateFormat("EEE d MMM", Locale.getDefault()).format(day.time), moved.label))
        }, c.get(Calendar.YEAR), c.get(Calendar.MONTH), c.get(Calendar.DAY_OF_MONTH)).apply {
            datePicker.maxDate = System.currentTimeMillis()
        }.show()
    }

    private fun confirmVoid(s: Sale, approval: Manager.Approval?) {
        if (s.voided) {
            Sales.setVoided(this, s.uid, false, approval = approval)
            load()
            return
        }
        // A void always needs a reason, kept on the bill, shown in Sales and exported.
        Dialogs.askReason(this, getString(R.string.void_confirm, s.label, MainActivity.rs(s.total)), getString(R.string.void_bill)) { reason ->
            Sales.setVoided(this, s.uid, true, reason, approval)
            load()
        }
    }

    /** "Swiggy · Chaska Club", or "Zomato". */
    private fun platformLabel(s: Sale) = Channels.label(this, s.channel) + (s.listingName?.let { " · $it" } ?: "")

    /** Moves a platform order to another platform or restaurant: the platform's prices follow. */
    private fun changePlatform(s: Sale, approval: Manager.Approval?) {
        val accounts = Payouts.accounts(this, Channels.available(this).filter { it != Channels.OTHER }.ifEmpty { listOf(Channels.SWIGGY, Channels.ZOMATO) })
            .filter { it.channel != s.channel || it.listing?.id != s.listing }
        if (accounts.isEmpty()) { toast(getString(R.string.no_other_platform)); return }
        val names = accounts.map { Channels.label(this, it.channel) + (it.listing?.let { l -> " · ${l.name}" } ?: "") }
        AlertDialog.Builder(this)
            .setTitle(getString(R.string.change_platform_title, s.label))
            .setItems(names.toTypedArray()) { _, which ->
                val to = accounts[which]
                Sales.setChannel(this, s.uid, to.channel, to.listing, approval)
                Sync.kick(this)
                load()
                val now = Store.bill(this, s.uid)
                toast(getString(R.string.platform_changed, s.label, names[which], MainActivity.rs(now?.total ?: s.total)))
            }
            .show()
    }

    /** Cash, UPI or credit. Moving to credit needs a customer name, since that is the account it goes on. */
    private fun changePayment(s: Sale, approval: Manager.Approval?) {
        // A split bill can be split again with other amounts, so Split stays on offer.
        val modes = listOf("CASH", "UPI", SPLIT, CREDIT).filter { it != s.payment || it == SPLIT }
        val names = modes.map {
            when (it) { "CASH" -> getString(R.string.pay_cash); "UPI" -> getString(R.string.pay_upi); SPLIT -> getString(R.string.pay_split_long); else -> getString(R.string.pay_credit) }
        }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle(getString(R.string.change_payment_title, s.label))
            .setItems(names) { _, which ->
                val to = modes[which]
                if (to == CREDIT && s.customer.isBlank()) {
                    toast(getString(R.string.err_credit_needs_name))
                    return@setItems
                }
                if (to == SPLIT) {
                    SplitPay.ask(this, s.total, s.split) { parts ->
                        Sales.setPayment(this, s.uid, SPLIT, approval, parts)
                        load()
                        toast(getString(R.string.payment_changed, s.label, s.copy(payment = SPLIT, split = parts).splitText(MainActivity::rs)))
                    }
                    return@setItems
                }
                Sales.setPayment(this, s.uid, to, approval)
                load()
                toast(getString(R.string.payment_changed, s.label, names[which]))
            }
            .show()
    }

    /** Plain text, so it pastes into WhatsApp for whoever wasn't at the counter. */
    private fun shareSummary() {
        val shopName = Prefs.shop(this).name.ifBlank { getString(R.string.app_name) }
        // Read again rather than trusting the list on screen, so a void made a
        // moment ago (here or synced from another phone) is always reflected.
        val dayKey = SimpleDateFormat("yyyyMMdd", Locale.US).format(day.time)
        val text = Summary.text(shopName, day.timeInMillis, Sales.forDay(this, dayKey), Ledger.receipts(this), Expenses.forDay(this, dayKey), Wastage.forDay(this, dayKey))
        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
        startActivity(Intent.createChooser(send, getString(R.string.btn_share_summary)))
    }

    /**
     * Through the system's Save dialog: it lands wherever the shop wants
     * (Downloads, Drive) with no storage permission and no FileProvider.
     */
    private fun export(csv: String, name: String) {
        pendingCsv = csv
        val pick = Intent(Intent.ACTION_CREATE_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .setType("text/csv")
            .putExtra(Intent.EXTRA_TITLE, name)
        try {
            startActivityForResult(pick, REQ_EXPORT)
        } catch (_: Exception) {
            toast(getString(R.string.export_no_picker))
        }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQ_EXPORT) return
        val csv = pendingCsv
        pendingCsv = null
        val uri = data?.data
        if (resultCode != RESULT_OK || uri == null || csv == null) return
        try {
            contentResolver.openOutputStream(uri)!!.use { it.write(csv.toByteArray()) }
            toast(getString(R.string.export_ok))
        } catch (e: Exception) {
            toast(getString(R.string.export_failed, e.message ?: ""))
        }
    }

    private fun isToday(): Boolean {
        val now = Calendar.getInstance()
        return now.get(Calendar.YEAR) == day.get(Calendar.YEAR) && now.get(Calendar.DAY_OF_YEAR) == day.get(Calendar.DAY_OF_YEAR)
    }

    private fun fileDay() = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(day.time)

    private fun text(s: String, size: Float, bold: Boolean = false, colour: Int = R.color.ink) = TextView(this).apply {
        text = s
        Type.scaled(this, size)
        maxLines = 2
        setTextColor(getColor(colour))
        if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
    }

    // ── Expenses ──────────────────────────────────────────────────────

    private fun renderExpenses(list: List<Expenses.Expense>, spent: Expenses.Totals) {
        expenseList.removeAllViews()
        expensesTotal.text = if (spent.count > 0) MainActivity.rs(spent.all) else ""
        if (list.isEmpty()) {
            expenseList.addView(Type.text(this, getString(R.string.expense_none), Type.Role.BODY, R.color.ink_faint, lines = 3))
            return
        }
        for (e in list) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = dp(56)
                setPadding(0, dp(9), 0, dp(9))
                setBackgroundResource(R.drawable.row_bg)
                setOnClickListener { expenseActions(e) }
            }
            val label = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            label.addView(Type.text(this, e.category, Type.Role.TITLE, bold = true))
            label.addView(Type.text(this, listOf(SimpleDateFormat("HH:mm", Locale.US).format(Date(e.time)), e.note, e.origin.takeIf { !Expenses.mine(this, e) } ?: "",
                if (e.voided) getString(R.string.expense_voided_because, e.voidReason) else "").filter { it.isNotBlank() }.joinToString(" · "), Type.Role.META, R.color.ink_faint))
            row.addView(label, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            row.addView(expensePill(e.paidFrom), LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginStart = dp(8); marginEnd = dp(10) })
            row.addView(Type.text(this, "−" + MainActivity.rs(e.amount), Type.Role.AMOUNT, bold = true, figures = true))
            if (e.voided) for (i in 0 until row.childCount) (row.getChildAt(i) as? TextView)?.apply {
                paintFlags = paintFlags or Paint.STRIKE_THRU_TEXT_FLAG; setTextColor(getColor(R.color.ink_faint)); background = null
            }
            expenseList.addView(row)
        }
    }

    private fun expensePill(from: String): TextView {
        val (label, fg, bg) = when (from) {
            Expenses.UPI -> Triple(getString(R.string.expense_upi), R.color.accent, R.color.accent_soft)
            Expenses.OWNER -> Triple(getString(R.string.expense_owner), R.color.warn, R.color.warn_soft)
            else -> Triple(getString(R.string.expense_cash), R.color.ink_soft, R.color.bg_2)
        }
        return TextView(this).apply {
            text = label
            Type.style(this, Type.Role.PILL, bold = true)
            setTextColor(getColor(fg))
            setPadding(dp(7), dp(2), dp(7), dp(2))
            background = android.graphics.drawable.GradientDrawable().apply { cornerRadius = dp(3).toFloat(); setColor(getColor(bg)) }
        }
    }

    /** Amount, where the money came from, what it was for: a PIN first if the till rules say so (and for another day). */
    private fun addExpense() {
        val dayKey = SimpleDateFormat("yyyyMMdd", Locale.US).format(day.time)
        var paidFrom = Expenses.CASH
        val pad = dp(24)
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(pad, dp(8), pad, 0) }
        val amount = EditText(this).apply {
            hint = getString(R.string.expense_amount)
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
            textSize = 22f
            typeface = Fonts.display(this@SalesActivity)
        }
        box.addView(amount)
        // The usual amounts, one tap each.
        val quick = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        listOf(50, 100, 200, 500).forEachIndexed { i, v ->
            quick.addView(TextView(this).apply {
                text = "₹$v"; Type.size(this, Type.Role.TITLE); gravity = Gravity.CENTER
                setTextColor(getColor(R.color.ink))
                setBackgroundResource(R.drawable.chip)
                setOnClickListener { amount.setText(v.toString()); amount.setSelection(amount.text.length) }
            }, LinearLayout.LayoutParams(0, dp(40), 1f).apply { if (i > 0) marginStart = dp(6) })
        }
        box.addView(quick)
        box.addView(TextView(this, null, 0, R.style.GridHeading).apply { text = getString(R.string.expense_paid_from) })
        val fromHint = text(getString(R.string.expense_hint_cash), 13f, colour = R.color.ink_faint)
        val froms = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val buttons = listOf(Expenses.CASH to R.string.expense_cash, Expenses.UPI to R.string.expense_upi, Expenses.OWNER to R.string.expense_owner).map { (code, label) ->
            Button(this).apply { text = getString(label); isAllCaps = false; tag = code }
        }
        fun paint() = buttons.forEach { b ->
            val on = b.tag == paidFrom
            b.setBackgroundResource(if (on) R.drawable.btn_primary else R.drawable.btn_secondary)
            b.setTextColor(getColor(if (on) R.color.on_accent else R.color.ink))
            fromHint.text = getString(when (paidFrom) { Expenses.UPI -> R.string.expense_hint_upi; Expenses.OWNER -> R.string.expense_hint_owner; else -> R.string.expense_hint_cash })
        }
        buttons.forEachIndexed { i, b ->
            b.setOnClickListener { paidFrom = b.tag as String; paint() }
            froms.addView(b, LinearLayout.LayoutParams(0, dp(44), 1f).apply { if (i > 0) marginStart = dp(8) })
        }
        paint()
        box.addView(froms)
        box.addView(fromHint)
        box.addView(TextView(this, null, 0, R.style.GridHeading).apply { text = getString(R.string.expense_category) })
        val categories = Expenses.categories(this)
        val category = AutoCompleteTextView(this).apply {
            hint = getString(R.string.expense_category_hint)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS
            setSingleLine(true)
            threshold = 1
            setAdapter(android.widget.ArrayAdapter(this@SalesActivity, android.R.layout.simple_dropdown_item_1line, categories))
        }
        val chips = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        categories.take(8).forEach { c ->
            chips.addView(TextView(this).apply {
                text = c; Type.size(this, Type.Role.META); gravity = Gravity.CENTER
                setPadding(dp(10), 0, dp(10), 0)
                setTextColor(getColor(R.color.ink))
                setBackgroundResource(R.drawable.chip)
                setOnClickListener { category.setText(c); category.setSelection(c.length) }
            }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(32)).apply { marginEnd = dp(6) })
        }
        box.addView(android.widget.HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(chips) })
        box.addView(category)
        val note = EditText(this).apply { hint = getString(R.string.expense_note_hint); setSingleLine(true); inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES }
        box.addView(note)
        val d = AlertDialog.Builder(this)
            .setTitle(R.string.expense_title)
            .setView(ScrollView(this).apply { addView(box) })
            .setPositiveButton(R.string.btn_record_expense, null)
            .setNegativeButton(android.R.string.cancel, null)
            .create()
        d.setOnShowListener {
            d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val rupees = amount.text.toString().trim().replace(",", "").toDoubleOrNull()?.let { Math.round(it * 100) / 100.0 }
                val what = category.text.toString().trim()
                when {
                    rupees == null || rupees <= 0 -> amount.error = getString(R.string.expense_needs_amount)
                    what.isEmpty() -> category.error = getString(R.string.expense_needs_category)
                    else -> {
                        d.dismiss()
                        val record = {
                            Expenses.add(this, dayKey, rupees, what, paidFrom, note.text.toString())
                            Sync.kick(this)
                            toast(getString(R.string.expense_recorded, MainActivity.rs(rupees), what))
                            load(kick = false)
                        }
                        Manager.approve(this, Rules.EXPENSES) { _ -> if (isToday()) record() else Manager.approve(this, Rules.BACK_DATE) { _ -> record() } }
                    }
                }
            }
        }
        d.window?.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
        d.show()
        amount.requestFocus()
    }

    private fun expenseActions(e: Expenses.Expense) {
        val detail = listOf(MainActivity.rs(e.amount) + "  ·  " + getString(when (e.paidFrom) { Expenses.UPI -> R.string.expense_upi; Expenses.OWNER -> R.string.expense_owner; else -> R.string.expense_cash }),
            e.note, e.origin, if (e.voided) getString(R.string.expense_voided_because, e.voidReason) else getString(R.string.expense_never_edited)).filter { it.isNotBlank() }.joinToString("\n")
        val b = AlertDialog.Builder(this).setTitle(e.category).setMessage(detail).setNegativeButton(R.string.btn_close, null)
        if (!e.voided) b.setPositiveButton(R.string.btn_void_expense) { _, _ ->
            Manager.approve(this, Rules.VOID_EXPENSE) { _ ->
                Dialogs.askReason(this, getString(R.string.expense_void_prompt), getString(R.string.btn_void_expense)) { why ->
                    Expenses.void(this, e.id, why)
                    Sync.kick(this)
                    toast(getString(R.string.expense_voided))
                    load(kick = false)
                }
            }
        }
        b.show()
    }

    // ── Wastage ───────────────────────────────────────────────────────

    private fun reasonLabel(r: String): String = getString(when (r) {
        Wastage.EXPIRED -> R.string.waste_expired
        Wastage.COOKING -> R.string.waste_cooking
        Wastage.DAMAGED -> R.string.waste_damaged
        Wastage.RETURNED -> R.string.waste_returned
        else -> R.string.waste_other
    })

    private fun renderWastage(list: List<Wastage.Entry>) {
        val box = findViewById<LinearLayout>(R.id.wastageList)
        box.removeAllViews()
        val live = list.filterNot { it.voided }
        findViewById<TextView>(R.id.wastageCount).text = if (live.isNotEmpty()) resources.getQuantityString(R.plurals.n_entries, live.size, live.size) else ""
        if (list.isEmpty()) {
            box.addView(Type.text(this, getString(R.string.wastage_none), Type.Role.BODY, R.color.ink_faint, lines = 3))
            return
        }
        list.forEach { e ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = dp(56)
                setPadding(0, dp(9), 0, dp(9))
                setBackgroundResource(R.drawable.row_bg)
                setOnClickListener { wastageActions(e) }
            }
            val label = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            label.addView(Type.text(this, e.name, Type.Role.TITLE, bold = true))
            label.addView(Type.text(this, listOf(SimpleDateFormat("HH:mm", Locale.US).format(Date(e.time)), reasonLabel(e.reason), e.note,
                e.origin.takeIf { !Wastage.mine(this, e) } ?: "",
                if (e.voided) getString(R.string.voided_because, e.voidReason) else "").filter { it.isNotBlank() }.joinToString(" · "), Type.Role.META, R.color.ink_faint))
            row.addView(label, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            row.addView(Type.text(this, e.qtyText, Type.Role.AMOUNT, bold = true, figures = true), LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginStart = dp(12) })
            if (e.voided) for (i in 0 until row.childCount) (row.getChildAt(i) as? TextView)?.apply {
                paintFlags = paintFlags or Paint.STRIKE_THRU_TEXT_FLAG; setTextColor(getColor(R.color.ink_faint)); background = null
            }
            box.addView(row)
        }
    }

    private fun wastageActions(e: Wastage.Entry) {
        val detail = listOf(e.qtyText + "  ·  " + reasonLabel(e.reason),
            if (e.material) getString(R.string.wastage_is_material) else e.variant ?: "",
            e.note, e.origin, if (e.voided) getString(R.string.voided_because, e.voidReason) else getString(R.string.expense_never_edited))
            .filter { it.isNotBlank() }.joinToString("\n")
        val b = AlertDialog.Builder(this).setTitle(e.name).setMessage(detail).setNegativeButton(R.string.btn_close, null)
        if (!e.voided) b.setPositiveButton(R.string.btn_void_wastage) { _, _ ->
            Manager.approve(this, Rules.VOID_EXPENSE) { _ ->
                Dialogs.askReason(this, getString(R.string.wastage_void_prompt), getString(R.string.btn_void_wastage)) { why ->
                    Wastage.void(this, e.id, why)
                    Sync.kick(this)
                    toast(getString(R.string.wastage_voided))
                    load(kick = false)
                }
            }
        }
        b.show()
    }

    /**
     * What was thrown away: a dish from the menu (picked by name) or a raw
     * material (typed), how much, and why. No rupees: the BOM costs it.
     */
    private fun addWastage() {
        val dayKey = SimpleDateFormat("yyyyMMdd", Locale.US).format(day.time)
        // Every dish and size on the menu, by the name shown, so a pick carries its menu id.
        data class Pick(val itemId: String, val variant: String?)
        val picks = LinkedHashMap<String, Pick>()
        Menu.all(this).forEach { m ->
            if (m.variants.isEmpty()) picks[m.name] = Pick(m.id, null)
            else m.variants.forEach { v -> picks["${m.name} (${v.label})"] = Pick(m.id, v.label) }
        }
        val materials = Wastage.materials(this)
        var reason = Wastage.EXPIRED
        var unit = "pcs"
        val pad = dp(24)
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(pad, dp(8), pad, 0) }

        box.addView(TextView(this, null, 0, R.style.GridHeading).apply { text = getString(R.string.wastage_what) })
        val what = AutoCompleteTextView(this).apply {
            hint = getString(R.string.wastage_what_hint)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS
            setSingleLine(true)
            threshold = 1
            setAdapter(android.widget.ArrayAdapter(this@SalesActivity, android.R.layout.simple_dropdown_item_1line, picks.keys.toList() + materials))
        }
        box.addView(what)
        val kindHint = text("", 13f, colour = R.color.ink_faint)
        box.addView(kindHint)

        box.addView(TextView(this, null, 0, R.style.GridHeading).apply { text = getString(R.string.wastage_qty) })
        val qty = EditText(this).apply {
            setText("1")
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
            textSize = 20f
        }
        box.addView(qty)
        val units = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        box.addView(android.widget.HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(units) })

        fun chip(label: String, on: Boolean, click: () -> Unit) = TextView(this).apply {
            text = (if (on) "✓ " else "") + label; Type.size(this, Type.Role.BODY); gravity = Gravity.CENTER
            // Two lines with large text ("Expired / spoiled"): the chip grows rather than cutting one off.
            maxLines = 2
            minHeight = dp(40)
            setPadding(dp(12), dp(6), dp(12), dp(6))
            setTextColor(getColor(if (on) R.color.on_accent else R.color.ink))
            setBackgroundResource(if (on) R.drawable.chip_selected else R.drawable.chip)
            setOnClickListener { click() }
        }
        fun isMenuPick() = picks.containsKey(what.text.toString().trim())
        fun paintUnits() {
            val list = if (isMenuPick()) Wastage.ITEM_UNITS else Wastage.MATERIAL_UNITS
            if (unit !in list) unit = list.first()
            units.removeAllViews()
            list.forEach { u ->
                units.addView(chip(u, u == unit) { unit = u; paintUnits() },
                    LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(36)).apply { marginEnd = dp(6) })
            }
            val typed = what.text.toString().trim()
            kindHint.text = when {
                typed.isEmpty() -> ""
                isMenuPick() -> getString(R.string.wastage_menu_item)
                else -> getString(R.string.wastage_material)
            }
        }
        what.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: android.text.Editable?) = paintUnits()
        })
        paintUnits()

        box.addView(TextView(this, null, 0, R.style.GridHeading).apply { text = getString(R.string.wastage_reason) })
        val reasons = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        fun paintReasons() {
            reasons.removeAllViews()
            Wastage.REASONS.chunked(2).forEach { pair ->
                val r = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                pair.forEachIndexed { i, code ->
                    // MATCH_PARENT: the pair as tall as the taller (see MainActivity.addTileRows for the Space).
                    r.addView(chip(reasonLabel(code), code == reason) { reason = code; paintReasons() },
                        LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f).apply { if (i > 0) marginStart = dp(6) })
                }
                if (pair.size == 1) r.addView(android.widget.Space(this), LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f).apply { marginStart = dp(6) })
                reasons.addView(r, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) })
            }
        }
        paintReasons()
        box.addView(reasons)
        val note = EditText(this).apply { hint = getString(R.string.expense_note_hint); setSingleLine(true); inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES }
        box.addView(note)

        val d = AlertDialog.Builder(this)
            .setTitle(R.string.wastage_title)
            .setView(ScrollView(this).apply { addView(box) })
            .setPositiveButton(R.string.btn_record_wastage, null)
            .setNegativeButton(android.R.string.cancel, null)
            .create()
        d.setOnShowListener {
            d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val name = what.text.toString().trim()
                val q = qty.text.toString().trim().replace(",", "").toDoubleOrNull()
                when {
                    name.isEmpty() -> what.error = getString(R.string.wastage_needs_what)
                    q == null || q <= 0 -> qty.error = getString(R.string.wastage_needs_qty)
                    else -> {
                        d.dismiss()
                        val pick = picks[name]
                        val record = {
                            Wastage.add(this, dayKey, name, pick?.itemId, pick?.variant, material = pick == null, qty = q, unit = unit, reason = reason, note = note.text.toString())
                            Sync.kick(this)
                            toast(getString(R.string.wastage_recorded, name))
                            load(kick = false)
                        }
                        // The same gate as expenses: both come off the day's profit.
                        Manager.approve(this, Rules.EXPENSES) { _ -> if (isToday()) record() else Manager.approve(this, Rules.BACK_DATE) { _ -> record() } }
                    }
                }
            }
        }
        d.window?.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
        d.show()
        what.requestFocus()
    }

    /**
     * One tile per way the money came in: the way in small capitals, the
     * amount under it. As many to a row as fit at a readable size (two on a
     * small phone, all of them on a tablet), the rows evened out (2 + 2, not
     * 3 + 1), and an amount too long for its tile shrinks rather than wraps.
     */
    private fun renderPayTiles(tiles: List<Pair<String, Double>>) {
        payTiles.removeAllViews()
        if (tiles.isEmpty()) return
        val gap = dp(8)
        val inner = cardWidth()
        var cols = ((inner + gap) / (dp(92) + gap)).coerceIn(1, tiles.size)
        val rows = (tiles.size + cols - 1) / cols
        cols = (tiles.size + rows - 1) / rows
        val tileWidth = (inner - gap * (cols - 1)) / cols
        tiles.chunked(cols).forEachIndexed { r, chunk ->
            val line = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            chunk.forEachIndexed { i, (label, amount) ->
                line.addView(LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(10), dp(8), dp(10), dp(9))
                    setBackgroundResource(R.drawable.pill)
                    addView(TextView(this@SalesActivity, null, 0, R.style.GridHeading).apply {
                        text = label; setPadding(0, 0, 0, dp(3)); maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
                    })
                    addView(Type.text(this@SalesActivity, MainActivity.rs(amount), Type.Role.AMOUNT, bold = true, figures = true).also { Type.fit(it, tileWidth - dp(20)) })
                }, LinearLayout.LayoutParams(tileWidth, LinearLayout.LayoutParams.WRAP_CONTENT).apply { if (i > 0) marginStart = gap })
            }
            payTiles.addView(line, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { if (r > 0) topMargin = gap })
        }
    }

    /** What sold: each item with how many and what they came to, most sold first, the figures in columns sized to them. */
    private fun renderItems(live: List<Sale>) {
        dayItems.removeAllViews()
        dayItems.addView(TextView(this, null, 0, R.style.GridHeading).apply { text = getString(R.string.items_sold); setPadding(0, 0, 0, dp(6)) })
        val sold = live.flatMap { it.lines }.groupBy { it.name }
            .map { (name, lines) -> Triple(name, lines.sumOf { it.qty }, lines.sumOf { it.amount }) }
            .sortedWith(compareByDescending<Triple<String, Int, Double>> { it.second }.thenBy { it.first })
        val qtyWidth = Type.widest(this, sold.map { "× ${it.second}" }, Type.Role.BODY, figures = true) + dp(16)
        val amountWidth = Type.widest(this, sold.map { MainActivity.rs(it.third) }, Type.Role.BODY, figures = true) + dp(16)
        sold.forEach { (name, qty, amount) ->
            dayItems.addView(LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, dp(4), 0, dp(4))
                addView(Type.text(this@SalesActivity, name, Type.Role.BODY, lines = 2), LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                addView(Type.text(this@SalesActivity, "× $qty", Type.Role.BODY, R.color.ink_faint, figures = true).apply { gravity = Gravity.END },
                    LinearLayout.LayoutParams(qtyWidth, LinearLayout.LayoutParams.WRAP_CONTENT))
                addView(Type.text(this@SalesActivity, MainActivity.rs(amount), Type.Role.BODY, figures = true).apply { gravity = Gravity.END },
                    LinearLayout.LayoutParams(amountWidth, LinearLayout.LayoutParams.WRAP_CONTENT))
            })
        }
    }

    /** How a bill was paid, as a small coloured label: Cash, UPI, Credit, or Not settled. */
    private fun payPill(s: Sale): TextView {
        val (label, fg, bg) = payStyle(s)
        return TextView(this).apply {
            text = label
            Type.style(this, Type.Role.PILL, bold = true)
            setTextColor(getColor(fg))
            setPadding(dp(7), dp(2), dp(7), dp(2))
            background = android.graphics.drawable.GradientDrawable().apply { cornerRadius = dp(3).toFloat(); setColor(getColor(bg)) }
        }
    }

    /** The pill's word, its ink and its tint. */
    private fun payStyle(s: Sale): Triple<String, Int, Int> = when {
        s.unsettled -> Triple(getString(R.string.not_settled), R.color.danger, R.color.danger_soft)
        s.onCredit -> Triple(getString(R.string.pay_credit), R.color.warn, R.color.warn_soft)
        s.online -> Triple(Channels.label(this, s.channel), R.color.ok, R.color.ok_soft)
        s.payment == "UPI" -> Triple(getString(R.string.pay_upi), R.color.accent, R.color.accent_soft)
        s.payment == SPLIT -> Triple(getString(R.string.pay_split), R.color.accent, R.color.accent_soft)
        else -> Triple(getString(R.string.pay_cash), R.color.ok, R.color.ok_soft)
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_LONG).show()

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    companion object {
        private const val REQ_EXPORT = 7
    }
}

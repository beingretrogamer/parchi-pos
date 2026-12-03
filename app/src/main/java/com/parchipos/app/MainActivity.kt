package com.parchipos.app

import android.app.Activity
import android.app.AlertDialog
import android.app.DatePickerDialog
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Typeface
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.ArrayAdapter
import android.widget.AutoCompleteTextView
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.RadioGroup
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.UUID

/**
 * The till: tap items, take payment, and both slips come out.
 *
 * The sale is written to disk before anything is sent to the printer, and the
 * cart clears straight away, so the next customer is never waiting on a slow
 * printer — and a printer that is off never costs a sale, only a reprint.
 */
class MainActivity : ParchiActivity() {

    /**
     * A snapshot of the menu item at the moment it was rung up, editable from
     * then on: a price agreed at the counter or a note for the kitchen applies
     * to this bill only and never touches the menu.
     */
    private class CartLine(
        /** Item id plus variant, so Half and Full momos are separate lines. */
        val key: String,
        /** Null for a custom item typed in at the counter, until it is saved to the menu. */
        var itemId: String?,
        var name: String,
        var price: Double,
        var qty: Int,
        var note: String = "",
        /** The size picked ("Half"), for reports; null for single-price and custom items. */
        val variant: String? = null,
        /** GST percent from the menu when rung up. */
        val tax: Double? = null,
        /** The menu's price when rung up, so a changed price can be told apart; null for custom items. */
        var basePrice: Double? = null,
        /** Given free: the offer, or the reason it was made free; null for a paid line. */
        var foc: String? = null,
        /** What a free line would have cost, so reports can say what was given away. */
        var mrp: Double? = null,
    )

    private lateinit var titleView: TextView
    private lateinit var search: EditText
    private lateinit var categoryScroll: HorizontalScrollView
    private lateinit var categoryBar: LinearLayout
    private lateinit var itemGrid: LinearLayout
    private lateinit var emptyMenu: View
    private lateinit var cartCard: View
    private lateinit var cartTitle: TextView
    private lateinit var cartScroll: ScrollView
    private lateinit var cartLines: LinearLayout
    private lateinit var customer: AutoCompleteTextView
    private lateinit var payCash: Button
    private lateinit var payUpi: Button
    private lateinit var payCredit: Button
    private lateinit var btnDiscount: TextView
    private lateinit var discountLine: TextView
    private lateinit var btnCharge: Button
    private lateinit var btnBillDay: TextView
    private lateinit var cloudDot: TextView
    private lateinit var managerChip: TextView
    private lateinit var body: LinearLayout
    private lateinit var menuPane: LinearLayout
    private lateinit var gridScroll: ScrollView
    private lateinit var stickyHead: TextView
    private lateinit var cartEmpty: TextView
    /** Tablet or open Fold: the order sits beside the menu instead of under it. */
    private var wide = false
    /** "All" with categories: each heading in the grid, for the one held at the top. */
    private val headings = ArrayList<TextView>()
    /** PINs that let restricted actions through for the order being rung up; they go on its bill. */
    private val approvals = ArrayList<Manager.Approval>()
    /** Counts down an unlock on the chip. */
    private val chipTick = object : Runnable {
        override fun run() {
            renderManagerChip()
            if (Manager.remainingMs() > 0) ui.postDelayed(this, 1000)
        }
    }
    /** A sync brought something: the menu may have changed (the cart never does). */
    private val cloudChanged: () -> Unit = { if (!isFinishing) { reloadMenu(); renderCloudDot(); btnTables.visibility = if (!inTable && Tables.enabled(this)) View.VISIBLE else View.GONE } }

    private var menu: List<MenuItem> = emptyList()
    /** Insertion-ordered, so the bill lists items in the order they were rung up. */
    private val cart = LinkedHashMap<String, CartLine>()
    private var category: String? = null
    private var payment = "CASH"
    /** Packing charge on a platform order; starts at that platform's usual one (Payouts terms). */
    private var packing = 0.0
    /** Which of the outlet's restaurants on [channel] the order came to, when it has several. */
    private var listing: Payouts.Listing? = null
    /** The cashier typed this order's packing: it no longer follows the cart. */
    private var packingEdited = false
    /** Dine-in or takeaway for a counter bill; starts at the outlet's usual one (Settings) for each new order. */
    private var orderType = OrderType.TAKEAWAY
    /** Where this order is from: null for the counter, else a platform (Swiggy, Zomato) whose prices it uses. */
    private var channel: String? = null
    /** Percent off the bill, or null when the discount is a flat amount in [discountFlat]. */
    private var discountPct: Double? = null
    private var discountFlat = 0.0
    private var discountReason = ""
    /** Special instructions for the whole order, printed as Remarks on the KOT and the bill. */
    private var remark = ""
    /**
     * Midnight of a past day when ringing up a bill that was missed, else null
     * for now. It belongs to the one order: cleared with the cart, and when the
     * till is left with an empty cart, so a new order always starts on today.
     * Keeping it across bills once put a following day's sales on the old date.
     */
    private var billDay: Long? = null

    /**
     * Table mode (dine-in, plan §15): the cart is the next round for this table, sent to the
     * kitchen rather than charged. [tableOrderId] is null until the table's first round.
     */
    private var tableId: String? = null
    private var tableName = ""
    private var tableOrderId: String? = null
    private var tableCovers: Int? = null
    private val inTable: Boolean get() = tableId != null
    private lateinit var tableBar: View
    private lateinit var tableTitle: TextView
    private lateinit var btnTables: Button

    private val ui = Handler(Looper.getMainLooper())
    /** Catches up bills rung up while offline, for as long as the till is open. */
    private val syncTick = object : Runnable {
        override fun run() {
            Sync.kick(this@MainActivity)
            ui.postDelayed(this, SYNC_EVERY_MS)
        }
    }
    /** Views padded with side_padding, which the layout only reads once; see onConfigurationChanged. */
    private val sidePadded = ArrayList<View>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        PrintLog.init(this)
        setContentView(R.layout.activity_main)
        // A till sits on the counter all day: the screen stays on while it is open.
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        collectSidePadded(findViewById(android.R.id.content))

        titleView = findViewById(R.id.title)
        search = findViewById(R.id.search)
        categoryScroll = findViewById(R.id.categoryScroll)
        categoryBar = findViewById(R.id.categoryBar)
        itemGrid = findViewById(R.id.itemGrid)
        emptyMenu = findViewById(R.id.emptyMenu)
        cartCard = findViewById(R.id.cartCard)
        cartTitle = findViewById(R.id.cartTitle)
        cartScroll = findViewById(R.id.cartScroll)
        cartLines = findViewById(R.id.cartLines)
        customer = findViewById(R.id.customer)
        payCash = findViewById(R.id.payCash)
        payUpi = findViewById(R.id.payUpi)
        payCredit = findViewById(R.id.payCredit)
        btnDiscount = findViewById(R.id.btnDiscount)
        discountLine = findViewById(R.id.discountLine)
        btnCharge = findViewById(R.id.btnCharge)
        btnBillDay = findViewById(R.id.btnBillDay)
        body = findViewById(R.id.body)
        menuPane = findViewById(R.id.menuPane)
        gridScroll = findViewById(R.id.gridScroll)
        stickyHead = findViewById(R.id.stickyHead)
        cartEmpty = findViewById(R.id.cartEmpty)
        gridScroll.setOnScrollChangeListener { _, _, _, _, _ -> updateStickyHead() }
        cloudDot = findViewById(R.id.cloudDot)
        cloudDot.contentDescription = getString(R.string.cloud_dot_desc)
        cloudDot.setOnClickListener { open(CloudActivity::class.java) }
        managerChip = findViewById(R.id.managerChip)
        managerChip.contentDescription = getString(R.string.manager_locked_desc)
        managerChip.setOnClickListener { managerTapped() }
        btnBillDay.setOnClickListener { if (billDay != null) setBillDay(null) else pickBillDay() }
        tableBar = findViewById(R.id.tableBar)
        tableTitle = findViewById(R.id.tableTitle)
        btnTables = findViewById(R.id.btnTables)
        btnTables.setOnClickListener { openTables() }
        findViewById<Button>(R.id.btnBackToTables).setOnClickListener { leaveTable() }
        findViewById<Button>(R.id.btnOrder).setOnClickListener {
            tableOrderId?.let { startActivity(Intent(this, OrderActivity::class.java).putExtra(OrderActivity.EXTRA_ORDER, it)) }
        }

        findViewById<Button>(R.id.btnSales).setOnClickListener { open(SalesActivity::class.java) }
        findViewById<Button>(R.id.btnMenu).setOnClickListener { open(MenuActivity::class.java) }
        findViewById<Button>(R.id.btnAddItems).setOnClickListener { open(MenuActivity::class.java) }
        findViewById<Button>(R.id.btnSettings).setOnClickListener { open(SettingsActivity::class.java) }
        orderType = OrderType.counterDefault(this)
        findViewById<Button>(R.id.typeDineIn).setOnClickListener { orderType = OrderType.DINE_IN; renderPayment() }
        findViewById<Button>(R.id.typeTakeaway).setOnClickListener { orderType = OrderType.TAKEAWAY; renderPayment() }
        payCash.setOnClickListener { payment = "CASH"; renderPayment() }
        payUpi.setOnClickListener { payment = "UPI"; renderPayment() }
        findViewById<Button>(R.id.paySplit).setOnClickListener { payment = SPLIT; renderPayment() }
        payCredit.setOnClickListener {
            payment = CREDIT
            renderPayment()
            if (customer.text.isBlank()) { customer.requestFocus(); customer.showDropDown() }
        }
        btnDiscount.setOnClickListener { editDiscount() }
        findViewById<TextView>(R.id.btnRemark).setOnClickListener { editRemark() }
        findViewById<Button>(R.id.btnLedger).setOnClickListener { open(LedgerActivity::class.java) }
        findViewById<View>(R.id.btnClear).setOnClickListener { clearWithUndo() }
        findViewById<View>(R.id.btnCartMore).setOnClickListener { cartMore() }
        findViewById<Button>(R.id.btnCustom).setOnClickListener { newCustom(query()) }
        search.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) = renderGrid()
        })
        titleView.typeface = Fonts.display(this)
        titleView.setTextColor(getColor(R.color.ink))
        layoutBody()
        btnCharge.setOnClickListener { charge(printSlips = true) }
        findViewById<Button>(R.id.btnSave).setOnClickListener { charge(printSlips = false) }
        renderPayment()
        intent.takeIf { it.hasExtra(EXTRA_BILL_DAY) }?.let { chooseBillDay(it.getLongExtra(EXTRA_BILL_DAY, 0)) }
        readTable(intent)
    }

    /** The tables grid (or an order screen) sends a table here to ring up its next round. */
    private fun readTable(i: Intent) {
        val id = i.getStringExtra(EXTRA_TABLE) ?: return
        if (inTable && id != tableId && cart.isNotEmpty()) clearCart()
        tableId = id
        tableName = i.getStringExtra(EXTRA_TABLE_NAME) ?: ""
        tableOrderId = i.getStringExtra(EXTRA_ORDER)
        tableCovers = i.getIntExtra(EXTRA_COVERS, 0).takeIf { it > 0 }
        renderTableMode()
    }

    private fun openTables() {
        Prefs.p(this).edit().putString(PREF_MODE, MODE_TABLES).apply()
        startActivity(Intent(this, TablesActivity::class.java))
    }

    /** Back to the grid; an unsent round asks first. */
    private fun leaveTable() {
        if (cart.isNotEmpty()) {
            AlertDialog.Builder(this)
                .setTitle(R.string.discard_round_title)
                .setMessage(cart.values.sumOf { it.qty }.let { resources.getQuantityString(R.plurals.discard_round_body, it, it) })
                .setPositiveButton(R.string.btn_discard) { _, _ -> clearCart(); exitTable() }
                .setNegativeButton(R.string.btn_keep_adding, null)
                .show()
        } else exitTable()
    }

    private fun exitTable() {
        tableId = null
        tableOrderId = null
        tableCovers = null
        renderTableMode()
        openTables()
    }

    @Deprecated("Back leaves a table's round for the tables grid")
    override fun onBackPressed() {
        if (inTable) leaveTable() else @Suppress("DEPRECATION") super.onBackPressed()
    }

    /** Table mode hides what a round doesn't have: payment, customer, discount, another day. */
    private fun renderTableMode() {
        tableBar.visibility = if (inTable) View.VISIBLE else View.GONE
        val counterOnly = listOf<View>(customer, payCash.parent as View, btnDiscount, btnBillDay, findViewById(R.id.btnSave), findViewById(R.id.btnCartMore))
        counterOnly.forEach { it.visibility = if (inTable) View.GONE else View.VISIBLE }
        findViewById<Button>(R.id.btnOrder).visibility = if (inTable && tableOrderId != null) View.VISIBLE else View.GONE
        if (inTable) {
            val sent = tableOrderId?.let { id -> Tables.rounds(this, setOf(id)).count { r -> r.lines.any { it.qty > 0 } } } ?: 0
            tableTitle.text = if (tableOrderId == null) getString(R.string.table_new_order, tableName) else getString(R.string.table_adding, tableName, sent + 1)
            discountLine.visibility = View.GONE
        }
        btnTables.visibility = if (!inTable && Tables.enabled(this)) View.VISIBLE else View.GONE
        renderSource()
        renderCart()
    }

    /** An order in progress keeps its date; an empty till goes back to today. */
    override fun onStop() {
        super.onStop()
        if (cart.isEmpty()) billDay = null
    }

    override fun onPause() {
        super.onPause()
        ui.removeCallbacks(syncTick)
        ui.removeCallbacks(chipTick)
        SyncEngine.unlisten(cloudChanged)
    }

    /** Sales' "add a missed bill" lands here with the day it was showing. */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.hasExtra(EXTRA_BILL_DAY)) chooseBillDay(intent.getLongExtra(EXTRA_BILL_DAY, 0))
        readTable(intent)
    }

    /** Menu and shop name may have changed on another screen. */
    override fun onResume() {
        super.onResume()
        reloadMenu()
        renderCart()
        renderCloudDot()
        SyncEngine.listen(cloudChanged)
        ui.removeCallbacks(syncTick)
        syncTick.run()
        ui.removeCallbacks(chipTick)
        chipTick.run()
        renderTableMode()
        // A device that was on Tables opens on Tables (Back or Counter there switches it off).
        if (!inTable && Prefs.p(this).getString(PREF_MODE, MODE_COUNTER) == MODE_TABLES && Tables.enabled(this)) {
            startActivity(Intent(this, TablesActivity::class.java))
        }
    }

    /** Shown once someone here has a PIN: a padlock, or who is unlocked and for how long. */
    private fun renderManagerChip() {
        if (!Manager.available(this)) { managerChip.visibility = View.GONE; return }
        managerChip.visibility = View.VISIBLE
        val name = Manager.unlockedName()
        if (name == null) {
            managerChip.text = getString(R.string.manager_chip_locked)
            managerChip.setTextColor(getColor(R.color.ink_soft))
            managerChip.typeface = Fonts.sans(this)
        } else {
            val left = (Manager.remainingMs() + 999) / 1000
            managerChip.text = getString(R.string.manager_chip_open, "${name.substringBefore(' ')} ${left / 60}:${(left % 60).toString().padStart(2, '0')}")
            managerChip.setTextColor(getColor(R.color.accent))
            managerChip.typeface = Fonts.sans(this, bold = true)
        }
    }

    /** Locked: unlock with a PIN. Unlocked: say who, and offer to lock. */
    private fun managerTapped() {
        val name = Manager.unlockedName()
        if (name == null) {
            Manager.unlock(this) { s ->
                Toast.makeText(this, getString(R.string.unlocked_toast, s.staff.name), Toast.LENGTH_SHORT).show()
                ui.removeCallbacks(chipTick)
                chipTick.run()
            }
            return
        }
        AlertDialog.Builder(this)
            .setTitle(getString(R.string.manager_unlocked_title, name))
            .setMessage(getString(R.string.manager_unlocked_body, name))
            .setPositiveButton(R.string.btn_lock_now) { _, _ -> Manager.lock(); renderManagerChip() }
            .setNegativeButton(R.string.btn_keep, null)
            .show()
    }

    /** Green when every bill is up, amber with the count when some are waiting, red when sync has stopped. */
    private fun renderCloudDot() {
        if (!Cloud.connected(this)) { cloudDot.visibility = View.GONE; return }
        val st = Cloud.status(this)
        cloudDot.visibility = View.VISIBLE
        val state = when {
            st.state == Cloud.State.OFFLINE && st.outbox > 0 -> getString(R.string.dot_offline_waiting, st.outbox)
            st.state == Cloud.State.OFFLINE -> getString(R.string.dot_offline)
            st.outbox > 0 -> getString(R.string.dot_waiting, st.outbox)
            else -> getString(R.string.dot_live)
        }
        cloudDot.text = Cloud.me(this)?.name?.takeIf { it.isNotBlank() }?.let { getString(R.string.dot_with_device, state, it) } ?: state
        cloudDot.setTextColor(getColor(when (st.state) {
            Cloud.State.LIVE -> R.color.ok
            Cloud.State.WAITING, Cloud.State.OFFLINE -> R.color.warn
            else -> R.color.danger
        }))
    }

    /** Menu and shop name, as changed on another screen or on another phone. */
    private fun reloadMenu() {
        val shopName = Prefs.shop(this).name
        titleView.text = shopName.ifBlank { Wordmark.NAME }

        // The cart is left alone: its lines are snapshots, possibly edited,
        // and a menu change mid-order should not reprice what was agreed.
        menu = Menu.all(this)
        if (category != null && menu.none { it.category == category }) category = null
        reloadCustomers()
        renderSource()

        renderCategories()
        renderGrid()
    }

    /** Declared in the manifest so a rotation keeps the cart; only the grid reflows. */
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        // Folding or unfolding a Fold crosses the sw600dp line without
        // re-inflating, so the margins would stay sized for the other screen.
        layoutBody()
        renderGrid()
        renderCart()
    }

    /**
     * Phone: menu above, the order docked under it once it has something.
     * From 600dp (a tablet, an open Fold): the order beside the menu, always
     * there, so the menu never loses half its height to an open order.
     */
    private fun layoutBody() {
        val w = resources.configuration.screenWidthDp
        wide = w >= 600
        body.orientation = if (wide) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
        menuPane.layoutParams = if (wide) LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f)
            else LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
        cartCard.layoutParams = if (wide) LinearLayout.LayoutParams(dp(cartWidthDp()), LinearLayout.LayoutParams.MATCH_PARENT)
            else LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        cartCard.setBackgroundResource(if (wide) R.drawable.cart_panel_side else R.drawable.cart_panel)
        // Side by side, the screen is already split; the wide-screen margins would squeeze both halves.
        val pad = if (wide) dp(20) else resources.getDimensionPixelSize(R.dimen.side_padding)
        sidePadded.forEach { it.setPaddingRelative(pad, it.paddingTop, pad, it.paddingBottom) }
        titleView.textSize = if (wide) 22f else 18f
        renderNav()
    }

    private fun cartWidthDp(): Int = (resources.configuration.screenWidthDp * 0.4f).toInt().coerceIn(300, 420)

    /**
     * Every action keeps its word. Where the header has room: icon and word side by side in it.
     * On a phone: a row of its own under the header, each an icon with its word under it.
     */
    private fun renderNav() {
        val inHeader = resources.configuration.screenWidthDp >= 600
        val header = findViewById<LinearLayout>(R.id.header)
        val row = findViewById<LinearLayout>(R.id.navRow)
        row.visibility = if (inHeader) View.GONE else View.VISIBLE
        listOf(
            Triple(R.id.btnTables, R.string.btn_tables, R.drawable.ic_nav_tables), Triple(R.id.btnSales, R.string.btn_sales, R.drawable.ic_nav_sales),
            Triple(R.id.btnLedger, R.string.btn_ledger, R.drawable.ic_nav_dues), Triple(R.id.btnMenu, R.string.btn_menu, R.drawable.ic_nav_menu),
            Triple(R.id.btnSettings, R.string.title_settings, R.drawable.ic_nav_settings),
        ).forEachIndexed { i, (id, label, icon) ->
            val b = findViewById<Button>(id)
            (b.parent as? ViewGroup)?.removeView(b)
            b.text = getString(label)
            val d = getDrawable(icon)
            if (inHeader) {
                b.setCompoundDrawablesRelativeWithIntrinsicBounds(d, null, null, null)
                b.compoundDrawablePadding = dp(6)
                Type.size(b, Type.Role.BODY)
                b.setPaddingRelative(dp(12), 0, dp(14), 0)
                header.addView(b, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(40)).apply { marginStart = dp(4) })
            } else {
                b.setCompoundDrawablesRelativeWithIntrinsicBounds(null, d, null, null)
                b.compoundDrawablePadding = dp(1)
                b.textSize = 11.5f
                b.setPaddingRelative(0, dp(6), 0, dp(4))
                row.addView(b, LinearLayout.LayoutParams(0, dp(56), 1f).apply { if (i > 0) marginStart = dp(6) })
            }
        }
    }

    private fun open(cls: Class<*>) = startActivity(Intent(this, cls))

    private fun collectSidePadded(v: View) {
        if (v.tag == "sidePad") sidePadded.add(v)
        if (v is ViewGroup) for (i in 0 until v.childCount) collectSidePadded(v.getChildAt(i))
    }

    // ── Rendering ─────────────────────────────────────────────────────

    private fun reloadCustomers() {
        if (channel == null) customer.setAdapter(ArrayAdapter(this, android.R.layout.simple_dropdown_item_1line, Ledger.names(this)))
    }

    /** Counter, or a platform the outlet takes orders on: the till uses that platform's prices. */
    private fun renderSource() {
        val row = findViewById<LinearLayout>(R.id.sourceRow)
        val chs = Channels.available(this)
        if (channel != null && channel !in chs) channel = null
        row.visibility = if (chs.isEmpty() || inTable) View.GONE else View.VISIBLE
        row.removeAllViews()
        if (chs.isEmpty()) return
        // One chip per restaurant the outlet is on a platform as (two Swiggy listings → two chips).
        val all = listOf<Pair<String?, Payouts.Listing?>>(null to null) +
            chs.flatMap { ch -> Payouts.listings(this, ch).map { ch to it }.ifEmpty { listOf(ch to null) } }
        if (listing != null && all.none { it.first == channel && it.second?.id == listing?.id }) listing = null
        val twoLines = all.any { it.second != null }
        all.forEachIndexed { i, (ch, l) ->
            val on = ch == channel && l?.id == listing?.id
            row.addView(TextView(this).apply {
                text = (if (on) "✓ " else "") + when {
                    ch == null -> getString(R.string.channel_counter)
                    l != null -> l.name + "\n" + Channels.label(this@MainActivity, ch)
                    else -> Channels.label(this@MainActivity, ch)
                }
                Type.scaled(this, if (twoLines) 12f else 14f)
                gravity = Gravity.CENTER
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
                setPadding(dp(8), 0, dp(8), 0)
                setTypeface(Fonts.sans(this@MainActivity), if (on) Typeface.BOLD else Typeface.NORMAL)
                setTextColor(getColor(if (on) R.color.on_accent else R.color.ink))
                setBackgroundResource(if (on) R.drawable.chip_selected else R.drawable.chip)
                setOnClickListener { setChannel(ch, l) }
            }, LinearLayout.LayoutParams(0, dp(if (twoLines) 48 else 40), 1f).apply { if (i < all.size - 1) marginEnd = dp(6) })
        }
    }

    /** Where platform prices are looked up: the restaurant on the platform ("SWIGGY:l…"), else the platform. */
    private fun priceKey(ch: String?, l: Payouts.Listing?): String? = ch?.let { c -> l?.let { "$c:${it.id}" } ?: c }

    /** Switches the order's source (and which of the outlet's restaurants on it); lines already in it take the new prices. */
    private fun setChannel(ch: String?, to: Payouts.Listing? = null) {
        if (ch == channel && to?.id == listing?.id) return
        listing = if (ch == null) null else to
        // Another restaurant on the same platform: its prices, but the customer box keeps the order number.
        val sameChannel = ch == channel
        channel = ch
        packingEdited = false
        if (cart.isNotEmpty()) {
            var changed = false
            for (line in cart.values) {
                if (line.foc != null) continue
                val item = menu.find { it.id == line.itemId } ?: continue
                // A size the platform doesn't have (it has its own, 4 pcs / 8 pcs) keeps its price.
                val key = priceKey(ch, listing)
                val price = line.variant?.let { v -> item.sizesOn(key).find { it.label == v }?.priceOn(key) ?: line.price } ?: item.priceOn(key)
                if (price != line.price) { line.price = price; line.basePrice = price; changed = true }
            }
            if (changed) Feedback.bar(this, getString(R.string.channel_prices_now, if (ch == null) getString(R.string.channel_counter) else listing?.name ?: Channels.label(this, ch)), ms = 3_000)
        }
        if (!sameChannel) { if (ch == null) { customer.setText(""); reloadCustomers() } else customer.setText("") }
        renderSource()
        renderGrid()
        renderCart()
    }

    private fun renderCategories() {
        val cats = menu.map { it.category }.filter { it.isNotBlank() }.distinct()
        categoryScroll.visibility = if (cats.isEmpty()) View.GONE else View.VISIBLE
        categoryBar.removeAllViews()
        (listOf<String?>(null) + cats).forEach { cat ->
            val selected = cat == category
            val chip = TextView(this).apply {
                text = cat ?: getString(R.string.all)
                Type.size(this, Type.Role.BODY)
                gravity = Gravity.CENTER
                setPadding(dp(16), 0, dp(16), 0)
                setTextColor(if (selected) getColor(R.color.on_accent) else getColor(R.color.ink))
                setBackgroundResource(if (selected) R.drawable.chip_selected else R.drawable.chip)
                setOnClickListener { category = cat; renderCategories(); renderGrid() }
            }
            categoryBar.addView(chip, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(36)).apply {
                marginEnd = dp(8)
            })
        }
    }

    private fun renderGrid() {
        itemGrid.removeAllViews()
        emptyMenu.visibility = if (menu.isEmpty()) View.VISIBLE else View.GONE
        // A search looks across the whole menu, whatever category is picked.
        val q = query()
        val shown = if (q.isNotEmpty()) menu.filter { it.name.contains(q, ignoreCase = true) }
            else menu.filter { category == null || it.category == category }

        // Roughly 110dp a tile: three across on a phone, more on a tablet (less the order beside it).
        val padDp = if (wide) 20f else resources.getDimension(R.dimen.side_padding) / resources.displayMetrics.density
        val usableDp = resources.configuration.screenWidthDp - (if (wide) cartWidthDp() else 0) - 2 * padDp
        val cols = (usableDp / (if (wide) 112 else 110)).toInt().coerceIn(2, 8)

        // "All" with more than one category: each category under its name, in menu order.
        headings.clear()
        val cats = shown.map { it.category }.distinct()
        val grouped = q.isEmpty() && category == null && cats.count { it.isNotBlank() } > 1
        val groups: List<Pair<String?, List<MenuItem?>>> =
            if (grouped) cats.sortedBy { it.isBlank() }.map { c -> c to shown.filter { it.category == c } } + listOf<Pair<String?, List<MenuItem?>>>(null to listOf(null))
            // The custom tile rides at the end of every view, so it is always one tap away.
            else listOf(null to (shown + listOf<MenuItem?>(null)))
        for ((cat, items) in groups) {
            if (grouped && cat != null) {
                val h = TextView(this, null, 0, R.style.GridHeading).apply { text = cat.ifBlank { getString(R.string.other_items) } }
                headings += h
                itemGrid.addView(h, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(if (headings.size == 1) 4 else 12) })
            }
            addTileRows(items, cols, q, firstTopMargin = if (grouped && cat != null) 0 else 8)
        }
        stickyHead.visibility = View.GONE
        itemGrid.post { updateStickyHead() }
    }

    private fun addTileRows(tiles: List<MenuItem?>, cols: Int, q: String, firstTopMargin: Int) {
        tiles.chunked(cols).forEachIndexed { index, rowItems ->
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            for (i in 0 until cols) {
                // MATCH_PARENT in a wrap-content row: every tile takes the
                // height of the tallest, so long names grow the row instead
                // of being cut off.
                val lp = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f).apply {
                    if (i > 0) marginStart = dp(8)
                }
                // An empty slot is a Space, not a View: when the grid is shorter than the screen
                // (fillViewport) a row is offered the rest of the height, and a View at
                // MATCH_PARENT takes all of it, stretching the tile beside it to the bottom. A
                // Space takes none and still lets the row size to its tallest tile.
                val view = when {
                    i >= rowItems.size -> android.widget.Space(this)
                    rowItems[i] == null -> customTile(q)
                    else -> tile(rowItems[i]!!)
                }
                row.addView(view, lp)
            }
            itemGrid.addView(row, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(if (index == 0) firstTopMargin else 8)
            })
        }
    }

    /** Holds the heading of the category scrolled into at the top of the grid. */
    private fun updateStickyHead() {
        val y = gridScroll.scrollY
        val first = headings.firstOrNull()
        // Before layout every heading sits at 0; only once scrolled past the first does one stick.
        if (first == null || first.height == 0 || y <= first.top + itemGrid.top) { stickyHead.visibility = View.GONE; return }
        val current = headings.lastOrNull { it.top + itemGrid.top <= y } ?: run { stickyHead.visibility = View.GONE; return }
        stickyHead.text = current.text
        stickyHead.visibility = View.VISIBLE
    }

    private fun tile(item: MenuItem): View {
        val qty = cart.values.filter { it.itemId == item.id }.sumOf { it.qty }
        val key = priceKey(channel, listing)
        val prices = item.sizesOn(key).map { it.priceOn(key) }.ifEmpty { listOf(item.priceOn(key)) }
        val priceText = if (item.soldOut) getString(R.string.sold_out)
            else if (prices.min() == prices.max()) rs(prices.min()) else "${rs(prices.min())} – ${rs(prices.max())}"

        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(84)
            setPadding(dp(10), dp(10), dp(10), dp(10))
        }
        body.addView(TextView(this).apply {
            text = item.name
            Type.size(this, Type.Role.BODY)
            maxLines = 4
            ellipsize = TextUtils.TruncateAt.END
            setTextColor(getColor(R.color.ink))
            // Room for the badge, so a count never sits on the name.
            if (qty > 0) setPadding(0, 0, dp(18), 0)
        })
        body.addView(TextView(this).apply {
            text = priceText
            Type.size(this, Type.Role.BODY)
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(getColor(if (item.soldOut) R.color.ink_faint else R.color.accent))
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(4)
        })

        return FrameLayout(this).apply {
            setBackgroundResource(if (qty > 0) R.drawable.tile_selected else R.drawable.tile)
            if (item.soldOut) alpha = 0.45f
            setOnClickListener {
                if (item.soldOut) Toast.makeText(this@MainActivity, getString(R.string.toast_sold_out, item.name), Toast.LENGTH_SHORT).show()
                else pick(item)
            }
            // Connected: long-press marks it sold out (or back) on every device of the outlet.
            if (Cloud.connected(this@MainActivity)) setOnLongClickListener { toggleSoldOut(item); true }
            addView(body, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
            if (qty > 0) addView(TextView(this@MainActivity).apply {
                text = qty.toString()
                Type.size(this, Type.Role.LABEL)
                gravity = Gravity.CENTER
                minWidth = dp(22)
                setPadding(dp(6), 0, dp(6), 0)
                setTypeface(typeface, Typeface.BOLD)
                setTextColor(getColor(R.color.on_accent))
                setBackgroundResource(R.drawable.badge)
            }, FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, dp(22), Gravity.TOP or Gravity.END).apply {
                setMargins(0, dp(6), dp(6), 0)
            })
        }
    }

    /** Always at the end of the grid; during a search it offers to ring up what was typed. */
    private fun customTile(q: String): View = TextView(this).apply {
        text = if (q.isEmpty()) getString(R.string.custom_item) else getString(R.string.custom_item_named, q)
        Type.size(this, Type.Role.BODY)
        gravity = Gravity.CENTER
        minHeight = dp(84)
        maxLines = 3
        ellipsize = TextUtils.TruncateAt.END
        setPadding(dp(8), dp(8), dp(8), dp(8))
        setTextColor(getColor(R.color.accent))
        setBackgroundResource(R.drawable.tile_custom)
        setOnClickListener { newCustom(q) }
    }

    /** Sold out, or back, for the whole outlet; a PIN first if the till rules say so. */
    private fun toggleSoldOut(item: MenuItem) {
        AlertDialog.Builder(this)
            .setTitle(item.name)
            .setItems(arrayOf(getString(if (item.soldOut) R.string.mark_in_stock else R.string.mark_sold_out, item.name))) { _, _ ->
                Manager.approve(this, Rules.SOLD_OUT) { approval ->
                    Menu.setSoldOut(this, item.id, !item.soldOut, approval)
                    Sync.kick(this)
                    reloadMenu()
                    Toast.makeText(this, getString(if (item.soldOut) R.string.in_stock_toast else R.string.sold_out_toast, item.name), Toast.LENGTH_SHORT).show()
                }
            }
            .show()
    }

    /** Something that isn't on the menu: a PIN first if the till rules say so. */
    private fun newCustom(prefill: String) {
        Manager.approve(this, Rules.OPEN_ITEMS) { approval ->
            approval?.let(approvals::add)
            editLine(null, prefill)
        }
    }

    /** Single-price items go straight in; the rest ask which size or flavour. */
    private fun pick(item: MenuItem) {
        // On a platform the item may have its own sizes (4 pcs / 8 pcs instead of Half / Full).
        val key = priceKey(channel, listing)
        val sizes = item.sizesOn(key)
        if (sizes.isEmpty()) {
            addLine(item.id, item.id, item.name, item.priceOn(key), null, item.tax)
            return
        }
        // Big buttons, two across, the price under each size: picked with a thumb, mid-rush.
        lateinit var dialog: AlertDialog
        val grid = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(4), dp(20), dp(4)) }
        sizes.chunked(2).forEach { pair ->
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            for (i in 0 until 2) {
                val lp = LinearLayout.LayoutParams(0, dp(68), 1f).apply { if (i > 0) marginStart = dp(10) }
                val v = pair.getOrNull(i)
                if (v == null) { row.addView(View(this), lp); continue }
                row.addView(LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER
                    setBackgroundResource(R.drawable.tile)
                    addView(TextView(this@MainActivity).apply { text = v.label; Type.size(this, Type.Role.AMOUNT); gravity = Gravity.CENTER; setTextColor(getColor(R.color.ink)); maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
                    addView(TextView(this@MainActivity).apply { text = rs(v.priceOn(key)); Type.size(this, Type.Role.BODY); gravity = Gravity.CENTER; setTypeface(typeface, Typeface.BOLD); setTextColor(getColor(R.color.accent)) })
                    setOnClickListener {
                        addLine(item.id + "|" + v.label, item.id, "${item.name} (${v.label})", v.priceOn(key), v.label, item.tax)
                        dialog.dismiss()
                    }
                }, lp)
            }
            grid.addView(row, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(10) })
        }
        dialog = AlertDialog.Builder(this)
            .setTitle(item.name)
            .setView(ScrollView(this).apply { addView(grid) })
            .setNegativeButton(R.string.size_pick_cancel, null)
            .create()
        dialog.show()
    }

    private fun renderCart() {
        cartLines.removeAllViews()
        // Beside the menu the order panel stays put, empty or not; under it, it appears with the first item.
        cartCard.visibility = if (cart.isEmpty() && !wide) View.GONE else View.VISIBLE
        val empty = cart.isEmpty()
        cartEmpty.visibility = if (empty) View.VISIBLE else View.GONE
        listOf<View>(cartScroll, customer, payCash.parent as View, btnCharge.parent as View, btnDiscount, findViewById(R.id.btnRemark), btnBillDay, findViewById(R.id.btnClear), findViewById(R.id.btnCartMore))
            .forEach { it.visibility = if (empty) View.GONE else View.VISIBLE }
        if (empty) {
            cartTitle.visibility = View.VISIBLE
            cartTitle.text = getString(R.string.cart_empty_title)
            discountLine.visibility = View.GONE
            return
        }
        if (inTable) listOf<View>(customer, payCash.parent as View, btnDiscount, btnBillDay, findViewById(R.id.btnCartMore)).forEach { it.visibility = View.GONE }

        for (line in cart.values) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            // Tapping the name opens the line for editing; the second line
            // shows the rate and any note, so an edit is visible at a glance.
            val label = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundResource(R.drawable.row_bg_plain)
                setOnClickListener { editLine(line) }
                // A long press attaches an add-on (extra cheese, a scoop) to this line.
                setOnLongClickListener { addOnFor(line); true }
            }
            label.addView(TextView(this).apply {
                text = line.name
                Type.size(this, Type.Role.TITLE)
                singleLine()
                setTextColor(getColor(R.color.ink))
            })
            label.addView(TextView(this).apply {
                text = listOf(if (line.foc != null) getString(R.string.foc_rate, rs(line.mrp ?: 0.0)) else "@ " + rs(line.price), line.note)
                    .filter { it.isNotBlank() }.joinToString("  ·  ")
                Type.size(this, Type.Role.LABEL)
                singleLine()
                setTextColor(getColor(if (line.note.isBlank()) R.color.ink_faint else R.color.accent))
            })
            row.addView(label, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            val stepDp = if (wide) 36 else 40
            row.addView(stepper("−") { step(line, -1) }, LinearLayout.LayoutParams(dp(stepDp), dp(stepDp)))
            row.addView(TextView(this).apply {
                text = line.qty.toString()
                Type.size(this, Type.Role.AMOUNT)
                gravity = Gravity.CENTER
                setTextColor(getColor(R.color.ink))
            }, LinearLayout.LayoutParams(dp(if (wide) 30 else 36), LinearLayout.LayoutParams.WRAP_CONTENT))
            row.addView(stepper("+") { step(line, 1) }, LinearLayout.LayoutParams(dp(stepDp), dp(stepDp)))
            row.addView(TextView(this).apply {
                text = rs(line.price * line.qty)
                Type.size(this, Type.Role.TITLE)
                gravity = Gravity.END
                setTextColor(getColor(R.color.ink))
            }, LinearLayout.LayoutParams(dp(if (wide) 64 else 76), LinearLayout.LayoutParams.WRAP_CONTENT))
            cartLines.addView(row, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(ROW_DP)))
        }

        offerHint()?.let { cartLines.addView(it) }

        // Grow with the cart up to a few rows, then scroll — past that the
        // menu above would be squeezed to nothing on a phone. Beside the menu, the lines fill the panel.
        val maxRows = if (resources.configuration.screenHeightDp < 700) 3.5f else 5.5f
        cartScroll.layoutParams = if (wide) LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
            else LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp((minOf(cart.size.toFloat(), maxRows) * ROW_DP).toInt()))

        val subtotal = cart.values.sumOf { it.price * it.qty }
        val off = discountAmount(subtotal)
        val total = subtotal - off
        val count = cart.values.sumOf { it.qty }
        discountLine.visibility = if (off > 0) View.VISIBLE else View.GONE
        discountLine.text = getString(R.string.discount_applied, rs(subtotal), rs(off),
            discountPct?.let { " (" + Sales.money(it).removeSuffix(".00") + "%)" } ?: "", discountReason)
        findViewById<TextView>(R.id.btnRemark).text = if (remark.isBlank()) getString(R.string.btn_remark) else getString(R.string.btn_remark_on, remark)
        btnDiscount.text = if (off > 0) getString(R.string.btn_discount_on, rs(off)) else getString(R.string.btn_discount)
        val packingLine = findViewById<TextView>(R.id.packingLine)
        val ch = channel
        packingLine.visibility = if (ch != null && !inTable && cart.isNotEmpty()) View.VISIBLE else View.GONE
        if (ch != null) {
            // From the packing rules (₹10 an order with waffles, ₹6 a snack…), until the cashier sets it.
            if (!packingEdited) packing = Payouts.packingFor(cart.values.map { l -> (menu.find { it.id == l.itemId }?.category ?: "") to l.qty }, Payouts.packingRules(this))
            packingLine.text = getString(if (packingEdited) R.string.packing_line_edited else R.string.packing_line, rs(packing))
            packingLine.setOnClickListener { editPacking() }
        }
        // Beside the menu the panel is narrow, and the Print button already gives the count.
        // "Order · 1 item", or the count alone where that and the actions beside it don't fit
        // on one line (a small phone, large text).
        cartTitle.text = resources.getQuantityString(R.plurals.cart_title, count, count)
        cartTitle.post { if ((cartTitle.layout?.getEllipsisCount(0) ?: 0) > 0) cartTitle.text = resources.getQuantityString(R.plurals.n_items, count, count) }
        cartTitle.visibility = if (wide) View.INVISIBLE else View.VISIBLE
        if (inTable) {
            btnCharge.text = resources.getQuantityString(R.plurals.btn_send_kitchen, count, count)
            discountLine.visibility = View.GONE
            return
        }
        val day = billDay
        btnCharge.text = when {
            channel != null -> getString(R.string.btn_send_channel, listing?.name ?: Channels.label(this, channel), count, rs(total))
            day == null -> getString(R.string.btn_charge, count, rs(total))
            else -> getString(R.string.btn_charge_past, count, rs(total), shortDay(day))
        }
        renderPayment()
        btnBillDay.text = if (day == null) getString(R.string.bill_day_today) else getString(R.string.bill_day_past, shortDay(day))
        // Shown only once the bill is for another day, so it can't be missed or tapped by accident.
        btnBillDay.visibility = if (day == null) View.GONE else View.VISIBLE
        btnBillDay.setTextColor(getColor(if (day == null) R.color.ink_soft else R.color.accent))
        btnBillDay.compoundDrawableTintList = android.content.res.ColorStateList.valueOf(getColor(if (day == null) R.color.ink_soft else R.color.accent))
    }

    private fun stepper(label: String, onClick: () -> Unit) = Button(this).apply {
        text = label
        textSize = 18f
        setPadding(0, 0, 0, 0)
        minWidth = 0; minimumWidth = 0; minHeight = 0; minimumHeight = 0
        isAllCaps = false
        setTextColor(getColor(R.color.ink))
        setBackgroundResource(R.drawable.btn_secondary)
        setOnClickListener { onClick() }
    }

    private fun renderPayment() {
        // A platform's order: the platform is paid, so no Cash/UPI/Credit; the box takes its order number.
        val ch = channel
        (payCash.parent as View).visibility = if (ch != null || inTable || cart.isEmpty()) View.GONE else View.VISIBLE
        findViewById<View>(R.id.orderTypeRow).visibility = if (ch != null || inTable || cart.isEmpty()) View.GONE else View.VISIBLE
        listOf(R.id.typeDineIn to OrderType.DINE_IN, R.id.typeTakeaway to OrderType.TAKEAWAY).forEach { (id, type) ->
            val b = findViewById<Button>(id)
            val on = orderType == type
            b.text = (if (on) "✓ " else "") + OrderType.label(this, type)
            b.setBackgroundResource(if (on) R.drawable.btn_primary else R.drawable.btn_secondary)
            b.setTextColor(getColor(if (on) R.color.on_accent else R.color.ink))
        }
        findViewById<View>(R.id.btnSave).visibility = if (ch != null || inTable || cart.isEmpty()) View.GONE else View.VISIBLE
        if (ch != null) {
            customer.hint = getString(R.string.channel_order_hint, Channels.label(this, ch))
            customer.setAdapter(null)
            return
        }
        customer.hint = getString(if (payment == CREDIT) R.string.hint_customer_credit else R.string.hint_customer)
        listOf(Triple(payCash, "CASH", R.string.pay_cash), Triple(payUpi, "UPI", R.string.pay_upi), Triple(payCredit, CREDIT, R.string.pay_credit),
            Triple(findViewById<Button>(R.id.paySplit), SPLIT, R.string.pay_split)).forEach { (b, mode, label) ->
            val on = payment == mode
            // Chosen is shown by a tick as well as the colour.
            b.text = (if (on) "✓ " else "") + getString(label)
            b.setBackgroundResource(if (on) R.drawable.btn_primary else R.drawable.btn_secondary)
            b.setTextColor(if (on) getColor(R.color.on_accent) else getColor(R.color.ink))
        }
    }

    // ── Actions ───────────────────────────────────────────────────────

    private fun addLine(key: String, itemId: String?, name: String, price: Double, variant: String?, tax: Double?) {
        cart.getOrPut(key) { CartLine(key, itemId, name, price, 0, variant = variant, tax = tax, basePrice = price) }.qty += 1
        renderGrid()
        renderCart()
    }

    private fun step(line: CartLine, delta: Int) {
        line.qty += delta
        if (line.qty <= 0) {
            // Gone at once, with an Undo for a slip of the thumb.
            cart.remove(line.key)
            Feedback.bar(this, getString(R.string.line_removed, line.name), getString(R.string.btn_undo)) {
                line.qty = 1
                cart[line.key] = line
                renderGrid()
                renderCart()
            }
        }
        if (cart.isEmpty()) billDay = null
        renderGrid()
        renderCart()
    }

    /** Clear the whole order at once, with an Undo rather than an "Are you sure?". */
    private fun clearWithUndo() {
        val lines = cart.values.map { it }
        val qtys = lines.map { it.qty }
        val keepApprovals = approvals.toList()
        val day = billDay; val pct = discountPct; val flat = discountFlat; val why = discountReason; val note = remark
        val name = customer.text.toString(); val pay = payment; val ch = channel
        clearCart()
        Feedback.bar(this, getString(R.string.cart_cleared), getString(R.string.btn_undo)) {
            lines.forEachIndexed { i, l -> l.qty = qtys[i]; cart[l.key] = l }
            approvals.addAll(keepApprovals)
            billDay = day; discountPct = pct; discountFlat = flat; discountReason = why; remark = note
            customer.setText(name); payment = pay
            if (ch != null) { channel = ch; renderSource() }
            renderPayment()
            renderGrid()
            renderCart()
        }
    }

    /** Special instructions for the whole order: blank clears them. */
    private fun editRemark() {
        val field = EditText(this).apply {
            setText(remark)
            hint = getString(R.string.hint_remark)
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE
            setSelection(text.length)
        }
        val pad = dp(20)
        val box = LinearLayout(this).apply { setPadding(pad, pad / 2, pad, 0); addView(field, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)) }
        AlertDialog.Builder(this)
            .setTitle(R.string.remark_title)
            .setView(box)
            .setPositiveButton(R.string.btn_save) { _, _ -> remark = field.text.toString().trim().take(200); renderCart() }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
        field.requestFocus()
    }

    /** The order panel's rare actions. */
    private fun cartMore() {
        AlertDialog.Builder(this)
            .setItems(arrayOf(getString(R.string.cart_more_day), getString(R.string.cart_more_freebie), getString(R.string.cart_more_make_free))) { _, which ->
                when (which) {
                    0 -> pickBillDay()
                    1 -> pickFreebie()
                    2 -> makeFree()
                }
            }
            .show()
    }

    // ── Add-ons and freebies ─────────────────────────────────────────

    /** The bill an offer is judged on: the paid lines, after the discount. */
    private fun billForOffers(): Double {
        val paid = cart.values.filter { it.foc == null }.sumOf { it.price * it.qty }
        return paid - discountAmount(cart.values.sumOf { it.price * it.qty })
    }

    private fun offerChannel(): String? = if (inTable) null else channel

    /** The first offer this bill has reached and not yet taken, as a line to tap; null if none. */
    private fun offerHint(): View? {
        // A table bill is settled later, from the table: freebies go on at the till.
        if (inTable) return null
        val taken = cart.values.mapNotNull { it.foc }.toSet()
        val offer = Offers.forOrder(this, offerChannel(), billForOffers()).firstOrNull { (o, ok) -> ok && o.name !in taken }?.first ?: return null
        if (menu.none { it.id == offer.itemId }) return null
        return TextView(this).apply {
            text = getString(R.string.offer_hint, offer.name)
            Type.size(this, Type.Role.BODY)
            setTextColor(getColor(R.color.accent))
            setBackgroundResource(R.drawable.row_bg_plain)
            setPadding(0, dp(10), 0, dp(10))
            setOnClickListener { addFreebie(offer) }
        }
    }

    /** More → Freebie: every offer that runs here, the ones this bill hasn't reached marked with what they need. */
    private fun pickFreebie() {
        val offers = Offers.forOrder(this, offerChannel(), billForOffers()).filter { (o, _) -> menu.any { it.id == o.itemId } }
        if (offers.isEmpty()) {
            Toast.makeText(this, getString(R.string.no_offers), Toast.LENGTH_LONG).show()
            return
        }
        val bill = billForOffers()
        AlertDialog.Builder(this)
            .setTitle(R.string.cart_more_freebie)
            .setItems(offers.map { (o, ok) -> if (ok) o.name else getString(R.string.offer_needs, o.name, rs(o.minBill - bill)) }.toTypedArray()) { _, which ->
                val (o, ok) = offers[which]
                // Below the offer's bill: the manager says so, as for any price cut.
                if (ok) addFreebie(o) else Manager.approve(this, Rules.PRICE_EDIT) { approval -> approval?.let(approvals::add); addFreebie(o) }
            }
            .show()
    }

    private fun addFreebie(o: Offers.Offer) {
        val item = menu.find { it.id == o.itemId } ?: return
        val key = priceKey(channel, listing)
        val worth = o.variant?.let { v -> item.sizesOn(key).find { it.label == v }?.priceOn(key) } ?: item.priceOn(key)
        val name = item.name + (o.variant?.let { " ($it)" } ?: "")
        val lineKey = "foc:" + o.id
        val line = cart.getOrPut(lineKey) {
            CartLine(lineKey, item.id, getString(R.string.foc_name, name), 0.0, 0, note = o.name, variant = o.variant, tax = item.tax,
                basePrice = 0.0, foc = o.name, mrp = worth)
        }
        line.qty += 1
        renderGrid()
        renderCart()
    }

    /** More → Make an item free: any paid line, with the reason on record. */
    private fun makeFree() {
        val lines = cart.values.filter { it.foc == null && it.price > 0 }
        if (lines.isEmpty()) return
        AlertDialog.Builder(this)
            .setTitle(R.string.make_free_title)
            .setItems(lines.map { "${it.qty} × ${it.name}   ${rs(it.price * it.qty)}" }.toTypedArray()) { _, which ->
                val line = lines[which]
                Dialogs.askReason(this, getString(R.string.make_free_confirm, line.name), getString(R.string.make_free_ok)) { reason ->
                    Manager.approve(this, Rules.PRICE_EDIT) { approval ->
                        approval?.let(approvals::add)
                        line.mrp = line.price
                        line.price = 0.0
                        line.basePrice = 0.0
                        line.foc = reason
                        line.name = getString(R.string.foc_name, line.name)
                        renderGrid()
                        renderCart()
                    }
                }
            }
            .show()
    }

    /** A long press on a line: pick an add-on from the menu's add-on categories; it goes in just below, for that item. */
    private fun addOnFor(parent: CartLine) {
        if (parent.key.startsWith("addon:")) return
        val key = priceKey(channel, listing)
        val choices = menu.filter { Offers.isAddOnCategory(it.category) }.flatMap { item ->
            val sizes = item.sizesOn(key)
            if (sizes.isEmpty()) listOf(Triple(item, null as String?, item.priceOn(key)))
            else sizes.map { Triple(item, it.label as String?, it.priceOn(key)) }
        }
        if (choices.isEmpty()) {
            Toast.makeText(this, getString(R.string.no_addons), Toast.LENGTH_LONG).show()
            return
        }
        AlertDialog.Builder(this)
            .setTitle(getString(R.string.addon_title, parent.name))
            .setItems(choices.map { (i, v, p) -> i.name + (v?.let { " ($it)" } ?: "") + "   " + rs(p) }.toTypedArray()) { _, which ->
                val (item, v, price) = choices[which]
                val lineKey = "addon:" + parent.key + ":" + item.id + (v?.let { ":$it" } ?: "")
                val existing = cart[lineKey]
                if (existing != null) existing.qty += 1
                else {
                    val line = CartLine(lineKey, item.id, "+ " + item.name + (v?.let { " ($it)" } ?: ""), price, 1,
                        note = getString(R.string.addon_for, parent.name), variant = v, tax = item.tax, basePrice = price)
                    // Just below its item (and any add-ons it already has), so the kitchen reads them together.
                    val entries = cart.entries.map { it.key to it.value }
                    val after = entries.indexOfLast { (k, _) -> k == parent.key || k.startsWith("addon:" + parent.key + ":") }
                    cart.clear()
                    entries.forEachIndexed { i, (k, l) -> cart[k] = l; if (i == after) cart[lineKey] = line }
                    if (after < 0) cart[lineKey] = line
                }
                renderGrid()
                renderCart()
            }
            .show()
    }

    /**
     * Edit a line of the bill being rung up — name, rate, quantity, a note for
     * the kitchen — or, with null, add something that is not on the menu.
     */
    private fun editLine(line: CartLine?, prefill: String = "") {
        val form = layoutInflater.inflate(R.layout.dialog_line, null)
        val name = form.findViewById<EditText>(R.id.lineName)
        val price = form.findViewById<EditText>(R.id.linePrice)
        val qty = form.findViewById<EditText>(R.id.lineQty)
        val note = form.findViewById<EditText>(R.id.lineNote)
        name.setText(line?.name ?: prefill)
        price.setText(line?.let { Sales.money(it.price).removeSuffix(".00") } ?: "")
        qty.setText((line?.qty ?: 1).toString())
        note.setText(line?.note ?: "")

        // Custom items can be kept on the menu, so they are not typed in again next time.
        // Connected, the menu is the account's: saving to it needs an owner's or manager's PIN.
        val custom = line == null || line.itemId == null
        val saveBox = form.findViewById<CheckBox>(R.id.lineSaveToMenu)
        val saveCategory = form.findViewById<AutoCompleteTextView>(R.id.lineCategory)
        form.findViewById<View>(R.id.saveBlock).visibility = if (custom) View.VISIBLE else View.GONE
        saveCategory.setAdapter(ArrayAdapter(this, android.R.layout.simple_dropdown_item_1line, Menu.categories(this)))
        saveCategory.setText(category ?: "")
        saveBox.setOnCheckedChangeListener { _, on -> saveCategory.visibility = if (on) View.VISIBLE else View.GONE }

        val builder = AlertDialog.Builder(this)
            .setTitle(if (line == null) R.string.custom_item_title else R.string.edit_line)
            .setView(form)
            .setPositiveButton(R.string.btn_save, null)
            .setNegativeButton(android.R.string.cancel, null)
        if (line != null) builder.setNeutralButton(R.string.btn_remove) { _, _ -> step(line, -line.qty) }
        val dialog = builder.create()
        dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
        dialog.show()

        // Wired after show() so a bad value keeps the dialog open with what was typed.
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val n = name.text.toString().trim()
            val p = price.text.toString().trim().toDoubleOrNull()
            val q = qty.text.toString().trim().toIntOrNull()
            fun apply(p: Double, q: Int) {
                val target = line ?: CartLine("custom-" + Menu.newId(), null, n, p, 0).also { cart[it.key] = it }
                target.name = n
                target.price = p
                target.qty = q
                target.note = note.text.toString().trim()
                if (q == 0) cart.remove(target.key)
                dialog.dismiss()
                if (custom && saveBox.isChecked) {
                    val cat = saveCategory.text.toString().trim()
                    // Connected, the menu is the account's: whoever saves to it unlocks first.
                    if (Cloud.connected(this)) Manager.unlock(this) { target.itemId = saveToMenu(n, p, cat); reloadMenu() }
                    else { target.itemId = saveToMenu(n, p, cat); reloadMenu() }
                }
                renderGrid()
                renderCart()
            }
            when {
                n.isEmpty() -> name.error = getString(R.string.err_name)
                p == null || p < 0 -> price.error = getString(R.string.err_price)
                q == null || q < 0 -> qty.error = getString(R.string.err_qty)
                // A menu item at a price other than the menu's: a PIN first if the till rules say so.
                line?.basePrice != null && p != line.price && p != line.basePrice -> Manager.approve(this, Rules.PRICE_EDIT) { approval ->
                    approval?.let(approvals::add)
                    apply(p, q)
                }
                else -> apply(p, q)
            }
        }
        // A custom item named from the search box only needs its price.
        (if (line == null && prefill.isEmpty()) name else price).requestFocus()
    }

    /**
     * Adds a custom item to the menu, or updates the price of a single-price
     * item of the same name, so the same dish is never on the menu twice.
     * Returns its menu id.
     */
    private fun saveToMenu(name: String, price: Double, cat: String): String {
        val same = Menu.all(this).find { it.name.equals(name, ignoreCase = true) && it.variants.isEmpty() }
        val item = MenuItem(same?.id ?: Menu.newId(), name, price, cat.ifBlank { same?.category ?: "" })
        Menu.upsert(this, item)
        Toast.makeText(this, getString(R.string.toast_saved_to_menu, name), Toast.LENGTH_SHORT).show()
        return item.id
    }

    /** This order's packing charge, as the platform's order shows it; the platform's usual one is in its payout terms. */
    private fun editPacking() {
        val field = EditText(this).apply {
            inputType = android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL
            setText(Sales.money(packing).removeSuffix(".00"))
            selectAll()
        }
        val pad = dp(24)
        val d = AlertDialog.Builder(this)
            .setTitle(R.string.packing_title)
            .setView(LinearLayout(this).apply { setPadding(pad, dp(8), pad, 0); addView(field, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)) })
            .setPositiveButton(R.string.btn_apply, null)
            .setNegativeButton(android.R.string.cancel, null)
            .apply { if (packingEdited) setNeutralButton(R.string.btn_packing_auto) { _, _ -> packingEdited = false; renderCart() } }
            .create()
        d.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
        d.show()
        field.requestFocus()
        d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val v = field.text.toString().trim().ifEmpty { "0" }.toDoubleOrNull()
            if (v == null || v < 0) { field.error = getString(R.string.err_price); return@setOnClickListener }
            packing = Math.round(v * 100) / 100.0
            packingEdited = true
            d.dismiss()
            renderCart()
        }
    }

    private fun discountAmount(subtotal: Double): Double {
        val raw = discountPct?.let { subtotal * it / 100 } ?: discountFlat
        return Math.round(raw.coerceIn(0.0, subtotal) * 100) / 100.0
    }

    /** Percent or rupees off the whole bill. Setting it to 0 removes it. */
    private fun editDiscount() {
        val form = layoutInflater.inflate(R.layout.dialog_discount, null)
        val kind = form.findViewById<RadioGroup>(R.id.discKind)
        val value = form.findViewById<EditText>(R.id.discValue)
        val preview = form.findViewById<TextView>(R.id.discPreview)
        val reason = form.findViewById<EditText>(R.id.discReason)
        val subtotal = cart.values.sumOf { it.price * it.qty }
        if (discountPct == null && discountFlat > 0) kind.check(R.id.discRupees)
        val current = discountPct ?: discountFlat.takeIf { it > 0 }
        if (current != null) value.setText(Sales.money(current).removeSuffix(".00"))
        reason.setText(discountReason)

        fun off(): Double? {
            val v = value.text.toString().trim().ifEmpty { "0" }.toDoubleOrNull() ?: return null
            if (v < 0) return null
            return if (kind.checkedRadioButtonId == R.id.discPercent) {
                if (v > 100) null else subtotal * v / 100
            } else if (v > subtotal) null else v
        }
        fun refresh() {
            val o = off()
            preview.text = if (o == null) getString(R.string.err_discount)
                else getString(R.string.disc_preview, rs(subtotal), rs(Math.round(o * 100) / 100.0), rs(subtotal - Math.round(o * 100) / 100.0))
        }
        value.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) = refresh()
        })
        kind.setOnCheckedChangeListener { _, _ -> refresh() }
        refresh()

        val dialog = AlertDialog.Builder(this)
            .setTitle(R.string.title_discount)
            .setView(form)
            .setPositiveButton(R.string.btn_apply, null)
            .setNegativeButton(android.R.string.cancel, null)
            .setNeutralButton(R.string.btn_remove) { _, _ ->
                discountPct = null; discountFlat = 0.0; discountReason = ""
                renderCart()
            }
            .create()
        dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
        dialog.show()
        value.requestFocus()
        value.selectAll()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val o = off()
            val v = value.text.toString().trim().ifEmpty { "0" }.toDoubleOrNull()
            if (o == null || v == null) { value.error = getString(R.string.err_discount); return@setOnClickListener }
            fun apply() {
                if (kind.checkedRadioButtonId == R.id.discPercent) { discountPct = v; discountFlat = 0.0 }
                else { discountPct = null; discountFlat = v }
                discountReason = reason.text.toString().trim()
                if (v == 0.0) { discountPct = null; discountFlat = 0.0; discountReason = "" }
                dialog.dismiss()
                renderCart()
            }
            // Over the limit in the till rules: a PIN first.
            if (Rules.discountNeedsPin(this, o, subtotal)) Manager.approve(this, Rules.DISCOUNT) { approval ->
                approval?.let { approvals.removeAll { a -> a.action == Rules.DISCOUNT }; approvals.add(it) }
                apply()
            } else apply()
        }
    }

    private fun clearCart() {
        cart.clear()
        approvals.clear()
        billDay = null
        discountPct = null
        discountFlat = 0.0
        discountReason = ""
        remark = ""
        customer.setText("")
        search.setText("")
        payment = "CASH"
        packing = 0.0
        packingEdited = false
        orderType = OrderType.counterDefault(this)
        if (channel != null) { channel = null; listing = null; renderSource(); reloadCustomers() }
        renderPayment()
        renderGrid()
        renderCart()
    }

    /** `printSlips = false` records the sale and skips both slips; Sales can print it later. */
    private fun charge(printSlips: Boolean, split: Map<String, Double>? = null) {
        if (cart.isEmpty()) return
        if (inTable) { sendRound(); return }
        val name = customer.text.toString().trim()
        val ch = channel
        if (ch == null && payment == CREDIT && name.isEmpty()) {
            // A credit bill with no name could never be collected.
            customer.error = getString(R.string.err_credit_name)
            customer.requestFocus()
            return
        }
        // Part cash, part UPI: how much of the final total came in cash, asked once the bill is complete.
        if (ch == null && payment == SPLIT && split == null) {
            val sub = cart.values.sumOf { it.price * it.qty }
            SplitPay.ask(this, sub - discountAmount(sub)) { parts -> charge(printSlips, parts) }
            return
        }
        // The cart may have shrunk since the discount was approved: a bigger share of the bill needs its own PIN.
        val subtotalNow = cart.values.sumOf { it.price * it.qty }
        if (Rules.discountNeedsPin(this, discountAmount(subtotalNow), subtotalNow) && approvals.none { it.action == Rules.DISCOUNT }) {
            Manager.approve(this, Rules.DISCOUNT) { approval ->
                approval?.let(approvals::add)
                if (approval != null || !Rules.needsPin(this, Rules.DISCOUNT)) charge(printSlips, split)
            }
            return
        }
        val day = billDay
        val now: Long
        val token: Int
        // Tokens count per phone (other phones' bills are in Sales too, under their own letters).
        val letter = Cloud.letter(this)
        if (day == null) {
            // Parchi Cloud's clock when connected, so a phone with a wrong clock still files today as today.
            now = Cloud.now(this)
            // A bill moved onto today in Sales may already hold the next number.
            val today = SimpleDateFormat("yyyyMMdd", Locale.US).format(Date(now))
            token = Prefs.nextToken(this, atLeast = Sales.maxToken(this, today, "", letter) + 1)
        } else {
            // Today's clock time on the missed day, so the bills keep the order
            // they were entered in. Tokens carry on from that day's last one and
            // leave today's counter alone.
            val clock = Calendar.getInstance().apply { timeInMillis = Cloud.now(this@MainActivity) }
            now = Calendar.getInstance().apply {
                timeInMillis = day
                set(Calendar.HOUR_OF_DAY, clock.get(Calendar.HOUR_OF_DAY))
                set(Calendar.MINUTE, clock.get(Calendar.MINUTE))
                set(Calendar.SECOND, clock.get(Calendar.SECOND))
            }.timeInMillis
            val dayKey = SimpleDateFormat("yyyyMMdd", Locale.US).format(Date(now))
            token = Sales.maxToken(this, dayKey, "", letter) + 1
        }
        val me = Cloud.me(this)
        val uid = UUID.randomUUID().toString()
        val sale = Sale(
            uid = uid,
            approvals = approvals.map { ApprovalNote.from(it.toJson(uid)) },
            id = Sales.billId(now, letter, token),
            token = token,
            letter = letter,
            time = now,
            updatedAt = Cloud.now(this),
            deviceId = me?.deviceId,
            origin = me?.name ?: "",
            customerId = if (ch == null && payment == CREDIT) Customers.ensure(this, name) else null,
            // The platform invoices its customer (GST is paid through it), so a platform's order takes no shop invoice number.
            invoiceNo = if (ch != null) null else Cloud.nextInvoice(this, SimpleDateFormat("yyyyMMdd", Locale.US).format(Date(now))),
            channel = ch,
            channelOrderId = if (ch != null) name.take(40).ifEmpty { null } else null,
            lines = cart.values.map {
                SaleLine(it.name, it.price, it.qty, it.note, itemId = it.itemId, variant = it.variant, custom = it.itemId == null, taxRate = it.tax, foc = it.foc, mrp = it.mrp)
            },
            payment = if (ch != null) ONLINE else payment,
            split = if (ch == null && payment == SPLIT) split.orEmpty() else emptyMap(),
            customer = if (ch != null) "" else name,
            discount = discountAmount(cart.values.sumOf { it.price * it.qty }),
            discountReason = discountReason,
            remark = remark,
            orderType = if (ch != null) OrderType.DELIVERY else orderType,
            packing = if (ch != null) packing else 0.0,
            listing = if (ch != null) listing?.id else null,
            listingName = if (ch != null) listing?.name else null,
        )
        try {
            Sales.record(this, sale)
        } catch (e: Exception) {
            // Nothing printed and the cart is untouched, so the sale can simply be retried.
            AlertDialog.Builder(this)
                .setMessage(getString(R.string.save_failed, e.message ?: ""))
                .setPositiveButton(android.R.string.ok, null)
                .show()
            return
        }
        clearCart()
        Sync.kick(this)
        // Done, in a glance: a buzz and a tone, and the token and amount along the bottom.
        Feedback.sale(btnCharge)
        if (ch != null) {
            // The kitchen needs to make it; the platform gives the customer its own invoice.
            Feedback.bar(this, getString(R.string.channel_sent, Channels.label(this, ch) + (sale.listingName?.let { " · $it" } ?: ""), sale.label, rs(sale.total)), ms = 3_500)
            print(sale, bill = false, parchi = true)
            return
        }
        if (sale.onCredit) {
            Feedback.bar(this, getString(R.string.toast_on_credit, sale.customer, rs(Ledger.balance(this, sale.customer))), ms = 6_000)
        }
        if (!printSlips) {
            if (!sale.onCredit) Feedback.bar(this, getString(R.string.toast_sale_saved, sale.label, rs(sale.total)))
            return
        }
        if (!sale.onCredit) Feedback.bar(this, getString(R.string.toast_printing, sale.label, rs(sale.total)), ms = 3_500)
        print(sale)
    }

    /**
     * The cart goes to the kitchen as the table's next round (the table's first opens its
     * order), its slip prints on the kitchen printer, and the device goes back to the tables.
     */
    private fun sendRound() {
        val id = tableId ?: return
        val table = Tables.tables(this, includeOff = true).find { it.id == id } ?: return
        val lines = cart.values.map { Tables.Line(it.name, it.price, it.qty, it.note, it.itemId, it.variant, it.itemId == null, it.tax) }
        val (order, round) = Store.tx(this) {
            val o = tableOrderId?.let { Tables.order(this, it) }?.takeIf { it.status != Tables.CANCELLED } ?: Tables.open(this, table, tableCovers)
            o to Tables.send(this, o.id, lines, approvals.toList(), remark)
        }
        tableOrderId = order.id
        val no = Tables.rounds(this, setOf(order.id)).count { r -> r.lines.any { it.qty > 0 } }
        val name = tableName.ifBlank { table.name }
        Printer.round(this, name, round, no, order.covers) { err ->
            if (err != null && !isFinishing) Toast.makeText(this, getString(R.string.kitchen_print_failed, name, err), Toast.LENGTH_LONG).show()
        }
        Toast.makeText(this, getString(R.string.sent_to_kitchen, name, no), Toast.LENGTH_SHORT).show()
        clearCart()
        Sync.kick(this)
        exitTable()
    }

    /** Bill and parchi go to their own printers; Retry reprints only what failed. */
    private fun print(sale: Sale, bill: Boolean = true, parchi: Boolean = Prefs.shop(this).printParchi) {
        Printer.sale(this, sale, bill, parchi) { failed ->
            if (failed.isEmpty() || isFinishing) return@sale
            val why = failed.joinToString("\n") {
                getString(R.string.slip_failed, getString(if (it.slip == Slip.BILL) R.string.slip_bill else R.string.slip_parchi), it.printer, it.reason)
            }
            AlertDialog.Builder(this)
                .setTitle(getString(R.string.print_failed_title, sale.label))
                .setMessage(getString(R.string.print_failed_body, why))
                .setPositiveButton(R.string.btn_retry) { _, _ ->
                    print(sale, bill = failed.any { it.slip == Slip.BILL }, parchi = failed.any { it.slip == Slip.PARCHI })
                }
                .setNegativeButton(R.string.btn_later, null)
                .show()
        }
    }

    // ── Helpers ───────────────────────────────────────────────────────

    private fun query(): String = search.text.toString().trim()

    private fun pickBillDay() {
        val c = Calendar.getInstance()
        DatePickerDialog(this, { _, y, m, d ->
            chooseBillDay(Calendar.getInstance().apply { clear(); set(y, m, d) }.timeInMillis)
        }, c.get(Calendar.YEAR), c.get(Calendar.MONTH), c.get(Calendar.DAY_OF_MONTH)).apply {
            datePicker.maxDate = c.timeInMillis
        }.show()
    }

    /** A day picked for a missed bill: a past one needs a PIN first if the till rules say so. */
    private fun chooseBillDay(time: Long) {
        val today = SimpleDateFormat("yyyyMMdd", Locale.US).format(Date())
        if (SimpleDateFormat("yyyyMMdd", Locale.US).format(Date(time)) >= today) { setBillDay(null); return }
        Manager.approve(this, Rules.BACK_DATE) { approval ->
            approval?.let { approvals.removeAll { a -> a.action == Rules.BACK_DATE }; approvals.add(it) }
            setBillDay(time)
        }
    }

    /** Null, or any time today, goes back to billing now. */
    private fun setBillDay(time: Long?) {
        val today = SimpleDateFormat("yyyyMMdd", Locale.US).format(Date())
        val wasPast = billDay != null
        billDay = time?.takeIf { SimpleDateFormat("yyyyMMdd", Locale.US).format(Date(it)) < today }?.let {
            Calendar.getInstance().apply {
                timeInMillis = it
                set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
            }.timeInMillis
        }
        val day = billDay
        if (day != null) Toast.makeText(this, getString(R.string.toast_bill_day, shortDay(day)), Toast.LENGTH_LONG).show()
        else if (wasPast) Toast.makeText(this, R.string.toast_bill_day_today, Toast.LENGTH_SHORT).show()
        renderCart()
    }

    private fun shortDay(t: Long): String = SimpleDateFormat("EEE d MMM", Locale.getDefault()).format(Date(t))

    private fun TextView.singleLine() {
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    companion object {
        private const val ROW_DP = 48
        private const val SYNC_EVERY_MS = 5 * 60 * 1000L
        /** Midnight of a past day to bill, from Sales' "add a missed bill". */
        const val EXTRA_BILL_DAY = "billDay"
        /** Table mode: the table, its name, its running order (if any) and guests counted when seating. */
        const val EXTRA_TABLE = "table"
        const val EXTRA_TABLE_NAME = "tableName"
        const val EXTRA_ORDER = "order"
        const val EXTRA_COVERS = "covers"
        private const val PREF_MODE = "till.mode"
        const val MODE_TABLES = "tables"
        const val MODE_COUNTER = "counter"

        /** Opens the till for [table]'s next round (the order may not exist yet). */
        fun forTable(c: android.content.Context, table: Tables.Table, orderId: String?, covers: Int?): Intent =
            Intent(c, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra(EXTRA_TABLE, table.id).putExtra(EXTRA_TABLE_NAME, table.name)
                .putExtra(EXTRA_ORDER, orderId).putExtra(EXTRA_COVERS, covers ?: 0)

        /** The device stays on the counter from now on (Back or Counter on the tables grid). */
        fun counterMode(c: android.content.Context) = Prefs.p(c).edit().putString(PREF_MODE, MODE_COUNTER).apply()

        /** Whole rupees without the ".00" — the screen is read at a glance — grouped the Indian way: ₹1,23,456. */
        fun rs(n: Double): String {
            val plain = if (n == Math.floor(n)) n.toLong().toString() else String.format(Locale.US, "%.2f", n)
            val neg = plain.startsWith("-")
            val digits = plain.removePrefix("-")
            val whole = digits.substringBefore('.')
            val frac = digits.substringAfter('.', "")
            val grouped = if (whole.length <= 3) whole else {
                val head = whole.dropLast(3)
                head.reversed().chunked(2).joinToString(",").reversed() + "," + whole.takeLast(3)
            }
            return (if (neg) "-" else "") + "₹" + grouped + (if (frac.isNotEmpty()) ".$frac" else "")
        }
    }
}

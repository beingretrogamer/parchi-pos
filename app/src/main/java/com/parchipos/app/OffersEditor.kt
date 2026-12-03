package com.parchipos.app

import android.app.Activity
import android.app.AlertDialog
import android.text.InputType
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

/**
 * Menu → Offers & freebies: the list of freebie offers, and the form for one.
 * Each offer is a free item (and size), the bill it needs and where it runs;
 * switch one off when the offer ends rather than deleting it.
 */
class OffersEditor(private val a: Activity) {

    fun list() {
        val offers = Offers.all(a)
        val menu = Menu.all(a).associateBy { it.id }
        val rows = offers.map { o ->
            val item = menu[o.itemId]?.name?.let { it + (o.variant?.let { v -> " ($v)" } ?: "") } ?: "?"
            a.getString(R.string.offer_row, o.name, item,
                (if (o.minBill > 0) a.getString(R.string.offer_row_min, MainActivity.rs(o.minBill)) else "") +
                    " · " + whereLabel(o.channel)) + if (o.active) "" else a.getString(R.string.offer_row_off)
        }
        val b = AlertDialog.Builder(a).setTitle(R.string.offers_title)
            .setPositiveButton(R.string.offer_add) { _, _ -> edit(null) }
            .setNegativeButton(android.R.string.cancel, null)
        if (offers.isEmpty()) b.setMessage(R.string.offers_empty)
        else b.setItems(rows.toTypedArray()) { _, which -> edit(offers[which]) }
        b.show()
    }

    private fun whereLabel(ch: String?): String = when (ch) {
        null -> a.getString(R.string.offer_where_all)
        Offers.COUNTER -> a.getString(R.string.offer_where_counter)
        else -> Channels.label(a, ch)
    }

    private fun edit(o: Offers.Offer?) {
        val pad = (20 * a.resources.displayMetrics.density).toInt()
        val box = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; setPadding(pad, pad / 2, pad, 0) }
        fun label(id: Int) = box.addView(TextView(a, null, 0, R.style.FieldLabel).apply { text = a.getString(id) })

        label(R.string.offer_label_name)
        val name = EditText(a).apply { setText(o?.name ?: ""); inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES }
        box.addView(name)

        // The free item: every menu item and size, picked from a list.
        val choices = Menu.all(a).flatMap { item ->
            if (item.variants.isEmpty()) listOf(item to null as String?) else item.variants.map { item to it.label as String? }
        }
        var picked: Pair<String, String?>? = o?.let { it.itemId to it.variant }
        label(R.string.offer_label_item)
        val itemBtn = TextView(a).apply {
            setPadding(0, pad / 2, 0, pad / 2)
            setTextColor(a.getColor(R.color.accent))
            textSize = 16f
        }
        fun showPicked() {
            itemBtn.text = picked?.let { (id, v) -> choices.find { it.first.id == id && it.second == v }?.let { (i, vv) -> i.name + (vv?.let { " ($it)" } ?: "") } }
                ?: a.getString(R.string.offer_pick_item)
        }
        showPicked()
        itemBtn.setOnClickListener {
            AlertDialog.Builder(a).setTitle(R.string.offer_pick_item)
                .setItems(choices.map { (i, v) -> i.name + (v?.let { " ($it)" } ?: "") + "   " + MainActivity.rs(v?.let { l -> i.variants.find { it.label == l }?.price } ?: i.price) }.toTypedArray()) { _, w ->
                    picked = choices[w].first.id to choices[w].second
                    if (name.text.isBlank()) name.setText("Free " + choices[w].first.name)
                    showPicked()
                }.show()
        }
        box.addView(itemBtn)

        label(R.string.offer_label_min)
        val min = EditText(a).apply {
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
            setText(o?.minBill?.takeIf { it > 0 }?.let { Sales.money(it).removeSuffix(".00") } ?: "")
        }
        box.addView(min)

        label(R.string.offer_label_where)
        val places = listOf(null, Offers.COUNTER) + Channels.available(a).filter { it != Channels.OTHER }
        val group = RadioGroup(a)
        places.forEachIndexed { i, ch ->
            group.addView(RadioButton(a).apply { id = 1000 + i; text = whereLabel(ch); setTextColor(a.getColor(R.color.ink)) })
        }
        group.check(1000 + places.indexOf(o?.channel).coerceAtLeast(0))
        box.addView(group)

        val active = CheckBox(a).apply { text = a.getString(R.string.offer_label_active); isChecked = o?.active ?: true; setTextColor(a.getColor(R.color.ink)) }
        box.addView(active)

        val b = AlertDialog.Builder(a).setTitle(R.string.offer_edit_title)
            .setView(ScrollView(a).apply { addView(box) })
            .setPositiveButton(R.string.btn_save, null)
            .setNegativeButton(android.R.string.cancel, null)
        if (o != null) b.setNeutralButton(R.string.offer_delete) { _, _ ->
            Offers.save(a, Offers.all(a).filter { it.id != o.id }); list()
        }
        val d = b.show()
        d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val p = picked
            val n = name.text.toString().trim()
            val m = min.text.toString().trim().ifEmpty { "0" }.toDoubleOrNull()
            when {
                n.isEmpty() -> name.error = a.getString(R.string.err_name)
                p == null -> Toast.makeText(a, R.string.err_offer_item, Toast.LENGTH_SHORT).show()
                m == null || m < 0 -> min.error = a.getString(R.string.err_price)
                else -> {
                    val ch = places[(group.checkedRadioButtonId - 1000).coerceIn(0, places.size - 1)]
                    val saved = Offers.Offer(o?.id ?: Offers.newId(), n, p.first, p.second, m, ch, active.isChecked)
                    val all = Offers.all(a)
                    Offers.save(a, if (o == null) all + saved else all.map { if (it.id == o.id) saved else it })
                    d.dismiss()
                    list()
                }
            }
        }
    }
}

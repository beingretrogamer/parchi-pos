package com.parchipos.app

import android.app.Activity
import android.app.AlertDialog
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.WindowManager
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView

/**
 * A bill paid partly in cash and partly by UPI: asks how much came in cash,
 * and the rest is UPI. Used by the till, table settling and Sales' "Change
 * payment", so every split bill is entered the same way.
 */
object SplitPay {

    /**
     * The parts of [total] for [cash] rupees in cash: {"CASH", "UPI"} in rupees,
     * or null unless both are more than zero (that is a plain Cash or UPI bill).
     */
    fun parts(total: Double, cash: Double): Map<String, Double>? {
        val c = Protocol.rupees(Protocol.paise(cash))
        val u = Protocol.rupees(Protocol.paise(total) - Protocol.paise(cash))
        return if (c > 0 && u > 0) mapOf("CASH" to c, "UPI" to u) else null
    }

    /** Asks for the cash part of [total]; [onOk] gets the parts once they make sense. */
    fun ask(a: Activity, total: Double, start: Map<String, Double> = emptyMap(), onOk: (Map<String, Double>) -> Unit) {
        val pad = (24 * a.resources.displayMetrics.density).toInt()
        val box = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; setPadding(pad, pad / 3, pad, 0) }
        box.addView(TextView(a).apply { text = a.getString(R.string.split_total, MainActivity.rs(total)); textSize = 15f; setTextColor(a.getColor(R.color.ink_soft)) })
        val cash = EditText(a).apply {
            hint = a.getString(R.string.split_cash_hint)
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
            textSize = 22f
            start["CASH"]?.let { setText(Sales.money(it).removeSuffix(".00")) }
        }
        box.addView(cash)
        val upi = TextView(a).apply { textSize = 17f; setTextColor(a.getColor(R.color.ink)) }
        box.addView(upi)
        fun refresh() {
            val c = cash.text.toString().trim().replace(",", "").toDoubleOrNull()
            upi.text = if (c == null || c <= 0 || c >= total) a.getString(R.string.split_upi_unknown)
                else a.getString(R.string.split_upi_rest, MainActivity.rs(Protocol.rupees(Protocol.paise(total) - Protocol.paise(c))))
        }
        cash.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, af: Int) {}
            override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) = refresh()
        })
        refresh()
        val d = AlertDialog.Builder(a)
            .setTitle(R.string.split_title)
            .setView(box)
            .setPositiveButton(android.R.string.ok, null)
            .setNegativeButton(android.R.string.cancel, null)
            .create()
        d.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
        d.show()
        cash.requestFocus()
        cash.selectAll()
        d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val parts = cash.text.toString().trim().replace(",", "").toDoubleOrNull()?.let { parts(total, it) }
            if (parts == null) { cash.error = a.getString(R.string.split_err, MainActivity.rs(total)); return@setOnClickListener }
            d.dismiss()
            onOk(parts)
        }
    }
}

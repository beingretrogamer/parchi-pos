package com.parchipos.app

import android.content.Context
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * A bill paid partly in cash and partly by UPI: stored with its parts, each
 * part counted with its own payment in the day's figures, the summary, the
 * slip and the export, and changeable afterwards.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SplitPaymentTest {

    private lateinit var c: Context

    @Before fun setUp() {
        Store.closeForTests()
        c = RuntimeEnvironment.getApplication()
        c.filesDir.listFiles()?.forEach { it.deleteRecursively() }
        c.deleteDatabase("parchi.db")
        c.getSharedPreferences("parchipos", Context.MODE_PRIVATE).edit().clear().commit()
    }

    @After fun tearDown() = Store.closeForTests()

    private fun bill(token: Int, total: Double, payment: String, split: Map<String, Double> = emptyMap()): Sale {
        val now = System.currentTimeMillis() + token
        return Sale(id = Sales.billId(now, "", token), token = token, time = now, lines = listOf(SaleLine("Momos", total, 1)),
            payment = payment, customer = "", split = split)
    }

    @Test fun partsAreWorkedOutAndChecked() {
        assertEquals(mapOf("CASH" to 100.0, "UPI" to 79.0), SplitPay.parts(179.0, 100.0))
        assertEquals(mapOf("CASH" to 0.5, "UPI" to 178.5), SplitPay.parts(179.0, 0.5))
        // All of it in one way is not a split.
        assertNull(SplitPay.parts(179.0, 179.0))
        assertNull(SplitPay.parts(179.0, 0.0))
        assertNull(SplitPay.parts(179.0, 200.0))
    }

    @Test fun eachPartCountsWithItsOwnPayment() {
        Sales.record(c, bill(1, 179.0, SPLIT, mapOf("CASH" to 100.0, "UPI" to 79.0)))
        Sales.record(c, bill(2, 50.0, "CASH"))
        Sales.record(c, bill(3, 30.0, "UPI"))

        val day = Sales.forDay(c, Expenses.dayOf(System.currentTimeMillis()))
        val split = day.single { it.token == 1 }
        assertEquals(SPLIT, split.payment)
        assertEquals(mapOf("CASH" to 100.0, "UPI" to 79.0), split.split) // kept through the store
        assertEquals(150.0, day.sumOf { it.paidCash }, 0.0)
        assertEquals(109.0, day.sumOf { it.paidUpi }, 0.0)

        val text = Summary.text("Scoops and Sips", System.currentTimeMillis(), day, emptyList())
        assertTrue(text, text.contains("Cash: ₹150\n"))
        assertTrue(text, text.contains("UPI: ₹109\n"))
        assertTrue(text, text.contains("Split (in Cash and UPI above): 1 bill, ₹179"))
        assertTrue(text, text.contains("Cash in hand: ₹150"))

        val slip = String(Escpos.bill(Prefs.shop(c), split), Charsets.ISO_8859_1)
        assertTrue(slip.contains("Paid: Cash Rs.100.00 + UPI Rs.79.00"))

        val csv = Sales.toCsv(day.sortedBy { it.token }).lines()
        assertTrue(csv[0].endsWith(",paid_cash,paid_upi,foc,foc_worth"))
        assertEquals(listOf("SPLIT"), listOf(csv[1].split(",")[6]))
        assertEquals(listOf("100.00", "79.00"), csv[1].split(",").dropLast(2).takeLast(2))
        assertEquals(listOf("50.00", ""), csv[2].split(",").dropLast(2).takeLast(2))
        assertEquals(listOf("", "30.00"), csv[3].split(",").dropLast(2).takeLast(2))
    }

    @Test fun aSplitBillCanChangeAndGoBack() {
        val s = bill(1, 179.0, "CASH")
        Sales.record(c, s)
        Sales.setPayment(c, s.uid, SPLIT, split = mapOf("CASH" to 20.0, "UPI" to 159.0))
        val split = Store.bill(c, s.uid)!!
        assertEquals(SPLIT, split.payment)
        assertEquals(20.0, split.paidCash, 0.0)
        assertEquals(159.0, split.paidUpi, 0.0)
        assertTrue(split.fieldTimes.getValue("payment") >= s.updatedAt)

        // Back to all UPI: the parts go.
        Sales.setPayment(c, s.uid, "UPI")
        val upi = Store.bill(c, s.uid)!!
        assertEquals(emptyMap<String, Double>(), upi.split)
        assertEquals(179.0, upi.paidUpi, 0.0)
        assertEquals(0.0, upi.paidCash, 0.0)
    }
}

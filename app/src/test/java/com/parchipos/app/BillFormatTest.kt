package com.parchipos.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** The bill in the restaurant's layout, special instructions as Remarks, and the owner's logo. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class BillFormatTest {

    private lateinit var c: Context

    @Before fun setUp() {
        Store.closeForTests()
        c = RuntimeEnvironment.getApplication()
        c.filesDir.listFiles()?.forEach { it.deleteRecursively() }
        c.deleteDatabase("parchi.db")
        c.getSharedPreferences("parchipos", Context.MODE_PRIVATE).edit().clear().commit()
    }

    @After fun tearDown() = Store.closeForTests()

    private val shop = Prefs.Shop("Punjabi Rasoi", "Civil Line, Rampur", "9837177984", "09AAWFP3769R1ZS", "", 48,
        printParchi = true, small = false, brand = false)

    private fun sale(remark: String = "") = Sale(id = "261125-0001", token = 7, time = System.currentTimeMillis(), payment = "CASH", customer = "",
        table = "2", orderType = OrderType.DINE_IN, origin = "biller", remark = remark,
        lines = listOf(SaleLine("Daal Amritsari", 180.0, 1, taxRate = 5.0), SaleLine("Butter Roti", 15.0, 5, taxRate = 5.0)))

    @Test fun billLooksLikeTheRestaurantsOwn() {
        val text = String(Escpos.bill(shop, sale("Less spicy")), Charsets.ISO_8859_1)
        listOf("Punjabi Rasoi", "Phone: 9837177984", "GSTIN: 09AAWFP3769R1ZS", "Name:", "Dine In: 2", "Cashier: biller",
            "Bill No.: 261125-0001", "Qty.", "Price", "Amount", "Total Qty: 6   Sub Total", "255.00",
            "CGST 2.5% (incl.)", "SGST 2.5% (incl.)", "Grand Total", "Rs.255.00", "Remarks: Less spicy", "Thanks For Visit",
        ).forEach { assertTrue(it, text.contains(it)) }
        // Every line fits the paper.
        text.split('\n').map { l -> l.filter { it.code in 0x20..0x7e } }.forEach { assertTrue(it, it.length <= 48 + 4) }
        assertFalse(String(Escpos.bill(shop, sale()), Charsets.ISO_8859_1).contains("Remarks"))
    }

    @Test fun remarksPrintAtTheFootOfTheKotAndAreKept() {
        val kot = String(Escpos.parchi(shop, sale("No onion, pack separately")), Charsets.ISO_8859_1)
        assertTrue(kot.contains("REMARKS: No onion,"))
        assertTrue(kot.indexOf("REMARKS") > kot.indexOf("Butter Roti"))

        Sales.record(c, sale("No onion").copy(table = null))
        assertEquals("No onion", Sales.all(c).single().remark)
    }

    @Test fun theOwnersLogoPrintsInBlackAndWhite() {
        val src = Bitmap.createBitmap(1000, 400, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.WHITE)
            for (x in 0 until 500) for (y in 0 until 400) setPixel(x, y, Color.rgb(20, 20, 20))
        }
        val bw = Logo.toPrintable(src)
        // Scaled to the paper, no taller than half its width, and only black or white.
        assertEquals(576, bw.width)
        assertTrue(bw.height <= 288)
        assertEquals(Color.BLACK, bw.getPixel(10, 10))
        assertEquals(Color.WHITE, bw.getPixel(560, 10))
        val raster = Logo.raster(bw, 576)
        assertEquals(8 + 72 * bw.height, raster.size)
        assertEquals("", Logo.path(c))
    }
}

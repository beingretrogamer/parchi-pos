package com.parchipos.app

import android.content.Context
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

/**
 * Freebie (FOC) offers and add-ons, moving a platform order to the right
 * platform, counter bills starting as dine-in, and Zomato's payout with GST on
 * top and Grow Maxx ads on or off.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class OffersPlatformTest {

    private lateinit var c: Context

    @Before fun setUp() {
        Store.closeForTests()
        c = RuntimeEnvironment.getApplication()
        c.filesDir.listFiles()?.forEach { it.deleteRecursively() }
        c.deleteDatabase("parchi.db")
        c.getSharedPreferences("parchipos", Context.MODE_PRIVATE).edit().clear().commit()
    }

    @After fun tearDown() = Store.closeForTests()

    @Test fun counterBillsStartAsDineIn() {
        assertEquals(OrderType.DINE_IN, OrderType.counterDefault(c))
        OrderType.setCounterDefault(c, OrderType.TAKEAWAY)
        assertEquals(OrderType.TAKEAWAY, OrderType.counterDefault(c))
    }

    @Test fun offersAreKeptAndQualifyByBillAndPlace() {
        val any = Offers.Offer(Offers.newId(), "Free brownie on 399+", "itm_b", null, 399.0, null, true)
        val zomato = Offers.Offer(Offers.newId(), "Free shake", "itm_s", "Mini", 0.0, Channels.ZOMATO, true)
        val off = Offers.Offer(Offers.newId(), "Old offer", "itm_b", null, 0.0, null, false)
        Offers.save(c, listOf(any, zomato, off))
        assertEquals(listOf(any, zomato, off), Offers.all(c))

        // The counter sees only the anywhere offer; the old one is switched off.
        assertEquals(listOf(any to false), Offers.forOrder(c, null, 398.99))
        assertEquals(listOf(any to true), Offers.forOrder(c, null, 399.0))
        assertEquals(listOf(any to true, zomato to true), Offers.forOrder(c, Channels.ZOMATO, 500.0))
        assertTrue(Offers.Offer("x", "", "i", null, 0.0, Offers.COUNTER, true).runsOn(null))
        assertFalse(Offers.Offer("x", "", "i", null, 0.0, Offers.COUNTER, true).runsOn(Channels.SWIGGY))

        listOf("Add-ons", "Add ons", "Addons", "Waffle add-on", "ADD ON").forEach { assertTrue(it, Offers.isAddOnCategory(it)) }
        listOf("Waffles", "Shakes", "Additional").forEach { assertFalse(it, Offers.isAddOnCategory(it)) }
    }

    @Test fun aFreebieIsZeroOnTheBillAndWorthItsPriceInReports() {
        val now = System.currentTimeMillis()
        Sales.record(c, Sale(id = Sales.billId(now, "", 1), token = 1, time = now, payment = "CASH", customer = "",
            lines = listOf(SaleLine("Nutella Waffle", 420.0, 1), SaleLine("Brownie (FOC)", 0.0, 1, "Free brownie on 399+", foc = "Free brownie on 399+", mrp = 90.0))))
        val s = Sales.all(c).single()
        assertEquals(420.0, s.total, 0.0)
        val free = s.lines[1]
        assertEquals("Free brownie on 399+", free.foc)
        assertEquals(90.0, free.mrp!!, 0.0)
        assertEquals(null, s.lines[0].foc)

        val csv = Sales.toCsv(listOf(s)).lines()
        assertTrue(csv[0].endsWith(",foc,foc_worth"))
        assertTrue(csv[1].endsWith(",,"))
        assertTrue(csv[2], csv[2].endsWith(",Free brownie on 399+,90.00"))

        val summary = Summary.text("Shop", now, listOf(s), emptyList())
        assertTrue(summary, summary.contains("Freebies (FOC): 1, worth ₹90"))

        val slip = String(Escpos.bill(Prefs.shop(c), s), Charsets.ISO_8859_1)
        assertTrue(slip.contains("FREE"))
    }

    @Test fun aPlatformOrderMovesWithThePlatformsPrices() {
        Menu.upsert(c, MenuItem("itm_m", "Veg Momos", 80.0, "Snacks"))
        Menu.setPlatformPrices(c, "itm_m", mapOf(
            Channels.SWIGGY to Menu.parsePlatformPrice("110", emptyList())!!,
            Channels.ZOMATO to Menu.parsePlatformPrice("120", emptyList())!!))
        val now = System.currentTimeMillis()
        Sales.record(c, Sale(id = Sales.billId(now, "", 1), token = 1, time = now, payment = ONLINE, customer = "",
            channel = Channels.SWIGGY, channelOrderId = "S1", orderType = OrderType.DELIVERY,
            lines = listOf(SaleLine("Veg Momos", 110.0, 2, itemId = "itm_m"), SaleLine("Extra", 15.0, 1, custom = true))))
        val s = Sales.all(c).single()

        Sales.setChannel(c, s.uid, Channels.ZOMATO, null)
        val now2 = Store.bill(c, s.uid)!!
        assertEquals(Channels.ZOMATO, now2.channel)
        assertEquals(ONLINE, now2.payment)
        assertEquals(120.0, now2.lines[0].price, 0.0)   // Zomato's price
        assertEquals(15.0, now2.lines[1].price, 0.0)    // not on the menu: kept
        assertEquals(255.0, now2.total, 0.0)
        assertEquals("S1", now2.channelOrderId)
    }

    /** Zomato since Nov 2026: fees on the price with the customer's 5% GST added; Grow Maxx 5% of that, plus GST. */
    private val zomato = Payouts.Terms(commissionPct = 25.0, feePct = 1.84, gstOnFeesPct = 18.0, feesOnGstPct = 5.0, adsPct = 5.0,
        adsOn = true, adsFrom = "20261124")

    @Test fun zomatoWithGstOnTopAndGrowMaxx() {
        // Net order value ₹3,654.30 (₹3,562.11 food + ₹170 packing − ₹77.81 promos) → commissionable ₹3,837.02.
        val without = Payouts.compute(3562.11, 170.0, 77.81, 17, zomato)
        assertEquals(3654.30, without.gross, 0.001)
        assertEquals(3837.02, without.commissionable, 0.001)
        assertEquals(959.26, without.commission, 0.001)
        assertEquals(70.60, without.fees, 0.001)
        assertEquals(185.37, without.gst, 0.001)
        assertEquals(0.0, without.ads, 0.0)
        assertEquals(2439.07, without.payout, 0.001)

        val with = Payouts.compute(3562.11, 170.0, 77.81, 17, zomato, adsGross0 = 3654.30)
        assertEquals(191.85, with.ads, 0.001)
        assertEquals(219.91, with.gst, 0.001)
        assertEquals(2212.68, with.payout, 0.001)

        // The switch and the start day decide which orders pay for ads.
        assertTrue(zomato.adsOnDay("20261124"))
        assertFalse(zomato.adsOnDay("20261123"))
        assertFalse(zomato.copy(adsOn = false).adsOnDay("20261130"))
        val t = Payouts.Terms.from(zomato.toJson())
        assertEquals(zomato, t)
    }
}

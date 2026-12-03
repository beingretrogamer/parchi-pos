package com.parchipos.app

import android.content.Context
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.Calendar

/**
 * Swiggy / Zomato payouts: the expected payout of an order and a week (checked
 * against a real Zomato weekly statement), the payout weeks and due dates,
 * recording what arrived with the platform's adjustments, packing kept on the
 * bill, and platform prices and platform-only sizes set from the phone's menu.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PayoutsTest {

    private lateinit var c: Context

    @Before fun setUp() {
        Store.closeForTests()
        c = RuntimeEnvironment.getApplication()
        c.filesDir.listFiles()?.forEach { it.deleteRecursively() }
        c.deleteDatabase("parchi.db")
        c.getSharedPreferences("parchipos", Context.MODE_PRIVATE).edit().clear().commit()
    }

    @After fun tearDown() = Store.closeForTests()

    private fun at(y: Int, m: Int, d: Int, h: Int = 13) = Calendar.getInstance().apply { clear(); set(y, m, d, h, 0) }.timeInMillis

    private fun order(token: Int, time: Long, food: Double, packing: Double = 0.0, discount: Double = 0.0, voided: Boolean = false, ch: String = Channels.ZOMATO) =
        Sale(id = Sales.billId(time, "", token), token = token, time = time, lines = listOf(SaleLine("Nutella Waffle (Mini)", food, 1)),
            payment = ONLINE, customer = "", channel = ch, channelOrderId = "Z$token", packing = packing, discount = discount,
            voided = voided, orderType = OrderType.DELIVERY)

    /** As read off Zomato's statement for Scoops & Sips: 25% base service fee, 1.84% payment fee, 18% GST, prices include 5% food GST. */
    private val zomato = Payouts.Terms(commissionPct = 25.0, feePct = 1.84, gstOnFeesPct = 18.0, platformGstPct = 5.0,
        weekStart = Calendar.MONDAY, payoutAfterDays = 9)

    @Test fun packingFromTheRules() {
        // Waffles: ₹10 once per order that has any. Snacks: ₹6 for each item.
        val rules = listOf(Payouts.PackingRule("Waffles", 10.0, perItem = false), Payouts.PackingRule("snacks", 6.0, perItem = true))
        assertEquals(10.0, Payouts.packingFor(listOf("Waffles" to 1), rules), 0.0)
        assertEquals(10.0, Payouts.packingFor(listOf("Waffles" to 2, "Waffles" to 1), rules), 0.0)
        assertEquals(18.0, Payouts.packingFor(listOf("Snacks" to 3), rules), 0.0)
        assertEquals(22.0, Payouts.packingFor(listOf("Waffles" to 1, "Snacks" to 2), rules), 0.0)
        assertEquals(0.0, Payouts.packingFor(listOf("Shakes" to 1), rules), 0.0)
        // A blank category is every item.
        assertEquals(5.0, Payouts.packingFor(listOf("Shakes" to 1, "Waffles" to 3), listOf(Payouts.PackingRule("", 5.0, perItem = false))), 0.0)

        Payouts.setPackingRules(c, rules)
        assertEquals(rules, Payouts.packingRules(c))
    }

    @Test fun matchesZomatosWeeklyStatement() {
        // Week of 23–29 Nov 2026: net order value (A+B) ₹3,837.02 — say ₹3,748.72 of food, 17 × ₹10 packing, ₹81.70 promos.
        val week = Payouts.compute(3748.72, 170.0, 81.70, 17, zomato)
        assertEquals(3837.02, week.gross, 0.001)
        assertEquals(959.26, week.commission, 0.001)   // Base service fee
        assertEquals(70.60, week.fees, 0.001)          // Payment mechanism fee
        assertEquals(185.37, week.gst, 0.001)          // 18% on ₹1,029.86
        assertEquals(182.72, week.foodGst, 0.001)      // 5/105 of ₹3,837.02
        assertEquals(368.09, Payouts.r2(week.gst + week.foodGst), 0.001) // Tax deductions (E)
        assertEquals(2439.07, week.payout, 0.001)      // Estimated net payout
    }

    @Test fun matchesSwiggysPayout() {
        // Chaska Club, 22–30 Nov 2026, 4 orders. Swiggy adds the 5% GST on top and takes it back
        // (GST collected +₹26.55, GST deduction −₹26.55), so food GST is 0 in the terms.
        val swiggy = Payouts.Terms(commissionPct = 24.0, feePct = 2.0, gstOnFeesPct = 18.0, tdsPct = 0.1, platformGstPct = 0.0,
            weekStart = Calendar.SUNDAY, payoutAfterDays = 10)
        val week = Payouts.compute(572.0, 28.0, 69.0, 4, swiggy)
        assertEquals(531.0, week.gross, 0.001)
        assertEquals(127.44, week.commission, 0.001)  // Commission
        assertEquals(10.62, week.fees, 0.001)         // Payment Collection Charges
        assertEquals(24.85, week.gst, 0.001)          // GST @ 18%
        assertEquals(0.53, week.tds, 0.001)           // TDS
        assertEquals(367.56, week.payout, 0.001)      // Net Payout
        // Its weeks run Sunday to Saturday: 15–21 Nov was paid on 25 Nov.
        val start = Payouts.weekStartOf(at(2026, Calendar.NOVEMBER, 19), swiggy)
        assertEquals("20261115", Payouts.dayKey(start))
        assertEquals("20261125", Payouts.dayKey(Calendar.getInstance().apply { timeInMillis = start; add(Calendar.DAY_OF_MONTH, 10) }.timeInMillis))
    }

    @Test fun twoRestaurantsOnOnePlatform() {
        // One kitchen, two Swiggy listings: Scoops and Sips (waffles, shakes) and Chaska Club (snacks).
        val sns = Payouts.Listing("l_sns", "Scoops and Sips")
        val chaska = Payouts.Listing("l_chaska", "Chaska Club")
        Payouts.setListings(c, Channels.SWIGGY, listOf(sns, chaska))
        assertEquals(listOf("SWIGGY:l_sns", "SWIGGY:l_chaska", "ZOMATO"), Payouts.accounts(c, listOf(Channels.SWIGGY, Channels.ZOMATO)).map { it.key })

        // Each has its own terms; a listing without its own starts from the platform's.
        Payouts.setTerms(c, Payouts.Account(Channels.SWIGGY), Payouts.Terms(commissionPct = 27.3))
        Payouts.setTerms(c, Payouts.Account(Channels.SWIGGY, chaska), Payouts.Terms(commissionPct = 24.0, feePct = 2.0, tdsPct = 0.1))
        assertEquals(27.3, Payouts.terms(c, Payouts.Account(Channels.SWIGGY, sns)).commissionPct, 0.0)
        assertEquals(24.0, Payouts.terms(c, Payouts.Account(Channels.SWIGGY, chaska)).commissionPct, 0.0)

        val day = at(2026, Calendar.NOVEMBER, 24)
        fun swiggy(t: Int, food: Double, l: Payouts.Listing?) = order(t, day + t, food, ch = Channels.SWIGGY).copy(listing = l?.id, listingName = l?.name)
        listOf(swiggy(1, 572.0, chaska), swiggy(2, 300.0, sns), swiggy(3, 100.0, null)).forEach { Sales.record(c, it) }
        assertEquals("Chaska Club", Sales.all(c).first { it.token == 1 }.listingName) // kept on the bill

        // Chaska Club's week has only its order; an order naming no listing counts towards the first.
        assertEquals(listOf(1), Payouts.weeks(c, Payouts.Account(Channels.SWIGGY, chaska)).single().orders.map { it.token })
        assertEquals(listOf(2, 3), Payouts.weeks(c, Payouts.Account(Channels.SWIGGY, sns)).single().orders.map { it.token })

        // A payout recorded for one listing is not the other's.
        val w = Payouts.weeks(c, Payouts.Account(Channels.SWIGGY, chaska)).single()
        Payouts.recordReceived(c, w, 300.0, day, "UTR9", "")
        assertEquals(300.0, Payouts.weeks(c, Payouts.Account(Channels.SWIGGY, chaska)).single().received!!.amount, 0.0)
        assertNull(Payouts.weeks(c, Payouts.Account(Channels.SWIGGY, sns)).single().received)
    }

    @Test fun oneOrdersExpectedPayout() {
        // Order #0898: Nutella Waffle (Mini) ₹410 + ₹10 packing − ₹41 discount = ₹379.
        val b = Payouts.forOrder(order(1, at(2026, Calendar.NOVEMBER, 29, 22), 410.0, packing = 10.0, discount = 41.0), zomato)
        assertEquals(379.0, b.gross, 0.001)
        assertEquals(94.75, b.commission, 0.001)
        assertEquals(6.97, b.fees, 0.001)
        assertEquals(18.31, b.gst, 0.001)
        assertEquals(18.05, b.foodGst, 0.001)
        assertEquals(240.92, b.payout, 0.001)

        // Commission not on packing, and a discount the platform pays half of; no food GST.
        val t2 = Payouts.Terms(commissionPct = 25.0, commissionOnPacking = false, restaurantDiscountSharePct = 50.0, gstOnFeesPct = 18.0)
        val b2 = Payouts.forOrder(order(2, at(2026, Calendar.NOVEMBER, 18), 1000.0, packing = 50.0, discount = 100.0), t2)
        assertEquals(50.0, b2.discount, 0.001)
        assertEquals(237.5, b2.commission, 0.001) // 25% of 1000 − 50
        assertEquals(42.75, b2.gst, 0.001)
        assertEquals(1000.0 + 50 - 50 - 237.5 - 42.75, b2.payout, 0.001)

        // A voided order is worth nothing.
        assertEquals(0.0, Payouts.forOrder(order(3, at(2026, Calendar.NOVEMBER, 18), 500.0, voided = true), zomato).payout, 0.0)
    }

    @Test fun weeksDueDatesAndWhatArrived() {
        val mon = at(2026, Calendar.NOVEMBER, 23)
        val sales = listOf(
            order(1, mon, 300.0, packing = 10.0),
            order(2, at(2026, Calendar.NOVEMBER, 29, 22), 200.0, packing = 10.0), // Sunday night: same week
            order(3, at(2026, Calendar.NOVEMBER, 30), 400.0),                    // next Monday: next week
            order(4, mon, 999.0, ch = Channels.SWIGGY),                          // another platform
            order(5, mon, 150.0, voided = true),                                 // voided: in the list, worth nothing
        )
        val weeks = Payouts.weeks(Payouts.Account(Channels.ZOMATO), sales, zomato, emptyMap())
        assertEquals(2, weeks.size)
        val first = weeks.last()
        assertEquals("20261123", first.key)
        assertEquals(3, first.orders.size)
        assertEquals("20261202", Payouts.dayKey(first.due)) // Zomato pays 9 days after the week starts: 2 Dec
        assertEquals(Payouts.compute(500.0, 20.0, 0.0, 2, zomato), first.expected)
        assertNull(first.difference)

        // The money arrives with a ₹113.40 deduction carried from another week, and ₹1 short besides.
        sales.filter { it.channel == Channels.ZOMATO }.forEach { Sales.record(c, it) }
        Payouts.setTerms(c, Payouts.Account(Channels.ZOMATO), zomato)
        assertEquals(zomato, Payouts.terms(c, Payouts.Account(Channels.ZOMATO)))
        assertEquals(10.0, Sales.all(c).first { it.token == 1 }.packing, 0.0) // packing survives the store
        val week = Payouts.weeks(c, Payouts.Account(Channels.ZOMATO)).last()
        Payouts.recordReceived(c, week, Payouts.r2(week.expected.payout - 113.40 - 1), at(2026, Calendar.DECEMBER, 2), "UTR123", "", adjustment = -113.40)
        val again = Payouts.weeks(c, Payouts.Account(Channels.ZOMATO)).last()
        assertEquals(-1.0, again.difference!!, 0.001)
        assertEquals("UTR123", again.received!!.ref)
        val csv = Payouts.csv(again).lines()
        assertEquals("date,platform_order_no,token,status,food,packing,discount_restaurant,commission,fees,gst_on_fees,tds,food_gst_9_5,ads,expected_payout", csv[0])
        assertEquals("ADJUSTMENTS,,,,,,,,,,,,,-113.40", csv.first { it.startsWith("ADJUSTMENTS") })
        assertEquals("DIFFERENCE,,,,,,,,,,,,,-1.00", csv.first { it.startsWith("DIFFERENCE") })
    }

    @Test fun platformPricesFromTheMenu() {
        Menu.upsert(c, MenuItem("itm_pt", "Paneer Tikka", 300.0, "Starters"))
        Menu.upsert(c, MenuItem("itm_pasta", "White Sauce Pasta", 65.0, "Pasta", listOf(Variant("Half", 65.0), Variant("Full", 110.0))))

        Menu.setPlatformPrices(c, "itm_pt", mapOf(Channels.SWIGGY to Menu.parsePlatformPrice("345", emptyList())!!))
        val pasta = Menu.all(c).first { it.id == "itm_pasta" }
        Menu.setPlatformPrices(c, "itm_pasta", mapOf(Channels.ZOMATO to Menu.parsePlatformPrice("full 135", pasta.variants)!!))

        val pt = Menu.all(c).first { it.id == "itm_pt" }
        assertEquals(345.0, pt.priceOn(Channels.SWIGGY), 0.0)
        assertEquals(300.0, pt.priceOn(Channels.ZOMATO), 0.0)
        assertEquals("345", Menu.formatPlatformPrice(pt, Channels.SWIGGY))
        val p = Menu.all(c).first { it.id == "itm_pasta" }
        assertEquals(135.0, p.variants.first { it.label == "Full" }.priceOn(Channels.ZOMATO), 0.0)
        assertEquals(65.0, p.variants.first { it.label == "Half" }.priceOn(Channels.ZOMATO), 0.0)
        assertEquals("Full 135", Menu.formatPlatformPrice(p, Channels.ZOMATO))
        // A bare number for an item with sizes is refused: which size?
        assertNull(Menu.parsePlatformPrice("120", p.variants))

        // Editing the item keeps its platform prices; blank clears one.
        Menu.upsert(c, pt.copy(price = 310.0))
        assertEquals(345.0, Menu.all(c).first { it.id == "itm_pt" }.priceOn(Channels.SWIGGY), 0.0)
        Menu.setPlatformPrices(c, "itm_pt", mapOf(Channels.SWIGGY to Menu.PlatformPrice.NONE))
        assertEquals(310.0, Menu.all(c).first { it.id == "itm_pt" }.priceOn(Channels.SWIGGY), 0.0)
    }

    @Test fun pricesPerRestaurantOnAPlatform() {
        // Mojitos: ₹70 on Swiggy's Scoops and Sips, ₹69 on Swiggy's Chaska Club; Swiggy's general price ₹75.
        Menu.upsert(c, MenuItem("itm_moj", "Mojito", 60.0, "Mojito", listOf(Variant("Mint", 60.0), Variant("Lychee", 60.0))))
        val m0 = Menu.all(c).first { it.id == "itm_moj" }
        Menu.setPlatformPrices(c, "itm_moj", mapOf(
            Channels.SWIGGY to Menu.parsePlatformPrice("Mint 75 / Lychee 75", m0.variants)!!,
            "SWIGGY:l_chaska" to Menu.parsePlatformPrice("Mint 69 / Lychee 69", m0.variants)!!,
        ))
        val m = Menu.all(c).first { it.id == "itm_moj" }
        val mint = m.variants.first { it.label == "Mint" }
        assertEquals(69.0, mint.priceOn("SWIGGY:l_chaska"), 0.0)
        assertEquals(75.0, mint.priceOn("SWIGGY:l_sns"), 0.0) // no price of its own: the platform's
        assertEquals(60.0, mint.priceOn(null), 0.0)
        assertEquals("Mint 69 / Lychee 69", Menu.formatPlatformPrice(m, "SWIGGY:l_chaska"))

        // Momos' own sizes on one restaurant only.
        Menu.upsert(c, MenuItem("itm_mo", "Veg Steam Momos", 40.0, "Momos", listOf(Variant("Half", 40.0), Variant("Full", 80.0))))
        val mo = Menu.all(c).first { it.id == "itm_mo" }
        Menu.setPlatformPrices(c, "itm_mo", mapOf("SWIGGY:l_chaska" to Menu.parsePlatformPrice("4 pcs 69 / 8 pcs 129", mo.variants)!!))
        val mo2 = Menu.all(c).first { it.id == "itm_mo" }
        assertEquals(listOf("4 pcs", "8 pcs"), mo2.sizesOn("SWIGGY:l_chaska").map { it.label })
        assertEquals(listOf("Half", "Full"), mo2.sizesOn("SWIGGY:l_sns").map { it.label })
    }

    @Test fun platformsOwnSizes() {
        // Momos are Half / Full at the counter, 4 pcs / 8 pcs on Swiggy and Zomato.
        Menu.upsert(c, MenuItem("itm_mo", "Veg Steam Momos", 40.0, "Momos", listOf(Variant("Half", 40.0), Variant("Full", 80.0))))
        val momos = Menu.all(c).first { it.id == "itm_mo" }
        val own = Menu.parsePlatformPrice("4 pcs 99 / 8 pcs 179", momos.variants)!!
        assertEquals(listOf("4 pcs", "8 pcs"), own.ownSizes!!.map { it.label })
        Menu.setPlatformPrices(c, "itm_mo", mapOf(Channels.SWIGGY to own, Channels.ZOMATO to own))

        val m = Menu.all(c).first { it.id == "itm_mo" }
        assertEquals(listOf("Half", "Full"), m.sizesOn(null).map { it.label })
        assertEquals(listOf("4 pcs" to 99.0, "8 pcs" to 179.0), m.sizesOn(Channels.ZOMATO).map { it.label to it.priceOn(Channels.ZOMATO) })
        assertEquals("4 pcs 99 / 8 pcs 179", Menu.formatPlatformPrice(m, Channels.SWIGGY))

        // Editing the counter item keeps them; going back to the counter's sizes drops them.
        Menu.upsert(c, m.copy(price = 45.0, variants = listOf(Variant("Half", 45.0), Variant("Full", 85.0))))
        assertEquals(2, Menu.all(c).first { it.id == "itm_mo" }.sizesOn(Channels.SWIGGY).size)
        Menu.setPlatformPrices(c, "itm_mo", mapOf(Channels.SWIGGY to Menu.parsePlatformPrice("Half 55 / Full 99", m.variants)!!))
        val back = Menu.all(c).first { it.id == "itm_mo" }
        assertEquals(listOf("Half" to 55.0, "Full" to 99.0), back.sizesOn(Channels.SWIGGY).map { it.label to it.priceOn(Channels.SWIGGY) })
        assertEquals("4 pcs", back.sizesOn(Channels.ZOMATO).first().label) // Zomato's untouched
    }
}

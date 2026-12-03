package com.parchipos.app

import android.content.Context
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Dine-in / takeaway on every bill (for the BOM's packing cost) and the
 * wastage register: both kept on the device, sent with the outbox, and shown
 * in Sales and the shared summary.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class OrderTypeWastageTest {

    private lateinit var c: Context
    private val me = Cloud.Me("https://cloud.test", "dev_counter", "pk_acc_x_key", "acc_x", "Scoops and Sips", "out_main", "Main", "B", "Galla", 1)
    private val pushed = ArrayList<JSONObject>()

    @Before fun setUp() {
        Store.closeForTests()
        c = RuntimeEnvironment.getApplication()
        c.filesDir.listFiles()?.forEach { it.deleteRecursively() }
        c.deleteDatabase("parchi.db")
        c.getSharedPreferences("parchipos", Context.MODE_PRIVATE).edit().clear().commit()
        pushed.clear()
        CloudApi.transport = object : CloudApi.Transport {
            override fun request(method: String, url: String, bearer: String?, body: String?): Pair<Int, String> {
                val msgs = JSONObject(body ?: "{}").optJSONArray("messages") ?: JSONArray()
                val changes = (0 until msgs.length()).map { msgs.getJSONObject(it) }.firstOrNull { it.optString("type") == "push" }?.getJSONArray("changes") ?: JSONArray()
                for (i in 0 until changes.length()) pushed += changes.getJSONObject(i)
                val acks = JSONArray().apply { for (i in 0 until changes.length()) changes.getJSONObject(i).let { put(JSONObject().put("kind", it.getString("kind")).put("id", it.getString("id")).put("seq", 100 + i)) } }
                return 200 to JSONObject().put("protocol", 1).put("messages", JSONArray()
                    .put(JSONObject().put("type", "hello").put("serverTime", System.currentTimeMillis()).put("invoiceSerials", JSONObject()))
                    .put(JSONObject().put("type", "ack").put("results", acks))
                    .put(JSONObject().put("type", "changes").put("records", JSONArray()).put("last", 5).put("more", false))).toString()
            }
        }
    }

    @After fun tearDown() {
        CloudApi.transport = CloudApi.Http
        Store.closeForTests()
    }

    private val today get() = Expenses.dayOf(System.currentTimeMillis())

    private fun bill(token: Int, total: Double, type: String? = null, table: String? = null, channel: String? = null): Sale {
        val now = System.currentTimeMillis() + token
        return Sale(id = Sales.billId(now, "", token), token = token, time = now, lines = listOf(SaleLine("Chai", total, 1)),
            payment = if (channel != null) ONLINE else "CASH", customer = "", orderType = type, table = table, channel = channel)
    }

    @Test fun orderTypeIsStoredSentAndImpliedForOlderBills() {
        Sales.record(c, bill(1, 100.0, OrderType.TAKEAWAY))
        Sales.record(c, bill(2, 200.0, OrderType.DINE_IN))
        // Older bills without a type: a table bill was eaten in, a platform order delivered, a counter bill unknown.
        Sales.record(c, bill(3, 300.0, table = "T4"))
        Sales.record(c, bill(4, 400.0, channel = Channels.SWIGGY))
        Sales.record(c, bill(5, 50.0))

        val byToken = Sales.forDay(c, today).associateBy { it.token }
        assertEquals(OrderType.TAKEAWAY, byToken[1]!!.type)
        assertEquals(OrderType.DINE_IN, byToken[2]!!.type)
        assertEquals(OrderType.DINE_IN, byToken[3]!!.type)
        assertEquals(OrderType.DELIVERY, byToken[4]!!.type)
        assertNull(byToken[5]!!.type)

        // A counter bill's type can be put right afterwards.
        Sales.setOrderType(c, byToken[5]!!.uid, OrderType.TAKEAWAY)
        assertEquals(OrderType.TAKEAWAY, Store.bill(c, byToken[5]!!.uid)!!.orderType)

        assertEquals(
            listOf(Triple<String?, Int, Double>(OrderType.DINE_IN, 2, 500.0), Triple(OrderType.TAKEAWAY, 2, 150.0), Triple(OrderType.DELIVERY, 1, 400.0)),
            Summary.byType(Sales.forDay(c, today)),
        )

        // It goes up with the bill, for the BOM's packing.
        Store.tx(c) { Cloud.saveMe(c, me); CloudSetup.prepare(c, me) }
        Store.put(c, "cloud.windowDone", "1")
        SyncEngine.runOnce(c)
        val types = pushed.filter { it.getString("kind") == "bill" }.associate { it.getJSONObject("data").getInt("token") to it.getJSONObject("data").optString("orderType") }
        assertEquals(OrderType.TAKEAWAY, types[1])
        assertEquals(OrderType.DINE_IN, types[3])
        assertEquals(OrderType.DELIVERY, types[4])
        assertEquals(OrderType.TAKEAWAY, types[5])
    }

    @Test fun slipsSayDineInOrPack() {
        val shop = Prefs.shop(c)
        val parchi = String(Escpos.parchi(shop, bill(1, 100.0, OrderType.TAKEAWAY)), Charsets.ISO_8859_1)
        assertTrue(parchi.contains("TAKEAWAY - PACK"))
        val dine = String(Escpos.bill(shop, bill(2, 100.0, OrderType.DINE_IN)), Charsets.ISO_8859_1)
        assertTrue(dine.contains("Dine In"))
    }

    @Test fun exportsCarryPlatformAndWastageForTheDashboard() {
        // A Zomato order on the Chaska Club listing with ₹10 packing, and a counter bill.
        val now = System.currentTimeMillis()
        Sales.record(c, Sale(id = Sales.billId(now, "", 1), token = 1, time = now, lines = listOf(SaleLine("Veg Maggi", 75.0, 1)),
            payment = ONLINE, customer = "", channel = Channels.ZOMATO, channelOrderId = "7954", orderType = OrderType.DELIVERY,
            packing = 10.0, listing = "l_chaska", listingName = "Chaska Club"))
        Sales.record(c, bill(2, 50.0, OrderType.TAKEAWAY))
        val csv = Sales.toCsv(Sales.all(c).sortedBy { it.token }).lines()
        val head = csv[0].split(",")
        assertEquals(listOf("order_type", "channel", "channel_order_id", "listing_name", "packing", "paid_cash", "paid_upi"), head.dropLast(2).takeLast(7))
        val zomato = csv[1].split(",")
        // The platform has the money: nothing in cash or UPI.
        assertEquals(listOf("DELIVERY", "Zomato", "7954", "Chaska Club", "10.00", "", ""), zomato.dropLast(2).takeLast(7))
        // A counter bill leaves the platform ones blank: the dashboard reads any channel as a platform order.
        assertEquals(listOf("TAKEAWAY", "", "", "", "", "50.00", ""), csv[2].split(",").dropLast(2).takeLast(7))

        // The wastage register: no bill_id, has reason and unit, one row per entry with its id and status.
        val milk = Wastage.add(c, today, "Milk", null, null, material = true, qty = 1.5, unit = "ltr", reason = Wastage.EXPIRED, note = "sour, smelled")
        val naan = Wastage.add(c, today, "Butter Naan", "itm_bn", null, material = false, qty = 3.0, unit = "pcs", reason = Wastage.DAMAGED, note = "")
        Wastage.void(c, naan.id, "entered twice")
        val w = Wastage.toCsv(Wastage.all(c)).lines()
        assertEquals("date,time,name,material,qty,unit,reason,note,status,void_reason,item_id,variant,phone,id", w[0])
        val day = "${today.take(4)}-${today.substring(4, 6)}-${today.takeLast(2)}"
        val milkRow = w.first { it.contains(milk.id) }
        assertTrue(milkRow, milkRow.startsWith("$day,"))
        assertTrue(milkRow, milkRow.contains(",Milk,yes,1.5,ltr,Expired / spoiled,\"sour, smelled\",OK,"))
        val naanRow = w.first { it.contains(naan.id) }
        assertTrue(naanRow, naanRow.contains(",Butter Naan,no,3,pcs,Dropped / damaged,,VOID,entered twice,itm_bn,"))
    }

    @Test fun wastageIsRecordedVoidedAndSent() {
        val burnt = Wastage.add(c, today, "Paneer Tikka (Half)", "itm_pt", "Half", material = false, qty = 2.0, unit = "plate", reason = Wastage.COOKING, note = "")
        Wastage.add(c, today, "Milk", null, null, material = true, qty = 1.5, unit = "ltr", reason = Wastage.EXPIRED, note = "sour")
        val wrong = Wastage.add(c, today, "Butter Naan", "itm_bn", null, material = false, qty = 3.0, unit = "pcs", reason = Wastage.DAMAGED, note = "")
        Wastage.void(c, wrong.id, "entered twice")

        val day = Wastage.forDay(c, today)
        assertEquals(3, day.size)
        assertEquals("2 plate", day.first { it.id == burnt.id }.qtyText)
        assertEquals("1.5 ltr", day.first { it.name == "Milk" }.qtyText)
        assertEquals(listOf("Milk"), Wastage.materials(c))
        assertTrue(day.first { it.id == wrong.id }.voided)

        // The shared summary lists what stands, not the voided entry.
        val text = Summary.text("Scoops and Sips", System.currentTimeMillis(), emptyList(), emptyList(), emptyList(), day)
        assertTrue(text, text.contains("2 plate Paneer Tikka (Half) — Burnt / cooking error"))
        assertTrue(text, text.contains("1.5 ltr Milk — Expired / spoiled (sour)"))
        assertFalse(text, text.contains("Butter Naan"))

        // Connecting stamps them as this device's, and they go up with the outbox.
        Store.tx(c) { Cloud.saveMe(c, me); CloudSetup.prepare(c, me) }
        Store.put(c, "cloud.windowDone", "1")
        SyncEngine.runOnce(c)
        val sent = pushed.filter { it.getString("kind") == Wastage.KIND }
        assertEquals(3, sent.size)
        val milk = sent.first { it.getJSONObject("data").getString("item") == "Milk" }.getJSONObject("data")
        assertEquals(1.5, milk.getDouble("qty"), 0.0)
        assertEquals("ltr", milk.getString("unit"))
        assertTrue(milk.getBoolean("material"))
        assertEquals(me.deviceId, milk.getString("deviceId"))
        val pt = sent.first { it.getJSONObject("data").getString("item").startsWith("Paneer") }.getJSONObject("data")
        assertEquals("itm_pt", pt.getString("itemId"))
        assertEquals("Half", pt.getString("variant"))
    }

    @Test fun salesScreenShowsTypesAndWastage() {
        Sales.record(c, bill(1, 100.0, OrderType.TAKEAWAY))
        Sales.record(c, bill(2, 250.0, OrderType.DINE_IN))
        Wastage.add(c, today, "Milk", null, null, material = true, qty = 2.0, unit = "ltr", reason = Wastage.EXPIRED, note = "")

        val screen = Robolectric.buildActivity(SalesActivity::class.java).setup().get()
        repeat(5) { shadowOf(Looper.getMainLooper()).idle() }
        val split = texts(screen.findViewById<ViewGroup>(R.id.daySummary)).zipWithNext()
        assertTrue(split.toString(), split.containsAll(listOf("Dine-in (1)" to "₹250", "Takeaway (1)" to "₹100")))
        val rows = texts(screen.findViewById<ViewGroup>(R.id.wastageList))
        assertTrue(rows.toString(), rows.contains("Milk") && rows.contains("2 ltr"))
    }

    private fun texts(v: View): List<String> = when (v) {
        is TextView -> listOf(v.text.toString())
        is ViewGroup -> (0 until v.childCount).flatMap { texts(v.getChildAt(it)) }
        else -> emptyList()
    }
}

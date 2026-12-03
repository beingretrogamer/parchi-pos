package com.parchipos.app

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import java.util.UUID

/**
 * Freebie (FOC) offers, set up in Menu → Offers & freebies and changed as the
 * offers change: "Free Mini Dark Chocolate waffle on orders ₹399+".
 *
 * An offer names the free item (and size), the bill it needs, and where it
 * runs (the counter, a platform, or anywhere). The till shows the ones a bill
 * qualifies for; one tap adds the item at ₹0, marked with the offer.
 *
 * Add-ons need no set-up of their own: they are menu items in a category
 * whose name says "Add-on" ([isAddOnCategory]), attached to a line by a long
 * press on it at the till.
 */
object Offers {

    data class Offer(
        val id: String,
        val name: String,
        /** The free item: a menu item and, for one with sizes, the size. */
        val itemId: String,
        val variant: String?,
        /** The bill (before freebies, after discount) it needs, rupees; 0 for any bill. */
        val minBill: Double,
        /** Where it runs: null anywhere, "COUNTER", or a platform (SWIGGY, ZOMATO). */
        val channel: String?,
        val active: Boolean,
    ) {
        /** Whether it runs for an order from [ch] (null: the counter). */
        fun runsOn(ch: String?): Boolean = channel == null || channel == (ch ?: COUNTER)
    }

    const val COUNTER = "COUNTER"
    private const val KEY = "offers"

    fun all(c: Context): List<Offer> = try {
        val a = JSONArray(Prefs.p(c).getString(KEY, "[]"))
        (0 until a.length()).map { a.getJSONObject(it) }.map {
            Offer(it.optString("id"), it.optString("name"), it.optString("itemId"),
                it.optString("variant").ifEmpty { null }, it.optDouble("minBill", 0.0),
                it.optString("channel").ifEmpty { null }, it.optBoolean("active", true))
        }.filter { it.id.isNotBlank() && it.itemId.isNotBlank() }
    } catch (_: Exception) { emptyList() }

    fun save(c: Context, list: List<Offer>) = Prefs.p(c).edit().putString(KEY, JSONArray().apply {
        list.forEach {
            put(JSONObject().put("id", it.id).put("name", it.name).put("itemId", it.itemId).put("variant", it.variant ?: "")
                .put("minBill", it.minBill).put("channel", it.channel ?: "").put("active", it.active))
        }
    }.toString()).apply()

    fun newId(): String = "of_" + UUID.randomUUID().toString().replace("-", "").take(10)

    /** The active offers an order from [ch] could take, and whether a bill of [bill] qualifies for each. */
    fun forOrder(c: Context, ch: String?, bill: Double): List<Pair<Offer, Boolean>> =
        all(c).filter { it.active && it.runsOn(ch) }.map { it to (bill + 0.005 >= it.minBill) }

    /** A category of add-ons: its name says so ("Add-ons", "Add on", "Addons"). */
    fun isAddOnCategory(name: String): Boolean =
        name.lowercase(Locale.ROOT).replace(" ", "").replace("-", "").let { it.startsWith("addon") || it.endsWith("addon") || it.endsWith("addons") }
}

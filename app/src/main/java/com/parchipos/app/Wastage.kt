package com.parchipos.app

import android.content.Context
import org.json.JSONObject
import java.util.Locale
import java.util.UUID

/**
 * Daily wastage: food or stock thrown away, spoiled, burnt or damaged.
 *
 * The phone records what was lost (a menu item, or a raw material such as
 * milk), how much, and why. It puts no rupee value on it: the BOM in
 * IceCreamOS / Parchi Cloud costs it from the recipes, takes it out of
 * stock, and shows it as a loss against profit.
 *
 * Each entry is a `wastage` record in parchi.db's records table and syncs
 * like an expense: voided with a reason, never edited or deleted.
 */
object Wastage {
    const val EXPIRED = "EXPIRED"
    const val COOKING = "COOKING"
    const val DAMAGED = "DAMAGED"
    const val RETURNED = "RETURNED"
    const val OTHER = "OTHER"
    val REASONS = listOf(EXPIRED, COOKING, DAMAGED, RETURNED, OTHER)

    /** Menu items are counted in pieces or plates; raw materials in weight or volume. */
    val ITEM_UNITS = listOf("pcs", "plate")
    val MATERIAL_UNITS = listOf("kg", "g", "ltr", "ml", "pcs")

    data class Entry(
        val id: String,
        val day: String,
        val time: Long,
        /** The menu item it was, or null for a raw material. */
        val itemId: String?,
        val variant: String?,
        /** As shown: "Paneer Tikka (Half)", or "Milk". */
        val name: String,
        /** A raw material rather than a dish on the menu. */
        val material: Boolean,
        val qty: Double,
        val unit: String,
        val reason: String,
        val note: String,
        val deviceId: String?,
        val origin: String,
        val voided: Boolean,
        val voidReason: String,
    ) {
        val qtyText: String get() = (if (qty == Math.floor(qty)) qty.toLong().toString() else String.format(Locale.US, "%.2f", qty).trimEnd('0').trimEnd('.')) + " " + unit
    }

    fun forDay(c: Context, day: String): List<Entry> =
        Store.records(c, KIND).mapNotNull(::from).filter { it.day == day }.sortedByDescending { it.time }

    /** Raw materials written off before on this device, most used first, for the name box. */
    fun materials(c: Context): List<String> =
        Store.records(c, KIND).mapNotNull(::from).filter { it.material }.groupingBy { it.name }.eachCount()
            .entries.sortedByDescending { it.value }.map { it.key }

    fun add(
        c: Context, day: String, name: String, itemId: String?, variant: String?, material: Boolean,
        qty: Double, unit: String, reason: String, note: String,
    ): Entry {
        val me = Cloud.me(c)
        val now = Cloud.now(c)
        val data = JSONObject()
            .put("day", day).put("time", now)
            .put("deviceId", me?.deviceId ?: JSONObject.NULL)
            .put("origin", me?.name ?: "")
            .put("item", name.trim().take(80))
            .put("itemId", itemId ?: JSONObject.NULL)
            .put("variant", variant ?: JSONObject.NULL)
            .put("material", material)
            .put("qty", qty)
            .put("unit", unit)
            .put("reason", reason)
            .put("voided", false)
        if (note.isNotBlank()) data.put("note", note.trim().take(200))
        val rec = Store.Rec(KIND, "wst_" + UUID.randomUUID().toString().replace("-", "").take(20), data,
            outletId = me?.outletId, updatedAt = now, dirty = true, fieldTimes = mapOf("void" to now, "content" to now))
        Store.saveRecord(c, rec)
        return from(rec)!!
    }

    /** Voids [id] with [reason]: it stays in the records and leaves the day's list of losses. */
    fun void(c: Context, id: String, reason: String) {
        val r = Store.record(c, KIND, id) ?: return
        val now = Cloud.now(c)
        val data = JSONObject(r.data.toString()).put("voided", true).put("voidReason", reason.trim().take(200))
        Store.saveRecord(c, r.copy(data = data, updatedAt = now, dirty = true, fieldTimes = (r.fieldTimes ?: emptyMap()) + ("void" to now)))
    }

    fun mine(c: Context, e: Entry): Boolean = e.deviceId == null || e.deviceId == Cloud.me(c)?.deviceId

    const val KIND = "wastage"

    internal fun from(r: Store.Rec): Entry? {
        if (r.kind != KIND || r.deleted) return null
        val d = r.data
        return Entry(
            id = r.id, day = d.optString("day"), time = d.optLong("time"),
            itemId = if (d.isNull("itemId")) null else d.optString("itemId").ifEmpty { null },
            variant = if (d.isNull("variant")) null else d.optString("variant").ifEmpty { null },
            name = d.optString("item"), material = d.optBoolean("material"),
            qty = d.optDouble("qty", 0.0).takeIf { !it.isNaN() } ?: 0.0, unit = d.optString("unit", "pcs"),
            reason = d.optString("reason", OTHER), note = d.optString("note"),
            deviceId = if (d.isNull("deviceId")) null else d.optString("deviceId").ifEmpty { null },
            origin = d.optString("origin"), voided = d.optBoolean("voided"), voidReason = d.optString("voidReason"),
        )
    }

    /** Plain English for the shared summary (no Android resources). */
    fun reasonName(r: String): String = when (r) {
        EXPIRED -> "Expired / spoiled"
        COOKING -> "Burnt / cooking error"
        DAMAGED -> "Dropped / damaged"
        RETURNED -> "Returned by customer"
        else -> "Other"
    }

    /** Every entry this device holds, voided ones included, oldest first: what the export writes. */
    fun all(c: Context): List<Entry> = Store.records(c, KIND).mapNotNull(::from).sortedBy { it.time }

    /**
     * The register as a spreadsheet, one row per entry. A dashboard tells it
     * from a sales export by its columns (reason and unit, no bill_id), and
     * removes repeats across files by [Entry.id].
     */
    fun toCsv(list: List<Entry>): String {
        val date = java.text.SimpleDateFormat("yyyy-MM-dd", Locale.US)
        val time = java.text.SimpleDateFormat("HH:mm", Locale.US)
        val sb = StringBuilder("date,time,name,material,qty,unit,reason,note,status,void_reason,item_id,variant,phone,id\n")
        for (e in list) {
            // The day it was recorded for (yyyyMMdd), which may be an earlier day than when it was typed in.
            val day = e.day.takeIf { it.length == 8 }?.let { "${it.take(4)}-${it.substring(4, 6)}-${it.takeLast(2)}" } ?: date.format(java.util.Date(e.time))
            sb.append(listOf(
                day, time.format(java.util.Date(e.time)), e.name, if (e.material) "yes" else "no",
                e.qtyText.substringBefore(' '), e.unit, reasonName(e.reason), e.note,
                if (e.voided) "VOID" else "OK", e.voidReason, e.itemId ?: "", e.variant ?: "", e.origin, e.id,
            ).joinToString(",") { Sales.csvCell(it) }).append('\n')
        }
        return sb.toString()
    }
}

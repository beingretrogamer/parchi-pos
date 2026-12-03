package com.parchipos.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.net.Uri
import java.io.ByteArrayOutputStream
import java.io.File

/**
 * The logo at the top of the bill: the owner's own picture, chosen in
 * Settings, or the drawn [Wordmark] until one is.
 *
 * The picture is turned into black and white once, when it is chosen, and
 * kept as that, so Settings shows exactly what the printer will.
 */
object Logo {
    private const val FILE = "logo.png"
    /** Widest it prints, in dots: 80mm paper's full width. */
    private const val MAX_W = 576

    private val cache = HashMap<String, ByteArray>()

    fun file(c: Context): File = File(c.filesDir, FILE)

    /** The chosen picture's path, or "" for the built-in wordmark. */
    fun path(c: Context): String = file(c).takeIf { it.exists() }?.absolutePath ?: ""

    /** Reads a picture the owner picked, makes it printable and keeps it. False if it couldn't be read. */
    fun set(c: Context, uri: Uri): Boolean = try {
        val src = c.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it) } ?: error("unreadable")
        val bw = toPrintable(src)
        file(c).outputStream().use { bw.compress(Bitmap.CompressFormat.PNG, 100, it) }
        synchronized(cache) { cache.clear() }
        true
    } catch (_: Exception) { false }

    fun clear(c: Context) {
        file(c).delete()
        synchronized(cache) { cache.clear() }
    }

    /** What prints, [width] dots wide at most: the owner's picture, else the wordmark. */
    fun bitmap(path: String, width: Int): Bitmap {
        val own = path.takeIf { it.isNotBlank() && File(it).exists() }?.let { BitmapFactory.decodeFile(it) }
            ?: return Wordmark.bitmap(width)
        return if (own.width <= width) own else Bitmap.createScaledBitmap(own, width, own.height * width / own.width, true)
    }

    /** Raster bit image for a print job, centred on [width] dots. */
    fun escpos(path: String, width: Int): ByteArray = synchronized(cache) {
        cache.getOrPut("$path|$width") { raster(bitmap(path, width), width) }
    }

    /**
     * Grey to black and white with error diffusion (Floyd–Steinberg), so a
     * photo or a soft-edged logo keeps its shape instead of turning into a blob.
     * Not wider than the paper, and not taller than half its width, so the logo
     * brands the slip without lengthening it much.
     */
    internal fun toPrintable(src: Bitmap): Bitmap {
        val scale = minOf(1f, MAX_W.toFloat() / src.width, (MAX_W / 2f) / src.height)
        val w = maxOf(1, (src.width * scale).toInt())
        val h = maxOf(1, (src.height * scale).toInt())
        val bmp = Bitmap.createScaledBitmap(src, w, h, true)
        val px = IntArray(w * h)
        bmp.getPixels(px, 0, w, 0, 0, w, h)
        val lum = FloatArray(w * h) { i ->
            val p = px[i]
            // Transparent counts as paper.
            val a = Color.alpha(p) / 255f
            val l = (Color.red(p) * 0.299f + Color.green(p) * 0.587f + Color.blue(p) * 0.114f)
            l * a + 255f * (1 - a)
        }
        for (y in 0 until h) for (x in 0 until w) {
            val i = y * w + x
            val old = lum[i]
            val new = if (old < 128f) 0f else 255f
            lum[i] = new
            val err = old - new
            if (x + 1 < w) lum[i + 1] += err * 7 / 16
            if (y + 1 < h) {
                if (x > 0) lum[i + w - 1] += err * 3 / 16
                lum[i + w] += err * 5 / 16
                if (x + 1 < w) lum[i + w + 1] += err * 1 / 16
            }
        }
        val out = IntArray(w * h) { if (lum[it] < 128f) Color.BLACK else Color.WHITE }
        return Bitmap.createBitmap(out, w, h, Bitmap.Config.ARGB_8888)
    }

    /** GS v 0: the picture centred on a [width]-dot line, one bit a dot. */
    fun raster(bmp: Bitmap, width: Int): ByteArray {
        val h = bmp.height
        val rowBytes = (width + 7) / 8
        val left = maxOf(0, (width - bmp.width) / 2)
        val out = ByteArrayOutputStream()
        out.write(byteArrayOf(0x1d, 0x76, 0x30, 0, rowBytes.toByte(), (rowBytes shr 8).toByte(), h.toByte(), (h shr 8).toByte()))
        val px = IntArray(bmp.width)
        for (y in 0 until h) {
            bmp.getPixels(px, 0, bmp.width, 0, y, bmp.width, 1)
            for (bx in 0 until rowBytes) {
                var b = 0
                for (bit in 0 until 8) {
                    val x = bx * 8 + bit - left
                    if (x in 0 until bmp.width) {
                        val p = px[x]
                        val l = (Color.red(p) * 299 + Color.green(p) * 587 + Color.blue(p) * 114) / 1000
                        if (Color.alpha(p) > 127 && l < 128) b = b or (0x80 shr bit)
                    }
                }
                out.write(b)
            }
        }
        return out.toByteArray()
    }
}

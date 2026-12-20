package com.riderhelper.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.File

/**
 * Small storefront photos, one per restaurant, kept in the app's private folder only.
 * Only the cropped thumbnail is saved, never the whole screen.
 */
object PhotoStore {
    private const val MAX_AGE_MS = 90L * 24 * 3600 * 1000
    private val mem = HashMap<String, Bitmap?>()

    private fun dir(ctx: Context) = File(ctx.filesDir, "photos").also { it.mkdirs() }

    private fun key(name: String): String =
        name.lowercase().replace(Regex("[^a-z0-9]+"), " ").trim().hashCode().toString(16)

    fun has(ctx: Context, name: String): Boolean = load(ctx, name) != null

    fun load(ctx: Context, name: String): Bitmap? {
        if (name.isBlank()) return null
        val k = key(name)
        if (mem.containsKey(k)) return mem[k]
        val f = File(dir(ctx), "$k.jpg")
        val b = if (f.exists()) try { BitmapFactory.decodeFile(f.absolutePath) } catch (e: Exception) { null } else null
        mem[k] = b
        return b
    }

    fun save(ctx: Context, name: String, bmp: Bitmap) {
        if (name.isBlank()) return
        val k = key(name)
        try {
            File(dir(ctx), "$k.jpg").outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 85, it) }
            mem[k] = bmp
        } catch (e: Exception) {
        }
    }

    fun count(ctx: Context): Int = dir(ctx).listFiles()?.size ?: 0

    fun clear(ctx: Context) {
        dir(ctx).listFiles()?.forEach { it.delete() }
        mem.clear()
    }

    fun prune(ctx: Context) {
        val now = System.currentTimeMillis()
        dir(ctx).listFiles()?.forEach { if (now - it.lastModified() > MAX_AGE_MS) it.delete() }
    }

    /** true when the crop looks like a real picture and not a blank or loading box */
    fun looksReal(b: Bitmap): Boolean {
        val w = b.width
        val h = b.height
        if (w < 40 || h < 40) return false
        var n = 0
        var sum = 0.0
        var sq = 0.0
        val step = maxOf(1, minOf(w, h) / 12)
        var y = 0
        while (y < h) {
            var x = 0
            while (x < w) {
                val c = b.getPixel(x, y)
                val l = (((c shr 16) and 255) * 3 + ((c shr 8) and 255) * 6 + (c and 255)) / 10.0
                sum += l
                sq += l * l
                n++
                x += step
            }
            y += step
        }
        val mean = sum / n
        val sd = Math.sqrt((sq / n - mean * mean).coerceAtLeast(0.0))
        return sd > 18.0
    }
}

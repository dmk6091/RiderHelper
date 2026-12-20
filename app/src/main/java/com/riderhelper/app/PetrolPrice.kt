package com.riderhelper.app

import android.content.Context
import android.os.Handler
import android.os.Looper
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import kotlin.math.abs

/**
 * Fetches today's Pune petrol price from a few public pages and keeps the app's price up to date.
 * Pages can change their layout, so every step fails quietly and the last known price is kept.
 */
object PetrolPrice {

    private val SOURCES = listOf(
        "https://energy.thecore.in/fuel/petrol-price/pune",
        "https://www.carchhe.com/petrol-price/maharashtra/pune",
        "https://www.businesstoday.in/fuel-price/petrol-price-in-pune-today"
    )

    private const val NUM = "([0-9]{2,3}(?:\\.[0-9]{1,2})?)"
    private val RX_A = Regex("petrol[^₹]{0,60}?pune[^₹]{0,80}?₹\\s*$NUM", RegexOption.IGNORE_CASE)
    private val RX_B = Regex("pune[^₹]{0,60}?petrol[^₹]{0,60}?₹\\s*$NUM", RegexOption.IGNORE_CASE)
    private const val STALE_MS = 20L * 3600 * 1000

    fun refreshIfStale(ctx: Context) {
        val cfg = AppSettings(ctx)
        if (!cfg.autoPrice) return
        if (System.currentTimeMillis() - cfg.priceUpdatedMs < STALE_MS) return
        refresh(ctx) { }
    }

    /** Runs in the background, then calls onDone on the main thread with a short message. */
    fun refresh(ctx: Context, onDone: (String) -> Unit) {
        val app = ctx.applicationContext
        Thread {
            val cfg = AppSettings(app)
            val prices = SOURCES.mapNotNull { u -> fetch(u)?.let { parse(it) } }
            val prev = cfg.petrolPrice.toDouble()
            val msg: String
            if (prices.isEmpty()) {
                msg = String.format(Locale.US, "Couldn't read the price right now. Keeping ₹%.2f", prev)
            } else {
                // pick the group of sources that agree with each other (within ₹1.50)
                var best: List<Double> = emptyList()
                for (p in prices) {
                    val cl = prices.filter { abs(it - p) <= 1.5 }
                    if (cl.size > best.size ||
                        (cl.size == best.size && abs(p - prev) < abs(best.average() - prev))
                    ) best = cl
                }
                val value = best.average()
                val plausible = best.size >= 2 || abs(value - prev) / prev <= 0.10
                if (plausible) {
                    cfg.petrolPrice = value.toFloat()
                    cfg.priceUpdatedMs = System.currentTimeMillis()
                    cfg.priceSourceCount = best.size
                    msg = String.format(Locale.US, "Petrol price updated to ₹%.2f", value)
                } else {
                    msg = String.format(Locale.US, "Got an odd price (₹%.2f), keeping ₹%.2f", value, prev)
                }
            }
            Handler(Looper.getMainLooper()).post { onDone(msg) }
        }.start()
    }

    fun parse(html: String): Double? {
        val text = html
            .replace(Regex("<script[\\s\\S]*?</script>", RegexOption.IGNORE_CASE), " ")
            .replace(Regex("<style[\\s\\S]*?</style>", RegexOption.IGNORE_CASE), " ")
            .replace(Regex("<[^>]+>"), " ")
            .replace("&#8377;", "₹")
            .replace("&#x20B9;", "₹")
            .replace("&nbsp;", " ")
            .replace(Regex("Rs\\.?\\s*"), "₹")
            .replace(Regex("\\s+"), " ")
        for (rx in listOf(RX_A, RX_B)) {
            for (m in rx.findAll(text)) {
                val v = m.groupValues[1].toDoubleOrNull() ?: continue
                if (v in 80.0..150.0) return v
            }
        }
        return null
    }

    private fun fetch(url: String): String? {
        return try {
            val c = URL(url).openConnection() as HttpURLConnection
            c.connectTimeout = 10_000
            c.readTimeout = 10_000
            c.requestMethod = "GET"
            c.setRequestProperty("User-Agent", "Mozilla/5.0 (Android) RiderHelper")
            if (c.responseCode != 200) null
            else c.inputStream.bufferedReader().use { it.readText() }.take(600_000)
        } catch (e: Exception) {
            null
        }
    }
}

package com.riderhelper.app

import android.content.Context
import java.util.Calendar
import java.util.Locale

class RStat(val name: String, val n: Int, val avgWaitS: Int, val avgPayout: Double, val avgPerKm: Double)

class BucketStat(val key: Int, val n: Int, val avgPayout: Double, val avgPerKm: Double)

class Suggestion(val n: Int, val green: Double, val yellow: Double, val mileage: Double?)

/** Simple on-device statistics from the rider's own orders. Nothing is sent anywhere. */
object Insights {
    const val MIN_ORDERS = 20

    fun done(db: Db): List<OrderRow> = db.recentOrders(100000).filter { it.closed && it.payout > 0.0 }

    private fun perKm(o: OrderRow): Double {
        val km = if (o.distM > 300.0) o.distM / 1000.0 else o.offerKm
        return if (km > 0.3) o.payout / km else 0.0
    }

    private fun avg(xs: List<Double>): Double = if (xs.isEmpty()) 0.0 else xs.sum() / xs.size

    fun restaurants(rows: List<OrderRow>): List<RStat> =
        rows.filter { ScreenReader.looksLikeName(it.restaurant) }
            .groupBy { it.restaurant.trim().lowercase() }
            .map { (k, v) ->
                val shown = v.first().restaurant.trim()
                RStat(
                    shown, v.size, avg(v.map { it.waitRestS.toDouble() }).toInt(),
                    avg(v.map { it.payout }), avg(v.map { perKm(it) }.filter { it > 0.0 })
                )
            }
            .sortedWith(compareByDescending<RStat> { it.n }.thenBy { it.avgWaitS })

    fun restaurantMap(db: Db): Map<String, RStat> =
        restaurants(done(db)).associateBy { it.name.lowercase() }

    /** "fast", "slow" or "" (middle, or too few visits to say). */
    fun waitLabel(cfg: AppSettings, avgWaitS: Int, n: Int): String = when {
        n < 2 -> ""
        avgWaitS <= cfg.waitFastMin * 60 -> "fast"
        avgWaitS >= cfg.waitSlowMin * 60 -> "slow"
        else -> ""
    }

    /** minutes of riding (accept to delivered, without the waits) as a + b x km, plus the usual waits */
    class TimeModel(val n: Int, val a: Double, val b: Double, val avgRestWaitMin: Double, val avgCustWaitMin: Double)

    const val MIN_TIME_ORDERS = 8

    /** From finished orders with real times. Null until there are 8 of them. */
    fun timeModel(db: Db): TimeModel? {
        val rows = done(db).filter {
            it.deliveredMs > it.acceptMs && it.offerKm > 0.3 &&
                (it.deliveredMs - it.acceptMs) in 120_000L..10_800_000L
        }
        if (rows.size < MIN_TIME_ORDERS) return null
        val km = rows.map { it.offerKm }
        val act = rows.map {
            ((it.deliveredMs - it.acceptMs) / 60000.0 - it.waitRestS / 60.0 - it.waitCustS / 60.0).coerceAtLeast(2.0)
        }
        val mk = avg(km)
        val ma = avg(act)
        var sxx = 0.0
        var sxy = 0.0
        for (i in km.indices) { sxx += (km[i] - mk) * (km[i] - mk); sxy += (km[i] - mk) * (act[i] - ma) }
        var b = if (sxx > 0.5) sxy / sxx else ma / mk
        var a = ma - b * mk
        // keep it sane: 1 to 6 minutes per km, 0 to 12 minutes of fixed time
        if (b < 1.0 || b > 6.0 || a < 0.0 || a > 12.0) {
            b = (ma / mk).coerceIn(1.0, 6.0)
            a = 0.0
        }
        return TimeModel(
            rows.size, a, b,
            avg(rows.map { it.waitRestS / 60.0 }), avg(rows.map { it.waitCustS / 60.0 })
        )
    }

    /** Minutes from accepting to delivering for an offer of [km], using the restaurant's own wait when it is known. */
    fun estimateMin(m: TimeModel, km: Double, rest: RStat?): Int {
        val restWait = if (rest != null && rest.n >= 2) rest.avgWaitS / 60.0 else m.avgRestWaitMin
        return Math.round(m.a + m.b * km + restWait + m.avgCustWaitMin).toInt().coerceAtLeast(1)
    }

    private fun bucket(rows: List<OrderRow>, keyOf: (Long) -> Int): List<BucketStat> =
        rows.groupBy { keyOf(it.acceptMs) }.map { (k, v) ->
            BucketStat(k, v.size, avg(v.map { it.payout }), avg(v.map { perKm(it) }.filter { it > 0.0 }))
        }

    fun byHour(rows: List<OrderRow>): List<BucketStat> = bucket(rows) {
        val c = Calendar.getInstance()
        c.timeInMillis = it
        c.get(Calendar.HOUR_OF_DAY)
    }

    fun byDay(rows: List<OrderRow>): List<BucketStat> = bucket(rows) {
        val c = Calendar.getInstance()
        c.timeInMillis = it
        c.get(Calendar.DAY_OF_WEEK)
    }

    fun hourLabel(h: Int): String {
        val h12 = if (h % 12 == 0) 12 else h % 12
        return h12.toString() + (if (h < 12) " am" else " pm")
    }

    fun dayLabel(d: Int): String =
        arrayOf("", "Sunday", "Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday")[d.coerceIn(1, 7)]

    private fun percentile(xs: List<Double>, p: Double): Double {
        val s = xs.sorted()
        val i = ((s.size - 1) * p).toInt().coerceIn(0, s.size - 1)
        return s[i]
    }

    private fun roundHalf(v: Double) = Math.round(v * 2.0) / 2.0

    /** Suggested green and yellow cut-offs from the offers the rider actually accepted. Null until enough orders. */
    fun suggest(ctx: Context, db: Db): Suggestion? {
        val rows = db.recentOrders(100000).filter { it.closed && it.offerPayout > 0.0 && it.offerKm > 0.3 }
        if (rows.size < MIN_ORDERS) return null
        val xs = rows.map { it.offerPayout / it.offerKm }
        var green = roundHalf(percentile(xs, 0.70))
        var yellow = roundHalf(percentile(xs, 0.30))
        if (green < yellow + 0.5) green = yellow + 0.5
        val real = db.realMileage()
        val cfg = AppSettings(ctx)
        val m = if (real != null && cfg.mileageKmpl > 0f && Math.abs(real - cfg.mileageKmpl) / cfg.mileageKmpl > 0.10) real else null
        return Suggestion(rows.size, green, yellow, m)
    }

    /** One line for the Home screen, or null when there is nothing worth saying. */
    fun headline(ctx: Context): String? {
        val cfg = AppSettings(ctx)
        val s = suggest(ctx, Db(ctx)) ?: return null
        val greenDiff = Math.abs(s.green - cfg.greenKm) >= 0.5
        val yellowDiff = Math.abs(s.yellow - cfg.yellowKm) >= 0.5
        if (!greenDiff && !yellowDiff && s.mileage == null) return null
        val bits = ArrayList<String>()
        if (greenDiff || yellowDiff) bits.add(String.format(Locale.US, "badge cut-offs ₹%.1f and ₹%.1f per km", s.yellow, s.green))
        if (s.mileage != null) bits.add(String.format(Locale.US, "mileage %.1f km/l", s.mileage))
        return "Suggestion from your orders: " + bits.joinToString(", ") + ". Tap to review."
    }
}

package com.riderhelper.app

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.location.Location
import android.os.Build
import androidx.core.app.NotificationCompat
import java.util.Locale

/**
 * Things the app was not sure about, gathered in one place so you can answer them when you are
 * not riding: a delivery whose amount was not read, an order whose restaurant name was not read,
 * and a stop-then-stop trip that looks like a delivery but has no order logged.
 * Nothing here is asked while an order is open.
 */
object Ask {
    enum class Kind { AMOUNT, NAME, TRIP }

    class Trip(
        val shiftId: Long, val pickupStart: Long, val pickupEnd: Long,
        val custStart: Long, val custEnd: Long, val distM: Double
    )

    class Q(
        val kind: Kind, val key: String, val title: String, val detail: String,
        val orderId: Long = -1L, val offerPayout: Double = 0.0, val trip: Trip? = null
    )

    private const val DAY = 24L * 3600 * 1000
    private const val CH = "questions"
    private const val ID_NOTE = 9001

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("questions", Context.MODE_PRIVATE)

    private fun skipped(ctx: Context): Set<String> = prefs(ctx).getStringSet("skipped", emptySet()) ?: emptySet()

    fun skip(ctx: Context, key: String) {
        val s = HashSet(skipped(ctx))
        s.add(key)
        // keep the list from growing forever
        val keep = if (s.size > 300) s.toList().takeLast(200).toSet() else s
        prefs(ctx).edit().putStringSet("skipped", keep).apply()
    }

    /** All open questions, newest first. Reads the database, so call it off the main thread. */
    fun list(ctx: Context): List<Q> {
        val db = Db(ctx)
        val now = System.currentTimeMillis()
        val skip = skipped(ctx)
        val out = ArrayList<Q>()
        val orders = db.ordersSince(now - 7 * DAY)

        for (o in orders) {
            val key = "amt:" + o.id
            if (o.closed && o.deliveredMs > 0 && o.payout <= 0.0 && key !in skip) {
                val name = if (ScreenReader.looksLikeName(o.restaurant)) o.restaurant else "an order"
                out.add(
                    Q(
                        Kind.AMOUNT, key, "How much did you earn?",
                        "Delivered $name at ${Clock.time(ctx, o.deliveredMs)}, but the amount was not read.",
                        o.id, o.offerPayout
                    )
                )
            }
        }
        for (o in orders) {
            val key = "name:" + o.id
            val settled = o.closed || now - o.acceptMs > 3 * 3600_000L
            if (settled && !ScreenReader.looksLikeName(o.restaurant) && key !in skip) {
                out.add(
                    Q(
                        Kind.NAME, key, "Which restaurant was this?",
                        "Order accepted at ${Clock.time(ctx, o.acceptMs)}" +
                            (if (o.offerPayout > 0) String.format(Locale.US, ", offer ₹%.0f", o.offerPayout) else "") +
                            ". The name was not read.",
                        o.id
                    )
                )
            }
        }
        out.addAll(trips(ctx, db, orders, skip, now))
        return out
    }

    // ---- trips that look like a delivery but have no order ----

    private class Stop(val shiftId: Long, val t0: Long, var t1: Long, val lat: Double, val lon: Double)

    private fun stops(pts: List<PtLite>): List<Stop> {
        val out = ArrayList<Stop>()
        var cur: Stop? = null
        val res = FloatArray(1)
        for (p in pts) {
            val c = cur
            if (c != null && c.shiftId == p.shiftId) {
                Location.distanceBetween(c.lat, c.lon, p.lat, p.lon, res)
                if (res[0] <= 70f) {
                    c.t1 = p.t
                    continue
                }
            }
            if (c != null && c.t1 - c.t0 >= 60_000L) out.add(c)
            cur = Stop(p.shiftId, p.t, p.t, p.lat, p.lon)
        }
        cur?.let { if (it.t1 - it.t0 >= 60_000L) out.add(it) }
        return out
    }

    private fun trips(ctx: Context, db: Db, orders: List<OrderLite>, skip: Set<String>, now: Long): List<Q> {
        val out = ArrayList<Q>()
        val from = now - 36 * 3600_000L
        val st = stops(db.pointsSince(from))
        val res = FloatArray(1)
        for (i in 0 until st.size - 1) {
            val a = st[i]
            val b = st[i + 1]
            if (a.shiftId != b.shiftId) continue
            // a stop cut off by the start of the window has a made-up start time
            if (a.t0 - from < 60_000L) continue
            val dwellA = a.t1 - a.t0
            val dwellB = b.t1 - b.t0
            val gap = b.t0 - a.t1
            Location.distanceBetween(a.lat, a.lon, b.lat, b.lon, res)
            val d = res[0]
            if (dwellA < 120_000L || dwellA > 45 * 60_000L || dwellB < 60_000L) continue
            if (d < 500f || d > 12_000f) continue
            if (gap < 2 * 60_000L || gap > 40 * 60_000L) continue
            val key = "trip:" + (a.t0 / 60_000L)
            if (key in skip) continue
            val busy = orders.any { o ->
                val s0 = o.acceptMs - 20 * 60_000L
                val s1 = o.endMs + 10 * 60_000L
                a.t0 <= s1 && b.t1 >= s0
            }
            if (busy) continue
            val trip = Trip(a.shiftId, a.t0, a.t1, b.t0, b.t1, db.trackedDistM(a.shiftId, a.t1, b.t0))
            out.add(
                Q(
                    Kind.TRIP, key, "Was this a delivery?",
                    String.format(
                        Locale.US, "You stopped %d min around %s, then %d min about %.1f km away. No order was logged.",
                        dwellA / 60_000L, Clock.time(ctx, a.t0), maxOf(1L, dwellB / 60_000L), d / 1000.0
                    ),
                    trip = trip
                )
            )
        }
        return out.sortedByDescending { it.trip?.pickupStart ?: 0L }
    }

    // ---- answers ----

    fun answerAmount(ctx: Context, orderId: Long, amount: Double): Boolean {
        val db = Db(ctx)
        val o = db.getOrder(orderId) ?: return false
        val cv = ContentValues()
        cv.put("payout", amount)
        db.updateOrder(orderId, cv)
        // the delivered time is the best time for the money
        val at = Db(ctx).ordersSince(0L).firstOrNull { it.id == orderId }?.deliveredMs?.takeIf { it > 0 }
            ?: maxOf(o.reachedCustMs, o.lastSeenMs, o.acceptMs)
        if (amount > 0) {
            db.addEarning(at, amount)
            try {
                Summary.checkGoal(ctx.applicationContext)
            } catch (e: Exception) {
            }
        }
        skip(ctx, "amt:$orderId")
        Diag.log(String.format(Locale.US, "Question answered: amount ₹%.0f for order %d", amount, orderId))
        return true
    }

    fun answerName(ctx: Context, orderId: Long, name: String): Boolean {
        val n = name.trim()
        if (n.length < 2) return false
        val cv = ContentValues()
        cv.put("restaurant", n)
        Db(ctx).updateOrder(orderId, cv)
        skip(ctx, "name:$orderId")
        Diag.log("Question answered: restaurant name for order $orderId")
        return true
    }

    /** Adds the missing order from the two stops. Times and distance come from the GPS trail. */
    fun answerTrip(ctx: Context, q: Q, amount: Double, name: String): Boolean {
        val t = q.trip ?: return false
        val db = Db(ctx)
        val id = db.insertOrder(t.shiftId, t.pickupStart, name.trim(), amount, 0.0, 0.0)
        val cv = ContentValues()
        cv.put("reached_pickup_ms", t.pickupStart)
        cv.put("pickup_done_ms", t.pickupEnd)
        cv.put("reached_cust_ms", t.custStart)
        cv.put("delivered_ms", t.custEnd)
        cv.put("last_seen_ms", t.custEnd)
        cv.put("payout", amount)
        cv.put("wait_rest_s", ((t.pickupEnd - t.pickupStart) / 1000L).toInt())
        cv.put("wait_cust_s", ((t.custEnd - t.custStart) / 1000L).toInt())
        cv.put("dist_m", t.distM)
        cv.put("closed", 1)
        db.updateOrder(id, cv)
        if (amount > 0) {
            db.addEarning(t.custEnd, amount)
            try {
                Summary.checkGoal(ctx.applicationContext)
            } catch (e: Exception) {
            }
        }
        skip(ctx, q.key)
        Diag.log(String.format(Locale.US, "Question answered: added a missing order, ₹%.0f, %.1f km", amount, t.distM / 1000.0))
        return true
    }

    // ---- telling you ----

    private fun ensureChannel(ctx: Context) {
        if (Build.VERSION.SDK_INT >= 26) {
            (ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager)
                .createNotificationChannel(NotificationChannel(CH, "Questions from the app", NotificationManager.IMPORTANCE_DEFAULT))
        }
    }

    /**
     * One quiet notification when there is something to answer. Never while an order is open,
     * and at most once every 30 minutes unless [force] (the end of a shift).
     */
    fun maybeNotify(ctx: Context, force: Boolean = false) {
        val now = System.currentTimeMillis()
        if (TrackingState.orderOpenNow(now)) return
        val p = prefs(ctx)
        if (!force && now - p.getLong("last_note_ms", 0L) < 30 * 60_000L) return
        val n = list(ctx)
        if (n.isEmpty()) {
            try {
                (ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).cancel(ID_NOTE)
            } catch (e: Exception) {
            }
            return
        }
        // do not repeat the same count over and over
        val sig = n.joinToString(",") { it.key }
        if (!force && p.getString("last_note_sig", "") == sig) return
        p.edit().putLong("last_note_ms", now).putString("last_note_sig", sig).apply()
        ensureChannel(ctx)
        val open = PendingIntent.getActivity(
            ctx, 0, Intent(ctx, QuestionsActivity::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val text = if (n.size == 1) n[0].title + " " + n[0].detail else "${n.size} things the app was not sure about. Tap to answer."
        val note = NotificationCompat.Builder(ctx, CH)
            .setContentTitle(if (n.size == 1) "One question" else "${n.size} questions")
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setSmallIcon(android.R.drawable.ic_menu_info_details)
            .setAutoCancel(true)
            .setContentIntent(open)
            .build()
        try {
            (ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).notify(ID_NOTE, note)
        } catch (e: Exception) {
        }
    }
}

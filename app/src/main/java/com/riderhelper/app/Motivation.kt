package com.riderhelper.app

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * Your own reasons, put in front of you at the moments they help: when a shift starts, after each
 * delivery, when you have been riding around without an order, and when you are about to stop early.
 * It only reminds and asks. It never blocks anything, and it backs off when you are tired or the phone is hot.
 */
object Motivation {
    private const val CH = "motivation"
    private const val ID_NUDGE = 9101
    private const val ID_TARGET = 9102
    private const val DEFAULT_COUNTDOWNS = "Python exam|26/10/2026\nC++ exam|18/11/2026\nOS exam|19/11/2026"

    const val DEFAULT_WHY = "This job is temporary. It is my stepping stone to a secure future and my M.Tech."

    fun defaultCountdowns() = DEFAULT_COUNTDOWNS

    class Progress(val orders: Int, val basis: Double, val onlineMs: Long)

    fun progress(ctx: Context): Progress {
        val cfg = AppSettings(ctx)
        val t = Summary.totals(ctx, startOfDay(), System.currentTimeMillis() + 1)
        return Progress(t.orders, if (cfg.goalNet) t.net else t.earned, t.onlineMs)
    }

    fun whyText(ctx: Context): String = AppSettings(ctx).whyText.trim()

    /** "Python exam: 11 days" for the nearest dates that are still ahead. */
    fun countdownLines(ctx: Context): List<String> {
        val raw = AppSettings(ctx).countdownsRaw
        val fmt = SimpleDateFormat("d/M/yyyy", Locale.US)
        fmt.isLenient = false
        val today = Calendar.getInstance()
        today.set(Calendar.HOUR_OF_DAY, 0)
        today.set(Calendar.MINUTE, 0)
        today.set(Calendar.SECOND, 0)
        today.set(Calendar.MILLISECOND, 0)
        val out = ArrayList<Pair<Long, String>>()
        for (line in raw.split('\n')) {
            val i = line.lastIndexOf('|')
            if (i <= 0) continue
            val label = line.substring(0, i).trim()
            val d: Date = try {
                fmt.parse(line.substring(i + 1).trim()) ?: continue
            } catch (e: Exception) {
                continue
            }
            val days = Math.round((d.time - today.timeInMillis) / 86_400_000.0)
            if (days < 0 || label.isEmpty()) continue
            val txt = when (days) {
                0L -> "$label: today"
                1L -> "$label: tomorrow"
                else -> "$label: $days days"
            }
            out.add(Pair(days, txt))
        }
        return out.sortedBy { it.first }.take(3).map { it.second }
    }

    /** "Today: 4 orders, ₹620 of ₹1200 net, 3 of 8 order target" */
    fun progressLine(ctx: Context): String {
        val cfg = AppSettings(ctx)
        val p = progress(ctx)
        val sb = StringBuilder()
        sb.append(if (p.orders == 1) "Today: 1 order" else "Today: ${p.orders} orders")
        if (cfg.dailyGoal > 0) {
            sb.append(String.format(Locale.US, ", ₹%.0f of ₹%d %s", p.basis.coerceAtLeast(0.0), cfg.dailyGoal, if (cfg.goalNet) "net" else "earned"))
        } else if (p.basis > 0) {
            sb.append(String.format(Locale.US, ", ₹%.0f", p.basis))
        }
        if (cfg.orderTarget > 0) sb.append(", target ${cfg.orderTarget} orders")
        return sb.toString()
    }

    // ---- shift start and each delivery ----

    fun startLine(ctx: Context): String? {
        val cfg = AppSettings(ctx)
        if (!cfg.motivationOn) return null
        val why = whyText(ctx)
        val goal = if (cfg.dailyGoal > 0) "Goal ₹${cfg.dailyGoal}" else ""
        val tgt = if (cfg.orderTarget > 0) (if (goal.isNotEmpty()) ", " else "") + "${cfg.orderTarget} orders" else ""
        val aim = if (goal.isNotEmpty() || tgt.isNotEmpty()) "Today: $goal$tgt" else ""
        val s = listOf(why, aim).filter { it.isNotEmpty() }.joinToString("\n")
        return s.ifEmpty { null }
    }

    /** Short text to add to the "Delivered" toast. Also tells you once a day when the order target is reached. */
    fun afterDelivery(ctx: Context): String {
        val cfg = AppSettings(ctx)
        if (!cfg.motivationOn) return ""
        val p = progress(ctx)
        val sb = StringBuilder("\n")
        sb.append(if (p.orders == 1) "1 order today" else "${p.orders} orders today")
        if (cfg.orderTarget > 0) {
            val left = cfg.orderTarget - p.orders
            sb.append(if (left > 0) ", $left to the target" else ", target reached")
        }
        if (cfg.dailyGoal > 0) {
            sb.append(String.format(Locale.US, ", ₹%.0f of ₹%d", p.basis.coerceAtLeast(0.0), cfg.dailyGoal))
        }
        if (cfg.orderTarget > 0 && p.orders >= cfg.orderTarget && cfg.targetNotifiedDay != startOfDay()) {
            cfg.targetNotifiedDay = startOfDay()
            post(ctx, ID_TARGET, "Order target reached", "${p.orders} orders today. Keep going if you feel good, or stop with a clear mind.")
        }
        return sb.toString()
    }

    // ---- riding around without an order ----

    /** Builds and posts one gentle nudge. Call from a background thread. [n] is 1, 2 or 3 for this stretch. */
    fun nudge(ctx: Context, idleMin: Int, n: Int) {
        val cfg = AppSettings(ctx)
        val p = progressLine(ctx)
        val why = whyText(ctx)
        val spots = usualSpots(ctx)
        val body = when (n) {
            1 -> "No order for $idleMin min. Park at a busy spot and wait instead of riding around, it saves petrol.\n" +
                (if (spots.isNotEmpty()) spots + "\n" else "") + p
            2 -> (if (why.isNotEmpty()) why + "\n" else "") + "One order at a time. " + p
            else -> "Still no order. A short break is fine too.\n" + p
        }
        post(ctx, ID_NUDGE, if (n == 1) "Waiting for the next order?" else "Keep it simple", body)
        Diag.log("Motivation nudge $n after $idleMin min")
    }

    /** The restaurants you got orders from around this time of day over the last 30 days. */
    private fun usualSpots(ctx: Context): String {
        try {
            val now = System.currentTimeMillis()
            val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
            val counts = HashMap<String, Int>()
            val c = Calendar.getInstance()
            for (o in Db(ctx).ordersSince(now - 30L * 86_400_000L)) {
                if (!o.closed || !ScreenReader.looksLikeName(o.restaurant)) continue
                c.timeInMillis = o.acceptMs
                val h = c.get(Calendar.HOUR_OF_DAY)
                val d = Math.abs(h - hour)
                if (minOf(d, 24 - d) <= 1) counts[o.restaurant] = (counts[o.restaurant] ?: 0) + 1
            }
            val top = counts.entries.filter { it.value >= 2 }.sortedByDescending { it.value }.take(2).map { it.key }
            if (top.isEmpty()) return ""
            return "Around this time you usually got orders from " + top.joinToString(" and ") + "."
        } catch (e: Exception) {
            return ""
        }
    }

    // ---- stopping early ----

    /** Text for the "Stop now?" box, or null when there is no reason to ask (goal reached, long day, phone very hot). */
    fun frictionText(ctx: Context): String? {
        val cfg = AppSettings(ctx)
        if (!cfg.motivationOn || !cfg.quitFrictionOn || !TrackingState.active) return null
        val now = System.currentTimeMillis()
        if (now - TrackingState.startMs >= 10L * 3_600_000L) return null
        val hot = TempMonitor.read(ctx)
        if (hot != null && hot.c >= cfg.tempWarnC + 3) return null
        val p = progress(ctx)
        val goalLeft = cfg.dailyGoal > 0 && p.basis < cfg.dailyGoal
        val targetLeft = cfg.orderTarget > 0 && p.orders < cfg.orderTarget
        if (!goalLeft && !targetLeft) return null
        val sb = StringBuilder(progressLine(ctx))
        val h = p.onlineMs / 3_600_000.0
        sb.append(String.format(Locale.US, ", %.1f h online.", h))
        val why = whyText(ctx)
        if (why.isNotEmpty()) sb.append("\n\n").append(why)
        sb.append("\n\nIf you are tired, it is too hot or it is not safe, stopping is the right call.")
        return sb.toString()
    }

    // ---- notifications ----

    private fun post(ctx: Context, id: Int, title: String, text: String) {
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(NotificationChannel(CH, "Motivation", NotificationManager.IMPORTANCE_DEFAULT))
        }
        val open = PendingIntent.getActivity(ctx, 0, Intent(ctx, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val n = NotificationCompat.Builder(ctx, CH)
            .setContentTitle(title)
            .setContentText(text.substringBefore('\n'))
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setSmallIcon(android.R.drawable.ic_menu_info_details)
            .setAutoCancel(true)
            .setContentIntent(open)
            .build()
        try {
            nm.notify(id, n)
        } catch (e: Exception) {
        }
    }
}

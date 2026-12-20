package com.riderhelper.app

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import java.util.Calendar
import java.util.Locale

/** Shift and day summaries, the 23:00 alarm and the goal-reached alert. Standard notifications, so a watch mirrors them. */
object Summary {
    const val ACTION_DAY = "com.riderhelper.app.DAY_SUMMARY"
    private const val CH = "summary"
    const val ID_SHIFT = 41
    const val ID_DAY = 42
    const val ID_GOAL = 43

    private fun ensureChannel(ctx: Context) {
        if (Build.VERSION.SDK_INT >= 26) {
            (ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager)
                .createNotificationChannel(NotificationChannel(CH, "Summaries and goal", NotificationManager.IMPORTANCE_DEFAULT))
        }
    }

    fun post(ctx: Context, id: Int, title: String, text: String) {
        ensureChannel(ctx)
        val open = PendingIntent.getActivity(ctx, 0, Intent(ctx, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val n = NotificationCompat.Builder(ctx, CH)
            .setContentTitle(title)
            .setContentText(text.lineSequence().first())
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setSmallIcon(android.R.drawable.ic_menu_info_details)
            .setAutoCancel(true)
            .setContentIntent(open)
            .build()
        try {
            (ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).notify(id, n)
        } catch (e: Exception) {
        }
    }

    class Totals(
        val orders: Int, val earned: Double, val km: Double, val onlineMs: Long,
        val fuel: Double, val avgRestWaitS: Int, val avgCustWaitS: Int, val breaks: Int,
        val climbM: Double = 0.0, val descentM: Double = 0.0, val temp: TempStats? = null
    ) {
        val net get() = earned - fuel
    }

    /** Everything that started in [from, to). The live shift counts too. */
    fun totals(ctx: Context, from: Long, to: Long): Totals {
        val db = Db(ctx)
        val cfg = AppSettings(ctx)
        val now = System.currentTimeMillis()
        var km = 0.0
        var online = 0L
        var breaks = 0
        var climb = 0.0
        var descent = 0.0
        for (r in db.listShifts()) {
            if (r.startMs in from until to) {
                val live = TrackingState.active && TrackingState.shiftId == r.id
                km += (if (live) TrackingState.distanceM else r.distanceM) / 1000.0
                online += (if (r.endMs > 0) r.endMs else now) - r.startMs
                breaks += if (live) TrackingState.breaks else r.breaks
                climb += if (live) TrackingState.ascentM else r.ascentM
                descent += if (live) TrackingState.descentM else r.descentM
            }
        }
        val earned = db.earningsSum(from, to)
        val cnt = db.earningsCount(from, to)
        val w = db.orderWaits(from, to)
        return Totals(cnt, earned, km, online, km * cfg.costPerKm(), w[0], w[1], breaks, climb, descent, db.tempStats(from, to, 400))
    }

    fun format(t: Totals): String {
        val sb = StringBuilder()
        sb.append(String.format(Locale.US, "₹%.0f earned from %d orders, net ₹%.0f\n", t.earned, t.orders, t.net))
        sb.append(String.format(Locale.US, "%.1f km, fuel ~₹%.0f", t.km, t.fuel))
        if (t.km > 0.5) sb.append(String.format(Locale.US, ", net ₹%.1f/km", t.net / t.km))
        sb.append('\n')
        if (t.onlineMs > 60_000L) {
            sb.append("Online ${fmtDur(t.onlineMs)}")
            val h = t.onlineMs / 3_600_000.0
            if (h > 0.1) sb.append(String.format(Locale.US, ", net ₹%.0f/hour", t.net / h))
            sb.append('\n')
        }
        if (t.avgRestWaitS > 0 || t.avgCustWaitS > 0) {
            sb.append("Average wait: restaurant ${t.avgRestWaitS / 60}m, customer ${t.avgCustWaitS / 60}m\n")
        }
        if (t.climbM >= 1.0) {
            sb.append(String.format(Locale.US, "Elevation: climbed %d m, descended %d m\n", t.climbM.toInt(), t.descentM.toInt()))
        }
        t.temp?.let {
            sb.append(String.format(Locale.US, "Phone temperature: avg %.0f, max %.0f °C", it.avgC, it.maxC))
            if (it.minutesOver > 0) sb.append(", ${it.minutesOver} min above 40 °C")
            sb.append('\n')
            if (it.maxCpuC > 0.0) sb.append(String.format(Locale.US, "Chip temperature: avg %.0f, max %.0f °C\n", it.avgCpuC, it.maxCpuC))
        }
        if (t.breaks > 0) sb.append("Breaks: ${t.breaks}")
        return sb.toString().trim()
    }

    fun postShift(ctx: Context, startMs: Long, endMs: Long) {
        if (!AppSettings(ctx).shiftSummaryOn) return
        val t = totals(ctx, startMs, endMs + 1)
        if (t.km < 0.1 && t.orders == 0) return
        post(ctx, ID_SHIFT, "Shift summary", format(t))
    }

    fun postDay(ctx: Context) {
        val cfg = AppSettings(ctx)
        if (!cfg.daySummaryOn) return
        val t = totals(ctx, startOfDay(), System.currentTimeMillis() + 1)
        if (t.km < 0.1 && t.orders == 0) return
        post(ctx, ID_DAY, "Today's summary", format(t))
    }

    /** The number the daily goal is measured on, same as the main screen. */
    fun goalBasis(ctx: Context): Double {
        val cfg = AppSettings(ctx)
        val t = totals(ctx, startOfDay(), System.currentTimeMillis() + 1)
        return if (cfg.goalNet) t.net else t.earned
    }

    /** Call after an earning is saved. Tells you once per day when the goal is reached. */
    fun checkGoal(ctx: Context): Boolean {
        val cfg = AppSettings(ctx)
        val goal = cfg.dailyGoal
        if (goal <= 0 || !cfg.goalNotifyOn) return false
        val day = startOfDay()
        if (cfg.goalNotifiedDay == day) return false
        val basis = goalBasis(ctx)
        if (basis < goal) return false
        cfg.goalNotifiedDay = day
        post(
            ctx, ID_GOAL, "Daily goal reached",
            String.format(Locale.US, "₹%.0f %s today, goal was ₹%d.", basis, if (cfg.goalNet) "net" else "earned", goal)
        )
        return true
    }

    // ---- the 23:00 alarm (inexact on purpose: no special permission needed) ----

    private fun pi(ctx: Context): PendingIntent = PendingIntent.getBroadcast(
        ctx, 9, Intent(ctx, SummaryReceiver::class.java).setAction(ACTION_DAY),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    )

    fun schedule(ctx: Context) {
        val am = ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val cfg = AppSettings(ctx)
        am.cancel(pi(ctx))
        if (!cfg.daySummaryOn) return
        val c = Calendar.getInstance()
        c.set(Calendar.HOUR_OF_DAY, cfg.daySummaryHour.coerceIn(0, 23))
        c.set(Calendar.MINUTE, 0)
        c.set(Calendar.SECOND, 0)
        c.set(Calendar.MILLISECOND, 0)
        if (c.timeInMillis <= System.currentTimeMillis() + 60_000L) c.add(Calendar.DAY_OF_YEAR, 1)
        try {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, c.timeInMillis, pi(ctx))
        } catch (e: Exception) {
        }
    }
}

class SummaryReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        when (intent.action) {
            Summary.ACTION_DAY -> {
                Summary.postDay(ctx)
                Summary.schedule(ctx)
            }
            AutoBackup.ACTION -> {
                val pending = goAsync()
                val app = ctx.applicationContext
                Thread {
                    try {
                        if (AppSettings(app).autoBackupOn) AutoBackup.run(app)
                    } finally {
                        AutoBackup.schedule(app)
                        pending.finish()
                    }
                }.start()
            }
            Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED -> {
                Summary.schedule(ctx)
                AutoBackup.schedule(ctx)
            }
        }
    }
}

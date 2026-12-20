package com.riderhelper.app

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import java.util.Locale
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/** One reading: battery temperature in tenths of a degree, charging or not, and Android's heat status (-1 if unknown). */
class TempReading(val c10: Int, val charging: Boolean, val thermal: Int) {
    val c: Double get() = c10 / 10.0
}

/** Phone temperature from what Android reports to normal apps: the battery sensor and the system heat status. */
object TempMonitor {
    private const val CH = "phone_temp"
    private const val ID_HOT = 44

    /** latest chip temperature from root, and when it was read; null / 0 until the first answer */
    @Volatile var lastCpuC: Double? = null
    @Volatile var lastCpuMs = 0L
    @Volatile var lastZone = ""
    private val busy = AtomicBoolean(false)

    /**
     * Reads the thermal sensors through su. It only reads files under /sys/class/thermal and never writes.
     * Blocks, so call it from a background thread. Null when root says no or does not answer.
     */
    fun readRootCpu(): Double? {
        try {
            val cmd = "for z in /sys/class/thermal/thermal_zone*; do echo \"\$(cat \$z/type 2>/dev/null) \$(cat \$z/temp 2>/dev/null)\"; done"
            val p = ProcessBuilder("su", "-c", cmd).redirectErrorStream(true).start()
            if (!p.waitFor(8, TimeUnit.SECONDS)) {
                p.destroy()
                return null
            }
            val zones = ArrayList<Pair<String, Double>>()
            for (line in p.inputStream.bufferedReader().readLines()) {
                val i = line.lastIndexOf(' ')
                if (i <= 0) continue
                val raw = line.substring(i + 1).trim().toLongOrNull() ?: continue
                val v = if (Math.abs(raw) > 1000) raw / 1000.0 else raw.toDouble()
                if (v < 5.0 || v > 125.0) continue
                zones.add(Pair(line.substring(0, i).trim(), v))
            }
            if (zones.isEmpty()) return null
            val cpuLike = Regex("(?i)cpu|soc|tsens|gold|prime|silver|big|little")
            val skip = Regex("(?i)batt|usb|charger|vbat|modem|mdm|wlan|camera|xo|quiet|pa-therm|ddr|gpu|npu|display")
            val pick = zones.filter { cpuLike.containsMatchIn(it.first) && !skip.containsMatchIn(it.first) }
                .ifEmpty { zones.filter { !skip.containsMatchIn(it.first) } }
                .maxByOrNull { it.second } ?: return null
            lastZone = pick.first
            return pick.second
        } catch (e: Exception) {
            return null
        }
    }

    /** Reads the chip temperature in the background and keeps the answer in lastCpuC. */
    fun refreshCpuAsync() {
        if (!busy.compareAndSet(false, true)) return
        Thread {
            try {
                val v = readRootCpu()
                if (v != null) {
                    lastCpuC = v
                    lastCpuMs = System.currentTimeMillis()
                }
            } finally {
                busy.set(false)
            }
        }.start()
    }

    /** The chip temperature if it was read in the last 3 minutes. */
    fun freshCpuC(): Double? = if (System.currentTimeMillis() - lastCpuMs < 180_000L) lastCpuC else null

    fun read(ctx: Context): TempReading? {
        val i = try {
            ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        } catch (e: Exception) {
            null
        } ?: return null
        val t = i.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE)
        if (t == Int.MIN_VALUE) return null
        val plugged = i.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
        var thermal = -1
        if (Build.VERSION.SDK_INT >= 29) {
            try {
                thermal = (ctx.getSystemService(Context.POWER_SERVICE) as PowerManager).currentThermalStatus
            } catch (e: Exception) {
            }
        }
        return TempReading(t, plugged, thermal)
    }

    /** Short text for the Ride details screen. */
    fun label(ctx: Context, r: TempReading): String {
        val warn = AppSettings(ctx).tempWarnC
        val base = when {
            r.c >= warn + 3 -> "Very hot"
            r.c >= warn -> "Hot"
            r.c >= warn - 5 -> "Warm"
            else -> "Normal"
        }
        val slow = when (r.thermal) {
            1 -> ", light throttling"
            2 -> ", slowing down"
            3, 4, 5, 6 -> ", heavy throttling"
            else -> ""
        }
        return base + slow
    }

    fun warn(ctx: Context, r: TempReading, cpuC: Double? = null) {
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(NotificationChannel(CH, "Phone temperature", NotificationManager.IMPORTANCE_HIGH))
        }
        val open = PendingIntent.getActivity(ctx, 0, Intent(ctx, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val text = String.format(Locale.US, "The phone is at %.0f °C", r.c) +
            (if (cpuC != null) String.format(Locale.US, " (chip %.0f °C)", cpuC) else "") +
            (if (r.thermal >= 2) " and is slowing itself down" else "") +
            ". Take it out of the sun or the holder, close other apps" +
            (if (r.charging) ", and unplug the charger for a while." else ".")
        val n = NotificationCompat.Builder(ctx, CH)
            .setContentTitle("Phone is hot")
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setSmallIcon(android.R.drawable.ic_dialog_alert)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(open)
            .build()
        try {
            nm.notify(ID_HOT, n)
        } catch (e: Exception) {
        }
    }
}

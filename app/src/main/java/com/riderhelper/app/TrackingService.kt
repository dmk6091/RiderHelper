package com.riderhelper.app

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Handler
import android.widget.Toast
import android.os.Bundle
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import java.util.Locale

class TrackingService : Service(), LocationListener, SensorEventListener {

    companion object {
        const val ACTION_START = "com.riderhelper.app.START"
        const val ACTION_STOP = "com.riderhelper.app.STOP"
        const val ACTION_SNOOZE = "com.riderhelper.app.SNOOZE"
        const val ACTION_BREAK_START = "com.riderhelper.app.BREAK_START"
        const val ACTION_PAUSE_RETURN = "com.riderhelper.app.PAUSE_RETURN"
        const val PREFS = "rider"
        const val KEY_ACTIVE = "active_shift"
        private const val CHANNEL = "tracking"
        private const val CHANNEL_BREAK = "breaks"
        private const val NOTIF_ID = 1
        private const val NOTIF_BREAK = 2
    }

    private lateinit var lm: LocationManager
    private lateinit var sm: SensorManager
    private lateinit var db: Db
    private lateinit var cfg: AppSettings
    private var pressureSensor: Sensor? = null
    private var wakeLock: PowerManager.WakeLock? = null

    private var prevFix: Location? = null
    private var base: Location? = null
    private var rejects = 0
    private var sinceSave = 0
    private var tracking = false
    private val st = TrackingState

    // elevation
    private var pSmooth = Float.NaN
    private var baroAlt = Double.NaN
    private var offset = Double.NaN
    private var gpsSmooth = Double.NaN
    private var refAlt = Double.NaN

    // breaks
    private var lastMoveMs = 0L
    private var nextReminderAt = 0L          // not before this time (snooze, or the gap between repeats)
    private var longDayNotified = false
    private var movingAtBreak = 0L           // moving time at the last break, to count riding since then
    private var breakUntil = 0L              // end of a break you started with the button; 0 = none
    private var breakStartMs = 0L
    private var lastBreakCheck = 0L

    override fun onCreate() {
        super.onCreate()
        lm = getSystemService(Context.LOCATION_SERVICE) as LocationManager
        sm = getSystemService(Context.SENSOR_SERVICE) as SensorManager
        pressureSensor = sm.getDefaultSensor(Sensor.TYPE_PRESSURE)
        st.hasBaro = pressureSensor != null
        db = Db(this)
        cfg = AppSettings(this)
        if (Build.VERSION.SDK_INT >= 26) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL, "Shift tracking", NotificationManager.IMPORTANCE_LOW)
            )
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_BREAK, "Break reminders", NotificationManager.IMPORTANCE_HIGH)
            )
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopShift()
                return START_NOT_STICKY
            }
            ACTION_BREAK_START -> {
                startBreak(System.currentTimeMillis())
                if (!tracking) {
                    stopSelf()
                    return START_NOT_STICKY
                }
                return START_STICKY
            }
            ACTION_SNOOZE -> {
                nextReminderAt = System.currentTimeMillis() + (intent?.getIntExtra("min", 15) ?: 15) * 60_000L
                (getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).cancel(NOTIF_BREAK)
                if (!tracking) {
                    stopSelf()
                    return START_NOT_STICKY
                }
                return START_STICKY
            }
            ACTION_PAUSE_RETURN -> {
                cfg.returnPausedUntil = System.currentTimeMillis() + 15 * 60_000L
                if (!tracking) {
                    stopSelf()
                    return START_NOT_STICKY
                }
                updateNotification()
                return START_STICKY
            }
            ACTION_START -> {
                RootCheck.checkAndToast(this)
                startNewShift()
            }
            else -> resumeShift()
        }
        return START_STICKY
    }

    private fun prefs() = getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun hasLocationPermission() =
        ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED

    private fun goForeground() {
        val n = buildNotification("Starting...")
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
        } else {
            startForeground(NOTIF_ID, n)
        }
    }

    private fun initAfterStart(now: Long) {
        pSmooth = Float.NaN
        baroAlt = Double.NaN
        offset = Double.NaN
        gpsSmooth = Double.NaN
        refAlt = Double.NaN
        lastMoveMs = now
        st.lastBreakEnd = now
        nextReminderAt = 0L
        movingAtBreak = st.movingMs
        breakUntil = 0L
        longDayNotified = false
    }

    /** A short on-screen message with the time, if toasts are switched on in Settings. */
    private fun toast(msg: String) {
        if (!cfg.toastsOn) return
        val text = msg + "  ·  " + Clock.time(applicationContext, System.currentTimeMillis())
        Handler(Looper.getMainLooper()).post {
            try {
                Toast.makeText(applicationContext, text, Toast.LENGTH_SHORT).show()
            } catch (e: Exception) {
            }
        }
    }

    private fun startNewShift() {
        if (tracking) return
        if (!hasLocationPermission()) {
            stopSelf()
            return
        }
        goForeground()
        val now = System.currentTimeMillis()
        val id = db.startShift(now)
        prefs().edit().putLong(KEY_ACTIVE, id).apply()
        st.reset(id, now)
        initAfterStart(now)
        if (cfg.inspectorAuto) cfg.inspectorOn = true
        toast("Shift started")
        try { Motivation.startLine(applicationContext)?.let { toast(it) } } catch (e: Exception) { }
        Diag.ctx = applicationContext
        Diag.log("Shift started")
        beginUpdates()
    }

    private fun resumeShift() {
        if (tracking) return
        val id = prefs().getLong(KEY_ACTIVE, -1L)
        if (id == -1L || !hasLocationPermission()) {
            stopSelf()
            return
        }
        val row = db.getShift(id)
        if (row == null) {
            prefs().edit().remove(KEY_ACTIVE).apply()
            stopSelf()
            return
        }
        goForeground()
        st.restore(row)
        initAfterStart(System.currentTimeMillis())
        if (cfg.inspectorAuto) cfg.inspectorOn = true
        beginUpdates()
    }

    private fun beginUpdates() {
        try {
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "riderhelper:tracking").apply {
                acquire(12 * 60 * 60 * 1000L)
            }
            lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 2000L, 0f, this, Looper.getMainLooper())
            pressureSensor?.let { sm.registerListener(this, it, 1_000_000) }
            tracking = true
            updateNotification()
        } catch (e: SecurityException) {
            stopSelf()
        }
    }

    private fun saveToDb(endMs: Long) {
        if (st.shiftId < 0) return
        db.updateShift(
            st.shiftId, st.distanceM, st.maxSpeedMps, st.movingMs,
            st.ascentM, st.descentM, st.minAlt, st.maxAlt, st.breaks, endMs
        )
    }

    private fun stopShift() {
        toast("Shift ended")
        Diag.log("Shift ended")
        if (tracking) {
            lm.removeUpdates(this)
            sm.unregisterListener(this)
            saveToDb(System.currentTimeMillis())
        } else {
            // Service was restarted just to stop a shift that was left open.
            val id = prefs().getLong(KEY_ACTIVE, -1L)
            val row = if (id != -1L) db.getShift(id) else null
            if (row != null) {
                db.updateShift(
                    row.id, row.distanceM, row.maxSpeed, row.movingMs,
                    row.ascentM, row.descentM, row.minAlt, row.maxAlt, row.breaks,
                    System.currentTimeMillis()
                )
            }
        }
        tracking = false
        val endedId = prefs().getLong(KEY_ACTIVE, -1L)
        prefs().edit().remove(KEY_ACTIVE).apply()
        st.active = false
        try {
            db.getShift(endedId)?.let { Summary.postShift(applicationContext, it.startMs, System.currentTimeMillis()) }
            val appCtx = applicationContext
            Thread { try { Ask.maybeNotify(appCtx, true) } catch (e: Exception) { } }.start()
        } catch (e: Exception) {
        }
        if (cfg.inspectorAuto) cfg.inspectorOn = false
        (getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).cancel(NOTIF_BREAK)
        wakeLock?.let { if (it.isHeld) it.release() }
        wakeLock = null
        if (Build.VERSION.SDK_INT >= 24) {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } else {
            @Suppress("DEPRECATION")
            stopForeground(true)
        }
        stopSelf()
    }

    // ---- elevation ----

    override fun onSensorChanged(event: SensorEvent) {
        if (!tracking || event.sensor.type != Sensor.TYPE_PRESSURE) return
        val p = event.values[0]
        pSmooth = if (pSmooth.isNaN()) p else pSmooth * 0.8f + p * 0.2f
        baroAlt = SensorManager.getAltitude(SensorManager.PRESSURE_STANDARD_ATMOSPHERE, pSmooth).toDouble()
        if (!offset.isNaN()) updateElevation(baroAlt + offset)
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

    /** GPS height above sea level, or null if the fix is too uncertain. */
    private fun gpsAltitude(loc: Location): Double? {
        if (Build.VERSION.SDK_INT >= 34 && loc.hasMslAltitude()) {
            val okAcc = !loc.hasMslAltitudeAccuracy() || loc.mslAltitudeAccuracyMeters <= 30f
            return if (okAcc) loc.mslAltitudeMeters else null
        }
        if (!loc.hasAltitude()) return null
        if (Build.VERSION.SDK_INT >= 26 && loc.hasVerticalAccuracy() && loc.verticalAccuracyMeters > 30f) return null
        return loc.altitude
    }

    private fun handleGpsAlt(ga: Double) {
        if (pressureSensor != null && !baroAlt.isNaN()) {
            // Barometer gives the changes, GPS slowly corrects the absolute level.
            val diff = ga - baroAlt
            offset = if (offset.isNaN()) diff else offset * 0.97 + diff * 0.03
            updateElevation(baroAlt + offset)
        } else {
            gpsSmooth = if (gpsSmooth.isNaN()) ga else gpsSmooth * 0.8 + ga * 0.2
            updateElevation(gpsSmooth)
        }
    }

    private fun updateElevation(e: Double) {
        st.altM = e
        if (e < st.minAlt) st.minAlt = e
        if (e > st.maxAlt) st.maxAlt = e
        if (refAlt.isNaN()) {
            refAlt = e
            return
        }
        val d = e - refAlt
        if (d >= 3.0) {
            st.ascentM = st.ascentM + d
            refAlt = e
        } else if (d <= -3.0) {
            st.descentM = st.descentM - d
            refAlt = e
        }
    }

    // ---- GPS ----

    override fun onLocationChanged(loc: Location) {
        if (!tracking) return
        if (loc.hasAccuracy() && loc.accuracy > 30f) return
        val acc = if (loc.hasAccuracy()) loc.accuracy else 15f
        st.accuracy = acc
        st.lastFixMs = System.currentTimeMillis()
        st.fixes = st.fixes + 1
        st.lastLat = loc.latitude
        st.lastLon = loc.longitude

        gpsAltitude(loc)?.let { handleGpsAlt(it) }
        val alt = if (st.altM.isNaN()) NO_ALT else st.altM

        val prev = prevFix
        val b = base
        if (prev == null || b == null) {
            prevFix = loc
            base = loc
            db.addPoint(st.shiftId, loc.time, loc.latitude, loc.longitude, 0f, acc, alt)
            return
        }

        val dtFix = (loc.time - prev.time) / 1000.0
        if (dtFix <= 0.0) return
        val fixDist = prev.distanceTo(loc)

        // Ignore GPS jumps (over 144 km/h between fixes). If it keeps happening, accept the new position.
        if (fixDist / dtFix > 40.0) {
            rejects++
            if (rejects > 5) {
                base = loc
                prevFix = loc
                rejects = 0
            }
            return
        }
        rejects = 0

        val speed = if (loc.hasSpeed()) loc.speed else (fixDist / dtFix).toFloat()
        val dBase = b.distanceTo(loc)
        val threshold = maxOf(4f, acc * 0.5f)

        if (dBase >= threshold && speed > 0.8f) {
            st.distanceM = st.distanceM + dBase
            st.movingMs = st.movingMs + (dtFix * 1000).toLong()
            if (acc <= 20f && speed <= 33f && speed > st.maxSpeedMps) st.maxSpeedMps = speed
            base = loc
            db.addPoint(st.shiftId, loc.time, loc.latitude, loc.longitude, speed, acc, alt)

            // A long gap since the last movement means you took a break.
            // Waiting at a restaurant or customer during an open order is not a break.
            val gap = loc.time - lastMoveMs
            if (gap >= cfg.breakMinMin * 60_000L && lastMoveMs >= st.lastBreakEnd && !TrackingState.orderOpenNow(System.currentTimeMillis())) {
                st.breaks = st.breaks + 1
                st.lastBreakEnd = loc.time
                movingAtBreak = st.movingMs
                nextReminderAt = 0L
                toast("Break logged")
                Diag.log("Break logged")
                (getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).cancel(NOTIF_BREAK)
            }
            lastMoveMs = loc.time
        }
        st.speedMps = if (speed > 0.8f) speed else 0f
        prevFix = loc

        checkReminders(System.currentTimeMillis())
        checkNudge(System.currentTimeMillis())
        checkTemp(System.currentTimeMillis())

        sinceSave++
        if (sinceSave >= 10) {
            sinceSave = 0
            saveToDb(0L)
            updateNotification()
        }
    }

    @Deprecated("Required on older Android versions")
    override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
    override fun onProviderEnabled(provider: String) {}
    override fun onProviderDisabled(provider: String) {}

    // ---- phone temperature ----

    private var lastTempMs = 0L
    private var lastTempWarnMs = 0L

    /** About once a minute: save the temperature, and warn when the phone is getting too hot. */
    private fun checkTemp(now: Long) {
        if (now - lastTempMs < 60_000L) return
        lastTempMs = now
        val r = TempMonitor.read(this) ?: return
        if (cfg.rootTempOn) {
            // su can be slow, so ask it off the main thread
            Thread {
                val cpu = TempMonitor.readRootCpu()
                if (cpu != null) {
                    TempMonitor.lastCpuC = cpu
                    TempMonitor.lastCpuMs = System.currentTimeMillis()
                }
                finishTemp(now, r, cpu)
            }.start()
        } else {
            finishTemp(now, r, null)
        }
    }

    private fun finishTemp(now: Long, r: TempReading, cpu: Double?) {
        db.addTemp(now, r.c10, r.thermal, r.charging, if (cpu != null) Math.round(cpu * 10).toInt() else 0)
        val cpuHot = cpu != null && cpu >= cfg.tempWarnCpuC
        val hot = r.c >= cfg.tempWarnC || r.thermal >= 2 || cpuHot
        if (cfg.tempWarnOn && hot && now - lastTempWarnMs > 10 * 60_000L) {
            lastTempWarnMs = now
            TempMonitor.warn(this, r, cpu)
            toast(String.format(Locale.US, "Phone is hot: %.0f °C", r.c))
            Diag.log(String.format(Locale.US, "Phone hot warning: battery %.1f °C, chip %s, thermal status %d", r.c, cpu?.let { "%.0f".format(Locale.US, it) } ?: "n/a", r.thermal))
        }
    }

    // ---- nudges when you ride around without an order ----

    private var nudgeBase = 0L
    private var nudgeN = 0
    private var lastNudgeCheck = 0L
    private val nudgeBusy = java.util.concurrent.atomic.AtomicBoolean(false)

    /**
     * A gentle nudge after a stretch without an order, only while you are moving (waiting at a busy spot is
     * what we want). Quiet when the goal and target are done, the day is long, or the phone is very hot.
     */
    private fun checkNudge(now: Long) {
        if (!cfg.motivationOn || !cfg.nudgeOn) return
        if (now - lastNudgeCheck < 30_000L) return
        lastNudgeCheck = now
        if (TrackingState.orderOpenNow(now)) return
        if (now - lastMoveMs >= 2 * 60_000L) return
        if (breakUntil > 0L || breakDue(now)) return
        if (!nudgeBusy.compareAndSet(false, true)) return
        val appCtx = applicationContext
        val shiftId = st.shiftId
        val startMs = st.startMs
        Thread {
            try {
                val base = maxOf(db.lastOrderEndMs(shiftId), startMs)
                if (base != nudgeBase) {
                    nudgeBase = base
                    nudgeN = 0
                }
                val step = cfg.nudgeMin.coerceIn(5, 60) * 60_000L
                val idle = now - base
                if (nudgeN >= 3 || idle < step * (nudgeN + 1)) return@Thread
                val longDay = cfg.maxShiftHours > 0 && now - startMs >= cfg.maxShiftHours * 3_600_000L
                val tr = TempMonitor.read(appCtx)
                val hot = tr != null && tr.c >= cfg.tempWarnC + 3
                if (longDay || hot) return@Thread
                val p = Motivation.progress(appCtx)
                val goalDone = cfg.dailyGoal > 0 && p.basis >= cfg.dailyGoal
                val targetDone = cfg.orderTarget <= 0 || p.orders >= cfg.orderTarget
                if (goalDone && targetDone) return@Thread
                nudgeN++
                Motivation.nudge(appCtx, (idle / 60_000L).toInt(), nudgeN)
            } catch (e: Exception) {
            } finally {
                nudgeBusy.set(false)
            }
        }.start()
    }

    // ---- reminders ----

    private fun checkReminders(now: Long) {
        if (!cfg.remindersOn) return
        if (now - lastBreakCheck < 5_000L) return
        lastBreakCheck = now

        // a break you started with the button
        if (breakUntil > 0L) {
            if (TrackingState.orderOpenNow(now) || lastMoveMs > breakStartMs + 90_000L) {
                breakUntil = 0L
                toast("Break cancelled, you are moving again")
            } else if (now >= breakUntil) {
                endBreak(now)
            }
            return
        }

        if (breakDue(now) && now >= nextReminderAt) {
            val kind = momentKind(now)
            if (kind != 0) {
                notifyBreak(now - st.lastBreakEnd, hotNow(), kind, idleMinutes)
                nextReminderAt = now + 20 * 60_000L
            }
        }
        val maxMs = cfg.maxShiftHours * 3_600_000L
        if (!longDayNotified && maxMs > 0 && now - st.startMs >= maxMs && momentKind(now) != 0) {
            longDayNotified = true
            notifyLongDay(now - st.startMs)
        }
    }

    /** True when the phone or the hour says it is hot: midday, or the battery close to its warning temperature. */
    private fun hotNow(): Boolean {
        val r = TempMonitor.read(this)
        return r != null && r.c >= cfg.tempWarnC - 4
    }

    /** How long you may ride before a break is due. Shorter when it is hot. */
    private fun intervalMs(): Long {
        var f = 1.0
        if (cfg.breakHeatOn) {
            val hr = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
            if (hr in 11..16) f = 0.85
            if (hotNow()) f = 0.7
        }
        return (cfg.breakIntervalMin * 60_000L * f).toLong()
    }

    /** A break is due when time since the last one, or the riding in it, has reached the interval. */
    private fun breakDue(now: Long): Boolean {
        val iv = intervalMs()
        val wall = now - st.lastBreakEnd
        val riding = st.movingMs - movingAtBreak
        return wall >= iv || riding >= iv * 3 / 4
    }

    private var idleMinutes = 0

    /**
     * When it is fine to tell you: 1 = at a delivery (just after one, or almost at the customer),
     * 2 = no order for a while and you are stopped, so a break costs nothing, 0 = not now. Switch the delivery-only rule off in
     * Settings for the old way (any time you are moving with no order open).
     */
    private fun momentKind(now: Long): Int {
        if (!cfg.breakAtDeliveryOnly) {
            return if (now - lastMoveMs < cfg.breakMinMin * 60_000L && !TrackingState.orderOpenNow(now)) 1 else 0
        }
        val delivered = TrackingState.lastDeliveredMs >= st.startMs && now - TrackingState.lastDeliveredMs <= 4 * 60_000L
        val near = TrackingState.nearDeliveryMs >= st.startMs && now - TrackingState.nearDeliveryMs <= 3 * 60_000L &&
            TrackingState.orderOpenNow(now)
        if (delivered || near) return 1
        if (!cfg.breakWhenIdleOn || TrackingState.orderOpenNow(now)) return 0
        // never while rolling: wait until you have been stopped for 90 s (a long red light is the shortest stop that counts),
        // and not once the stop is already long enough to count as a break by itself
        val stoppedMs = now - lastMoveMs
        val breakMs = cfg.breakMinMin * 60_000L
        if (stoppedMs < 90_000L || (breakMs > 90_000L && stoppedMs >= breakMs)) return 0
        val base = maxOf(db.lastOrderEndMs(st.shiftId), st.startMs)
        val idle = now - base
        if (idle < cfg.breakIdleMin.coerceIn(5, 60) * 60_000L) return 0
        idleMinutes = (idle / 60_000L).toInt()
        return 2
    }

    private fun startBreak(now: Long) {
        breakStartMs = now
        breakUntil = now + cfg.breakMinMin * 60_000L
        (getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).cancel(NOTIF_BREAK)
        toast("Break started, ${cfg.breakMinMin} min")
        Diag.log("Break started with the button")
    }

    private fun endBreak(now: Long) {
        breakUntil = 0L
        st.breaks = st.breaks + 1
        st.lastBreakEnd = now
        movingAtBreak = st.movingMs
        nextReminderAt = 0L
        Diag.log("Break done (button)")
        val why = if (cfg.motivationOn) Motivation.whyText(this) else ""
        val text = "${cfg.breakMinMin} minutes. Back to it when you are ready." + (if (why.isNotEmpty()) "\n$why" else "")
        val n = NotificationCompat.Builder(this, CHANNEL_BREAK)
            .setContentTitle("Break done")
            .setContentText(text.substringBefore('\n'))
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setSmallIcon(android.R.drawable.ic_popup_reminder)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .build()
        (getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).notify(NOTIF_BREAK + 2, n)
    }

    private fun now0() = System.currentTimeMillis()

    private fun hm(ms: Long) = "${ms / 3_600_000L}h ${(ms / 60_000L) % 60}m"

    private fun notifyBreak(sinceMs: Long, hot: Boolean, kind: Int, idleMin: Int) {
        toast("Break reminder: ${hm(sinceMs)} since your last break")
        Diag.log("Break reminder")
        fun act(code: Int, action: String, minutes: Int = 0): PendingIntent {
            val i = Intent(this, TrackingService::class.java).setAction(action)
            if (minutes > 0) i.putExtra("min", minutes)
            return PendingIntent.getService(this, code, i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        }
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        val tip = if (hot) "It is hot: find shade and drink water." else "Drink some water and stretch."
        val moment = when {
            kind == 2 -> "No order for $idleMin min, so this costs you nothing. Park somewhere safe and rest while you wait. "
            now0() - TrackingState.lastDeliveredMs <= 4 * 60_000L -> "Good moment, you just delivered. "
            else -> ""
        }
        val text = "${hm(sinceMs)} since your last break. $moment$tip"
        val n = NotificationCompat.Builder(this, CHANNEL_BREAK)
            .setContentTitle("Take a ${cfg.breakMinMin} minute break")
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setSmallIcon(android.R.drawable.ic_popup_reminder)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(open)
            .addAction(0, "Taking a break", act(4, ACTION_BREAK_START))
            .addAction(0, "Snooze 15 min", act(2, ACTION_SNOOZE, 15))
            .addAction(0, "Snooze 30 min", act(3, ACTION_SNOOZE, 30))
            .build()
        (getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).notify(NOTIF_BREAK, n)
    }

    private fun notifyLongDay(elapsedMs: Long) {
        val n = NotificationCompat.Builder(this, CHANNEL_BREAK)
            .setContentTitle("Long day")
            .setContentText("You've been on shift for ${hm(elapsedMs)}. Consider a longer rest.")
            .setSmallIcon(android.R.drawable.ic_popup_reminder)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .build()
        (getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).notify(NOTIF_BREAK + 1, n)
    }

    private fun updateNotification() {
        val km = st.distanceM / 1000.0
        val n = buildNotification(String.format(Locale.US, "%.2f km so far", km))
        (getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).notify(NOTIF_ID, n)
    }

    private fun buildNotification(text: String): Notification {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        val stop = PendingIntent.getService(
            this, 1,
            Intent(this, TrackingService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE
        )
        val b = NotificationCompat.Builder(this, CHANNEL)
            .setContentTitle("Shift in progress")
            .setContentText(text)
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setOngoing(true)
            .setContentIntent(open)
            .addAction(0, "End shift", stop)
        if (cfg.returnOn) {
            val pause = PendingIntent.getService(
                this, 3,
                Intent(this, TrackingService::class.java).setAction(ACTION_PAUSE_RETURN),
                PendingIntent.FLAG_IMMUTABLE
            )
            b.addAction(0, "Pause return 15 min", pause)
        }
        return b.build()
    }

    override fun onDestroy() {
        if (tracking) {
            lm.removeUpdates(this)
            sm.unregisterListener(this)
            saveToDb(0L)
        }
        wakeLock?.let { if (it.isHeld) it.release() }
        super.onDestroy()
    }
}

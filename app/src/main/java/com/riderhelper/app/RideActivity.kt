package com.riderhelper.app

import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import java.util.Locale

/** The shift's live numbers that are not needed while delivering: distance, speed, GPS, breaks. Elevation is in the summaries. */
class RideActivity : AppCompatActivity() {
    private val handler = Handler(Looper.getMainLooper())
    private lateinit var vDist: TextView
    private lateinit var vSpeed: TextView
    private lateinit var vMax: TextView
    private lateinit var vAvg: TextView
    private lateinit var vTemp: TextView
    private lateinit var vTempState: TextView
    private var vCpu: TextView? = null
    private var tickN = 0
    private lateinit var vGps: TextView
    private lateinit var vMoving: TextView
    private lateinit var vToday: TextView

    private val tick = object : Runnable {
        override fun run() {
            refresh()
            handler.postDelayed(this, 1000)
        }
    }

    /** A tile whose value text can be updated later. */
    private fun valueOf(t: LinearLayout): TextView = t.getChildAt(1) as TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setPadding(dp(16), dp(12), dp(16), dp(24))

        val tDist = tile("Distance this shift (km)", "0.00")
        val tSpeed = tile("Speed now", "0 km/h")
        val tMax = tile("Max speed", "0 km/h")
        val tAvg = tile("Avg moving", "0 km/h")
        vDist = valueOf(tDist)
        vSpeed = valueOf(tSpeed)
        vMax = valueOf(tMax)
        vAvg = valueOf(tAvg)

        root.addView(tileRow(tDist, tSpeed))
        root.addView(tileRow(tMax, tAvg))
        val tTemp = tile("Phone temperature", "--")
        val tTempState = tile("Heat status", "--")
        vTemp = valueOf(tTemp)
        vTempState = valueOf(tTempState)
        vTempState.textSize = 16f
        root.addView(tileRow(tTemp, tTempState))
        if (AppSettings(this).rootTempOn) {
            val tCpu = tile("Chip temperature (root)", "--")
            vCpu = valueOf(tCpu)
            root.addView(tileRow(tCpu, tile("Warn at", AppSettings(this).tempWarnCpuC.toString() + " °C")))
        }

        vGps = tv("", 13f, R.color.text_secondary)
        vMoving = tv("", 13f, R.color.text_secondary)
        vMoving.setPadding(0, dp(4), 0, 0)
        val status = card()
        status.addView(tv("Shift", 14f, R.color.accent_text, true))
        status.addView(vGps)
        status.addView(vMoving)
        root.addView(status)

        vToday = tv("", 14f, R.color.text_primary)
        val today = card()
        today.addView(tv("Today in detail", 14f, R.color.accent_text, true))
        vToday.setPadding(0, dp(6), 0, 0)
        today.addView(vToday)
        root.addView(today)

        val page = LinearLayout(this)
        page.orientation = LinearLayout.VERTICAL
        page.addView(banner("Ride details", "Speed, GPS and today's totals"))
        page.addView(ScrollView(this).apply { addView(root) }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        page.setBackgroundColor(col(R.color.app_bg))
        setContentView(page)
        scrollHaptics()
    }

    override fun onResume() {
        super.onResume()
        handler.post(tick)
    }

    override fun onPause() {
        handler.removeCallbacks(tick)
        super.onPause()
    }

    private fun refresh() {
        val s = TrackingState
        val now = System.currentTimeMillis()
        if (!s.active) {
            vDist.text = "0.00"
            vSpeed.text = "0 km/h"
            vMax.text = "0 km/h"
            vAvg.text = "0 km/h"
            vGps.text = "No shift running"
            vMoving.text = ""
        } else {
            val avg = if (s.movingMs > 0) s.distanceM / (s.movingMs / 1000.0) * 3.6 else 0.0
            val sinceFix = if (s.lastFixMs > 0) (now - s.lastFixMs) / 1000 else -1L
            vDist.text = String.format(Locale.US, "%.2f", s.distanceM / 1000.0)
            vSpeed.text = "${(s.speedMps * 3.6f).toInt()} km/h"
            vMax.text = "${(s.maxSpeedMps * 3.6f).toInt()} km/h"
            vAvg.text = "${avg.toInt()} km/h"
            vGps.text = if (sinceFix < 0) "Waiting for GPS fix..." else "GPS +-${s.accuracy.toInt()} m, last fix ${sinceFix}s ago"
            vMoving.text = "Moving ${fmtDur(s.movingMs)}  |  Breaks ${s.breaks}  |  ${fmtDur(now - s.lastBreakEnd)} since last break"
        }
        vCpu?.let {
            if (tickN % 5 == 0) TempMonitor.refreshCpuAsync()
            val c = TempMonitor.freshCpuC()
            it.text = if (c != null) String.format(Locale.US, "%.0f °C", c) else "waiting for root"
        }
        tickN++
        val tr = TempMonitor.read(this)
        if (tr == null) {
            vTemp.text = "--"
            vTempState.text = "not available"
        } else {
            vTemp.text = String.format(Locale.US, "%.1f °C", tr.c) + if (tr.charging) " (charging)" else ""
            vTempState.text = TempMonitor.label(this, tr)
        }
        val t = Summary.totals(this, startOfDay(), now + 1)
        vToday.text = Summary.format(t)
    }
}

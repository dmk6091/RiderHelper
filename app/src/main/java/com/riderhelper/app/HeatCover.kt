package com.riderhelper.app

import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.os.Build
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.TextView
import java.util.Locale

/**
 * A black screen that goes over the map while the phone is too hot, so the display stops adding heat
 * and nothing in the pocket can be touched. It only appears while a map app is on top and an order is
 * open. The map app keeps guiding by voice. Double-tap the black screen to see the map again for 3 minutes.
 * It never touches Choice and never taps anything.
 */
class HeatCover(private val ctx: Context, private val cfg: AppSettings) {
    private val wm = ctx.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private var box: FrameLayout? = null
    private var label: TextView? = null
    private var covering = false
    private var hot = false
    private var snoozeUntil = 0L
    private var lastCheckMs = 0L
    private var text = ""

    /** Call about once a second while a map app is on top during an order. */
    fun update(now: Long) {
        if (now < snoozeUntil) {
            removeBox()
            return
        }
        if (now - lastCheckMs >= 4000L) {
            lastCheckMs = now
            hot = evaluate(now)
        }
        if (hot) show(now) else hide()
    }

    fun hide() {
        removeBox()
        covering = false
    }

    private fun evaluate(now: Long): Boolean {
        val r = TempMonitor.read(ctx) ?: return false
        if (cfg.rootTempOn && now - TempMonitor.lastCpuMs > 30_000L) TempMonitor.refreshCpuAsync()
        val cpu = TempMonitor.freshCpuC()
        // once the cover is up it stays until the phone has cooled a little
        val batMargin = if (covering) 2.0 else 0.0
        val chipMargin = if (covering) 5.0 else 0.0
        val isHot = r.c >= cfg.heatCoverBatC - batMargin ||
            (cpu != null && cpu >= cfg.heatCoverCpuC - chipMargin) ||
            r.thermal >= 3
        text = String.format(Locale.US, "Phone is hot: %.0f °C", r.c) +
            (if (cpu != null) String.format(Locale.US, " (chip %.0f °C)", cpu) else "") +
            "\nScreen blacked out to help it cool. Your map app's voice keeps guiding if its sound is on." +
            (if (r.charging) "\nUnplug the charger for a while." else "") +
            "\nDouble-tap to see the screen for 3 minutes."
        label?.text = text
        return isHot
    }

    private fun show(now: Long) {
        val b = box
        if (b != null && b.isAttachedToWindow) return
        removeBox()
        val f = FrameLayout(ctx)
        f.setBackgroundColor(Color.BLACK)
        val t = TextView(ctx)
        t.setTextColor(0xFF4A4A4A.toInt())
        t.textSize = 13f
        t.gravity = Gravity.CENTER
        t.setPadding(ctx.dp(32), ctx.dp(32), ctx.dp(32), ctx.dp(32))
        t.text = text
        f.addView(t, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
        val gd = GestureDetector(ctx, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent): Boolean = true
            override fun onDoubleTap(e: MotionEvent): Boolean {
                snoozeUntil = System.currentTimeMillis() + 3 * 60_000L
                hide()
                return true
            }
        })
        f.setOnTouchListener { _, e ->
            gd.onTouchEvent(e)
            true
        }
        val lp = WindowManager.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        )
        lp.screenBrightness = 0.01f
        if (Build.VERSION.SDK_INT >= 28) {
            lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        try {
            wm.addView(f, lp)
            box = f
            label = t
            covering = true
            Diag.log("Heat cover on: " + text.substringBefore('\n'))
        } catch (e: Exception) {
            box = null
            label = null
        }
    }

    private fun removeBox() {
        val b = box ?: return
        try {
            wm.removeView(b)
        } catch (e: Exception) {
        }
        box = null
        label = null
    }
}

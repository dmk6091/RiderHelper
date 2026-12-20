package com.riderhelper.app

import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

/**
 * Covers Choice's "Today's progress" card on its Home screen with a plain panel and a Show button.
 * The card is found by its heading on every pass, so it follows the card when banners push it around.
 * Show uncovers it for 10 seconds. Only this small window takes touches; the rest of Choice is untouched.
 */
class ProgressCover(private val ctx: Context) {
    private val wm = ctx.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val handler = Handler(Looper.getMainLooper())
    private var panel: LinearLayout? = null
    private var lp: WindowManager.LayoutParams? = null
    private var shown = false
    private var last: Rect? = null
    private var revealUntil = 0L

    private fun build(): LinearLayout {
        val box = LinearLayout(ctx)
        box.orientation = LinearLayout.VERTICAL
        box.gravity = Gravity.CENTER
        val bg = GradientDrawable()
        bg.cornerRadius = ctx.dp(20).toFloat()
        bg.setColor(Color.parseColor("#F1F1F6"))
        bg.setStroke(ctx.dp(1), Color.parseColor("#C9C9D1"))
        box.background = bg
        val t = TextView(ctx)
        t.text = "TODAY'S PROGRESS"
        t.textSize = 12f
        t.setTextColor(Color.parseColor("#707078"))
        t.letterSpacing = 0.1f
        t.gravity = Gravity.CENTER
        val s = TextView(ctx)
        s.text = "Hidden"
        s.textSize = 15f
        s.setTextColor(Color.parseColor("#44444C"))
        s.gravity = Gravity.CENTER
        val b = Button(ctx)
        b.text = "Show"
        b.isAllCaps = false
        b.setOnClickListener { reveal() }
        box.addView(t)
        box.addView(s)
        box.addView(b, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        return box
    }

    /** card = bounds of the card on screen, or null when it is not on screen */
    fun update(card: Rect?) {
        last = card
        if (card == null || System.currentTimeMillis() < revealUntil) { hideWindow(); return }
        showAt(card)
    }

    private fun showAt(r: Rect) {
        val w = r.width().coerceAtLeast(ctx.dp(120))
        val h = r.height().coerceAtLeast(ctx.dp(90))
        val existing = lp
        if (shown && existing != null) {
            if (existing.x != r.left || existing.y != r.top || existing.width != w || existing.height != h) {
                existing.x = r.left; existing.y = r.top; existing.width = w; existing.height = h
                try { wm.updateViewLayout(panel, existing) } catch (e: Exception) { }
            }
            return
        }
        val p = WindowManager.LayoutParams(
            w, h, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        )
        p.gravity = Gravity.TOP or Gravity.START
        p.x = r.left
        p.y = r.top
        val v = panel ?: build().also { panel = it }
        try {
            wm.addView(v, p)
            lp = p
            shown = true
        } catch (e: Exception) {
            shown = false
        }
    }

    /** where the cover is right now, or null when it is not shown */
    fun rect(): Rect? {
        val p = lp ?: return null
        return if (shown) Rect(p.x, p.y, p.x + p.width, p.y + p.height) else null
    }

    private fun reveal() {
        revealUntil = System.currentTimeMillis() + 10_000L
        hideWindow()
        handler.postDelayed({
            revealUntil = 0L
            last?.let { showAt(it) }
        }, 10_000L)
    }

    private fun hideWindow() {
        if (shown) {
            try { wm.removeView(panel) } catch (e: Exception) { }
            shown = false
            lp = null
        }
    }

    fun hide() {
        last = null
        handler.removeCallbacksAndMessages(null)
        revealUntil = 0L
        hideWindow()
    }
}

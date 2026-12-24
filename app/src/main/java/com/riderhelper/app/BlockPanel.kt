package com.riderhelper.app

import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.TextView

/**
 * The small panel over the map app that opens from the chip's block button: tick the place names, pick a
 * radius, save. Only the ticked names are kept, never the whole address.
 */
class BlockPanel(private val ctx: Context) {
    private val wm = ctx.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private var view: View? = null

    val isOpen get() = view != null

    fun hide() {
        view?.let { try { wm.removeView(it) } catch (e: Exception) { } }
        view = null
    }

    fun show(pieces: List<String>, onSave: (name: String, words: List<String>, radiusM: Int) -> Unit) {
        hide()
        val box = LinearLayout(ctx)
        box.orientation = LinearLayout.VERTICAL
        val bg = GradientDrawable()
        bg.cornerRadius = ctx.dp(14).toFloat()
        bg.setColor(Color.parseColor("#263238"))
        box.background = bg
        box.setPadding(ctx.dp(16), ctx.dp(14), ctx.dp(16), ctx.dp(12))

        fun label(t: String, sp: Float, bold: Boolean = false): TextView {
            val v = TextView(ctx)
            v.text = t
            v.textSize = sp
            v.setTextColor(Color.WHITE)
            if (bold) v.setTypeface(v.typeface, android.graphics.Typeface.BOLD)
            return v
        }
        box.addView(label("Block this place (no return orders)", 15f, true))
        box.addView(label("Tick the names to block. The circle is saved around where you are now.", 12f))
        val checks = ArrayList<CheckBox>()
        if (pieces.isEmpty()) box.addView(label("No place names could be read. Only the circle will be saved.", 12f))
        for (p in pieces) {
            val c = CheckBox(ctx)
            c.text = p
            c.setTextColor(Color.WHITE)
            c.textSize = 14f
            c.buttonTintList = android.content.res.ColorStateList.valueOf(Color.WHITE)
            box.addView(c)
            checks.add(c)
        }
        box.addView(label("Circle size", 12f))
        val rg = RadioGroup(ctx)
        rg.orientation = RadioGroup.HORIZONTAL
        val sizes = listOf(300 to "300 m", 1000 to "1 km", 2000 to "2 km", 3000 to "3 km")
        sizes.forEachIndexed { i, s ->
            val r = RadioButton(ctx)
            r.id = 1000 + i
            r.text = s.second
            r.setTextColor(Color.WHITE)
            r.textSize = 13f
            r.buttonTintList = android.content.res.ColorStateList.valueOf(Color.WHITE)
            rg.addView(r)
        }
        rg.check(1002)
        box.addView(rg)

        val row = LinearLayout(ctx)
        row.orientation = LinearLayout.HORIZONTAL
        row.gravity = Gravity.END
        fun btn(t: String, color: String, click: () -> Unit): TextView {
            val b = TextView(ctx)
            b.text = t
            b.textSize = 14f
            b.setTextColor(Color.WHITE)
            b.setTypeface(b.typeface, android.graphics.Typeface.BOLD)
            b.setPadding(ctx.dp(16), ctx.dp(10), ctx.dp(16), ctx.dp(10))
            val g = GradientDrawable()
            g.cornerRadius = ctx.dp(8).toFloat()
            g.setColor(Color.parseColor(color))
            b.background = g
            b.setOnClickListener { click() }
            val lp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            lp.marginStart = ctx.dp(8)
            row.addView(b, lp)
            return b
        }
        btn("Cancel", "#455A64") { hide() }
        btn("Block", "#A32D2D") {
            val chosen = checks.filter { it.isChecked }.map { it.text.toString() }
            val r = sizes.getOrNull(rg.checkedRadioButtonId - 1000)?.first ?: 2000
            val name = chosen.firstOrNull() ?: "Blocked spot"
            hide()
            onSave(name, chosen, r)
        }
        val rlp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        rlp.topMargin = ctx.dp(10)
        box.addView(row, rlp)

        val dm = ctx.resources.displayMetrics
        val lp = WindowManager.LayoutParams(
            (dm.widthPixels * 0.9).toInt(), WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        )
        lp.gravity = Gravity.CENTER
        try {
            wm.addView(box, lp)
            view = box
        } catch (e: Exception) {
            view = null
        }
    }
}

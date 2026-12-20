package com.riderhelper.app

import android.os.Bundle
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.button.MaterialButton
import java.util.Locale

/** Restaurant waits, best hours and days, and suggested cut-offs, all from the rider's own orders. */
class InsightsActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val db = Db(this)
        val cfg = AppSettings(this)
        val rows = Insights.done(db)

        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setPadding(dp(16), dp(8), dp(16), dp(24))

        fun section(title: String): LinearLayout {
            val c = card()
            (c.layoutParams as LinearLayout.LayoutParams).topMargin = dp(12)
            c.addView(tv(title, 14f, R.color.accent_text, true))
            root.addView(c)
            return c
        }

        fun line(parent: LinearLayout, text: String, small: Boolean = false) {
            val t = tv(text, if (small) 12f else 14f, if (small) R.color.text_secondary else R.color.text_primary)
            t.setPadding(0, dp(6), 0, 0)
            parent.addView(t)
        }

        // ---- suggestions ----
        val sg = section("Suggestions")
        val s = Insights.suggest(this, db)
        if (s == null) {
            line(sg, "Not enough data yet: ${rows.size} of ${Insights.MIN_ORDERS} finished orders. Suggestions appear after that. They are only suggestions, nothing changes by itself.", true)
        } else {
            line(sg, String.format(Locale.US, "From the %d offers you accepted:", s.n), true)
            line(
                sg,
                String.format(
                    Locale.US, "Green at ₹%.1f per km or more, yellow at ₹%.1f or more.\nNow: green ₹%.1f, yellow ₹%.1f.",
                    s.green, s.yellow, cfg.greenKm, cfg.yellowKm
                )
            )
            val use = MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle)
            use.text = "Use these cut-offs"
            use.setOnClickListener {
                cfg.greenKm = s.green.toFloat()
                cfg.yellowKm = s.yellow.toFloat()
                Toast.makeText(this, "Cut-offs updated", Toast.LENGTH_SHORT).show()
            }
            sg.addView(use)
            if (s.mileage != null) {
                line(sg, String.format(Locale.US, "Your fill-ups say about %.1f km/l. Settings has %.1f.", s.mileage, cfg.mileageKmpl))
                val m = MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle)
                m.text = String.format(Locale.US, "Use %.1f km/l", s.mileage)
                m.setOnClickListener {
                    cfg.mileageKmpl = s.mileage.toFloat()
                    Toast.makeText(this, "Mileage updated", Toast.LENGTH_SHORT).show()
                }
                sg.addView(m)
            }
        }

        // ---- restaurants ----
        val rc = section("Restaurants")
        val rest = Insights.restaurants(rows)
        if (rest.isEmpty()) {
            line(rc, "No finished orders with a restaurant name yet.", true)
        } else {
            line(rc, "Average wait is the time you waited at the restaurant. A rating needs 2 or more visits.", true)
            for (r in rest.take(40)) {
                val label = Insights.waitLabel(cfg, r.avgWaitS, r.n)
                val head = r.name + (if (label.isEmpty()) "" else "  ($label)")
                val body = if (r.n < 2) "1 visit, not rated yet  |  ₹${r.avgPayout.toInt()}"
                else String.format(
                    Locale.US, "%d visits  |  wait ~%dm  |  ₹%.0f per order  |  ₹%.1f per km",
                    r.n, r.avgWaitS / 60, r.avgPayout, r.avgPerKm
                )
                line(rc, head + "\n" + body)
            }
        }

        // ---- hours and days ----
        val hc = section("Best hours")
        val dc = section("Best days")
        if (rows.size < Insights.MIN_ORDERS) {
            line(hc, "Needs ${Insights.MIN_ORDERS} finished orders (you have ${rows.size}).", true)
            line(dc, "Needs ${Insights.MIN_ORDERS} finished orders (you have ${rows.size}).", true)
        } else {
            val hours = Insights.byHour(rows).filter { it.n >= 3 }.sortedByDescending { it.avgPerKm }.take(5)
            if (hours.isEmpty()) line(hc, "No hour has 3 or more orders yet.", true)
            for (h in hours) {
                line(hc, String.format(Locale.US, "%s   ₹%.1f per km  |  ₹%.0f per order  |  %d orders", Insights.hourLabel(h.key), h.avgPerKm, h.avgPayout, h.n))
            }
            val days = Insights.byDay(rows).filter { it.n >= 3 }.sortedByDescending { it.avgPerKm }
            if (days.isEmpty()) line(dc, "No weekday has 3 or more orders yet.", true)
            for (d in days) {
                line(dc, String.format(Locale.US, "%s   ₹%.1f per km  |  ₹%.0f per order  |  %d orders", Insights.dayLabel(d.key), d.avgPerKm, d.avgPayout, d.n))
            }
        }

        val page = LinearLayout(this)
        page.orientation = LinearLayout.VERTICAL
        page.addView(banner("Insights", "From your own orders, on this phone"))
        page.addView(ScrollView(this).apply { addView(root) }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        page.setBackgroundColor(col(R.color.app_bg))
        setContentView(page)
        scrollHaptics()
    }
}

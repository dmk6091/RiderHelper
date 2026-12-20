package com.riderhelper.app

import android.content.Intent
import android.os.Bundle
import android.widget.ArrayAdapter
import android.widget.LinearLayout
import android.widget.ListView
import androidx.appcompat.app.AppCompatActivity
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class HistoryActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val db = Db(this)
        val cfg = AppSettings(this)
        val shifts = db.listShifts()
        val now = System.currentTimeMillis()
        val fmt = Clock.fmt(this, "dd MMM, ")

        val header = LinearLayout(this)
        header.orientation = LinearLayout.VERTICAL
        header.setPadding(dp(16), dp(4), dp(16), dp(6))

        fun summaryCard(name: String, since: Long) {
            val km = db.sumDistanceSince(since, -1L) / 1000.0
            val earned = db.earningsSum(since, now + 1)
            val fuelUsed = km * cfg.costPerKm()
            val net = earned - fuelUsed
            val filled = db.fuelSpend(since)
            val climb = db.sumAscentSince(since)
            val c = card()
            (c.layoutParams as LinearLayout.LayoutParams).topMargin = dp(12)
            c.addView(tv(name, 14f, R.color.accent_text, true))
            c.addView(
                tv(
                    String.format(Locale.US, "%.1f km  |  ₹%.0f earned  |  net ₹%.0f", km, earned, net),
                    16f, R.color.text_primary, true
                )
            )
            val perKm = if (km > 0.5) String.format(Locale.US, "  |  ₹%.1f per km net", net / km) else ""
            c.addView(
                tv(
                    String.format(
                        Locale.US, "Fuel ~₹%.0f  |  petrol filled ₹%.0f  |  climbed %d m%s",
                        fuelUsed, filled, climb.toInt(), perKm
                    ),
                    13f, R.color.text_secondary
                )
            )
            header.addView(c)
        }

        val insightsCard = card()
        (insightsCard.layoutParams as LinearLayout.LayoutParams).topMargin = dp(12)
        insightsCard.addView(tv("Insights  ›", 14f, R.color.accent_text, true))
        insightsCard.addView(tv("Restaurant waits, best hours and days, suggested cut-offs", 13f, R.color.text_secondary))
        insightsCard.setOnClickListener { startActivity(Intent(this, InsightsActivity::class.java)) }
        header.addView(insightsCard)

        summaryCard("Today", startOfDay())
        summaryCard("Last 7 days", now - 7L * 24 * 3600 * 1000)
        summaryCard("All time", 0L)

        db.realMileage()?.let {
            val c = card()
            c.addView(tv("Real mileage (estimate)", 14f, R.color.accent_text, true))
            c.addView(tv(String.format(Locale.US, "%.1f km per litre", it), 16f, R.color.text_primary, true))
            c.addView(tv("From your fill-ups and tracked km", 13f, R.color.text_secondary))
            header.addView(c)
        }

        val orders = db.recentOrders(15)
        if (orders.isNotEmpty()) {
            val oc = card()
            oc.addView(tv("Recent orders", 14f, R.color.accent_text, true))
            val ofmt = Clock.fmt(this, "dd MMM ")
            for (o in orders) {
                val km = o.distM / 1000.0
                val line = StringBuilder(ofmt.format(Date(o.acceptMs)) + "  " + (o.restaurant.takeIf { ScreenReader.looksLikeName(it) } ?: "(name not read)"))
                if (o.closed) {
                    line.append(String.format(Locale.US, "\n₹%.0f", o.payout))
                    if (km > 0.3) line.append(String.format(Locale.US, "  |  %.1f km  |  ₹%.1f/km", km, o.payout / km))
                    line.append("  |  waits ${o.waitRestS / 60}m + ${o.waitCustS / 60}m")
                    if (o.deliveredMs > 0L) line.append("\nTap for the route map")
                } else {
                    line.append("\n(not finished)")
                }
                val live = !o.closed && TrackingState.orderOpenNow(now) && o.id == orders.first().id
                if (o.closed && o.payout <= 0.0 && o.deliveredMs == 0L) {
                    line.setLength(0)
                    line.append(ofmt.format(Date(o.acceptMs)) + "  " + (o.restaurant.takeIf { ScreenReader.looksLikeName(it) } ?: "(name not read)"))
                    line.append("\n(cancelled)")
                } else if (!o.closed && !live) {
                    line.append(" , tap to confirm delivery")
                }
                val t = tv(line.toString(), 13f, R.color.text_primary)
                t.setPadding(0, dp(8), 0, 0)
                if (o.closed && o.deliveredMs > 0L) {
                    t.setOnClickListener {
                        startActivity(Intent(this, RouteMapActivity::class.java).putExtra("order_id", o.id))
                    }
                }
                if (!o.closed && !live) {
                    t.setOnClickListener {
                        startActivity(Intent(this, ConfirmDeliveryActivity::class.java).putExtra("order_id", o.id))
                    }
                }
                oc.addView(t)
            }
            header.addView(oc)
        }

        val sub = tv("Shifts", 14f, R.color.text_secondary)
        sub.setPadding(0, dp(8), 0, 0)
        header.addView(sub)

        val items = shifts.map { s ->
            val end = if (s.endMs > 0) s.endMs else now
            val avg = if (s.movingMs > 0) s.distanceM / (s.movingMs / 1000.0) * 3.6 else 0.0
            String.format(
                Locale.US,
                "%s\n%.1f km  |  %s  |  max %d km/h  |  avg %d km/h  |  +%d m",
                fmt.format(Date(s.startMs)), s.distanceM / 1000.0, fmtDur(end - s.startMs),
                (s.maxSpeed * 3.6f).toInt(), avg.toInt(), s.ascentM.toInt()
            )
        }

        val list = ListView(this)
        list.divider = null
        list.dividerHeight = 0
        val outer = LinearLayout(this)
        outer.orientation = LinearLayout.VERTICAL
        outer.addView(banner("History", "Earnings, orders and shifts"))
        outer.addView(header)
        list.addHeaderView(outer, null, false)
        list.adapter = ArrayAdapter(this, R.layout.item_shift, R.id.tvItem, items)
        list.setOnItemClickListener { _, _, position, _ ->
            val i = position - list.headerViewsCount
            if (i >= 0 && i < shifts.size) {
                startActivity(Intent(this, ShiftDetailActivity::class.java).putExtra("shift_id", shifts[i].id))
            }
        }
        setContentView(withNav(list, 1))
        scrollHaptics()
    }

    override fun onRestart() {
        super.onRestart()
        recreate()
    }
}

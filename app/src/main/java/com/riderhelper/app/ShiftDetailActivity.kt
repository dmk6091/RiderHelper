package com.riderhelper.app

import android.location.Location
import android.os.Bundle
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import androidx.appcompat.app.AppCompatActivity
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class ShiftDetailActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val db = Db(this)
        val id = intent.getLongExtra("shift_id", -1L)
        val s = db.getShift(id)

        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setPadding(dp(16), dp(14), dp(16), dp(24))

        if (s == null) {
            root.addView(tv("Shift not found", 18f, R.color.text_primary, true))
            setContentView(root)
            return
        }

        val now = System.currentTimeMillis()
        val end = if (s.endMs > 0) s.endMs else now
        val avg = if (s.movingMs > 0) s.distanceM / (s.movingMs / 1000.0) * 3.6 else 0.0
        val fmt = Clock.fmt(this, "EEE dd MMM, ")

        root.addView(tv(fmt.format(Date(s.startMs)), 22f, R.color.text_primary, true))
        val gap = tv("", 4f, R.color.text_secondary)
        root.addView(gap)

        val routeCard = card()
        routeCard.addView(tv("Route map  ›", 14f, R.color.accent_text, true))
        routeCard.addView(tv("Where you rode this shift, with each restaurant and delivery pinned", 13f, R.color.text_secondary))
        routeCard.setOnClickListener {
            startActivity(android.content.Intent(this, RouteMapActivity::class.java).putExtra("shift_id", id))
        }
        root.addView(routeCard)

        root.addView(
            tileRow(
                tile("Distance", String.format(Locale.US, "%.2f km", s.distanceM / 1000.0)),
                tile("Shift time", fmtDur(end - s.startMs))
            )
        )
        root.addView(
            tileRow(
                tile("Max speed", "${(s.maxSpeed * 3.6f).toInt()} km/h"),
                tile("Avg moving", "${avg.toInt()} km/h")
            )
        )
        root.addView(tileRow(tile("Moving time", fmtDur(s.movingMs)), tile("Breaks", s.breaks.toString())))

        if (s.maxAlt > -9000.0) {
            root.addView(
                tileRow(
                    tile("Climbed", "+${s.ascentM.toInt()} m"),
                    tile("Descended", "-${s.descentM.toInt()} m")
                )
            )
            root.addView(
                tileRow(
                    tile("Lowest point", "${s.minAlt.toInt()} m"),
                    tile("Highest point", "${s.maxAlt.toInt()} m")
                )
            )
        }

        db.tempStats(s.startMs, end + 1, 400)?.let { t ->
            root.addView(
                tileRow(
                    tile("Phone temp, average", String.format(Locale.US, "%.0f °C", t.avgC)),
                    tile("Phone temp, highest", String.format(Locale.US, "%.0f °C", t.maxC))
                )
            )
            root.addView(
                tileRow(
                    tile("Above 40 °C", "${t.minutesOver} min"),
                    tile("Charging", "${t.chargingMin} min")
                )
            )
            if (t.maxCpuC > 0.0) {
                root.addView(
                    tileRow(
                        tile("Chip temp, average", String.format(Locale.US, "%.0f °C", t.avgCpuC)),
                        tile("Chip temp, highest", String.format(Locale.US, "%.0f °C", t.maxCpuC))
                    )
                )
            }
        }

        // elevation profile: height against distance along the route
        val pts = db.points(id).filter { it.alt != NO_ALT }
        if (pts.size >= 2) {
            val dist = FloatArray(pts.size)
            val res = FloatArray(1)
            for (i in 1 until pts.size) {
                Location.distanceBetween(pts[i - 1].lat, pts[i - 1].lon, pts[i].lat, pts[i].lon, res)
                dist[i] = dist[i - 1] + res[0]
            }
            val smooth = FloatArray(pts.size)
            for (i in pts.indices) {
                var sum = 0.0
                var n = 0
                for (j in maxOf(0, i - 2)..minOf(pts.size - 1, i + 2)) {
                    sum += pts[j].alt
                    n++
                }
                smooth[i] = (sum / n).toFloat()
            }
            val step = maxOf(1, pts.size / 400)
            val xs = ArrayList<Float>()
            val ys = ArrayList<Float>()
            var k = 0
            while (k < pts.size) {
                xs.add(dist[k])
                ys.add(smooth[k])
                k += step
            }
            if ((pts.size - 1) % step != 0) {
                xs.add(dist[pts.size - 1])
                ys.add(smooth[pts.size - 1])
            }

            val c = card()
            c.addView(tv("Elevation profile", 14f, R.color.accent_text, true))
            val view = ElevationView(this)
            view.setData(xs.toFloatArray(), ys.toFloatArray())
            c.addView(view, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(230)))
            root.addView(c)
        }

        val page = LinearLayout(this)
        page.orientation = LinearLayout.VERTICAL
        page.addView(banner("Shift details", "Route, speed and climb"))
        page.addView(ScrollView(this).apply { addView(root) }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(page)
        scrollHaptics()
    }
}

package com.riderhelper.app

import android.content.Context
import android.content.Intent
import android.content.res.Configuration as UiConfig
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.BitmapDrawable
import android.location.Location
import android.os.Bundle
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.button.MaterialButton
import org.osmdroid.config.Configuration
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.BoundingBox
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.CopyrightOverlay
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.Polyline
import org.osmdroid.views.overlay.TilesOverlay
import java.io.File
import java.util.Date
import java.util.Locale

/**
 * Shows where you rode on a map: one order (ride to the restaurant, wait, ride to the customer) with
 * its summary, or a whole shift with every restaurant and delivery pinned. The route comes from the
 * GPS trail already saved on the phone. Only the map background is downloaded (OpenStreetMap tiles).
 */
class RouteMapActivity : AppCompatActivity() {
    private var map: MapView? = null
    private lateinit var db: Db
    private lateinit var frame: FrameLayout
    private lateinit var scroll: ScrollView
    private lateinit var box: LinearLayout
    private lateinit var note: TextView
    private lateinit var bigBtn: MaterialButton

    private val orange = 0xFFF57C00.toInt()
    private val blue = 0xFF1E6FE0.toInt()
    private val green = 0xFF2E9E4F.toInt()
    private val grey = 0xFF607D8B.toInt()

    companion object {
        private var ready = false

        private fun base(ctx: Context) = File(ctx.applicationContext.filesDir, "osmdroid")

        /** Must run before the first MapView is created. */
        fun init(ctx: Context) {
            val app = ctx.applicationContext
            if (ready) return
            val c = Configuration.getInstance()
            c.load(app, app.getSharedPreferences("osmdroid", Context.MODE_PRIVATE))
            c.setUserAgentValue(app.packageName)
            c.setOsmdroidBasePath(base(app))
            c.setOsmdroidTileCache(File(base(app), "tiles"))
            c.setTileFileSystemCacheMaxBytes(200L * 1024 * 1024)
            c.setTileFileSystemCacheTrimBytes(150L * 1024 * 1024)
            ready = true
        }

        fun cacheMb(ctx: Context): Int {
            val d = File(base(ctx), "tiles")
            if (!d.exists()) return 0
            var total = 0L
            d.walkTopDown().forEach { if (it.isFile) total += it.length() }
            return (total / (1024 * 1024)).toInt()
        }

        fun clearCache(ctx: Context) {
            try {
                File(base(ctx), "tiles").deleteRecursively()
            } catch (e: Exception) {
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        init(this)
        db = Db(this)
        val cfg = AppSettings(this)
        val orderId = intent.getLongExtra("order_id", -1L)
        val shiftId = intent.getLongExtra("shift_id", -1L)
        val order = if (orderId >= 0) db.orderDetail(orderId) else null
        val shift = if (order == null && shiftId >= 0) db.getShift(shiftId) else null
        val dateFmt = Clock.fmt(this, "EEE dd MMM, ")

        val m = MapView(this)
        m.setTileSource(TileSourceFactory.MAPNIK)
        m.setMultiTouchControls(true)
        m.setUseDataConnection(cfg.mapTilesOn)
        m.setMinZoomLevel(3.0)
        m.setMaxZoomLevel(19.0)
        val night = (resources.configuration.uiMode and UiConfig.UI_MODE_NIGHT_MASK) == UiConfig.UI_MODE_NIGHT_YES
        if (night) m.overlayManager.tilesOverlay.setColorFilter(TilesOverlay.INVERT_COLORS)
        m.overlays.add(CopyrightOverlay(this))
        map = m

        frame = FrameLayout(this)
        frame.addView(m, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        note = tv("", 14f, R.color.text_secondary)
        note.gravity = Gravity.CENTER
        note.setPadding(dp(24), dp(24), dp(24), dp(24))
        note.visibility = View.GONE
        frame.addView(note, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        bigBtn = MaterialButton(this)
        bigBtn.text = "Bigger map"
        bigBtn.setOnClickListener {
            val hide = scroll.visibility == View.VISIBLE
            scroll.visibility = if (hide) View.GONE else View.VISIBLE
            bigBtn.text = if (hide) "Show details" else "Bigger map"
        }
        val blp = FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.END)
        blp.setMargins(dp(8), dp(8), dp(8), dp(8))
        frame.addView(bigBtn, blp)

        box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL
        box.setPadding(dp(16), dp(8), dp(16), dp(24))
        scroll = ScrollView(this)
        scroll.addView(box)

        val title = if (order != null) "Order route" else "Shift route"
        val sub = when {
            order != null -> dateFmt.format(Date(order.acceptMs)) + (if (ScreenReader.looksLikeName(order.restaurant)) "  |  " + order.restaurant else "")
            shift != null -> dateFmt.format(Date(shift.startMs))
            else -> ""
        }

        val page = LinearLayout(this)
        page.orientation = LinearLayout.VERTICAL
        page.setBackgroundColor(col(R.color.app_bg))
        page.addView(banner(title, sub))
        page.addView(frame, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1.15f))
        page.addView(legend(order != null), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        page.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(page)
        scrollHaptics()

        when {
            order != null -> loadOrder(order)
            shift != null -> loadShift(shift)
            else -> showNote("Nothing to show here.")
        }
    }

    override fun onResume() {
        super.onResume()
        map?.onResume()
    }

    override fun onPause() {
        map?.onPause()
        super.onPause()
    }

    override fun onDestroy() {
        map?.onDetach()
        super.onDestroy()
    }

    // ---------------------------------------------------------------- helpers

    private fun legend(orderMode: Boolean): TextView {
        val text = if (orderMode) "● to restaurant    ● to customer    R restaurant    C delivered"
        else "● restaurant    ● delivery    (same number = same order)"
        val sp = SpannableString(text)
        val first = text.indexOf('●')
        val second = text.indexOf('●', first + 1)
        sp.setSpan(ForegroundColorSpan(orange), first, first + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        sp.setSpan(ForegroundColorSpan(blue), second, second + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        val t = tv("", 12f, R.color.text_secondary)
        t.text = sp
        t.setPadding(dp(16), dp(6), dp(16), dp(2))
        return t
    }

    private fun showNote(msg: String) {
        map?.visibility = View.GONE
        bigBtn.visibility = View.GONE
        note.text = msg
        note.visibility = View.VISIBLE
    }

    private fun pin(label: String, color: Int, sizeDp: Int = 28): BitmapDrawable {
        val s = dp(sizeDp)
        val bmp = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.color = Color.WHITE
        c.drawCircle(s / 2f, s / 2f, s / 2f, p)
        p.color = color
        c.drawCircle(s / 2f, s / 2f, s / 2f - dp(2), p)
        p.color = Color.WHITE
        p.textAlign = Paint.Align.CENTER
        p.typeface = Typeface.DEFAULT_BOLD
        p.textSize = s * 0.46f
        c.drawText(label, s / 2f, s / 2f - (p.descent() + p.ascent()) / 2f, p)
        return BitmapDrawable(resources, bmp)
    }

    private fun addPin(m: MapView, at: RoutePt, label: String, color: Int, title: String, snippet: String) {
        val mk = Marker(m)
        mk.position = GeoPoint(at.lat, at.lon)
        mk.setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
        mk.icon = pin(label, color)
        mk.title = title
        mk.snippet = snippet
        m.overlays.add(mk)
    }

    /** Drops bad fixes and the jitter of standing still; keeps one point a minute while stopped. */
    private fun thin(raw: List<RoutePt>, minM: Float): List<RoutePt> {
        val out = ArrayList<RoutePt>()
        val res = FloatArray(1)
        for (p in raw) {
            if (p.acc > 60f) continue
            val l = out.lastOrNull()
            if (l == null) {
                out.add(p)
                continue
            }
            Location.distanceBetween(l.lat, l.lon, p.lat, p.lon, res)
            if (res[0] >= minM || p.t - l.t > 60_000L) out.add(p)
        }
        return out
    }

    /** Splits a trail where the phone had no fix for a long time, so no line is drawn across the gap. */
    private fun split(pts: List<RoutePt>, maxGapMs: Long): List<List<RoutePt>> {
        val out = ArrayList<List<RoutePt>>()
        var cur = ArrayList<RoutePt>()
        for (p in pts) {
            val l = cur.lastOrNull()
            if (l != null && p.t - l.t > maxGapMs) {
                out.add(cur)
                cur = ArrayList()
            }
            cur.add(p)
        }
        if (cur.isNotEmpty()) out.add(cur)
        return out
    }

    private fun nearest(pts: List<RoutePt>, t: Long): RoutePt? {
        var best: RoutePt? = null
        var bd = Long.MAX_VALUE
        for (p in pts) {
            val d = Math.abs(p.t - t)
            if (d < bd) {
                bd = d
                best = p
            }
        }
        return best
    }

    private fun line(m: MapView, seg: List<RoutePt>, color: Int, widthDp: Int) {
        if (seg.size < 2) return
        val pl = Polyline()
        pl.setPoints(seg.map { GeoPoint(it.lat, it.lon) })
        pl.outlinePaint.color = color
        pl.outlinePaint.strokeWidth = dp(widthDp).toFloat()
        pl.outlinePaint.strokeCap = Paint.Cap.ROUND
        pl.outlinePaint.strokeJoin = Paint.Join.ROUND
        m.overlays.add(pl)
    }

    private fun zoomTo(m: MapView, pts: List<RoutePt>) {
        if (pts.isEmpty()) return
        var n = -90.0
        var s = 90.0
        var e = -180.0
        var w = 180.0
        for (p in pts) {
            if (p.lat > n) n = p.lat
            if (p.lat < s) s = p.lat
            if (p.lon > e) e = p.lon
            if (p.lon < w) w = p.lon
        }
        val bb = BoundingBox(n, e, s, w)
        val go = { m.zoomToBoundingBox(bb, false, dp(56), 18.0, null); Unit }
        if (m.width > 0 && m.height > 0) go()
        else m.addOnFirstLayoutListener(MapView.OnFirstLayoutListener { _, _, _, _, _ -> go() })
    }

    private fun km(m: Double) = String.format(Locale.US, "%.1f km", m / 1000.0)

    private fun mins(ms: Long) = if (ms <= 0L) "--" else fmtDur(ms)

    private fun rupee(v: Double) = String.format(Locale.US, "₹%.0f", v)

    // ---------------------------------------------------------------- one order

    private fun loadOrder(o: OrderDetail) {
        val now = System.currentTimeMillis()
        val from = o.acceptMs
        var end = maxOf(o.deliveredMs, o.reachedCustMs, o.pickupDoneMs, o.lastSeenMs)
        if (end <= from) end = if (o.closed) from + 90 * 60_000L else now
        val endT = end
        Thread {
            val raw = db.routePoints(o.shiftId, from - 15_000L, endT + 20_000L)
            val rp = when {
                o.reachedPickupMs > 0L -> o.reachedPickupMs
                o.pickupDoneMs > 0L && o.waitRestS > 0 -> o.pickupDoneMs - o.waitRestS * 1000L
                else -> o.pickupDoneMs
            }
            val cd = if (o.reachedCustMs > 0L) o.reachedCustMs else endT
            val toRestM = if (rp > from) db.trackedDistM(o.shiftId, from, rp) else 0.0
            val toCustM = if (o.pickupDoneMs > 0L && cd > o.pickupDoneMs) db.trackedDistM(o.shiftId, o.pickupDoneMs, cd) else 0.0
            val totalM = db.trackedDistM(o.shiftId, from, if (o.deliveredMs > 0L) o.deliveredMs else endT)
            val fuelPerKm = AppSettings(applicationContext).costPerKm()
            val pts = thin(raw, 6f)
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                drawOrder(o, pts, rp, cd, endT, toRestM, toCustM, totalM, fuelPerKm)
            }
        }.start()
    }

    private fun drawOrder(
        o: OrderDetail, pts: List<RoutePt>, rp: Long, cd: Long, endT: Long,
        toRestM: Double, toCustM: Double, totalM: Double, fuelPerKm: Double
    ) {
        val m = map ?: return
        if (pts.size < 2) {
            showNote("No GPS trail was saved for this order (shift tracking was not running).")
        } else {
            val pd = o.pickupDoneMs
            val a = pts.filter { pd > 0L && it.t <= pd }
            val b = if (pd > 0L) pts.filter { it.t >= pd } else pts
            for (seg in split(a, 300_000L)) line(m, seg, orange, 5)
            for (seg in split(b, 300_000L)) line(m, seg, blue, 5)

            addPin(m, pts.first(), "S", grey, "Order accepted", Clock.time(this, o.acceptMs))
            val rpt = nearest(pts, if (rp > 0L) rp else o.pickupDoneMs)
            if (rpt != null && (o.pickupDoneMs > 0L || rp > 0L)) {
                val name = if (ScreenReader.looksLikeName(o.restaurant)) o.restaurant else "Restaurant"
                val waited = if (o.waitRestS > 0) "waited " + o.waitRestS / 60 + " min" else ""
                addPin(m, rpt, "R", orange, name, waited)
            }
            val cpt = nearest(pts, if (o.deliveredMs > 0L) o.deliveredMs else cd)
            if (cpt != null) {
                val at = if (o.deliveredMs > 0L) Clock.time(this, o.deliveredMs) else ""
                addPin(m, cpt, "C", green, "Delivered here", at)
            }
            zoomTo(m, pts)
        }

        // ---- summary under the map
        box.removeAllViews()
        val name = if (ScreenReader.looksLikeName(o.restaurant)) o.restaurant else "(restaurant name not read)"
        val head = card()
        head.addView(tv(name, 18f, R.color.text_primary, true))
        val endTxt = if (o.deliveredMs > 0L) Clock.time(this, o.deliveredMs) else if (o.closed) "" else "in progress"
        head.addView(tv("Accepted " + Clock.time(this, o.acceptMs) + (if (endTxt.isNotEmpty()) "   Delivered " + endTxt else ""), 13f, R.color.text_secondary))
        box.addView(head)

        val endMs = if (o.deliveredMs > 0L) o.deliveredMs else endT
        val toRestMs = if (rp > o.acceptMs) rp - o.acceptMs else 0L
        val toCustMs = if (o.pickupDoneMs > 0L && cd > o.pickupDoneMs) cd - o.pickupDoneMs else 0L
        box.addView(
            tileRow(
                tile("Earned", if (o.payout > 0.0) rupee(o.payout) else "not read"),
                tile("Total time", mins(endMs - o.acceptMs))
            )
        )
        box.addView(
            tileRow(
                tile("Rode to restaurant (" + mins(toRestMs) + ")", if (toRestM > 0.0) km(toRestM) else "--"),
                tile("Waited at restaurant", if (o.waitRestS > 0) fmtDur(o.waitRestS * 1000L) else "--")
            )
        )
        box.addView(
            tileRow(
                tile("Rode to customer (" + mins(toCustMs) + ")", if (toCustM > 0.0) km(toCustM) else "--"),
                tile("Waited at customer", if (o.waitCustS > 0) fmtDur(o.waitCustS * 1000L) else "--")
            )
        )
        val totalKm = totalM / 1000.0
        box.addView(
            tileRow(
                tile("Total ridden", if (totalM > 0.0) km(totalM) else "--"),
                tile("₹ per km, whole trip", if (o.payout > 0.0 && totalKm > 0.3) String.format(Locale.US, "₹%.1f", o.payout / totalKm) else "--")
            )
        )
        val fuel = totalKm * fuelPerKm
        box.addView(
            tileRow(
                tile("Fuel (estimate)", if (totalM > 0.0) rupee(fuel) else "--"),
                tile("Left after fuel", if (o.payout > 0.0 && totalM > 0.0) rupee(o.payout - fuel) else "--")
            )
        )
        val leg = pts.filter { o.pickupDoneMs > 0L && it.t >= o.pickupDoneMs && it.t <= cd }
        val moving = leg.filter { it.speed > 1.0f }
        val top = leg.maxOfOrNull { it.speed } ?: 0f
        val avg = if (moving.isNotEmpty()) moving.map { it.speed.toDouble() }.average() else 0.0
        box.addView(
            tileRow(
                tile("Top speed to customer", if (top > 0f) "${(top * 3.6f).toInt()} km/h" else "--"),
                tile("Average moving speed", if (avg > 0.0) "${(avg * 3.6).toInt()} km/h" else "--")
            )
        )
        val offerKm = o.offerPickupKm + o.offerDropKm
        if (o.offerPayout > 0.0 || offerKm > 0.0) {
            val c = card()
            c.addView(tv("Offer against what happened", 14f, R.color.accent_text, true))
            val parts = StringBuilder()
            if (o.offerPayout > 0.0) parts.append("Offered " + rupee(o.offerPayout))
            if (offerKm > 0.0) {
                if (parts.isNotEmpty()) parts.append("  |  ")
                parts.append(String.format(Locale.US, "said %.1f km (%.1f + %.1f)", offerKm, o.offerPickupKm, o.offerDropKm))
            }
            if (totalM > 0.0) parts.append("  |  you rode " + km(totalM))
            c.addView(tv(parts.toString(), 13f, R.color.text_primary))
            box.addView(c)
        }
    }

    // ---------------------------------------------------------------- whole shift

    private fun loadShift(s: ShiftRow) {
        val end = if (s.endMs > 0L) s.endMs else System.currentTimeMillis()
        Thread {
            val raw = db.routePoints(s.id, s.startMs, end)
            val orders = db.shiftOrders(s.id)
            val earned = db.earningsSum(s.startMs, end + 1)
            val pts = thin(raw, 8f)
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                drawShift(s, end, pts, orders, earned)
            }
        }.start()
    }

    private fun drawShift(s: ShiftRow, end: Long, pts: List<RoutePt>, orders: List<OrderDetail>, earned: Double) {
        val m = map ?: return
        val done = orders.filter { it.deliveredMs > 0L }
        if (pts.size < 2) {
            showNote("No GPS trail was saved for this shift.")
        } else {
            for (seg in split(pts, 300_000L)) line(m, seg, blue, 4)
            var n = 0
            for (o in done.take(40)) {
                n++
                val name = if (ScreenReader.looksLikeName(o.restaurant)) o.restaurant else "Order $n"
                val rpt = nearest(pts, if (o.reachedPickupMs > 0L) o.reachedPickupMs else o.pickupDoneMs)
                if (rpt != null && (o.reachedPickupMs > 0L || o.pickupDoneMs > 0L)) {
                    addPin(m, rpt, n.toString(), orange, "$n  $name", if (o.waitRestS > 0) "waited " + o.waitRestS / 60 + " min" else "")
                }
                val cpt = nearest(pts, o.deliveredMs)
                if (cpt != null) {
                    addPin(m, cpt, n.toString(), blue, "$n  delivered", Clock.time(this, o.deliveredMs) + (if (o.payout > 0.0) "  " + rupee(o.payout) else ""))
                }
            }
            zoomTo(m, pts)
        }

        box.removeAllViews()
        val shiftKm = s.distanceM / 1000.0
        box.addView(
            tileRow(
                tile("Distance", String.format(Locale.US, "%.1f km", shiftKm)),
                tile("Shift time", fmtDur(end - s.startMs))
            )
        )
        box.addView(
            tileRow(
                tile("Deliveries", done.size.toString()),
                tile("Earned", rupee(earned))
            )
        )
        if (shiftKm > 0.5 && earned > 0.0 && done.isNotEmpty()) {
            box.addView(
                tileRow(
                    tile("₹ per km", String.format(Locale.US, "₹%.1f", earned / shiftKm)),
                    tile("₹ per delivery", rupee(earned / done.size))
                )
            )
        }
        if (done.isNotEmpty()) {
            val c = card()
            c.addView(tv("Orders  (tap one for its own route)", 14f, R.color.accent_text, true))
            var i = 0
            for (o in done) {
                i++
                val name = if (ScreenReader.looksLikeName(o.restaurant)) o.restaurant else "(name not read)"
                val money = if (o.payout > 0.0) "  |  " + rupee(o.payout) else ""
                val dist = if (o.distM > 300.0) "  |  " + km(o.distM) else ""
                val t = tv("$i   " + Clock.time(this, o.acceptMs) + "  " + name + money + dist, 13f, R.color.text_primary)
                t.setPadding(0, dp(8), 0, 0)
                t.setOnClickListener {
                    startActivity(Intent(this, RouteMapActivity::class.java).putExtra("order_id", o.id))
                }
                c.addView(t)
            }
            box.addView(c)
        }
    }
}

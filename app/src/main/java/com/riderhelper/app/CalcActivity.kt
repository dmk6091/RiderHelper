package com.riderhelper.app

import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import java.util.Locale

/** Mileage calculator: trip fuel cost, net per km for an order, and real mileage from fills. */
class CalcActivity : AppCompatActivity() {
    private var tab = 0
    private var odoMode = false
    private var lastMileage = 0.0

    private lateinit var cfg: AppSettings
    private lateinit var fKmpl: EditText
    private lateinit var fPrice: EditText
    private lateinit var fDist: EditText
    private lateinit var fPay: EditText
    private lateinit var fTotalKm: EditText
    private lateinit var fLitres: EditText
    private lateinit var fRidden: EditText
    private lateinit var fOdo1: EditText
    private lateinit var fOdo2: EditText

    private lateinit var panels: List<LinearLayout>
    private lateinit var tabViews: List<TextView>
    private lateinit var kmBox: LinearLayout
    private lateinit var odoBox: LinearLayout
    private lateinit var modeKm: TextView
    private lateinit var modeOdo: TextView
    private lateinit var capTv: TextView
    private lateinit var bigTv: TextView
    private lateinit var rowsTv: TextView
    private lateinit var useBtn: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        cfg = AppSettings(this)
        val db = Db(this)
        val appEstimate = db.realMileage()

        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setPadding(dp(16), dp(8), dp(16), dp(24))

        // ---- your bike ----
        fKmpl = field(fmt(cfg.mileageKmpl.toDouble()))
        fPrice = field(fmt(cfg.petrolPrice.toDouble()))
        val bike = card()
        (bike.layoutParams as LinearLayout.LayoutParams).topMargin = dp(12)
        bike.addView(tv("Your bike", 14f, R.color.accent_text, true))
        val bikeRow = LinearLayout(this)
        bikeRow.orientation = LinearLayout.HORIZONTAL
        bikeRow.addView(labeled("Mileage (km/l)", fKmpl), weight(true))
        bikeRow.addView(labeled("Petrol (₹/l)", fPrice), weight(false))
        bike.addView(bikeRow)
        root.addView(bike)

        // ---- tabs ----
        val tabRow = LinearLayout(this)
        tabRow.orientation = LinearLayout.HORIZONTAL
        val names = listOf("Trip cost", "Order profit", "Real mileage")
        tabViews = names.mapIndexed { i, n ->
            val t = pill(n)
            t.setOnClickListener { setTab(i) }
            val lp = LinearLayout.LayoutParams(0, dp(44), 1f)
            lp.marginEnd = if (i < 2) dp(6) else 0
            tabRow.addView(t, lp)
            t
        }
        val tabLp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        tabLp.bottomMargin = dp(10)
        root.addView(tabRow, tabLp)

        // ---- inputs ----
        fDist = field("85")
        fPay = field("62")
        fTotalKm = field("5.8")
        fLitres = field("4.2")
        fRidden = field("168")
        fOdo1 = field("")
        fOdo2 = field("")

        val p0 = LinearLayout(this)
        p0.orientation = LinearLayout.VERTICAL
        p0.addView(labeled("Distance (km)", fDist))

        val p1 = LinearLayout(this)
        p1.orientation = LinearLayout.VERTICAL
        val r1 = LinearLayout(this)
        r1.orientation = LinearLayout.HORIZONTAL
        r1.addView(labeled("Order payout (₹)", fPay), weight(true))
        r1.addView(labeled("Total km", fTotalKm), weight(false))
        p1.addView(r1)
        p1.addView(tv("Total km = pickup km + drop km, the same way the offer badges count it.", 12f, R.color.text_secondary))

        val p2 = LinearLayout(this)
        p2.orientation = LinearLayout.VERTICAL
        val modeRow = LinearLayout(this)
        modeRow.orientation = LinearLayout.HORIZONTAL
        modeKm = pill("Km ridden")
        modeOdo = pill("Odometer")
        modeKm.setOnClickListener { setOdo(false) }
        modeOdo.setOnClickListener { setOdo(true) }
        val ml1 = LinearLayout.LayoutParams(0, dp(40), 1f)
        ml1.marginEnd = dp(6)
        modeRow.addView(modeKm, ml1)
        modeRow.addView(modeOdo, LinearLayout.LayoutParams(0, dp(40), 1f))
        p2.addView(modeRow)
        p2.addView(labeled("Petrol filled (litres)", fLitres))
        kmBox = LinearLayout(this)
        kmBox.orientation = LinearLayout.VERTICAL
        kmBox.addView(labeled("Km since last fill", fRidden))
        p2.addView(kmBox)
        odoBox = LinearLayout(this)
        odoBox.orientation = LinearLayout.HORIZONTAL
        odoBox.addView(labeled("Odometer at last fill", fOdo1), weight(true))
        odoBox.addView(labeled("Odometer now", fOdo2), weight(false))
        p2.addView(odoBox)
        p2.addView(tv("Fill the tank fully both times. The litres added at the second fill are what the bike used in between.", 12f, R.color.text_secondary))
        if (appEstimate != null) {
            val e = tv(String.format(Locale.US, "The app's own estimate from your fill-ups: %.1f km/l", appEstimate), 12f, R.color.accent_text, true)
            e.setPadding(0, dp(6), 0, 0)
            p2.addView(e)
        }

        panels = listOf(p0, p1, p2)
        val inputs = card()
        panels.forEach { inputs.addView(it) }
        root.addView(inputs)

        // ---- result ----
        val res = card()
        capTv = tv("", 12f, R.color.text_secondary, true)
        bigTv = tv("", 34f, R.color.accent_text, true)
        rowsTv = tv("", 14f, R.color.text_primary)
        rowsTv.setPadding(0, dp(8), 0, 0)
        useBtn = pill("Use as my mileage")
        useBtn.setOnClickListener {
            if (lastMileage > 0) {
                cfg.mileageKmpl = lastMileage.toFloat()
                fKmpl.setText(fmt(lastMileage))
                Toast.makeText(this, "Mileage saved: " + fmt(lastMileage) + " km/l", Toast.LENGTH_SHORT).show()
            }
        }
        setSelected(useBtn, true)
        res.addView(capTv)
        res.addView(bigTv)
        res.addView(rowsTv)
        val ulp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(44))
        ulp.topMargin = dp(10)
        res.addView(useBtn, ulp)
        root.addView(res)

        val watcher = object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) { calc() }
        }
        listOf(fKmpl, fPrice, fDist, fPay, fTotalKm, fLitres, fRidden, fOdo1, fOdo2).forEach { it.addTextChangedListener(watcher) }

        setOdo(false)
        setTab(0)

        val page = LinearLayout(this)
        page.orientation = LinearLayout.VERTICAL
        page.addView(banner("Calculator", "Fuel cost, net per km, real mileage"))
        page.addView(ScrollView(this).apply { addView(root) }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(withNav(page, 2))
        scrollHaptics()
    }

    // ---- helpers ----

    private fun fmt(v: Double): String =
        if (v == Math.floor(v)) String.format(Locale.US, "%.0f", v) else String.format(Locale.US, "%.1f", v)

    private fun num(e: EditText): Double = e.text.toString().trim().toDoubleOrNull()?.takeIf { it > 0 } ?: 0.0

    private fun inr(v: Double, d: Int): String = String.format(Locale.US, "₹%." + d + "f", v)

    private fun field(v: String): EditText {
        val e = EditText(this)
        e.setText(v)
        e.setTextColor(col(R.color.text_primary))
        e.inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
        e.setSingleLine(true)
        return e
    }

    private fun labeled(label: String, e: EditText): LinearLayout {
        val box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL
        val l = tv(label, 12f, R.color.text_secondary)
        l.setPadding(0, dp(10), 0, 0)
        box.addView(l)
        box.addView(e)
        return box
    }

    private fun weight(first: Boolean): LinearLayout.LayoutParams {
        val lp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        if (first) lp.marginEnd = dp(8) else lp.marginStart = dp(8)
        return lp
    }

    private fun pill(text: String): TextView {
        val t = TextView(this)
        t.text = text
        t.textSize = 13f
        t.gravity = Gravity.CENTER
        t.setPadding(dp(12), 0, dp(12), 0)
        t.setTypeface(t.typeface, android.graphics.Typeface.BOLD)
        setSelected(t, false)
        return t
    }

    private fun setSelected(t: TextView, on: Boolean) {
        val g = GradientDrawable()
        g.cornerRadius = dp(14).toFloat()
        if (on) {
            g.setColor(col(R.color.accent))
            t.setTextColor(col(R.color.accent_on))
        } else {
            g.setColor(col(R.color.card_bg))
            g.setStroke(dp(1), col(R.color.card_stroke))
            t.setTextColor(col(R.color.text_primary))
        }
        t.background = g
    }

    private fun setTab(n: Int) {
        tab = n
        panels.forEachIndexed { i, p -> p.visibility = if (i == n) View.VISIBLE else View.GONE }
        tabViews.forEachIndexed { i, t -> setSelected(t, i == n) }
        calc()
    }

    private fun setOdo(on: Boolean) {
        odoMode = on
        kmBox.visibility = if (on) View.GONE else View.VISIBLE
        odoBox.visibility = if (on) View.VISIBLE else View.GONE
        setSelected(modeKm, !on)
        setSelected(modeOdo, on)
        calc()
    }

    private fun calc() {
        if (!::useBtn.isInitialized || !::panels.isInitialized) return
        val kmpl = num(fKmpl)
        val price = num(fPrice)
        val cpk = if (kmpl > 0) price / kmpl else 0.0
        val cap: String
        val big: String
        val rows = StringBuilder()
        var canUse = false
        lastMileage = 0.0

        when (tab) {
            0 -> {
                val d = num(fDist)
                val l = if (kmpl > 0) d / kmpl else 0.0
                cap = "FUEL COST"
                big = inr(l * price, 0)
                rows.append(String.format(Locale.US, "Petrol used: %.2f l\n", l))
                rows.append("Cost per km: " + inr(cpk, 2) + "\n")
                rows.append("Cost per 100 km: " + inr(cpk * 100, 0))
            }
            1 -> {
                val pay = num(fPay)
                val km = num(fTotalKm)
                val fuel = km * cpk
                val net = pay - fuel
                cap = "NET PER KM"
                big = if (km > 0) inr(net / km, 1) + "/km" else "₹0.0/km"
                rows.append("Gross per km: " + (if (km > 0) inr(pay / km, 1) else "-") + "\n")
                rows.append("Fuel for this order: " + inr(fuel, 1) + "\n")
                rows.append("You keep: " + inr(net, 1))
                if (pay > 0) rows.append(String.format(Locale.US, "\nFuel is %d%% of the payout", Math.round(fuel / pay * 100)))
            }
            else -> {
                val litres = num(fLitres)
                val ridden = if (odoMode) Math.max(0.0, num(fOdo2) - num(fOdo1)) else num(fRidden)
                val m = if (litres > 0) ridden / litres else 0.0
                cap = "REAL MILEAGE"
                big = String.format(Locale.US, "%.1f km/l", m)
                rows.append(String.format(Locale.US, "Distance: %.1f km\n", ridden))
                rows.append("Cost per km: " + (if (m > 0) inr(price / m, 2) else "-"))
                if (kmpl > 0 && m > 0) {
                    val diff = m - kmpl
                    rows.append(String.format(Locale.US, "\nVersus your %s km/l: %+.1f km/l", fmt(kmpl), diff))
                }
                if (m > 0) { canUse = true; lastMileage = m }
            }
        }
        capTv.text = cap
        bigTv.text = big
        rowsTv.text = rows.toString()
        useBtn.visibility = if (canUse) View.VISIBLE else View.GONE
    }
}

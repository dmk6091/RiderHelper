package com.riderhelper.app

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.text.InputType
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import com.google.android.material.button.MaterialButton
import java.util.Locale
import kotlin.math.ceil

class MainActivity : AppCompatActivity() {

    private val handler = Handler(Looper.getMainLooper())
    private val db by lazy { Db(this) }
    private var tickCount = 0

    private lateinit var tvPill: TextView
    private lateinit var tvGoalTitle: TextView
    private lateinit var tvGoalPct: TextView
    private lateinit var tvGoalAmount: TextView
    private lateinit var tvGoalSub: TextView
    private lateinit var goalBar: ProgressBar
    private lateinit var tvNet: TextView
    private lateinit var tvPerKm: TextView
    private lateinit var tvPerm: TextView
    private lateinit var tvEarnBig: TextView
    private lateinit var tvEarnSub: TextView
    private lateinit var tvOrder: TextView
    private lateinit var btnShift: MaterialButton

    private val tick = object : Runnable {
        override fun run() {
            updateUi()
            tickCount++
            if (tickCount % 5 == 0) refreshToday()
            handler.postDelayed(this, 1000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        scrollHaptics()
        Summary.schedule(applicationContext)
        AutoBackup.schedule(applicationContext)
        AutoBackup.runIfDue(applicationContext)
        tvPill = findViewById(R.id.tvPill)
        tvGoalTitle = findViewById(R.id.tvGoalTitle)
        tvGoalPct = findViewById(R.id.tvGoalPct)
        tvGoalAmount = findViewById(R.id.tvGoalAmount)
        tvGoalSub = findViewById(R.id.tvGoalSub)
        goalBar = findViewById(R.id.goalBar)
        tvNet = findViewById(R.id.tvNet)
        tvPerKm = findViewById(R.id.tvPerKm)
        tvPerm = findViewById(R.id.tvPerm)
        tvEarnBig = findViewById(R.id.tvEarnBig)
        tvEarnSub = findViewById(R.id.tvEarnSub)
        tvOrder = findViewById(R.id.tvOrder)
        btnShift = findViewById(R.id.btnShift)

        btnShift.setOnClickListener { onShiftClicked() }
        findViewById<View>(R.id.btnPerm).setOnClickListener { nextPermissionStep() }
        findViewById<android.widget.FrameLayout>(R.id.navHost).addView(buildNav(0))
        findViewById<View>(R.id.btnEarn).setOnClickListener { addEarningDialog() }
        findViewById<View>(R.id.btnFuel).setOnClickListener { addFuelDialog() }
        findViewById<View>(R.id.btnRide).setOnClickListener { startActivity(Intent(this, RideActivity::class.java)) }
        findViewById<View>(R.id.btnAsk).setOnClickListener { startActivity(Intent(this, QuestionsActivity::class.java)) }
        findViewById<View>(R.id.btnInsights).setOnClickListener { startActivity(Intent(this, InsightsActivity::class.java)) }
        findViewById<View>(R.id.debtCard).setOnClickListener { startActivity(Intent(this, DebtActivity::class.java)) }
    }

    override fun onResume() {
        super.onResume()
        val hr = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
        findViewById<TextView>(R.id.tvGreeting).text = when {
            hr < 5 -> "Late night ride"
            hr < 12 -> "Good morning"
            hr < 17 -> "Good afternoon"
            else -> "Good evening"
        }
        RootCheck.checkAndToast(this, 60_000L)
        showWhy()
        refreshDebt()
        val app = applicationContext
        Thread {
            val n = try { Ask.list(app).size } catch (e: Exception) { 0 }
            runOnUiThread {
                findViewById<View>(R.id.askCard).visibility = if (n > 0) View.VISIBLE else View.GONE
                findViewById<TextView>(R.id.tvAsk).text = if (n == 1) "1 thing the app was not sure about" else "$n things the app was not sure about"
            }
        }.start()
        resumeIfNeeded()
        updatePermUi()
        PetrolPrice.refreshIfStale(this)
        refreshToday()
        val sg = findViewById<TextView>(R.id.tvSuggest)
        val line = try { Insights.headline(this) } catch (e: Exception) { null }
        if (line == null) sg.visibility = View.GONE else {
            sg.text = line
            sg.visibility = View.VISIBLE
            sg.setOnClickListener { startActivity(Intent(this, InsightsActivity::class.java)) }
        }
        handler.post(tick)
    }

    override fun onPause() {
        handler.removeCallbacks(tick)
        super.onPause()
    }

    // ---- shift control ----

    private fun prefs() = getSharedPreferences(TrackingService.PREFS, Context.MODE_PRIVATE)

    private fun isActive() =
        TrackingState.active || prefs().getLong(TrackingService.KEY_ACTIVE, -1L) != -1L

    private fun resumeIfNeeded() {
        if (prefs().getLong(TrackingService.KEY_ACTIVE, -1L) != -1L && !TrackingState.active && hasFine()) {
            ContextCompat.startForegroundService(this, Intent(this, TrackingService::class.java))
        }
    }

    private fun endShiftNow() {
        startService(Intent(this, TrackingService::class.java).setAction(TrackingService.ACTION_STOP))
        handler.postDelayed({ refreshToday() }, 1500)
    }

    /** The usual end-shift box, or a gentler one with your own reason when the goal or target is not reached yet. */
    private fun confirmEnd(friction: String?) {
        if (isFinishing || isDestroyed) return
        val b = AlertDialog.Builder(this)
        if (friction == null) {
            b.setTitle("End shift?")
                .setMessage("This saves your km and stops GPS tracking.")
                .setPositiveButton("End shift") { _, _ -> endShiftNow() }
                .setNegativeButton("Cancel", null)
        } else {
            b.setTitle("Stop for today?")
                .setMessage(friction)
                .setPositiveButton("Keep going", null)
                .setNegativeButton("End shift anyway") { _, _ -> endShiftNow() }
        }
        b.show()
    }

    /** Your own reason and the nearest dates, on Home. Reads only settings, so it is instant. */
    private fun showWhy() {
        val card = findViewById<View>(R.id.whyCard)
        if (!AppSettings(this).motivationOn) {
            card.visibility = View.GONE
            return
        }
        val why = Motivation.whyText(this)
        val cd = Motivation.countdownLines(this)
        if (why.isEmpty() && cd.isEmpty()) {
            card.visibility = View.GONE
            return
        }
        val tvWhy = findViewById<TextView>(R.id.tvWhy)
        val tvCd = findViewById<TextView>(R.id.tvCountdown)
        tvWhy.text = why
        tvWhy.visibility = if (why.isEmpty()) View.GONE else View.VISIBLE
        tvCd.text = cd.joinToString("   |   ")
        tvCd.visibility = if (cd.isEmpty()) View.GONE else View.VISIBLE
        card.visibility = View.VISIBLE
    }

    private fun onShiftClicked() {
        if (isActive()) {
            val app = applicationContext
            Thread {
                val f = try { Motivation.frictionText(app) } catch (e: Exception) { null }
                runOnUiThread { confirmEnd(f) }
            }.start()
        } else {
            if (!hasFine()) {
                Toast.makeText(this, "Allow location first (Fix permissions)", Toast.LENGTH_LONG).show()
                return
            }
            if (!hasBg()) {
                Toast.makeText(this, "Tip: set location to 'Allow all the time' for reliable tracking", Toast.LENGTH_LONG).show()
            }
            ContextCompat.startForegroundService(
                this,
                Intent(this, TrackingService::class.java).setAction(TrackingService.ACTION_START)
            )
        }
    }

    private fun styleShiftButton(active: Boolean) {
        if (active) {
            val danger = col(R.color.danger)
            btnShift.text = "End shift"
            btnShift.backgroundTintList = ColorStateList.valueOf(Color.TRANSPARENT)
            btnShift.strokeWidth = dp(2)
            btnShift.strokeColor = ColorStateList.valueOf(danger)
            btnShift.setTextColor(danger)
        } else {
            btnShift.text = "Start shift"
            btnShift.backgroundTintList = ColorStateList.valueOf(col(R.color.accent))
            btnShift.strokeWidth = 0
            btnShift.setTextColor(col(R.color.accent_on))
        }
    }

    private fun setPill(on: Boolean, text: String) {
        tvPill.text = text
        tvPill.setBackgroundResource(if (on) R.drawable.pill_on else R.drawable.pill_off)
        tvPill.setTextColor(col(if (on) R.color.pill_on_text else R.color.pill_off_text))
    }

    // ---- earnings and petrol entry ----

    private fun numberField(hint: String): EditText = EditText(this).apply {
        this.hint = hint
        inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
    }

    private fun column(vararg views: View): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(48, 24, 48, 0)
        views.forEach { addView(it) }
    }

    private fun addEarningDialog() {
        val f = numberField("Order payout in ₹")
        AlertDialog.Builder(this)
            .setTitle("Add earning")
            .setView(column(f))
            .setPositiveButton("Save") { _, _ ->
                val a = f.text.toString().toDoubleOrNull()
                if (a != null && a > 0) {
                    db.addEarning(System.currentTimeMillis(), a)
                    refreshToday()
                }
            }
            .setNeutralButton("Undo last") { _, _ ->
                db.deleteLastEarning()
                refreshToday()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun addFuelDialog() {
        val cfg = AppSettings(this)
        val amount = numberField("Amount paid in ₹")
        val litres = numberField("Litres (optional)")
        AlertDialog.Builder(this)
            .setTitle("Add petrol")
            .setView(column(amount, litres))
            .setPositiveButton("Save") { _, _ ->
                val a = amount.text.toString().toDoubleOrNull()
                if (a != null && a > 0) {
                    val l = litres.text.toString().toDoubleOrNull()
                        ?: if (cfg.petrolPrice > 0f) a / cfg.petrolPrice else 0.0
                    db.addFuel(System.currentTimeMillis(), a, l)
                    refreshToday()
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    // ---- permissions ----

    private fun hasFine() = ContextCompat.checkSelfPermission(
        this, Manifest.permission.ACCESS_FINE_LOCATION
    ) == PackageManager.PERMISSION_GRANTED

    private fun hasBg() = Build.VERSION.SDK_INT < 29 || ContextCompat.checkSelfPermission(
        this, Manifest.permission.ACCESS_BACKGROUND_LOCATION
    ) == PackageManager.PERMISSION_GRANTED

    private fun hasNotif() = Build.VERSION.SDK_INT < 33 || ContextCompat.checkSelfPermission(
        this, Manifest.permission.POST_NOTIFICATIONS
    ) == PackageManager.PERMISSION_GRANTED

    private fun batteryOk() =
        (getSystemService(Context.POWER_SERVICE) as PowerManager).isIgnoringBatteryOptimizations(packageName)

    private fun nextPermissionStep() {
        when {
            !hasFine() -> ActivityCompat.requestPermissions(
                this,
                arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION),
                1
            )
            !hasNotif() -> ActivityCompat.requestPermissions(
                this, arrayOf(Manifest.permission.POST_NOTIFICATIONS), 2
            )
            !hasBg() -> {
                if (Build.VERSION.SDK_INT >= 30) {
                    Toast.makeText(
                        this, "Open Permissions > Location and choose 'Allow all the time'", Toast.LENGTH_LONG
                    ).show()
                    startActivity(
                        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))
                    )
                } else {
                    ActivityCompat.requestPermissions(
                        this, arrayOf(Manifest.permission.ACCESS_BACKGROUND_LOCATION), 3
                    )
                }
            }
            !batteryOk() -> startActivity(
                Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName"))
            )
            ChoiceService.instance == null -> startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            else -> Toast.makeText(this, "All permissions are set", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int, permissions: Array<out String>, grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        updatePermUi()
    }

    private fun ok(b: Boolean) = if (b) "OK" else "Needed"

    /** The card shows only while something still needs fixing, and lists just those items. */
    private fun updatePermUi() {
        val missing = ArrayList<String>()
        if (!hasFine()) missing.add("Location")
        if (!hasNotif()) missing.add("Notifications")
        if (!hasBg()) missing.add("Location 'all the time'")
        if (!batteryOk()) missing.add("Battery unrestricted")
        if (ChoiceService.instance == null) missing.add("Choice overlay (accessibility)")
        findViewById<View>(R.id.permCard).visibility = if (missing.isEmpty()) View.GONE else View.VISIBLE
        tvPerm.text = missing.joinToString("\n") { "Needed: $it" }
    }

    // ---- live screen ----

    private fun updateUi() {
        val active = isActive()
        styleShiftButton(active)
        if (active) {
            val st = TrackingState
            val elapsed = if (st.startMs > 0) System.currentTimeMillis() - st.startMs else 0L
            setPill(true, "On shift, ${fmtDur(elapsed)}")
        } else {
            setPill(false, "Off shift")
        }
        val tr = TempMonitor.read(this)
        val tvTemp = findViewById<TextView>(R.id.tvTemp)
        val warnC = AppSettings(this).tempWarnC
        val cpuC = TempMonitor.freshCpuC()
        val cpuHot = cpuC != null && cpuC >= AppSettings(this).tempWarnCpuC
        if (tr != null && (tr.c >= warnC || tr.thermal >= 2 || cpuHot)) {
            tvTemp.text = String.format(Locale.US, "Phone is hot: %.0f °C", tr.c) +
                (if (cpuC != null) String.format(Locale.US, " (chip %.0f °C)", cpuC) else "") + ". " +
                (if (tr.thermal >= 2) "It is slowing down. " else "") +
                "Keep it out of the sun" + (if (tr.charging) " and unplug it." else ".")
            tvTemp.visibility = View.VISIBLE
        } else {
            tvTemp.visibility = View.GONE
        }
        val line = ChoiceService.instance?.orderLine()
        val card = findViewById<View>(R.id.orderCard)
        if (line == null) card.visibility = View.GONE else {
            tvOrder.text = line
            card.visibility = View.VISIBLE
        }
    }

    private fun refreshDebt() {
        val app = applicationContext
        Thread {
            val ds = try { Db(app).listDebts() } catch (e: Exception) { emptyList() }
            val t = Debt.totals(ds)
            val plan = try { Debt.plan(app, ds) } catch (e: Exception) { null }
            runOnUiThread {
                val amount = findViewById<TextView>(R.id.tvDebtAmount)
                val bar = findViewById<ProgressBar>(R.id.debtBar)
                val sub = findViewById<TextView>(R.id.tvDebtSub)
                if (ds.isEmpty()) {
                    amount.text = "Add your debts"
                    bar.progress = 0
                    sub.text = "Track each loan and card, log payments and see your debt-free date"
                } else if (t.open == 0) {
                    amount.text = "Debt-free"
                    bar.progress = 100
                    sub.text = "Every debt you added is paid"
                } else {
                    amount.text = Debt.inr(t.remaining) + " left"
                    bar.progress = Debt.progressPct(t)
                    sub.text = Debt.progressPct(t).toString() + "% paid  |  " + Debt.etaShort(plan)
                }
            }
        }.start()
    }

    private fun refreshToday() {
        val cfg = AppSettings(this)
        val s = TrackingState
        val now = System.currentTimeMillis()
        val dayStart = startOfDay()
        val activeId = if (s.active) s.shiftId else -1L

        var km = db.sumDistanceSince(dayStart, activeId) / 1000.0
        if (s.active && s.startMs >= dayStart) km += s.distanceM / 1000.0
        val earned = db.earningsSum(dayStart, now + 1)
        val orders = db.earningsCount(dayStart, now + 1)
        val fuelUsed = km * cfg.costPerKm()
        val net = earned - fuelUsed
        val basis = if (cfg.goalNet) net else earned

        var onlineMs = 0L
        for (r in db.listShifts()) {
            if (r.startMs >= dayStart) {
                val end = if (r.endMs > 0) r.endMs else now
                onlineMs += end - r.startMs
            }
        }
        val hours = onlineMs / 3_600_000.0

        tvNet.text = String.format(Locale.US, "₹%.0f", net)
        tvPerKm.text = if (km > 0.5) String.format(Locale.US, "₹%.1f", net / km) else "--"

        tvEarnBig.text = String.format(Locale.US, "₹%.0f", earned)
        val sub = StringBuilder(String.format(Locale.US, "%d orders  |  %.1f km", orders, km))
        if (hours > 0.1) sub.append(String.format(Locale.US, "  |  ₹%.0f per hour net", net / hours))
        tvEarnSub.text = sub.toString()

        val goal = cfg.dailyGoal
        tvGoalTitle.text = if (cfg.goalNet) "Daily goal, net" else "Daily goal, gross"
        if (goal <= 0) {
            goalBar.progress = 0
            tvGoalAmount.text = "No goal set"
            tvGoalPct.text = ""
            tvGoalSub.text = "Set one in Settings"
            return
        }
        val pct = (basis / goal * 100.0).coerceIn(0.0, 100.0)
        goalBar.progress = pct.toInt()
        tvGoalPct.text = "${pct.toInt()}%"
        tvGoalAmount.text = String.format(Locale.US, "₹%.0f of ₹%d", basis.coerceAtLeast(0.0), goal)
        val left = (goal - basis).coerceAtLeast(0.0)
        if (left <= 0.0) {
            tvGoalSub.text = "Goal reached"
            return
        }
        val g = StringBuilder(String.format(Locale.US, "₹%.0f left", left))
        if (orders > 0 && basis > 0) {
            val n = ceil(left / (basis / orders)).toInt()
            g.append(", about $n more orders")
        }
        if (hours > 0.1 && basis > 0) {
            g.append(String.format(Locale.US, ", ~%.1f h at this pace", left / (basis / hours)))
        }
        tvGoalSub.text = g.toString()
    }
}
